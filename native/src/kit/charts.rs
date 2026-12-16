//! Charts of data that Scala holds: line, area, bar, pie, radar, candlestick and Sankey charts.
//!
//! Scala packs the data into prop `data`: one record per datum, separated by U+001E, each its label and then its numbers,
//! separated by U+001F. A chart rebuilds from its props every frame, so new data shows on the next frame. Each chart is
//! prop `height` pixels tall and as wide as its container. Hovering shows gpui-component's tooltips; charts report nothing.

use gpui::{AnyElement, App, ElementId, Hsla, IntoElement, ParentElement, SharedString, Styled, div, px};
use gpui_component::ActiveTheme;
use gpui_component::chart::{AreaChart, BarChart, CandlestickChart, LineChart, PieChart, RadarChart, SankeyChart};
use gpui_component::plot::shape::{BarAlignment, SankeyLink};

use super::super::Node;
use super::{flag, prop, prop_or};

pub(super) const LINE_CHART: u32 = 90;
pub(super) const AREA_CHART: u32 = 91;
pub(super) const BAR_CHART: u32 = 92;
pub(super) const PIE_CHART: u32 = 93;
pub(super) const RADAR_CHART: u32 = 94;
pub(super) const CANDLESTICK_CHART: u32 = 95;
pub(super) const SANKEY_CHART: u32 = 96;

const UNIT: char = '\u{1f}';
const RECORD: char = '\u{1e}';

/// One datum: its label, and its numbers in the order the chart reads them.
#[derive(Clone)]
struct Datum {
    ix: usize,
    label: SharedString,
    values: Vec<f64>,
}

impl Datum {
    fn value(&self, i: usize) -> f64 {
        self.values.get(i).copied().unwrap_or(0.)
    }
}

/// The data in prop `data`.
fn data(n: &Node) -> Vec<Datum> {
    let packed = prop(n, "data").map(|d| d.as_ref()).unwrap_or("");
    if packed.is_empty() {
        return Vec::new();
    }
    packed
        .split(RECORD)
        .enumerate()
        .map(|(ix, record)| {
            let mut fields = record.split(UNIT);
            let label = SharedString::from(fields.next().unwrap_or("").to_string());
            Datum { ix, label, values: fields.map(|v| v.parse().unwrap_or(0.)).collect() }
        })
        .collect()
}

/// The series names in prop `series`, separated by U+001F.
fn series(n: &Node) -> Vec<SharedString> {
    match prop(n, "series") {
        Some(s) if !s.is_empty() => s.split(UNIT).map(|name| SharedString::from(name.to_string())).collect(),
        _ => Vec::new(),
    }
}

/// The theme's chart colors, to cycle through.
fn palette(cx: &App) -> [Hsla; 5] {
    let t = cx.theme();
    [t.chart_1, t.chart_2, t.chart_3, t.chart_4, t.chart_5]
}

/// The curve in prop `curve`: `natural`, `step` or, by default, linear.
enum Curve {
    Linear,
    Natural,
    Step,
}

fn curve(n: &Node) -> Curve {
    match prop(n, "curve").map(|c| c.as_ref()) {
        Some("natural") => Curve::Natural,
        Some("step") => Curve::Step,
        _ => Curve::Linear,
    }
}

