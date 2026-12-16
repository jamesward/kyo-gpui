package kyo.gpui.e2e

import kyo.*

/** Base for tests that run an example binary in a private headless GNOME Shell ([[GnomeSession]]). They cancel where GNOME Shell
  * isn't available, such as on macOS.
  */
abstract class GnomeTest extends kyo.test.Test[Any]:

    override def timeout = 3.minutes
    override def config  = super.config.sequential

    type E2E = Async & Scope & Abort[CommandException | FileSystemException]

    /** Starts `binary` (the build sets `KYO_GPUI_<EXAMPLE>`) in a fresh session of a `screen` (width, height) monitor, waits for its
      * window titled `title` to show, and passes the session, the app's process and the window's frame rectangle to `f`.
      */
    protected def withWindow[A](binary: String, title: String, screen: (Int, Int) = (1024, 768))(
        f: (GnomeSession, Process, Rect) => A < E2E
    )(using Frame): A < E2E =
        GnomeSession.available.map {
            case false => cancel("gnome-shell, dbus-daemon, gdbus or ffmpeg not on PATH; run inside `nix develop`")
            case true =>
                for
                    path    <- example(binary)
                    session <- GnomeSession.start(screen._1, screen._2)
                    app     <- session.launch(binary.toLowerCase, path)
                    _       <- session.await(30.seconds)(session.windowFrame(title))
                    _       <- Async.sleep(2.seconds) // let the first frame and the header bar paint
                    frame   <- session.windowFrame(title)
                    _       <- session.screenshot("started")
                    result <- frame match
                        case Present(r) => f(session, app, r)
                        case Absent     => throw new AssertionError(s"no '$title' window; logs in ${session.dir}")
                yield result
        }

    /** The path the build passes in `KYO_GPUI_<NAME>`. */
    protected def example(name: String)(using Frame): String < Sync =
        val variable = s"KYO_GPUI_${name.toUpperCase}"
        Abort.run[Nothing](System.env[String](variable)).map(_.getOrThrow).map(_.getOrElse(
            throw new IllegalStateException(s"$variable is not set; run `./sbta e2e/test`")
        ))
    end example

end GnomeTest
