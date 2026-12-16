package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** A field of a [[Form]]: `content` (an input, a select, a switch) under (or beside) its label, with an optional description below
  * it and an error that may follow a signal, spanning [[span]] of the form's columns. An empty error shows nothing.
  */
final case class FormField(
    label: String,
    content: View,
    description: Maybe[String] = Absent,
    error: Maybe[View.Content] = Absent,
    required: Boolean = false,
    span: Int = 1
):
    def description(text: String): FormField       = copy(description = Present(text))
    def error(text: View.Content): FormField       = copy(error = Present(text))
    def asRequired: FormField                      = copy(required = true)
    def span(columns: Int): FormField              = copy(span = columns)
end FormField

/** Labelled fields laid out in [[columns]] columns, labels above them, or beside them ([[asHorizontal]], [[labelWidth]] pixels
  * wide), with an optional footer, such as the submit button.
  */
final case class Form(
    fields: Chunk[FormField],
    horizontal: Boolean = false,
    columns: Int = 1,
    labelWidth: Double = 140,
    footer: Maybe[View] = Absent
) extends View with WidgetView:
    def asHorizontal: Form           = copy(horizontal = true)
    def columns(n: Int): Form        = copy(columns = n)
    def labelWidth(px: Double): Form = copy(labelWidth = px)
    def footer(view: View): Form     = copy(footer = Present(view))

    private[kit] def mount(parent: Long)(using Frame) =
        val props = Seq[(String, Prop)]("horizontal" -> horizontal.toString, "columns" -> columns.toString,
            "label_width" -> labelWidth.toString, "footer" -> footer.nonEmpty.toString) ++
            fields.zipWithIndex.flatMap { (f, i) =>
                Seq[(String, Prop)](s"label.$i" -> f.label, s"required.$i" -> f.required.toString, s"span.$i" -> f.span.toString) ++
                    f.description.toOption.map(d => s"description.$i" -> (d: Prop))
            }
        Widgets.node(parent, Code.Form, props*).map { id =>
            Kyo.foreachDiscard(fields.zipWithIndex) { (f, i) =>
                f.error.fold(Kyo.unit)(Widgets.prop(id, s"error.$i", _)).andThen(Widgets.slot(id, f.content))
            }.andThen(footer.fold(Kyo.unit)(Widgets.slot(id, _)))
        }
    end mount
end Form

object Form:
    def apply(fields: FormField*): Form = Form(Chunk.from(fields))

/** A row of commands, such as buttons and separators, for the top of a window or pane. The arrow keys move focus along it. */
final case class Toolbar(children: Chunk[View]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Toolbar).map(id => Kyo.foreachDiscard(children)(Widgets.slot(id, _)))

object Toolbar:
    def apply(children: View*): Toolbar = Toolbar(Chunk.from(children))

/** A bar for the bottom of a window: `left` and `right` pinned to its ends, and `center` between them. */
final case class StatusBar(center: Chunk[View], left: Chunk[View] = Chunk.empty, right: Chunk[View] = Chunk.empty)
    extends View with WidgetView:
    def left(views: View*): StatusBar  = copy(left = Chunk.from(views))
    def right(views: View*): StatusBar = copy(right = Chunk.from(views))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.StatusBar, "left" -> left.size.toString, "right" -> right.size.toString)
            .map(id => Kyo.foreachDiscard(left ++ center ++ right)(Widgets.slot(id, _)))
end StatusBar

object StatusBar:
    def apply(center: View*): StatusBar = StatusBar(Chunk.from(center))

/** A bar for the top of the window, holding `children`; dragging it moves the window. The window's own decorations keep its
  * buttons, so it draws none.
  */
final case class TitleBar(children: Chunk[View]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.TitleBar).map(id => Kyo.foreachDiscard(children)(Widgets.slot(id, _)))

object TitleBar:
    def apply(children: View*): TitleBar = TitleBar(Chunk.from(children))

enum ScrollAxis derives CanEqual:
    case Vertical, Horizontal, Both

/** `content` in an area [[height]] pixels tall that scrolls along [[axis]] when it doesn't fit, with scrollbars. */
final case class ScrollArea(content: View, height: Double = 240, axis: ScrollAxis = ScrollAxis.Vertical) extends View with WidgetView:
    def height(px: Double): ScrollArea = copy(height = px)
    def horizontal: ScrollArea         = copy(axis = ScrollAxis.Horizontal)
    def both: ScrollArea               = copy(axis = ScrollAxis.Both)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.ScrollArea, "height" -> height.toString, "axis" -> axis.toString.toLowerCase)
            .map(id => Widgets.slot(id, content))
end ScrollArea
