//! Structure components: sidebars, settings pages, dock areas and questionnaires. Each reads the node's props (named below), value
//! and child views, keeps its gpui-component state entity per node id in `data.rs`'s store, and reports what the user does with
//! `fire_text(id, EVENT_CHANGE, ..)`.
//!
//! Settings and dock areas build their child views themselves, on demand (`build_node`): a settings page shows only the fields of
//! the page on display, and a dock's panels are GPUI entities that render their own content.

use gpui::{
    AnyElement, App, AppContext, Context, ElementId, EventEmitter, FocusHandle, Focusable, IntoElement, ParentElement, Render,
    SharedString, Styled, Window, div, px,
};
use gpui_component::dock::{BasePanel, DockArea, DockLayout, DockPlacement, DockSkin, Panel, PanelEvent, panel_handle};
use gpui_component::questionnaire::{
    Questionnaire, QuestionnaireActions, QuestionnaireAnswer, QuestionnaireChoice, QuestionnaireChoiceDefinition, QuestionnaireChoices,
    QuestionnaireDescription, QuestionnaireError, QuestionnaireEvent, QuestionnaireItem, QuestionnaireItemDefinition,
    QuestionnaireNext, QuestionnairePrevious, QuestionnaireProgress, QuestionnaireState, QuestionnaireSubmit, QuestionnaireTitle,
};
use gpui_component::setting::{SelectIndex, SettingField, SettingGroup, SettingItem, SettingPage, Settings, SettingsState};
use gpui_component::sidebar::{Sidebar, SidebarGroup, SidebarMenu, SidebarMenuItem, SidebarToggleButton};
use gpui_component::h_flex;

use super::super::{EVENT_CHANGE, Node, build_node, fire_text};
use super::data::{note, seen, state};
use super::{flag, prop, prop_or};

pub(super) const SIDEBAR: u32 = 74;
pub(super) const SETTINGS: u32 = 75;
pub(super) const DOCK: u32 = 76;
pub(super) const QUESTIONNAIRE: u32 = 77;

/// Whether the widget builds its child views itself, on demand, rather than taking them built.
pub(super) fn builds_own_children(widget: u32) -> bool {
    widget == SETTINGS || widget == DOCK
}

fn report(id: u64, event: impl AsRef<str>) {
    fire_text(id, EVENT_CHANGE, event.as_ref());
}

fn text(n: &Node, name: &str) -> SharedString {
    prop(n, name).cloned().unwrap_or_default()
}

fn index(value: &str) -> Option<usize> {
    value.trim().parse().ok()
}

pub(super) fn build(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        SIDEBAR => sidebar(id, n, children),
        SETTINGS => settings(id, n, window, cx),
        DOCK => dock(id, n, window, cx),
        QUESTIONNAIRE => questionnaire(id, n, children, window, cx),
        _ => return None,
    };
    Some(el)
}

/// props: groups, group.<g> (the groups' labels), count, and for each item i in depth-first order: item.<i> (its label), depth.<i>
/// (0 for a group's items), in.<i> (its group); header, footer (whether the first child views are a header and a footer);
/// collapsible, collapsed, height. value: the selected item, or empty. A click on an item reports `select <i>`, and the toggle
/// button `collapsed true|false`.
fn sidebar(id: u64, n: &Node, children: Vec<AnyElement>) -> AnyElement {
    let count = prop_or(n, "count", 0usize);
    let selected = index(&n.value);
    let collapsed = flag(n, "collapsed");
    let depth = |i: usize| prop_or(n, &format!("depth.{i}"), 0usize);
    // The items from `*next` at `level`, each with the items nested under it.
    fn items(n: &Node, id: u64, selected: Option<usize>, next: &mut usize, count: usize, level: usize, depth: &dyn Fn(usize) -> usize) -> Vec<SidebarMenuItem> {
        let mut out = Vec::new();
        while *next < count && depth(*next) == level {
            let i = *next;
            *next += 1;
            let nested = items(n, id, selected, next, count, level + 1, depth);
            let mut item = SidebarMenuItem::new(text(n, &format!("item.{i}")))
                .id(("sidebar-item", i))
                .active(selected == Some(i))
                .on_click(move |_, _, _| report(id, format!("select {i}")));
            if !nested.is_empty() {
                item = item.default_open(true).children(nested);
            }
            out.push(item);
        }
        out
    }
    let mut next = 0;
    let groups: Vec<SidebarGroup<SidebarMenu>> = (0..prop_or(n, "groups", 0usize))
        .map(|g| {
            let start = next;
            while next < count && prop_or(n, &format!("in.{next}"), 0usize) == g {
                next += 1;
            }
            let mut cursor = start;
            let menu = items(n, id, selected, &mut cursor, next, 0, &depth);
            SidebarGroup::new(text(n, &format!("group.{g}"))).child(SidebarMenu::new().children(menu))
        })
        .collect();
    let mut slots = children.into_iter();
    let header = if flag(n, "header") { slots.next() } else { None };
    let footer = if flag(n, "footer") { slots.next() } else { None };
    let mut s = Sidebar::new(ElementId::Integer(id)).collapsible(flag(n, "collapsible")).collapsed(collapsed).children(groups);
    if flag(n, "collapsible") {
        let toggle = SidebarToggleButton::new().collapsed(collapsed).on_click(move |_, _, _| report(id, format!("collapsed {}", !collapsed)));
        s = s.header(h_flex().gap_2().child(toggle).children(header));
    } else if let Some(h) = header {
        s = s.header(h);
    }
    if let Some(f) = footer {
        s = s.footer(f);
    }
    let el = div().flex().flex_row();
    match prop(n, "height").and_then(|h| h.parse::<f32>().ok()) {
        Some(h) => el.h(px(h)),
        None => el.h_full(),
    }
    .child(s)
    .into_any_element()
}

