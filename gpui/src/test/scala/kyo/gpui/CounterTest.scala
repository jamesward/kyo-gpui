package kyo.gpui

import examples.Counter
import kyo.*

class CounterTest extends GpuiTest:

    private def counter[A](f: Headless.Window => A < (Async & Scope))(using Frame): A < Async =
        Headless.withUI(Counter.width, Counter.height)(Counter.ui)(f)

    private def press(w: Headless.Window, label: String, expect: String)(using Frame): Snapshot < Async =
        w.snapshot.map { s =>
            s.clickable(label) match
                case Present(b) => w.click(b).andThen(w.await(_.textContent.contains(expect)))
                case Absent     => throw new AssertionError(s"no clickable '$label' in: ${s.textContent}")
        }

    "shows the initial count" in {
        counter { w =>
            w.await(_.textContent.contains("Count: 0")).map(s => assert(s.textContent.contains("Count: 0")))
        }
    }

    "+, − and Reset update the count" in {
        counter { w =>
            for
                _ <- w.await(_.clickable("+").nonEmpty)
                a <- press(w, "+", "Count: 1")
                b <- press(w, "+", "Count: 2")
                c <- press(w, "−", "Count: 1")
                d <- press(w, "Reset", "Count: 0")
            yield
                assert(a.textContent.contains("Count: 1"))
                assert(b.textContent.contains("Count: 2"))
                assert(c.textContent.contains("Count: 1"))
                assert(d.textContent.contains("Count: 0"))
        }
    }

    "the message appears at 5 inside the window" in {
        val message = "That's a lot of clicks."
        counter { w =>
            for
                _ <- w.await(_.clickable("+").nonEmpty)
                _ <- Kyo.foreachDiscard(1 to 5)(i => press(w, "+", s"Count: $i"))
                // The node mounts a frame before it is laid out, so wait for its bounds too.
                s <- w.await(_.textNode(message).exists(_.bounds.nonEmpty))
            yield
                val node = s.textNode(message)
                assert(node.nonEmpty, s.textContent)
                assert(node.flatMap(_.bounds).exists(w.shows), s"message laid out outside the ${w.width}x${w.height} window: $node")
        }
    }

end CounterTest
