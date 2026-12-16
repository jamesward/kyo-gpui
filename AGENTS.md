# kyo-gpui

Scala Native libraries that render kyo UIs in native [GPUI](https://gpui.rs/) windows: `gpui/` (kyo-gpui, a backend for [kyo-ui](https://getkyo.io/latest/kyo-ui/)'s `UI` values) and `kit/` (kyo-gpui-kit, [gpui-component](https://github.com/longbridge/gpui-component) widgets with their own Scala view types, on kyo-core only). Both build on `runtime/` (kyo-gpui-runtime: the bindings, event dispatch, reactive regions and event loop, `private[gpui]`). Each library also has a JVM build for development (`runtimeJvm`, `gpuiJvm`, `kitJvm`): shared sources plus `src/*/scala-jvm`, the shim as a shared library through the foreign function API; `src/*/scala-native` holds the Scala Native side. Keep platform code behind `FfiApi`/`TestFfiApi`. A Rust shim (`native/`) wraps GPUI in a small C ABI (`kg_*`) that `kyo.gpui.runtime.Ffi` binds; kyo-gpui-kit's build of it has the `kit` feature (`native/src/kit.rs`). An app uses one of the two libraries, never both.

## Skills

Follow the `zen-of-projects` Skill.

- For Scala 3 and ZIO code (writing or reviewing it), follow `zen-of-scala`.
- For design, domain modeling, effects and testing strategy, follow `zen-of-james`.

Get them with `./sbta extractSkillsJars` (into `.kiro/skills/`) and read the relevant ones before working.

## MCP

The `sbta` server (`./sbta --mcp`), configured in `.kiro/settings/mcp.json` and `.mcp.json`. Tools may be deferred; load them with ToolSearch. Start the agent inside `nix develop` so the server sees the toolchain.

## Build, Test & Dev Workflow

All commands run inside the Nix dev shell (`nix develop`), which provides JDK 25, the latest stable Rust (rust-overlay), clang and GPUI's Linux libraries.

- Use the MCP server `sbta` (this build's `./sbta --mcp`) for all sbt work: build, test and run
  with `compile`, `test` (`tests` for specific classes, `full` for all), `run` (`run-background`
  for a server: `jobs` and `stop-job` follow it), `clean` and
  `publish-local`; inspect the build with `projects`, `test-names`, `main-classes`, `dependencies` and
  `show`. Use `sbt-task` for any other command (e.g. `reload`) and `list-tasks` to find tasks. Don't run
  `sbt` or `./sbta` in a shell while the MCP tools are available; if the server is unavailable, say so and
  fall back to `./sbta <command>`.
- After editing Scala 3 sources, check them with `check` (pass the edited files: a fast type check
  without compiling; `"scope":"module"` after changing an API), then run `compile` and `test` before
  declaring the work done.
- For Scala symbols use `glob-search` (find or list, `kinds` to narrow), `inspect` (members and
  signatures), `symbol-location` (source location), `get-symbol-source` (a definition's source) and
  `get-usages` (references, before a rename or signature change) rather than text search or
  guessing APIs. JavaDoc/ScalaDoc
  lookups are the proxied javadocs.dev tools of the same server.

Commands:

- Validation: `./sbta extractSkillsJars` then `./sbta "Test / compile; testFull; counter / nativeLink; workers / nativeLink; kitchenSink / nativeLink; e2e / testFull"`. CI (`.github/workflows/ci.pkl`, on stock Ubuntu and macOS runners) runs the headless and e2e tests on pushes and pull requests; its release path (tags, weekly, and `gh workflow run ci.yaml`) adds `examplesDist`, e2e against those binaries (`KYO_GPUI_EXAMPLES=target/dist`), `nativeAsm`, `nativeShared`, `publishLocal` and building `it/hello-gpui` and `it/hello-gpui-kit` (standalone flat builds like a user's: the root, `jvm`, for development, and `native` on the same sources, what ships) against those jars; on NixOS, `examplesDistDocker` builds the Ubuntu binaries in `ubuntu/Dockerfile`. DEV.md has the details. Run sbt with `--batch` from a shell; the thin client sometimes fails to connect while the server boots.
- Tests run headless in GPUI's `TestApp` (fake platform: no display, no GPU, simulated input), so they don't need or touch a desktop session. `kyo.gpui.runtime.Headless` (runtime's test sources, which both libraries' tests depend on) mounts a tree, clicks, hovers or types into nodes by their laid-out bounds, and returns a `Snapshot` of the shim's tree with each node's bounds; `kyo.gpui.Headless.withUI` and `kyo.gpui.kit.KitHeadless.withView` wrap it. Suites extend `GpuiTest` or `KitTest`, which run their tests one at a time across the process because they share one window.
- Each library has three builds of its Rust shim (profiles in `native/Cargo.toml`; every build shares the cargo target dir `native/target/shim`, and its outputs are copied to `native/target/out/<build>/<profile>/`), each run by the matching `nativeConfig`, so Rust changes are picked up by `nativeLink`, `test`, `run` and `nativeLinkReleaseFull`:
  - `cargoBuild`: dev profile, for `run` and `nativeLink` (Scala Native debug mode, incremental).
  - `cargoBuildTest`: dev profile with the `test-support` feature (GPUI's `TestApp` and `kg_test_*`), for the test binary only.
  - `cargoBuildRelease`: size-optimized (`opt-level = "s"`, fat LTO, one codegen unit, `panic = "abort"`), for `nativeLinkReleaseFull`, which also uses Scala Native's `releaseSize` mode, full LTO, `--gc-sections` and `--strip-all`.
- Release binary: `./sbta counter/nativeLinkReleaseFull` (or `workers/`).
- Examples live in each library's `src/test/scala/examples` (the tests use them), one sbt project each to link its binary: `./sbta counter/run` (a click counter), `./sbta workers/run` (parallel prime counting on kyo fibers, with progress bars, cancel and a heartbeat) and `./sbta kitchenSink/run` (kyo-gpui-kit: every component, a tab per group, starting with an input bound to a `SignalRef`).
- sbt 2 caches tasks by their inputs, which leave out values a task captures from a helper method's parameters: tasks set in `example`, `shimSettings` or `jvm` need `Def.uncached` (`Compile / mainClass`, `unmanagedJars`). Bare settings apply to every project, so `build.sbt` has none besides `ThisBuild`'s.
- End-to-end tests: `./sbta e2e/test` runs the linked counter as a native Wayland client of a private headless GNOME Shell (`e2e/.../GnomeSession.scala`): its own D-Bus session, runtime, config and home directories, and Wayland socket, so it neither needs nor touches your desktop. It checks that libdecor adds a header bar and that its close button quits the app. It needs `gnome-shell`, `dbus-daemon` and `gdbus` (the Nix dev shell has them) and a GPU or software renderer; tests cancel when those are missing. Screenshots and logs go to the session directory each failure names. `test` doesn't run them.
- README GIF: `./sbta workersGif` records the Workers example in the same private GNOME Shell (`e2e/.../RecordWorkers.scala`: clicks Start, screenshots with the pointer, encodes with `ffmpeg`) and writes `assets/workers.gif`, which is committed. Re-record it when the Workers example or the window chrome changes.
- `THIRD_PARTY_LICENSES.md` (committed, in each jar's `META-INF/` and attached to releases) lists the shim's crates' licenses and Lucide's; regenerate it with `./sbta thirdPartyLicenses` (cargo-about, in the dev shell) after changing `native/Cargo.lock`.
- `native/vendor/gpui_platform_linux` is a patched copy of GPUI's Linux platform that adds libdecor decorations on GNOME (see `native/vendor/README.md`). `KYO_GPUI_LIBDECOR=0` turns them off.
- If sbt runs out of heap while linking, `.jvmopts` sets `-Xmx6g`.
- Nothing is paid or needs Docker.

## Maintenance routine

`.factory/MAINTENANCE.md` holds the maintenance and incident routine (from the `zen-of-maintenance` Skill).

## Exceptions

- **Kyo 1.0.0-RC7:** prerelease, because Kyo has no stable 1.0 release.
- **The API Kyo-ui `main` documents differs from RC7** (for example `Color.Mix`, `Fieldset`, `StyleElement` exist only on `main`). Code against the RC7 sources jar, not the kyo repo's `main` branch.
- **Rust from rust-overlay, not nixpkgs:** GPUI tracks the latest stable Rust; GPUI 0.3.0 does not build with nixpkgs' rustc 1.99 (`drop_guard` was unstable there).
- **System libraries are `@link`s on `kyo.gpui.runtime.LinuxLinks`** (OpenSSL's on kyo-gpui's `LinuxOpensslLinks`), taken from `cargo rustc --release -- --print native-static-libs`; update them when the shim's dependencies change. Scala Native applies them to any app that uses the bindings.
- **Linux x86_64 and macOS arm64 only** for now (`project/HostPlatform.scala`).
- **Vendored `gpui_platform_linux` 0.3.0** with the libdecor patch, until GPUI supports libdecor upstream. It must match the `gpui` version.