/// props: pages, page.<p> (the pages' titles), groups, group.<g> (the groups' titles), on.<g> (a group's page), count, and for
/// each item i: item.<i> (its title), description.<i>, in.<i> (its group); searchable, height. The child views are the items'
/// fields. value: the page on display. Choosing another page in the sidebar reports `page <p>`.
fn settings(id: u64, n: &Node, window: &mut Window, cx: &mut App) -> AnyElement {
    let (state, fresh) = state(id, n, window, cx, |window, cx| SettingsState::new(window, cx), |_, _| None);
    // The settings report no page changes, so one that differs from the page this left them on last frame is the user's.
    let shown = state.read(cx).selected_index().page_ix;
    if seen(id, "page").is_some_and(|left| index(&left) != Some(shown)) {
        window.defer(cx, move |_, _| report(id, format!("page {shown}")));
    }
    if let Some(page) = index(&n.value).filter(|_| fresh)
        && page != shown
    {
        state.update(cx, |s, cx| s.set_selected_index(SelectIndex { page_ix: page, group_ix: None }, cx));
    }
    note(id, "page", state.read(cx).selected_index().page_ix.to_string().into());

    let count = prop_or(n, "count", 0usize);
    let groups = prop_or(n, "groups", 0usize);
    let pages = (0..prop_or(n, "pages", 0usize)).map(|p| {
        let page_groups = (0..groups).filter(|g| prop_or(n, &format!("on.{g}"), 0usize) == p).map(|g| {
            let items = (0..count).filter(|i| prop_or(n, &format!("in.{i}"), 0usize) == g).map(|i| {
                let field = n.children.get(i).copied();
                let mut item = SettingItem::new(
                    text(n, &format!("item.{i}")),
                    SettingField::render(move |_, window, cx| div().children(field.map(|f| build_node(f, window, cx)))),
                );
                if let Some(d) = prop(n, &format!("description.{i}")).filter(|d| !d.is_empty()) {
                    item = item.description(d.clone());
                }
                item
            });
            SettingGroup::new().title(text(n, &format!("group.{g}"))).items(items)
        });
        SettingPage::new(text(n, &format!("page.{p}"))).groups(page_groups)
    });
    let s = Settings::new(ElementId::Integer(id)).state(&state).searchable(flag(n, "searchable")).pages(pages);
    div().w_full().h(px(prop_or(n, "height", 400.))).child(s).into_any_element()
}

/// A dock panel showing one of the node's child views.
struct NodePanel {
    view: u64,
    title: SharedString,
    focus: FocusHandle,
}

impl BasePanel for NodePanel {
    fn panel_name(&self) -> &'static str {
        "KitPanel"
    }

    // Scala holds the panels, so the user rearranges them but doesn't close them.
    fn closable(&self, _: &App) -> bool {
        false
    }
}

impl Panel for NodePanel {
    fn title(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
        self.title.clone()
    }
}

impl EventEmitter<PanelEvent> for NodePanel {}

impl Focusable for NodePanel {
    fn focus_handle(&self, _: &App) -> FocusHandle {
        self.focus.clone()
    }
}

impl Render for NodePanel {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        div().size_full().child(build_node(self.view, window, cx))
    }
}

/// props: count, and for each panel i: title.<i>, side.<i> (center, left, right or bottom); height. The child views are the
/// panels' contents. Each side's panels are tabs; the user drags them between sides, resizes the sides and collapses them. The
/// layout is set when the dock is first shown, and again when its panels change.
fn dock(id: u64, n: &Node, window: &mut Window, cx: &mut App) -> AnyElement {
    let (area, _) = state(id, n, window, cx, |window, cx| DockArea::new(format!("dock-{id}"), None, window, cx).with_renderer(DockSkin::new(cx)), |_, _| None);
    let panels: Vec<(u64, SharedString, SharedString)> = n
        .children
        .iter()
        .enumerate()
        .map(|(i, view)| (*view, text(n, &format!("title.{i}")), text(n, &format!("side.{i}"))))
        .collect();
    let described: SharedString = panels.iter().map(|(v, t, s)| format!("{v}:{t}:{s}")).collect::<Vec<_>>().join(";").into();
    if seen(id, "panels").as_ref() != Some(&described) {
        note(id, "panels", described);
        area.update(cx, |a, cx| {
            for (placement, side) in [
                (DockPlacement::Center, "center"),
                (DockPlacement::Left, "left"),
                (DockPlacement::Right, "right"),
                (DockPlacement::Bottom, "bottom"),
            ] {
                let mut tabs = DockLayout::tabs();
                let mut any = false;
                for (view, title, s) in &panels {
                    let here = if side == "center" { !matches!(s.as_ref(), "left" | "right" | "bottom") } else { s.as_ref() == side };
                    if here {
                        let (view, title) = (*view, title.clone());
                        let panel = cx.new(|cx| NodePanel { view, title, focus: cx.focus_handle() });
                        tabs = tabs.panel_view(panel_handle(panel), cx);
                        any = true;
                    }
                }
                if any {
                    a.set_dock(placement, tabs, window, cx);
                } else if placement != DockPlacement::Center && a.has_dock(placement) {
                    a.remove_dock(placement, window, cx);
                }
            }
        });
    }
    div().w_full().h(px(prop_or(n, "height", 400.))).child(area).into_any_element()
}

