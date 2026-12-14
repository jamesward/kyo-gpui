package examples

import kyo.*
import kyo.UI.*
import kyo.gpui.GpuiApp

/** A counter: two buttons update a `SignalRef`, and the label re-renders when it changes. */
object Counter extends GpuiApp:

    override def title  = "kyo-gpui counter"
    override def width  = 360
    override def height = 360

    def ui: UI < (Async & Scope) =
        Signal.initRef(0).map { count =>
            div.style(_.padding(16.px).gap(12.px).align(Style.Alignment.center))(
                h1("kyo-ui on GPUI"),
                p("Count: ", count.map(_.toString)),
                div.style(_.row.gap(8.px))(
                    button("−").onClick(count.getAndUpdate(_ - 1)),
                    button("+").onClick(count.getAndUpdate(_ + 1)),
                    button("Reset").onClick(count.set(0))
                ),
                UI.when(count.map(_ >= 5))(p("That's a lot of clicks.").style(_.color(Style.Color.rgb(200, 0, 0))))
            )
        }
end Counter
