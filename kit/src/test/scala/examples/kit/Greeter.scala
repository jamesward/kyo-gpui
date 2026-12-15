package examples.kit

import kyo.*
import kyo.gpui.kit.*

/** A gpui-component text input bound to a `SignalRef`, a label that follows it, and buttons that set it. */
object Greeter extends KitApp:

    override def title  = "kyo-gpui-kit greeter"
    override def width  = 360
    override def height = 240

    def view: View < (Async & Scope) =
        Signal.initRef("").map { name =>
            Column(
                Label("What's your name?"),
                Input(name).placeholder("Name"),
                Label(name.map(n => if n.isEmpty then "" else s"Hello, $n!")),
                Row(
                    Button("Clear").onClick(name.set("")),
                    Button("Shout").primary.onClick(name.getAndUpdate(_.toUpperCase))
                ).gap(8)
            ).gap(12).padding(16)
        }
end Greeter
