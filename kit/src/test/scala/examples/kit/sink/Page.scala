package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A page of the kitchen sink: the tab titled `title` and the view under it, which builds its own state. */
abstract class Page(val title: String) derives CanEqual:
    def view(using Frame): View < (Async & Scope)

/** A page's content, scrolling when it is taller than the window below the tab bar. */
def page(sections: View*): View = ScrollArea(Column(sections*).gap(16).padding(8), height = 700)

/** A titled group of a page's components. */
def section(title: String)(children: View*): View = GroupBox(title)(Column(children*).gap(10))
