import kyo.*
import kyo.gpui.kit.*

object Hello extends KitApp:
    override def title = "kyo-gpui-kit consumer"

    def view: View < (Async & Scope) =
        Signal.initRef("").map(name => Column(Input(name), Label(name.map(n => s"Hello, $n"))))
end Hello
