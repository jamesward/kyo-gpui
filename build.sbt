import scala.scalanative.build.{LTO, Mode, NativeConfig}
import scala.sys.process.Process

// kyo-gpui renders kyo-ui values in GPUI windows; kyo-gpui-kit renders its own views of gpui-component's
// widgets. Each carries its own build of the Rust shim in native/ (kyo-gpui-kit's with the `kit`
// feature), and an app uses one of them. kyo-gpui-runtime is the Scala they share and carries no
// native code. All three are published as com.jamesward:<name>_native0.5_3 by sbt-ci-release,
// versioned from git tags. sbt 2 applies bare settings to every project, so this build has none
// besides ThisBuild's.

ThisBuild / organization := "com.jamesward"
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / scalacOptions ++= Seq(
  "-language:strictEquality",
  "-deprecation",
  "-Werror",
)
ThisBuild / homepage := Some(url("https://github.com/jamesward/kyo-gpui"))
ThisBuild / licenses := Seq("Apache-2.0" -> url("https://www.apache.org/licenses/LICENSE-2.0"))
ThisBuild / scmInfo := Some(
  ScmInfo(url("https://github.com/jamesward/kyo-gpui"), "scm:git:https://github.com/jamesward/kyo-gpui.git")
)
ThisBuild / developers := List(
  Developer("jamesward", "James Ward", "james@jamesward.com", url("https://jamesward.com"))
)
ThisBuild / versionScheme := Some("early-semver")

val kyoVersion = "1.0.0-RC7"

// ---- The Rust shim ----

// Three builds of a library's shim (profiles in native/Cargo.toml): dev for `run` and `nativeLink`,
// dev with GPUI's headless TestApp for tests, and the size-optimized release for `nativeLinkReleaseFull`
// and the JVM jars. Every build of either library shares one cargo target directory, native/target/shim,
// so GPUI's dependencies compile once per profile; only the crates whose features differ compile
// per build. Each build's outputs are copied to native/target/out/<build>/<profile>/, since the next
// build in the shared directory replaces them.
lazy val cargoBuild        = taskKey[File]("Builds this library's Rust GPUI shim (native/) for development")
lazy val cargoBuildTest    = taskKey[File]("Builds this library's Rust GPUI shim with its headless test harness")
lazy val cargoBuildRelease = taskKey[File]("Builds this library's size-optimized Rust GPUI shim")

/** The shared library next to a shim archive that `cargo` built with `sharedLib`. */
def sharedLib(archive: File): File =
  archive.getParentFile / (if (HostPlatform.current == HostPlatform.MacArm64) "libkyo_gpui.dylib" else "libkyo_gpui.so")

def nativeDir = file(".").getAbsoluteFile / "native"

/** The cargo target directory every build of the shim shares. */
val cargoTargetDir = "target/shim"

