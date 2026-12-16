package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** `text` with a highlight sweeping across it, for work in progress ("Thinking..."). */
final case class ShimmerText(text: View.Content) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) = Widgets.node(parent, Code.ShimmerText).map(Widgets.text(_, text))

/** A small button that copies `text` to the clipboard and shows a check mark, with an optional [[label]] beside its icon and
  * [[tooltip]]. [[onCopied]] runs once it has copied.
  */
final case class CopyButton(
    text: View.Content,
    label: Maybe[String] = Absent,
    tooltip: Maybe[String] = Absent,
    onCopied: Maybe[Any < Async] = Absent
) extends View with WidgetView:
    def label(text: String): CopyButton              = copy(label = Present(text))
    def tooltip(text: String): CopyButton            = copy(tooltip = Present(text))
    def onCopied(action: => Any < Async): CopyButton = copy(onCopied = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        val props = label.map("label" -> (_: Prop)).toList ++ tooltip.map("tooltip" -> (_: Prop)).toList
        Widgets.node(parent, Code.CopyButton, props*).map { id =>
            Widgets.text(id, text).andThen(onCopied.fold(Kyo.unit)(a =>
                Widgets.onChange(id)(s => if s == "copied" then Sync.defer(Events.start(a)) else Kyo.unit)
            ))
        }
    end mount
end CopyButton

/** `text`, which screen readers announce each time it changes, without moving focus: politely, after what they're reading, or
  * with [[asAssertive]] at once.
  */
final case class LiveRegion(text: View.Content, assertive: Boolean = false) extends View with WidgetView:
    def asAssertive: LiveRegion = copy(assertive = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.LiveRegion, "assertive" -> assertive.toString).map(Widgets.text(_, text))

enum MarkerVariant derives CanEqual:
    case Plain, Separator, Border

enum MarkerAlign derives CanEqual:
    case Start, Center, End

/** A status line in a conversation ("Joined the chat", "Searching the web"), as plain text, between divider lines
  * ([[MarkerVariant.Separator]]) or over a bottom border. While `loading` is true it shows a spinner or, with [[withShimmer]], a
  * shimmer over the text.
  */
final case class ChatMarker(
    text: View.Content,
    variant: MarkerVariant = MarkerVariant.Plain,
    align: Maybe[MarkerAlign] = Absent,
    loading: Boolean | Signal[Boolean] = false,
    shimmer: Boolean = false
) extends View with WidgetView:
    def variant(v: MarkerVariant): ChatMarker                  = copy(variant = v)
    def align(a: MarkerAlign): ChatMarker                      = copy(align = Present(a))
    def loading(on: Boolean | Signal[Boolean]): ChatMarker     = copy(loading = on)
    def withShimmer: ChatMarker                                = copy(shimmer = true)

    private[kit] def mount(parent: Long)(using Frame) =
        val loadingProp: Prop = loading match
            case b: Boolean                    => b.toString
            case s: Signal[Boolean] @unchecked => s.map(_.toString)
        val props = Seq[(String, Prop)]("variant" -> variant.toString.toLowerCase, "loading" -> loadingProp, "shimmer" -> shimmer.toString) ++
            align.map(a => "align" -> (a.toString.toLowerCase: Prop)).toList
        Widgets.node(parent, Code.ChatMarker, props*).map(Widgets.text(_, text))
    end mount
end ChatMarker
