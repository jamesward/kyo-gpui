package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** A series of an [[AreaChart]] or [[RadarChart]]: its `name`, shown in the tooltip, and each datum's value. */
final case class ChartSeries[A](name: String, value: A => Double)

enum ChartCurve derives CanEqual:
    case Linear, Natural, Step

private[kit] object Charts:

    /** `data` as the shim's prop `data` holds it: a record per datum, separated by U+001E, of its label and then `values`,
      * separated by U+001F.
      */
    def pack[A](data: Chunk[A], label: A => String, values: Chunk[A => Double]): String =
        data.map(a => (clean(label(a)) +: values.map(_(a).toString)).mkString("\u001f")).mkString("\u001e")

    def clean(s: String): String = s.filterNot(c => c == '\u001e' || c == '\u001f')

    /** Appends chart `code` showing `data`, packed by `pack`, and following it when it's a signal. */
    def mount[A](parent: Long, code: Int, data: Items[A], height: Double, props: (String, Prop)*)(pack: Chunk[A] => String)(using
        Frame,
        CanEqual[A, A]
    ): Unit < (Async & Scope) =
        val packed: Prop = data match
            case s: Signal[Chunk[A]] @unchecked => s.map(pack)
            case c: Chunk[A] @unchecked         => pack(c)
        Widgets.node(parent, code, (Seq[(String, Prop)]("data" -> packed, "height" -> height.toString) ++ props)*).unit
    end mount

    def curve(c: ChartCurve): String = c.toString.toLowerCase
end Charts

