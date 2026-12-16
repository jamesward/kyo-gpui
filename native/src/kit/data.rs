//! Data components whose data and selection Scala holds: lists, virtual lists, tables and trees.
//!
//! A list's, virtual list's or tree's rows are views: the widget node's child nodes, which the gpui-component state that lays the
//! rows out builds on demand (`build_node`), so a frame builds only the rows it shows. A table's cells are text. Each widget keeps
//! its state entity per node id, created on the first frame that shows the node and dropped once the node is gone, as the form
//! inputs do. The node's value, the selected row, applies once per `kg_widget_set_value`; a prop that Scala sets to change what
//! the widget shows (a table's cells, a tree's expanded items) applies on the first frame that sees it change, and only when it
//! differs from what the widget shows, so Scala echoing what the user just did leaves the widget alone.
//!
//! What the user does is reported with `fire_text(id, EVENT_CHANGE, ..)` as one of: `select <row>`, or `select` for none;
//! `sort <column> ascending`, `sort <column> descending`, or `sort <column>` for unsorted; `expand <item>` and `collapse <item>`;
//! and `visible <start> <end>` for the rows a virtual list shows.

use std::cell::RefCell;
use std::collections::{BTreeSet, HashMap};
use std::ops::Range;
use std::rc::Rc;

use gpui::{
    AnyElement, AnyEntity, App, AppContext, Context, Entity, IntoElement, ParentElement, Pixels, Render, SharedString, Size,
    Styled, Subscription, Window, div, px, size,
};
use gpui_component::list::{List, ListDelegate, ListEvent, ListItem, ListState};
use gpui_component::table::{Column, ColumnSort, DataTable, TableDelegate, TableEvent, TableState};
use gpui_component::tree::{TreeEvent, TreeItem, TreeState, tree};
use gpui_component::{Icon, IconName, IndexPath, VirtualListScrollHandle, h_flex, v_virtual_list};

use super::super::{EVENT_CHANGE, KIND_WIDGET, Node, Tree, build_node, fire_text, tree as node_tree};
use super::{flag, prop, prop_or};

pub(super) const LIST: u32 = 50;
pub(super) const VIRTUAL_LIST: u32 = 51;
pub(super) const TABLE: u32 = 52;
pub(super) const TREE: u32 = 53;

/// Whether the widget builds its child views itself, on demand, rather than taking them built.
pub(super) fn builds_own_children(widget: u32) -> bool {
    (LIST..=TREE).contains(&widget)
}

fn report(id: u64, event: impl AsRef<str>) {
    fire_text(id, EVENT_CHANGE, event.as_ref());
}

fn index(value: &str) -> Option<usize> {
    value.trim().parse().ok()
}

/// The widget's height in pixels: its rows scroll inside it.
fn height(n: &Node) -> Pixels {
    px(prop_or(n, "height", 240.))
}

/// The fields of a packed prop, separated by U+001F, and its records, separated by U+001E.
const UNIT: char = '\u{1f}';
const RECORD: char = '\u{1e}';

