import scala.scalanative.build.{LTO, Mode, NativeConfig}
import scala.sys.process.Process

ThisBuild / organization := "com.jamesward"
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / scalacOptions ++= Seq(
  "-language:strictEquality",
  "-deprecation",
  "-Werror",
)

lazy val root = (project in file(".")).enablePlugins(ScalaNativePlugin)

name := "kyo-gpui"

// Published as com.jamesward:kyo-gpui_native0.5_3 by sbt-ci-release, versioned from git tags.
ThisBuild / homepage := Some(url("https://github.com/jamesward/kyo-gpui"))
ThisBuild / licenses := Seq("Apache-2.0" -> url("https://www.apache.org/licenses/LICENSE-2.0"))
ThisBuild / scmInfo := Some(
  ScmInfo(url("https://github.com/jamesward/kyo-gpui"), "scm:git:https://github.com/jamesward/kyo-gpui.git")
)
ThisBuild / developers := List(
  Developer("jamesward", "James Ward", "james@jamesward.com", url("https://jamesward.com"))
)
ThisBuild / versionScheme := Some("early-semver")

libraryDependencies ++= Seq(
  "io.getkyo" %% "kyo-ui"          % "1.0.0-RC7",
  "io.getkyo" %% "kyo-test-api"    % "1.0.0-RC7" % Test,
  "io.getkyo" %% "kyo-test-runner" % "1.0.0-RC7" % Test,
)

testFrameworks += new TestFramework("kyo.test.runner.NativeFramework")

// sbt 2 puts packaged jars on classpaths by default. The published jar carries the shim as assembly
// (nativeAsm, below), and this build links the shim archive, so classpaths use class directories.
exportJars := false

skillsJarsOutputDir := Some(file(".kiro/skills"))
libraryDependencies += "com.jamesward" % "skills" % "0.0.33" % Skills

// The Rust shim in native/, built once by root for every project, in three builds (profiles in native/Cargo.toml):
// dev for `run` and `nativeLink`, dev with GPUI's headless TestApp for tests, and the
// size-optimized release for `nativeLinkReleaseFull`.
lazy val cargoBuild        = taskKey[File]("Builds the Rust GPUI shim (native/) for development")
lazy val cargoBuildTest    = taskKey[File]("Builds the Rust GPUI shim with its headless test harness")
lazy val cargoBuildRelease = taskKey[File]("Builds the size-optimized Rust GPUI shim")

// `cargo rustc` rather than `cargo build`, so rustc writes the system libraries the staticlib needs
// to native-static-libs.txt next to it; the file stays from the last real build when cargo has
// nothing to do. On macOS those are frameworks, which the link then needs (shimLibs).
def cargo(dir: File, log: sbt.Logger, targetDir: String, profile: String, extra: Seq[String] = Nil): File = {
  val out    = dir / targetDir / profile
  val libs   = out / "native-static-libs.txt"
  val flags  = if (profile == "release") Seq("--release") else Nil
  val args   = Seq("cargo", "rustc", "--lib", "--target-dir", targetDir) ++ flags ++ extra ++
    Seq("--", s"--print=native-static-libs=${libs.getAbsolutePath}")
  val exit = Process(args, dir) ! log
  if (exit != 0) sys.error(s"cargo rustc failed with exit code $exit")
  stamped(out / "libkyo_gpui.a")
}

/** The libraries the shim archive needs, read from rustc's native-static-libs.txt beside it. */
def shimLibs(shim: File): Seq[String] = {
  val printed = shim.getParentFile / "native-static-libs.txt"
  if (printed.exists) HostPlatform.nativeStaticLibs(printed) else Nil
}

// sbt 2 caches nativeLink on its settings, which name the archive but don't hash it, so a rebuilt
// shim would not relink. Hard-link the archive under a name with its modification time instead.
val stampedShim = """kyo_gpui-\d+\.a""".r

def stamped(archive: File): File = {
  val out = archive.getParentFile / s"kyo_gpui-${archive.lastModified}.a"
  if (!out.exists) {
    Option(archive.getParentFile.listFiles()).toSeq.flatten
      .filter(f => stampedShim.matches(f.getName))
      .foreach(f => IO.delete(f))
    try java.nio.file.Files.createLink(out.toPath, archive.toPath)
    catch { case _: java.nio.file.FileAlreadyExistsException => () }
  }
  out
}

