package kyo.gpui.e2e

import kyo.*

/** Runs kyo-gpui-kit's kitchen sink example in a private headless GNOME Shell: libdecor decorates it, and typing into the Basics tab's
  * name input reaches the `SignalRef` the greeting follows.
  */
class KitchenSinkGnomeTest extends GnomeTest:

    import KitchenSinkLayout.*

    private def dark(rgb: (Int, Int, Int)): Boolean = rgb._1 < 128 && rgb._2 < 128 && rgb._3 < 128

    "GNOME decorates the window with a header bar" in {
        withWindow("kitchenSink", title, screen) { (session, _, frame) =>
            assert(frame.height > contentHeight + 20, s"no header bar above the ${contentHeight}px content: $frame (logs in ${session.dir})")
        }
    }

    "typing a name shows the greeting" in {
        withWindow("kitchenSink", title, screen) { (session, _, frame) =>
            val top                  = frame.y + frame.height - contentHeight
            val (gx, gy, gw, gh)     = greeting
            def greetingPixels(name: String) =
                session.screenshot(name).map(session.pixels(_, frame.x + gx, top + gy, gw, gh)).map(_.count(dark))
            for
                before <- greetingPixels("before")
                _      <- session.click(frame.x + input._1, top + input._2)
                _      <- session.typeText("ada")
                after <- session.await(10.seconds)(greetingPixels("typed").map(n => if n > 0 then Present(n) else Absent))
            yield
                assert(before == 0, s"the greeting row had $before dark pixels before typing (logs in ${session.dir})")
                assert(after.nonEmpty, s"no greeting appeared within 10 s of typing (logs in ${session.dir})")
            end for
        }
    }

end KitchenSinkGnomeTest
