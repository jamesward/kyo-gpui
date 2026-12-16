package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** `child`, with `text` shown in a tooltip while the pointer rests on it. */
final case class Tooltip(text: View.Content, child: View) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Tooltip).map(id => Widgets.text(id, text).andThen(Widgets.children(id, Chunk(child))))

object Tooltip:
    @scala.annotation.targetName("curried")
    def apply(text: View.Content)(child: View): Tooltip = new Tooltip(text, child)

/** A button labelled `label` that opens `content` in a floating panel, bound both ways to `open`. */
final case class Popover(open: SignalRef[Boolean], label: View.Content, content: View) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Popover).map { id =>
            Widgets.text(id, label)
                .andThen(Widgets.slot(id, content))
                .andThen(Widgets.value(id, open)(_.toString))
                .andThen(Widgets.bind(id, open)(s => Maybe.fromOption(s.toBooleanOption)))
        }
end Popover

/** `trigger`, with `card` shown in a floating panel while the pointer is over it. */
final case class HoverCard(trigger: View, card: View) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.HoverCard).map(id => Widgets.slot(id, trigger).andThen(Widgets.slot(id, card)))

/** An entry of a [[DropdownMenu]] or [[ContextMenu]]: an action, or a separator line. */
enum MenuItem:
    case Action(label: String, run: () => Any < Async)
    case Separator

object MenuItem:
    def apply(label: String)(run: => Any < Async): MenuItem = Action(label, () => run)

/** Props `count` and `item.<i>` for `items`, and a handler that runs the clicked one. */
private def menuProps(items: Chunk[MenuItem]): Seq[(String, Prop)] =
    ("count" -> (items.size.toString: Prop)) +: items.zipWithIndex.map {
        case (MenuItem.Action(label, _), i) => s"item.$i" -> (label: Prop)
        case (_, i)                         => s"item.$i" -> ("-": Prop)
    }

private def onMenu(id: Long, items: Chunk[MenuItem])(using Frame): Unit < (Sync & Scope) =
    Widgets.onChange(id)(s =>
        s.toIntOption.flatMap(items.lift) match
            case Some(MenuItem.Action(_, run)) => Sync.defer(kyo.gpui.runtime.Events.start(run()))
            case _                             => Kyo.unit
    )

/** A button labelled `label` that opens a menu of `items`. */
final case class DropdownMenu(label: View.Content, items: Chunk[MenuItem]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.DropdownMenu, menuProps(items)*).map(id => Widgets.text(id, label).andThen(onMenu(id, items)))

object DropdownMenu:
    @scala.annotation.targetName("curried")
    def apply(label: View.Content)(items: MenuItem*): DropdownMenu = new DropdownMenu(label, Chunk.from(items))

/** `child`, which opens a menu of `items` on a right click. */
final case class ContextMenu(child: View, items: Chunk[MenuItem]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.ContextMenu, menuProps(items)*).map(id => Widgets.children(id, Chunk(child)).andThen(onMenu(id, items)))

object ContextMenu:
    @scala.annotation.targetName("curried")
    def apply(child: View)(items: MenuItem*): ContextMenu = new ContextMenu(child, Chunk.from(items))

/** A modal dialog over the window while `open` is true, with `title`, `body` and an optional footer (such as its buttons). Closing it
  * (its close button, Escape, a click outside) sets `open` to false.
  */
final case class Dialog(open: SignalRef[Boolean], title: View.Content, body: View, footer: Maybe[View] = Absent)
    extends View with WidgetView:
    def footer(view: View): Dialog = copy(footer = Present(view))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Dialog, "title" -> title).map { id =>
            Widgets.slot(id, body)
                .andThen(footer.fold(Kyo.unit)(Widgets.slot(id, _)))
                .andThen(Widgets.value(id, open)(_.toString))
                .andThen(Widgets.bind(id, open)(s => Maybe.fromOption(s.toBooleanOption)))
        }
end Dialog

enum SheetSide derives CanEqual:
    case Right, Left, Top, Bottom

/** A panel that slides in from a side of the window while `open` is true. Closing it sets `open` to false. */
final case class Sheet(open: SignalRef[Boolean], title: View.Content, body: View, side: SheetSide = SheetSide.Right)
    extends View with WidgetView:
    def side(s: SheetSide): Sheet = copy(side = s)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Sheet, "title" -> title, "placement" -> side.toString.toLowerCase).map { id =>
            Widgets.slot(id, body)
                .andThen(Widgets.value(id, open)(_.toString))
                .andThen(Widgets.bind(id, open)(s => Maybe.fromOption(s.toBooleanOption)))
        }
end Sheet

enum NoteKind derives CanEqual:
    case Info, Success, Warning, Error

/** A notification: a message, an optional title, and its kind. */
final case class Note(message: String, title: Maybe[String] = Absent, kind: NoteKind = NoteKind.Info) derives CanEqual

/** Shows each note added to the end of `notes` as a notification in the window's corner. It takes no space itself. Notes already
  * there when it mounts show too.
  */
final case class Notifications(notes: Signal[Chunk[Note]]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Notifications).map { id =>
            def set(all: Chunk[Note]): Unit < Sync = Sync.defer {
                import kyo.gpui.runtime.Ffi
                all.zipWithIndex.foreach { (n, i) =>
                    Ffi.kg_widget_set_prop(id, s"note.$i.message", n.message)
                    Ffi.kg_widget_set_prop(id, s"note.$i.kind", n.kind.toString.toLowerCase)
                    n.title.foreach(Ffi.kg_widget_set_prop(id, s"note.$i.title", _))
                }
                Ffi.kg_widget_set_prop(id, "count", all.size.toString)
                Ffi.kg_commit()
            }
            notes.current.map(set).andThen(Fiber.init(notes.observe(set)).unit)
        }
end Notifications
