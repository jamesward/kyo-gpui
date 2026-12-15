package kyo.gpui.e2e

import kyo.*

/** A private, headless GNOME Shell on Wayland: its own D-Bus session, runtime and config directories and Wayland socket, so tests
  * neither see nor disturb the user's desktop. `--unsafe-mode` opens `org.gnome.Shell.Eval`, which tests use to inspect windows and
  * to drive a virtual pointer.
  *
  * The session directory (`dir`) keeps every process's log and the screenshots after the session ends, for diagnosing failures.
  */
final class GnomeSession private (val env: Map[String, String], val dir: Path):

    private def command(args: String*): Command = Command(args*).envReplace(env)

    /** Starts `args` as a client of this session for the rest of the enclosing `Scope`; its output goes to `<dir>/<name>.log`. */
    def launch(name: String, args: String*)(using Frame): Process < (Sync & Scope & Abort[CommandException]) =
        command(args*).redirectErrorStream(true).stdoutToFile(dir / s"$name.log").spawn

    /** Evaluates `js` in the shell and returns its result as a string (`String(js)`), failing if the shell reports an error. */
    def eval(js: String)(using Frame): String < (Async & Abort[CommandException]) =
        command(
            "gdbus", "call", "--session", "--dest", "org.gnome.Shell", "--object-path", "/org/gnome/Shell",
            "--method", "org.gnome.Shell.Eval", s"String((() => { $js })())"
        ).text.map { out =>
            // gdbus prints (true, '"json"') or (false, 'error'); the result is String(...) as JSON.
            if !out.startsWith("(true,") then throw new IllegalStateException(s"Shell.Eval failed: $out")
            GnomeSession.jsonString(out.dropWhile(_ != '\'').drop(1).reverse.dropWhile(_ != '\'').drop(1).reverse)
        }

    /** Activates the first window titled `title` and returns its frame rectangle (the window geometry, decorations included), or
      * Absent until it exists and has been configured.
      */
    def windowFrame(title: String)(using Frame): Maybe[Rect] < (Async & Abort[CommandException]) =
        eval(s"""
            const w = global.get_window_actors().map(a => a.meta_window).find(w => w.get_title() === ${GnomeSession.js(title)});
            if (!w) return '';
            Main.activateWindow(w);
            const r = w.get_frame_rect();
            if (r.width === 0 || r.height === 0) return '';
            return [r.x, r.y, r.width, r.height].join(',');
        """).map {
            case "" => Absent
            case s =>
                s.split(',').map(_.toInt) match
                    case Array(x, y, w, h) => Present(Rect(x, y, w, h))
                    case _                 => throw new IllegalStateException(s"bad frame: $s")
        }

    /** Moves a virtual pointer to (`x`, `y`) in stage coordinates, clicks the primary button, and returns where the pointer was
      * (`x,y,modifiers`) when it pressed.
      *
      * Mutter 51 drops the y of a virtual pointer's absolute motion and a warp moves the pointer without telling clients, so this
      * moves to (`x`, 0) absolutely, then down by `y`.
      */
    def click(x: Int, y: Int)(using Frame): String < (Async & Abort[CommandException]) =
        val pointer = """
            const Clutter = imports.gi.Clutter;
            const GLib = imports.gi.GLib;
            // GNOME 47+ reaches the backend through the stage's context; GNOME 46 (Ubuntu 24.04) through Clutter.
            const backend = global.stage.context ? global.stage.context.get_backend() : Clutter.get_default_backend();
            global.__kgPointer ??= backend.get_default_seat().create_virtual_device(Clutter.InputDeviceType.POINTER_DEVICE);
        """
        def button(state: String) = eval(s"""$pointer
            global.__kgPointer.notify_button(GLib.get_monotonic_time(), Clutter.BUTTON_PRIMARY, Clutter.ButtonState.$state);
            return 'ok';
        """)
        // A pointer used right after it is created moves, but its first presses don't reach clients.
        val created =
            eval(s"$pointer return global.__kgPointerReady ? 'ready' : (global.__kgPointerReady = true, 'new');").map {
                case "new" => Async.sleep(1.second)
                case _     => Kyo.unit
            }
        for
            _  <- created
            _  <- eval(s"""$pointer
                const t = GLib.get_monotonic_time();
                global.__kgPointer.notify_absolute_motion(t, $x, 0);
                global.__kgPointer.notify_relative_motion(t + 1000, 0, $y);
                return 'ok';
            """)
            _  <- Async.sleep(300.millis)
            at <- eval("return global.get_pointer().join(',');")
            _  <- button("PRESSED")
            _  <- Async.sleep(100.millis)
            _  <- button("RELEASED")
        yield at
        end for
    end click

    /** Types `text` (ASCII) on a virtual keyboard, into the focused window. */
    def typeText(text: String)(using Frame): Unit < (Async & Abort[CommandException]) =
        val keyboard = """
            const Clutter = imports.gi.Clutter;
            const GLib = imports.gi.GLib;
            const backend = global.stage.context ? global.stage.context.get_backend() : Clutter.get_default_backend();
            global.__kgKeyboard ??= backend.get_default_seat().create_virtual_device(Clutter.InputDeviceType.KEYBOARD_DEVICE);
        """
        // Like the pointer, a keyboard's first keys right after it is created don't reach clients.
        val created =
            eval(s"$keyboard return global.__kgKeyboardReady ? 'ready' : (global.__kgKeyboardReady = true, 'new');").map {
                case "new" => Async.sleep(1.second)
                case _     => Kyo.unit
            }
        created.andThen(Kyo.foreachDiscard(Chunk.from(text.toSeq)) { c =>
            eval(s"""$keyboard
                const k = Clutter.unicode_to_keysym(${c.toInt});
                const t = GLib.get_monotonic_time();
                global.__kgKeyboard.notify_keyval(t, k, Clutter.KeyState.PRESSED);
                global.__kgKeyboard.notify_keyval(t + 1000, k, Clutter.KeyState.RELEASED);
                return 'ok';
            """).andThen(Async.sleep(50.millis))
        })
    end typeText

    /** Saves a screenshot of the whole session to `<dir>/<name>.png`, with the pointer when `cursor`, and returns its path. */
    def screenshot(name: String, cursor: Boolean = false)(using Frame): Path < (Async & Abort[CommandException]) =
        screenshotTo(dir / s"$name.png", cursor)

    /** Saves a screenshot of the whole session to `path`, with the pointer when `cursor`, and returns `path`. */
    def screenshotTo(path: Path, cursor: Boolean)(using Frame): Path < (Async & Abort[CommandException]) =
        command(
            "gdbus", "call", "--session", "--dest", "org.gnome.Shell.Screenshot", "--object-path", "/org/gnome/Shell/Screenshot",
            "--method", "org.gnome.Shell.Screenshot.Screenshot", cursor.toString, "false", path.toString
        ).text.andThen(path)

    /** The (red, green, blue) of the pixel at (`x`, `y`) in the PNG at `path`, read with `ffmpeg`. */
    def pixel(path: Path, x: Int, y: Int)(using Frame): (Int, Int, Int) < (Async & Abort[CommandException]) =
        Scope.run(
            command("ffmpeg", "-v", "error", "-i", path.toString, "-vf", s"crop=1:1:$x:$y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-").stream.run
        ).map {
            case Chunk(r, g, b) => (r & 0xff, g & 0xff, b & 0xff)
            case other          => throw new IllegalStateException(s"ffmpeg read ${other.size} bytes for ($x, $y) of $path")
        }

    /** The (red, green, blue) of every pixel in the `width` x `height` rectangle at (`x`, `y`) of the PNG at `path`. */
    def pixels(path: Path, x: Int, y: Int, width: Int, height: Int)(using
        Frame
    ): Chunk[(Int, Int, Int)] < (Async & Abort[CommandException]) =
        Scope.run(
            command("ffmpeg", "-v", "error", "-i", path.toString, "-vf", s"crop=$width:$height:$x:$y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-")
                .stream.run
        ).map(bytes => Chunk.from(bytes.toSeq.grouped(3).collect { case Seq(r, g, b) => (r & 0xff, g & 0xff, b & 0xff) }.toSeq))

    /** Polls `f` every 100 ms until it is Present or `timeout` passes. */
    def await[A, S](timeout: Duration)(f: => Maybe[A] < (Async & S))(using Frame): Maybe[A] < (Async & S) =
        Loop(0) { i =>
            f.map {
                case Present(a)                            => Loop.done(Present(a))
                case Absent if i * 100 >= timeout.toMillis => Loop.done(Absent)
                case Absent                                => Async.sleep(100.millis).andThen(Loop.continue(i + 1))
            }
        }

