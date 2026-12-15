package kyo.gpui.kit.internal

import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kyo.*
import kyo.gpui.kit.Input
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*
import kyo.gpui.runtime.Regions
import scala.scalanative.unsafe.*

/** Text inputs bound both ways to a `SignalRef[String]`.
  *
  * Each ref has a [[Binding]] whose key names the input's state in the shim (`kg_widget_set_key`), so when a region rebuilds an
  * input bound to the same ref, the new node takes over the old one's text, caret and focus. `Signal.observe` closes a value's
  * `Scope` before rendering the next, so a region's rebuild briefly leaves a binding unused; unused bindings stay for
  * [[idleNanos]] before they are dropped, long enough for any rebuild to pick them up again.
  */
private[kit] object Inputs:

    /** Keys have the top bits set, apart from node ids, which the shim uses for widgets without a key. */
    private val firstKey  = 1L << 62
    private val idleNanos = 1_000_000_000L

    /** One ref's input state: its key, the text its widget last reported, the input nodes that use it, and since when none do. */
    final private class Binding(val key: Long, val ref: SignalRef[String], initial: String):
        @volatile var reported: String = initial
        var users: Int                 = 0
        var idleSince: Long            = 0

    private val lock    = new Object
    private val byRef   = new IdentityHashMap[SignalRef[String], Binding]()
    private val byKey   = new ConcurrentHashMap[java.lang.Long, Binding]()
    private var nextKey = firstKey

    private def acquire(ref: SignalRef[String], initial: String): Binding = lock.synchronized {
        val now = java.lang.System.nanoTime()
        val idle = byRef.values.toArray(Array.empty[Binding]).filter(b => b.users == 0 && now - b.idleSince > idleNanos)
        idle.foreach { b =>
            discard(byRef.remove(b.ref))
            discard(byKey.remove(b.key))
        }
        val b = Option(byRef.get(ref)).getOrElse {
            nextKey += 1
            val created = Binding(nextKey, ref, initial)
            discard(byRef.put(ref, created))
            discard(byKey.put(created.key, created))
            created
        }
        b.users += 1
        b
    }

    private def release(b: Binding): Unit = lock.synchronized {
        b.users -= 1
        if b.users == 0 then b.idleSince = java.lang.System.nanoTime()
    }

    /** Called on the GPUI main thread as the user edits an input. Sets the ref there and then, so edits apply in order. */
    val textCallback: CFuncPtr3[Long, Int, CString, Unit] = CFuncPtr3.fromScalaFunction[Long, Int, CString, Unit] { (key, kind, text) =>
        if kind == Event.Change then
            Option(byKey.get(key)).foreach { b =>
                import AllowUnsafe.embrace.danger
                given Frame = Frame.internal
                val value   = fromCString(text)
                b.reported = value
                discard(Sync.Unsafe.evalOrThrow(b.ref.set(value)))
            }
    }

    private def setValue(id: Long, value: String): Unit = Zone(Ffi.kg_widget_set_value(id, toCString(value)))

    /** Appends an input showing the ref's value and pushes the ref's later values to it for the rest of the enclosing `Scope`,
      * skipping the text the widget itself just reported, so typing never moves the caret. It reads the ref's latest value rather
      * than the observed one, so a burst of keystrokes never replays a stale value.
      */
    def render(i: Input, parent: Long)(using Frame): Unit < (Async & Scope) =
        for
            initial <- i.value.get
            b       <- Sync.defer(acquire(i.value, initial))
            _       <- Scope.ensure(Sync.defer(release(b)))
            id <- KitBackend.widget(parent, Widget.Input) { id =>
                Ffi.kg_widget_set_key(id, b.key)
                Zone(Ffi.kg_widget_set_placeholder(id, toCString(i.placeholder)))
                setValue(id, initial)
            }
            _ <- Fiber.init(i.value.observe { _ =>
                i.value.get.map { latest =>
                    Sync.defer {
                        if latest != b.reported then
                            b.reported = latest
                            setValue(id, latest)
                            Ffi.kg_commit()
                    }
                }
            })
        yield ()

end Inputs
