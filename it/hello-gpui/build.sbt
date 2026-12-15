// A kyo-gpui app built the way users build theirs, on a published kyo-gpui with no Rust toolchain.
// KYO_GPUI_VERSION picks the version, from Maven Central or a local `publishLocal` of this repo
// (DEV.md); it defaults to the latest release.
//
// One source tree, two projects: `jvm`, the root, for development (`run`, `~runReload` with
// sbt-reload, `test`), and `native` on Scala Native, what ships (`native/nativeLink`). The settings
// below apply to both (sbt 2 applies a build.sbt's bare settings to every project), and `%%`
// resolves each project's artifacts for its platform: kyo-gpui_3 on the JVM, kyo-gpui_native0.5_3
// on Scala Native.
import com.jamesward.sbtreload.ReloadPlugin

val kyoGpuiVersion = sys.env.get("KYO_GPUI_VERSION").filter(_.nonEmpty).getOrElse("0.0.2")
val kyoVersion     = "1.0.0-RC7"

name         := "hello-gpui"
scalaVersion := "3.9.0"
scalacOptions ++= Seq("-language:strictEquality", "-deprecation", "-Werror")

libraryDependencies ++= Seq(
  "com.jamesward" %% "kyo-gpui"        % kyoGpuiVersion,
  "io.getkyo"     %% "kyo-ui"          % kyoVersion,
  "io.getkyo"     %% "kyo-test-api"    % kyoVersion % Test,
  "io.getkyo"     %% "kyo-test-runner" % kyoVersion % Test,
)

// kyo-gpui calls its shim through the foreign function API, and on macOS AppKit only runs on the
// process's first thread.
lazy val jvm = (project in file("."))
  .settings(
    fork := true,
    javaOptions ++= Seq("--enable-native-access=ALL-UNNAMED") ++
      (if (sys.props("os.name").toLowerCase.contains("mac")) Seq("-XstartOnFirstThread") else Nil),
    testFrameworks += TestFramework("kyo.test.runner.SbtFramework"),
  )

// The same sources. Its base directory holds nothing, so it lives under target/. On macOS,
// kyo-http's bundled TLS code needs Homebrew's OpenSSL (`brew install openssl@3`), as in any kyo-http
// app there. sbt-reload only restarts JVM apps.
lazy val native = (project in file("target/native-project"))
  .enablePlugins(ScalaNativePlugin)
  .disablePlugins(ReloadPlugin)
  .settings(
    sourceDirectory := (jvm / sourceDirectory).value,
    testFrameworks += TestFramework("kyo.test.runner.NativeFramework"),
    nativeConfig ~= { c =>
      val openssl = file("/opt/homebrew/opt/openssl@3")
      if (sys.props("os.name").toLowerCase.contains("mac"))
        c.withCompileOptions(c.compileOptions :+ s"-I$openssl/include")
          .withLinkingOptions(c.linkingOptions ++ Seq(s"-L$openssl/lib", "-lssl", "-lcrypto"))
      else c
    },
  )