/** A line through each datum's `y`, over its `x` label, [[height]] pixels tall. */
final case class LineChart[A](
    data: Items[A],
    x: A => String,
    y: A => Double,
    curve: ChartCurve = ChartCurve.Linear,
    dots: Boolean = false,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def curve(c: ChartCurve): LineChart[A]   = copy(curve = c)
    def withDots: LineChart[A]               = copy(dots = true)
    def height(px: Double): LineChart[A]     = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Charts.mount(parent, Code.LineChart, data, height, "curve" -> Charts.curve(curve), "dots" -> dots.toString)(
            Charts.pack(_, x, Chunk(y))
        )
end LineChart

object LineChart:
    def apply[A](data: Items[A])(x: A => String, y: A => Double)(using CanEqual[A, A]): LineChart[A] = LineChart(data, x, y)

/** Filled areas under each of `series`, over each datum's `x` label, [[height]] pixels tall. */
final case class AreaChart[A](
    data: Items[A],
    x: A => String,
    series: Chunk[ChartSeries[A]],
    curve: ChartCurve = ChartCurve.Linear,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def curve(c: ChartCurve): AreaChart[A] = copy(curve = c)
    def height(px: Double): AreaChart[A]   = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val names = series.map(s => Charts.clean(s.name)).mkString("\u001f")
        Charts.mount(parent, Code.AreaChart, data, height, "series" -> names, "curve" -> Charts.curve(curve))(
            Charts.pack(_, x, series.map(_.value))
        )
end AreaChart

object AreaChart:
    def apply[A](data: Items[A])(x: A => String, series: ChartSeries[A]*)(using CanEqual[A, A]): AreaChart[A] =
        AreaChart(data, x, Chunk.from(series))

/** A bar per datum, its `value`, labelled `label`, [[height]] pixels tall. Bars are vertical unless [[asHorizontal]];
  * [[withLabels]] shows each value on its bar.
  */
final case class BarChart[A](
    data: Items[A],
    label: A => String,
    value: A => Double,
    horizontal: Boolean = false,
    labels: Boolean = false,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def asHorizontal: BarChart[A]       = copy(horizontal = true)
    def withLabels: BarChart[A]         = copy(labels = true)
    def height(px: Double): BarChart[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Charts.mount(parent, Code.BarChart, data, height, "horizontal" -> horizontal.toString, "labels" -> labels.toString)(
            Charts.pack(_, label, Chunk(value))
        )
end BarChart

object BarChart:
    def apply[A](data: Items[A])(label: A => String, value: A => Double)(using CanEqual[A, A]): BarChart[A] =
        BarChart(data, label, value)

/** A slice per datum, sized by its `value`, named `label` in the tooltip, [[height]] pixels tall. [[asDonut]] cuts a hole in
  * the middle; [[withLabels]] labels each slice.
  */
final case class PieChart[A](
    data: Items[A],
    label: A => String,
    value: A => Double,
    donut: Boolean = false,
    labels: Boolean = false,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def asDonut: PieChart[A]            = copy(donut = true)
    def withLabels: PieChart[A]         = copy(labels = true)
    def height(px: Double): PieChart[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Charts.mount(parent, Code.PieChart, data, height, "donut" -> donut.toString, "labels" -> labels.toString)(
            Charts.pack(_, label, Chunk(value))
        )
end PieChart

object PieChart:
    def apply[A](data: Items[A])(label: A => String, value: A => Double)(using CanEqual[A, A]): PieChart[A] =
        PieChart(data, label, value)

/** A spoke per datum, labelled `label`, with a polygon through the spokes for each of `series`, [[height]] pixels tall. */
final case class RadarChart[A](data: Items[A], label: A => String, series: Chunk[ChartSeries[A]], height: Double = 240)(using
    CanEqual[A, A]
) extends View with WidgetView:
    def height(px: Double): RadarChart[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val names = series.map(s => Charts.clean(s.name)).mkString("\u001f")
        Charts.mount(parent, Code.RadarChart, data, height, "series" -> names)(Charts.pack(_, label, series.map(_.value)))
end RadarChart

object RadarChart:
    def apply[A](data: Items[A])(label: A => String, series: ChartSeries[A]*)(using CanEqual[A, A]): RadarChart[A] =
        RadarChart(data, label, Chunk.from(series))

/** A candle per datum, over its `x` label, from its `open`, `high`, `low` and `close` prices, [[height]] pixels tall. */
final case class CandlestickChart[A](
    data: Items[A],
    x: A => String,
    open: A => Double,
    high: A => Double,
    low: A => Double,
    close: A => Double,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def height(px: Double): CandlestickChart[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Charts.mount(parent, Code.CandlestickChart, data, height)(Charts.pack(_, x, Chunk(open, high, low, close)))
end CandlestickChart

object CandlestickChart:
    def apply[A](data: Items[A])(x: A => String, open: A => Double, high: A => Double, low: A => Double, close: A => Double)(using
        CanEqual[A, A]
    ): CandlestickChart[A] = CandlestickChart(data, x, open, high, low, close)

/** A flow of `value` from node `from` to node `to` of a [[SankeyChart]]. */
final case class SankeyFlow[A](from: A, to: A, value: Double) derives CanEqual

/** A Sankey diagram of `flows` between nodes, each node labelled `label`, [[height]] pixels tall. The nodes are the flows' ends,
  * in the order they first appear.
  */
final case class SankeyChart[A](flows: Items[SankeyFlow[A]], label: A => String, height: Double = 320)(using CanEqual[A, A])
    extends View with WidgetView:
    def height(px: Double): SankeyChart[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val all = Data.signal(flows)
        Widgets.node(
            parent,
            Code.SankeyChart,
            "data"   -> all.map(f => SankeyChart.nodes(f).map(a => Charts.clean(label(a))).mkString("\u001e")),
            "links"  -> all.map(SankeyChart.links),
            "height" -> height.toString
        ).unit
    end mount
end SankeyChart

object SankeyChart:
    def apply[A](flows: Items[SankeyFlow[A]])(label: A => String)(using CanEqual[A, A]): SankeyChart[A] = SankeyChart(flows, label)

    private[kit] def nodes[A](flows: Chunk[SankeyFlow[A]])(using CanEqual[A, A]): Chunk[A] =
        flows.flatMap(f => Chunk(f.from, f.to)).foldLeft(Chunk.empty[A])((seen, a) => if seen.exists(_ == a) then seen else seen.append(a))

    /** The flows as the shim's prop `links` holds them: a record per flow, of its ends' indices among [[nodes]] and its value. */
    private[kit] def links[A](flows: Chunk[SankeyFlow[A]])(using CanEqual[A, A]): String =
        val all = nodes(flows)
        flows.map(f => s"${all.indexWhere(_ == f.from)}\u001f${all.indexWhere(_ == f.to)}\u001f${f.value}").mkString("\u001e")
end SankeyChart
