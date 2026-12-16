//! C ABI over GPUI for Scala Native.
//!
//! Scala keeps the reactive logic; this crate keeps a retained node tree that Scala mutates from any
//! thread through `kg_*` calls. GPUI owns the main thread (`kg_run` never returns until the last
//! window closes) and rebuilds its element tree from the retained tree on every frame it draws.
//! `kg_commit` wakes the GPUI main loop so it redraws after a batch of mutations.
//!
//! Events go back to Scala through one callback, `kg_set_event_callback`, called on the GPUI main
//! thread with the node id and an event kind. The tree lock is never held while the callback runs.

use std::collections::HashMap;
use std::ffi::{CStr, c_char};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{LazyLock, Mutex, MutexGuard, OnceLock};

use futures::StreamExt;
use futures::channel::mpsc::{UnboundedSender, unbounded};
use gpui::{
    AbsoluteLength, AnyElement, App, Bounds, Context, CursorStyle, DefiniteLength,
    ElementId, FontWeight, InteractiveElement, IntoElement, Length, Overflow, ParentElement,
    QuitMode, Render, SharedString, StatefulInteractiveElement, StyleRefinement, Styled,
    TitlebarOptions, Window, WindowBounds, WindowOptions, div, px, relative, rgba, size,
};
#[cfg(not(feature = "kit"))]
use gpui::{AppContext, TaskExt};
use gpui_platform::application;

#[cfg(feature = "test-support")]
mod testing;

#[cfg(feature = "kit")]
mod kit;

/// Node kinds, matching `kyo.gpui.internal.FfiCodes.NodeKind`.
const KIND_ELEMENT: u32 = 0;
const KIND_TEXT: u32 = 1;
/// A gpui-component widget (kyo-gpui-kit); `Node::widget` says which. Renders as nothing without
/// the `kit` feature.
const KIND_WIDGET: u32 = 2;

/// Listener bits for `kg_node_set_listeners`.
const LISTEN_CLICK: u32 = 1;
const LISTEN_HOVER: u32 = 2;

/// Event kinds passed to the callback.
const EVENT_CLICK: u32 = 0;
const EVENT_HOVER_ENTER: u32 = 1;
const EVENT_HOVER_LEAVE: u32 = 2;
/// A widget's text changed (kit inputs); passed to the text callback with the new text.
#[cfg_attr(not(feature = "kit"), allow(dead_code))]
const EVENT_CHANGE: u32 = 3;

/// Style states for `kg_style_set`.
const STATE_BASE: u32 = 0;
const STATE_HOVER: u32 = 1;
const STATE_ACTIVE: u32 = 2;

pub type EventCallback = extern "C" fn(node: u64, kind: u32);
pub type TextCallback = extern "C" fn(node: u64, kind: u32, text: *const c_char);

struct Node {
    kind: u32,
    text: SharedString,
    style: StyleRefinement,
    hover: Option<StyleRefinement>,
    active: Option<StyleRefinement>,
    listeners: u32,
    parent: Option<u64>,
    children: Vec<u64>,
    /// Widget nodes: which widget, its variant, its placeholder, and the value Scala last set
    /// with the number of times it set one, so the widget applies each new value once. `key`
    /// names the widget's state (0: the node id), so a new node with the same key keeps it.
    widget: u32,
    key: u64,
    variant: u32,
    placeholder: SharedString,
    value: SharedString,
    value_version: u64,
    /// A widget's other properties by name (`kg_widget_set_prop`), as each widget in src/kit/ reads them.
    props: HashMap<String, SharedString>,
}

impl Node {
    fn new(kind: u32) -> Self {
        Node {
            kind,
            text: SharedString::default(),
            style: StyleRefinement::default(),
            hover: None,
            active: None,
            listeners: 0,
            parent: None,
            children: Vec::new(),
            widget: 0,
            key: 0,
            variant: 0,
            placeholder: SharedString::default(),
            value: SharedString::default(),
            value_version: 0,
            props: HashMap::new(),
        }
    }
}

#[derive(Default)]
struct Tree {
    nodes: HashMap<u64, Node>,
    next_id: u64,
    root: Option<u64>,
}

impl Tree {
    fn free_subtree(&mut self, id: u64) {
        if let Some(node) = self.nodes.remove(&id) {
            for child in node.children {
                self.free_subtree(child);
            }
        }
    }

