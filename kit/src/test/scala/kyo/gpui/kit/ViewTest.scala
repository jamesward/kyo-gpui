package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*

class ViewTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(400, 300)(view)(f)

    private def button(s: Snapshot, text: String): Snapshot =
        s.labelled(text).getOrElse(throw new AssertionError(s"no '$text' in ${s.widgetTexts}"))

    "a label follows its signal without rebuilding" in {
        Signal.initRef(0).map { n =>
            show(Column(Label(n.map(i => s"n = $i")), Button("+").onClick(n.getAndUpdate(_ + 1)))) { w =>
                for
                    before <- w.await(_.labelled("n = 0").nonEmpty)
                    _      <- w.click(button(before, "+"))
                    after  <- w.await(_.labelled("n = 1").nonEmpty)
                yield assert(before.labelled("n = 0").map(_.id) == after.labelled("n = 1").map(_.id), "the label was rebuilt")
            }
        }
    }

    "when shows and hides its view" in {
        Signal.initRef(false).map { shown =>
            show(Column(Button("toggle").onClick(shown.getAndUpdate(!_)), View.when(shown)(Label("shown")))) { w =>
                for
                    s0 <- w.await(_.labelled("toggle").nonEmpty)
                    _  <- w.click(button(s0, "toggle"))
                    s1 <- w.await(_.labelled("shown").nonEmpty)
                    _  <- w.click(button(s1, "toggle"))
                    s2 <- w.await(_.labelled("shown").isEmpty)
                yield
                    assert(s0.labelled("shown").isEmpty)
                    assert(s1.labelled("shown").nonEmpty)
                    assert(s2.labelled("shown").isEmpty)
            }
        }
    }

    "foreach renders one view per item" in {
        Signal.initRef(Chunk("a", "b")).map { items =>
            show(Column(View.foreach(items)(Label(_)), Button("add").onClick(items.getAndUpdate(_ :+ "c")))) { w =>
                for
                    s0 <- w.await(_.labelled("b").nonEmpty)
                    _  <- w.click(button(s0, "add"))
                    s1 <- w.await(_.labelled("c").nonEmpty)
                yield assert(s1.widgetTexts == Chunk("a", "b", "c", "add"), s1.widgetTexts.toString)
            }
        }
    }

    "only the clicked button's handler runs" in {
        for
            a <- AtomicInt.init
            b <- AtomicInt.init
            r <- show(Row(Button("a").onClick(a.incrementAndGet), Button("b").danger.onClick(b.incrementAndGet))) { w =>
                for
                    s  <- w.await(_.labelled("b").nonEmpty)
                    _  <- w.click(button(s, "b"))
                    _  <- Loop(0)(i => b.get.map(n => if n > 0 || i > 500 then Loop.done(()) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))
                    na <- a.get
                    nb <- b.get
                yield (na, nb)
            }
        yield assert(r == (0, 1), r.toString)
    }

    "an input keeps its text, caret and focus when a region rebuilds it" in {
        for
            name <- Signal.initRef("")
            rev  <- Signal.initRef(0)
            view = Column(
                View.reactive(rev)(r => Column(Label(s"rev $r"), Input(name))),
                Button("rebuild").onClick(rev.getAndUpdate(_ + 1))
            )
            r <- show(view) { w =>
                for
                    s0 <- w.await(_.inputs.exists(_.bounds.nonEmpty))
                    _  <- w.click(s0.inputs.head)
                    _  <- w.typeText("A")
                    // Clicking would move focus to the button, so rebuild by setting the signal.
                    _  <- rev.set(1)
                    s1 <- w.await(_.labelled("rev 1").nonEmpty)
                    _  <- w.typeText("da")
                    _  <- Loop(0)(i => name.get.map(n => if n == "Ada" || i > 500 then Loop.done(()) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))
                    typed <- name.get
                yield (s0.inputs.head.id, s1.inputs.head.id, typed)
            }
        yield
            val (before, after, typed) = r
            assert(before != after, "the region didn't rebuild the input")
            assert(typed == "Ada", s"typing after the rebuild gave '$typed'")
    }

    "two inputs bound to one ref show the same text" in {
        Signal.initRef("").map { name =>
            show(Column(Input(name), Input(name), Label(name))) { w =>
                for
                    s0 <- w.await(_.inputs.forall(_.bounds.nonEmpty))
                    _  <- w.click(s0.inputs.head)
                    _  <- w.typeText("hi")
                    _  <- w.await(_.labelled("hi").nonEmpty)
                    _  <- w.click(s0.inputs(1))
                    _  <- w.typeText("!")
                    s1 <- w.await(_.labelled("hi!").nonEmpty)
                yield assert(s1.labelled("hi!").nonEmpty, s1.widgetTexts.toString)
            }
        }
    }

    "a checkbox sets its ref, and shows the ref's value" in {
        Signal.initRef(false).map { done =>
            show(Column(Checkbox(done).label("Done"), Label(done.map(d => if d then "yes" else "no")))) { w =>
                for
                    s0 <- w.await(_.labelled("Done").exists(_.bounds.nonEmpty))
                    _  <- w.click(s0.labelled("Done").get)
                    s1 <- w.await(s => s.labelled("yes").nonEmpty && s.labelled("Done").exists(_.value == "true"))
                    // A second click asks for the opposite of what the box now shows, so it had taken the ref's value.
                    _  <- w.click(s1.labelled("Done").get)
                    s2 <- w.await(s => s.labelled("no").nonEmpty && s.labelled("Done").exists(_.value == "false"))
                    _  <- done.set(true)
                    s3 <- w.await(_.labelled("Done").exists(_.value == "true"))
                yield
                    assert(s0.labelled("Done").exists(_.value == "false"))
                    assert(s1.labelled("yes").nonEmpty, s1.widgetTexts.toString)
                    assert(s2.labelled("no").nonEmpty, s2.widgetTexts.toString)
                    assert(s3.labelled("Done").exists(_.value == "true"))
            }
        }
    }

    "a progress bar follows its signal, clamped to 0 to 1" in {
        Signal.initRef(0.25).map { p =>
            show(Column(Progress(p), Progress(1.5))) { w =>
                def values(s: Snapshot) = s.widgets(kyo.gpui.runtime.FfiCodes.Widget.Progress).map(_.value)
                for
                    s0 <- w.await(s => values(s) == Chunk("25.0", "100.0"))
                    _  <- p.set(0.5)
                    s1 <- w.await(s => values(s).headOption.contains("50.0"))
                yield
                    assert(values(s0) == Chunk("25.0", "100.0"), values(s0).toString)
                    assert(values(s1).headOption.contains("50.0"), values(s1).toString)
            }
        }
    }

    "a switch sets its ref, and shows the ref's value" in {
        Signal.initRef(true).map { on =>
            show(Column(Switch(on).label("Wi-Fi"), Label(on.map(o => if o then "on" else "off")))) { w =>
                for
                    s0 <- w.await(_.labelled("Wi-Fi").exists(_.bounds.nonEmpty))
                    _  <- w.click(s0.labelled("Wi-Fi").get)
                    s1 <- w.await(s => s.labelled("off").nonEmpty && s.labelled("Wi-Fi").exists(_.value == "false"))
                yield
                    assert(s0.labelled("Wi-Fi").exists(_.value == "true"))
                    assert(s1.labelled("off").nonEmpty, s1.widgetTexts.toString)
            }
        }
    }

    "a chip shows its text, which can follow a signal" in {
        Signal.initRef("draft").map { status =>
            show(Row(Chip("v0.0.2").success, Chip(status).warning)) { w =>
                for
                    s0 <- w.await(_.labelled("draft").exists(_.bounds.nonEmpty))
                    _  <- status.set("published")
                    s1 <- w.await(_.labelled("published").nonEmpty)
                yield
                    assert(s0.widgets(kyo.gpui.runtime.FfiCodes.Widget.Tag).map(_.text) == Chunk("v0.0.2", "draft"))
                    assert(s1.labelled("published").nonEmpty, s1.widgetTexts.toString)
            }
        }
    }

end ViewTest
