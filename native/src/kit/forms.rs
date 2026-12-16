//! Form inputs bound to a Scala `SignalRef`: textareas, number and one-time-code inputs, selects, comboboxes, color pickers,
//! calendars, date pickers and time fields.
//!
//! Each keeps its gpui-component state entity per node id, created on the first frame that shows the node and dropped once the
//! node is gone. The node's value is the state Scala holds: it applies once per `kg_widget_set_value`, and only when it differs
//! from what the widget shows, so Scala setting what the user just entered leaves the widget alone. A user's change is reported
//! with `fire_text(id, EVENT_CHANGE, value)`.

use std::cell::RefCell;
use std::collections::HashMap;

use gpui::{AnyElement, AnyEntity, App, AppContext, Entity, EventEmitter, IntoElement, SharedString, Subscription, Window};
use gpui_component::IndexPath;
use gpui_component::color_picker::{ColorPicker, ColorPickerEvent, ColorPickerState};
use gpui_component::combobox::{Combobox, ComboboxEvent, ComboboxState};
use gpui_component::input::{InputEvent, InputState, NumberInput, OtpEvent, OtpInput, OtpState, Textarea, TextareaState};
use gpui_component::searchable_list::{SearchableListItem, SearchableVec};
use gpui_component::select::{Select, SelectEvent, SelectState};
use gpui_component::calendar::{Calendar, CalendarEvent, CalendarState, Date};
use gpui_component::date_picker::{DatePicker, DatePickerEvent, DatePickerState};
use gpui_component::time_field::{HourCycle, TimeField, TimeFieldEvent, TimeFieldState, TimePrecision};
use gpui_component::Colorize;

use super::super::{EVENT_CHANGE, KIND_WIDGET, Node, Tree, fire_text};
use super::{flag, prop, prop_or};

pub(super) const TEXTAREA: u32 = 35;
pub(super) const NUMBER_INPUT: u32 = 36;
pub(super) const OTP_INPUT: u32 = 37;
pub(super) const SELECT: u32 = 38;
pub(super) const COMBOBOX: u32 = 39;
pub(super) const COLOR_PICKER: u32 = 40;
pub(super) const CALENDAR: u32 = 41;
pub(super) const DATE_PICKER: u32 = 42;
pub(super) const TIME_FIELD: u32 = 43;

fn report(id: u64, value: impl ToString) {
    fire_text(id, EVENT_CHANGE, &value.to_string());
}

/// One option of a select or combobox: its label, identified by its index.
#[derive(Clone)]
struct Choice {
    title: SharedString,
    ix: usize,
}

impl SearchableListItem for Choice {
    type Value = usize;

    fn title(&self) -> SharedString {
        self.title.clone()
    }

    fn value(&self) -> &usize {
        &self.ix
    }
}

/// The options in props `item.0` .. `item.<count - 1>`.
fn choices(n: &Node) -> SearchableVec<Choice> {
    let items = (0..prop_or(n, "count", 0usize))
        .map(|ix| Choice { title: prop(n, &format!("item.{ix}")).cloned().unwrap_or_default(), ix })
        .collect::<Vec<_>>();
    SearchableVec::new(items)
}

/// The selected indices in a comma-separated value.
fn indices(value: &str) -> Vec<IndexPath> {
    value.split(',').filter_map(|i| i.trim().parse().ok()).map(|i| IndexPath::default().row(i)).collect()
}

fn joined(values: &[usize]) -> String {
    values.iter().map(|i| i.to_string()).collect::<Vec<_>>().join(",")
}

/// A date as `YYYY-MM-DD`, or empty for none.
fn date_text(date: Date) -> String {
    date.start().map(|d| d.to_string()).unwrap_or_default()
}

fn placeholder(n: &Node) -> SharedString {
    prop(n, "placeholder").cloned().unwrap_or_default()
}

