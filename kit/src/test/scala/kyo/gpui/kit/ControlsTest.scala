package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class ControlsTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(480, 360)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.nonEmpty)

    private def bounds(s: Snapshot, code: Int): kyo.gpui.runtime.Rect = s.widgets(code).head.bounds.get

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "a radio group selects the clicked option, and shows its ref" in {
        Signal.initRef("small").map { size =>
            show(RadioGroup(size)("Small" -> "small", "Large" -> "large")) { w =>
                for
                    s0 <- w.await(laidOut(Code.RadioGroup))
                    b = bounds(s0, Code.RadioGroup)
                    // Two options stacked: the second is in the lower half.
                    _  <- w.clickAt(b.x + 10, b.y + b.height * 0.75)
                    v  <- until(size)(_ == "large")
                    s1 <- w.await(_.widgets(Code.RadioGroup).exists(_.value == "1"))
                yield
                    assert(s0.widgets(Code.RadioGroup).head.value == "0")
                    assert(v == "large")
                    assert(s1.widgets(Code.RadioGroup).head.value == "1")
            }
        }
    }

    "a rating sets the clicked star" in {
        Signal.initRef(1).map { stars =>
            // In a row, the widget is as wide as its stars; a column would stretch it.
            show(Row(Rating(stars))) { w =>
                for
                    s <- w.await(laidOut(Code.Rating))
                    b = bounds(s, Code.Rating)
                    _ <- w.clickAt(b.x + b.width * 0.7, b.centerY)
                    v <- until(stars)(_ == 4)
                yield assert(v == 4, s"clicked the fourth of five stars; rating is $v")
            }
        }
    }

    "a slider follows its ref, and a click on its track sets it" in {
        Signal.initRef(10.0).map { v =>
            show(Column(Slider(v).range(0, 100)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Slider))
                    _  <- v.set(40)
                    _  <- w.await(_.widgets(Code.Slider).exists(_.value == "40.0"))
                    b = bounds(s0, Code.Slider)
                    _  <- w.clickAt(b.x + b.width * 0.8, b.centerY)
                    set <- until(v)(_ > 60)
                yield assert(set > 60, s"clicked at 80% of the track; value is $set")
            }
        }
    }

    "tabs show the selected panel" in {
        Signal.initRef(0).map { tab =>
            show(Tabs(tab)("One" -> Label("first panel"), "Two" -> Label("second panel"))) { w =>
                for
                    s0 <- w.await(_.labelled("first panel").exists(_.bounds.nonEmpty))
                    _  <- tab.set(1)
                    s1 <- w.await(_.labelled("second panel").exists(_.bounds.nonEmpty))
                yield
                    assert(s0.labelled("second panel").forall(_.bounds.isEmpty))
                    assert(s1.labelled("first panel").forall(_.bounds.isEmpty))
            }
        }
    }

    "pagination shows its page" in {
        Signal.initRef(2).map { page =>
            show(Pagination(page, 10)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Pagination))
                    _  <- page.set(7)
                    s1 <- w.await(_.widgets(Code.Pagination).exists(_.value == "7"))
                yield
                    assert(s0.widgets(Code.Pagination).head.props.get("total").contains("10"))
                    assert(s1.widgets(Code.Pagination).head.value == "7")
            }
        }
    }

    "a collapsible's header toggles its content" in {
        Signal.initRef(false).map { open =>
            show(Collapsible(open, Label("Details"), Label("hidden text"))) { w =>
                for
                    s0 <- w.await(_.labelled("Details").exists(_.bounds.nonEmpty))
                    _  <- w.click(s0.labelled("Details").get)
                    o  <- until(open)(identity)
                    s1 <- w.await(_.labelled("hidden text").exists(_.bounds.nonEmpty))
                yield
                    assert(s0.labelled("hidden text").forall(_.bounds.isEmpty))
                    assert(o)
                    assert(s1.labelled("hidden text").exists(_.bounds.nonEmpty))
            }
        }
    }

    "an accordion opens the panels in its ref" in {
        Signal.initRef(Set.empty[Int]).map { open =>
            show(Accordion(open)("A" -> Label("panel a"), "B" -> Label("panel b"))) { w =>
                for
                    s0 <- w.await(laidOut(Code.Accordion))
                    _  <- open.set(Set(1))
                    s1 <- w.await(_.labelled("panel b").exists(_.bounds.nonEmpty))
                yield
                    assert(s0.labelled("panel b").forall(_.bounds.isEmpty))
                    assert(s1.labelled("panel a").forall(_.bounds.isEmpty))
            }
        }
    }

end ControlsTest