pub(super) fn build(id: u64, n: &Node, _children: Vec<AnyElement>, window: &mut Window, cx: &mut App) -> Option<AnyElement> {
    let el = match n.widget {
        // The child nodes are the rows; value: the selected row, or empty for none.
        LIST => {
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |window, cx| ListState::new(Rows { rows: Vec::new() }, window, cx),
                move |s, cx| {
                    cx.subscribe(s, move |_, ev: &ListEvent, _| match ev {
                        ListEvent::Select(ix) | ListEvent::Confirm(ix) => report(id, format!("select {}", ix.row)),
                        ListEvent::Cancel => report(id, "select"),
                    })
                },
            );
            let rows = n.children.clone();
            let value = n.value.clone();
            state.update(cx, |s, cx| {
                if s.delegate().rows != rows {
                    s.delegate_mut().rows = rows;
                    cx.notify();
                }
                let wanted = index(&value).map(|row| IndexPath::default().row(row));
                if fresh && s.selected_index() != wanted {
                    s.set_selected_index(wanted, window, cx);
                    cx.notify();
                }
            });
            List::new(&state).w_full().h(height(n)).into_any_element()
        }
        // props: count, row_height, height; the child nodes are the rows Scala has mounted, each with its index in prop `row`.
        VIRTUAL_LIST => {
            let count = prop_or(n, "count", 0usize);
            let row_height = px(prop_or(n, "row_height", 32.));
            let (state, _) = state(
                id,
                n,
                window,
                cx,
                |_, _| VirtualRows {
                    id,
                    sizes: Rc::new(Vec::new()),
                    viewport: height(n),
                    reported: None,
                    scroll: VirtualListScrollHandle::new(),
                },
                |_, _| None,
            );
            let viewport = height(n);
            state.update(cx, |s, cx| {
                s.viewport = viewport;
                if s.sizes.len() != count || s.sizes.first().is_some_and(|r| r.height != row_height) {
                    s.sizes = Rc::new(vec![size(px(0.), row_height); count]);
                    cx.notify();
                }
            });
            div().w_full().h(height(n)).child(state).into_any_element()
        }
        // props: count, item.<c> (the column names), width.<c>, sortable.<c>, rows, cells (the rows' cells, packed), sort (`<column>
        // ascending|descending`, or empty for unsorted), stripe, height; value: the selected row, or empty for none.
        TABLE => {
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |window, cx| {
                    let columns = (0..prop_or(n, "count", 0usize))
                        .map(|c| Heading {
                            name: prop(n, &format!("item.{c}")).cloned().unwrap_or_default(),
                            width: px(prop_or(n, &format!("width.{c}"), 120.)),
                            sortable: flag(n, &format!("sortable.{c}")),
                        })
                        .collect();
                    let cells = Cells { id, columns, rows: Vec::new(), sort: None };
                    TableState::new(cells, window, cx).col_movable(false).col_selectable(false)
                },
                move |s, cx| {
                    cx.subscribe(s, move |_, ev: &TableEvent, _| match ev {
                        TableEvent::SelectRow(row) => report(id, format!("select {row}")),
                        TableEvent::ClearSelection => report(id, "select"),
                        _ => {}
                    })
                },
            );
            // Both noted, so neither is seen again as new.
            let new_cells = changed(id, n, "cells") | changed(id, n, "rows");
            let new_sort = changed(id, n, "sort");
            let (cells, rows) = (prop(n, "cells").cloned().unwrap_or_default(), prop_or(n, "rows", 0usize));
            let (sort, value) = (prop(n, "sort").cloned(), n.value.clone());
            state.update(cx, |s, cx| {
                if new_cells {
                    s.delegate_mut().rows = unpack(&cells, rows);
                    cx.notify();
                }
                let wanted = sort.as_deref().and_then(parse_sort);
                if new_sort && s.delegate().sort != wanted {
                    s.delegate_mut().sort = wanted;
                    s.refresh(cx);
                    cx.notify();
                }
                let wanted = index(&value);
                if fresh && s.selected_row() != wanted {
                    match wanted {
                        Some(row) => s.set_selected_row(row, cx),
                        None => s.clear_selection(cx),
                    }
                }
            });
            div().w_full().h(height(n)).child(DataTable::new(&state).stripe(flag(n, "stripe"))).into_any_element()
        }
        // props: structure (each item's depth, in depth-first order, comma-separated), expanded (the expanded items' indices,
        // comma-separated), height; the child nodes are the items' rows, in the same order; value: the selected item, or empty.
        TREE => {
            let (state, fresh) = state(
                id,
                n,
                window,
                cx,
                |_, cx| TreeState::new(cx),
                move |s, cx| {
                    cx.subscribe(s, move |_, ev: &TreeEvent, _| match ev {
                        TreeEvent::Expanded(item) => report(id, format!("expand {item}")),
                        TreeEvent::Collapsed(item) => report(id, format!("collapse {item}")),
                    })
                },
            );
            let new_structure = changed(id, n, "structure");
            let new_expanded = changed(id, n, "expanded");
            let structure = prop(n, "structure").cloned().unwrap_or_default();
            let expanded = indices(prop(n, "expanded").map(|e| e.as_ref()).unwrap_or(""));
            let selected = index(&n.value);
            // The tree reports no selection itself, so one that differs from the selection this left it with last frame is the
            // user's (a click or the arrow keys), reported once the frame is drawn.
            let user = selected_id(state.read(cx));
            if seen(id, "selection").is_some_and(|left| left != user) {
                window.defer(cx, move |_, _| report(id, if user.is_empty() { "select".into() } else { format!("select {user}") }));
            }
            state.update(cx, |s, cx| {
                if new_structure || (new_expanded && expanded_items(s) != expanded) {
                    let depths: Vec<usize> = structure.split(',').filter_map(index).collect();
                    s.set_items(tree_items(&depths, &expanded), cx);
                    // Setting the items clears the selection.
                    select_item(s, selected, cx);
                } else if fresh {
                    select_item(s, selected, cx);
                }
            });
            note(id, "selection", selected_id(state.read(cx)));
            let rows = n.children.clone();
            tree(&state, move |ix, entry, _, window, cx| {
                let item = index(&entry.item().id);
                let chevron = entry
                    .is_folder()
                    .then(|| Icon::new(if entry.is_expanded() { IconName::ChevronDown } else { IconName::ChevronRight }));
                let row = item.and_then(|i| rows.get(i).copied()).map(|r| build_node(r, window, cx));
                ListItem::new(ix).pl(px(8. + 16. * entry.depth() as f32)).child(h_flex().gap_1().child(div().w(px(16.)).children(chevron)).children(row))
            })
            .w_full()
            .h(height(n))
            .into_any_element()
        }
        _ => return None,
    };
    Some(el)
}