pub(super) fn build(id: u64, n: &Node, _children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        // props: placeholder, rows; value: the text.
        TEXTAREA => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    TextareaState::new(window, cx)
                        .placeholder(placeholder(n))
                        .rows(prop_or(n, "rows", 4usize))
                        .default_value(n.value.clone())
                },
                move |s: &Entity<TextareaState>, ev: &InputEvent, cx| {
                    if matches!(ev, InputEvent::Change) {
                        report(id, s.read(cx).value());
                    }
                },
                |s, value, window, cx| {
                    if s.value() != *value {
                        s.set_value(value.clone(), window, cx);
                    }
                },
            );
            Textarea::new(&state).into_any_element()
        }
        // props: placeholder, step, min, max; value: the number as text.
        NUMBER_INPUT => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let s = InputState::new(window, cx).placeholder(placeholder(n)).step(prop_or(n, "step", 1f64));
                    let s = match prop(n, "min").and_then(|v| v.parse().ok()) {
                        Some(min) => s.min(min),
                        None => s,
                    };
                    let s = match prop(n, "max").and_then(|v| v.parse().ok()) {
                        Some(max) => s.max(max),
                        None => s,
                    };
                    s.default_value(n.value.clone())
                },
                move |s: &Entity<InputState>, ev: &InputEvent, cx| {
                    if matches!(ev, InputEvent::Change) {
                        report(id, s.read(cx).value());
                    }
                },
                |s, value, window, cx| {
                    if s.value() != *value {
                        s.set_value(value.clone(), window, cx);
                    }
                },
            );
            NumberInput::new(&state).into_any_element()
        }
        // props: length, groups, masked; value: the digits entered.
        OTP_INPUT => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    OtpState::new(prop_or(n, "length", 6usize), window, cx)
                        .masked(flag(n, "masked"))
                        .default_value(n.value.clone())
                },
                move |s: &Entity<OtpState>, ev: &OtpEvent, cx| {
                    if matches!(ev, OtpEvent::Change) {
                        report(id, s.read(cx).value());
                    }
                },
                |s, value, window, cx| {
                    if s.value() != value {
                        s.set_value(value.clone(), window, cx);
                    }
                },
            );
            OtpInput::new(&state).groups(prop_or(n, "groups", 1usize)).into_any_element()
        }
        // props: count, item.<i>, placeholder, searchable; value: the selected index, or empty for none.
        SELECT => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let selected = indices(&n.value).first().copied();
                    SelectState::new(choices(n), selected, window, cx).searchable(flag(n, "searchable"))
                },
                move |_: &Entity<SelectState<SearchableVec<Choice>>>, ev: &SelectEvent<SearchableVec<Choice>>, _| {
                    let SelectEvent::Confirm(value) = ev;
                    report(id, value.map(|i| i.to_string()).unwrap_or_default());
                },
                |s, value, window, cx| {
                    let selected = indices(value).first().copied();
                    if s.selected_index(cx) != selected {
                        s.set_selected_index(selected, window, cx);
                    }
                },
            );
            Select::new(&state).placeholder(placeholder(n)).into_any_element()
        }
        // props: count, item.<i>, placeholder, multiple; value: the selected indices, comma-separated.
        COMBOBOX => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    ComboboxState::new(choices(n), indices(&n.value), window, cx)
                        .multiple(flag(n, "multiple"))
                        .searchable(true)
                },
                move |_: &Entity<ComboboxState<SearchableVec<Choice>>>, ev: &ComboboxEvent<SearchableVec<Choice>>, _| {
                    if let ComboboxEvent::Change(values) = ev {
                        report(id, joined(values));
                    }
                },
                |s, value, window, cx| {
                    let mut wanted: Vec<usize> = indices(value).iter().map(|i| i.row).collect();
                    let mut current = s.selected_values();
                    wanted.sort();
                    current.sort();
                    if wanted != current {
                        s.set_selected_indices(indices(value), window, cx);
                    }
                },
            );
            Combobox::new(&state).placeholder(placeholder(n)).into_any_element()
        }
        // props: label; value: the color as `#RRGGBB` or `#RRGGBBAA`.
        COLOR_PICKER => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let s = ColorPickerState::new(window, cx);
                    match gpui::Hsla::parse_hex(&n.value) {
                        Ok(c) => s.default_value(c),
                        Err(_) => s,
                    }
                },
                move |_: &Entity<ColorPickerState>, ev: &ColorPickerEvent, _| {
                    let ColorPickerEvent::Change(c) = ev;
                    if let Some(c) = c {
                        report(id, c.to_hex());
                    }
                },
                |s, value, window, cx| {
                    if let Ok(c) = gpui::Hsla::parse_hex(value) {
                        if s.value().map(|v| v.to_hex()) != Some(c.to_hex()) {
                            s.set_value(c, window, cx);
                        }
                    }
                },
            );
            let p = ColorPicker::new(&state);
            match prop(n, "label") {
                Some(label) => p.label(label.clone()),
                None => p,
            }
            .into_any_element()
        }
        // value: the selected date as `YYYY-MM-DD`, or empty for none.
        CALENDAR => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let mut s = CalendarState::new(window, cx);
                    s.set_date(Date::Single(n.value.parse().ok()), window, cx);
                    s
                },
                move |_: &Entity<CalendarState>, ev: &CalendarEvent, _| {
                    let CalendarEvent::Selected(date) = ev;
                    report(id, date_text(*date));
                },
                |s, value, window, cx| {
                    if date_text(s.date()) != value.as_ref() {
                        s.set_date(Date::Single(value.parse().ok()), window, cx);
                    }
                },
            );
            Calendar::new(&state).into_any_element()
        }
        // props: placeholder, cleanable; value: the selected date as `YYYY-MM-DD`, or empty for none.
        DATE_PICKER => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let mut s = DatePickerState::new(window, cx);
                    s.set_date(Date::Single(n.value.parse().ok()), window, cx);
                    s
                },
                move |_: &Entity<DatePickerState>, ev: &DatePickerEvent, _| {
                    let DatePickerEvent::Change(value) = ev;
                    report(id, date_text(value.date()));
                },
                |s, value, window, cx| {
                    if date_text(s.date()) != value.as_ref() {
                        s.set_date(Date::Single(value.parse().ok()), window, cx);
                    }
                },
            );
            DatePicker::new(&state).placeholder(placeholder(n)).cleanable(flag(n, "cleanable")).into_any_element()
        }
        // props: seconds, twelve_hour; value: the time as `HH:MM:SS`.
        TIME_FIELD => {
            let state = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let precision = if flag(n, "seconds") { TimePrecision::Second } else { TimePrecision::Minute };
                    let cycle = if flag(n, "twelve_hour") { HourCycle::H12 } else { HourCycle::H23 };
                    let mut s = TimeFieldState::new(window, cx).precision(precision).hour_cycle(cycle);
                    if let Ok(t) = n.value.parse() {
                        s.set_time(t, window, cx);
                    }
                    s
                },
                move |_: &Entity<TimeFieldState>, ev: &TimeFieldEvent, _| {
                    let TimeFieldEvent::Change(t) = ev;
                    report(id, t);
                },
                |s, value, window, cx| {
                    if let Ok(t) = value.parse() {
                        if s.time() != t {
                            s.set_time(t, window, cx);
                        }
                    }
                },
            );
            TimeField::new(&state).into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// A widget's state entity, the value version it last applied from its node, and its subscription.
