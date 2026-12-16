package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** The command menu and palette, the shimmer text, the copy button and the live region. */
object CommandsPage extends Page("Commands & misc"):

    def view(using Frame): View < (Async & Scope) =
        for
            ran     <- Signal.initRef("nothing yet")
            palette <- Signal.initRef(false)
            copies  <- Signal.initRef(0)
            count   <- Signal.initRef(0)
        yield
            val commands = Chunk(
                PaletteCommand("New file")(ran.set("New file")).group("File"),
                PaletteCommand("Open file")(ran.set("Open file")).group("File").keywords("load"),
                PaletteCommand("Toggle theme")(ran.set("Toggle theme")).group("View").keywords("dark", "light"),
                PaletteCommand("Zoom in")(ran.set("Zoom in")).group("View")
            )
            page(
                section("Command menu: type to filter, Enter runs")(
                    CommandMenu(commands).height(200).onCancel(ran.set("cancelled")),
                    Label(ran.map(r => s"Ran: $r"))
                ),
                section("Command palette")(
                    Button("Open the command palette").primary.onClick(palette.set(true)),
                    CommandPalette(palette, commands)
                ),
                section("Shimmer text")(ShimmerText("Thinking...")),
                section("Copy button")(
                    Row(
                        Label("kyo-gpui-kit"),
                        CopyButton("kyo-gpui-kit").label("Copy").tooltip("Copy to the clipboard").onCopied(copies.getAndUpdate(_ + 1))
                    ).gap(8),
                    Label(copies.map(n => s"Copied $n times"))
                ),
                section("Live region")(
                    Button("Count").onClick(count.getAndUpdate(_ + 1)),
                    LiveRegion(count.map(n => s"Counted to $n")),
                    LiveRegion(count.map(n => if n >= 5 then "Five or more!" else "")).asAssertive
                )
            )

end CommandsPage
