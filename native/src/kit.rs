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
use gpui_component::input::{Input, InputEvent, InputState};
use gpui_component::label::Label;
use gpui_component::Root;

use super::{EVENT_CHANGE, EVENT_CLICK, KIND_WIDGET, LISTEN_CLICK, Node, RootView, Tree, fire, fire_text};

/// Widget codes for `kg_widget_set_kind`, matching the kit's Scala `FfiCodes.Widget`.
const WIDGET_LABEL: u32 = 1;
const WIDGET_BUTTON: u32 = 2;
const WIDGET_INPUT: u32 = 3;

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
    INPUTS.with_borrow_mut(|m| {
        m.retain(|key, _| alive.contains(key));
        for slot in m.values_mut() {
            slot.applied.retain(|node, _| t.nodes.contains_key(node));
        }
    });
}

pub(crate) fn build(id: u64, n: &Node, window: &mut Window, cx: &mut App) -> AnyElement {
    let widget = match n.widget {
        WIDGET_LABEL => Label::new(n.text.clone()).into_any_element(),
        WIDGET_BUTTON => button(id, n).into_any_element(),
        WIDGET_INPUT => Input::new(&input_state(id, n, window, cx)).into_any_element(),
        _ => return div().into_any_element(),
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
