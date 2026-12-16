package kyo.gpui.e2e

/** Where things are in examples.kit.KitchenSink's Basics tab, relative to its content's top-left corner (below libdecor's header
  * bar), measured from a screenshot. Update these when the example's layout changes; the e2e tests fail if they drift.
  */
object KitchenSinkLayout:
    val title         = "kyo-gpui-kit kitchen sink"
    val contentHeight = 780 // examples.kit.KitchenSink.height

    /** A monitor the window fits on with room to spare: GNOME maximizes a window nearly as big as the monitor. */
    val screen = (1600, 1000)

    /** Inside the name input. */
    val input = (300, 139)

    /** The greeting label's row: blank until the name has text. (x, y, width, height) */
    val greeting = (16, 164, 200, 20)
end KitchenSinkLayout
