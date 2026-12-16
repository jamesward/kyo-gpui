package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** The kinds of [[Alert]]. */
enum AlertVariant derives CanEqual:
    case Default, Info, Success, Warning, Error

/** A message box with an optional title. With [[onClose]] it shows a close button. */
final case class Alert(
    message: View.Content,
    title: Maybe[View.Content] = Absent,
    variant: AlertVariant = AlertVariant.Default,
    banner: Boolean = false,
    onClose: Maybe[Any < Async] = Absent
) extends View with WidgetView:
    def title(text: View.Content): Alert       = copy(title = Present(text))
    def info: Alert                            = copy(variant = AlertVariant.Info)
    def success: Alert                         = copy(variant = AlertVariant.Success)
    def warning: Alert                         = copy(variant = AlertVariant.Warning)
    def error: Alert                           = copy(variant = AlertVariant.Error)
    /** Full width, without rounded corners, for the top of a window. */
    def asBanner: Alert                        = copy(banner = true)
    def onClose(action: => Any < Async): Alert = copy(onClose = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Alert, "variant" -> variant.toString.toLowerCase, "banner" -> banner.toString).map { id =>
            Widgets.text(id, message)
                .andThen(title.fold(Kyo.unit)(Widgets.prop(id, "title", _)))
                .andThen(Widgets.onClick(id, onClose))
        }
end Alert

/** A count or a dot on the corner of `child`, such as unread messages on an icon button. A count of 0 shows nothing. */
final case class Badge(child: View, count: Int | Signal[Int] = 0, max: Int = 99, dot: Boolean = false) extends View with WidgetView:
    def count(n: Int | Signal[Int]): Badge = copy(count = n)
    /** Counts above `n` show as `n+`. */
    def max(n: Int): Badge                 = copy(max = n)
    def asDot: Badge                       = copy(dot = true)

    private[kit] def mount(parent: Long)(using Frame) =
        val shown: Prop = count match
            case n: Int                    => n.toString
            case s: Signal[Int] @unchecked => s.map(_.toString)
        Widgets.node(parent, Code.Badge, "max" -> max.toString, "dot" -> dot.toString, "count" -> shown)
            .map(Widgets.children(_, Chunk(child)))
    end mount
end Badge

/** A line between views, horizontal by default, with an optional label in the middle. */
final case class Separator(label: View.Content = "", vertical: Boolean = false, dashed: Boolean = false) extends View with WidgetView:
    def label(text: View.Content): Separator = copy(label = text)
    def asVertical: Separator                = copy(vertical = true)
    def asDashed: Separator                  = copy(dashed = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Separator, "vertical" -> vertical.toString, "dashed" -> dashed.toString)
            .map(Widgets.text(_, label))
end Separator

/** A spinning indicator that work is in progress. */
final case class Spinner() extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) = Widgets.node(parent, Code.Spinner).unit

/** A placeholder block, `width` by `height` pixels, shown while content loads. */
final case class Skeleton(width: Double = 120, height: Double = 16, secondary: Boolean = false) extends View with WidgetView:
    def asSecondary: Skeleton = copy(secondary = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Skeleton, "width" -> width.toString, "height" -> height.toString, "secondary" -> secondary.toString).unit
end Skeleton

/** A keyboard key or shortcut, such as `Kbd("⌘K")`. */
final case class Kbd(keys: View.Content) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) = Widgets.node(parent, Code.Kbd).map(Widgets.text(_, keys))

/** A text link: [[href]] opens a URL in the browser, and [[onClick]] runs an effect. */
final case class Hyperlink(text: View.Content, href: Maybe[String] = Absent, onClick: Maybe[Any < Async] = Absent)
    extends View with WidgetView:
    def href(url: String): Hyperlink               = copy(href = Present(url))
    def onClick(action: => Any < Async): Hyperlink = copy(onClick = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Link).map { id =>
            Widgets.text(id, text)
                .andThen(href.fold(Kyo.unit)(Widgets.prop(id, "href", _)))
                .andThen(Widgets.onClick(id, onClick))
        }
