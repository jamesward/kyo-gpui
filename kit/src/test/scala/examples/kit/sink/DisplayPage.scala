package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** Alerts, badges, separators, loading indicators, keys, links, avatars, breadcrumbs, description lists, empty states and group
  * boxes.
  */
object DisplayPage extends Page("Display"):

    private val crumbs = Chunk("Home", "Guides", "Install")

    def view(using Frame): View < (Async & Scope) =
        for
            bannerShown <- Signal.initRef(true)
            unread      <- Signal.initRef(3)
            crumb       <- Signal.initRef(crumbs.size - 1)
            linkClicks  <- Signal.initRef(0)
            projects    <- Signal.initRef(0)
        yield page(
            View.when(bannerShown)(Alert("A banner across the top; its close button hides it.").info.asBanner.onClose(bannerShown.set(false))),
            section("Alerts")(
                Alert("A default alert."),
                Alert("Your changes are synced.").title("Info").info,
                Alert("The build passed.").title("Success").success,
                Alert("The disk is almost full.").title("Warning").warning,
                Alert("The upload failed.").title("Error").error
            ),
            section("Badges, separators and loading")(
                Row(
                    Badge(Button("Inbox"), unread),
                    Button("New message").onClick(unread.getAndUpdate(_ + 1)),
                    Button("Read all").onClick(unread.set(0)),
                    Badge(Button("Updates")).asDot.count(1),
                    Badge(Button("Many"), 150).max(99)
                ).gap(16),
                Separator(),
                Separator("or").asDashed,
                Row(Label("Left"), Separator().asVertical, Label("Right"), Separator().asVertical, Spinner(), Label("Loading...")).gap(12),
                Row(Skeleton(), Skeleton(width = 200, height = 12).asSecondary, Skeleton(width = 32, height = 32)).gap(12)
            ),
            section("Keys, links and avatars")(
                Row(Label("Search with"), Kbd("⌘K"), Label("or"), Kbd("Ctrl+K")).gap(6),
                Row(
                    Hyperlink("gpui-component on GitHub").href("https://github.com/longbridge/gpui-component"),
                    Hyperlink("Count this click").onClick(linkClicks.getAndUpdate(_ + 1)),
                    Label(linkClicks.map(n => s"Link clicked $n times"))
                ).gap(16),
                Row(Avatar("Ada Lovelace"), Avatar("Grace Hopper"), Avatar("Alan Turing")).gap(8)
            ),
            section("Breadcrumb")(
                Breadcrumb(crumbs).onSelect(crumb.set),
                Label(crumb.map(i => crumbs.lift(i).fold("Nothing selected")(c => s"Selected: $c")))
            ),
            section("Description list")(
                DescriptionList(
                    "Name"    -> Label("kyo-gpui-kit"),
                    "License" -> Label("Apache-2.0"),
                    "Status"  -> Chip("Active").success,
                    "Widgets" -> Label("gpui-component")
                ).columns(2).asBordered
            ),
            section("Empty state")(
                View.reactive(projects)(n =>
                    if n == 0 then EmptyState("No projects yet").description("Create one to get started.")
                        .content(Button("New project").primary.onClick(projects.set(1)))
                    else Row(Label(s"$n project"), Button("Remove it").onClick(projects.set(0))).gap(8)
                )
            ),
            GroupBox("A group box")(Label("Views inside a titled frame."), Label("Such as a section of a form."))
        )

end DisplayPage