    fn detach(&mut self, id: u64) {
        let parent = self.nodes.get_mut(&id).and_then(|n| n.parent.take());
        if let Some(p) = parent.and_then(|p| self.nodes.get_mut(&p)) {
            p.children.retain(|c| *c != id);
        }
    }
}

/// When set, every frame records the window-relative bounds of each node into [`BOUNDS`] as
/// `[x, y, width, height]`. Only the test harness turns it on.
static RECORD_BOUNDS: AtomicBool = AtomicBool::new(false);
static BOUNDS: LazyLock<Mutex<HashMap<u64, [f32; 4]>>> = LazyLock::new(|| Mutex::new(HashMap::new()));
/// Whether a frame has painted since the test harness last reset it: only then do the bounds it recorded replace older ones.
static PAINTED: AtomicBool = AtomicBool::new(false);

fn record_children_bounds(el: gpui::Div, ids: Vec<u64>) -> gpui::Div {
    el.on_children_prepainted(move |bounds, _, _| {
        let mut b = BOUNDS.lock().unwrap_or_else(|e| e.into_inner());
        // The first recording of a frame drops the previous frame's bounds, so a node it no longer shows has none.
        if !PAINTED.swap(true, Ordering::Relaxed) {
            b.clear();
        }
        for (id, r) in ids.iter().zip(bounds) {
            b.insert(
                *id,
                [f32::from(r.origin.x), f32::from(r.origin.y), f32::from(r.size.width), f32::from(r.size.height)],
            );
        }
    })
}

static TREE: LazyLock<Mutex<Tree>> = LazyLock::new(|| Mutex::new(Tree::default()));
static WAKE: OnceLock<UnboundedSender<()>> = OnceLock::new();
static CALLBACK: OnceLock<EventCallback> = OnceLock::new();
static TEXT_CALLBACK: OnceLock<TextCallback> = OnceLock::new();

fn tree() -> MutexGuard<'static, Tree> {
    // A panic while holding the lock leaves the tree usable for display; keep going.
    TREE.lock().unwrap_or_else(|e| e.into_inner())
}

static DEBUG: LazyLock<bool> = LazyLock::new(|| std::env::var_os("KYO_GPUI_DEBUG").is_some());

fn fire(node: u64, kind: u32) {
    if *DEBUG {
        eprintln!("kyo-gpui: event node={node} kind={kind} callback={}", CALLBACK.get().is_some());
    }
    if let Some(cb) = CALLBACK.get() {
        cb(node, kind);
    }
}

#[cfg_attr(not(feature = "kit"), allow(dead_code))]
fn fire_text(node: u64, kind: u32, text: &str) {
    if let Some(cb) = TEXT_CALLBACK.get() {
        let text = std::ffi::CString::new(text.replace('\0', "")).unwrap_or_default();
        cb(node, kind, text.as_ptr());
    }
}

/// Reads a NUL-terminated UTF-8 string; null reads as empty, invalid UTF-8 is replaced.
unsafe fn read_str(ptr: *const c_char) -> String {
    if ptr.is_null() {
        String::new()
    } else {
        unsafe { CStr::from_ptr(ptr) }.to_string_lossy().into_owned()
    }
}

// ---- Tree mutation ----

#[unsafe(no_mangle)]
pub extern "C" fn kg_node_create(kind: u32) -> u64 {
    let mut t = tree();
    t.next_id += 1;
    let id = t.next_id;
    let kind = if kind == KIND_TEXT || kind == KIND_WIDGET { kind } else { KIND_ELEMENT };
    t.nodes.insert(id, Node::new(kind));
    id
}

/// # Safety
/// `text` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_node_set_text(id: u64, text: *const c_char) {
    let s = unsafe { read_str(text) };
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.text = s.into();
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn kg_node_append_child(parent: u64, child: u64) {
    let mut t = tree();
    if parent == child || !t.nodes.contains_key(&parent) || !t.nodes.contains_key(&child) {
        return;
    }
    t.detach(child);
    if let Some(c) = t.nodes.get_mut(&child) {
        c.parent = Some(parent);
    }
    if let Some(p) = t.nodes.get_mut(&parent) {
        p.children.push(child);
    }
}