// `cargo rustc` rather than `cargo build`, so rustc writes the system libraries the staticlib needs
// to native-static-libs.txt; the file stays from the last real build when cargo has nothing to do.
// On macOS those are frameworks, which the link then needs (shimLibs). The same rustc run emits the
// shim as a shared library too, which JVM builds load (sharedLib).
def cargo(log: sbt.Logger, build: String, profile: String, features: Seq[String]): File = CargoLock.synchronized {
  val out   = nativeDir / "target" / "out" / build / profile
  IO.createDirectory(out)
  val libs  = out / "native-static-libs.txt"
  val flags = if (profile == "release") Seq("--release") else Nil
  val feats = if (features.isEmpty) Nil else Seq("--features", features.mkString(","))
  val args  = Seq("cargo", "rustc", "--lib", "--target-dir", cargoTargetDir, "--crate-type", "staticlib,cdylib") ++ flags ++
    feats ++ Seq("--", s"--print=native-static-libs=${libs.getAbsolutePath}")
  val exit = Process(args, nativeDir) ! log
  if (exit != 0) sys.error(s"cargo rustc failed with exit code $exit")
  val built  = nativeDir / cargoTargetDir / profile
  val shared = sharedLib(built / "libkyo_gpui.a")
  // Copies only what changed, so an unchanged build keeps its outputs' modification times (stamped).
  Seq(built / "libkyo_gpui.a", shared).foreach { f =>
    val dest = out / f.getName
    if (!dest.exists || dest.lastModified != f.lastModified || dest.length != f.length) {
      IO.copyFile(f, dest)
      dest.setLastModified(f.lastModified)
    }
  }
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

// Inside `nix develop`, the flake sets KYO_GPUI_RUNTIME_RPATH to the libraries GPUI and libdecor
// load at runtime (Wayland, Vulkan, libdecor, ...). NixOS has no global library path, so the binary
// records them as its RUNPATH and runs outside the dev shell. Elsewhere it stays unset, and the
// binary finds them in the system's library path.
val runtimeRpath = sys.env.get("KYO_GPUI_RUNTIME_RPATH").filter(_.nonEmpty).toSeq.map(p => s"-Wl,-rpath,$p")

// The shim archive, then the libraries it needs (frameworks on macOS; on Linux they're also @links
// in kyo-gpui-runtime), and with `openssl` OpenSSL for kyo-http's and kyo-net's TLS C sources, which
// kyo-ui brings in (Homebrew's on macOS).
def linkShim(config: NativeConfig, shim: File, openssl: Boolean, staticOpenssl: Boolean = false): NativeConfig = {
  val platform = HostPlatform.current
  val ssl      = if (openssl) platform.opensslLinkOptions(staticOpenssl) else Nil
  val ours     = runtimeRpath ++ Seq(shim.getAbsolutePath) ++ shimLibs(shim) ++ ssl
  // Test / nativeConfig inherits Compile's, so drop what an earlier linkShim added first.
  val previous = (platform.opensslLinkOptions(false) ++ platform.opensslLinkOptions(true) ++ runtimeRpath).toSet
  val others = config.linkingOptions.filterNot(o => stampedShim.matches(new File(o).getName) || previous(o) || o.startsWith("-Wl,-framework,"))
  config
    .withMultithreading(true)
    .withLinkingOptions(others ++ ours)
    .withCompileOptions(config.compileOptions.filterNot(platform.opensslCompileOptions.contains) ++
      (if (openssl) platform.opensslCompileOptions else Nil))
}

/** Links a shim into this project: development and tests in Scala Native's debug mode with incremental compilation, the fastest to
  * link; release optimized for size, with dead sections dropped and symbols stripped (on macOS with OpenSSL linked statically, so
  * the binary runs on a Mac without Homebrew).
  */
def linking(
    debug: Def.Initialize[Task[File]],
    test: Def.Initialize[Task[File]],
    release: Def.Initialize[Task[File]],
    openssl: Boolean
): Seq[Setting[?]] = Seq(
  Compile / nativeConfig := Def.uncached(
    linkShim((Compile / nativeConfig).value, debug.value, openssl).withIncrementalCompilation(true)
  ),
  Test / nativeConfig := Def.uncached(
    linkShim((Test / nativeConfig).value, test.value, openssl).withIncrementalCompilation(true)
  ),
  Compile / nativeLinkReleaseFull / nativeConfig := Def.uncached {
    val c = linkShim((Compile / nativeConfig).value, release.value, openssl, staticOpenssl = true)
    c.withMode(Mode.releaseSize)
      .withLTO(LTO.full)
      .withIncrementalCompilation(false)
      .withLinkingOptions(c.linkingOptions ++ HostPlatform.current.releaseLinkOptions)
  },
)

// ---- The shim as assembly, for the published jars ----

// A published jar carries its shim as source, so apps link it with no Rust toolchain or plugin:
// Scala Native compiles the C and assembly it finds under scala-native/ in dependency jars, but
// links no prebuilt archives. nativeAsm emits this platform's fat-LTO shim as one assembly file,
// normalizes it for older assemblers, and guards it to its platform. On macOS the assembly also
// names the frameworks the shim needs (`.linker_option`), so apps' links pick them up.
//
// A jar carries every platform's file: CI runs nativeAsm on each platform and uploads its output,
// and the release job points KYO_GPUI_NATIVE_DIR at all of them, so packageBin takes the files from
// there instead of building. Only packageBin includes them; this build's own links use the archives.
lazy val nativeAsm = taskKey[Seq[(File, String)]]("Builds this platform's shim as assembly and C sources for the jar's scala-native/")

lazy val nativeSources = taskKey[Seq[(File, String)]]("The shim sources packageBin puts in the jar's scala-native/")

def writeAsm(emitted: File, out: File, shim: String, platform: HostPlatform, linkerOptions: Seq[String]): Unit = {
  val reader = java.nio.file.Files.newBufferedReader(emitted.toPath)
  val writer = java.nio.file.Files.newBufferedWriter(out.toPath)
  def line(s: String): Unit = { writer.write(s); writer.write('\n') }
  try {
    line(s"/* The $shim Rust shim (native/) for ${platform.id}, generated by nativeAsm. */")
    line(s"#if ${platform.guard}")
    linkerOptions.foreach(line)
    // `.prefalign` (LLVM 22) is only an alignment hint, and older assemblers reject it.
    Iterator.continually(reader.readLine()).takeWhile(_ != null).filterNot(_.trim.startsWith(".prefalign")).foreach(line)
    line("#endif")
  } finally { reader.close(); writer.close() }
}

def buildAsm(log: sbt.Logger, shim: String, features: Seq[String]): Seq[(File, String)] = {
  val platform  = HostPlatform.current
  // In the shared target directory: only the shim crate itself differs from the release build (it
  // emits assembly), so GPUI's dependencies are the release build's.
  val libsDir = nativeDir / "target" / "out" / shim / "asm"
  IO.createDirectory(libsDir)
  val libs    = libsDir / "native-static-libs.txt"
  val feats   = if (features.isEmpty) Nil else Seq("--features", features.mkString(","))
  val emitted = CargoLock.synchronized {
    val exit = Process(
      Seq("cargo", "rustc", "--lib", "--release", "--target-dir", cargoTargetDir) ++ feats ++
        Seq("--", "--emit", "asm", s"--print=native-static-libs=${libs.getAbsolutePath}"),
      nativeDir
    ) ! log
    if (exit != 0) sys.error(s"cargo rustc failed with exit code $exit")
    // The newest: the other library's assembly may be there too, under another hash.
    ((nativeDir / cargoTargetDir / "release") ** "kyo_gpui-*.s").get().sortBy(_.lastModified).lastOption
      .getOrElse(sys.error("cargo rustc emitted no kyo_gpui-*.s"))
  }

  val out = file(".").getAbsoluteFile / "target" / "native-asm" / shim
  IO.createDirectory(out)
  val asmName = s"${shim}_${platform.id.replace('-', '_')}.S"
  val asm     = out / asmName

  val produced = platform match {
    case HostPlatform.MacArm64 =>
      // Mach-O autolinking: each `-Wl,-framework,X` and `-lx` rustc reported becomes a load command
      // the linker reads from the object, as Swift and Objective-C modules do.
      val options = HostPlatform.nativeStaticLibs(libs).collect {
        case f if f.startsWith("-Wl,-framework,") => s""".linker_option "-framework", "${f.stripPrefix("-Wl,-framework,")}""""
        case l if l.startsWith("-l")              => s""".linker_option "$l""""
      }
      writeAsm(emitted, asm, shim, platform, options)
      Seq(asm -> s"scala-native/$asmName")

    case HostPlatform.LinuxX64 =>
      writeAsm(emitted, asm, shim, platform, Nil)
      // wayland-backend's C log shim, which the staticlib carries but the assembly doesn't.
      val lock    = IO.read(nativeDir / "Cargo.lock")
      val version = """name = "wayland-backend"\nversion = "([^"]+)"""".r.findFirstMatchIn(lock).map(_.group(1))
        .getOrElse(sys.error("wayland-backend not in native/Cargo.lock"))
      val cargoHome = sys.env.get("CARGO_HOME").map(file).getOrElse(file(sys.props("user.home")) / ".cargo")
      val logShim = ((cargoHome / "registry" / "src") * "*" / s"wayland-backend-$version" / "src" / "sys" / "client_impl" / "log_shim.c")
        .get().headOption.getOrElse(sys.error(s"wayland-backend $version's log_shim.c not in $cargoHome"))
      val c = out / s"${shim}_wayland_log_shim.c"
      IO.write(c, s"/* From wayland-backend $version (MIT). */\n#if defined(__linux__)\n${IO.read(logShim)}\n#endif\n")
      Seq(asm -> s"scala-native/$asmName", c -> s"scala-native/${c.getName}")
  }
  log.info(s"nativeAsm: ${asm.length / (1024 * 1024)} MiB of $shim assembly for ${platform.id}")
  produced
}

// With KYO_GPUI_NATIVE_DIR set (the release job, which has no Rust build dependencies) the jar takes
// each platform's files from <dir>/<shim>/. A conditional task, because sbt runs every `.value` in a
// plain task body whichever branch is taken, and nativeAsm must not run then.
val prebuiltNativeDir = sys.env.get("KYO_GPUI_NATIVE_DIR").filter(_.nonEmpty).map(file)

/** The settings of a library that carries a shim: `shim` names its build (kyo_gpui or kyo_gpui_kit), with Cargo `features`. */
// Each build also emits a shared library in the same rustc run, for the JVM builds (jvmSettings).
def shimSettings(shim: String, features: Seq[String], openssl: Boolean): Seq[Setting[?]] = Seq(
  cargoBuild        := Def.uncached(cargo(streams.value.log, shim, "debug", features)),
  cargoBuildTest    := Def.uncached(cargo(streams.value.log, s"$shim-test-support", "debug", features :+ "test-support")),
  cargoBuildRelease := Def.uncached(cargo(streams.value.log, shim, "release", features)),
  nativeAsm         := Def.uncached(buildAsm(streams.value.log, shim, features)),
  nativeSources := Def.uncached(Def.taskIf {
    if (prebuiltNativeDir.isDefined) {
      val dir   = prebuiltNativeDir.get / shim
      val files = (dir ** ("*.S" || "*.c")).get().filter(_.isFile)
      if (files.isEmpty) sys.error(s"$dir has no .S or .c files")
      files.map(f => f -> s"scala-native/${f.getName}")
    } else nativeAsm.value
  }.value),
  Compile / packageBin / mappings ++= {
    val converter = fileConverter.value
    val sources   = nativeSources.value.map { case (f, path) => converter.toVirtualFile(f.toPath) -> path }
    sources :+ (converter.toVirtualFile(licensesFile.toPath) -> "META-INF/THIRD_PARTY_LICENSES.md")
  },
) ++ linking(cargoBuild, cargoBuildTest, cargoBuildRelease, openssl)

// ---- Third-party licenses ----

// The licenses of the Rust crates in the shims (kyo-gpui-kit's is a superset of kyo-gpui's) and of
// the Lucide icons gpui-kit-assets bundles. The file is committed; regenerate it after changing
// native/Cargo.lock. Each jar carries it as META-INF/THIRD_PARTY_LICENSES.md, and releases attach it.
lazy val thirdPartyLicenses = taskKey[File]("Regenerates THIRD_PARTY_LICENSES.md with cargo-about")

val licensesFile = file("THIRD_PARTY_LICENSES.md").getAbsoluteFile

def cargoRegistrySource(crate: String): File = {
  val cargoHome = sys.env.get("CARGO_HOME").map(file).getOrElse(file(sys.props("user.home")) / ".cargo")
  ((cargoHome / "registry" / "src") * "*" / crate).get().headOption
    .getOrElse(sys.error(s"$crate is not in $cargoHome/registry/src; build the kit shim first"))
}

// ---- Projects ----

val testDependencies = Seq(
  "io.getkyo" %% "kyo-test-api"    % kyoVersion % Test,
  "io.getkyo" %% "kyo-test-runner" % kyoVersion % Test,
)

def native(id: String, dir: String): Project =
  Project(id, file(dir))
    .enablePlugins(ScalaNativePlugin)
    .settings(
      testFrameworks += new TestFramework("kyo.test.runner.NativeFramework"),
      Compile / unmanagedSourceDirectories += baseDirectory.value / "src" / "main" / "scala-native",
      Test / unmanagedSourceDirectories    += baseDirectory.value / "src" / "test" / "scala-native",
      libraryDependencies ++= testDependencies,
      // sbt 2 puts packaged jars on classpaths by default. The published jars carry their shims as
      // assembly (nativeAsm), and this build links the shim archives, so classpaths use class directories.
      exportJars := false,
    )

lazy val root = (project in file("."))
  .aggregate(runtime, gpui, kit, runtimeJvm, gpuiJvm, kitJvm)
  .settings(
    thirdPartyLicenses := Def.uncached {
      val out  = licensesFile
      val exit = Process(Seq("cargo", "about", "generate", "--features", "kit", "-o", out.getAbsolutePath, "about.hbs"), nativeDir) ! streams.value.log
      if (exit != 0) sys.error(s"cargo about failed with exit code $exit; it runs inside `nix develop`")
      val lock    = IO.read(nativeDir / "Cargo.lock")
      val version = """name = "gpui-kit-assets"\nversion = "([^"]+)"""".r.findFirstMatchIn(lock).map(_.group(1))
        .getOrElse(sys.error("gpui-kit-assets not in native/Cargo.lock"))
      val lucide = IO.read(cargoRegistrySource(s"gpui-kit-assets-$version") / "LICENSE-LUCIDE")
      IO.append(out, s"## Lucide icons (ISC), in gpui-kit-assets $version\n\n```\n${lucide.trim}\n```\n")
      out
    },
    name           := "kyo-gpui-build",
    publish / skip := true,
    skillsJarsOutputDir := Some(file(".kiro/skills")),
    libraryDependencies += "com.jamesward" % "skills" % "0.0.33" % Skills,
  )

// The Scala both libraries share: the shim's bindings and Linux link libraries, event dispatch, the
// reactive regions, the event loop, and (in its tests, which theirs depend on) the headless harness.
lazy val runtime = native("runtime", "runtime")
  .settings(
    name := "kyo-gpui-runtime",
    libraryDependencies += "io.getkyo" %% "kyo-core" % kyoVersion,
    // Its test sources are the harness the libraries' tests use, with no tests of their own. Running
    // nothing here skips Scala Native's link of an empty test binary.
    Test / executeTests := Def.uncached(Tests.Output(sbt.protocol.testing.TestResult.Passed, Map.empty, Iterable.empty)),
  )

lazy val gpui = native("gpui", "gpui")
  .dependsOn(runtime % "compile->compile;test->test")
  .settings(
    name := "kyo-gpui",
    libraryDependencies += "io.getkyo" %% "kyo-ui" % kyoVersion,
  )
  .settings(shimSettings("kyo_gpui", Nil, openssl = true))

lazy val kit = native("kit", "kit")
  .dependsOn(runtime % "compile->compile;test->test")
  .settings(name := "kyo-gpui-kit")
  .settings(shimSettings("kyo_gpui_kit", Seq("kit"), openssl = false))

// ---- JVM builds, for development ----

// Each library also builds for the JVM, from the same sources plus src/*/scala-jvm, with the shim as a
// shared library loaded through the foreign function API (runtime's scala-jvm/Ffi.scala). Scala Native
// stays what apps ship; the JVM builds make the edit-run loop and tests fast. Their jars
// (<name>_3) carry this platform's release-built shared library, which NativeLibrary loads; this
// build's own tests and runs point -Dkyo.gpui.library at the dev builds instead.
// Their base directories hold nothing, so they live under target/.
lazy val nativeShared  = taskKey[File]("Builds this platform's release shim as a shared library, with its SHA-256, into target/native-asm/<shim>/shared/<platform>/")
lazy val shimResources = taskKey[Seq[(File, String)]]("Every platform's shared library and SHA-256 the JVM jar carries")

def jvmJavaOptions: Seq[String] =
  Seq("--enable-native-access=ALL-UNNAMED") ++ (if (HostPlatform.current == HostPlatform.MacArm64) Seq("-XstartOnFirstThread") else Nil)

def jvm(id: String, lib: Project): Project = {
  val src = lib.base.getAbsoluteFile / "src"
  Project(id, file(s"target/jvm-projects/$id"))
    .settings(
      testFrameworks += new TestFramework("kyo.test.runner.SbtFramework"),
      libraryDependencies ++= testDependencies,
      Compile / unmanagedSourceDirectories   := Seq(src / "main" / "scala", src / "main" / "scala-jvm"),
      Test / unmanagedSourceDirectories      := Seq(src / "test" / "scala", src / "test" / "scala-jvm"),
      Compile / unmanagedResourceDirectories := Seq(src / "main" / "resources"),
      Test / unmanagedResourceDirectories    := Seq(src / "test" / "resources"),
      fork := true,
      javaOptions ++= jvmJavaOptions,
      // As in the native projects: class directories on classpaths, so tests don't package the jar (and its release shim).
      exportJars := false,
    )
}

/** A JVM library whose tests load `shim`'s test-support build, and whose jar carries `shim`'s release builds: this platform's, or
  * with KYO_GPUI_NATIVE_DIR (the release job) every platform's from `<dir>/<shim>/shared/`, as CI's nativeShared wrote them.
  */
def jvmShimSettings(lib: Project, shim: String): Seq[Setting[?]] = Seq(
  Test / javaOptions += s"-Dkyo.gpui.library=${sharedLib((lib / cargoBuildTest).value).getAbsolutePath}",
  nativeShared := Def.uncached {
    val so  = sharedLib((lib / cargoBuildRelease).value)
    val out = file(".").getAbsoluteFile / "target" / "native-asm" / shim / "shared" / HostPlatform.current.id
    IO.createDirectory(out)
    val copy = out / so.getName
    IO.copyFile(so, copy)
    val sha = java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(copy.toPath)).map("%02x".format(_)).mkString
    IO.write(out / s"${so.getName}.sha256", sha + "\n")
    out
  },
  shimResources := Def.uncached(Def.taskIf {
    if (prebuiltNativeDir.isDefined) {
      val dir   = prebuiltNativeDir.get / shim / "shared"
      val files = (dir * "*" * "libkyo_gpui.*").get().filter(_.isFile)
      if (files.isEmpty) sys.error(s"$dir has no shared libraries")
      files.map(f => f -> s"kyo-gpui-native/${f.getParentFile.getName}/${f.getName}")
    } else {
      val out = nativeShared.value
      out.listFiles().toSeq.map(f => f -> s"kyo-gpui-native/${out.getName}/${f.getName}")
    }
  }.value),
  Compile / packageBin / mappings ++= {
    val converter = fileConverter.value
    val shim      = shimResources.value.map { case (f, path) => converter.toVirtualFile(f.toPath) -> path }
    shim :+ (converter.toVirtualFile(licensesFile.toPath) -> "META-INF/THIRD_PARTY_LICENSES.md")
  },
)

