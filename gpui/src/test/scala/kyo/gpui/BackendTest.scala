package kyo.gpui

import kyo.*
import kyo.UI.*

class BackendTest extends GpuiTest:

    private def mount[A](ui: => UI < (Async & Scope))(f: Headless.Window => A < (Async & Scope))(using Frame): A < Async =
        Headless.withUI(400, 300)(ui)(f)

    "renders static text in order" in {
        mount(div(h1("Title"), p("a ", span("b"), " c"))) { w =>
            w.await(_.textContent.nonEmpty).map(s => assert(s.textContent == "Titlea b c"))
        }
    }

    "a reactive text node follows its signal" in {
        Signal.initRef("one").map { ref =>
            mount(div(p(ref.map(identity)))) { w =>
                for
                    a <- w.await(_.textContent == "one")
                    _ <- ref.set("two")
                    b <- w.await(_.textContent == "two")
                yield
                    assert(a.textContent == "one")
                    assert(b.textContent == "two")
            }
        }
    }

    "when adds and removes its subtree" in {
        Signal.initRef(false).map { on =>
            mount(div(p("x"), UI.when(on)(p("shown")))) { w =>
                for
                    a <- w.await(_.textContent == "x")
                    _ <- on.set(true)
                    b <- w.await(_.textContent == "xshown")
                    _ <- on.set(false)
                    c <- w.await(_.textContent == "x")
                yield
                    assert(a.textContent == "x")
                    assert(b.textContent == "xshown")
                    assert(c.textContent == "x")
            }
        }
    }

    "foreach renders one child per element" in {
        Signal.initRef(Chunk("a", "b")).map { items =>
            mount(ul(items.foreach(i => li(i)))) { w =>
                for
                    a <- w.await(_.textContent == "ab")
                    _ <- items.set(Chunk("c", "a", "b"))
                    b <- w.await(_.textContent == "cab")
                yield
                    assert(a.textContent == "ab")
                    assert(b.textContent == "cab")
            }
        }
    }

    "a click runs the handler of the clicked button only" in {
        for
            a <- AtomicInt.init
            b <- AtomicInt.init
            r <- mount(div(button("A").onClick(a.incrementAndGet), button("B").onClick(b.incrementAndGet))) { w =>
                for
                    s  <- w.await(_.clickable("B").nonEmpty)
                    _  <- w.click(s.clickable("B").get)
                    _  <- Loop(0)(i => b.get.map(n => if n > 0 || i > 500 then Loop.done(()) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))
                    av <- a.get
                    bv <- b.get
                yield (av, bv)
            }
        yield assert(r == (0, 1))
    }

    "a disabled button ignores clicks" in {
        for
            n <- AtomicInt.init
            v <- mount(div(button("Go").disabled(true).onClick(n.incrementAndGet))) { w =>
                for
                    s <- w.await(_.textNode("Go").nonEmpty)
                    _ <- w.click(s.textNode("Go").get)
                    _ <- Async.sleep(100.millis)
                    v <- n.get
                yield v
            }
        yield assert(v == 0)
    }

    "hover events reach onHover and onUnhover" in {
        Signal.initRef("out").map { state =>
            mount(div(button("H").onHover(state.set("in")).onUnhover(state.set("out")), p(state.map(identity)))) { w =>
                for
                    t <- w.await(_.textNode("H").nonEmpty)
                    _ <- w.hover(t.textNode("H").get)
                    a <- w.await(_.textContent.endsWith("in"))
                    _ <- w.hoverAt(399, 299)
                    b <- w.await(_.textContent.endsWith("out"))
                yield
                    assert(a.textContent.endsWith("in"))
                    assert(b.textContent.endsWith("out"))
            }
        }
    }

end BackendTest
