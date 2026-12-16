package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** A source code editor bound both ways to `code`: typing sets it, and setting it replaces the text. It highlights `language`'s
  * syntax (a name or file extension that syntect knows, such as `scala`, `rust` or `json`; empty for none), with line numbers
  * unless [[withoutLineNumbers]], scrolling inside [[height]] pixels. [[asReadOnly]] shows the code without editing.
  */
final case class CodeEditor(
    code: SignalRef[String],
    language: View.Content = "",
    lineNumbers: Boolean = true,
    readOnly: Boolean = false,
    height: Double = 240
) extends View with WidgetView:
    def language(name: View.Content): CodeEditor = copy(language = name)
    def withoutLineNumbers: CodeEditor           = copy(lineNumbers = false)
    def asReadOnly: CodeEditor                   = copy(readOnly = true)
    def height(px: Double): CodeEditor           = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(
            parent,
            Code.CodeEditor,
            "language"     -> language,
            "line_numbers" -> lineNumbers.toString,
            "read_only"    -> readOnly.toString,
            "height"       -> height.toString
        ).map(Widgets.edit(_, code)(identity)(Present(_)))
end CodeEditor

/** The line by line differences from `original` to `modified`, unified or, with [[asSplit]], side by side, scrolling inside
  * [[height]] pixels. `path` names the file in the header, and its extension the language to highlight.
  */
final case class DiffView(original: View.Content, modified: View.Content, path: String = "", split: Boolean = false, height: Double = 320)
    extends View with WidgetView:
    def path(name: String): DiffView = copy(path = name)
    def asSplit: DiffView            = copy(split = true)
    def height(px: Double): DiffView = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(
            parent,
            Code.DiffView,
            "original" -> original,
            "modified" -> modified,
            "path"     -> path,
            "split"    -> split.toString,
            "height"   -> height.toString
        ).unit
end DiffView

/** `source` rendered as Markdown, with selectable text and highlighted code blocks. Clicking a link opens it, or with [[onLink]]
  * runs an action with its URL instead.
  */
final case class Markdown(source: View.Content, onLink: Maybe[String => Any < Async] = Absent) extends View with WidgetView:
    def onLink(action: String => Any < Async): Markdown = copy(onLink = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Markdown, "links" -> onLink.nonEmpty.toString).map { id =>
            Widgets.text(id, source).andThen(onLink.fold(Kyo.unit)(f => Widgets.onChange(id)(url => Sync.defer(Events.start(f(url))))))
        }
end Markdown