/// A list's rows: the node ids of its row views.
struct Rows {
    rows: Vec<u64>,
}

impl ListDelegate for Rows {
    type Item = ListItem;

    fn items_count(&self, _: usize, _: &App) -> usize {
        self.rows.len()
    }

    fn render_item(&mut self, ix: IndexPath, window: &mut Window, cx: &mut Context<ListState<Self>>) -> Option<ListItem> {
        let row = *self.rows.get(ix.row)?;
        Some(ListItem::new(("row", ix.row)).child(build_node(row, window, cx)))
    }

    // The list state keeps the selection; Scala hears of it through its events.
    fn set_selected_index(&mut self, _: Option<IndexPath>, _: &mut Window, _: &mut Context<ListState<Self>>) {}
}

/// A virtual list: one row `sizes[i].height` tall per item, of which Scala mounts the ones around the rows the `viewport` tall
/// list shows.
struct VirtualRows {
    id: u64,
    sizes: Rc<Vec<Size<Pixels>>>,
    viewport: Pixels,
    reported: Option<Range<usize>>,
    scroll: VirtualListScrollHandle,
}

/// The row views Scala has mounted under node `id`, by row index.
fn mounted_rows(id: u64) -> HashMap<usize, u64> {
    let t = node_tree();
    let Some(n) = t.nodes.get(&id) else { return HashMap::new() };
    n.children
        .iter()
        .filter_map(|c| t.nodes.get(c).and_then(|row| prop(row, "row")).and_then(|r| index(r)).map(|r| (r, *c)))
        .collect()
}

impl Render for VirtualRows {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let row_height = self.sizes.first().map(|r| r.height).unwrap_or(px(0.));
        // From the scroll offset rather than the ranges the list asks rows for, since it also asks for one to measure its width.
        let visible = if row_height > px(0.) {
            let top = (-self.scroll.base_handle().offset().y).max(px(0.));
            let start = (top / row_height).floor() as usize;
            let end = ((top + self.viewport) / row_height).ceil() as usize;
            start.min(self.sizes.len())..end.min(self.sizes.len())
        } else {
            0..0
        };
        if self.reported.as_ref() != Some(&visible) {
            report(self.id, format!("visible {} {}", visible.start, visible.end));
            self.reported = Some(visible);
        }
        v_virtual_list(cx.entity(), "rows", self.sizes.clone(), move |rows: &mut VirtualRows, range: Range<usize>, window, cx| {
            let mounted = mounted_rows(rows.id);
            range
                .map(|ix| div().w_full().h(row_height).children(mounted.get(&ix).map(|r| build_node(*r, window, cx))))
                .collect::<Vec<_>>()
        })
        .track_scroll(&self.scroll)
        .size_full()
    }
}

