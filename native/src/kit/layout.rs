//! Layout components: resizable panel groups, steppers, carousels, forms, toolbars, status bars, title bars, scroll areas and grid
//! layouts. Each reads the node's props (named below), value and child views, one slot each.
//!
//! The ones with state (a resizable group's sizes, a carousel's slide, a grid's areas) keep a gpui-component state entity per node
//! id in `data.rs`'s store, apply the node's value once per `kg_widget_set_value`, and report what the user does with
//! `fire_text(id, EVENT_CHANGE, ..)`.

use gpui::{AnyElement, App, Axis, ElementId, IntoElement, ParentElement, SharedString, Styled, Window, div, px, rems};
use gpui_component::carousel::{
    Carousel, CarouselContent, CarouselEvent, CarouselItem, CarouselNext, CarouselPagination, CarouselPaginationItem,
    CarouselPrevious, CarouselState,
};
use gpui_component::form::{Field, Form};
use gpui_component::grid_layout::{GridArea, GridItem, GridLayoutEvent, GridLayoutState, grid_layout};
use gpui_component::resizable::{ResizableState, h_resizable, resizable_panel, v_resizable};
use gpui_component::scroll::ScrollableElement;
use gpui_component::status_bar::StatusBar;
use gpui_component::stepper::{Stepper, StepperItem};
use gpui_component::toolbar::Toolbar;
use gpui_component::{TitleBar, v_flex};

use super::super::{EVENT_CHANGE, Node, fire_text};
use super::data::{note, seen, state};
use super::{flag, prop, prop_or};

pub(super) const RESIZABLE: u32 = 65;
pub(super) const STEPPER: u32 = 66;
pub(super) const CAROUSEL: u32 = 67;
pub(super) const FORM: u32 = 68;
pub(super) const TOOLBAR: u32 = 69;
pub(super) const STATUS_BAR: u32 = 70;
pub(super) const TITLE_BAR: u32 = 71;
pub(super) const SCROLL_AREA: u32 = 72;
pub(super) const GRID_LAYOUT: u32 = 73;

fn report(id: u64, event: impl AsRef<str>) {
    fire_text(id, EVENT_CHANGE, event.as_ref());
}

fn text(n: &Node, name: &str) -> Option<SharedString> {
    prop(n, name).filter(|v| !v.is_empty()).cloned()
}

