package kyo.gpui.e2e

/** Where things are in examples.kit.Greeter, relative to its content's top-left corner (below libdecor's header bar): 16 px of
  * padding, a label, a 32 px input and the greeting label, 12 px apart. Update these when the example's layout changes; the e2e
  * tests fail if they drift.
  */
object GreeterLayout:
    val title         = "kyo-gpui-kit greeter"
    val contentHeight = 240 // examples.kit.Greeter.height

    /** Inside the name input. */
    val input = (180, 64)

    /** The greeting label's row: blank until the name has text. (x, y, width, height) */
    val greeting = (16, 92, 200, 20)
end GreeterLayout
