package kyo.gpui.runtime

import kyo.*

/** Runs a mounted tree in GPUI's headless `TestApp`: no display, no GPU, simulated input.
  *
  * The process has one harness thread and one window, so suites that use it must run one test at a time (see [[HeadlessTest]]).
  */
private[gpui] object Headless:

    private lazy val started: Unit =
        Ffi.ensureLinked()
        Ffi.kg_set_event_callback(Events.dispatch)
        val thread = new Thread(() => TestFfi.kg_test_loop(), "kyo-gpui-headless")
        thread.setDaemon(true)
        thread.start()

    /** Runs `mount` in a fresh `width` x `height` window for the duration of `f`, then tears it down. */
    def run[A, S](width: Int, height: Int)(mount: => Unit < (Async & Scope))(f: Window => A < (S & Async & Scope))(using
        Frame
    ): A < (S & Async) =
        Sync.defer {
            started
            TestFfi.kg_test_reset()
            TestFfi.kg_test_open(width.toFloat, height.toFloat)
        }.andThen(Scope.run {
            Scope.ensure(Sync.defer(TestFfi.kg_test_reset())).andThen(mount.andThen(f(Window(width, height))))
        })

    final class Window(val width: Int, val height: Int):

        /** Draws a frame and returns the tree with its layout. */
        def snapshot(using Frame): Snapshot < Sync =
            Sync.defer(Snapshot.parse(TestFfi.kg_test_snapshot()))

        /** Polls [[snapshot]] until `p` holds or about five seconds pass, and returns the last one. */
        def await(p: Snapshot => Boolean)(using Frame): Snapshot < Async =
            Loop(0) { attempt =>
                snapshot.map { s =>
                    if p(s) || attempt >= 500 then Loop.done(s)
                    else Async.sleep(10.millis).andThen(Loop.continue(attempt + 1))
                }
            }


        /** Clicks the center of `node`'s bounds, once they have held still for two frames (up to about a second): on a slow machine
          * the layout can still be moving when a test finds the node, and a click at its old bounds misses.
          */
        def click(node: Snapshot)(using Frame): Unit < Async =
            settled(node).map(at(_)((x, y) => TestFfi.kg_test_click(x, y)))

        private def settled(node: Snapshot)(using Frame): Snapshot < Async =
            Loop(0, node) { (attempt, last) =>
                snapshot.map(_.find(_.id == node.id)).map {
                    case Present(now) if now.bounds == last.bounds || attempt >= 100 => Loop.done(now)
                    case Present(now) => Async.sleep(10.millis).andThen(Loop.continue(attempt + 1, now))
                    case Absent       => Loop.done(last)
                }
            }

        /** Moves the pointer to the center of `node`'s bounds. */
        def hover(node: Snapshot)(using Frame): Unit < Sync =
            at(node)((x, y) => TestFfi.kg_test_hover(x, y))

        /** Clicks at (`x`, `y`), for a part of a widget that has no node of its own, such as an alert's close button. */
        def clickAt(x: Double, y: Double)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_click(x.toFloat, y.toFloat))

        /** Moves the pointer to (`x`, `y`). */
        def hoverAt(x: Double, y: Double)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_hover(x.toFloat, y.toFloat))

        /** Scrolls the element under (`x`, `y`) by `dy` pixels; a negative `dy` shows what is below. */
        def scrollAt(x: Double, y: Double, dy: Double)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_scroll(x.toFloat, y.toFloat, 0, dy.toFloat))

        /** Drags with the left button from (`x0`, `y0`) to (`x1`, `y1`), releasing it there. */
        def dragAt(x0: Double, y0: Double, x1: Double, y1: Double)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_drag(x0.toFloat, y0.toFloat, x1.toFloat, y1.toFloat))

        /** Presses `keys`, space-separated keystrokes such as `down enter`, on the focused widget. */
        def press(keys: String)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_keys(keys))

        /** Types `text` into the focused widget, one keystroke a character. */
        def typeText(text: String)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_type(text))

        /** Whether `r` lies inside the window, so a user would see it. */
        def shows(r: Rect): Boolean = r.x >= 0 && r.y >= 0 && r.right <= width && r.bottom <= height

        private def at(node: Snapshot)(f: (Float, Float) => Unit)(using Frame): Unit < Sync =
            Sync.defer {
                val b = node.bounds.getOrElse(throw new AssertionError(s"node ${node.id} has no bounds in the last frame"))
                f(b.centerX.toFloat, b.centerY.toFloat)
            }

    end Window

end Headless

/** Base for suites that drive [[Headless]]: their tests share one window, so they run one at a time across the process. */
abstract class HeadlessTest extends kyo.test.Test[Any]:
    override def config = super.config.sequential.globallySequential(true)