root / cargoBuild := Def.uncached {
  cargo((ThisBuild / baseDirectory).value / "native", streams.value.log, "target", "debug")
}

root / cargoBuildTest := Def.uncached {
  cargo((ThisBuild / baseDirectory).value / "native", streams.value.log, "target/test-support", "debug", Seq("--features", "test-support"))
}

root / cargoBuildRelease := Def.uncached {
  cargo((ThisBuild / baseDirectory).value / "native", streams.value.log, "target", "release")
}

// Links the shim archive. The system libraries it needs are `@link`s on kyo.gpui.internal.Ffi.
// Test / nativeConfig inherits Compile's, so replace any shim an earlier linkShim added.
// Inside `nix develop`, the flake sets KYO_GPUI_RUNTIME_RPATH to the libraries GPUI and libdecor
// load at runtime (Wayland, Vulkan, libdecor, ...). NixOS has no global library path, so the binary
// records them as its RUNPATH and runs outside the dev shell. Elsewhere it stays unset, and the
// binary finds them in the system's library path.
val runtimeRpath = sys.env.get("KYO_GPUI_RUNTIME_RPATH").filter(_.nonEmpty).toSeq.map(p => s"-Wl,-rpath,$p")

// The shim archive, then the libraries it needs (frameworks on macOS; on Linux they're also
// @links), and OpenSSL for kyo-http's and kyo-net's TLS C sources (Homebrew's on macOS).
def linkShim(config: NativeConfig, shim: File, staticOpenssl: Boolean = false): NativeConfig = {
  val ours = runtimeRpath ++ Seq(shim.getAbsolutePath) ++ shimLibs(shim) ++ HostPlatform.current.opensslLinkOptions(staticOpenssl)
  // Test / nativeConfig inherits Compile's, so drop what an earlier linkShim added first.
  val previous = (HostPlatform.current.opensslLinkOptions(false) ++ HostPlatform.current.opensslLinkOptions(true) ++ runtimeRpath).toSet
  val others = config.linkingOptions.filterNot(o => stampedShim.matches(new File(o).getName) || previous(o) || o.startsWith("-Wl,-framework,"))
  config
    .withMultithreading(true)
    .withLinkingOptions(others ++ ours)
    .withCompileOptions(config.compileOptions.filterNot(HostPlatform.current.opensslCompileOptions.contains) ++ HostPlatform.current.opensslCompileOptions)
}

// Development and tests: Scala Native's debug mode with incremental compilation, the fastest to link.
Compile / nativeConfig := Def.uncached(
  linkShim((Compile / nativeConfig).value, (root / cargoBuild).value).withIncrementalCompilation(true)
)
Test / nativeConfig := Def.uncached(
  linkShim((Test / nativeConfig).value, (root / cargoBuildTest).value).withIncrementalCompilation(true)
)

// Release: optimized for size, with dead sections dropped and symbols stripped at the final link.
// On macOS it links Homebrew's OpenSSL statically, so the binary runs on a Mac without Homebrew.
Compile / nativeLinkReleaseFull / nativeConfig := Def.uncached {
  val c = linkShim((Compile / nativeConfig).value, (root / cargoBuildRelease).value, staticOpenssl = true)
  c.withMode(Mode.releaseSize)
    .withLTO(LTO.full)
    .withIncrementalCompilation(false)
    .withLinkingOptions(c.linkingOptions ++ HostPlatform.current.releaseLinkOptions)
}

// Runnable examples, one project each so each links its own binary: `./sbta counter/run`,
// `./sbta workers/run`. Their sources live in src/test/scala/examples, so the tests can use them too.
// The settings above (sbt 2 applies bare settings to every project) give them the same dependencies
// and native linking. Their base directories hold nothing, so they live under target/.
def example(id: String): Project =
  Project(id, file(s"target/examples/$id"))
    .enablePlugins(ScalaNativePlugin)
    .dependsOn(root)
    .settings(
      name                  := s"kyo-gpui-$id",
      publish / skip        := true,
      Compile / scalaSource := (ThisBuild / baseDirectory).value / "src" / "test" / "scala" / "examples",
    )

