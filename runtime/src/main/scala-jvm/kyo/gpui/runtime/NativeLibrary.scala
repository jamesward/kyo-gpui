package kyo.gpui.runtime

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/** Where the JVM finds the shim's shared library.
  *
  * The `kyo.gpui.library` system property names a file, as this build's own JVM projects set it. Otherwise the library comes from the
  * classpath, where kyo-gpui's and kyo-gpui-kit's JVM jars carry their shim at `kyo-gpui-native/<platform>/libkyo_gpui.<so|dylib>`,
  * with its SHA-256 beside it. The JVM can't load a library from inside a jar, so it is copied once to
  * `<cache>/kyo-gpui/<sha256>/` (`XDG_CACHE_HOME`, else `~/.cache`; `~/Library/Caches` on macOS) and loaded from there.
  */
private[gpui] object NativeLibrary:

    private val os      = sys.props("os.name").toLowerCase
    private val isMac   = os.contains("mac")
    private val libName = if isMac then "libkyo_gpui.dylib" else "libkyo_gpui.so"

    private def platform: String =
        val arch = sys.props("os.arch")
        if os.contains("linux") && (arch == "amd64" || arch == "x86_64") then "linux-x86_64"
        else if isMac && (arch == "aarch64" || arch == "arm64") then "macos-arm64"
        else throw UnsupportedOperationException(s"kyo-gpui runs on Linux x86_64 and macOS arm64, not $os $arch")

    lazy val path: Path =
        sys.props.get("kyo.gpui.library").filter(_.nonEmpty) match
            case Some(p) => Paths.get(p)
            case None    => fromClasspath()

    private def fromClasspath(): Path =
        val resource = s"kyo-gpui-native/$platform/$libName"
        val loader   = getClass.getClassLoader
        val sha = Option(loader.getResourceAsStream(s"$resource.sha256")) match
            case Some(in) =>
                try String(in.readAllBytes(), "UTF-8").trim
                finally in.close()
            case None =>
                throw IllegalStateException(
                    s"no $resource on the classpath: kyo-gpui's JVM build needs the kyo-gpui or kyo-gpui-kit JVM jar, or -Dkyo.gpui.library=<file>"
                )
        val dir    = cacheDir.resolve("kyo-gpui").resolve(sha)
        val target = dir.resolve(libName)
        if !Files.exists(target) then
            Files.createDirectories(dir)
            val partial = Files.createTempFile(dir, libName, ".partial")
            val in      = loader.getResourceAsStream(resource)
            try discard(Files.copy(in, partial, StandardCopyOption.REPLACE_EXISTING))
            finally in.close()
            // Atomic, so concurrent first runs never load a half-written file.
            discard(Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING))
        end if
        target
    end fromClasspath

    private def cacheDir: Path =
        val home = Paths.get(sys.props("user.home"))
        sys.env.get("XDG_CACHE_HOME").filter(_.nonEmpty).map(Paths.get(_))
            .getOrElse(if isMac then home.resolve("Library").resolve("Caches") else home.resolve(".cache"))

    private def discard(a: Any): Unit = ()

end NativeLibrary