/// Removes and frees every descendant of `parent`.
#[unsafe(no_mangle)]
pub extern "C" fn kg_node_clear_children(parent: u64) {
    let mut t = tree();
    let children = match t.nodes.get_mut(&parent) {
        Some(p) => std::mem::take(&mut p.children),
        None => return,
    };
    for c in children {
        t.free_subtree(c);
    }
}

/// Frees the children of `target`, moves the children of `source` into `target`, and frees
/// `source`, under one lock so a frame never shows the region half-built.
#[unsafe(no_mangle)]
pub extern "C" fn kg_node_replace_children(target: u64, source: u64) {
    let mut t = tree();
    if target == source || !t.nodes.contains_key(&target) || !t.nodes.contains_key(&source) {
        return;
    }
    t.detach(source);
    let moved = t.nodes.get_mut(&source).map(|s| std::mem::take(&mut s.children)).unwrap_or_default();
    for c in &moved {
        if let Some(n) = t.nodes.get_mut(c) {
            n.parent = Some(target);
        }
    }
    let old = match t.nodes.get_mut(&target) {
        Some(n) => std::mem::replace(&mut n.children, moved),
        None => return,
    };
    for c in old {
        t.free_subtree(c);
    }
    t.nodes.remove(&source);
}

/// Detaches `id` from its parent and frees it with its descendants.
#[unsafe(no_mangle)]
pub extern "C" fn kg_node_free(id: u64) {
    let mut t = tree();
    t.detach(id);
    if t.root == Some(id) {
        t.root = None;
    }
    t.free_subtree(id);
}

