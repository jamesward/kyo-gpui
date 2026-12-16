//! Code and rich text: a code editor bound to a Scala `SignalRef[String]`, a diff of two texts, and Markdown.
//!
//! The editor and the diff keep their gpui-component state per node id in data.rs's store. The editor's value applies once per
//! `kg_widget_set_value`, and only when it differs from its text, so Scala echoing what the user typed leaves the caret alone;
//! each edit is reported with `fire_text(id, EVENT_CHANGE, text)`. Syntax highlighting is syntect's (gpui-component's `syntect`
//! feature), by language name or file extension.

use gpui::{AnyElement, App, Entity, IntoElement, ParentElement, SharedString, Styled, Window, div, px};
use gpui_component::diff::{Diff, DiffFile, DiffMode, DiffState};
use gpui_component::input::{Editor, EditorState, InputEvent};
use gpui_component::text::TextView;

use super::super::{EVENT_CHANGE, Node, fire_text};
use super::data::{changed, state};
use super::{flag, prop, prop_or};

pub(super) const CODE_EDITOR: u32 = 100;
pub(super) const DIFF_VIEW: u32 = 101;
pub(super) const MARKDOWN: u32 = 102;

fn text_prop(n: &Node, name: &str) -> SharedString {
    prop(n, name).cloned().unwrap_or_default()
}

pub(super) fn build(id: u64, n: &Node, _children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        // props: language, line_numbers, read_only, height; value: the text.
        CODE_EDITOR => {
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    EditorState::new(window, cx)
                        .language(text_prop(n, "language"))
                        .line_number(flag(n, "line_numbers"))
                        .default_value(n.value.clone())
                },
                move |s: &Entity<EditorState>, cx| {
                    Some(cx.subscribe(s, move |s, ev: &InputEvent, cx| {
                        if matches!(ev, InputEvent::Change) {
                            fire_text(id, EVENT_CHANGE, &s.read(cx).value());
                        }
                    }))
                },
            );
            // Both noted, so neither is seen again as new.
            let new_language = changed(id, n, "language");
            let new_numbers = changed(id, n, "line_numbers");
            let (value, language, numbers) = (n.value.clone(), text_prop(n, "language"), flag(n, "line_numbers"));
            state.update(cx, |s, cx| {
                if fresh && s.value() != value {
                    s.set_value(value, window, cx);
                }
                if new_language && s.language_name() != language {
                    s.set_highlighter(language, cx);
                }
                if new_numbers {
                    s.set_line_number(numbers, window, cx);
                }
            });
            Editor::new(&state).readonly(flag(n, "read_only")).h(px(prop_or(n, "height", 240.))).into_any_element()
        }
        // props: original, modified, path (which names the language), split, height.
        DIFF_VIEW => {
            let mode = |n: &Node| if flag(n, "split") { DiffMode::Split } else { DiffMode::Unified };
            let (state, _) = state(id, n, window, cx, |_, cx| DiffState::new(files(n), cx).with_mode(mode(n)), |_, _| None);
            let new_files = changed(id, n, "original") | changed(id, n, "modified") | changed(id, n, "path");
            let new_mode = changed(id, n, "split");
            let (files, mode) = (new_files.then(|| files(n)), mode(n));
            state.update(cx, |s, cx| {
                if let Some(f) = files {
                    s.set_files(f, cx);
                }
                if new_mode && s.mode() != mode {
                    s.set_mode(mode, cx);
                }
            });
            div().w_full().h(px(prop_or(n, "height", 240.))).child(Diff::new(&state)).into_any_element()
        }
        // text: the Markdown source; props: links (report a clicked link's URL rather than open it).
        MARKDOWN => {
            let t = TextView::markdown(gpui::ElementId::Integer(id), n.text.clone()).selectable(true);
            if flag(n, "links") { t.on_link_click(move |url, _, _, _| fire_text(id, EVENT_CHANGE, url)) } else { t }.into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// The diff of props `original` and `modified`, as one file at prop `path`, or nothing when they're the same.
fn files(n: &Node) -> Vec<DiffFile> {
    let path = match prop(n, "path") {
        Some(p) if !p.is_empty() => p.to_string(),
        _ => "text".to_string(),
    };
    let (old, new) = (text_prop(n, "original"), text_prop(n, "modified"));
    let diff = similar::TextDiff::from_lines(old.as_ref(), new.as_ref());
    let patch = diff.unified_diff().context_radius(3).header(&format!("a/{path}"), &format!("b/{path}")).to_string();
    if patch.is_empty() {
        return Vec::new();
    }
    // `similar` writes the patch, so it always parses; should it not, the diff shows as empty, with the reason on stderr.
    DiffFile::parse(&patch).unwrap_or_else(|e| {
        eprintln!("kyo-gpui-kit: can't show the diff of {path}: {e}");
        Vec::new()
    })
}
