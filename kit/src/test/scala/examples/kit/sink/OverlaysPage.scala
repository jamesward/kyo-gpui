package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** Tooltips, popovers, hover cards, menus, the dialog, the sheet and notifications. */
object OverlaysPage extends Page("Overlays"):

    def view(using Frame): View < (Async & Scope) =
        for
            popover <- Signal.initRef(false)
            dialog  <- Signal.initRef(false)
            sheet   <- Signal.initRef(false)
            action  <- Signal.initRef("none yet")
            notes   <- Signal.initRef(Chunk.empty[Note])
        yield
            def did(name: String): Unit < Sync = action.set(name)
            def notify(kind: NoteKind): Unit < Sync =
                notes.getAndUpdate(all => all :+ Note(s"Notification ${all.size + 1}", Present(kind.toString), kind)).unit
            page(
                section("Tooltip, popover and hover card")(
                    Row(
                        Tooltip("Saves the document")(Button("Hover for a tooltip")),
                        Popover(popover, "Open a popover", Column(Label("A floating panel."), Button("Close it").onClick(popover.set(false))).gap(8)),
                        HoverCard(Chip("Hover for a card").info, Column(Label("Ada Lovelace"), Label("Wrote the first program.")).gap(4))
                    ).gap(16)
                ),
                section("Menus")(
                    Row(
                        DropdownMenu("File")(
                            MenuItem("New")(did("New")),
                            MenuItem("Open")(did("Open")),
                            MenuItem.Separator,
                            MenuItem("Quit")(did("Quit"))
                        ),
                        ContextMenu(Chip("Right-click me"))(MenuItem("Copy")(did("Copy")), MenuItem("Paste")(did("Paste")))
                    ).gap(16),
                    Label(action.map(a => s"Last menu action: $a"))
                ),
                section("Dialog and sheet")(
                    Row(
                        Button("Open the dialog").primary.onClick(dialog.set(true)),
                        Button("Open the sheet").onClick(sheet.set(true))
                    ).gap(8),
                    Dialog(dialog, "Delete the file?", Label("This can't be undone."))
                        .footer(Row(
                            Button("Cancel").onClick(dialog.set(false)),
                            Button("Delete").danger.onClick(did("Delete").andThen(dialog.set(false)))
                        ).gap(8)),
                    Sheet(sheet, "Settings", Column(Label("A panel from the right."), Button("Done").onClick(sheet.set(false))).gap(8))
                ),
                section("Notifications")(
                    Row(
                        Button("Notify").onClick(notify(NoteKind.Info)),
                        Button("Success").onClick(notify(NoteKind.Success)),
                        Button("Warning").onClick(notify(NoteKind.Warning)),
                        Button("Error").onClick(notify(NoteKind.Error))
                    ).gap(8),
                    Label(notes.map(n => s"${n.size} notifications pushed")),
                    Notifications(notes)
                )
            )

end OverlaysPage