#[unsafe(no_mangle)]
pub extern "C" fn kg_node_set_listeners(id: u64, mask: u32) {
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.listeners = mask;
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn kg_set_root(id: u64) {
    let mut t = tree();
    if t.nodes.contains_key(&id) {
        t.root = Some(id);
    }
}

/// Does nothing. The Scala bindings call it through objects that carry the platform's `@link`
/// annotations, so those libraries reach the link only where that object is reachable.
#[unsafe(no_mangle)]
pub extern "C" fn kg_link() {}

#[unsafe(no_mangle)]
pub extern "C" fn kg_node_count() -> u64 {
    tree().nodes.len() as u64
}

// ---- Styles ----

/// Style property codes, matching `kyo.gpui.internal.Ffi.Prop`.
mod prop {
    pub const BG_COLOR: u32 = 1;
    pub const TEXT_COLOR: u32 = 2;
    pub const PADDING: u32 = 3;
    pub const MARGIN: u32 = 4;
    pub const GAP: u32 = 5;
    pub const FLEX_DIRECTION: u32 = 6;
    pub const ALIGN_ITEMS: u32 = 7;
    pub const JUSTIFY: u32 = 8;
    pub const WIDTH: u32 = 9;
    pub const HEIGHT: u32 = 10;
    pub const MIN_WIDTH: u32 = 11;
    pub const MAX_WIDTH: u32 = 12;
    pub const MIN_HEIGHT: u32 = 13;
    pub const MAX_HEIGHT: u32 = 14;
    pub const FONT_SIZE: u32 = 15;
    pub const FONT_WEIGHT: u32 = 16;
    pub const BORDER_COLOR: u32 = 17;
    pub const BORDER_WIDTH: u32 = 18;
    pub const BORDER_RADIUS: u32 = 19;
    pub const OPACITY: u32 = 20;
    pub const CURSOR: u32 = 21;
    pub const FLEX_GROW: u32 = 22;
    pub const FLEX_SHRINK: u32 = 23;
    pub const DISPLAY: u32 = 24;
    pub const FLEX_WRAP: u32 = 25;
    pub const TEXT_ALIGN: u32 = 26;
    pub const OVERFLOW_HIDDEN: u32 = 27;
    pub const ITALIC: u32 = 28;
    pub const UNDERLINE: u32 = 29;
    pub const LINE_HEIGHT: u32 = 30;
}

/// Length unit codes: 0 px, 1 fraction of the parent (0.5 = 50%), 2 auto.
fn length(unit: u32, v: f32) -> Length {
    match unit {
        1 => relative(v).into(),
        2 => Length::Auto,
        _ => px(v).into(),
    }
}

fn definite(v: f32) -> DefiniteLength {
    px(v).into()
}

fn absolute(v: f32) -> AbsoluteLength {
    px(v).into()
}

fn apply(mut s: StyleRefinement, p: u32, i: u32, a: f32, b: f32, c: f32, d: f32) -> StyleRefinement {
    match p {
        prop::BG_COLOR => s.bg(rgba(i)),
        prop::TEXT_COLOR => s.text_color(rgba(i)),
        prop::PADDING => {
            s.padding.top = Some(definite(a));
            s.padding.right = Some(definite(b));
            s.padding.bottom = Some(definite(c));
            s.padding.left = Some(definite(d));
            s
        }
        prop::MARGIN => {
            s.margin.top = Some(px(a).into());
            s.margin.right = Some(px(b).into());
            s.margin.bottom = Some(px(c).into());
            s.margin.left = Some(px(d).into());
            s
        }
        prop::GAP => {
            s.gap.width = Some(definite(a));
            s.gap.height = Some(definite(a));
            s
        }
        prop::FLEX_DIRECTION => match i {
            1 => s.flex_col(),
            2 => s.flex_row_reverse(),
            3 => s.flex_col_reverse(),
            _ => s.flex_row(),
        },
        prop::ALIGN_ITEMS => match i {
            1 => s.items_center(),
            2 => s.items_end(),
            3 => s.items_stretch(),
            4 => s.items_baseline(),
            _ => s.items_start(),
        },
        prop::JUSTIFY => match i {
            1 => s.justify_center(),
            2 => s.justify_end(),
            3 => s.justify_between(),
            4 => s.justify_around(),
            5 => s.justify_evenly(),
            _ => s.justify_start(),
        },
        prop::WIDTH => {
            s.size.width = Some(length(i, a));
            s
        }
        prop::HEIGHT => {
            s.size.height = Some(length(i, a));
            s
        }
        prop::MIN_WIDTH => {
            s.min_size.width = Some(length(i, a));
            s
        }
        prop::MAX_WIDTH => {
            s.max_size.width = Some(length(i, a));
            s
        }
        prop::MIN_HEIGHT => {
            s.min_size.height = Some(length(i, a));
            s
        }
        prop::MAX_HEIGHT => {
            s.max_size.height = Some(length(i, a));
            s
        }
        prop::FONT_SIZE => s.text_size(px(a)),
        prop::FONT_WEIGHT => s.font_weight(FontWeight(a)),
        prop::BORDER_COLOR => {
            s.border_color = Some(rgba(i).into());
            s
        }
        prop::BORDER_WIDTH => {
            s.border_widths.top = Some(absolute(a));
            s.border_widths.right = Some(absolute(b));
            s.border_widths.bottom = Some(absolute(c));
            s.border_widths.left = Some(absolute(d));
            s
        }
        prop::BORDER_RADIUS => {
            s.corner_radii.top_left = Some(absolute(a));
            s.corner_radii.top_right = Some(absolute(b));
            s.corner_radii.bottom_right = Some(absolute(c));
            s.corner_radii.bottom_left = Some(absolute(d));
            s
        }
        prop::OPACITY => s.opacity(a),
        prop::CURSOR => {
            s.mouse_cursor = Some(match i {
                1 => CursorStyle::PointingHand,
                2 => CursorStyle::IBeam,
                3 => CursorStyle::OperationNotAllowed,
                _ => CursorStyle::Arrow,
            });
            s
        }
        prop::FLEX_GROW => {
            s.flex_grow = Some(a);
            s
        }
        prop::FLEX_SHRINK => {
            s.flex_shrink = Some(a);
            s
        }
        prop::DISPLAY => match i {
            1 => s.block(),
            2 => s.hidden(),
            3 => s.grid(),
            _ => s.flex(),
        },
        prop::FLEX_WRAP => match i {
            1 => s.flex_wrap(),
            2 => s.flex_wrap_reverse(),
            _ => s.flex_nowrap(),
        },
        prop::TEXT_ALIGN => match i {
            1 => s.text_center(),
            2 => s.text_right(),
            _ => s.text_left(),
        },
        prop::OVERFLOW_HIDDEN => {
            s.overflow.x = Some(Overflow::Hidden);
            s.overflow.y = Some(Overflow::Hidden);
            s
        }
        prop::ITALIC => s.italic(),
        prop::UNDERLINE => s.underline(),
        prop::LINE_HEIGHT => s.line_height(relative(a)),
        _ => s,
    }
}

/// Clears every style state of `id`.
#[unsafe(no_mangle)]
pub extern "C" fn kg_style_reset(id: u64) {
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.style = StyleRefinement::default();
        n.hover = None;
        n.active = None;
    }
}

