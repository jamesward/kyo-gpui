package kyo.gpui.e2e

/** Where things are in examples.Workers, relative to its content's top-left corner (below libdecor's header bar), measured from a
  * screenshot. Update these when the example's layout changes; the e2e tests fail if they drift.
  */
object WorkersLayout:
    val title         = "kyo-gpui workers"
    val contentHeight = 560 // examples.Workers.height

    val startButton = (55, 127)

    /** Inside the first worker's progress bar, near its left end: grey until the worker makes progress, then blue. */
    val firstBar = (40, 190)

    /** Blank content, to rest the pointer on. */
    val blank = (300, 30)
end WorkersLayout
