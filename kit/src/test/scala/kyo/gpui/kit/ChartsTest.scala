package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class ChartsTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def chart(s: Snapshot, code: Int): Maybe[Snapshot] = Maybe.fromOption(s.widgets(code).headOption)

    private def laidOut(code: Int)(s: Snapshot): Boolean = chart(s, code).exists(c => c.bounds.exists(b => b.width > 0 && b.height > 0))

    private def data(code: Int)(s: Snapshot): String = chart(s, code).fold("")(_.props.getOrElse("data", ""))

    final case class Sale(month: String, desktop: Double, mobile: Double) derives CanEqual

    private val sales = Chunk(Sale("Jan", 186, 80), Sale("Feb", 305, 200), Sale("Mar", 237, 120))

    "chart data packs into records of a label and numbers, and a Sankey chart numbers its nodes in order" in {
        assert(Charts.pack(sales, _.month, Chunk(_.desktop, _.mobile)) == "Jan\u001f186.0\u001f80.0\u001eFeb\u001f305.0\u001f200.0\u001eMar\u001f237.0\u001f120.0")
        assert(Charts.pack(Chunk("a\u001eb"), identity, Chunk(_ => 1.0)) == "ab\u001f1.0")
        val flows = Chunk(SankeyFlow("Coal", "Power", 10), SankeyFlow("Gas", "Power", 5), SankeyFlow("Power", "Homes", 15))
        assert(SankeyChart.nodes(flows) == Chunk("Coal", "Power", "Gas", "Homes"))
        assert(SankeyChart.links(flows) == "0\u001f1\u001f10.0\u001e2\u001f1\u001f5.0\u001e1\u001f3\u001f15.0")
    }

    "a line chart lays out at its height and follows its data" in {
        Signal.initRef(sales).map { data0 =>
            show(Column(LineChart(data0)(_.month, _.desktop).curve(ChartCurve.Natural).withDots.height(200)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.LineChart))
                    _  <- data0.set(sales.take(2))
                    s1 <- w.await(s => data(Code.LineChart)(s).split('\u001e').length == 2)
                yield
                    assert(chart(s0, Code.LineChart).flatMap(_.bounds).exists(b => Math.abs(b.height - 200) < 1))
                    assert(chart(s0, Code.LineChart).exists(_.props.get("curve").contains("natural")))
                    assert(data(Code.LineChart)(s1) == "Jan\u001f186.0\u001eFeb\u001f305.0")
            }
        }
    }

    "area, bar, pie, radar and candlestick charts lay out with their data" in {
        val desktop = ChartSeries[Sale]("Desktop", _.desktop)
        val mobile  = ChartSeries[Sale]("Mobile", _.mobile)
        val view = Column(
            AreaChart(sales)(_.month, desktop, mobile).height(80),
            BarChart(sales)(_.month, _.desktop).withLabels.height(80),
            PieChart(sales)(_.month, _.mobile).asDonut.height(80),
            RadarChart(sales)(_.month, desktop, mobile).height(80),
            CandlestickChart(sales)(_.month, _.mobile, _.desktop, _.mobile - 10, _.desktop - 10).height(80)
        )
        show(view) { w =>
            val codes = Chunk(Code.AreaChart, Code.BarChart, Code.PieChart, Code.RadarChart, Code.CandlestickChart)
            w.await(s => codes.forall(laidOut(_)(s))).map { s =>
                assert(chart(s, Code.AreaChart).exists(_.props.get("series").contains("Desktop\u001fMobile")))
                assert(data(Code.AreaChart)(s).startsWith("Jan\u001f186.0\u001f80.0"))
                assert(data(Code.BarChart)(s).startsWith("Jan\u001f186.0"))
                assert(chart(s, Code.PieChart).exists(_.props.get("donut").contains("true")))
                assert(data(Code.CandlestickChart)(s).startsWith("Jan\u001f80.0\u001f186.0\u001f70.0\u001f176.0"))
            }
        }
    }

    "a Sankey chart lays out its flows and follows them" in {
        Signal.initRef(Chunk(SankeyFlow("Coal", "Power", 10.0), SankeyFlow("Power", "Homes", 10.0))).map { flows =>
            show(SankeyChart(flows)(identity).height(240)) { w =>
                for
                    s0 <- w.await(laidOut(Code.SankeyChart))
                    _  <- flows.updateAndGet(_.append(SankeyFlow("Solar", "Homes", 4.0)))
                    // The nodes (`data`) and the links follow separate signals, so wait for both.
                    s1 <- w.await(s =>
                        data(Code.SankeyChart)(s).contains("Solar") &&
                            chart(s, Code.SankeyChart).exists(_.props.get("links").exists(_.endsWith("3\u001f2\u001f4.0")))
                    )
                yield
                    assert(data(Code.SankeyChart)(s0) == "Coal\u001ePower\u001eHomes")
                    assert(chart(s1, Code.SankeyChart).exists(_.props.get("links").exists(_.endsWith("3\u001f2\u001f4.0"))))
            }
        }
    }

end ChartsTest
