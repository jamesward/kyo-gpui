package kyo.gpui.runtime

import kyo.*
import scala.scalanative.unsafe.*

/** Runs GPUI's event loop with a mounted tree. */
private[gpui] object EventLoop:

    /** Points the shim's event callbacks at kyo, runs `mount` on a fiber, and runs GPUI on the calling thread (the main thread) until
      * the last window closes. Then it interrupts `mount`'s fibers. Returns false when GPUI fails to start; it has printed why.
      *
      * @param mount
      *   builds the tree and keeps it live; it runs in the window's `Scope`, which stays open until the window closes
      */
    def run(title: String, width: Int, height: Int)(mount: => Unit < (Async & Scope))(using Frame): Boolean =
        import AllowUnsafe.embrace.danger
        Links.ensure()
        Ffi.kg_set_event_callback(Events.callback)
        val app: Unit < Async = Scope.run(mount.andThen(Async.never))
        val fiber             = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(app))
        val ok                = Zone(Ffi.kg_run(toCString(title), width.toFloat, height.toFloat))
        discard(fiber.unsafe.interrupt())
        ok
    end run

end EventLoop
