//! The widgets beyond the first few, by code. Each group lives in its own file.

use gpui::{AnyElement, App, Window};

use super::super::Node;
use super::{chat, charts, controls, data, display, editor, forms, layout, misc, overlays, structure};

/// Builds the widget `n.widget` if it is one of these, else `None`.
pub(super) fn build(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    match n.widget {
        8..=19 => display::build(id, n, children),
        20..=26 => controls::build(id, n, children, window, cx),
        27..=34 => overlays::build(id, n, children, window, cx),
        35..=49 => forms::build(id, n, children, window, cx),
        50..=64 => data::build(id, n, children, window, cx),
        65..=73 => layout::build(id, n, children, window, cx),
        74..=89 => structure::build(id, n, children, window, cx),
        90..=99 => charts::build(id, n, children, cx),
        100..=104 => editor::build(id, n, children, window, cx),
        105..=109 => chat::build(id, n, children, window, cx),
        110..=129 => misc::build(id, n, children, window, cx),
        _ => None,
    }
}
