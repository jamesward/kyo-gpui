package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** An entry of a [[CommandMenu]] or [[CommandPalette]]: its `label`, the action it runs, the `group` it's listed under
  * (consecutive commands of the same group share one heading; empty for none), and more `keywords` to find it by.
  */
final case class PaletteCommand(label: String, run: () => Any < Async, group: String = "", keywords: Chunk[String] = Chunk.empty):
    def group(name: String): PaletteCommand        = copy(group = name)
    def keywords(words: String*): PaletteCommand   = copy(keywords = Chunk.from(words))

object PaletteCommand:
    def apply(label: String)(run: => Any < Async): PaletteCommand = PaletteCommand(label, () => run)

private[kit] object Commands:

    def props(commands: Chunk[PaletteCommand], placeholder: String, height: Double): Seq[(String, Prop)] =
        Seq[(String, Prop)]("count" -> commands.size.toString, "placeholder" -> placeholder, "height" -> height.toString) ++
            commands.zipWithIndex.flatMap { (c, i) =>
                Seq[(String, Prop)](s"item.$i" -> c.label, s"group.$i" -> c.group, s"keywords.$i" -> c.keywords.mkString(" "))
            }

    /** What a command menu or palette reports the user did. */
    enum Report derives CanEqual:
        case Run(index: Int)
        case Cancel
        case Open(open: Boolean)

    object Report:
        def parse(s: String): Maybe[Report] =
            val report = s.split(' ').toList match
                case "run" :: i :: Nil    => i.toIntOption.map(Run(_))
                case "cancel" :: Nil      => Some(Cancel)
                case "open" :: o :: Nil   => o.toBooleanOption.map(Open(_))
                case _                    => None
            Maybe.fromOption(report)
    end Report

    def onReport(id: Long)(f: Report => Unit < Sync)(using Frame): Unit < (Sync & Scope) =
        Widgets.onChange(id)(s => Report.parse(s).fold(Kyo.unit)(f))

    def run(commands: Chunk[PaletteCommand], index: Int)(using Frame): Unit < Sync =
        Maybe.fromOption(commands.lift(index)).fold(Kyo.unit)(c => Sync.defer(Events.start(c.run())))
end Commands

/** A search field over `commands`, filtered as the user types, with keyboard navigation. Choosing one (a click, or Enter) runs
  * it; Escape on an empty search runs [[onCancel]]. The list grows to at most [[height]] pixels.
  */
final case class CommandMenu(
    commands: Chunk[PaletteCommand],
    placeholder: String = "Type a command or search...",
    height: Double = 300,
    onCancel: Maybe[Any < Async] = Absent
) extends View with WidgetView:
    def placeholder(text: String): CommandMenu         = copy(placeholder = text)
    def height(px: Double): CommandMenu                = copy(height = px)
    def onCancel(action: => Any < Async): CommandMenu  = copy(onCancel = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.CommandMenu, Commands.props(commands, placeholder, height)*).map { id =>
            Commands.onReport(id) {
                case Commands.Report.Run(i) => Commands.run(commands, i)
                case Commands.Report.Cancel => onCancel.fold(Kyo.unit)(a => Sync.defer(Events.start(a)))
                case _                      => Kyo.unit
            }
        }
end CommandMenu

object CommandMenu:
    @scala.annotation.targetName("curried")
    def apply(commands: PaletteCommand*): CommandMenu = new CommandMenu(Chunk.from(commands))

/** A [[CommandMenu]] in a dialog over the window while `open` is true, with its search field focused. Choosing a command closes
  * it and runs the command; Escape or a click outside closes it.
  */
final case class CommandPalette(
    open: SignalRef[Boolean],
    commands: Chunk[PaletteCommand],
    placeholder: String = "Type a command or search...",
    height: Double = 300
) extends View with WidgetView:
    def placeholder(text: String): CommandPalette = copy(placeholder = text)
    def height(px: Double): CommandPalette        = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.CommandPalette, Commands.props(commands, placeholder, height)*).map { id =>
            Widgets.value(id, open)(_.toString).andThen(Commands.onReport(id) {
                case Commands.Report.Run(i)  => open.set(false).andThen(Commands.run(commands, i))
                case Commands.Report.Cancel  => open.set(false)
                case Commands.Report.Open(o) => open.set(o)
            })
        }
end CommandPalette

object CommandPalette:
    def apply(open: SignalRef[Boolean])(commands: PaletteCommand*): CommandPalette = CommandPalette(open, Chunk.from(commands))
