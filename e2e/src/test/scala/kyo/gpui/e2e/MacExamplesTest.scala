package kyo.gpui.e2e

import kyo.*

/** On macOS, starts each example binary in the desktop session (CI's macOS runners have one) and checks that it keeps running, so
  * GPUI opened its window rather than failing to start. Cancels elsewhere; Linux has the GNOME tests.
  */
class MacExamplesTest extends GnomeTest:

    private def keepsRunning(name: String)(using Frame, kyo.test.AssertScope) =
        System.operatingSystem.map {
            case System.OS.MacOS =>
                for
                    path   <- example(name)
                    logDir <- Abort.run[Nothing](System.env[String]("TMPDIR")).map(_.getOrThrow.getOrElse("/tmp"))
                    log = Path(logDir) / s"kyo-gpui-e2e-mac-$name.log"
                    app    <- Command(path).redirectErrorStream(true).stdoutToFile(log).spawn
                    exited <- app.waitFor(10.seconds)
                yield assert(exited.isEmpty, s"$name exited with $exited within 10 s of starting; see $log")
            case os => cancel(s"the macOS smoke test runs on macOS, not $os")
        }

    "the counter starts" in keepsRunning("counter")

    "the workers example starts" in keepsRunning("workers")

    "the kit kitchen sink starts" in keepsRunning("kitchenSink")

end MacExamplesTest
