package kyo.gpui.e2e

import kyo.*

/** Records the Workers example to a GIF: it runs the linked binary in a private headless GNOME Shell (see [[GnomeSession]]), clicks
  * Start, takes screenshots with the pointer for `seconds`, and has `ffmpeg` encode them with a generated palette.
  *
  * Usage: `RecordWorkers <examples.Workers binary> <output.gif> [seconds]`. The `workersGif` sbt task runs it.
  */
object RecordWorkers:

    import WorkersLayout.*

    /** Screen margin around the window frame kept in the GIF, so its rounded corners and shadow show. */
    private val margin = 24

    final private case class Shot(file: Path, atMillis: Long)

    def main(args: Array[String]): Unit =
        import AllowUnsafe.embrace.danger
        given Frame = Frame.internal
        val (binary, out, seconds) = args.toList match
            case b :: o :: s :: Nil => (b, Path(o), s.toInt)
            case b :: o :: Nil      => (b, Path(o), 6)
            case _ =>
                java.lang.System.err.println("usage: RecordWorkers <examples.Workers binary> <output.gif> [seconds]")
                sys.exit(2)
        KyoApp.Unsafe.runAndBlock(10.minutes)(record(binary, out, seconds)) match
            case Result.Success(_) => println(s"wrote $out")
            case failure =>
                java.lang.System.err.println(s"recording failed: $failure")
                sys.exit(1)
        end match
    end main

    def record(binary: String, out: Path, seconds: Int)(using
        Frame
    ): Unit < (Async & Scope & Abort[CommandException | ExitCode | FileSystemException]) =
        for
            session <- GnomeSession.start(800, 720)
            _       <- session.launch("workers", binary)
            _       <- session.await(30.seconds)(session.windowFrame(title))
            _       <- Async.sleep(2.seconds)
            frame <- session.windowFrame(title).map(_.getOrElse(throw new IllegalStateException(s"no '$title' window; see ${session.dir}")))
            header = frame.height - contentHeight
            clickContent = (at: (Int, Int)) => session.click(frame.x + at._1, frame.y + header + at._2)
            _ <- clickContent(blank)
            frames = session.dir / "frames"
            _     <- Path.run(frames.mkDir)
            shots <- AtomicRef.init(Chunk.empty[Shot])
            watch <- Clock.stopwatch
            capture = Loop(0) { i =>
                watch.elapsed.map { elapsed =>
                    if elapsed.toMillis > seconds * 1000L then Loop.done(())
                    else
                        session.screenshotTo(frames / f"$i%05d.png", cursor = true).map { path =>
                            shots.updateAndGet(_ :+ Shot(path, elapsed.toMillis)).andThen(Loop.continue(i + 1))
                        }
                }
            }
            recorder <- Fiber.init(capture)
            _        <- Async.sleep(1.second)
            _        <- clickContent(startButton)
            _        <- recorder.get
            taken    <- shots.get
            _        <- encode(taken, crop(frame, session), session.dir / "frames.txt", out)
        yield ()

    /** The window frame plus [[margin]], clamped to the session's 800x720 screen, as `w:h:x:y` for ffmpeg's crop filter. */
    private def crop(frame: Rect, session: GnomeSession): String =
        val x = math.max(0, frame.x - margin)
        val y = math.max(0, frame.y - margin)
        val w = math.min(800 - x, frame.width + 2 * margin)
        val h = math.min(720 - y, frame.height + 2 * margin)
        s"${w / 2 * 2}:${h / 2 * 2}:$x:$y"
    end crop

    /** Encodes `shots`, each shown until the next was taken, into a looping GIF at `out`, listing them in `list` for ffmpeg. */
    private def encode(shots: Chunk[Shot], crop: String, list: Path, out: Path)(using
        Frame
    ): Unit < (Async & Abort[CommandException | ExitCode | FileSystemException]) =
        if shots.size < 2 then throw new IllegalStateException(s"only ${shots.size} screenshots taken")
        val durations = shots.sliding(2).map(p => (p(1).atMillis - p(0).atMillis) / 1000.0).toSeq :+ 2.0
        val lines = Chunk.from(shots.zip(durations).flatMap((s, d) => Seq(s"file '${s.file.toString}'", f"duration $d%.3f"))) :+
            s"file '${shots.last.file.toString}'"
        val filter =
            s"crop=$crop,fps=12,split[a][b];[a]palettegen=max_colors=128:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle"
        Path.run(list.writeLines(lines).andThen(out.parent.fold(Kyo.unit)(_.mkDir))).andThen(
            Command("ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", list.toString,
                "-filter_complex", filter, "-loop", "0", out.toString).inheritIO.waitForSuccess
        )
    end encode

end RecordWorkers
