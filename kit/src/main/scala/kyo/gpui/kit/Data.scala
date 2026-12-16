package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.Widget as Code
import kyo.gpui.runtime.Regions

/** A data widget's items: fixed, or following a signal. */
type Items[A] = Chunk[A] | Signal[Chunk[A]]

private[kit] object Data:

    def signal[A](items: Items[A])(using Frame, CanEqual[A, A]): Signal[Chunk[A]] =
        items match
            case s: Signal[Chunk[A]] @unchecked => s
            case c: Chunk[A] @unchecked         => Signal.initConst(c)

    /** Calls `f` with each report the data widget `id` makes (`native/src/kit/data.rs`). */
    def onReport(id: Long)(f: Report => Unit < Sync)(using Frame): Unit < (Sync & Scope) =
        Widgets.onChange(id)(s => Report.parse(s).fold(Kyo.unit)(f))

    /** Shows `selected`'s position in `shown`, the rows as the widget shows them, as the widget's value. */
    def showSelection[A](id: Long, shown: Signal[Chunk[A]], selected: Signal[Maybe[A]])(using Frame, CanEqual[A, A])
        : Unit < (Async & Scope) =
        Widgets.value(id, shown.combineLatest(selected)) { (rows, sel) =>
            sel.fold("")(a =>
                rows.indexWhere(_ == a) match
                    case -1 => ""
                    case i  => i.toString
            )
        }

    /** Sets `selected` to the row the widget reports selected, by its position in `shown`. */
    def select[A](shown: Signal[Chunk[A]], selected: SignalRef[Maybe[A]], row: Maybe[Int])(using Frame): Unit < Sync =
        shown.current.map(rows => selected.set(row.flatMap(i => Maybe.fromOption(rows.lift(i)))))

    /** Mounts `render` of each of `rows` as the widget's child views, again each time `rows` changes. */
    def mountRows[A](id: Long, rows: Signal[Chunk[A]])(render: A => View)(using Frame): Unit < (Async & Scope) =
        Fiber.init(rows.observe(all => Regions.swap(id)(staging => Kyo.foreachDiscard(all)(a => Widgets.slot(staging, render(a)))))).unit

    /** What a data widget reports the user did. */
    enum Report derives CanEqual:
        case Select(row: Maybe[Int])
        case Sort(column: Int, order: Maybe[SortOrder])
        case Expand(item: Int, open: Boolean)
        case Visible(rows: RowRange)

    object Report:
        def parse(s: String): Maybe[Report] =
            val report = s.split(' ').toList match
                case "select" :: Nil                   => Some(Select(Absent))
                case "select" :: row :: Nil            => row.toIntOption.map(r => Select(Present(r)))
                case "sort" :: col :: Nil              => col.toIntOption.map(Sort(_, Absent))
                case "sort" :: col :: "ascending" :: Nil  => col.toIntOption.map(Sort(_, Present(SortOrder.Ascending)))
                case "sort" :: col :: "descending" :: Nil => col.toIntOption.map(Sort(_, Present(SortOrder.Descending)))
                case "expand" :: item :: Nil           => item.toIntOption.map(Expand(_, true))
                case "collapse" :: item :: Nil         => item.toIntOption.map(Expand(_, false))
                case "visible" :: start :: end :: Nil  => start.toIntOption.zip(end.toIntOption).map((a, b) => Visible(RowRange(a, b)))
                case _                                 => None
            Maybe.fromOption(report)
        end parse
    end Report

end Data

/** Row indices from `start` until `end`. */
final private[kit] case class RowRange(start: Int, end: Int) derives CanEqual:
    def covers(other: RowRange): Boolean = start <= other.start && other.end <= end

/** A selectable list of `items`, a row each drawn by `render`, scrolling inside [[height]] pixels, bound both ways to `selected`:
  * clicking a row (or the arrow keys) selects its item, and setting `selected` highlights it. Every row must be as tall as the
  * first. Only the rows on screen are drawn, but every row's view is mounted; for long lists use [[VirtualList]].
  */
final case class ListView[A](items: Items[A], selected: SignalRef[Maybe[A]], render: A => View, height: Double = 240)(using
    CanEqual[A, A]
) extends View with WidgetView:
    def height(px: Double): ListView[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val rows = Data.signal(items)
        Widgets.node(parent, Code.ListView, "height" -> height.toString).map { id =>
            Data.mountRows(id, rows)(render)
                .andThen(Data.showSelection(id, rows, selected))
                .andThen(Data.onReport(id) {
                    case Data.Report.Select(row) => Data.select(rows, selected, row)
                    case _                       => Kyo.unit
                })
        }
    end mount
end ListView

object ListView:
    def apply[A](items: Items[A], selected: SignalRef[Maybe[A]])(render: A => View)(using CanEqual[A, A]): ListView[A] =
        ListView(items, selected, render, 240)

/** A long list of `items`, a row each drawn by `render`, [[rowHeight]] pixels tall, scrolling inside [[height]] pixels. Only the
  * views of the rows on screen and a screenful around them are mounted, and they're remounted as it scrolls, so a row's state
  * (an input's text) lasts only while it is near the screen.
  */
final case class VirtualList[A](items: Items[A], render: A => View, rowHeight: Double = 32, height: Double = 240)(using
    CanEqual[A, A]
) extends View with WidgetView:
    def rowHeight(px: Double): VirtualList[A] = copy(rowHeight = px)
    def height(px: Double): VirtualList[A]    = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val all = Data.signal(items)
        for
            id      <- Widgets.node(parent, Code.VirtualList, "row_height" -> rowHeight.toString, "height" -> height.toString)
            mounted <- Signal.initRef(VirtualList.around(RowRange(0, (height / rowHeight).ceil.toInt)))
            _ <- Data.onReport(id) {
                case Data.Report.Visible(rows) => mounted.get.map(VirtualList.remount(_, rows).fold(Kyo.unit)(mounted.set))
                case _                         => Kyo.unit
            }
            _ <- Fiber.init(all.combineLatest(mounted).observe { (rows, span) =>
                Sync.defer(Ffi.kg_widget_set_prop(id, "count", rows.size.toString)).andThen(
                    Regions.swap(id)(staging =>
                        Kyo.foreachDiscard(Chunk.from(span.start until span.end.min(rows.size)))(i =>
                            Widgets.slot(staging, render(rows(i)), "row" -> i.toString)
                        )
                    )
                )
            })
        yield ()
        end for
    end mount
end VirtualList

object VirtualList:
    def apply[A](items: Items[A])(render: A => View)(using CanEqual[A, A]): VirtualList[A] = VirtualList(items, render, 32, 240)

    /** The rows to mount while `visible` shows: those, and as many again (at least eight) on each side. */
    private[kit] def around(visible: RowRange): RowRange =
        val extra = (visible.end - visible.start).max(8)
        RowRange((visible.start - extra).max(0), visible.end + extra)

    /** The rows to mount instead of `mounted` once `visible` shows, unless `mounted` covers it. */
    private[kit] def remount(mounted: RowRange, visible: RowRange): Maybe[RowRange] =
        if mounted.covers(visible) then Absent else Present(around(visible))
end VirtualList
