//! Controls bound to a Scala `SignalRef`: radio groups, ratings, pagination, sliders, tabs, collapsibles and accordions.
//!
//! Each is controlled: the node's value is the state Scala holds, the widget shows it, and a user's change is reported with
//! `fire_text(id, EVENT_CHANGE, value)` for Scala to set, after which the widget shows the new value.

use std::cell::RefCell;
use std::collections::HashMap;

use gpui::{
    AnyElement, App, AppContext, ElementId, Entity, InteractiveElement, IntoElement, ParentElement, StatefulInteractiveElement, Styled,
    Subscription, Window, div,
};
use gpui_component::accordion::Accordion;
use gpui_component::collapsible::Collapsible;
use gpui_component::pagination::Pagination;
use gpui_component::radio::{Radio, RadioGroup};
use gpui_component::rating::Rating;
use gpui_component::slider::{Slider, SliderEvent, SliderState};
use gpui_component::tab::{Tab, TabBar};

use super::super::{EVENT_CHANGE, KIND_WIDGET, Node, Tree, fire_text};
use super::{flag, prop, prop_or};

pub(super) const RADIO_GROUP: u32 = 20;
pub(super) const RATING: u32 = 21;
pub(super) const PAGINATION: u32 = 22;
pub(super) const SLIDER: u32 = 23;
pub(super) const TABS: u32 = 24;
pub(super) const COLLAPSIBLE: u32 = 25;
pub(super) const ACCORDION: u32 = 26;

fn report(id: u64, value: impl ToString) {
    fire_text(id, EVENT_CHANGE, &value.to_string());
}

/// The labels in props `item.0` .. `item.<count - 1>`.
fn items(n: &Node) -> Vec<gpui::SharedString> {
    (0..prop_or(n, "count", 0usize)).map(|i| prop(n, &format!("item.{i}")).cloned().unwrap_or_default()).collect()
}

pub(super) fn build(id: u64, n: &Node, mut children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let eid = ElementId::Integer(id);
    let el = match n.widget {
        // props: count, item.<i>, horizontal; value: the selected index, or empty for none.
        RADIO_GROUP => {
            let g = if flag(n, "horizontal") { RadioGroup::horizontal(eid) } else { RadioGroup::vertical(eid) };
            let radios = items(n).into_iter().enumerate().map(|(i, label)| Radio::new(("radio", i)).label(label));
            g.children(radios)
                .selected_index(n.value.parse().ok())
                .on_change(move |i, _, _| report(id, i))
                .into_any_element()
        }
        // props: max; value: the number of stars.
        RATING => Rating::new(eid)
            .max(prop_or(n, "max", 5usize))
            .value(n.value.parse().unwrap_or(0))
            .on_click(move |v, _, _| report(id, v))
            .into_any_element(),
        // props: total, visible; value: the current page, from 1.
        PAGINATION => Pagination::new(eid)
            .total_pages(prop_or(n, "total", 1usize))
            .visible_pages(prop_or(n, "visible", 7usize))
            .current_page(n.value.parse().unwrap_or(1))
            .on_click(move |p, _, _| report(id, p))
            .into_any_element(),
        // props: min, max, step, vertical; value: the position. Its state is a GPUI entity, kept across frames.
        SLIDER => {
            let s = Slider::new(&slider_state(id, n, window, cx));
            (if flag(n, "vertical") { s.vertical() } else { s.horizontal() }).into_any_element()
        }
        // props: count, item.<i> (tab labels), variant (underline, pill, outline, segmented); value: the selected index. The
        // child views are the panels, one per tab; the selected one shows below the bar.
        TABS => {
            let selected: usize = n.value.parse().unwrap_or(0);
            let tabs = items(n).into_iter().map(|label| Tab::new().label(label));
            let bar = TabBar::new(eid).children(tabs).selected_index(selected).on_click(move |i, _, _| report(id, i));
            let bar = match prop(n, "variant").map(|v| v.as_ref()) {
                Some("pill") => bar.pill(),
                Some("outline") => bar.outline(),
                Some("segmented") => bar.segmented(),
                _ => bar.underline(),
            };
            let panel = if selected < children.len() { Some(children.swap_remove(selected)) } else { None };
            div().flex().flex_col().gap_2().child(bar).children(panel).into_any_element()
        }
        // value: open or not; the child views are the header, which toggles it, and the content.
        COLLAPSIBLE => {
            let open = n.value.as_ref() == "true";
            let mut parts = children.into_iter();
            let header = div()
                .id(("collapsible-header", id as usize))
                .cursor_pointer()
                .on_click(move |_, _, _| report(id, !open))
                .children(parts.next());
            let mut c = Collapsible::new().open(open).child(header);
            if let Some(content) = parts.next() {
                c = c.content(content);
            }
            c.into_any_element()
        }
        // props: count, item.<i> (titles), multiple, bordered; value: the open indices, comma-separated; the child views are the
        // panels, one per item.
        ACCORDION => {
            let open: Vec<usize> = n.value.split(',').filter_map(|i| i.trim().parse().ok()).collect();
            let titles = items(n);
            let mut a = Accordion::new(eid).multiple(flag(n, "multiple")).bordered(flag(n, "bordered"));
            for (i, panel) in children.into_iter().enumerate() {
                let title = titles.get(i).cloned().unwrap_or_default();
                let is_open = open.contains(&i);
                a = a.item(move |item| item.title(title).open(is_open).child(panel));
            }
            a.on_toggle_click(move |open, _, _| {
                report(id, open.iter().map(|i| i.to_string()).collect::<Vec<_>>().join(","))
            })
            .into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// A slider's state, the value version it last applied from its node, and its subscription.
struct SliderSlot {
    state: Entity<SliderState>,
    applied: u64,
    _changes: Subscription,
}

thread_local! {
    static SLIDERS: RefCell<HashMap<u64, SliderSlot>> = RefCell::new(HashMap::new());
}

fn slider_state(id: u64, n: &Node, window: &mut Window, cx: &mut App) -> Entity<SliderState> {
    let value: f32 = n.value.parse().unwrap_or(0.);
    let existing = SLIDERS.with_borrow(|m| m.get(&id).map(|s| (s.state.clone(), s.applied)));
    match existing {
        Some((state, applied)) => {
            if applied != n.value_version {
                state.update(cx, |s, cx| {
                    if s.value().start() != value {
                        s.set_value(value, window, cx);
                    }
                });
                SLIDERS.with_borrow_mut(|m| m.get_mut(&id).map(|s| s.applied = n.value_version));
            }
            state
        }
        None => {
            let (min, max, step) = (prop_or(n, "min", 0f32), prop_or(n, "max", 100f32), prop_or(n, "step", 1f32));
            let state = cx.new(|_| SliderState::new().min(min).max(max).step(step).default_value(value));
            let changes = cx.subscribe(&state, move |_, ev: &SliderEvent, _| {
                if let SliderEvent::Change(v) = ev {
                    report(id, v.start());
                }
            });
            SLIDERS.with_borrow_mut(|m| m.insert(id, SliderSlot { state: state.clone(), applied: n.value_version, _changes: changes }));
            state
        }
    }
}

/// Drops the state of every slider whose node is gone.
pub(super) fn retain(t: &Tree) {
    SLIDERS.with_borrow_mut(|m| m.retain(|id, _| t.nodes.get(id).is_some_and(|n| n.kind == KIND_WIDGET && n.widget == SLIDER)));
}