pub(super) fn build(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let eid = ElementId::Integer(id);
    let el = match n.widget {
        // props: vertical, height, size.<i>, min.<i>, max.<i> (pixels, each optional); value: the panels' sizes, comma-separated,
        // or empty when Scala doesn't follow them. The child views are the panels. A drag reports `sizes <a>,<b>,..`.
        RESIZABLE => {
            let (state, fresh) = state(id, n, window, cx, |_, _| ResizableState::default(), |_, _| None);
            let wanted: Vec<f32> = n.value.split(',').filter_map(|s| s.trim().parse().ok()).collect();
            // The first frame lays the panels out at their sizes; later values resize them, as a drag would.
            let laid_out = seen(id, "laid-out").is_some();
            note(id, "laid-out", "true".into());
            if fresh && laid_out && !wanted.is_empty() {
                state.update(cx, |s, cx| {
                    for (ix, size) in wanted.iter().enumerate() {
                        if s.sizes().get(ix).is_some_and(|now| (f32::from(*now) - size).abs() > 0.5) {
                            s.resize_panel(ix, px(*size), window, cx);
                        }
                    }
                });
            }
            let panels = children.into_iter().enumerate().map(|(i, child)| {
                let mut p = resizable_panel();
                if let Some(size) = prop(n, &format!("size.{i}")).and_then(|s| s.parse::<f32>().ok()) {
                    p = p.size(px(size));
                }
                let min = prop_or(n, &format!("min.{i}"), 100f32);
                let max = prop(n, &format!("max.{i}")).and_then(|s| s.parse::<f32>().ok()).map(px).unwrap_or(gpui::Pixels::MAX);
                p.size_range(px(min)..max).child(child)
            });
            let group = if flag(n, "vertical") { v_resizable(eid) } else { h_resizable(eid) };
            let group = group.with_state(&state).children(panels).on_resize(move |state, _, cx| {
                let sizes: Vec<String> = state.read(cx).sizes().iter().map(|s| f32::from(*s).to_string()).collect();
                report(id, format!("sizes {}", sizes.join(",")));
            });
            div().w_full().h(px(prop_or(n, "height", 240.))).child(group).into_any_element()
        }
        // props: vertical; value: the current step. The child views are the steps' labels; a click on a step reports its index.
        STEPPER => {
            let items = children.into_iter().map(|c| StepperItem::new().child(c));
            let s = Stepper::new(eid)
                .selected_index(n.value.parse().unwrap_or(0))
                .items(items)
                .on_click(move |step, _, _| report(id, step.to_string()));
            (if flag(n, "vertical") { s.vertical() } else { s }).into_any_element()
        }
        // props: vertical, looping, height; value: the selected slide. The child views are the slides; the previous and next
        // buttons and the numbered dots below report the slide they select.
        CAROUSEL => {
            let count = children.len();
            let axis = if flag(n, "vertical") { Axis::Vertical } else { Axis::Horizontal };
            let looping = flag(n, "looping");
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |_, _| CarouselState::new(count).with_axis(axis).with_looping(looping),
                move |s, cx| cx.subscribe(s, move |_, ev: &CarouselEvent, _| match ev {
                    CarouselEvent::Change(ix) => report(id, ix.to_string()),
                }),
            );
            let selected = n.value.parse::<usize>().ok();
            state.update(cx, |s, cx| {
                s.set_item_count(count, cx);
                s.set_axis(axis, cx);
                s.set_looping(looping, cx);
                if let Some(ix) = selected.filter(|_| fresh)
                    && s.selected_index() != Some(ix)
                {
                    s.set_selected_index(ix, cx);
                }
            });
            let height = px(prop_or(n, "height", 200.));
            let slides = children
                .into_iter()
                .enumerate()
                .map(|(i, c)| CarouselItem::new(("slide", i), i, &state).child(c));
            let dots = (0..count).map(|i| CarouselPaginationItem::new(("dot", i), i, &state).child((i + 1).to_string()));
            let carousel = Carousel::new(eid, &state)
                .w_full()
                .h(height)
                .child(CarouselContent::new(&state).h(height).children(slides))
                .child(CarouselPrevious::new(&state))
                .child(CarouselNext::new(&state));
            // The previous and next buttons sit outside the slides, so leave room for them.
            v_flex().w_full().gap_2().child(div().px(px(56.)).child(carousel)).child(CarouselPagination::new().children(dots)).into_any_element()
        }
        // props: horizontal (labels beside fields), columns, label_width, footer (the last child view is the footer), and for each
        // field i: label.<i>, description.<i>, error.<i>, required.<i>, span.<i>. The other child views are the fields.
        FORM => {
            let mut f = if flag(n, "horizontal") { Form::horizontal() } else { Form::vertical() };
            f = f.columns(prop_or(n, "columns", 1usize)).label_width(px(prop_or(n, "label_width", 140.)));
            let mut children = children;
            let footer = if flag(n, "footer") { children.pop() } else { None };
            for (i, child) in children.into_iter().enumerate() {
                let mut field = Field::new().required(flag(n, &format!("required.{i}"))).col_span(prop_or(n, &format!("span.{i}"), 1u16));
                if let Some(label) = text(n, &format!("label.{i}")) {
                    field = field.label(label);
                }
                if let Some(d) = text(n, &format!("description.{i}")) {
                    field = field.description(d);
                }
                if let Some(e) = text(n, &format!("error.{i}")) {
                    field = field.error(e);
                }
                f = f.child(field.child(child));
            }
            if let Some(footer) = footer {
                f = f.footer(footer);
            }
            f.into_any_element()
        }
        // The child views, in a row.
        TOOLBAR => Toolbar::new(eid).contents(children).into_any_element(),
        // props: left, right (how many of the first and last child views are pinned to each end); the rest are the center.
        STATUS_BAR => {
            let (left, right) = (prop_or(n, "left", 0usize), prop_or(n, "right", 0usize));
            let center_end = children.len().saturating_sub(right).max(left);
            let mut bar = StatusBar::new();
            let mut center = Vec::new();
            for (i, c) in children.into_iter().enumerate() {
                if i < left {
                    bar = bar.left(c);
                } else if i < center_end {
                    center.push(c);
                } else {
                    bar = bar.right(c);
                }
            }
            bar.children(center).into_any_element()
        }
        // The child views, in a bar that moves the window when dragged. The window keeps its own buttons (its decorations).
        TITLE_BAR => TitleBar::new().window_controls(false).children(children).into_any_element(),
        // props: height, axis (vertical, horizontal, both); the child views scroll inside it.
        SCROLL_AREA => {
            let area = div().flex().w_full().h(px(prop_or(n, "height", 240.)));
            let area = match prop(n, "axis").map(|a| a.as_ref()) {
                Some("horizontal") => area.flex_row().overflow_x_scrollbar(),
                Some("both") => area.flex_col().overflow_scrollbar(),
                _ => area.flex_col().overflow_y_scrollbar(),
            };
            area.id(eid).children(children).into_any_element()
        }
        // props: columns, row_height (rems), editable; value: each item's area, `<col> <row> <col span> <row span>`, separated by
        // `;`. The child views are the items. A drag or resize reports `areas ..`, the same way.
        GRID_LAYOUT => {
            let columns = prop_or(n, "columns", 12usize);
            let editable = flag(n, "editable");
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |_, cx| GridLayoutState::new(cx).cols(columns).draggable(editable).resizable(editable),
                move |s, cx| cx.subscribe(s, move |_, ev: &GridLayoutEvent, _| {
                    if let GridLayoutEvent::Change(areas) = ev {
                        report(id, format!("areas {}", show_areas(areas)));
                    }
                }),
            );
            let wanted = parse_areas(&n.value);
            state.update(cx, |s, cx| {
                if s.column_count() != columns {
                    s.set_cols(columns, cx);
                }
                if s.is_draggable() != editable {
                    s.set_draggable(editable, cx);
                    s.set_resizable(editable, cx);
                }
                if fresh && show_areas(s.areas()) != show_areas(&wanted) {
                    s.set_areas(wanted, cx);
                }
            });
            let items = children.into_iter().enumerate().map(|(i, c)| GridItem::new(i.to_string()).child(c));
            div()
                .w_full()
                .child(grid_layout(eid, &state, cx).row_height(rems(prop_or(n, "row_height", 4.))).items(items))
                .into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// Areas as the node's value holds them, in item order; an area's id is its item's index.
fn parse_areas(value: &str) -> Vec<GridArea> {
    value
        .split(';')
        .filter(|a| !a.trim().is_empty())
        .enumerate()
        .map(|(i, a)| {
            let v: Vec<usize> = a.split_whitespace().filter_map(|x| x.parse().ok()).collect();
            let at = |k: usize, default: usize| v.get(k).copied().unwrap_or(default);
            GridArea::new(i.to_string()).col(at(0, 0)).row(at(1, 0)).col_span(at(2, 1).max(1)).row_span(at(3, 1).max(1))
        })
        .collect()
}

/// Areas in item order, as [`parse_areas`] reads them.
fn show_areas(areas: &[GridArea]) -> String {
    let mut sorted: Vec<&GridArea> = areas.iter().collect();
    sorted.sort_by_key(|a| a.id.parse::<usize>().unwrap_or(usize::MAX));
    sorted.iter().map(|a| format!("{} {} {} {}", a.col, a.row, a.col_span, a.row_span)).collect::<Vec<_>>().join(";")
}
