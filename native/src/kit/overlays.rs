//! Overlays: tooltips, popovers, hover cards, dropdown and context menus, dialogs, sheets and notifications.
//!
//! They render through gpui-component's `Root`, outside the node tree, so their content is built from the tree on demand
//! (`build_node`). Dialogs, sheets and notifications are opened and closed from the frame that sees the node's state change,
//! deferred to after the frame, since the Root they live in is being drawn.

use std::cell::RefCell;
use std::collections::HashMap;

use gpui::{AnyElement, App, ElementId, InteractiveElement, IntoElement, ParentElement, StatefulInteractiveElement, Window, div};
use gpui_component::WindowExt;
use gpui_component::button::Button;
use gpui_component::hover_card::HoverCard;
use gpui_component::menu::{ContextMenuExt, DropdownMenu, PopupMenu, PopupMenuItem};
use gpui_component::notification::Notification;
use gpui_component::popover::Popover;
use gpui_component::tooltip::Tooltip;
use gpui_component::Placement;

use super::super::{EVENT_CHANGE, Node, build_node, fire_text};
use super::{prop, prop_or};

pub(super) const TOOLTIP: u32 = 27;
pub(super) const POPOVER: u32 = 28;
pub(super) const HOVER_CARD: u32 = 29;
pub(super) const DROPDOWN_MENU: u32 = 30;
pub(super) const CONTEXT_MENU: u32 = 31;
pub(super) const DIALOG: u32 = 32;
pub(super) const SHEET: u32 = 33;
pub(super) const NOTIFICATIONS: u32 = 34;

fn report(id: u64, value: impl ToString) {
    fire_text(id, EVENT_CHANGE, &value.to_string());
}

/// The menu items in props `count` and `item.<i>`.
fn menu_items(n: &Node) -> Vec<gpui::SharedString> {
    (0..prop_or(n, "count", 0usize)).map(|i| prop(n, &format!("item.{i}")).cloned().unwrap_or_default()).collect()
}

/// `items` added to `menu`; an item `-` is a separator. Clicking item i reports i.
fn menu(id: u64, items: &[gpui::SharedString], mut menu: PopupMenu) -> PopupMenu {
    for (i, label) in items.iter().enumerate() {
        menu = if label.as_ref() == "-" {
            menu.separator()
        } else {
            menu.item(PopupMenuItem::new(label.clone()).on_click(move |_, _, _| report(id, i)))
        };
    }
    menu
}

/// Overlays opened from the node tree: which dialog or sheet nodes are open, and how many notifications each node has pushed.
#[derive(Default)]
struct Opened {
    dialogs: HashMap<u64, bool>,
    sheet: Option<u64>,
    pushed: HashMap<u64, usize>,
}

thread_local! {
    static OPENED: RefCell<Opened> = RefCell::new(Opened::default());
}

