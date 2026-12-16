package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** A panel of a [[Resizable]] group: `content`, starting at [[size]] pixels (or an even share), and kept between [[min]] and [[max]]. */
final case class ResizablePanel(content: View, size: Maybe[Double] = Absent, min: Double = 100, max: Maybe[Double] = Absent):
    def size(px: Double): ResizablePanel                  = copy(size = Present(px))
    def range(min: Double, max: Double): ResizablePanel   = copy(min = min, max = Present(max))

/** Panels side by side (or stacked, [[asVertical]]) with a handle between each two that the user drags to resize them, inside
  * [[height]] pixels. [[withSizes]] binds the panels' sizes in pixels both ways to a ref: a drag sets it, and setting it resizes them.
  */
final case class Resizable(
    panels: Chunk[ResizablePanel],
    vertical: Boolean = false,
    sizes: Maybe[SignalRef[Chunk[Double]]] = Absent,
    height: Double = 240
) extends View with WidgetView:
    def asVertical: Resizable                             = copy(vertical = true)
    def withSizes(ref: SignalRef[Chunk[Double]]): Resizable = copy(sizes = Present(ref))
    def height(px: Double): Resizable                     = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        for
            initial <- sizes.fold[Chunk[Double] < Sync](Chunk.empty)(_.get)
            // A bound ref's sizes, when it has them, are where the panels start.
            sized = panels.zipWithIndex.map((p, i) => (p, initial.lift(i).orElse(p.size.toOption), i))
            props = Seq[(String, Prop)]("vertical" -> vertical.toString, "height" -> height.toString) ++ sized.flatMap { (p, size, i) =>
                Seq[(String, Prop)](s"min.$i" -> p.min.toString) ++ size.map(s => s"size.$i" -> (s.toString: Prop)) ++
                    p.max.toOption.map(m => s"max.$i" -> (m.toString: Prop))
            }
            id <- Widgets.node(parent, Code.Resizable, props*)
            _ <- Kyo.foreachDiscard(panels)(p => Widgets.slot(id, p.content))
            _ <- sizes.fold(Kyo.unit)(ref =>
                Widgets.edit(id, ref)(_.mkString(","))(s =>
                    if s.startsWith("sizes ") then Present(Chunk.from(s.stripPrefix("sizes ").split(',').flatMap(_.toDoubleOption)))
                    else Absent
                )
            )
        yield ()
end Resizable

object Resizable:
    def apply(panels: ResizablePanel*): Resizable = Resizable(Chunk.from(panels))

/** A row (or column, [[asVertical]]) of numbered steps, bound both ways to `step`, the index of the current one: clicking a step
  * sets it, and setting it marks the steps before it done.
  */
final case class Stepper(step: SignalRef[Int], steps: Chunk[View], vertical: Boolean = false) extends View with WidgetView:
    def asVertical: Stepper = copy(vertical = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Stepper, "vertical" -> vertical.toString).map { id =>
            Kyo.foreachDiscard(steps)(Widgets.slot(id, _))
                .andThen(Widgets.value(id, step)(_.toString))
                .andThen(Widgets.bind(id, step)(s => Maybe.fromOption(s.toIntOption)))
        }
end Stepper

object Stepper:
    def apply(step: SignalRef[Int])(steps: View*): Stepper = Stepper(step, Chunk.from(steps))

/** Slides shown one at a time, [[height]] pixels tall, bound both ways to `selected`, the index of the one on display: the previous
  * and next buttons, the numbered buttons below, a swipe and the arrow keys set it, and setting it slides to that one. With
  * [[asLooping]] the last slide leads back to the first.
  */
final case class Carousel(selected: SignalRef[Int], slides: Chunk[View], vertical: Boolean = false, looping: Boolean = false, height: Double = 200)
    extends View with WidgetView:
    def asVertical: Carousel          = copy(vertical = true)
    def asLooping: Carousel           = copy(looping = true)
    def height(px: Double): Carousel  = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Carousel, "vertical" -> vertical.toString, "looping" -> looping.toString, "height" -> height.toString)
            .map { id =>
                Kyo.foreachDiscard(slides)(Widgets.slot(id, _))
                    .andThen(Widgets.value(id, selected)(_.toString))
                    .andThen(Widgets.bind(id, selected)(s => Maybe.fromOption(s.toIntOption)))
            }
end Carousel

object Carousel:
    def apply(selected: SignalRef[Int])(slides: View*): Carousel = Carousel(selected, Chunk.from(slides))

/** Where an item of a [[GridLayout]] sits: from column `col` and row `row`, from 0, spanning `colSpan` columns and `rowSpan` rows. */
final case class GridArea(col: Int, row: Int, colSpan: Int = 1, rowSpan: Int = 1) derives CanEqual

/** A dashboard grid of [[columns]] columns and rows [[rowHeight]] rem tall, its items placed by `areas`, item i in area i, bound
  * both ways: with [[asEditable]] the user drags items to move them and drags their corners to resize them, which sets `areas`, and
  * setting `areas` moves them. Items that would overlap are pushed down.
  */
final case class GridLayout(areas: SignalRef[Chunk[GridArea]], items: Chunk[View], columns: Int = 12, rowHeight: Double = 4, editable: Boolean = false)
    extends View with WidgetView:
    def columns(n: Int): GridLayout       = copy(columns = n)
    def rowHeight(rem: Double): GridLayout = copy(rowHeight = rem)
    def asEditable: GridLayout            = copy(editable = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.GridLayout, "columns" -> columns.toString, "row_height" -> rowHeight.toString,
            "editable" -> editable.toString).map { id =>
            Kyo.foreachDiscard(items)(Widgets.slot(id, _))
                .andThen(Widgets.edit(id, areas)(GridLayout.show)(s =>
                    if s.startsWith("areas ") then GridLayout.parse(s.stripPrefix("areas ")) else Absent
                ))
        }
end GridLayout

object GridLayout:
    def apply(areas: SignalRef[Chunk[GridArea]])(items: View*): GridLayout = GridLayout(areas, Chunk.from(items))

    private[kit] def show(areas: Chunk[GridArea]): String =
        areas.map(a => s"${a.col} ${a.row} ${a.colSpan} ${a.rowSpan}").mkString(";")

    private[kit] def parse(s: String): Maybe[Chunk[GridArea]] =
        val areas = s.split(';').toList.filter(_.trim.nonEmpty).map(_.trim.split(' ').toList.map(_.toIntOption))
        Maybe.fromOption(areas.foldRight(Option(List.empty[GridArea])) {
            case (List(Some(c), Some(r), Some(w), Some(h)), acc) => acc.map(GridArea(c, r, w, h) :: _)
            case _                                               => None
        }.map(Chunk.from))
    end parse
end GridLayout
