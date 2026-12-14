package kyo.gpui

import kyo.*
import kyo.gpui.internal.Ffi
import kyo.gpui.internal.GpuiBackend
import kyo.gpui.internal.TestFfi
import scala.scalanative.unsafe.*

/** Runs kyo-ui values in GPUI's headless `TestApp`: no display, no GPU, simulated input.
  *
  * The process has one harness thread and one window, so suites that use it must run one test at a time (see [[GpuiTest]]).
  */
object Headless:

    private lazy val started: Unit =
        Ffi.kg_set_event_callback(GpuiBackend.callback)
        val thread = new Thread(() => TestFfi.kg_test_loop(), "kyo-gpui-headless")
        thread.setDaemon(true)
        thread.start()

    /** Mounts `ui` in a fresh `width` x `height` window for the duration of `f`, then tears it down. */
    def withUI[A, S](width: Int, height: Int)(ui: => UI < (Async & Scope))(f: Window => A < (S & Async & Scope))(using
        Frame
    ): A < (S & Async) =
        Sync.defer {
            started
            TestFfi.kg_test_reset()
            TestFfi.kg_test_open(width.toFloat, height.toFloat)
        }.andThen(Scope.run {
            Scope.ensure(Sync.defer(TestFfi.kg_test_reset())).andThen(
                ui.map(GpuiBackend.mount).andThen(f(Window(width, height)))
            )
        })

    final class Window(val width: Int, val height: Int):

        /** Draws a frame and returns the tree with its layout. */
        def snapshot(using Frame): Snapshot < Sync =
            Sync.defer {
                val s = TestFfi.kg_test_snapshot()
                try Snapshot.parse(fromCString(s))
                finally TestFfi.kg_string_free(s)
            }

        /** Polls [[snapshot]] until `p` holds or about five seconds pass, and returns the last one. */
        def await(p: Snapshot => Boolean)(using Frame): Snapshot < Async =
            Loop(0) { attempt =>
                snapshot.map { s =>
                    if p(s) || attempt >= 500 then Loop.done(s)
                    else Async.sleep(10.millis).andThen(Loop.continue(attempt + 1))
                }
            }

        /** Clicks the center of `node`'s bounds. */
        def click(node: Snapshot)(using Frame): Unit < Sync =
            at(node)((x, y) => TestFfi.kg_test_click(x, y))

        /** Moves the pointer to the center of `node`'s bounds. */
        def hover(node: Snapshot)(using Frame): Unit < Sync =
            at(node)((x, y) => TestFfi.kg_test_hover(x, y))

        /** Moves the pointer to (`x`, `y`). */
        def hoverAt(x: Double, y: Double)(using Frame): Unit < Sync =
            Sync.defer(TestFfi.kg_test_hover(x.toFloat, y.toFloat))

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
abstract class GpuiTest extends kyo.test.Test[Any]:
    override def config = super.config.sequential.globallySequential(true)