end GnomeSession

final case class Rect(x: Int, y: Int, width: Int, height: Int) derives CanEqual

object GnomeSession:

    val socket = "kyo-gpui-e2e"

    /** Whether `gnome-shell`, `dbus-daemon`, `gdbus` and `ffmpeg` are on the `PATH`. */
    def available(using Frame): Boolean < (Sync & Abort[FileSystemException]) =
        System.env[String]("PATH").map { path =>
            val dirs = path.fold(Chunk.empty[String])(p => Chunk.from(p.split(':')))
            Path.runReadOnly(Kyo.foreach(Chunk("gnome-shell", "dbus-daemon", "gdbus", "ffmpeg"))(cmd =>
                Kyo.foreach(dirs)(d => (Path(d) / cmd).isRegularFile).map(_.exists(identity))
            )).map(_.forall(identity))
        }

    /** Starts a `width` x `height` session for the duration of the enclosing `Scope`. Its directory, with every log and
      * screenshot, stays after the session ends.
      */
    def start(width: Int = 1024, height: Int = 768)(using
        Frame
    ): GnomeSession < (Async & Scope & Abort[CommandException | FileSystemException]) =
        for
            dir  <- makeDir
            base <- environment(dir)
            bus  <- Command("dbus-daemon", "--session", "--fork", "--print-address=1", "--print-pid=1").envReplace(base).text
            (address, pid) = bus.linesIterator.toList match
                case a :: p :: _ => (a.trim, p.trim)
                case other       => throw new IllegalStateException(s"dbus-daemon printed: $other")
            _ <- Scope.ensure(Command("kill", pid).envReplace(base).waitFor.unit)
            session = GnomeSession(base + ("DBUS_SESSION_BUS_ADDRESS" -> address) + ("WAYLAND_DISPLAY" -> socket), dir)
            shell <- session.launch(
                "gnome-shell",
                "gnome-shell", "--headless", "--wayland", "--no-x11", "--unsafe-mode",
                "--virtual-monitor", s"${width}x$height", "--wayland-display", socket
            )
            ready <- session.await(30.seconds) {
                shell.isAlive.map {
                    case false => throw new IllegalStateException(s"GNOME Shell exited; see $dir/gnome-shell.log")
                    case true =>
                        Abort.run[CommandException](
                            session.eval("return Main.layoutManager._startingUp ? 'starting' : (Main.overview.hide(), 'ready');")
                        ).map(r => if r.contains("ready") then Present(()) else Absent)
                }
            }
            _ <- if ready.isEmpty then Abort.panic(IllegalStateException(s"GNOME Shell did not start; see $dir/gnome-shell.log")) else Kyo.unit
        yield session

    /** A new directory under the temporary directory (`TMPDIR`, else `java.io.tmpdir`), kept after the session. */
    private def makeDir(using Frame): Path < (Sync & Abort[FileSystemException]) =
        for
            tmpdir <- System.env[String]("TMPDIR")
            jvmTmp <- System.property[String]("java.io.tmpdir")
            id     <- Random.nextLong
            dir = Path(tmpdir.orElse(jvmTmp).getOrElse("/tmp")) / s"kyo-gpui-e2e-${java.lang.Long.toHexString(id)}"
            _ <- Path.run(dir.mkDir)
        yield dir

    /** A clean environment for the session under `dir`: its own runtime, config, data, cache and home directories, the system's data
      * directories (schemas, icons) but not the user's, whose GNOME Shell extensions would load, and only the library and driver
      * variables apps need from the caller's environment.
      */
    private def environment(dir: Path)(using Frame): Map[String, String] < (Async & Abort[CommandException | FileSystemException]) =
        val subdirs = Chunk("runtime", "home", "config", "data", "cache")
        def env(name: String) = System.env[String](name)
        for
            _        <- Path.run(Kyo.foreachDiscard(subdirs)(d => (dir / d).mkDir))
            // GNOME requires a private runtime directory; kyo-system has no permissions API.
            _        <- Command("chmod", "700", (dir / "runtime").toString).waitFor
            path     <- env("PATH")
            home     <- env("HOME")
            dataDirs <- env("XDG_DATA_DIRS")
            passed   <- Kyo.foreach(Chunk("LD_LIBRARY_PATH", "VK_ICD_FILENAMES", "LIBGL_ALWAYS_SOFTWARE"))(k => env(k).map(_.map(k -> _)))
        yield
            val systemData = dataDirs.getOrElse("/usr/local/share:/usr/share").split(':').filterNot(d => home.exists(h => d.startsWith(h)))
            Map(
                "PATH"                -> path.getOrElse(""),
                "HOME"                -> (dir / "home").toString,
                "XDG_RUNTIME_DIR"     -> (dir / "runtime").toString,
                "XDG_CONFIG_HOME"     -> (dir / "config").toString,
                "XDG_DATA_HOME"       -> (dir / "data").toString,
                "XDG_CACHE_HOME"      -> (dir / "cache").toString,
                "XDG_DATA_DIRS"       -> systemData.mkString(":"),
                "XDG_SESSION_TYPE"    -> "wayland",
                "XDG_CURRENT_DESKTOP" -> "GNOME",
                "NO_AT_BRIDGE"        -> "1",
                "GSETTINGS_BACKEND"   -> "memory"
            ) ++ passed.flatMap(_.toList)
        end for
    end environment

    /** Decodes a JSON string literal; GNOME Shell's results here are plain ASCII, so only simple escapes occur. */
    private def jsonString(json: String): String =
        val body = json.stripPrefix("\"").stripSuffix("\"")
        val out  = new StringBuilder
        var i    = 0
        while i < body.length do
            if body(i) == '\\' && i + 1 < body.length then
                out.append(body(i + 1) match
                    case 'n'   => '\n'
                    case 't'   => '\t'
                    case other => other)
                i += 2
            else
                out.append(body(i))
                i += 1
        end while
        out.toString
    end jsonString

    /** A JavaScript string literal for `s`. */
    def js(s: String): String =
        "'" + s.flatMap {
            case '\'' => "\\'"
            case '\\' => "\\\\"
            case c    => c.toString
        } + "'"

end GnomeSession
