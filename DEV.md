# Developing kyo-gpui

How to build, test and release kyo-gpui and kyo-gpui-kit. For using them, see the [README](README.md).

## How it works

```
kyo-ui UI value ──► GpuiBackend (gpui/) ─┐
                                         ├─ kyo-gpui-runtime ──kg_* C ABI──► Rust shim (native/) ──► GPUI
kit View value  ──► KitBackend (kit/) ───┘          ▲                               │
                                                    └──────── event callbacks ──────┘
```

The build has three published modules, all `com.jamesward:<name>_native0.5_3`:

| Module | Artifact | Depends on | Carries |
|---|---|---|---|
| `runtime/` | kyo-gpui-runtime | kyo-core | no native code |
| `gpui/` | kyo-gpui | runtime, kyo-ui | the shim, built without features |
| `kit/` | kyo-gpui-kit | runtime | the shim, built with the `kit` feature |

An app uses kyo-gpui or kyo-gpui-kit, never both: each jar carries its own build of the same shim crate, so the two would define the same `kg_*` symbols.

- **The Rust shim** ([`native/src/lib.rs`](native/src/lib.rs)) keeps a retained node tree (kind, text, style, children, listeners) behind a small C ABI. GPUI owns the process's main thread; each frame it rebuilds its element tree from the retained tree. The `kit` feature ([`native/src/kit.rs`](native/src/kit.rs)) adds gpui-component's widgets as widget nodes (`kg_widget_*`) and wraps the window in gpui-component's `Root`.
- **kyo-gpui-runtime** ([`runtime/`](runtime/src/main/scala/kyo/gpui/runtime)) has what both backends share: the bindings (`Ffi`), the Linux link libraries, event dispatch (`Events`), the reactive regions (`Regions`: each signal becomes a container whose fiber renders the new value into a detached node and swaps it in, then asks GPUI to redraw), and the event loop (`EventLoop`). Its test sources hold the headless harness both libraries' tests use. Its API is `private[gpui]`.
- **The backends** walk the view once: [`GpuiBackend`](gpui/src/main/scala/kyo/gpui/internal/GpuiBackend.scala) lowers kyo-ui elements and styles onto `div` nodes; [`KitBackend`](kit/src/main/scala/kyo/gpui/kit/internal/KitBackend.scala) lays out stacks and creates widget nodes.
- **Inputs** ([`Inputs`](kit/src/main/scala/kyo/gpui/kit/internal/Inputs.scala)): an input's GPUI state lives in the shim under a key (`kg_widget_set_key`) that Scala derives from the input's `SignalRef`, so a region that rebuilds the input bound to the same ref keeps its text, caret and focus. Edits come back through a second C callback, which sets the ref on the GPUI thread so they apply in order; the input skips pushing back the text it just reported, so the caret never jumps.
- **Events** come back through one C callback on the main thread, which only starts a fiber for the handler.
- **GNOME decorations** come from a patched copy of GPUI's Linux platform crate ([`native/vendor`](native/vendor/README.md)), which draws them with libdecor.
- **The published jars** carry their shim as source: Scala Native compiles the C and assembly it finds under `scala-native/` in dependency jars but links no prebuilt archives. `nativeAsm` emits each library's fat-LTO shim for the platform as one assembly file, normalized for older assemblers and guarded to its platform (`kyo_gpui_linux_x86_64.S`, `kyo_gpui_kit_macos_arm64.S`, ...), into `target/native-asm/<shim>/`, plus wayland-backend's small C log shim on Linux. Each jar carries every platform's files. Only the packaged jars include them; this build links the shim archives.
- **System libraries reach apps' links** without flags: on Linux as `@link`s on kyo-gpui-runtime's `LinuxLinks` (and OpenSSL's on kyo-gpui's `LinuxOpensslLinks`), which only Linux links reach (`LinktimeInfo.isLinux`); on macOS as `.linker_option` directives in the assembly, which ld64 reads like Swift's and Objective-C's autolinking. Both lists come from rustc (`--print native-static-libs`), which the build also uses to link the archive. On macOS, OpenSSL for kyo-http's TLS code is the app's to link, as for any kyo-http app there; release binaries link Homebrew's statically.