pub(super) fn build(id: u64, n: &Node, _children: Vec<AnyElement>, cx: &mut App) -> Option<AnyElement> {
    let eid = ElementId::Integer(id);
    let chart = match n.widget {
        // data: label, y; props: curve, dots.
        LINE_CHART => {
            let c = LineChart::new(data(n)).id(eid).x(|d: &Datum| d.label.clone()).y(|d: &Datum| d.value(0));
            let c = match curve(n) {
                Curve::Linear => c.linear(),
                Curve::Natural => c.natural(),
                Curve::Step => c.step_after(),
            };
            if flag(n, "dots") { c.dot() } else { c }.into_any_element()
        }
        // data: label, then one number per series; props: series (the names), curve.
        AREA_CHART => {
            let names = series(n);
            let colors = palette(cx);
            let mut c = AreaChart::new(data(n)).id(eid).x(|d: &Datum| d.label.clone());
            for (i, name) in names.into_iter().enumerate() {
                let color = colors[i % colors.len()];
                c = c.y(move |d: &Datum| d.value(i)).stroke(color).fill(color.opacity(0.3)).name(name);
                c = match curve(n) {
                    Curve::Linear => c.linear(),
                    Curve::Natural => c.natural(),
                    Curve::Step => c.step_after(),
                };
            }
            c.into_any_element()
        }
        // data: label, value; props: horizontal, labels (the values shown on the bars).
        BAR_CHART => {
            let colors = palette(cx);
            let c = BarChart::new(data(n))
                .id(eid)
                .band(|d: &Datum| d.label.clone())
                .value(|d: &Datum| d.value(0))
                .fill(move |d: &Datum, _, _, _| colors[d.ix % colors.len()]);
            let c = if flag(n, "horizontal") { c.alignment(BarAlignment::Left) } else { c };
            if flag(n, "labels") { c.label(|d: &Datum| format_value(d.value(0))) } else { c }.into_any_element()
        }
        // data: label, value; props: donut, labels.
        PIE_CHART => {
            let colors = palette(cx);
            let c = PieChart::new(data(n))
                .id(eid)
                .value(|d: &Datum| d.value(0) as f32)
                .color(move |d: &Datum| colors[d.ix % colors.len()])
                .tooltip_name(|d: &Datum| d.label.clone());
            let c = if flag(n, "donut") { c.inner_radius_ratio(0.6) } else { c };
            if flag(n, "labels") { c.label(|d: &Datum| d.label.clone()) } else { c }.into_any_element()
        }
        // data: label (the spoke), then one number per series; props: series.
        RADAR_CHART => {
            let colors = palette(cx);
            let mut c = RadarChart::new(data(n)).id(eid).label(|d: &Datum| d.label.clone());
            for (i, name) in series(n).into_iter().enumerate() {
                let color = colors[i % colors.len()];
                c = c.value(move |d: &Datum| d.value(i)).stroke(color).fill(color.opacity(0.3)).name(name);
            }
            c.into_any_element()
        }
        // data: label, open, high, low, close.
        CANDLESTICK_CHART => CandlestickChart::new(data(n))
            .id(eid)
            .x(|d: &Datum| d.label.clone())
            .open(|d: &Datum| d.value(0))
            .high(|d: &Datum| d.value(1))
            .low(|d: &Datum| d.value(2))
            .close(|d: &Datum| d.value(3))
            .into_any_element(),
        // data: the nodes' labels, with no numbers; props: links (records of source index, target index and value).
        SANKEY_CHART => {
            let colors = palette(cx);
            let links: Vec<SankeyLink> = prop(n, "links")
                .map(|l| l.as_ref())
                .unwrap_or("")
                .split(RECORD)
                .filter_map(|record| {
                    let mut f = record.split(UNIT);
                    let (source, target, value) = (f.next()?.parse().ok()?, f.next()?.parse().ok()?, f.next()?.parse().ok()?);
                    Some(SankeyLink::new(source, target, value))
                })
                .collect();
            SankeyChart::new(data(n), links)
                .id(eid)
                .node_label(|d: &Datum| d.label.clone())
                .node_color(move |d: &Datum| colors[d.ix % colors.len()])
                .into_any_element()
        }
        _ => return None,
    };
    Some(div().w_full().h(px(prop_or(n, "height", 240.))).child(chart).into_any_element())
}

/// A number as a bar's label: whole numbers without a fraction.
fn format_value(v: f64) -> SharedString {
    if v.fract() == 0. && v.abs() < 1e15 { format!("{}", v as i64).into() } else { format!("{v}").into() }
}