lazy val counter = example("counter").settings(Compile / mainClass := Some("examples.Counter"))
lazy val workers = example("workers").settings(Compile / mainClass := Some("examples.Workers"))

// End-to-end tests and recordings: the linked examples in a private headless GNOME Shell on Wayland (see
// e2e/src/test/scala/kyo/gpui/e2e/GnomeSession.scala). Opt in with `./sbta e2e/test`; `test` doesn't
// run them. It's a native project only because sbt 2 applies the bare settings above to every project.
lazy val e2e = project
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "kyo-gpui-e2e",
    publish / skip := true,
    Compile / mainClass := Some("kyo.gpui.e2e.RecordWorkers"),
    // The examples under test: by default this build's development links; with KYO_GPUI_EXAMPLES set
    // to a directory, the binaries examplesDist put there (CI tests the ones it releases).
    Test / envVars := Def.taskDyn {
      sys.env.get("KYO_GPUI_EXAMPLES").filter(_.nonEmpty) match {
        case Some(dir) =>
          Def.task(Map(
            "KYO_GPUI_COUNTER" -> (file(dir) / exampleName("counter")).getAbsolutePath,
            "KYO_GPUI_WORKERS" -> (file(dir) / exampleName("workers")).getAbsolutePath
          ))
        case None =>
          Def.task(Map(
            "KYO_GPUI_COUNTER" -> fileConverter.value.toPath((counter / Compile / nativeLink).value).toString,
            "KYO_GPUI_WORKERS" -> fileConverter.value.toPath((workers / Compile / nativeLink).value).toString
          ))
      }
    }.value,
  )

lazy val workersGif = taskKey[File]("Records the Workers example in a headless GNOME Shell to assets/workers.gif")

root / workersGif := Def.uncached {
  val workersBinary = fileConverter.value.toPath((workers / Compile / nativeLink).value).toString
  val recorder      = fileConverter.value.toPath((e2e / Compile / nativeLink).value).toString
  val out           = (ThisBuild / baseDirectory).value / "assets" / "workers.gif"
  val exit          = Process(Seq(recorder, workersBinary, out.getAbsolutePath)) ! streams.value.log
  if (exit != 0) sys.error(s"recording failed with exit code $exit")
  out
}

// The published jar carries the shim as source, so apps link it with no Rust toolchain or plugin:
// Scala Native compiles the C and assembly it finds under scala-native/ in dependency jars, but
// links no prebuilt archives. nativeAsm emits this platform's fat-LTO shim as one assembly file,
// normalizes it for older assemblers, and guards it to its platform. On macOS the assembly also
// names the frameworks the shim needs (`.linker_option`), so apps' links pick them up.
//
// The jar carries every platform's file: CI runs nativeAsm on each platform and uploads its
// output, and the release job points KYO_GPUI_NATIVE_DIR at all of them, so packageBin takes the
// files from there instead of building. Only packageBin includes them; this build's own links use
// the archive from cargoBuild.
lazy val nativeAsm = taskKey[Seq[(File, String)]]("Builds this platform's shim as assembly and C sources for the jar's scala-native/")

lazy val nativeSources = taskKey[Seq[(File, String)]]("The shim sources packageBin puts in the jar's scala-native/")

def writeAsm(emitted: File, out: File, platform: HostPlatform, linkerOptions: Seq[String]): Unit = {
  val reader = java.nio.file.Files.newBufferedReader(emitted.toPath)
  val writer = java.nio.file.Files.newBufferedWriter(out.toPath)
  def line(s: String): Unit = { writer.write(s); writer.write('\n') }
  try {
    line(s"/* kyo-gpui's Rust shim (native/) for ${platform.id}, generated by nativeAsm. */")
    line(s"#if ${platform.guard}")
    linkerOptions.foreach(line)
    // `.prefalign` (LLVM 22) is only an alignment hint, and older assemblers reject it.
    Iterator.continually(reader.readLine()).takeWhile(_ != null).filterNot(_.trim.startsWith(".prefalign")).foreach(line)
    line("#endif")
  } finally { reader.close(); writer.close() }
}