## Building

On Linux, the [Nix](https://nixos.org/) flake's dev shell has everything: JDK 25, the latest stable Rust, clang, GPUI's Linux libraries, libdecor, GNOME Shell for the e2e tests, ffmpeg for the GIF, gpg and Pkl for releases.

```bash
nix develop
./sbta counter/run          # or workers/run, kitchenSink/run
```

On macOS you need Xcode (GPUI compiles Metal shaders), a JDK 25, the latest stable Rust, and Homebrew's OpenSSL (`brew install openssl@3`). The GNOME e2e tests cancel there; a smoke test starts each example instead.

`nativeLink`, `run` and `test` run `cargo rustc` on the shim first, so Rust changes are picked up automatically. Every build of either library's shim (dev, test-support and release) shares one cargo target directory, `native/target/shim`, so GPUI's dependencies compile once per profile and only the crates whose features differ compile per build. sbt runs the builds one at a time and copies each one's outputs to `native/target/out/<build>/<profile>/`. Each rustc run emits the static library for Scala Native and a shared library for the JVM. Binaries linked in the dev shell record its library paths as their RUNPATH, so on NixOS they also run outside it. The sbt server keeps the environment it started with, so run `./sbta shutdown` after changing `flake.nix`.

| Build | Command | `examples.Workers` |
|---|---|---|
| Development (fast to link) | `./sbta workers/nativeLink` | ~350 MB |
| Release (size-optimized, full LTO) | `./sbta workers/nativeLinkReleaseFull` | 85 MB, 15 MB compressed |

### Example binaries for typical Linux systems

`./sbta examplesDist` links size-optimized `kyo-gpui-example-<name>-<platform>` and `kyo-gpui-kit-example-<name>-<platform>` binaries into `target/dist`, the binaries each release attaches. They must use only the system's libraries, and the task checks: on Linux the standard dynamic loader and no `/nix/store` paths, so build them on a regular distribution; on macOS only `/usr/lib` and `/System` libraries (`otool -L`). CI runs on a stock Ubuntu 24.04, installing [`ubuntu/packages.txt`](ubuntu/packages.txt). On NixOS, `./sbta examplesDistDocker` runs `examplesDist` in [`ubuntu/Dockerfile`](ubuntu/Dockerfile), an Ubuntu 24.04 image with the same packages, JDK and Rust, and copies the binaries into `target/dist`. Docker volumes keep its caches between runs.

To run those Ubuntu binaries on NixOS itself, [nix-ld](https://github.com/nix-community/nix-ld) has to provide the libraries they link and load, for example:

```nix
programs.nix-ld.enable = true;
programs.nix-ld.libraries = with pkgs; [
  libxkbcommon libxcb freetype fontconfig openssl wayland vulkan-loader libGL libdecor
];
```

## Testing

- **Headless** (`./sbta test`, every library's tests): GPUI's `TestApp` runs on a fake platform with no display or GPU. kyo-gpui-runtime's [`Headless`](runtime/src/test/scala/kyo/gpui/runtime/Headless.scala) mounts a tree, clicks, hovers or types into nodes by their laid-out bounds, and returns a `Snapshot` of the node tree with each node's bounds. kyo-gpui's [`Headless.withUI`](gpui/src/test/scala/kyo/gpui/Headless.scala) and kyo-gpui-kit's [`KitHeadless.withView`](kit/src/test/scala/kyo/gpui/kit/KitHeadless.scala) mount their views with it:

  ```scala
  Headless.withUI(400, 300)(div(button("+").onClick(n.incrementAndGet))) { w =>
      for
          s <- w.await(_.clickable("+").nonEmpty)
          _ <- w.click(s.clickable("+").get)
      yield ()
  }
  ```

- **End to end** (`./sbta e2e/test`): the examples run as native Wayland clients of a private, headless GNOME Shell with its own D-Bus session and Wayland socket, so it neither needs nor touches your desktop ([`GnomeSession`](e2e/src/main/scala/kyo/gpui/e2e/GnomeSession.scala), with kyo-system's `Command` for processes). The tests check GNOME's header bar and its close button on the counter, that Start fills the Workers progress bars, and that typing into the kitchen sink's name input on its Basics tab (on a virtual keyboard) shows its greeting. They use this build's development links, or with `KYO_GPUI_EXAMPLES=target/dist` the `examplesDist` binaries, as CI does. Each failure names the session directory with its screenshots and logs. [`WorkersLayout`](e2e/src/main/scala/kyo/gpui/e2e/WorkersLayout.scala) and [`KitchenSinkLayout`](e2e/src/main/scala/kyo/gpui/e2e/KitchenSinkLayout.scala) hold the positions they click and sample; update them when those examples' layouts change.
- **The README's GIF** (`./sbta workersGif`): records the Workers example in the same private GNOME Shell and writes `assets/workers.gif`. Re-record it when the example or the window chrome changes.
- **Using the published jars** (CI's release path does this): `it/hello-gpui` (a kyo-gpui app) and `it/hello-gpui-kit` (a kyo-gpui-kit app) are separate builds with no Rust step, each like one user's project, on a published version (`KYO_GPUI_VERSION`, default the latest release). Each has a JVM root project (`jvm`) and a Scala Native one (`native`) on the same sources; see [JVM builds](#jvm-builds-for-development). CI publishes this build locally as `0.0.0-ci-SNAPSHOT`, then links both `native` projects and compiles both roots against it.

## JVM builds, for development

Each library also builds for the JVM (`runtimeJvm`, `gpuiJvm`, `kitJvm`, published as `<name>_3`), from the same sources plus `src/*/scala-jvm`. Scala Native stays what apps ship; the JVM builds make the edit-run loop and tests fast. The only platform-specific code is the shim's bindings: `FfiApi` in `runtime/src/main/scala` is implemented by `scala-native/Ffi.scala` (`@extern`, linked into the app) and `scala-jvm/Ffi.scala` (the shim as a shared library, called through Java's foreign function API, with upcall stubs for its callbacks); the test harness's `TestFfiApi` likewise.

- **The shared library:** every cargo build also emits `libkyo_gpui.so` (`.dylib` on macOS) in the same rustc run, and this build's JVM tests load the test-support one with `-Dkyo.gpui.library=<file>`. `nativeShared` copies the release one into `target/native-asm/<shim>/shared/<platform>/` with its SHA-256; each JVM jar carries every platform's under `kyo-gpui-native/<platform>/`, and `NativeLibrary` copies it to `~/.cache/kyo-gpui/<sha256>/` (`~/Library/Caches` on macOS) and loads it from there.
- **JVM options:** `--enable-native-access=ALL-UNNAMED`, and on macOS `-XstartOnFirstThread`, since AppKit only runs on the process's first thread.
- **Tests:** `./sbta test` runs every library's tests on both platforms; `./sbta gpuiJvm/test` (or `kitJvm/test`) runs one library's on the JVM only, in seconds once compiled.
- **Apps:** a flat `build.sbt` whose bare settings (name, Scala version, `%%` dependencies) apply to two projects on the same sources: the root, `jvm`, and `native`, which enables `ScalaNativePlugin` and points `sourceDirectory` at the root's. `%%` resolves each project's dependencies for its platform, so `"com.jamesward" %% "kyo-gpui"` is `kyo-gpui_3` at the root. The root is the default project, so plain `run`, `test` and `~runReload` run on the JVM, and `native/nativeLink` builds what ships. The root needs `fork := true`, the JVM options above, and kyo-test's `kyo.test.runner.SbtFramework` (`native`'s is `NativeFramework`); `native` disables sbt-reload, which only restarts JVM apps. With [sbt-reload](https://github.com/jamesward/sbt-reload), `~runReload` restarts the app on each change: about 6 s from an edit to the new window, against 22–44 s for a Scala Native relink. sbt 2's [project matrix](https://www.scala-sbt.org/2.x/docs/en/concepts/cross-building.html) does the same with generated names (`hello`, `helloNative`) and per-platform source directories, if an app needs platform-specific code.

In `it/hello-gpui` or `it/hello-gpui-kit`:

```bash
cd it/hello-gpui
KYO_GPUI_VERSION=<version> ../../sbta ~runReload          # on the JVM, restarting on each change
KYO_GPUI_VERSION=<version> ../../sbta test                 # tests on the JVM
KYO_GPUI_VERSION=<version> ../../sbta native/nativeLink    # on Scala Native, what ships
```

`KYO_GPUI_VERSION` defaults to the latest release on Maven Central. To try this repo's changes, `./sbta publishLocal` here and use the version it prints (`show gpui/version`). sbt 2's server keeps its environment, so run `../../sbta shutdown` there after changing the variable.

## Third-party licenses

[`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) lists the licenses of the Rust crates in the shims and of the Lucide icons gpui-kit-assets bundles. Each jar carries it as `META-INF/THIRD_PARTY_LICENSES.md`, and releases attach it. It is committed: after changing `native/Cargo.lock`, run `./sbta thirdPartyLicenses` in the dev shell, which runs [cargo-about](https://github.com/EmbarkStudios/cargo-about) over kyo-gpui-kit's crates (a superset of kyo-gpui's) for Linux and macOS. `native/about.toml` lists the accepted licenses, so a crate under any other license fails the task, and `native/about.hbs` is the template.

## sbt 2 caching in this build

sbt 2 caches tasks by their inputs, and a value a task captures from a method's parameter isn't one. A task set in a helper that several projects call (`example`, `shimSettings`, `jvm`) therefore needs `Def.uncached`, or every project gets the first value computed. `Compile / mainClass` and `unmanagedJars` are such tasks. Bare settings in `build.sbt` apply to every project, so the build has none besides `ThisBuild`'s.

## CI and releasing

[`ci.pkl`](.github/workflows/ci.pkl) has one job per platform (Linux x86_64 on `ubuntu-24.04`, macOS arm64 on `macos-15`), on stock runners without Nix. Its matrix fails fast, so a failure on one platform cancels the other. It has two paths:

- **Quick** (pushes to `main` and pull requests): the headless tests, and the e2e tests against the development links.
- **Release** (`release: true` from the release workflow, weekly on Mondays, and on demand with `gh workflow run ci.yaml`): the headless tests, `examplesDist`, the e2e tests against those binaries, `nativeAsm` and `nativeShared`, `publishLocal`, and building `it/hello-gpui` and `it/hello-gpui-kit` against those jars. It then uploads its shim sources (`native-<platform>`) and example binaries (`examples-<platform>`) as artifacts. Run it on demand before tagging after changes that only the release build exercises: link options, LTO, packaging, the macOS OpenSSL link, the portability checks.

[`release.pkl`](.github/workflows/release.pkl) runs on a `v<major>.<minor>.<patch>` tag. It calls `ci.yaml` with `release: true`, so the release builds and tests exactly what CI's release path does, and only when every platform passes does its publish job run: it downloads the artifacts, points `KYO_GPUI_NATIVE_DIR` at the shim sources so `packageBin` puts every platform's into each jar without building (the publish job has no Rust toolchain or system libraries), publishes kyo-gpui-runtime, kyo-gpui and kyo-gpui-kit to Maven Central with sbt-ci-release (versioned from the tag), and attaches every platform's example binaries to a GitHub release.

The workflows are plain Pkl modules rendered to YAML (pklgha's `Job` has no `strategy` for a matrix, and no `uses` to call a workflow). Regenerate the YAML after changing them:

```bash
cd .github/workflows
pkl eval -f yaml -o ci.yaml ci.pkl
pkl eval -f yaml -o release.yaml release.pkl
```

The release workflow needs the `PGP_SECRET`, `PGP_PASSPHRASE`, `SONATYPE_USERNAME` and `SONATYPE_PASSWORD` secrets.
