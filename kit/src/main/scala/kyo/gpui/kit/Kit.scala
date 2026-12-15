package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.Inputs
import kyo.gpui.kit.internal.KitBackend
import kyo.gpui.runtime.EventLoop
import kyo.gpui.runtime.Ffi

/** Runs a [[View]] in a native GPUI window with gpui-component's theme and widgets.
  *
  * GPUI owns the process's main thread, so [[run]] blocks the calling thread (call it from `main`) until the window closes. The view
  * runs in the window's `Scope`, so fibers it starts stop when the window closes.
  */
object Kit:

    /** Opens a window showing `view` and blocks until it closes, then interrupts the view's fibers.
      *
      * @throws KitException
      *   when GPUI can't start, for example without a display; the reason is printed on stderr
      */
    def run(title: String = "kyo-gpui-kit", width: Int = 800, height: Int = 600)(view: => View < (Async & Scope))(using Frame): Unit =
        Ffi.kg_set_text_callback(Inputs.textCallback)
        if !EventLoop.run(title, width, height)(view.map(KitBackend.mount)) then
            throw KitException("GPUI failed to start; see the message above")
    end run

end Kit

/** GPUI could not run a window. */
final class KitException(message: String) extends RuntimeException(message)

/** A `main` that runs [[view]] with [[Kit.run]]. */
abstract class KitApp:
    def title: String  = "kyo-gpui-kit"
    def width: Int     = 800
    def height: Int    = 600
    def view: View < (Async & Scope)

    final def main(args: Array[String]): Unit =
        // kyo's scheduler threads keep the process alive after the window closes, so exit explicitly.
        try
            Kit.run(title, width, height)(view)(using Frame.internal)
            sys.exit(0)
        catch
            case e: KitException =>
                java.lang.System.err.println(s"kyo-gpui-kit: ${e.getMessage}")
                sys.exit(1)
end KitApp
