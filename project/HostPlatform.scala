import sbt._

/** The platform this build runs on, and what linking the Rust shim takes there. */
sealed abstract class HostPlatform(
    /** Suffix of released file names, such as `linux-x86_64`. */
    val id: String,
    /** C preprocessor condition true only when compiling for this platform. */
    val guard: String
) {

  /** Link options that drop unused code and symbols from release binaries. */
  def releaseLinkOptions: Seq[String]

  /** OpenSSL compile options for kyo-http's and kyo-net's bundled TLS C sources. */
  def opensslCompileOptions: Seq[String]

  /** OpenSSL link options; `static` links Homebrew's archives on macOS so binaries run without Homebrew. */
  def opensslLinkOptions(static: Boolean): Seq[String]
}

object HostPlatform {

  case object LinuxX64
      extends HostPlatform("linux-x86_64", "defined(__linux__) && defined(__x86_64__)") {
    def releaseLinkOptions    = Seq("-Wl,--gc-sections", "-Wl,--strip-all")
    def opensslCompileOptions = Nil
    def opensslLinkOptions(static: Boolean) = Seq("-lssl", "-lcrypto")
  }

  case object MacArm64
      extends HostPlatform("macos-arm64", "defined(__APPLE__) && defined(__aarch64__)") {
    def releaseLinkOptions = Seq("-Wl,-dead_strip", "-Wl,-dead_strip_dylibs", "-Wl,-x")

    /** Homebrew's OpenSSL 3, as kyo's own build finds it. */
    def opensslPrefix: File =
      Seq("/opt/homebrew/opt/openssl@3", "/opt/homebrew/opt/openssl", "/usr/local/opt/openssl@3")
        .map(file).find(_.exists).getOrElse(sys.error("OpenSSL 3 not found; install it with `brew install openssl@3`"))

    def opensslCompileOptions = Seq(s"-I${opensslPrefix / "include"}")
    def opensslLinkOptions(static: Boolean) =
      if (static) Seq((opensslPrefix / "lib" / "libssl.a").getAbsolutePath, (opensslPrefix / "lib" / "libcrypto.a").getAbsolutePath)
      else Seq(s"-L${opensslPrefix / "lib"}", "-lssl", "-lcrypto")
  }

  val current: HostPlatform = {
    val os   = sys.props("os.name").toLowerCase
    val arch = sys.props("os.arch")
    if (os.contains("linux") && (arch == "amd64" || arch == "x86_64")) LinuxX64
    else if (os.contains("mac") && (arch == "aarch64" || arch == "arm64")) MacArm64
    else sys.error(s"kyo-gpui builds on Linux x86_64 and macOS arm64, not $os $arch")
  }

  /** The libraries a Rust staticlib needs, from the file rustc's `--print native-static-libs=<file>` wrote: `-lfoo` and
    * `-framework Foo`, the latter as one `-Wl,-framework,Foo` option so each option stands alone.
    */
  def nativeStaticLibs(printed: File): Seq[String] = {
    val tokens = IO.read(printed).trim.split("\\s+").toList.filter(_.nonEmpty)
    def loop(ts: List[String]): List[String] = ts match {
      case "-framework" :: name :: rest => s"-Wl,-framework,$name" :: loop(rest)
      case t :: rest                    => t :: loop(rest)
      case Nil                          => Nil
    }
    loop(tokens).distinct
  }
}
