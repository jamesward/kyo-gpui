import kyo.*
import kyo.gpui.kit.*

object Hello extends KitApp:
    override def title = "hello-gpui-kit"

    def view: View < (Async & Scope) =
        Signal.initRef("james").map(name => Column(Input(name), Label(name.map(n => s"Hello, $n"))))
end Hello