/// A table column, as Scala describes it.
struct Heading {
    name: SharedString,
    width: Pixels,
    sortable: bool,
}

/// A table's columns, its rows of cell text, and the column it is sorted by.
struct Cells {
    id: u64,
    columns: Vec<Heading>,
    rows: Vec<Vec<SharedString>>,
    sort: Option<(usize, ColumnSort)>,
}

impl Cells {
    fn cell(&self, row: usize, col: usize) -> SharedString {
        self.rows.get(row).and_then(|r| r.get(col)).cloned().unwrap_or_default()
    }
}

impl TableDelegate for Cells {
    fn columns_count(&self, _: &App) -> usize {
        self.columns.len()
    }

    fn rows_count(&self, _: &App) -> usize {
        self.rows.len()
    }

    fn column(&self, col_ix: usize, _: &App) -> Column {
        let Some(h) = self.columns.get(col_ix) else { return Column::new(col_ix.to_string(), "") };
        let c = Column::new(col_ix.to_string(), h.name.clone()).width(h.width).movable(false);
        if !h.sortable {
            return c;
        }
        c.sort(match self.sort {
            Some((ix, sort)) if ix == col_ix => sort,
            _ => ColumnSort::Default,
        })
    }

    fn perform_sort(&mut self, col_ix: usize, sort: ColumnSort, _: &mut Window, _: &mut Context<TableState<Self>>) {
        self.sort = (sort != ColumnSort::Default).then_some((col_ix, sort));
        report(
            self.id,
            match sort {
                ColumnSort::Ascending => format!("sort {col_ix} ascending"),
                ColumnSort::Descending => format!("sort {col_ix} descending"),
                ColumnSort::Default => format!("sort {col_ix}"),
            },
        );
    }

    fn render_td(&mut self, row_ix: usize, col_ix: usize, _: &mut Window, _: &mut Context<TableState<Self>>) -> impl IntoElement {
        self.cell(row_ix, col_ix)
    }

    fn cell_label(&self, row_ix: usize, col_ix: usize, _: &App) -> Option<SharedString> {
        Some(self.cell(row_ix, col_ix))
    }

    fn cell_text(&self, row_ix: usize, col_ix: usize, _: &App) -> String {
        self.cell(row_ix, col_ix).to_string()
    }
}

/// A table's `rows` rows from prop `cells`: rows separated by U+001E, each row's cells by U+001F. The count tells no rows from one
/// row of one empty cell.
fn unpack(cells: &str, rows: usize) -> Vec<Vec<SharedString>> {
    if rows == 0 {
        return Vec::new();
    }
    cells.split(RECORD).take(rows).map(|row| row.split(UNIT).map(|c| SharedString::from(c.to_string())).collect()).collect()
}

/// A sort as prop `sort` holds it: `<column> ascending` or `<column> descending`.
fn parse_sort(sort: &str) -> Option<(usize, ColumnSort)> {
    let (col, order) = sort.split_once(' ')?;
    let order = match order {
        "ascending" => ColumnSort::Ascending,
        "descending" => ColumnSort::Descending,
        _ => return None,
    };
    Some((index(col)?, order))
}

fn indices(value: &str) -> BTreeSet<usize> {
    value.split(',').filter_map(index).collect()
}

/// A tree's items from each item's depth, in depth-first order. An item's id is its index in that order.
fn tree_items(depths: &[usize], expanded: &BTreeSet<usize>) -> Vec<TreeItem> {
    fn level(depths: &[usize], expanded: &BTreeSet<usize>, next: &mut usize, depth: usize) -> Vec<TreeItem> {
        let mut items = Vec::new();
        while depths.get(*next) == Some(&depth) {
            let ix = *next;
            *next += 1;
            let children = level(depths, expanded, next, depth + 1);
            items.push(TreeItem::new(ix.to_string(), "").expanded(expanded.contains(&ix)).children(children));
        }
        items
    }
    level(depths, expanded, &mut 0, 0)
}

