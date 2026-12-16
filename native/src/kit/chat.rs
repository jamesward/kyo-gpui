//! Chat: bubbles, messages, attachments and a scroller of messages that follows the newest.
//!
//! Bubbles and messages place their child views (built by lib.rs) in gpui-component's slots. An attachment reports a click on
//! its card, remove or retry control with `fire_text(id, EVENT_CHANGE, "click" | "remove" | "retry")`. A message scroller's rows
//! are its child nodes, built on demand as they scroll into view; it keeps its state in data.rs's store.

use gpui::{AnyElement, App, Axis, ElementId, IntoElement, ParentElement, SharedString, Styled, Window, div, px};
use gpui_component::attachment::{
    Attachment, AttachmentContent, AttachmentDescription, AttachmentMedia, AttachmentStatus, AttachmentTitle,
};
use gpui_component::bubble::{Bubble, BubbleVariant};
use gpui_component::message::{Message, MessageAlignment, MessageAvatar, MessageContent, MessageFooter, MessageHeader};
use gpui_component::message_scroller::{MessageScroller, MessageScrollerState};
use gpui_component::{Icon, IconName};

use super::super::{EVENT_CHANGE, Node, build_node, fire_text};
use super::data::{note, seen, state};
use super::{flag, prop, prop_or};

pub(super) const CHAT_BUBBLE: u32 = 105;
pub(super) const CHAT_MESSAGE: u32 = 106;
pub(super) const ATTACHMENT: u32 = 107;
pub(super) const MESSAGE_SCROLLER: u32 = 108;

/// Whether the widget builds its child views itself, on demand, rather than taking them built.
pub(super) fn builds_own_children(widget: u32) -> bool {
    widget == MESSAGE_SCROLLER
}

/// Prop `side`: `end` (the trailing edge, as for the user's own messages) or, by default, `start`.
fn alignment(n: &Node) -> MessageAlignment {
    if prop(n, "side").is_some_and(|s| s.as_ref() == "end") { MessageAlignment::End } else { MessageAlignment::Start }
}

fn variant(n: &Node) -> BubbleVariant {
    match prop(n, "variant").map(|v| v.as_ref()) {
        Some("secondary") => BubbleVariant::Secondary,
        Some("muted") => BubbleVariant::Muted,
        Some("tinted") => BubbleVariant::Tinted,
        Some("outline") => BubbleVariant::Outline,
        Some("ghost") => BubbleVariant::Ghost,
        Some("destructive") => BubbleVariant::Destructive,
        _ => BubbleVariant::Filled,
    }
}

fn status(n: &Node) -> AttachmentStatus {
    match prop(n, "status").map(|s| s.as_ref()) {
        Some("pending") => AttachmentStatus::Pending,
        Some("uploading") => AttachmentStatus::Uploading,
        Some("processing") => AttachmentStatus::Processing,
        Some("failed") => AttachmentStatus::Failed,
        _ => AttachmentStatus::Complete,
    }
}

pub(super) fn build(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        // props: variant, side; the child views are the bubble's content.
        CHAT_BUBBLE => Bubble::new().alignment(alignment(n)).with_variant(variant(n)).children(children).into_any_element(),
        // props: side, avatar, header, footer (whether each slot is given); the child views: the avatar, the header, the
        // content and the footer, those given, in that order.
        CHAT_MESSAGE => {
            let mut slots = children.into_iter();
            let avatar = if flag(n, "avatar") { slots.next() } else { None };
            let header = if flag(n, "header") { slots.next() } else { None };
            let content = slots.next();
            let footer = slots.next();
            let mut m = Message::new().id(ElementId::Integer(id)).alignment(alignment(n));
            if let Some(a) = avatar {
                m = m.avatar_slot(MessageAvatar::new().child(a));
            }
            if let Some(h) = header {
                m = m.header(MessageHeader::new().child(h));
            }
            if let Some(c) = content {
                m = m.content(MessageContent::new().child(c));
            }
            if let Some(f) = footer {
                m = m.footer(MessageFooter::new().child(f));
            }
            m.into_any_element()
        }
        // text: the title; props: description, status, progress (0 to 100), src (an image to preview), vertical, clickable,
        // removable, retryable.
        ATTACHMENT => {
            let status = status(n);
            let mut content = AttachmentContent::new().title(AttachmentTitle::new(n.text.clone()));
            if let Some(d) = prop(n, "description") {
                content = content.description(AttachmentDescription::new(d.clone()));
            }
            let media = match prop(n, "src") {
                Some(src) => AttachmentMedia::new().src(src.to_string()),
                None => AttachmentMedia::new().child(Icon::new(IconName::File)),
            };
            let mut a = Attachment::new()
                .id(ElementId::Integer(id))
                .status(status)
                .axis(if flag(n, "vertical") { Axis::Vertical } else { Axis::Horizontal })
                .media(media)
                .content(content);
            if let Some(p) = prop(n, "progress").and_then(|p| p.parse().ok()) {
                a = a.progress(p);
            }
            if flag(n, "clickable") {
                a = a.on_click(move |_, _, _| fire_text(id, EVENT_CHANGE, "click"));
            }
            if flag(n, "removable") {
                a = a.on_remove(move |_, _, _| fire_text(id, EVENT_CHANGE, "remove"));
            }
            if flag(n, "retryable") {
                a = a.on_retry(move |_, _, _| fire_text(id, EVENT_CHANGE, "retry"));
            }
            a.into_any_element()
        }
        // props: height; the child nodes are the rows, oldest first.
        MESSAGE_SCROLLER => {
            let rows = n.children.clone();
            let (state, _) = state(id, n, window, cx, |_, cx| MessageScrollerState::new(rows.len(), cx), |_, _| None);
            let ids: SharedString = rows.iter().map(|r| r.to_string()).collect::<Vec<_>>().join(",").into();
            if seen(id, "rows").is_some_and(|before| before != ids) {
                let count = rows.len();
                state.update(cx, |s, cx| {
                    // New rows at the end keep the list where it is, or at the newest when it's following them.
                    let before = s.item_count();
                    if count >= before {
                        s.remeasure_items(0..before, cx);
                        s.append(count - before, cx);
                    } else {
                        s.reset(count, cx);
                    }
                });
            }
            note(id, "rows", ids);
            let scroller = MessageScroller::new(ElementId::Integer(id), state, move |ix, window, cx| match rows.get(ix) {
                Some(r) => build_node(*r, window, cx),
                None => div().into_any_element(),
            });
            div().w_full().h(px(prop_or(n, "height", 320.))).child(scroller.size_full()).into_any_element()
        }
        _ => return None,
    };
    Some(el)
}