end Hyperlink

/** A round avatar: the image at [[src]], or else the initials of `name`. */
final case class Avatar(name: View.Content, src: Maybe[String] = Absent) extends View with WidgetView:
    def src(url: String): Avatar = copy(src = Present(url))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Avatar, "name" -> name).map(id => src.fold(Kyo.unit)(Widgets.prop(id, "src", _)))
end Avatar

/** A trail of locations, such as `Breadcrumb("Home", "Docs", "Install")`. [[onSelect]] runs with the index of the clicked item. */
final case class Breadcrumb(items: Chunk[String], onSelect: Maybe[Int => Any < Async] = Absent) extends View with WidgetView:
    def onSelect(f: Int => Any < Async): Breadcrumb = copy(onSelect = Present(f))

    private[kit] def mount(parent: Long)(using Frame) =
        val props = ("count" -> (items.size.toString: Prop)) +: items.zipWithIndex.map((label, i) => s"item.$i" -> (label: Prop))
        Widgets.node(parent, Code.Breadcrumb, props*).map { id =>
            onSelect.fold(Kyo.unit)(f => Widgets.onChange(id)(s => s.toIntOption.fold(Kyo.unit)(i => Sync.defer(start(f(i))))))
        }
    end mount
end Breadcrumb

object Breadcrumb:
    def apply(items: String*): Breadcrumb = Breadcrumb(Chunk.from(items))

/** Labelled values in a grid, such as a record's fields. Each value is a view. */
final case class DescriptionList(items: Chunk[(String, View)], columns: Int = 1, bordered: Boolean = false, vertical: Boolean = false)
    extends View with WidgetView:
    def columns(n: Int): DescriptionList  = copy(columns = n)
    def asBordered: DescriptionList       = copy(bordered = true)
    /** Labels above their values, instead of beside them. */
    def asVertical: DescriptionList       = copy(vertical = true)

    private[kit] def mount(parent: Long)(using Frame) =
        val props = Seq[(String, Prop)]("columns" -> columns.toString, "bordered" -> bordered.toString, "vertical" -> vertical.toString) ++
            items.zipWithIndex.map { case ((label, _), i) => s"label.$i" -> (label: Prop) }
        // A slot each, so a value of several nodes (a fragment) stays one item.
        Widgets.node(parent, Code.DescriptionList, props*).map(id => Kyo.foreachDiscard(items)((_, v) => Widgets.slot(id, v)))
    end mount
end DescriptionList

object DescriptionList:
    def apply(items: (String, View)*): DescriptionList = DescriptionList(Chunk.from(items))

/** What to show where there is nothing yet: a title, a description and views under them, such as a button that adds the first item. */
final case class EmptyState(title: View.Content, description: Maybe[View.Content] = Absent, content: Chunk[View] = Chunk.empty)
    extends View with WidgetView:
    def description(text: View.Content): EmptyState = copy(description = Present(text))
    def content(views: View*): EmptyState           = copy(content = Chunk.from(views))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Empty).map { id =>
            Widgets.text(id, title)
                .andThen(description.fold(Kyo.unit)(Widgets.prop(id, "description", _)))
                .andThen(Widgets.children(id, content))
        }
end EmptyState

/** A titled frame around a group of views, such as a section of a form. */
final case class GroupBox(title: View.Content, children: Chunk[View]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.GroupBox).map(id => Widgets.text(id, title).andThen(Widgets.children(id, children)))

object GroupBox:
    def apply(title: View.Content)(children: View*): GroupBox = GroupBox(title, Chunk.from(children))

/** Runs a handler's effect on its own fiber, as clicks do. */
private def start(action: Any < Async): Unit = kyo.gpui.runtime.Events.start(action)
