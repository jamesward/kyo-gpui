package kyo.gpui.e2e

import kyo.*

/** Runs the Workers example in a private headless GNOME Shell and checks that Start makes the workers progress, by sampling the
  * first progress bar's pixels in screenshots.
  */
class WorkersGnomeTest extends GnomeTest:

    import WorkersLayout.*

    private def blue(rgb: (Int, Int, Int)): Boolean = rgb._3 > 180 && rgb._1 < 120

    "Start fills the progress bars" in {
        withWindow("workers", title) { (session, _, frame) =>
            val header = frame.height - contentHeight
            val (x, y) = (frame.x + firstBar._1, frame.y + header + firstBar._2)
            for
                before <- session.screenshot("before").map(session.pixel(_, x, y))
                _      <- session.click(frame.x + startButton._1, frame.y + header + startButton._2)
                after <- session.await(30.seconds) {
                    session.screenshot("progress").map(session.pixel(_, x, y)).map(rgb => if blue(rgb) then Present(rgb) else Absent)
                }
            yield
                assert(!blue(before), s"the first bar was already blue before Start: $before (logs in ${session.dir})")
                assert(after.nonEmpty, s"the first bar didn't turn blue within 30 s of clicking Start (logs in ${session.dir})")
            end for
        }
    }

end WorkersGnomeTest
