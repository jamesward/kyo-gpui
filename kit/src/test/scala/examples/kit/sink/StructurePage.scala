package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A mailbox folder, the sidebar's selection. */
enum Folder derives CanEqual:
    case Inbox, Sent, Archive, Work, Urgent

/** The sidebar, the settings, the dock area and the questionnaire. */
object StructurePage extends Page("Structure"):

    def view(using Frame): View < (Async & Scope) =
        for
            folder    <- Signal.initRef(Folder.Inbox)
            narrow    <- Signal.initRef(false)
            settings  <- Signal.initRef(0)
            autosave  <- Signal.initRef(true)
            fontSize  <- Signal.initRef(14.0)
            theme     <- Signal.initRef(Plan.Free)
            answers   <- Signal.initRef(Map.empty[Int, Set[Int]])
            submitted <- Signal.initRef(false)
        yield page(
            section("Sidebar")(
                Row(
                    Sidebar(folder)(
                        SidebarGroup("Mail")(SidebarItem("Inbox", Folder.Inbox), SidebarItem("Sent", Folder.Sent), SidebarItem("Archive", Folder.Archive)),
                        SidebarGroup("Labels")(SidebarItem("Work", Folder.Work, SidebarItem("Urgent", Folder.Urgent)))
                    ).header(Label("Acme Mail")).footer(Label("ada@example.com")).withCollapsed(narrow).height(300),
                    Column(
                        Label(folder.map(f => s"Showing $f")),
                        Label(narrow.map(n => if n then "The sidebar is collapsed" else "The sidebar is open"))
                    ).gap(8).padding(16)
                ).gap(8)
            ),
            section("Settings")(
                Settings(settings)(
                    SettingsPage("General")(
                        SettingsGroup("Saving")(SettingsItem("Autosave", Switch(autosave)).description("Save after every change"))
                    ),
                    SettingsPage("Editor")(
                        SettingsGroup("Text")(
                            SettingsItem("Font size", NumberInput(fontSize).range(8, 32)),
                            SettingsItem("Plan", Select(theme)(Plan.values.map(p => p.toString -> p).toSeq*))
                        )
                    )
                ).height(300)
            ),
            section("Dock area: drag the tabs")(
                DockArea(
                    DockPanel("Editor", Label("The editor, in the center")),
                    DockPanel("Preview", Label("The preview, another center tab")),
                    DockPanel("Files", Label("Files, docked left"), DockSide.Left),
                    DockPanel("Outline", Label("The outline, docked right"), DockSide.Right),
                    DockPanel("Terminal", Label("A terminal, docked below"), DockSide.Bottom)
                ).height(360)
            ),
            section("Questionnaire")(
                Questionnaire(answers)(
                    Question("Which do you use most?")("Scala", "Rust", "Kotlin").asRequired,
                    Question("Which platforms?")("Linux", "macOS", "Windows").asMultiple.description("Choose any")
                ).onSubmit(submitted.set(true)),
                Label(answers.map(a => s"Answers: ${a.toSeq.sortBy(_._1).map((q, cs) => s"${q + 1} -> ${cs.toSeq.sorted.mkString(",")}").mkString("; ")}")),
                Label(submitted.map(s => if s then "Submitted" else "Not submitted"))
            )
        )

end StructurePage
