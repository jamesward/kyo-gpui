# Developing kyo-gpui

How to build, test and release kyo-gpui itself. For using the library, see the [README](README.md).

## How it works

```
kyo-ui UI value ──► GpuiBackend (Scala) ──kg_* C ABI──► Rust shim (native/) ──► GPUI
                       ▲                                        │
                       └──────────── event callback ────────────┘
```

- **The Rust shim** ([`native/src/lib.rs`](native/src/lib.rs)) keeps a retained node tree (kind, text, style, children, listeners) behind a small C ABI. GPUI owns the process's main thread; each frame it rebuilds its element tree from the retained tree.
- **The Scala backend** ([`GpuiBackend`](src/main/scala/kyo/gpui/internal/GpuiBackend.scala)) walks the `UI` value once. Each element becomes a node; each signal becomes a region whose fiber renders the new value into a detached node and swaps it in, then asks GPUI to redraw.
- **Events** come back through one C callback on the main thread, which only starts a fiber for the handler.
- **GNOME decorations** come from a patched copy of GPUI's Linux platform crate ([`native/vendor`](native/vendor/README.md)), which draws them with libdecor.
- **The published jar** carries the shim as source: Scala Native compiles the C and assembly it finds under `scala-native/` in dependency jars but links no prebuilt archives. `nativeAsm` emits the platform's fat-LTO shim as one assembly file, normalized for older assemblers and guarded to its platform (`kyo_gpui_linux_x86_64.S`, `kyo_gpui_macos_arm64.S`), plus wayland-backend's small C log shim on Linux. The jar carries every platform's files. Only the packaged jar includes them; this build links the shim archive.
- **System libraries reach apps' links** without flags: on Linux as `@link`s on `LinuxLinks`, which only Linux links reach (`LinktimeInfo.isLinux`); on macOS as `.linker_option` directives in the assembly, which ld64 reads like Swift's and Objective-C's autolinking. Both lists come from rustc (`--print native-static-libs`), which the build also uses to link the archive. On macOS, OpenSSL for kyo-http's TLS code is the app's to link, as for any kyo-http app there; release binaries link Homebrew's statically.

## Building

