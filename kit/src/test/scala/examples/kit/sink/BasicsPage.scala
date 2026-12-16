package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** Labels, buttons, the input, checkbox, switch, chips, progress, stacks, and the reactive regions. */
object BasicsPage extends Page("Basics"):

    def view(using Frame): View < (Async & Scope) =
        for
            name    <- Signal.initRef("")
            clicks  <- Signal.initRef(0)
            agreed  <- Signal.initRef(false)
            extra   <- Signal.initRef(true)
            level   <- Signal.initRef(0.4)
            items   <- Signal.initRef(Chunk("First item", "Second item"))
        yield page(
            // KitchenSinkTest and the e2e test type into this input, at the top of the first tab.
            section("Input bound to a SignalRef")(
                Label("What's your name?"),
                Input(name).placeholder("Name"),
                Label(name.map(n => if n.isEmpty then "" else s"Hello, $n!")),
                Row(
                    Button("Clear").onClick(name.set("")),
                    Button("Shout").primary.onClick(name.getAndUpdate(_.toUpperCase))
                ).gap(8)
            ),
            section("Button variants")(
                Row(
                    Button("Default").onClick(clicks.getAndUpdate(_ + 1)),
                    Button("Primary").primary.onClick(clicks.getAndUpdate(_ + 1)),
                    Button("Secondary").secondary.onClick(clicks.getAndUpdate(_ + 1)),
                    Button("Danger").danger.onClick(clicks.getAndUpdate(_ + 1)),
                    Button("Ghost").ghost.onClick(clicks.getAndUpdate(_ + 1)),
                    Button("Outline").outline.onClick(clicks.getAndUpdate(_ + 1))
                ).gap(8),
                Label(clicks.map(n => s"Buttons clicked $n times"))
            ),
            section("Checkbox, switch and View.reactive / View.when")(
                Row(
                    Checkbox(agreed).label("I agree to the terms"),
                    View.reactive(agreed)(a => if a then Chip("Agreed").success else Chip("Not agreed yet").warning)
                ).gap(12),
                Switch(extra).label("Show the extra line"),
                View.when(extra)(Label("This line shows while the switch is on."))
            ),
            section("Chips")(
                Row(
                    Chip("Secondary"),
                    Chip("Primary").primary,
                    Chip("Success").success,
                    Chip("Warning").warning,
                    Chip("Danger").danger,
                    Chip("Info").info
                ).gap(8)
            ),
            section("Progress")(
                Progress(level),
                Row(
                    Button("-10%").onClick(level.getAndUpdate(v => (v - 0.1).max(0))),
                    Button("+10%").onClick(level.getAndUpdate(v => (v + 0.1).min(1))),
                    Label(level.map(v => s"${(v * 100).round}%"))
                ).gap(8)
            ),
            section("View.foreach and View.fragment in a Column, and a Row")(
                View.foreach(items)(Label(_)),
                View.fragment(Label("A fragment's first view,"), Label("and its second, in the column around them.")),
                Row(
                    Button("Add item").onClick(items.getAndUpdate(all => all :+ s"Item ${all.size + 1}")),
                    Button("Remove item").onClick(items.getAndUpdate(_.dropRight(1)))
                ).gap(8)
            )
        )

end BasicsPage