/// Sets one style property for a state (0 base, 1 hover, 2 active). The meaning of `i` and
/// `a`..`d` depends on `prop`: colors are `0xRRGGBBAA` in `i`, edge and corner values are
/// `a`..`d` in CSS order, sized values are `a` with the length unit in `i`.
#[unsafe(no_mangle)]
pub extern "C" fn kg_style_set(id: u64, state: u32, prop: u32, i: u32, a: f32, b: f32, c: f32, d: f32) {
    let mut t = tree();
    let Some(n) = t.nodes.get_mut(&id) else { return };
    let slot = match state {
        STATE_HOVER => n.hover.get_or_insert_with(StyleRefinement::default),
        STATE_ACTIVE => n.active.get_or_insert_with(StyleRefinement::default),
        STATE_BASE | _ => &mut n.style,
    };
    *slot = apply(std::mem::take(slot), prop, i, a, b, c, d);
}

// ---- Events and the app loop ----

#[unsafe(no_mangle)]
pub extern "C" fn kg_set_event_callback(cb: EventCallback) {
    let _ = CALLBACK.set(cb);
}

/// The callback for events that carry text, such as an input's new value.
#[unsafe(no_mangle)]
pub extern "C" fn kg_set_text_callback(cb: TextCallback) {
    let _ = TEXT_CALLBACK.set(cb);
}

// ---- Widget nodes (kyo-gpui-kit) ----

/// Makes a `KIND_WIDGET` node the widget `widget` (codes in src/kit.rs).
#[unsafe(no_mangle)]
pub extern "C" fn kg_widget_set_kind(id: u64, widget: u32) {
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.widget = widget;
    }
}

/// Names the state of a stateful widget (an input). A widget created with the key of one that is
/// still in the tree, or was until this frame, takes over its state: text, caret, focus. Text
/// events for it carry the key instead of the node id. 0 (the default) uses the node id.
#[unsafe(no_mangle)]
pub extern "C" fn kg_widget_set_key(id: u64, key: u64) {
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.key = key;
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn kg_widget_set_variant(id: u64, variant: u32) {
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.variant = variant;
    }
}

/// # Safety
/// `text` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_widget_set_placeholder(id: u64, text: *const c_char) {
    let s = unsafe { read_str(text) };
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.placeholder = s.into();
    }
}

/// Sets a widget property, such as an alert's title or a slider's step; each widget documents the ones it reads.
///
/// # Safety
/// `name` and `value` must be null or valid NUL-terminated strings.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_widget_set_prop(id: u64, name: *const c_char, value: *const c_char) {
    let (name, value) = unsafe { (read_str(name), read_str(value)) };
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.props.insert(name, value.into());
    }
}

/// Sets an input widget's value; the widget applies it on the next frame without reporting a change.
///
/// # Safety
/// `text` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_widget_set_value(id: u64, text: *const c_char) {
    let s = unsafe { read_str(text) };
    if let Some(n) = tree().nodes.get_mut(&id) {
        n.value = s.into();
        n.value_version += 1;
    }
}

/// Asks the GPUI main loop to redraw. Safe to call from any thread; a no-op before `kg_run`.
#[unsafe(no_mangle)]
pub extern "C" fn kg_commit() {
    if let Some(tx) = WAKE.get() {
        let _ = tx.unbounded_send(());
    }
}

struct RootView;