root / nativeAsm := Def.uncached {
  val native   = (ThisBuild / baseDirectory).value / "native"
  val log      = streams.value.log
  val platform = HostPlatform.current
  val libs     = native / "target" / "asm" / "native-static-libs.txt"
  val exit = Process(
    Seq("cargo", "rustc", "--lib", "--release", "--target-dir", "target/asm", "--", "--emit", "asm",
      s"--print=native-static-libs=${libs.getAbsolutePath}"),
    native
  ) ! log
  if (exit != 0) sys.error(s"cargo rustc failed with exit code $exit")
  val emitted = ((native / "target" / "asm") ** "kyo_gpui-*.s").get().sortBy(_.lastModified).lastOption
    .getOrElse(sys.error("cargo rustc emitted no kyo_gpui-*.s"))

  val out = (ThisBuild / baseDirectory).value / "target" / "native-asm"
  IO.createDirectory(out)
  val asmName = s"kyo_gpui_${platform.id.replace('-', '_')}.S"
  val asm     = out / asmName

  val produced = platform match {
    case HostPlatform.MacArm64 =>
      // Mach-O autolinking: each `-Wl,-framework,X` and `-lx` rustc reported becomes a load command
      // the linker reads from the object, as Swift and Objective-C modules do.
      val options = HostPlatform.nativeStaticLibs(libs).collect {
        case f if f.startsWith("-Wl,-framework,") => s""".linker_option "-framework", "${f.stripPrefix("-Wl,-framework,")}""""
        case l if l.startsWith("-l")              => s""".linker_option "$l""""
      }
      writeAsm(emitted, asm, platform, options)
      Seq(asm -> s"scala-native/$asmName")

    case HostPlatform.LinuxX64 =>
      writeAsm(emitted, asm, platform, Nil)
      // wayland-backend's C log shim, which the staticlib carries but the assembly doesn't.
      val lock    = IO.read(native / "Cargo.lock")
      val version = """name = "wayland-backend"\nversion = "([^"]+)"""".r.findFirstMatchIn(lock).map(_.group(1))
        .getOrElse(sys.error("wayland-backend not in native/Cargo.lock"))
      val cargoHome = sys.env.get("CARGO_HOME").map(file).getOrElse(file(sys.props("user.home")) / ".cargo")
      val shimSource = ((cargoHome / "registry" / "src") * "*" / s"wayland-backend-$version" / "src" / "sys" / "client_impl" / "log_shim.c")
        .get().headOption.getOrElse(sys.error(s"wayland-backend $version's log_shim.c not in $cargoHome"))
      val shim = out / "kyo_gpui_wayland_log_shim.c"
      IO.write(shim, s"/* From wayland-backend $version (MIT). */\n#if defined(__linux__)\n${IO.read(shimSource)}\n#endif\n")
      Seq(asm -> s"scala-native/$asmName", shim -> "scala-native/kyo_gpui_wayland_log_shim.c")
  }
  log.info(s"nativeAsm: ${asm.length / (1024 * 1024)} MiB of assembly for ${platform.id}")
  produced
}

root / nativeSources := Def.uncached {
  sys.env.get("KYO_GPUI_NATIVE_DIR").filter(_.nonEmpty) match {
    case Some(dir) =>
      val files = (file(dir) ** ("*.S" || "*.c")).get().filter(_.isFile)
      if (files.isEmpty) sys.error(s"KYO_GPUI_NATIVE_DIR=$dir has no .S or .c files")
      streams.value.log.info(s"nativeSources: ${files.map(_.getName).sorted.mkString(", ")}")
      files.map(f => f -> s"scala-native/${f.getName}")
    case None => (root / nativeAsm).value
  }
}

root / Compile / packageBin / mappings ++= {
  val converter = fileConverter.value
  (root / nativeSources).value.map { case (f, path) => converter.toVirtualFile(f.toPath) -> path }
}

// Size-optimized example binaries for typical systems (released with the library), named
// kyo-gpui-example-<name>-<platform> in target/dist. They must use only the system's libraries:
// on Linux the standard dynamic loader and library paths, so build them on a regular distribution
// (CI's Ubuntu, or the ubuntu/Dockerfile image on NixOS, whose own binaries point into
// /nix/store); on macOS only system frameworks and libraries (OpenSSL is linked statically).
def exampleName(id: String): String = s"kyo-gpui-example-$id-${HostPlatform.current.id}"

