package kyo.gpui.internal

import java.util.concurrent.ConcurrentHashMap
import kyo.*
import kyo.UI.Ast.*
import kyo.gpui.internal.FfiCodes.*
import scala.scalanative.unsafe.*

/** Renders a kyo-ui [[UI]] into the Rust shim's retained node tree.
  *
  * Each element becomes one GPUI `div`. Each `Reactive` or `Foreach` becomes a container node with a fiber that observes the signal;
  * on every value it renders the new subtree into a detached node and swaps it in with `kg_node_replace_children`. The observing fiber
  * runs inside `Signal.observe`'s per-value `Scope`, so nested regions and their event handlers are released when the outer value
  * changes.
  */
private[gpui] object GpuiBackend:

    /** Event handlers of one node, called from the GPUI main thread through [[callback]]. */
    final private case class Handlers(click: Maybe[Any < Async], hoverIn: Maybe[Any < Async], hoverOut: Maybe[Any < Async])

    private val handlers = new ConcurrentHashMap[java.lang.Long, Handlers]()

    /** The C callback the shim calls on the GPUI main thread. It only starts a fiber, so it never blocks the UI thread. */
    val callback: CFuncPtr2[Long, Int, Unit] = CFuncPtr2.fromScalaFunction[Long, Int, Unit]((node, kind) => dispatch(node, kind))

    private val debug = sys.env.contains("KYO_GPUI_DEBUG")

    private def dispatch(node: Long, kind: Int): Unit =
        val h = handlers.get(node)
        if debug then java.lang.System.err.println(s"kyo-gpui: dispatch node=$node kind=$kind handlers=${h != null}")
        if h != null then
            val action =
                if kind == Event.Click then h.click
                else if kind == Event.HoverEnter then h.hoverIn
                else if kind == Event.HoverLeave then h.hoverOut
                else Absent
            action.foreach(start)
        end if
    end dispatch

    private def start(action: Any < Async): Unit =
        import AllowUnsafe.embrace.danger
        given Frame = Frame.internal
        val task: Unit < Async =
            Abort.run[Throwable](Abort.catching[Throwable](action.unit)).map {
                case Result.Success(_) => ()
                case failure           => Console.printLineErr(s"kyo-gpui: event handler failed: $failure")
            }
        discard(Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(task)))
    end start

    /** Builds the root node for `ui`, makes it the window's content, and keeps its reactive regions running until the scope closes. */
    def mount(ui: UI)(using Frame): Unit < (Async & Scope) =
        for
            root <- Sync.defer {
                Links.ensure()
                val id = Ffi.kg_node_create(NodeKind.Element)
                Defaults.root(id)
                id
            }
            _ <- render(ui, root, row = false)
            _ <- Sync.defer {
                Ffi.kg_set_root(root)
                Ffi.kg_commit()
            }
        yield ()

    private def render(ui: UI, parent: Long, row: Boolean)(using Frame): Unit < (Async & Scope) =
        ui match
            case t: Text            => Sync.defer(appendText(parent, t.value))
            case f: Fragment[?]     => Kyo.foreachDiscard(f.children)(render(_, parent, row))
            case k: KeyedChild[?]   => render(k.child, parent, row)
            case r: Reactive[?]     => region(parent, row)(container => r.signal.observe(u => swap(container, row)(render(u, _, row))))
            case fe: Foreach[a, ?]  => renderForeach(fe, parent, row)
            case e: Element         => element(e, parent)
            case _: RawHtml         => Kyo.unit

    private def renderForeach[A](fe: Foreach[A, ?], parent: Long, row: Boolean)(using Frame): Unit < (Async & Scope) =
        region(parent, row) { container =>
            fe.signal.observe { items =>
                swap(container, row)(target => Kyo.foreachDiscard(items.zipWithIndex)((a, i) => render(fe.render(i, a), target, row)))
            }
        }

    /** Appends a container for a reactive region and forks `observe`, scoped to the enclosing render. */
    private def region(parent: Long, row: Boolean)(observe: Long => Unit < Async)(using Frame): Unit < (Async & Scope) =
        Sync.defer {
            val id = Ffi.kg_node_create(NodeKind.Element)
            Defaults.container(id, row)
            Ffi.kg_node_append_child(parent, id)
            id
        }.map(id => Fiber.init(observe(id)).unit)

    /** Renders into a detached node, then swaps its children into `container` and redraws. */
    private def swap(container: Long, row: Boolean)(fill: Long => Unit < (Async & Scope))(using Frame): Unit < (Async & Scope) =
        Sync.defer(Ffi.kg_node_create(NodeKind.Element)).map { staging =>
            fill(staging).andThen(Sync.defer {
                Ffi.kg_node_replace_children(container, staging)
                Ffi.kg_commit()
            })
        }

    private def appendText(parent: Long, value: String): Unit =
        val id = Ffi.kg_node_create(NodeKind.Text)
        Zone(Ffi.kg_node_set_text(id, toCString(value)))
        Ffi.kg_node_append_child(parent, id)

    private def element(e: Element, parent: Long)(using Frame): Unit < (Async & Scope) =
        val attrs    = e.attrs
        val disabled = e match
            case b: Button => b.disabled.contains(true)
            case _         => false
        val row = Defaults.isRow(e)
        val h = Handlers(
            click = if disabled then Absent else attrs.onClick.orElse(attrs.onClickSelf),
            hoverIn = attrs.onHover,
            hoverOut = attrs.onUnhover
        )
        Sync.defer {
            val id = Ffi.kg_node_create(NodeKind.Element)
            Defaults.element(id, e, row)
            StyleLowering(id, attrs.uiStyle)
            if attrs.hidden.contains(true) then Ffi.kg_style_set(id, State.Base, Prop.Display, 2, 0, 0, 0, 0)
            if disabled then Ffi.kg_style_set(id, State.Base, Prop.Opacity, 0, 0.5f, 0, 0, 0)
            val mask = (if h.click.nonEmpty then Listen.Click else 0) |
                (if h.hoverIn.nonEmpty || h.hoverOut.nonEmpty then Listen.Hover else 0)
            Ffi.kg_node_set_listeners(id, mask)
            Ffi.kg_node_append_child(parent, id)
            (id, mask)
        }.map { (id, mask) =>
            val registered: Unit < (Sync & Scope) =
                if mask == 0 then Kyo.unit
                else
                    Sync.defer(discard(handlers.put(id, h))).andThen(Scope.ensure(Sync.defer(discard(handlers.remove(id)))))
            registered.andThen(Kyo.foreachDiscard(e.children)(render(_, id, row)))
        }
    end element

end GpuiBackend
