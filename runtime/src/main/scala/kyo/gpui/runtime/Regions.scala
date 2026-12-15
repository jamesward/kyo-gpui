package kyo.gpui.runtime

import kyo.*
import kyo.gpui.runtime.FfiCodes.NodeKind
import scala.scalanative.unsafe.*

/** The retained tree's reactive building blocks.
  *
  * A region is a container node with a fiber that observes a signal. On every value it renders the new subtree into a detached
  * node and swaps it in with `kg_node_replace_children`. The fiber runs inside `Signal.observe`'s per-value `Scope`, so nested
  * regions and their handlers are released when the outer value changes.
  */
private[gpui] object Regions:

    /** Creates a node of `kind`, styles it with `init`, and appends it to `parent`. */
    def append(parent: Long, kind: Int)(init: Long => Unit)(using Frame): Long < Sync =
        Sync.defer {
            val id = Ffi.kg_node_create(kind)
            init(id)
            Ffi.kg_node_append_child(parent, id)
            id
        }

    def appendText(parent: Long, value: String)(using Frame): Unit < Sync =
        append(parent, NodeKind.Text)(setText(_, value)).unit

    def setText(id: Long, value: String): Unit = Zone(Ffi.kg_node_set_text(id, toCString(value)))

    /** Appends a container styled by `layout` and forks `observe` on it, scoped to the enclosing render. */
    def region(parent: Long)(layout: Long => Unit)(observe: Long => Unit < Async)(using Frame): Unit < (Async & Scope) =
        append(parent, NodeKind.Element)(layout).map(id => Fiber.init(observe(id)).unit)

    /** A region that renders `render` of each value of `signal`. */
    def reactive[A](parent: Long, signal: Signal[A])(layout: Long => Unit)(render: (A, Long) => Unit < (Async & Scope))(using
        Frame
    ): Unit < (Async & Scope) =
        region(parent)(layout)(container => signal.observe(a => swap(container)(render(a, _))))

    /** Renders into a detached node, then swaps its children into `container` and redraws. */
    def swap(container: Long)(fill: Long => Unit < (Async & Scope))(using Frame): Unit < (Async & Scope) =
        Sync.defer(Ffi.kg_node_create(NodeKind.Element)).map { staging =>
            fill(staging).andThen(Sync.defer {
                Ffi.kg_node_replace_children(container, staging)
                Ffi.kg_commit()
            })
        }

    /** Keeps `id`'s text equal to `signal`'s value for the rest of the enclosing `Scope`. */
    def bindText(id: Long, signal: Signal[String])(using Frame): Unit < (Async & Scope) =
        Fiber.init(signal.observe(v => Sync.defer { setText(id, v); Ffi.kg_commit() })).unit

    /** Makes `root` the window's content and redraws. */
    def show(root: Long)(using Frame): Unit < Sync =
        Sync.defer {
            Ffi.kg_set_root(root)
            Ffi.kg_commit()
        }

end Regions
