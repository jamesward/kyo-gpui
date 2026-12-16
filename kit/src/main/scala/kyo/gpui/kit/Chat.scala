package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** Which edge of a conversation a message sits at: the start for others' messages, the end for the user's own. */
enum ChatSide derives CanEqual:
    case Start, End

enum BubbleVariant derives CanEqual:
    case Filled, Secondary, Muted, Tinted, Outline, Ghost, Destructive

/** A chat bubble around `content`, at `side` of the conversation. */
final case class ChatBubble(content: View, variant: BubbleVariant = BubbleVariant.Filled, side: ChatSide = ChatSide.Start)
    extends View with WidgetView:
    def variant(v: BubbleVariant): ChatBubble = copy(variant = v)
    def atEnd: ChatBubble                     = copy(side = ChatSide.End)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.ChatBubble, "variant" -> variant.toString.toLowerCase, "side" -> side.toString.toLowerCase)
            .map(Widgets.children(_, Chunk(content)))
end ChatBubble

object ChatBubble:
    /** A bubble of text. */
    def apply(text: View.Content): ChatBubble = ChatBubble(Label(text))

/** A message of a conversation: its `content` (often a [[ChatBubble]]), at `side`, with an optional avatar beside it and a header
  * (the sender, the time) and footer (actions) around it.
  */
final case class ChatMessage(
    content: View,
    side: ChatSide = ChatSide.Start,
    avatar: Maybe[View] = Absent,
    header: Maybe[View] = Absent,
    footer: Maybe[View] = Absent
) extends View with WidgetView:
    def atEnd: ChatMessage              = copy(side = ChatSide.End)
    def avatar(view: View): ChatMessage = copy(avatar = Present(view))
    def header(view: View): ChatMessage = copy(header = Present(view))
    def footer(view: View): ChatMessage = copy(footer = Present(view))

    private[kit] def mount(parent: Long)(using Frame) =
        val props = Seq[(String, Prop)](
            "side"   -> side.toString.toLowerCase,
            "avatar" -> avatar.nonEmpty.toString,
            "header" -> header.nonEmpty.toString
        )
        Widgets.node(parent, Code.ChatMessage, props*).map { id =>
            Kyo.foreachDiscard(Chunk.from(avatar.toList ++ header.toList ++ List(content) ++ footer.toList))(Widgets.slot(id, _))
        }
    end mount
end ChatMessage

enum AttachmentStatus derives CanEqual:
    case Pending, Uploading, Processing, Failed, Complete

/** A file attached to a message: a card with `title`, an optional description, a file icon or, with [[image]], a preview of
  * that image (a path or URL), and its upload `status`. While uploading, [[progress]] (0 to 1) shows how far it got. [[onClick]],
  * [[onRemove]] and, when it failed, [[onRetry]] add those controls.
  */
final case class Attachment(
    title: View.Content,
    description: Maybe[View.Content] = Absent,
    status: AttachmentStatus | Signal[AttachmentStatus] = AttachmentStatus.Complete,
    progress: Maybe[Double | Signal[Double]] = Absent,
    image: Maybe[String] = Absent,
    vertical: Boolean = false,
    onClick: Maybe[Any < Async] = Absent,
    onRemove: Maybe[Any < Async] = Absent,
    onRetry: Maybe[Any < Async] = Absent
) extends View with WidgetView:
    def description(text: View.Content): Attachment                         = copy(description = Present(text))
    def status(s: AttachmentStatus | Signal[AttachmentStatus]): Attachment = copy(status = s)
    def progress(p: Double | Signal[Double]): Attachment                    = copy(progress = Present(p))
    def image(src: String): Attachment                                      = copy(image = Present(src))
    def asVertical: Attachment                                              = copy(vertical = true)
    def onClick(action: => Any < Async): Attachment                         = copy(onClick = Present(action))
    def onRemove(action: => Any < Async): Attachment                        = copy(onRemove = Present(action))
    def onRetry(action: => Any < Async): Attachment                         = copy(onRetry = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        def name(s: AttachmentStatus): String = s.toString.toLowerCase
        def percent(p: Double): String        = (p.max(0).min(1) * 100).toString
        val statusProp: Prop = status match
            case s: AttachmentStatus                    => name(s)
            case s: Signal[AttachmentStatus] @unchecked => s.map(name)
        val progressProp = progress.map[Prop] {
            case p: Double                    => percent(p)
            case s: Signal[Double] @unchecked => s.map(percent)
        }
        val props = Seq[(String, Prop)](
            "status"    -> statusProp,
            "vertical"  -> vertical.toString,
            "clickable" -> onClick.nonEmpty.toString,
            "removable" -> onRemove.nonEmpty.toString,
            "retryable" -> onRetry.nonEmpty.toString
        ) ++ description.map("description" -> (_: Prop)).toList ++ progressProp.map("progress" -> _).toList ++
            image.map("src" -> (_: Prop)).toList
        Widgets.node(parent, Code.Attachment, props*).map { id =>
            Widgets.text(id, title).andThen(Widgets.onChange(id) { event =>
                val action = event match
                    case "click"  => onClick
                    case "remove" => onRemove
                    case "retry"  => onRetry
                    case _        => Absent
                action.fold(Kyo.unit)(a => Sync.defer(Events.start(a)))
            })
        }
    end mount
end Attachment

/** A conversation's `messages`, oldest first, a row each drawn by `render`, scrolling inside [[height]] pixels. It follows the
  * newest message as messages arrive, until the user scrolls up, and then offers a button to jump back to it. Only the rows on
  * screen are drawn.
  */
final case class MessageScroller[A](messages: Items[A], render: A => View, height: Double = 320)(using CanEqual[A, A])
    extends View with WidgetView:
    def height(px: Double): MessageScroller[A] = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.MessageScroller, "height" -> height.toString).map(Data.mountRows(_, Data.signal(messages))(render))
end MessageScroller

object MessageScroller:
    def apply[A](messages: Items[A])(render: A => View)(using CanEqual[A, A]): MessageScroller[A] = MessageScroller(messages, render)
