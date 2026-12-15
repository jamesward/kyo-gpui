package kyo.gpui.runtime

import java.util.concurrent.ConcurrentHashMap
import kyo.*
import kyo.gpui.runtime.FfiCodes.*
import scala.scalanative.unsafe.*

/** The event handlers of every node, and the C callback through which the shim reports pointer events on the GPUI main thread. */
private[gpui] object Events:

    /** One node's handlers. */
    final case class Handlers(click: Maybe[Any < Async] = Absent, hoverIn: Maybe[Any < Async] = Absent, hoverOut: Maybe[Any < Async] = Absent):
        /** The `kg_node_set_listeners` mask for these handlers. */
        def mask: Int =
            (if click.nonEmpty then Listen.Click else 0) | (if hoverIn.nonEmpty || hoverOut.nonEmpty then Listen.Hover else 0)

    private val handlers = new ConcurrentHashMap[java.lang.Long, Handlers]()

    private val debug = sys.env.contains("KYO_GPUI_DEBUG")

    /** Sets `node`'s listeners and keeps `h` as its handlers until the enclosing `Scope` closes. */
    def register(node: Long, h: Handlers)(using Frame): Unit < (Sync & Scope) =
        Sync.defer(Ffi.kg_node_set_listeners(node, h.mask)).andThen(
            if h.mask == 0 then Kyo.unit
            else Sync.defer(discard(handlers.put(node, h))).andThen(Scope.ensure(Sync.defer(discard(handlers.remove(node)))))
        )

    /** The C callback the shim calls on the GPUI main thread. It only starts a fiber, so it never blocks the UI thread. */
    val callback: CFuncPtr2[Long, Int, Unit] = CFuncPtr2.fromScalaFunction[Long, Int, Unit]((node, kind) => dispatch(node, kind))

    private def dispatch(node: Long, kind: Int): Unit =
        val h = Option(handlers.get(node))
        if debug then java.lang.System.err.println(s"kyo-gpui: dispatch node=$node kind=$kind handlers=${h.nonEmpty}")
        h.foreach { h =>
            val action =
                if kind == Event.Click then h.click
                else if kind == Event.HoverEnter then h.hoverIn
                else if kind == Event.HoverLeave then h.hoverOut
                else Absent
            action.foreach(start)
        }
    end dispatch

    /** Runs `action` on its own fiber, reporting a failure on stderr. */
    def start(action: Any < Async): Unit =
        import AllowUnsafe.embrace.danger
        given Frame = Frame.internal
        val task: Unit < Async =
            Abort.run[Throwable](Abort.catching[Throwable](action.unit)).map {
                case Result.Success(_) => ()
                case failure           => Console.printLineErr(s"kyo-gpui: event handler failed: $failure")
            }
        discard(Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(task)))
    end start

end Events