lazy val runtimeJvm = jvm("runtimeJvm", runtime)
  .settings(
    name := "kyo-gpui-runtime",
    libraryDependencies += "io.getkyo" %% "kyo-core" % kyoVersion,
    // As runtime: no tests of its own.
    Test / executeTests := Def.uncached(Tests.Output(sbt.protocol.testing.TestResult.Passed, Map.empty, Iterable.empty)),
  )

lazy val gpuiJvm = jvm("gpuiJvm", gpui)
  .dependsOn(runtimeJvm % "compile->compile;test->test")
  .settings(
    name := "kyo-gpui",
    libraryDependencies += "io.getkyo" %% "kyo-ui" % kyoVersion,
  )
  .settings(jvmShimSettings(gpui, "kyo_gpui"))

lazy val kitJvm = jvm("kitJvm", kit)
  .dependsOn(runtimeJvm % "compile->compile;test->test")
  .settings(name := "kyo-gpui-kit")
  .settings(jvmShimSettings(kit, "kyo_gpui_kit"))

// Runnable examples, one project each so each links its own binary (`./sbta counter/run`). Their
// sources live in the library's src/test/scala/examples, so its tests use them too. Their base
// directories hold nothing, so they live under target/.
def example(id: String, lib: Project, mainClassName: String, openssl: Boolean): Project =
  Project(id, file(s"target/examples/$id"))
    .enablePlugins(ScalaNativePlugin)
    .dependsOn(lib)
    .settings(
      name                  := s"example-$id",
      publish / skip        := true,
      exportJars            := false,
      Compile / scalaSource := lib.base.getAbsoluteFile / "src" / "test" / "scala" / "examples",
      // A cached task in sbt 2, whose cache key leaves out values captured from this method's parameters.
      Compile / mainClass   := Def.uncached(Some(mainClassName)),
    )
    .settings(linking(lib / cargoBuild, lib / cargoBuildTest, lib / cargoBuildRelease, openssl))

