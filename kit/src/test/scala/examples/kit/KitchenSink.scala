package examples.kit

import examples.kit.sink.*
import kyo.*
import kyo.gpui.kit.*

/** Every kyo-gpui-kit component, a tab per group, with live state in `SignalRef`s. The Basics tab starts with a name input bound to
  * a `SignalRef`, a greeting that follows it, and buttons that set it.
  */
object KitchenSink extends KitApp:

    override def title  = "kyo-gpui-kit kitchen sink"
    override def width  = 1100
    override def height = 780

    /** The pages, in the order of their tabs. */
    val pages: Chunk[Page] = Chunk(
        BasicsPage,
        DisplayPage,
        ControlsPage,
        OverlaysPage,
        FormsPage,
        DataPage,
        LayoutPage,
        StructurePage,
        ChartsPage,
        CodePage,
        ChatPage,
        CommandsPage
    )

    def view: View < (Async & Scope) = Signal.initRef(0).map(showing)

    /** The kitchen sink, its tabs bound to `tab`, the index of the page on display. */
    def showing(tab: SignalRef[Int])(using Frame): View < (Async & Scope) =
        Kyo.foreach(pages)(p => p.view.map(p.title -> _)).map(tabs => Column(Tabs(tab, tabs)).padding(8))

end KitchenSink