/// props: count, and for each question q: question.<q> (its title), description.<q>, multiple.<q>, required.<q>, choices.<q> (how
/// many it has), choice.<q>.<c> (their labels). The child views are every question's choices' labels, in order. value: the answers, `<q>:<c>,<c>` for each
/// answered question, separated by `;`. Choosing reports `answer <q> <c>,<c>`, and the submit button `submit`.
fn questionnaire(id: u64, n: &Node, children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> AnyElement {
    let count = prop_or(n, "count", 0usize);
    let choices = |q: usize| prop_or(n, &format!("choices.{q}"), 0usize);
    let (state, fresh) = state(
        id,
        n,
        window,
        cx,
        |_, cx| {
            let items = (0..count).map(|q| {
                let mut item = QuestionnaireItemDefinition::new(q.to_string(), text(n, &format!("question.{q}")))
                    .with_multiple(flag(n, &format!("multiple.{q}")))
                    .with_required(flag(n, &format!("required.{q}")))
                    .with_choices(
                        (0..choices(q)).map(|c| QuestionnaireChoiceDefinition::new(c.to_string(), text(n, &format!("choice.{q}.{c}")))),
                    );
                if let Some(d) = prop(n, &format!("description.{q}")).filter(|d| !d.is_empty()) {
                    item = item.with_description(d.clone());
                }
                item
            });
            // The names are indices, so they are unique, as the schema needs.
            QuestionnaireState::new(items.collect(), cx).expect("questions and choices are named by their indices")
        },
        move |s, cx| {
            cx.subscribe(s, move |_, ev: &QuestionnaireEvent, _| match ev {
                QuestionnaireEvent::AnswerChanged(change) => {
                    report(id, format!("answer {} {}", change.item(), change.answer().choices().join(",")))
                }
                QuestionnaireEvent::Submit(_) => report(id, "submit"),
                _ => {}
            })
        },
    );
    if fresh {
        let wanted = parse_answers(&n.value);
        state.update(cx, |s, cx| {
            for q in 0..count {
                let name = q.to_string();
                let want: Vec<SharedString> = wanted.iter().find(|(k, _)| *k == q).map(|(_, c)| c.clone()).unwrap_or_default();
                let now: Vec<SharedString> = s.answer(&name).map(|a| a.choices().to_vec()).unwrap_or_default();
                if now != want {
                    // Only fails for an unknown question or choice, which the answers leave out.
                    let _ = s.set_answer(&name, QuestionnaireAnswer::new().with_choices(want), window, cx);
                }
            }
        });
    }
    let mut labels = children.into_iter();
    let items: Vec<QuestionnaireItem> = (0..count)
        .map(|q| {
            let name: SharedString = q.to_string().into();
            let options = (0..choices(q)).map(|c| {
                QuestionnaireChoice::new(&state, name.clone(), c.to_string()).children(labels.next())
            });
            QuestionnaireItem::new(&state, name.clone())
                .child(QuestionnaireTitle::new(&state, name.clone()))
                .child(QuestionnaireDescription::new(&state, name.clone()))
                .child(QuestionnaireChoices::new(&state, name.clone()).children(options.collect::<Vec<_>>()))
                .child(QuestionnaireError::new(&state, name))
        })
        .collect();
    let actions = QuestionnaireActions::new(&state)
        .child(QuestionnairePrevious::new(&state))
        .child(QuestionnaireNext::new(&state))
        .child(QuestionnaireSubmit::new(&state));
    Questionnaire::new(&state).child(QuestionnaireProgress::new(&state)).children(items).child(actions).into_any_element()
}

/// Answers as the node's value holds them: `<q>:<c>,<c>` separated by `;`.
fn parse_answers(value: &str) -> Vec<(usize, Vec<SharedString>)> {
    value
        .split(';')
        .filter_map(|a| {
            let (q, cs) = a.split_once(':')?;
            let cs = cs.split(',').filter(|c| !c.trim().is_empty()).map(|c| SharedString::from(c.trim().to_string())).collect();
            Some((index(q)?, cs))
        })
        .collect()
}
