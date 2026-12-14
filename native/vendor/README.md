# Vendored crates

## gpui_platform_linux 0.3.0

GPUI's Linux platform from crates.io, patched in through `[patch.crates-io]` in `native/Cargo.toml`.
It adds libdecor window decorations on Wayland compositors without `xdg-decoration`. GNOME's mutter
doesn't support `xdg-decoration`, so upstream GPUI windows get no title bar there unless the app
draws one.

Every change is marked with a `kyo-gpui:` comment:

- `src/linux/wayland/libdecor.rs` (new): loads `libdecor-0.so.0` at runtime, creates a context on
  GPUI's `wl_display`, and decorates toplevels. `KYO_GPUI_LIBDECOR=0` turns it off. Without
  libdecor, windows behave as upstream.
- `src/linux/wayland/client.rs`: the `Globals::libdecor` field; creating the context when the
  compositor has no decoration manager; calling `libdecor_dispatch` after GPUI dispatches its
  Wayland queue (libdecor's objects are on the same display's default queue).
- `src/linux/wayland/window.rs`: a `WaylandSurfaceState::Libdecor` variant for normal windows;
  configures from libdecor go through the same code as `xdg_surface` configures
  (`apply_configure` with a `ConfigureAck`); title, app id, minimize, maximize, fullscreen, move,
  resize, window menu and bell go through the libdecor frame; such windows report server-side
  decorations to GPUI.
- `src/linux/wayland.rs`: `mod libdecor`.
- `Cargo.toml`: the `libloading` dependency.

To move to a new GPUI release, copy the new `gpui_platform_linux` from `~/.cargo/registry/src`
over this directory and reapply the `kyo-gpui:` changes, then run the e2e tests
(`./sbta e2e/test`), which check the header bar and its close button under GNOME. The right
long-term home for this is upstream GPUI.
