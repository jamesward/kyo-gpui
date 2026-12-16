package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.Widget as Code

enum SortOrder derives CanEqual:
    case Ascending, Descending

/** Rows sorted by the column at index `column`. */
final case class TableSort(column: Int, order: SortOrder) derives CanEqual

/** A column of a [[TableView]]: its `title`, each row's `cell` text, its width in pixels, and, when it's sortable, how its rows
  * sort.
  */
final case class TableColumn[A](title: String, cell: A => String, width: Double = 120, ordering: Maybe[Ordering[A]] = Absent):
    def width(px: Double): TableColumn[A] = copy(width = px)

    /** Sortable, by `key` of each row. */
    def sortBy[B](key: A => B)(using o: Ordering[B]): TableColumn[A] = copy(ordering = Present(o.on(key)))

    /** Sortable, by the cell text. */
    def sortable: TableColumn[A] = sortBy(cell)
end TableColumn

object TableColumn:
    def apply[A](title: String)(cell: A => String): TableColumn[A] = TableColumn(title, cell, 120, Absent)

/** A table of `rows` under `columns` of text, scrolling inside [[height]] pixels, bound both ways to `selected`: clicking a row
  * selects it, and setting `selected` highlights it. Clicking a sortable column's sort button cycles it through descending,
  * ascending and unsorted, and [[withSort]] binds that to a ref. The rows sort in Scala, by the column's ordering.
  */
final case class TableView[A](
    rows: Items[A],
    columns: Chunk[TableColumn[A]],
    selected: SignalRef[Maybe[A]],
    sort: Maybe[SignalRef[Maybe[TableSort]]] = Absent,
    striped: Boolean = false,
    height: Double = 240
)(using CanEqual[A, A]) extends View with WidgetView:
    def withSort(ref: SignalRef[Maybe[TableSort]]): TableView[A] = copy(sort = Present(ref))
    def stripe: TableView[A]                                     = copy(striped = true)
    def height(px: Double): TableView[A]                         = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val columnProps = columns.zipWithIndex.flatMap { (c, i) =>
            Seq[(String, Prop)](s"item.$i" -> c.title, s"width.$i" -> c.width.toString, s"sortable.$i" -> c.ordering.nonEmpty.toString)
        }
        val props = columnProps ++ Seq[(String, Prop)]("count" -> columns.size.toString, "stripe" -> striped.toString, "height" -> height.toString)
        for
            id    <- Widgets.node(parent, Code.TableView, props*)
            order <- sort.fold(Signal.initRef(Maybe.empty[TableSort]))(r => Sync.defer(r))
            shown = Data.signal(rows).combineLatest(order).map((rs, o) => TableView.sorted(rs, columns, o))
            _ <- Widgets.prop(id, "sort", order.map(_.fold("")(s => s"${s.column} ${s.order.toString.toLowerCase}")))
            _ <- Fiber.init(shown.observe(rs =>
                Sync.defer {
                    Ffi.kg_widget_set_prop(id, "cells", TableView.pack(rs, columns))
                    Ffi.kg_widget_set_prop(id, "rows", rs.size.toString)
                    Ffi.kg_commit()
                }
            ))
            _ <- Data.showSelection(id, shown, selected)
            _ <- Data.onReport(id) {
                case Data.Report.Select(row)         => Data.select(shown, selected, row)
                case Data.Report.Sort(column, order0) => order.set(order0.map(TableSort(column, _)))
                case _                               => Kyo.unit
            }
        yield ()
        end for
    end mount
end TableView

object TableView:
    def apply[A](rows: Items[A], selected: SignalRef[Maybe[A]])(columns: TableColumn[A]*)(using CanEqual[A, A]): TableView[A] =
        TableView(rows, Chunk.from(columns), selected)

    /** `rows` in the order `sort` asks for, when its column is sortable. */
    private[kit] def sorted[A](rows: Chunk[A], columns: Chunk[TableColumn[A]], sort: Maybe[TableSort]): Chunk[A] =
        val ordering = sort.flatMap { s =>
            Maybe.fromOption(columns.lift(s.column)).flatMap(_.ordering).map { o =>
                s.order match
                    case SortOrder.Ascending  => o
                    case SortOrder.Descending => o.reverse
            }
        }
        ordering.fold(rows)(rows.sorted(using _))

    /** The cells' text as the shim's prop `cells` holds it: rows separated by U+001E, each row's cells by U+001F. */
    private[kit] def pack[A](rows: Chunk[A], columns: Chunk[TableColumn[A]]): String =
        rows.map(r => columns.map(c => c.cell(r).filterNot(ch => ch == '\u001e' || ch == '\u001f')).mkString("\u001f")).mkString("\u001e")
end TableView
