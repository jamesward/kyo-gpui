# kyo-gpui

[![javadocs.dev](https://www.javadocs.dev/com.jamesward/kyo-gpui_3/badge.svg)](https://www.javadocs.dev/com.jamesward/kyo-gpui_3/latest)

Native desktop windows for [kyo-ui](https://getkyo.io/latest/kyo-ui/), rendered on the GPU by [GPUI](https://gpui.rs/) (the UI framework behind Zed), from Scala Native.

There are two libraries; an app uses one of them:

- **kyo-gpui** renders kyo-ui `UI` values: the same HTML-style elements and styles kyo-ui renders in a browser.
- **kyo-gpui-kit** renders [gpui-component](https://github.com/longbridge/gpui-component)'s widgets (buttons, labels, text inputs) with its own Scala view types, on kyo-core alone. See [kyo-gpui-kit](#kyo-gpui-kit).

Both keep kyo-ui's model: the UI is a value, signals update only what is bound to them, and event handlers are kyo effects.

![The Workers example: four fibers count primes in parallel while the window stays responsive](assets/workers.gif)

The same `UI` values kyo-ui renders to the DOM or to server-pushed HTML render here as a native window: elements become GPUI flexbox `div`s, kyo-ui `Style`s become GPUI styles, and signals update only the subtree bound to them. Event handlers are kyo effects running on kyo's scheduler, so an app can do blocking or CPU-heavy work in fibers without stalling the window.

> **Status:** early. Runs on Linux x86_64 (Wayland and X11) and macOS on Apple silicon. See [Limitations](#limitations).

## Install

kyo-gpui is a [Scala Native](https://scala-native.org/) 0.5 library for Scala 3.9 or later:

```scala
// project/plugins.sbt
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.14")

// build.sbt
enablePlugins(ScalaNativePlugin)
libraryDependencies += "com.jamesward" %% "kyo-gpui" % "<version>"
// or
libraryDependencies += "com.jamesward" %% "kyo-gpui-kit" % "<version>"
```

The jar carries GPUI as source that Scala Native compiles with the rest of your app, so you need no Rust toolchain and no extra sbt plugin. Linking needs clang, as Scala Native always does, plus:

- **Linux:** the development packages of the system libraries GPUI uses. On Ubuntu:

  ```bash
  sudo apt install clang libxcb1-dev libxkbcommon-dev libxkbcommon-x11-dev libfreetype-dev libssl-dev
  ```

  kyo-gpui-kit doesn't need `libssl-dev`.

- **macOS:** Xcode's command line tools. kyo-gpui also needs Homebrew's OpenSSL, which kyo-http's bundled TLS code needs (`brew install openssl@3`), with these settings:

  ```scala
  nativeConfig ~= { c =>
    val openssl = file("/opt/homebrew/opt/openssl@3")
    c.withCompileOptions(c.compileOptions :+ s"-I$openssl/include")
      .withLinkingOptions(c.linkingOptions ++ Seq(s"-L$openssl/lib", "-lssl", "-lcrypto"))
  }
  ```

Linking a GPUI app needs more heap than sbt's default 1 GB; give sbt 6 GB, for example with a `.jvmopts` file containing `-Xmx6g`.

On Linux the app also loads the Wayland and Vulkan libraries, a Vulkan driver, fontconfig and, on GNOME, libdecor at runtime; a desktop Ubuntu has them.

For a faster edit-run loop, build the same app on the JVM while you develop; see [Developing on the JVM](#developing-on-the-jvm).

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

The examples are in [`gpui/src/test/scala/examples`](gpui/src/test/scala/examples). Each [release](https://github.com/jamesward/kyo-gpui/releases) includes optimized builds of them, and of kyo-gpui-kit's, for Linux x86_64 (Ubuntu 24.04 or newer) and macOS on Apple silicon:

- [`Counter`](gpui/src/test/scala/examples/Counter.scala): buttons updating a signal, and a `when` region.
- [`Workers`](gpui/src/test/scala/examples/Workers.scala) (the GIF above): `Async.foreachDiscard` runs one fiber per worker; each publishes its progress, and the scheduler thread it ran on, to a shared `SignalRef` after every batch. A heartbeat fiber keeps ticking, and Cancel interrupts the job.
- [`KitchenSink`](kit/src/test/scala/examples/kit/KitchenSink.scala) (kyo-gpui-kit, released as `kyo-gpui-kit-example-kitchen-sink-<platform>`): every kyo-gpui-kit component, a tab per group.

## What's supported

- **Elements:** every kyo-ui element renders as a container, with browser-like defaults for headings, paragraphs, lists, buttons, links and rules. Block elements stack their children in a column; inline elements, and elements with text children, lay them out in a wrapping row.
- **Reactivity:** `Signal` children, `UI.when`, `foreach` and reactive styles.
- **Events:** `onClick`, `onHover` and `onUnhover`; disabled buttons ignore clicks.
- **Styles:** colors, padding, margin, gap, flex direction, wrap, alignment and justification, sizes (px, em, %), font size, weight and style, underline, text alignment, line height, borders and radii, opacity, cursor, flex grow and shrink, overflow, display, and `hover` / `active` states.
- **Window decorations:** on GNOME (Wayland), windows get GNOME's own header bar through [libdecor](https://gitlab.freedesktop.org/libdecor/libdecor) when it's installed; other compositors draw their own decorations. Set `KYO_GPUI_LIBDECOR=0` to turn libdecor off.

## kyo-gpui-kit

```scala
import kyo.*
import kyo.gpui.kit.*

object Hello extends KitApp:

    override def title  = "kyo-gpui-kit hello"
    override def width  = 360
    override def height = 240

    def view: View < (Async & Scope) =
        Signal.initRef("").map { name =>
            Column(
                Label("What's your name?"),
                Input(name).placeholder("Name"),
                Label(name.map(n => if n.isEmpty then "" else s"Hello, $n!")),
                Row(
                    Button("Clear").onClick(name.set("")),
                    Button("Shout").primary.onClick(name.getAndUpdate(_.toUpperCase))
                ).gap(8)
            ).gap(12).padding(16)
        }
end Hello
```

[`KitchenSink`](kit/src/test/scala/examples/kit/KitchenSink.scala) is the example that shows every component, a tab per group with live state in `SignalRef`s, and starts with this input and greeting. Run it with `./sbta kitchenSink/run` ([DEV.md](DEV.md)); each release includes it as a binary.

A `View` is an immutable tree, like a kyo-ui `UI`:

- **Layout:** `Column(...)` and `Row(...)`, with `.gap(px)` and `.padding(px)`; rows center their children vertically.
- **Widgets:** `Label(text)`; `Button(text)` with `.primary`, `.secondary`, `.danger`, `.ghost` or `.outline`, and `.onClick(effect)`; `Input(ref)` with `.placeholder(text)`; `Checkbox(ref)` with `.label(text)`, bound both ways to a `SignalRef[Boolean]`; `Switch(ref)` with `.label(text)`, the same as a toggle switch; `Chip(text)` with `.primary`, `.success`, `.warning`, `.danger` or `.info`, a small colored label (gpui-component's `Tag`, renamed to stay clear of `kyo.Tag`); `Progress(value)`, a bar for a `Double` from 0 to 1 or a `Signal[Double]`. Label, button, checkbox, switch and chip text is a `String` or a `Signal[String]`, which updates that widget alone.
- **Display:** `Alert(message)` with `.title(text)`, `.info`, `.success`, `.warning`, `.error`, `.asBanner` and `.onClose(effect)`; `Badge(view).count(n)` or `.asDot`; `Separator()` with `.label(text)`, `.asVertical` and `.asDashed`; `Spinner()`; `Skeleton(width, height)`; `Kbd("⌘K")`; `Hyperlink(text)` with `.href(url)` and `.onClick(effect)`; `Avatar(name)` with `.src(url)`; `Breadcrumb("Home", "Docs").onSelect(i => effect)`; `DescriptionList("Name" -> view, ...)`; `EmptyState(title)` with `.description(text)` and `.content(views*)`; `GroupBox(title)(views*)`.
- **Controls**, each bound both ways to a `SignalRef`: `RadioGroup(ref)("Small" -> small, ...)`; `Rating(ref)` with `.max(n)`; `Pagination(ref, total)`; `Slider(ref)` with `.range(min, max)`, `.step(by)` and `.asVertical`; `Tabs(ref)("One" -> view, ...)` with `.pill`, `.outline` or `.segmented`; `Collapsible(ref, header, content)`; `Accordion(ref)("Title" -> view, ...)` with `.asMultiple`.
- **Overlays:** `Tooltip(text)(view)`; `Popover(ref, label, content)`; `HoverCard(trigger, card)`; `DropdownMenu(label)(MenuItem("Open")(effect), MenuItem.Separator, ...)`; `ContextMenu(view)(items*)` for a right click; `Dialog(ref, title, body)` with `.footer(view)` and `Sheet(ref, title, body)` with `.side(SheetSide.Left)`, open while their ref is true and setting it to false when closed; `Notifications(signal)`, which shows each `Note(message, title, kind)` added to its signal's chunk.
- **Form inputs**, each bound both ways to a `SignalRef`: `Textarea(ref)`, multi-line text, with `.placeholder(text)` and `.rows(n)`; `NumberInput(ref)`, a `Double` with step buttons, with `.step(by)`, `.range(min, max)` and `.placeholder(text)`; `OtpInput(ref)`, a one-time code, with `.length(n)`, `.groups(n)` and `.asMasked`; `Select(ref)(label -> value, ...)`, a dropdown, with `.placeholder(text)` and `.asSearchable`; `Combobox(ref)(label -> value, ...)`, a searchable dropdown bound to a `SignalRef[Set[A]]`, with `.asMultiple`; `ColorPicker(ref)`, an `Rgba`, with `.label(text)`; `Calendar(ref)` and `DatePicker(ref)` (with `.placeholder(text)` and `.asCleanable`), a `Maybe[Date]`; `TimeField(ref)`, a `Time`, with `.withSeconds` and `.asTwelveHour`. `Date.of`, `Time.of` and `Rgba.of` (and their `parse`) return `Absent` for values that don't exist, such as February 30.
- **Data**, where Scala holds the items and the selection, a `SignalRef[Maybe[A]]` bound both ways: `ListView(items, ref)(item => view)`, a selectable list of rows; `VirtualList(items)(item => view)` with `.rowHeight(px)`, a long list that mounts only the rows near the screen; `TableView(rows, ref)(TableColumn[A](title)(row => text), ...)`, text cells under titled columns, each with `.width(px)` and `.sortable` or `.sortBy(key)`, sorted in Scala when a sort button is clicked, with `.withSort(ref)` and `.stripe`; `TreeView(roots, ref)(item => view)` over `TreeNode(value, children*)`, with folders that open and close, and `.withExpanded(ref)` for the open ones. Items are a `Chunk[A]` or a `Signal[Chunk[A]]`; each has `.height(px)`, the height its rows scroll in.
- **Layout:** `Resizable(ResizablePanel(view).size(px), ...)`, panels with drag handles between them, with `.asVertical`, `.withSizes(ref)` (their sizes, bound both ways) and `.height(px)`; `Stepper(ref)(views*)`, numbered steps, with `.asVertical`; `Carousel(ref)(views*)`, slides with previous, next and numbered buttons, with `.asLooping`, `.asVertical` and `.height(px)`; `Form(FormField(label, view), ...)`, labelled fields, each with `.description(text)`, `.error(text)` (a `String` or a `Signal[String]`), `.asRequired` and `.span(n)`, with `.asHorizontal`, `.columns(n)`, `.labelWidth(px)` and `.footer(view)`; `Toolbar(views*)`; `StatusBar(views*)` with `.left(views*)` and `.right(views*)`; `TitleBar(views*)`, which moves the window when dragged; `ScrollArea(view)` with `.height(px)`, `.horizontal` and `.both`; `GridLayout(ref)(views*)`, a dashboard grid of `GridArea(col, row, colSpan, rowSpan)`s bound both ways, with `.columns(n)`, `.rowHeight(rem)` and `.asEditable` (drag to move and resize); `Sidebar(ref)(SidebarGroup(label)(SidebarItem(label, value, children*), ...), ...)`, its selection bound both ways, with `.header(view)`, `.footer(view)`, `.withCollapsed(ref)` and `.height(px)`; `Settings(ref)(SettingsPage(title)(SettingsGroup(title)(SettingsItem(title, view), ...)), ...)`, searchable pages in a sidebar, the page on display bound both ways, with `.unsearchable` and `.height(px)`; `DockArea(DockPanel(title, view, side), ...)`, tabbed panels in the center and in docks on the left, right and bottom, which the user rearranges and resizes; `Questionnaire(ref)(Question(title)(choices*), ...)`, questions asked one at a time, answers bound both ways to a `SignalRef[Map[Int, Set[Int]]]`, with `.asMultiple`, `.asRequired` and `.description(text)` on a question and `.onSubmit(effect)`.
- **Charts** of a `Chunk[A]` or a `Signal[Chunk[A]]`, with accessors for their labels and numbers, each with `.height(px)`: `LineChart(data)(_.month, _.sales)` with `.curve(ChartCurve.Natural)` (or `Step`) and `.withDots`; `AreaChart(data)(_.month, ChartSeries("Desktop", _.desktop), ...)` with `.curve(c)`; `BarChart(data)(_.month, _.sales)` with `.asHorizontal` and `.withLabels`; `PieChart(data)(_.browser, _.share)` with `.asDonut` and `.withLabels`; `RadarChart(data)(_.skill, ChartSeries(name, value), ...)`; `CandlestickChart(data)(_.day, _.open, _.high, _.low, _.close)`; `SankeyChart(flows)(node => label)` of `SankeyFlow(from, to, value)`s. Hovering shows each datum in a tooltip.
- **Code and text:** `CodeEditor(ref)`, source code bound both ways to a `SignalRef[String]`, with `.language("scala")` (a `String` or a `Signal[String]`; syntect's grammars), `.withoutLineNumbers`, `.asReadOnly` and `.height(px)`; `DiffView(original, modified)`, the line diff of two texts, with `.path(file)`, `.asSplit` and `.height(px)`; `Markdown(source)`, a `String` or a `Signal[String]` rendered with selectable text and highlighted code blocks, with `.onLink(url => effect)`.
- **Chat:** `ChatMessage(view)` with `.avatar(view)`, `.header(view)`, `.footer(view)` and `.atEnd` (the user's own); `ChatBubble(text)` or `ChatBubble(view)` with `.variant(BubbleVariant.Secondary)` and `.atEnd`; `Attachment(title)`, a file card, with `.description(text)`, `.status(s)` and `.progress(p)` (fixed or a signal), `.image(src)`, `.asVertical`, `.onClick(effect)`, `.onRemove(effect)` and `.onRetry(effect)`; `MessageScroller(messages)(m => view)`, a conversation that follows the newest message, with `.height(px)`; `ChatMarker(text)`, a status line, with `.variant(MarkerVariant.Separator)`, `.align(MarkerAlign.Center)`, `.loading(signal)` and `.withShimmer`.
- **Commands:** `CommandMenu(PaletteCommand("Save")(effect).group("File").keywords("write"), ...)`, a search field over commands that runs the chosen one, with `.placeholder(text)` and `.onCancel(effect)`; `CommandPalette(ref)(commands*)`, the same in a dialog while its ref is true, closed when a command runs.
- **More:** `ShimmerText(text)`, text with a moving highlight; `CopyButton(text)` with `.label(text)`, `.tooltip(text)` and `.onCopied(effect)`; `LiveRegion(text)`, text that screen readers announce when it changes, with `.asAssertive`.
- **Regions:** `View.reactive(signal)(value => view)`, `View.when(signal)(view)` and `View.foreach(signal)(item => view)` rebuild their part of the tree when the signal changes.
- **Inputs** are bound both ways to a `SignalRef[String]`: typing sets it, and setting it replaces the text. An input keeps its text, caret and focus when the tree around it updates, and when a region rebuilds it bound to the same `SignalRef`.

`KitApp` and `Kit.run(title, width, height)(view)` work like `GpuiApp` and `Gpui.run`. The kitchen sink is in [`kit/src/test/scala/examples/kit`](kit/src/test/scala/examples/kit).

## Developing on the JVM

![sbt-reload restarting a kyo-gpui-kit app on the JVM after an edit](assets/jvm-reload.gif)

Linking a Scala Native app takes 20–45 seconds after each change. kyo-gpui and kyo-gpui-kit also publish JVM builds (`kyo-gpui_3`, `kyo-gpui-kit_3`) for development: the same API, with GPUI as a shared library the JVM loads through its foreign function API. Keep one source tree and build it twice: on the JVM while you work, and on Scala Native for what you ship. With [sbt-reload](https://github.com/jamesward/sbt-reload), the window reopens a few seconds after you save.

The JVM builds are for development only: they run on the same platforms (Linux x86_64 and macOS on Apple silicon), but ship the Scala Native binary. They're published from the release after 0.0.1.

```scala
// project/plugins.sbt
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.14")
addSbtPlugin("com.jamesward"    % "sbt-reload"       % "0.0.8")
```

```scala
// build.sbt
import com.jamesward.sbtreload.ReloadPlugin

// These apply to both projects below. `%%` picks each project's artifacts:
// kyo-gpui_3 on the JVM, kyo-gpui_native0.5_3 on Scala Native.
name         := "hello"
scalaVersion := "3.9.0"
libraryDependencies += "com.jamesward" %% "kyo-gpui" % "<version>"

// The root project, on the JVM, for development: `run`, `~runReload`, `test`.
lazy val jvm = (project in file("."))
  .settings(
    fork := true,
    javaOptions ++= Seq("--enable-native-access=ALL-UNNAMED") ++
      (if (sys.props("os.name").toLowerCase.contains("mac")) Seq("-XstartOnFirstThread") else Nil),
  )

// The same sources on Scala Native, what you ship: `native/nativeLink`.
lazy val native = (project in file("target/native-project"))
  .enablePlugins(ScalaNativePlugin)
  .disablePlugins(ReloadPlugin)
  .settings(sourceDirectory := (jvm / sourceDirectory).value)
```

Then:

```bash
sbt ~runReload          # run on the JVM; save a file and the app restarts with the change
sbt test                # tests on the JVM
sbt native/nativeLink   # the binary you ship
```

- **`jvm` is the root project**, so commands without a project, like `~runReload`, run there. `native` builds the same sources (its `sourceDirectory` is the root's) and needs the Scala Native setup from [Install](#install). The JVM project needs none of it: no clang, no `-dev` packages, no OpenSSL setup on macOS.
- **The JVM options:** `--enable-native-access=ALL-UNNAMED` lets the library call GPUI without a warning. On macOS, `-XstartOnFirstThread` is required, since AppKit only runs on the process's first thread. `fork := true` applies them, and makes `run` and `test` use a fresh JVM.
- **sbt-reload** restarts the forked app when its classes change, and `native` disables it because it only restarts JVM apps. `reloadStatus` says whether the app is running, and `reloadPause` / `reloadResume` hold restarts while you make several edits. See its [README](https://github.com/jamesward/sbt-reload).
- **Tests with kyo-test** need its framework for each platform: add `testFrameworks += TestFramework("kyo.test.runner.SbtFramework")` to `jvm` and `testFrameworks += TestFramework("kyo.test.runner.NativeFramework")` to `native`.
- **The first JVM run** copies GPUI's shared library from the jar to `~/.cache/kyo-gpui/` (`~/Library/Caches/kyo-gpui/` on macOS) and loads it from there.
- **On GNOME,** JVM windows get libdecor's plain title bar instead of GNOME's header bar, and the log shows `Failed to load plugin 'libdecor-gtk.so': failed to init`: libdecor's GTK plugin only runs on a process's first thread, which the JVM doesn't use on Linux. The Scala Native binary gets GNOME's header bar.

[`it/hello-gpui`](it/hello-gpui/build.sbt) and [`it/hello-gpui-kit`](it/hello-gpui-kit/build.sbt) are complete builds set up this way.

## Limitations

- Linux x86_64 and macOS on Apple silicon only for now; other platforms need their own build of the shim in the jar.
- kyo-gpui has no text inputs, selects, checkboxes or charts (GPUI has no built-in text input), and neither library has SVG or drag and drop.
- kyo-gpui-kit doesn't wrap gpui-component's speech input, its plotting primitives (only the charts built on them) or its code editor's language-server features (completion, hover, diagnostics); charts use the theme's colors, and the code editor highlights with syntect rather than tree-sitter. Its `DockArea` takes a fixed set of panels (the user can't close one, and the layout isn't saved), its `Questionnaire` asks choice questions only (no free-text answers), and its `Sidebar` items have no icons.
- GPUI has no CSS engine, so selectors, stylesheets, transitions, filters and gradients are ignored.
- Text inside a paragraph lays out as a wrapping row of text runs, not as true inline text flow.

## Contributing

See [DEV.md](DEV.md) for building, testing and releasing kyo-gpui and kyo-gpui-kit.

## License

Apache-2.0, like GPUI. The jars and example binaries contain GPUI and the Rust crates it uses, and kyo-gpui-kit also gpui-component's Lucide icons; their licenses are in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md), which each jar carries as `META-INF/THIRD_PARTY_LICENSES.md`.
