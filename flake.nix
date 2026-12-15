{
  description = "kyo-gpui: a GPUI backend for kyo-ui on Scala Native";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixpkgs-unstable";
    flake-utils.url = "github:numtide/flake-utils";
    rust-overlay = {
      url = "github:oxalica/rust-overlay";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs = { self, nixpkgs, flake-utils, rust-overlay }:
    flake-utils.lib.eachSystem [ "x86_64-linux" "aarch64-linux" ] (system:
      let
        pkgs = import nixpkgs {
          inherit system;
          overlays = [ rust-overlay.overlays.default ];
        };

        # GPUI tracks the latest stable Rust, which is often newer than nixpkgs' rustc.
        rust = pkgs.rust-bin.stable.latest.default.override {
          extensions = [ "rust-src" "clippy" "rustfmt" ];
        };

        # Libraries GPUI links against or dlopens at runtime on Linux (Wayland, X11, Vulkan, fonts),
        # plus what Scala Native and kyo's native modules link (zlib, OpenSSL).
        runtimeLibs = with pkgs; [
          fontconfig
          freetype
          libxkbcommon
          wayland
          vulkan-loader
          libx11
          libxcb
          libxcursor
          libxi
          libxrandr
          libxkbfile
          libGL
          # Loaded at runtime for GNOME-style window decorations on Wayland.
          libdecor
          zlib
          openssl
        ];
      in
      {
        devShells.default = pkgs.mkShell {
          packages = with pkgs; [
            jdk25
            rust
            llvmPackages.clang
            llvmPackages.bintools
            pkg-config
            cmake
            git
            # e2e tests: a private headless GNOME Shell on Wayland.
            gnome-shell
            dbus
            glib
            # workersGif: encodes the recording.
            ffmpeg-headless
            # Releases: sbt-ci-release signs with gpg; workflows are written in Pkl.
            gnupg
            pkl
            # thirdPartyLicenses: the Rust crates' licenses.
            cargo-about
          ];

          buildInputs = runtimeLibs;

          LD_LIBRARY_PATH = pkgs.lib.makeLibraryPath runtimeLibs;
          # Recorded as the RUNPATH of binaries linked in this shell, so they run outside it (build.sbt).
          KYO_GPUI_RUNTIME_RPATH = pkgs.lib.makeLibraryPath runtimeLibs;
          LIBRARY_PATH = pkgs.lib.makeLibraryPath runtimeLibs;
          JAVA_HOME = "${pkgs.jdk25}";

          shellHook = ''
            export CC=clang
            export CXX=clang++
          '';
        };
      });
}
