package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** An item of a [[TreeView]] and the items nested under it. An item with children is a folder, which opens and closes. */
final case class TreeNode[A](value: A, children: Chunk[TreeNode[A]]) derives CanEqual

object TreeNode:
    def apply[A](value: A, children: TreeNode[A]*): TreeNode[A] = TreeNode(value, Chunk.from(children))

/** A tree of `roots`, a row each drawn by `render`, indented by depth, scrolling inside [[height]] pixels, bound both ways to
  * `selected`: clicking a row selects its item (and opens or closes a folder), and setting `selected` highlights it, opening the
  * folders around it. [[withExpanded]] binds the open folders to a ref. Every row must be as tall as the first.
  */
final case class TreeView[A](
    roots: Items[TreeNode[A]],
    selected: SignalRef[Maybe[A]],
    render: A => View,
    expanded: Maybe[SignalRef[Set[A]]] = Absent,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def withExpanded(ref: SignalRef[Set[A]]): TreeView[A] = copy(expanded = Present(ref))
    def height(px: Double): TreeView[A]                   = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val items  = Data.signal(roots).map(TreeView.flatten)
        val values = items.map(_.map(_.node.value))
        for
            id   <- Widgets.node(parent, Code.TreeView, "height" -> height.toString)
            open <- expanded.fold(Signal.initRef(Set.empty[A]))(r => Sync.defer(r))
            _ <- Fiber.init(items.combineLatest(open).observe { (flat, set) =>
                Sync.defer {
                    Ffi.kg_widget_set_prop(id, "structure", flat.map(_.depth).mkString(","))
                    Ffi.kg_widget_set_prop(id, "expanded", TreeView.openIndices(flat, set).mkString(","))
                    Ffi.kg_commit()
                }
            })
            _ <- Data.mountRows(id, values)(render)
            _ <- Data.showSelection(id, values, selected)
            _ <- Data.onReport(id) {
                case Data.Report.Select(row) => Data.select(values, selected, row)
                case Data.Report.Expand(item, opened) =>
                    values.current.map(vs =>
                        Maybe.fromOption(vs.lift(item)).fold(Kyo.unit)(v => open.updateAndGet(s => if opened then s + v else s - v).unit)
                    )
                case _ => Kyo.unit
            }
        yield ()
        end for
    end mount
end TreeView

object TreeView:
    def apply[A](roots: Items[TreeNode[A]], selected: SignalRef[Maybe[A]])(render: A => View)(using CanEqual[A, A]): TreeView[A] =
        TreeView(roots, selected, render, Absent, 240)

    /** A node and how deep it sits: 0 for a root. */
    final private[kit] case class Placed[A](node: TreeNode[A], depth: Int) derives CanEqual

    /** Every node under `roots`, in depth-first order: the order the shim numbers them in. */
    private[kit] def flatten[A](roots: Chunk[TreeNode[A]]): Chunk[Placed[A]] =
        def go(nodes: Chunk[TreeNode[A]], depth: Int): Chunk[Placed[A]] = nodes.flatMap(n => Placed(n, depth) +: go(n.children, depth + 1))
        go(roots, 0)

    /** The indices of the folders among `flat` whose values are in `open`. */
    private[kit] def openIndices[A](flat: Chunk[Placed[A]], open: Set[A]): Chunk[Int] =
        flat.zipWithIndex.collect { case (p, i) if p.node.children.nonEmpty && open.contains(p.node.value) => i }
end TreeView
