import kyo.*
import kyo.UI.*
import kyo.gpui.GpuiApp

object Hello extends GpuiApp:
    override def title = "kyo-gpui consumer"

    def ui: UI < (Async & Scope) =
        Signal.initRef(0).map(n => div(p("Clicks: ", n.map(_.toString)), button("+").onClick(n.getAndUpdate(_ + 1))))
end Hello