lazy val examplesDist = taskKey[Seq[File]]("Builds the size-optimized example binaries for typical systems into target/dist")

def checkPortable(binary: File): Unit = HostPlatform.current match {
  case HostPlatform.LinuxX64 =>
    // One byte per char, so a plain string search finds the loader path and any /nix/store path.
    val contents = new String(java.nio.file.Files.readAllBytes(binary.toPath), "ISO-8859-1")
    if (contents.contains("/nix/store/"))
      sys.error(s"$binary refers to /nix/store, so it only runs on this machine; build examplesDist in ubuntu/Dockerfile (DEV.md)")
    if (!contents.contains("/lib64/ld-linux-x86-64.so.2"))
      sys.error(s"$binary doesn't use the standard dynamic loader /lib64/ld-linux-x86-64.so.2")
  case HostPlatform.MacArm64 =>
    val libs = Process(Seq("otool", "-L", binary.getAbsolutePath)).!!.linesIterator.drop(1).map(_.trim.takeWhile(_ != ' ')).toList
    val foreign = libs.filterNot(l => l.startsWith("/usr/lib/") || l.startsWith("/System/"))
    if (foreign.nonEmpty) sys.error(s"$binary needs libraries a stock Mac doesn't have: ${foreign.mkString(", ")}")
}

root / examplesDist := Def.uncached {
  val converter = fileConverter.value
  val linked = Seq(
    "counter" -> converter.toPath((counter / Compile / nativeLinkReleaseFull).value).toFile,
    "workers" -> converter.toPath((workers / Compile / nativeLinkReleaseFull).value).toFile
  )
  val dist = (ThisBuild / baseDirectory).value / "target" / "dist"
  IO.createDirectory(dist)
  linked.map { case (id, binary) =>
    checkPortable(binary)
    val out = dist / exampleName(id)
    IO.copyFile(binary, out)
    out.setExecutable(true, false)
    streams.value.log.info(s"examplesDist: $out (${out.length / (1024 * 1024)} MiB)")
    out
  }
}

lazy val examplesDistDocker = taskKey[Seq[File]]("Runs examplesDist in the ubuntu/Dockerfile image, for hosts like NixOS")

root / examplesDistDocker := Def.uncached {
  val base = (ThisBuild / baseDirectory).value
  val log  = streams.value.log
  def run(cmd: String*): Unit = {
    val exit = Process(cmd, base) ! log
    if (exit != 0) sys.error(s"${cmd.take(2).mkString(" ")} failed with exit code $exit")
  }
  val dist = base / "target" / "dist"
  IO.createDirectory(dist)
  // The container writes here; the host then copies the binaries into target/dist, so they belong
  // to this user whether Docker runs rootful or rootless (which remaps uids).
  val staging = IO.createTemporaryDirectory
  run("docker", "build", "-t", "kyo-gpui-ubuntu", "ubuntu")
  // Builds a copy of the working tree (without build output) so the host's Nix-built files stay
  // out of it; volumes keep sbt's, coursier's and cargo's caches and the build output between runs.
  val inside =
    s"""set -e
       |mkdir -p /work
       |tar -C /src --exclude=./target --exclude=./native/target --exclude=./project/target --exclude=./.bsp \\
       |  --exclude=./it/consumer/target --exclude=./it/consumer/project/target -cf - . | tar -C /work -xf -
       |cd /work
       |./sbta --batch examplesDist
       |cp target/dist/kyo-gpui-example-* /dist/
       |chmod 0755 /dist/kyo-gpui-example-*
       |""".stripMargin
  run(
    "docker", "run", "--rm",
    "-v", s"${base.getAbsolutePath}:/src:ro",
    "-v", s"${staging.getAbsolutePath}:/dist",
    "-v", "kyo-gpui-ubuntu-home:/root",
    "-v", "kyo-gpui-ubuntu-cargo:/opt/cargo/registry",
    "-v", "kyo-gpui-ubuntu-native-target:/work/native/target",
    "-v", "kyo-gpui-ubuntu-target:/work/target",
    "kyo-gpui-ubuntu", "bash", "-c", inside
  )
  Seq("counter", "workers").map { id =>
    val out = dist / exampleName(id)
    IO.copyFile(staging / exampleName(id), out)
    out.setExecutable(true, false)
    out
  }
}