On Linux, the [Nix](https://nixos.org/) flake's dev shell has everything: JDK 25, the latest stable Rust, clang, GPUI's Linux libraries, libdecor, GNOME Shell for the e2e tests, ffmpeg for the GIF, gpg and Pkl for releases.

```bash
nix develop
./sbta counter/run          # or workers/run
```

On macOS you need Xcode (GPUI compiles Metal shaders), a JDK 25, the latest stable Rust, and Homebrew's OpenSSL (`brew install openssl@3`). The GNOME e2e tests cancel there; a smoke test starts each example instead.

`nativeLink`, `run` and `test` run `cargo rustc` on the shim first, so Rust changes are picked up automatically. Binaries linked in the dev shell record its library paths as their RUNPATH, so on NixOS they also run outside it. The sbt server keeps the environment it started with, so run `./sbta shutdown` after changing `flake.nix`.

| Build | Command | `examples.Workers` |
|---|---|---|
| Development (fast to link) | `./sbta workers/nativeLink` | ~350 MB |
| Release (size-optimized, full LTO) | `./sbta workers/nativeLinkReleaseFull` | 85 MB, 15 MB compressed |

### Example binaries for typical Linux systems

`./sbta examplesDist` links size-optimized `kyo-gpui-example-<name>-<platform>` binaries into `target/dist`, the binaries each release attaches. They must use only the system's libraries, and the task checks: on Linux the standard dynamic loader and no `/nix/store` paths, so build them on a regular distribution; on macOS only `/usr/lib` and `/System` libraries (`otool -L`). CI runs on a stock Ubuntu 24.04, installing [`ubuntu/packages.txt`](ubuntu/packages.txt). On NixOS, `./sbta examplesDistDocker` runs `examplesDist` in [`ubuntu/Dockerfile`](ubuntu/Dockerfile), an Ubuntu 24.04 image with the same packages, JDK and Rust, and copies the binaries into `target/dist`. Docker volumes keep its caches between runs.

To run those Ubuntu binaries on NixOS itself, [nix-ld](https://github.com/nix-community/nix-ld) has to provide the libraries they link and load, for example:

```nix
programs.nix-ld.enable = true;
programs.nix-ld.libraries = with pkgs; [
  libxkbcommon libxcb freetype fontconfig openssl wayland vulkan-loader libGL libdecor
];
```

## Testing

- **Headless** (`./sbta test`): GPUI's `TestApp` runs on a fake platform with no display or GPU. [`Headless`](src/test/scala/kyo/gpui/Headless.scala) mounts a `UI`, clicks or hovers nodes by their laid-out bounds, and returns a `Snapshot` of the node tree with each node's bounds:

  ```scala
  Headless.withUI(400, 300)(div(button("+").onClick(n.incrementAndGet))) { w =>
      for
          s <- w.await(_.clickable("+").nonEmpty)
          _ <- w.click(s.clickable("+").get)
      yield ()
  }
  ```

- **End to end** (`./sbta e2e/test`): the examples run as native Wayland clients of a private, headless GNOME Shell with its own D-Bus session and Wayland socket, so it neither needs nor touches your desktop ([`GnomeSession`](e2e/src/main/scala/kyo/gpui/e2e/GnomeSession.scala), with kyo-system's `Command` for processes). The tests check GNOME's header bar and its close button on the counter, and that Start fills the Workers progress bars. They use this build's development links, or with `KYO_GPUI_EXAMPLES=target/dist` the `examplesDist` binaries, as CI does. Each failure names the session directory with its screenshots and logs. [`WorkersLayout`](e2e/src/main/scala/kyo/gpui/e2e/WorkersLayout.scala) holds the positions they click and sample; update it when the Workers layout changes.
- **The README's GIF** (`./sbta workersGif`): records the Workers example in the same private GNOME Shell and writes `assets/workers.gif`. Re-record it when the example or the window chrome changes.
- **Using the published jar** (CI does this): `./sbta package`, copy the jar into `it/consumer/lib/`, then `../../sbta nativeLink` in `it/consumer`, a separate build with no Rust step.

## CI and releasing

[`ci.pkl`](.github/workflows/ci.pkl) runs on pushes, pull requests, and as part of a release. Its matrix has one job per platform (Linux x86_64 on `ubuntu-24.04`, macOS arm64 on `macos-15`), on stock runners without Nix, and fails fast, so a failure on one cancels the other. Each job runs the headless tests, `examplesDist`, the e2e tests against those binaries, `nativeAsm`, `package`, and links `it/consumer` against the jar, then uploads its shim sources (`native-<platform>`) and example binaries (`examples-<platform>`) as artifacts.

[`release.pkl`](.github/workflows/release.pkl) runs on a `v<major>.<minor>.<patch>` tag. It calls `ci.yaml`, so the release builds and tests exactly what CI does, and only when every platform passes does its publish job run: it downloads the artifacts, points `KYO_GPUI_NATIVE_DIR` at the shim sources so `packageBin` puts every platform's into the jar without building, publishes `com.jamesward:kyo-gpui_native0.5_3` to Maven Central with sbt-ci-release (versioned from the tag), and attaches every platform's example binaries to a GitHub release.

The workflows are plain Pkl modules rendered to YAML (pklgha's `Job` has no `strategy` for a matrix, and no `uses` to call a workflow). Regenerate the YAML after changing them:

```bash
cd .github/workflows
pkl eval -f yaml -o ci.yaml ci.pkl
pkl eval -f yaml -o release.yaml release.pkl
```

The release workflow needs the `PGP_SECRET`, `PGP_PASSPHRASE`, `SONATYPE_USERNAME` and `SONATYPE_PASSWORD` secrets.