/// The indices of the tree's expanded items, as the user left them.
fn expanded_items(s: &TreeState) -> BTreeSet<usize> {
    fn walk(item: &TreeItem, out: &mut BTreeSet<usize>) {
        if item.is_expanded() {
            out.extend(index(&item.id));
        }
        for c in &item.children {
            walk(c, out);
        }
    }
    let mut out = BTreeSet::new();
    let mut ix = 0;
    while let Some(entry) = s.entry(ix) {
        if entry.is_root() {
            walk(entry.item(), &mut out);
        }
        ix += 1;
    }
    out
}

/// The id of the tree's selected item, or empty for none.
fn selected_id(s: &TreeState) -> SharedString {
    s.selected_item().map(|i| i.id.clone()).unwrap_or_default()
}

/// Selects item `selected`, expanding its ancestors when it is hidden, unless it is selected already.
fn select_item(s: &mut TreeState, selected: Option<usize>, cx: &mut Context<TreeState>) {
    if s.selected_item().and_then(|i| index(&i.id)) == selected {
        return;
    }
    match selected {
        Some(i) => s.set_selected_item(Some(&TreeItem::new(i.to_string(), "")), cx),
        None => s.set_selected_index(None, cx),
    }
}

/// A widget's state entity, the value version it last applied from its node, what it last saw of its props and its own state,
/// and its subscription.
struct Slot {
    state: AnyEntity,
    applied: u64,
    seen: HashMap<&'static str, SharedString>,
    _changes: Option<Subscription>,
}

thread_local! {
    static STATES: RefCell<HashMap<u64, Slot>> = RefCell::new(HashMap::new());
}

/// The node's state entity, made by `create` on first use with `subscribe`'s subscription, and whether the node's value is new
/// since the last frame (always on the first).
pub(super) fn state<T: 'static, S: Into<Option<Subscription>>>(
    id: u64,
    n: &Node,
    window: &mut Window,
    cx: &mut App,
    create: impl FnOnce(&mut Window, &mut Context<T>) -> T,
    subscribe: impl FnOnce(&Entity<T>, &mut App) -> S,
) -> (Entity<T>, bool) {
    let existing = STATES.with_borrow(|m| m.get(&id).and_then(|s| Some((s.state.clone().downcast::<T>().ok()?, s.applied))));
    match existing {
        Some((state, applied)) => {
            let fresh = applied != n.value_version;
            if fresh {
                STATES.with_borrow_mut(|m| m.get_mut(&id).map(|s| s.applied = n.value_version));
            }
            (state, fresh)
        }
        None => {
            let state = cx.new(|cx| create(window, cx));
            let changes = subscribe(&state, cx).into();
            let slot = Slot { state: state.clone().into_any(), applied: n.value_version, seen: HashMap::new(), _changes: changes };
            STATES.with_borrow_mut(|m| m.insert(id, slot));
            (state, true)
        }
    }
}

/// What [`note`] last noted as `key` for node `id`.
pub(super) fn seen(id: u64, key: &'static str) -> Option<SharedString> {
    STATES.with_borrow(|m| m.get(&id).and_then(|s| s.seen.get(key).cloned()))
}

pub(super) fn note(id: u64, key: &'static str, value: SharedString) {
    STATES.with_borrow_mut(|m| m.get_mut(&id).map(|s| s.seen.insert(key, value)));
}

/// Whether prop `name` of node `id` differs from the frame before (always on the first), noting it.
pub(super) fn changed(id: u64, n: &Node, name: &'static str) -> bool {
    let value = prop(n, name).cloned().unwrap_or_default();
    let new = seen(id, name).as_ref() != Some(&value);
    note(id, name, value);
    new
}

/// Drops the state of every widget whose node is gone: these and the layout components (`layout.rs`, `structure.rs`) that keep
/// their state here.
pub(super) fn retain(t: &Tree) {
    STATES.with_borrow_mut(|m| m.retain(|id, _| t.nodes.get(id).is_some_and(|n| n.kind == KIND_WIDGET)));
}
