//! Command menus and palettes, shimmering text, copy buttons, live regions and chat markers.
//!
//! A command menu or palette keeps its gpui-component `CommandState` per node id in data.rs's store, and reports what the user
//! does with `fire_text(id, EVENT_CHANGE, ..)` as one of: `run <item>` (the item's index in the order Scala gave them),
//! `cancel` (Escape on an empty query), or, for a palette, `open true` and `open false`. A copy button reports `copied` once
//! it has put its text on the clipboard.

use gpui::{AnyElement, App, ElementId, Entity, IntoElement, ParentElement, SharedString, Window, div, px};
use gpui_component::clipboard::Clipboard;
use gpui_component::command::{Command, CommandGroup, CommandItem, CommandState};
use gpui_component::live_region::LiveRegion;
use gpui_component::marker::{Marker, MarkerAlignment, MarkerContent, MarkerLoadingStyle, MarkerVariant};
use gpui_component::shimmer::ShimmerText;
use gpui_component::WindowExt;

use super::super::{EVENT_CHANGE, Node, fire_text};
use super::data::{note, seen, state};
use super::{flag, prop, prop_or};

pub(super) const COMMAND_MENU: u32 = 110;
pub(super) const COMMAND_PALETTE: u32 = 111;
pub(super) const SHIMMER: u32 = 115;
pub(super) const COPY_BUTTON: u32 = 116;
pub(super) const LIVE_REGION: u32 = 117;
pub(super) const MARKER: u32 = 118;

fn report(id: u64, event: impl AsRef<str>) {
    fire_text(id, EVENT_CHANGE, event.as_ref());
}

/// A command menu's items, from props `count`, `item.<i>` (the labels), `keywords.<i>` (more words to search by, separated by
/// spaces) and `group.<i>` (the heading of the group the item is in; consecutive items with the same heading form one group).
#[derive(Clone)]
struct Commands {
    groups: Vec<(SharedString, Vec<(SharedString, SharedString)>)>,
}

impl Commands {
    fn of(n: &Node) -> Self {
        let mut groups: Vec<(SharedString, Vec<(SharedString, SharedString)>)> = Vec::new();
        for i in 0..prop_or(n, "count", 0usize) {
            let text = |name: &str| prop(n, &format!("{name}.{i}")).cloned().unwrap_or_default();
            let (heading, item) = (text("group"), (text("item"), text("keywords")));
            match groups.last_mut() {
                Some((h, items)) if *h == heading => items.push(item),
                _ => groups.push((heading, vec![item])),
            }
        }
        Commands { groups }
    }

    /// The item at `row` of group `section`, as its index in the order Scala gave the items.
    fn index(&self, section: usize, row: usize) -> usize {
        self.groups.iter().take(section).map(|(_, items)| items.len()).sum::<usize>() + row
    }

    fn menu(&self, id: u64, state: &Entity<CommandState>, placeholder: SharedString, height: f32) -> Command {
        let mut c = Command::new(state).placeholder(placeholder).max_h(px(height));
        for (heading, items) in &self.groups {
            let mut g = CommandGroup::new();
            if !heading.is_empty() {
                g = g.label(heading.clone());
            }
            for (label, keywords) in items {
                let words: Vec<SharedString> = keywords.split(' ').filter(|w| !w.is_empty()).map(|w| w.to_string().into()).collect();
                g = g.item(CommandItem::new().label(label.clone()).keywords(words));
            }
            c = c.group(g);
        }
        let commands = self.clone();
        c.on_confirm(move |ix, _, _| report(id, format!("run {}", commands.index(ix.section, ix.row))))
            .on_cancel(move |_, _| report(id, "cancel"))
    }
}

pub(super) fn build(id: u64, n: &Node, _children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        // props: count, item.<i>, keywords.<i>, group.<i>, placeholder, height (the most the list grows to).
        COMMAND_MENU => {
            let (state, _) = state(id, n, window, cx, |window, cx| CommandState::new(window, cx), |_, _| None);
            Commands::of(n).menu(id, &state, placeholder(n), prop_or(n, "height", 300.)).into_any_element()
        }
        // The same props as a command menu; value: open or not. Opens the menu in a dialog, with the search field focused.
        COMMAND_PALETTE => {
            let (state, _) = state(id, n, window, cx, |window, cx| CommandState::new(window, cx), |_, _| None);
            let open = n.value.as_ref() == "true";
            let was = seen(id, "open").is_some_and(|o| o.as_ref() == "true");
            if open != was {
                note(id, "open", open.to_string().into());
                let (commands, placeholder, height) = (Commands::of(n), placeholder(n), prop_or(n, "height", 300.));
                window.defer(cx, move |window, cx| {
                    if open {
                        let focus = state.clone();
                        window.open_dialog(cx, move |dialog, _, _| {
                            dialog
                                .close_button(false)
                                .on_close(move |_, _, _| {
                                    note(id, "open", "false".into());
                                    report(id, "open false")
                                })
                                .child(commands.menu(id, &state, placeholder.clone(), height))
                        });
                        focus.update(cx, |s, cx| s.focus(window, cx));
                    } else {
                        window.close_dialog(cx);
                    }
                });
            }
            div().into_any_element()
        }
        // text: the text that shimmers.
        SHIMMER => ShimmerText::new(n.text.clone()).id(ElementId::Integer(id)).into_any_element(),
        // text: what it copies; props: label, tooltip.
        COPY_BUTTON => {
            let mut c = Clipboard::new(ElementId::Integer(id)).value(n.text.clone()).on_copied(move |_, _, _| report(id, "copied"));
            if let Some(l) = prop(n, "label") {
                c = c.label(l.clone());
            }
            if let Some(t) = prop(n, "tooltip") {
                c = c.tooltip(t.clone());
            }
            c.into_any_element()
        }
        // text: what it shows and announces; props: assertive.
        LIVE_REGION => {
            let r = LiveRegion::new(ElementId::Integer(id), n.text.clone());
            if flag(n, "assertive") { r.assertive() } else { r }.into_any_element()
        }
        // text: the marker's text; props: variant (plain, separator, border), align (start, center, end), loading, shimmer
        // (shimmer the text while loading, rather than show a spinner).
        MARKER => {
            let variant = match prop(n, "variant").map(|v| v.as_ref()) {
                Some("separator") => MarkerVariant::Separator,
                Some("border") => MarkerVariant::Border,
                _ => MarkerVariant::Plain,
            };
            let mut m = Marker::new()
                .id(ElementId::Integer(id))
                .with_variant(variant)
                .loading(flag(n, "loading"))
                .with_loading_style(if flag(n, "shimmer") { MarkerLoadingStyle::Shimmer } else { MarkerLoadingStyle::Spinner })
                .content(MarkerContent::new().text(n.text.clone()));
            m = match prop(n, "align").map(|a| a.as_ref()) {
                Some("center") => m.alignment(MarkerAlignment::Center),
                Some("end") => m.alignment(MarkerAlignment::End),
                Some("start") => m.alignment(MarkerAlignment::Start),
                _ => m,
            };
            m.into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

fn placeholder(n: &Node) -> SharedString {
    prop(n, "placeholder").cloned().unwrap_or_default()
}