pub(super) fn build(id: u64, n: &Node, mut children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let eid = ElementId::Integer(id);
    let el = match n.widget {
        // text: the tooltip; the child view, which shows it on hover.
        TOOLTIP => {
            let text = n.text.clone();
            div()
                .id(eid)
                .tooltip(move |window, cx| Tooltip::new(text.clone()).build(window, cx))
                .children(children)
                .into_any_element()
        }
        // text: the trigger button's label; value: open or not; the first child node is the content.
        POPOVER => {
            let content = n.children.first().copied();
            Popover::new(eid)
                .trigger(Button::new(("popover-trigger", id as usize)).label(n.text.clone()))
                .open(n.value.as_ref() == "true")
                .on_open_change(move |open, _, _| report(id, open))
                .content(move |_, window, cx| match content {
                    Some(c) => build_node(c, window, cx),
                    None => div().into_any_element(),
                })
                .into_any_element()
        }
        // The first child view is the trigger, the second node the card that shows while the pointer is over it.
        HOVER_CARD => {
            let content = n.children.get(1).copied();
            let trigger = if children.is_empty() { div().into_any_element() } else { children.remove(0) };
            HoverCard::new(eid)
                .trigger(trigger)
                .content(move |_, window, cx| match content {
                    Some(c) => build_node(c, window, cx),
                    None => div().into_any_element(),
                })
                .into_any_element()
        }
        // text: the button's label; props: count, item.<i>.
        DROPDOWN_MENU => {
            let items = menu_items(n);
            Button::new(eid)
                .label(n.text.clone())
                .dropdown_menu(move |m, _, _| menu(id, &items, m))
                .into_any_element()
        }
        // The child view, which opens the menu (props count, item.<i>) on a right click.
        CONTEXT_MENU => {
            let items = menu_items(n);
            div()
                .id(eid)
                .children(children)
                .context_menu(move |m, _, _| menu(id, &items, m))
                .into_any_element()
        }
        // value: open or not; props: title; the first child node is the body, an optional second the footer.
        DIALOG => {
            let open = n.value.as_ref() == "true";
            let was = OPENED.with_borrow(|o| o.dialogs.get(&id).copied().unwrap_or(false));
            if open != was {
                OPENED.with_borrow_mut(|o| o.dialogs.insert(id, open));
                let (title, body, footer) = (prop(n, "title").cloned(), n.children.first().copied(), n.children.get(1).copied());
                window.defer(cx, move |window, cx| {
                    if open {
                        window.open_dialog(cx, move |dialog, window, cx| {
                            // Closed by the user: noted first, so the frame that sees the ref turn false doesn't close another dialog.
                            let mut d = dialog.on_close(move |_, _, _| {
                                OPENED.with_borrow_mut(|o| o.dialogs.insert(id, false));
                                report(id, false)
                            });
                            if let Some(t) = title.clone() {
                                d = d.title(t);
                            }
                            if let Some(b) = body {
                                d = d.child(build_node(b, window, cx));
                            }
                            if let Some(f) = footer {
                                d = d.footer(build_node(f, window, cx));
                            }
                            d
                        });
                    } else {
                        window.close_dialog(cx);
                    }
                });
            }
            div().into_any_element()
        }
        // value: open or not; props: title, placement (left, right, top, bottom); the first child node is the body.
        SHEET => {
            let open = n.value.as_ref() == "true";
            let was = OPENED.with_borrow(|o| o.sheet == Some(id));
            if open != was {
                OPENED.with_borrow_mut(|o| o.sheet = if open { Some(id) } else { None });
                let title = prop(n, "title").cloned();
                let body = n.children.first().copied();
                let placement = match prop(n, "placement").map(|p| p.as_ref()) {
                    Some("left") => Placement::Left,
                    Some("top") => Placement::Top,
                    Some("bottom") => Placement::Bottom,
                    _ => Placement::Right,
                };
                window.defer(cx, move |window, cx| {
                    if open {
                        window.open_sheet_at(placement, cx, move |sheet, window, cx| {
                            let mut s = sheet.on_close(move |_, _, _| {
                                OPENED.with_borrow_mut(|o| o.sheet = None);
                                report(id, false)
                            });
                            if let Some(t) = title.clone() {
                                s = s.title(t);
                            }
                            if let Some(b) = body {
                                s = s.child(build_node(b, window, cx));
                            }
                            s
                        });
                    } else {
                        window.close_sheet(cx);
                    }
                });
            }
            div().into_any_element()
        }
        // props: count, note.<i>.message, note.<i>.title, note.<i>.kind (info, success, warning, error). Each new note is pushed
        // once.
        NOTIFICATIONS => {
            let count = prop_or(n, "count", 0usize);
            let pushed = OPENED.with_borrow(|o| o.pushed.get(&id).copied().unwrap_or(0));
            if count > pushed {
                OPENED.with_borrow_mut(|o| o.pushed.insert(id, count));
                let notes: Vec<Notification> = (pushed..count)
                    .map(|i| {
                        let message = prop(n, &format!("note.{i}.message")).cloned().unwrap_or_default();
                        let mut note = match prop(n, &format!("note.{i}.kind")).map(|k| k.as_ref()) {
                            Some("success") => Notification::success(message),
                            Some("warning") => Notification::warning(message),
                            Some("error") => Notification::error(message),
                            _ => Notification::info(message),
                        };
                        if let Some(t) = prop(n, &format!("note.{i}.title")) {
                            note = note.title(t.clone());
                        }
                        note
                    })
                    .collect();
                window.defer(cx, move |window, cx| {
                    for note in notes {
                        window.push_notification(note, cx);
                    }
                });
            }
            div().into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// Forgets overlays whose nodes are gone, so a new node with a reused id starts closed.
pub(super) fn retain(alive: impl Fn(u64) -> bool) {
    OPENED.with_borrow_mut(|o| {
        o.dialogs.retain(|id, _| alive(*id));
        o.pushed.retain(|id, _| alive(*id));
        if o.sheet.is_some_and(|id| !alive(id)) {
            o.sheet = None;
        }
    });
}