struct Slot {
    state: AnyEntity,
    applied: u64,
    _changes: Subscription,
}

thread_local! {
    static STATES: RefCell<HashMap<u64, Slot>> = RefCell::new(HashMap::new());
}

/// The node's state entity: made by `create` on first use, with `on_event` subscribed to it, and with each new node value
/// handed to `apply`.
fn state<T: 'static + EventEmitter<E>, E: 'static>(
    id: u64,
    n: &Node,
    window: &mut Window,
    cx: &mut App,
    create: impl FnOnce(&mut Window, &mut gpui::Context<T>) -> T,
    on_event: impl Fn(&Entity<T>, &E, &mut App) + 'static,
    apply: impl FnOnce(&mut T, &SharedString, &mut Window, &mut gpui::Context<T>),
) -> Entity<T> {
    let existing = STATES.with_borrow(|m| m.get(&id).and_then(|s| Some((s.state.clone().downcast::<T>().ok()?, s.applied))));
    match existing {
        Some((state, applied)) => {
            if applied != n.value_version {
                let value = n.value.clone();
                state.update(cx, |s, cx| apply(s, &value, window, cx));
                STATES.with_borrow_mut(|m| m.get_mut(&id).map(|s| s.applied = n.value_version));
            }
            state
        }
        None => {
            let state = cx.new(|cx| create(window, cx));
            let changes = cx.subscribe(&state, move |s, ev: &E, cx| on_event(&s, ev, cx));
            let slot = Slot { state: state.clone().into_any(), applied: n.value_version, _changes: changes };
            STATES.with_borrow_mut(|m| m.insert(id, slot));
            state
        }
    }
}

/// Drops the state of every widget here whose node is gone.
pub(super) fn retain(t: &Tree) {
    STATES.with_borrow_mut(|m| {
        m.retain(|id, _| t.nodes.get(id).is_some_and(|n| n.kind == KIND_WIDGET && (TEXTAREA..=TIME_FIELD).contains(&n.widget)))
    });
}
