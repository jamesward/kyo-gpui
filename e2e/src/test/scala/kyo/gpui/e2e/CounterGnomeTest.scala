package kyo.gpui.e2e

import kyo.*

/** Runs the counter example as a native Wayland client of a private headless GNOME Shell. GNOME has no server-side decorations, so
  * these check that libdecor decorates the window and that its controls work.
  */
class CounterGnomeTest extends GnomeTest:

    private val title         = "kyo-gpui counter"
    private val contentHeight = 360 // examples.Counter.height

    "GNOME decorates the window with a header bar" in {
        withWindow("counter", title) { (session, _, frame) =>
            // The frame rectangle is the window geometry libdecor sets: content plus its header bar.
            assert(frame.height > contentHeight + 20, s"no header bar above the ${contentHeight}px content: $frame (logs in ${session.dir})")
        }
    }

    "the header bar's close button quits the app" in {
        withWindow("counter", title) { (session, app, frame) =>
            for
                // Adwaita puts close at the right end of the header bar, centered in its height.
                at     <- session.click(frame.x + frame.width - 18, frame.y + (frame.height - contentHeight) / 2)
                _      <- Async.sleep(500.millis)
                _      <- session.screenshot("after-close")
                exited <- app.waitFor(10.seconds)
            yield assert(
                exited == Present(ExitCode.Success),
                s"after clicking close at $at in the header bar of $frame the app's exit was $exited (logs in ${session.dir})"
            )
        }
    }

end CounterGnomeTest