lazy val counter = example("counter", gpui, "examples.Counter", openssl = true)
lazy val workers = example("workers", gpui, "examples.Workers", openssl = true)
lazy val kitchenSink = example("kitchenSink", kit, "examples.kit.KitchenSink", openssl = false)

/** The released name of each example: kyo-gpui-example-<id>-<platform> or kyo-gpui-kit-example-<id>-<platform>. */
val exampleNames: Seq[(String, String)] = Seq(
  "counter" -> "kyo-gpui-example-counter",
  "workers" -> "kyo-gpui-example-workers",
  "kitchenSink" -> "kyo-gpui-kit-example-kitchen-sink",
).map { case (id, name) => id -> s"$name-${HostPlatform.current.id}" }

def exampleName(id: String): String = exampleNames.toMap.apply(id)

// End-to-end tests and recordings: the linked examples in a private headless GNOME Shell on Wayland
// (see e2e/src/main/scala/kyo/gpui/e2e/GnomeSession.scala). Opt in with `./sbta e2e/test`; the root's
// `test` doesn't run them.
lazy val e2e = native("e2e", "e2e")
  .settings(
    name           := "kyo-gpui-e2e",
    publish / skip := true,
    libraryDependencies += "io.getkyo" %% "kyo-system" % kyoVersion,
    Compile / mainClass := Some("kyo.gpui.e2e.RecordWorkers"),
    // The examples under test: by default this build's development links; with KYO_GPUI_EXAMPLES set
    // to a directory, the binaries examplesDist put there (CI tests the ones it releases).
    Test / envVars := Def.taskDyn {
      def vars(paths: Map[String, String]) = paths.map { case (id, p) => s"KYO_GPUI_${id.toUpperCase}" -> p }
      sys.env.get("KYO_GPUI_EXAMPLES").filter(_.nonEmpty) match {
        case Some(dir) =>
          Def.task(vars(exampleNames.map { case (id, name) => id -> (file(dir) / name).getAbsolutePath }.toMap))
        case None =>
          Def.task {
            val c = fileConverter.value
            vars(Map(
              "counter" -> c.toPath((counter / Compile / nativeLink).value).toString,
              "workers" -> c.toPath((workers / Compile / nativeLink).value).toString,
              "kitchenSink" -> c.toPath((kitchenSink / Compile / nativeLink).value).toString,
            ))
          }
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

// ---- Example binaries for typical systems ----

// Size-optimized example binaries (released with the libraries), in target/dist. They must use only
// the system's libraries: on Linux the standard dynamic loader and library paths, so build them on a
// regular distribution (CI's Ubuntu, or the ubuntu/Dockerfile image on NixOS, whose own binaries
// point into /nix/store); on macOS only system frameworks and libraries (OpenSSL is linked statically).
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
    "workers" -> converter.toPath((workers / Compile / nativeLinkReleaseFull).value).toFile,
    "kitchenSink" -> converter.toPath((kitchenSink / Compile / nativeLinkReleaseFull).value).toFile,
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
       |  --exclude='./it/*/target' --exclude='./it/*/project/target' -cf - . | tar -C /work -xf -
       |cd /work
       |./sbta --batch examplesDist
       |cp target/dist/kyo-gpui-* /dist/
       |chmod 0755 /dist/kyo-gpui-*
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
  exampleNames.map { case (_, name) =>
    val out = dist / name
    IO.copyFile(staging / name, out)
    out.setExecutable(true, false)
    out
  }
}
