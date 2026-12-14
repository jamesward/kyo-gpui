# kyo-gpui

Native desktop windows for [kyo-ui](https://getkyo.io/latest/kyo-ui/), rendered on the GPU by [GPUI](https://gpui.rs/) (the UI framework behind Zed), from Scala Native.

![The Workers example: four fibers count primes in parallel while the window stays responsive](assets/workers.gif)

The same `UI` values kyo-ui renders to the DOM or to server-pushed HTML render here as a native window: elements become GPUI flexbox `div`s, kyo-ui `Style`s become GPUI styles, and signals update only the subtree bound to them. Event handlers are kyo effects running on kyo's scheduler, so an app can do blocking or CPU-heavy work in fibers without stalling the window.

> **Status:** early. Runs on Linux x86_64 (Wayland and X11) and macOS on Apple silicon. See [Limitations](#limitations).

## Install

kyo-gpui is a [Scala Native](https://scala-native.org/) 0.5 library for Scala 3.9 or later:

```scala
// project/plugins.sbt
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.13")

// build.sbt
enablePlugins(ScalaNativePlugin)
libraryDependencies += "com.jamesward" %% "kyo-gpui" % "<version>"
```

The jar carries GPUI as source that Scala Native compiles with the rest of your app, so you need no Rust toolchain and no extra sbt plugin. Linking needs clang, as Scala Native always does, plus:

- **Linux:** the development packages of the system libraries GPUI uses. On Ubuntu:

  ```bash
  sudo apt install clang libxcb1-dev libxkbcommon-dev libxkbcommon-x11-dev libfreetype-dev libssl-dev
  ```

- **macOS:** Xcode's command line tools and Homebrew's OpenSSL, which kyo-http's bundled TLS code needs (`brew install openssl@3`), with these settings:

  ```scala
  nativeConfig ~= { c =>
    val openssl = file("/opt/homebrew/opt/openssl@3")
    c.withCompileOptions(c.compileOptions :+ s"-I$openssl/include")
      .withLinkingOptions(c.linkingOptions ++ Seq(s"-L$openssl/lib", "-lssl", "-lcrypto"))
  }
  ```

Linking an app with kyo-ui needs more heap than sbt's default 1 GB; give sbt 6 GB, for example with a `.jvmopts` file containing `-Xmx6g`.

On Linux the app also loads the Wayland and Vulkan libraries, a Vulkan driver, fontconfig and, on GNOME, libdecor at runtime; a desktop Ubuntu has them.

## Example

```scala
import kyo.*
import kyo.UI.*
import kyo.gpui.GpuiApp

object Counter extends GpuiApp:

    override def title  = "kyo-gpui counter"
    override def width  = 360
    override def height = 360

    def ui: UI < (Async & Scope) =
        Signal.initRef(0).map { count =>
            div.style(_.padding(16.px).gap(12.px).align(Style.Alignment.center))(
                h1("kyo-ui on GPUI"),
                p("Count: ", count.map(_.toString)),
                div.style(_.row.gap(8.px))(
                    button("−").onClick(count.getAndUpdate(_ - 1)),
                    button("+").onClick(count.getAndUpdate(_ + 1)),
                    button("Reset").onClick(count.set(0))
                ),
                UI.when(count.map(_ >= 5))(p("That's a lot of clicks."))
            )
        }
end Counter
```

`GpuiApp` provides `main`: it opens a `width` x `height` window titled `title` and runs `ui` in the window's `Scope`, so fibers the UI starts with `Fiber.init` (a ticker, a subscription) stop when the window closes. To embed it in your own `main`, call `Gpui.run(title, width, height)(ui)` from the main thread; it returns when the window closes.

The examples are in [`src/test/scala/examples`](src/test/scala/examples). Each [release](https://github.com/jamesward/kyo-gpui/releases) includes optimized builds of them for Linux x86_64 (Ubuntu 24.04 or newer) and macOS on Apple silicon:

- [`Counter`](src/test/scala/examples/Counter.scala): buttons updating a signal, and a `when` region.
- [`Workers`](src/test/scala/examples/Workers.scala) (the GIF above): `Async.foreachDiscard` runs one fiber per worker; each publishes its progress, and the scheduler thread it ran on, to a shared `SignalRef` after every batch. A heartbeat fiber keeps ticking, and Cancel interrupts the job.

## What's supported

- **Elements:** every kyo-ui element renders as a container, with browser-like defaults for headings, paragraphs, lists, buttons, links and rules. Block elements stack their children in a column; inline elements, and elements with text children, lay them out in a wrapping row.
- **Reactivity:** `Signal` children, `UI.when`, `foreach` and reactive styles.
- **Events:** `onClick`, `onHover` and `onUnhover`; disabled buttons ignore clicks.
- **Styles:** colors, padding, margin, gap, flex direction, wrap, alignment and justification, sizes (px, em, %), font size, weight and style, underline, text alignment, line height, borders and radii, opacity, cursor, flex grow and shrink, overflow, display, and `hover` / `active` states.
- **Window decorations:** on GNOME (Wayland), windows get GNOME's own header bar through [libdecor](https://gitlab.freedesktop.org/libdecor/libdecor) when it's installed; other compositors draw their own decorations. Set `KYO_GPUI_LIBDECOR=0` to turn libdecor off.

## Limitations

- Linux x86_64 and macOS on Apple silicon only for now; other platforms need their own build of the shim in the jar.
- No text inputs, selects or checkboxes yet (GPUI has no built-in text input), and no SVG, charts or drag and drop.
- GPUI has no CSS engine, so selectors, stylesheets, transitions, filters and gradients are ignored.
- Text inside a paragraph lays out as a wrapping row of text runs, not as true inline text flow.

## Contributing

See [DEV.md](DEV.md) for building, testing and releasing kyo-gpui.

## License

Apache-2.0, like GPUI.
