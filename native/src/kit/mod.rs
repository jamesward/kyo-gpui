//! gpui-component widgets for kyo-gpui-kit, built only with the `kit` feature.
//!
//! A widget node (`KIND_WIDGET`) renders as one gpui-component widget inside a `div` that carries
//! the node's style, so Scala sizes and spaces widgets like any other node. Stateless widgets
//! (labels, buttons) are rebuilt every frame from the node. Stateful widgets (inputs) keep a GPUI
//! entity per key (`kg_widget_set_key`, else the node id), created on the first frame that shows
//! one and dropped on the first frame no node has its key. Focus, caret and selection therefore
//! survive re-renders around the widget, and a region that rebuilds it with the same key.

use std::cell::RefCell;
use std::collections::HashMap;

use gpui::{
    AnyElement, App, AppContext, ElementId, Entity, IntoElement, ParentElement, Styled,
    Subscription, TaskExt, Window, WindowOptions, div,
};
use gpui_component::button::{Button, ButtonVariants};
use gpui_component::checkbox::Checkbox;
use gpui_component::progress::Progress;
use gpui_component::switch::Switch;
use gpui_component::tag::Tag;
use gpui_component::input::{Input, InputEvent, InputState};
use gpui_component::label::Label;
use gpui_component::Root;

mod charts;
mod chat;
mod controls;
mod data;
mod display;
mod editor;
mod forms;
mod layout;
mod misc;
mod more;
mod overlays;
mod structure;

use super::{EVENT_CHANGE, EVENT_CLICK, KIND_WIDGET, LISTEN_CLICK, Node, RootView, Tree, fire, fire_text};

/// Widget codes for `kg_widget_set_kind`, matching the kit's Scala `FfiCodes.Widget`.
const WIDGET_LABEL: u32 = 1;
const WIDGET_BUTTON: u32 = 2;
const WIDGET_INPUT: u32 = 3;
/// Checked when the node's value is `true`; clicks report the requested value as text.
const WIDGET_CHECKBOX: u32 = 4;
/// The node's value is a percentage, 0 to 100.
const WIDGET_PROGRESS: u32 = 5;
/// On when the node's value is `true`; like a checkbox.
const WIDGET_SWITCH: u32 = 6;
/// The node's text, colored by its variant (TAG_*).
const WIDGET_TAG: u32 = 7;

/// Tag variants for `kg_widget_set_variant`, matching the kit's `ChipVariant` order.
const TAG_SECONDARY: u32 = 0;
const TAG_PRIMARY: u32 = 1;
const TAG_SUCCESS: u32 = 2;
const TAG_WARNING: u32 = 3;
const TAG_DANGER: u32 = 4;
const TAG_INFO: u32 = 5;

/// Button variants for `kg_widget_set_variant`.
const VARIANT_PRIMARY: u32 = 1;
const VARIANT_SECONDARY: u32 = 2;
const VARIANT_DANGER: u32 = 3;
const VARIANT_GHOST: u32 = 4;
const VARIANT_OUTLINE: u32 = 5;

/// An input's GPUI state, the value version it last applied from each node that shows it, and
/// its placeholder.
struct InputSlot {
    state: Entity<InputState>,
    applied: HashMap<u64, u64>,
    placeholder: gpui::SharedString,
    _changes: Subscription,
}

thread_local! {
    // Entities live on the GPUI main thread only, the thread that renders.
    static INPUTS: RefCell<HashMap<u64, InputSlot>> = RefCell::new(HashMap::new());
}

/// Calls gpui-component's setup, then opens a window whose root view sits inside its `Root`,
/// which hosts the theme, focus tracking and overlays its widgets expect.
pub(crate) fn open_window(options: WindowOptions, cx: &mut App) {
    gpui_component::init(cx);
    cx.open_window(options, |window, cx| {
        let view = cx.new(|_| RootView);
        cx.new(|cx| Root::new(view, window, cx))
    })
    .detach_and_log_err(cx);
}

fn state_key(id: u64, n: &Node) -> u64 {
    if n.key != 0 { n.key } else { id }
}

/// Drops the state of every input no node in the tree (attached or not yet) has the key of.
pub(crate) fn retain(t: &Tree) {
    let alive: std::collections::HashSet<u64> = t
        .nodes
        .iter()
        .filter(|(_, n)| n.kind == KIND_WIDGET && n.widget == WIDGET_INPUT)
        .map(|(id, n)| state_key(*id, n))
        .collect();
    controls::retain(t);
    data::retain(t);
    forms::retain(t);
    overlays::retain(|id| t.nodes.contains_key(&id));
    INPUTS.with_borrow_mut(|m| {
        m.retain(|key, _| alive.contains(key));
        for slot in m.values_mut() {
            slot.applied.retain(|node, _| t.nodes.contains_key(node));
        }
    });
}

/// Whether the widget builds its child views itself, on demand (a list's rows), rather than taking them built.
pub(crate) fn builds_own_children(widget: u32) -> bool {
    data::builds_own_children(widget) || structure::builds_own_children(widget) || chat::builds_own_children(widget)
}

/// A widget property (`kg_widget_set_prop`), if set.
pub(crate) fn prop<'a>(n: &'a Node, name: &str) -> Option<&'a gpui::SharedString> {
    n.props.get(name)
}

