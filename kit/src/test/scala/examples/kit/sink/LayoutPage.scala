package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** Resizable panels, the stepper, the carousel, the dashboard grid, the toolbar, the status bar, the title bar and the scroll
  * area.
  */
object LayoutPage extends Page("Layout"):

    private val steps = Chunk("Cart", "Shipping", "Payment", "Done")

    def view(using Frame): View < (Async & Scope) =
        for
            sizes  <- Signal.initRef(Chunk(300.0, 700.0))
            step   <- Signal.initRef(1)
            slide  <- Signal.initRef(0)
            areas  <- Signal.initRef(Chunk(GridArea(0, 0, 4, 2), GridArea(4, 0, 4, 2), GridArea(8, 0, 4, 2)))
            bold   <- Signal.initRef(false)
            line   <- Signal.initRef(1)
        yield page(
            section("Title bar and toolbar")(
                TitleBar(Label("A title bar: drag it to move the window"), Chip("kit").info),
                Toolbar(
                    Button("Bold").ghost.onClick(bold.getAndUpdate(!_)),
                    Button("Italic").ghost,
                    Separator().asVertical,
                    Button("Next line").ghost.onClick(line.getAndUpdate(_ + 1))
                ),
                Label(bold.map(b => if b then "Bold is on" else "Bold is off"))
            ),
            section("Resizable panels: drag the handle")(
                Resizable(
                    ResizablePanel(Label("Left panel")).range(120, 600),
                    ResizablePanel(Label("Right panel"))
                ).withSizes(sizes).height(120),
                Label(sizes.map(s => s"Sizes: ${s.map(_.round).mkString(" + ")} px"))
            ),
            section("Stepper")(
                Stepper(step, Chunk.from(steps.map(s => Label(s): View))),
                Row(
                    Button("Back").onClick(step.getAndUpdate(s => (s - 1).max(0))),
                    Button("Continue").primary.onClick(step.getAndUpdate(s => (s + 1).min(steps.size - 1)))
                ).gap(8)
            ),
            section("Carousel")(
                Carousel(slide)(
                    Label("The first slide"),
                    Label("The second slide"),
                    Label("The third slide")
                ).asLooping.height(140),
                Label(slide.map(i => s"Slide ${i + 1} of 3"))
            ),
            section("Grid layout: drag the cards")(
                GridLayout(areas)(
                    GroupBox("Visitors")(Label("1,204 today")),
                    GroupBox("Sales")(Label("$9,310")),
                    GroupBox("Errors")(Label("3"))
                ).asEditable.rowHeight(3)
            ),
            section("Scroll area, horizontal")(
                ScrollArea(Row(Chunk.from(1 to 40).map(i => Chip(s"Chip $i"): View).toSeq*).gap(8), height = 40).horizontal
            ),
            StatusBar(Label("Ready")).left(Label(line.map(l => s"Ln $l"))).right(Label("UTF-8"), Label("Scala"))
        )

end LayoutPage