fn build(t: &Tree, id: u64, window: &mut Window, cx: &mut App) -> AnyElement {
    let Some(n) = t.nodes.get(&id) else {
        return div().into_any_element();
    };
    if n.kind == KIND_TEXT {
        return n.text.clone().into_any_element();
    }
    if n.kind == KIND_WIDGET {
        // A widget's children are views it contains: a group box's content, a tab's panel, a dialog's body.
        #[cfg(feature = "kit")]
        {
            let record = RECORD_BOUNDS.load(Ordering::Relaxed);
            let children: Vec<AnyElement> = if kit::builds_own_children(n.widget) {
                Vec::new()
            } else {
                n.children
                    .iter()
                    .map(|c| {
                        let el = build(t, *c, window, cx);
                        // The widget places its children itself, so each records its own bounds through a wrapper.
                        if record { record_children_bounds(div(), vec![*c]).child(el).into_any_element() } else { el }
                    })
                    .collect()
            };
            return kit::build(id, n, children, window, cx);
        }
        #[cfg(not(feature = "kit"))]
        return div().into_any_element();
    }
    let mut el = div();
    *el.style() = n.style.clone();
    if let Some(h) = n.hover.clone() {
        el = el.hover(move |_| h);
    }
    if RECORD_BOUNDS.load(Ordering::Relaxed) {
        el = record_children_bounds(el, n.children.clone());
    }
    let children: Vec<AnyElement> = n.children.iter().map(|c| build(t, *c, window, cx)).collect();
    el = el.children(children);

    if n.listeners == 0 && n.active.is_none() {
        return el.into_any_element();
    }
    let mut el = el.id(ElementId::Integer(id));
    if let Some(a) = n.active.clone() {
        el = el.active(move |_| a);
    }
    if n.listeners & LISTEN_CLICK != 0 {
        el = el.on_click(move |_, _, _| fire(id, EVENT_CLICK));
    }
    if n.listeners & LISTEN_HOVER != 0 {
        el = el.on_hover(move |hovered, _, _| {
            fire(id, if *hovered { EVENT_HOVER_ENTER } else { EVENT_HOVER_LEAVE })
        });
    }
    el.into_any_element()
}

/// Builds node `id`'s subtree from the tree, for content rendered outside it (a dialog's body, a popover's content). Overlays
/// build their content after the root view's render, so the tree isn't locked then.
#[cfg(feature = "kit")]
fn build_node(id: u64, window: &mut Window, cx: &mut App) -> AnyElement {
    let t = tree();
    let el = build(&t, id, window, cx);
    if RECORD_BOUNDS.load(Ordering::Relaxed) { record_children_bounds(div(), vec![id]).child(el).into_any_element() } else { el }
}

impl Render for RootView {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let t = tree();
        let content = t.root.map(|r| build(&t, r, window, cx));
        #[cfg(feature = "kit")]
        kit::retain(&t);
        let mut el = div().size_full();
        if let (Some(r), true) = (t.root, RECORD_BOUNDS.load(Ordering::Relaxed)) {
            el = record_children_bounds(el, vec![r]);
        }
        el.children(content)
    }
}

/// Opens one window and runs the GPUI event loop on the calling thread, which must be the
/// process's main thread. Returns `true` after the last window closes, or `false` when GPUI fails
/// (it has printed why, for example that no display or Wayland library was found).
///
/// # Safety
/// `title` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_run(title: *const c_char, width: f32, height: f32) -> bool {
    let title: SharedString = unsafe { read_str(title) }.into();
    // A panic must not unwind into the caller; GPUI panics when it can't reach a display.
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| run(title, width, height))).unwrap_or(false)
}

fn run(title: SharedString, width: f32, height: f32) -> bool {
    let (tx, mut rx) = unbounded::<()>();
    if WAKE.set(tx).is_err() {
        eprintln!("kyo-gpui: kg_run called twice");
        return false;
    }

    let app = application().with_quit_mode(QuitMode::LastWindowClosed);
    #[cfg(feature = "kit")]
    let app = app.with_assets(gpui_kit_assets::Assets);
    app.run(move |cx: &mut App| {
            let bounds = Bounds::centered(None, size(px(width), px(height)), cx);
            let options = WindowOptions {
                window_bounds: Some(WindowBounds::Windowed(bounds)),
                titlebar: Some(TitlebarOptions {
                    title: Some(title),
                    ..Default::default()
                }),
                ..Default::default()
            };
            #[cfg(not(feature = "kit"))]
            cx.open_window(options, |_, cx| cx.new(|_| RootView)).detach_and_log_err(cx);
            #[cfg(feature = "kit")]
            kit::open_window(options, cx);

            cx.spawn(async move |cx| {
                while rx.next().await.is_some() {
                    // Coalesce a burst of commits into one redraw.
                    while rx.try_recv().is_ok() {}
                    cx.update(|cx| cx.refresh_windows());
                }
            })
            .detach();

            cx.activate(true);
        });
    true
}