/// A widget property parsed as `T`, or `default` when unset or unparsable.
pub(crate) fn prop_or<T: std::str::FromStr>(n: &Node, name: &str, default: T) -> T {
    prop(n, name).and_then(|v| v.parse().ok()).unwrap_or(default)
}

/// A widget property that is `true` when set to "true".
pub(crate) fn flag(n: &Node, name: &str) -> bool {
    prop(n, name).is_some_and(|v| v.as_ref() == "true")
}

/// Builds the widget node `n`, whose child views, already built, are `children`.
pub(crate) fn build(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> AnyElement {
    let widget = match n.widget {
        WIDGET_LABEL => Label::new(n.text.clone()).into_any_element(),
        WIDGET_BUTTON => button(id, n).into_any_element(),
        WIDGET_INPUT => Input::new(&input_state(id, n, window, cx)).into_any_element(),
        WIDGET_CHECKBOX => checkbox(id, n).into_any_element(),
        WIDGET_SWITCH => switch(id, n).into_any_element(),
        WIDGET_TAG => tag(n).into_any_element(),
        WIDGET_PROGRESS => Progress::new(ElementId::Integer(id))
            .value(n.value.parse::<f32>().unwrap_or(0.))
            .into_any_element(),
        _ => match more::build(id, n, children, window, cx) {
            Some(el) => el,
            None => return div().into_any_element(),
        },
    };
    let mut el = div();
    *el.style() = n.style.clone();
    el.child(widget).into_any_element()
}

fn button(id: u64, n: &Node) -> Button {
    let b = Button::new(ElementId::Integer(id)).label(n.text.clone());
    let b = match n.variant {
        VARIANT_PRIMARY => b.primary(),
        VARIANT_SECONDARY => b.secondary(),
        VARIANT_DANGER => b.danger(),
        VARIANT_GHOST => b.ghost(),
        VARIANT_OUTLINE => b.outline(),
        _ => b,
    };
    if n.listeners & LISTEN_CLICK != 0 { b.on_click(move |_, _, _| fire(id, EVENT_CLICK)) } else { b }
}

/// A controlled checkbox: Scala owns the state and sets it with `kg_widget_set_value`. A click
/// reports the value it asks for, under the node id, and the box shows it once Scala sets it.
fn checkbox(id: u64, n: &Node) -> Checkbox {
    let c = Checkbox::new(ElementId::Integer(id)).checked(n.value.as_ref() == "true");
    let c = if n.text.is_empty() { c } else { c.label(n.text.clone()) };
    c.on_click(move |checked, _, _| fire_text(id, EVENT_CHANGE, if *checked { "true" } else { "false" }))
}

/// A controlled switch, like [`checkbox`].
fn switch(id: u64, n: &Node) -> Switch {
    let s = Switch::new(ElementId::Integer(id)).checked(n.value.as_ref() == "true");
    let s = if n.text.is_empty() { s } else { s.label(n.text.clone()) };
    s.on_click(move |checked, _, _| fire_text(id, EVENT_CHANGE, if *checked { "true" } else { "false" }))
}

fn tag(n: &Node) -> Tag {
    let t = match n.variant {
        TAG_PRIMARY => Tag::primary(),
        TAG_SUCCESS => Tag::success(),
        TAG_WARNING => Tag::warning(),
        TAG_DANGER => Tag::danger(),
        TAG_INFO => Tag::info(),
        TAG_SECONDARY | _ => Tag::secondary(),
    };
    t.child(n.text.clone())
}

/// The input's state entity, created on first use, with each node's new values and the latest
/// placeholder applied. Each node's value applies once per `kg_widget_set_value`, and only when it
/// differs from the current text, so Scala echoing back what the user typed, or a new node taking
/// over the state, leaves the caret alone.
fn input_state(id: u64, n: &Node, window: &mut Window, cx: &mut App) -> Entity<InputState> {
    let key = state_key(id, n);
    let existing = INPUTS.with_borrow(|m| {
        m.get(&key).map(|s| (s.state.clone(), s.applied.get(&id) == Some(&n.value_version), s.placeholder.clone()))
    });
    let Some((state, current, placeholder)) = existing else {
        let value = n.value.clone();
        let placeholder = n.placeholder.clone();
        let state = cx.new(|cx| InputState::new(window, cx).placeholder(placeholder.clone()).default_value(value));
        let changes = cx.subscribe(&state, move |state, ev: &InputEvent, cx| {
            if matches!(ev, InputEvent::Change) {
                let text = state.read(cx).value();
                fire_text(key, EVENT_CHANGE, &text);
            }
        });
        let applied = HashMap::from([(id, n.value_version)]);
        let slot = InputSlot { state: state.clone(), applied, placeholder, _changes: changes };
        INPUTS.with_borrow_mut(|m| m.insert(key, slot));
        return state;
    };
    if !current || placeholder != n.placeholder {
        let (value, new_placeholder) = (n.value.clone(), n.placeholder.clone());
        state.update(cx, |s, cx| {
            if !current && s.value() != value {
                s.set_value(value, window, cx);
            }
            if placeholder != new_placeholder {
                s.set_placeholder(new_placeholder, window, cx);
            }
        });
        INPUTS.with_borrow_mut(|m| {
            if let Some(s) = m.get_mut(&key) {
                s.applied.insert(id, n.value_version);
                s.placeholder = n.placeholder.clone();
            }
        });
    }
    state
}
