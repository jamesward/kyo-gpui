package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A month's figures, a datum of the line, area, bar and pie charts. */
final case class Month(name: String, visitors: Double, signups: Double) derives CanEqual

/** A day's prices, a candle of the candlestick chart. */
final case class Day(name: String, open: Double, high: Double, low: Double, close: Double) derives CanEqual

/** A skill's scores, a spoke of the radar chart. */
final case class Skill(name: String, ada: Double, grace: Double) derives CanEqual

/** Every chart; the line, area, bar and pie charts follow a ref that a button changes. */
object ChartsPage extends Page("Charts"):

    private val initial = Chunk(
        Month("Jan", 120, 30),
        Month("Feb", 180, 45),
        Month("Mar", 150, 40),
        Month("Apr", 220, 70),
        Month("May", 260, 85),
        Month("Jun", 240, 90)
    )

    private val days = Chunk(
        Day("Mon", 100, 112, 96, 108),
        Day("Tue", 108, 115, 101, 103),
        Day("Wed", 103, 120, 102, 118),
        Day("Thu", 118, 121, 109, 111),
        Day("Fri", 111, 126, 110, 124)
    )

    private val skills = Chunk(
        Skill("Math", 9, 7),
        Skill("Code", 7, 9),
        Skill("Writing", 8, 6),
        Skill("Design", 5, 7),
        Skill("Teaching", 6, 9)
    )

    private val flows = Chunk(
        SankeyFlow("Visits", "Sign-ups", 40.0),
        SankeyFlow("Visits", "Bounced", 60.0),
        SankeyFlow("Sign-ups", "Paid", 15.0),
        SankeyFlow("Sign-ups", "Free", 25.0)
    )

    def view(using Frame): View < (Async & Scope) =
        Signal.initRef(initial).map { months =>
            val chartHeight = 200.0
            page(
                Row(
                    Button("Next month").primary.onClick(months.getAndUpdate { all =>
                        val last = all.last
                        all.drop(1) :+ Month(s"M${all.size + 1}", last.visitors + 30, last.signups + 10)
                    }),
                    Label(months.map(m => s"${m.size} months, ${m.map(_.visitors).sum.round} visitors"))
                ).gap(8),
                section("Line chart")(LineChart(months)(_.name, _.visitors).curve(ChartCurve.Natural).withDots.height(chartHeight)),
                section("Area chart")(
                    AreaChart(months)(_.name, ChartSeries("Visitors", _.visitors), ChartSeries("Sign-ups", _.signups)).height(chartHeight)
                ),
                section("Bar chart")(BarChart(months)(_.name, _.signups).withLabels.height(chartHeight)),
                section("Pie chart")(PieChart(months)(_.name, _.visitors).asDonut.withLabels.height(chartHeight)),
                section("Radar chart")(RadarChart(skills)(_.name, ChartSeries("Ada", _.ada), ChartSeries("Grace", _.grace)).height(chartHeight)),
                section("Candlestick chart")(CandlestickChart(days)(_.name, _.open, _.high, _.low, _.close).height(chartHeight)),
                section("Sankey chart")(SankeyChart(flows)(identity).height(240))
            )
        }

end ChartsPage
