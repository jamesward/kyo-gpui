package kyo.gpui

import kyo.*
import kyo.gpui.internal.Ffi
import kyo.gpui.internal.GpuiBackend
import scala.scalanative.unsafe.*

/** Runs a kyo-ui [[UI]] in a native GPUI window.
  *
  * GPUI must own the process's main thread, so [[run]] blocks the calling thread (call it from `main`) until the window closes. The
  * UI is built and kept reactive by a fiber on kyo's scheduler; event handlers run as fibers too. `ui` runs in the window's `Scope`,
  * so fibers it starts with `Fiber.init` (a ticker, a subscription) stop when the window closes.
  */
object Gpui:

    /** Opens a window showing `ui` and blocks until it closes, then interrupts the UI's fibers.
      *
      * @throws GpuiException
      *   when GPUI can't start, for example without a display; the reason is printed on stderr
      */
    def run(title: String = "kyo-gpui", width: Int = 800, height: Int = 600)(ui: => UI < (Async & Scope))(using Frame): Unit =
        import AllowUnsafe.embrace.danger
        Ffi.kg_set_event_callback(GpuiBackend.callback)
        val app: Unit < Async = Scope.run(ui.map(GpuiBackend.mount).andThen(Async.never))
        val fiber             = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(app))
        val ok = Zone(Ffi.kg_run(toCString(title), width.toFloat, height.toFloat))
        discard(fiber.unsafe.interrupt())
        if !ok then throw GpuiException("GPUI failed to start; see the message above")
    end run

end Gpui

/** GPUI could not run a window. */
final class GpuiException(message: String) extends RuntimeException(message)

/** A `main` that runs [[ui]] with [[Gpui.run]]. */
abstract class GpuiApp:
    def title: String  = "kyo-gpui"
    def width: Int     = 800
    def height: Int    = 600
    def ui: UI < (Async & Scope)

    final def main(args: Array[String]): Unit =
        // kyo's scheduler threads keep the process alive after the window closes, so exit explicitly.
        try
            Gpui.run(title, width, height)(ui)(using Frame.internal)
            sys.exit(0)
        catch
            case e: GpuiException =>
                java.lang.System.err.println(s"kyo-gpui: ${e.getMessage}")
                sys.exit(1)
end GpuiApp
