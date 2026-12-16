//! Display widgets: alerts, badges, separators, spinners, skeletons, keys, links, avatars, breadcrumbs, description lists,
//! empty states and group boxes. Each reads the node's text, props (named below) and child views.

use gpui::{AnyElement, ElementId, IntoElement, ParentElement, Styled, px};
use gpui_component::alert::{Alert, AlertVariant};
use gpui_component::avatar::Avatar;
use gpui_component::badge::Badge;
use gpui_component::breadcrumb::{Breadcrumb, BreadcrumbItem};
use gpui_component::description_list::DescriptionList;
use gpui_component::empty::{Empty, EmptyContent, EmptyDescription, EmptyHeader, EmptyTitle};
use gpui_component::group_box::GroupBox;
use gpui_component::kbd::Kbd;
use gpui_component::link::Link;
use gpui_component::separator::Separator;
use gpui_component::skeleton::Skeleton;
use gpui_component::spinner::Spinner;

use super::super::{EVENT_CHANGE, EVENT_CLICK, LISTEN_CLICK, Node, fire, fire_text};
use super::{flag, prop, prop_or};

pub(super) const ALERT: u32 = 8;
pub(super) const BADGE: u32 = 9;
pub(super) const SEPARATOR: u32 = 10;
pub(super) const SPINNER: u32 = 11;
pub(super) const SKELETON: u32 = 12;
pub(super) const KBD: u32 = 13;
pub(super) const LINK: u32 = 14;
pub(super) const AVATAR: u32 = 15;
pub(super) const BREADCRUMB: u32 = 16;
pub(super) const DESCRIPTION_LIST: u32 = 17;
pub(super) const EMPTY: u32 = 18;
pub(super) const GROUP_BOX: u32 = 19;

pub(super) fn build(id: u64, n: &Node, children: Vec<AnyElement>) -> Option<AnyElement> {
    let el = match n.widget {
        // text: the message; props: title, variant (info, success, warning, error), banner; a click on close if listened.
        ALERT => {
            let variant = match prop(n, "variant").map(|v| v.as_ref()) {
                Some("info") => AlertVariant::Info,
                Some("success") => AlertVariant::Success,
                Some("warning") => AlertVariant::Warning,
                Some("error") => AlertVariant::Error,
                _ => AlertVariant::Default,
            };
            let mut a = Alert::new(ElementId::Integer(id), n.text.clone()).with_variant(variant);
            if let Some(t) = prop(n, "title") {
                a = a.title(t.clone());
            }
            if flag(n, "banner") {
                a = a.banner();
            }
            if n.listeners & LISTEN_CLICK != 0 {
                a = a.on_close(move |_, _, _| fire(id, EVENT_CLICK));
            }
            a.into_any_element()
        }
        // The child view, with a count (props count, max) or a dot (dot).
        BADGE => {
            let mut b = Badge::new();
            if flag(n, "dot") {
                b = b.dot();
            } else {
                b = b.count(prop_or(n, "count", 0usize)).max(prop_or(n, "max", 99usize));
            }
            b.children(children).into_any_element()
        }
        // text: an optional label; props: vertical, dashed.
        SEPARATOR => {
            let mut s = if flag(n, "vertical") { Separator::vertical() } else { Separator::horizontal() };
            if flag(n, "dashed") {
                s = s.dashed();
            }
            if !n.text.is_empty() {
                s = s.label(n.text.clone());
            }
            s.into_any_element()
        }
        SPINNER => Spinner::new().into_any_element(),
        // props: width and height in pixels, secondary.
        SKELETON => {
            let s = Skeleton::new().w(px(prop_or(n, "width", 120.))).h(px(prop_or(n, "height", 16.)));
            (if flag(n, "secondary") { s.secondary() } else { s }).into_any_element()
        }
        // text: the key or keys, such as "⌘K".
        KBD => Kbd::label(n.text.clone()).into_any_element(),
        // text: the label; props: href (opened in the browser); a click if listened.
        LINK => {
            let mut l = Link::new(ElementId::Integer(id)).child(n.text.clone());
            if let Some(h) = prop(n, "href") {
                l = l.href(h.clone());
            }
            if n.listeners & LISTEN_CLICK != 0 {
                l = l.on_click(move |_, _, _| fire(id, EVENT_CLICK));
            }
            l.into_any_element()
        }
        // props: name (shown as initials), src (an image URL).
        AVATAR => {
            let mut a = Avatar::new();
            if let Some(name) = prop(n, "name") {
                a = a.name(name.clone());
            }
            if let Some(src) = prop(n, "src") {
                a = a.src(src.to_string());
            }
            a.into_any_element()
        }
        // props: count, item.<i> (labels); a click on item i reports i.
        BREADCRUMB => {
            let items = (0..prop_or(n, "count", 0usize)).map(|i| {
                let label = prop(n, &format!("item.{i}")).cloned().unwrap_or_default();
                BreadcrumbItem::new(label).on_click(move |_, _, _| fire_text(id, EVENT_CHANGE, &i.to_string()))
            });
            Breadcrumb::new().id(ElementId::Integer(id)).children(items).into_any_element()
        }
        // props: label.<i>, one for each child view, which is that item's value; columns, bordered, vertical.
        DESCRIPTION_LIST => {
            let mut d = if flag(n, "vertical") { DescriptionList::vertical() } else { DescriptionList::horizontal() };
            d = d.columns(prop_or(n, "columns", 1usize)).bordered(flag(n, "bordered"));
            for (i, value) in children.into_iter().enumerate() {
                let label = prop(n, &format!("label.{i}")).cloned().unwrap_or_default();
                d = d.item(label, value, 1);
            }
            d.into_any_element()
        }
        // text: the title; props: description; the child views under them, such as an action button.
        EMPTY => {
            let mut header = EmptyHeader::new().title(EmptyTitle::new().child(n.text.clone()));
            if let Some(d) = prop(n, "description") {
                header = header.description(EmptyDescription::new().child(d.clone()));
            }
            let mut e = Empty::new().header(header);
            if !children.is_empty() {
                e = e.content(EmptyContent::new().children(children));
            }
            e.into_any_element()
        }
        // text: the title; the child views inside.
        GROUP_BOX => {
            let mut g = GroupBox::new().id(ElementId::Integer(id));
            if !n.text.is_empty() {
                g = g.title(n.text.clone());
            }
            g.children(children).into_any_element()
        }
        _ => return None,
    };
    Some(el)
}
