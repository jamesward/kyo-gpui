package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A plan, chosen with the radio group here and the select on the Forms page. */
enum Plan derives CanEqual:
    case Free, Pro, Team

/** Radio groups, ratings, pagination, sliders, nested tabs, collapsibles and accordions. */
object ControlsPage extends Page("Controls"):

    def view(using Frame): View < (Async & Scope) =
        for
            plan     <- Signal.initRef(Plan.Pro)
            stars    <- Signal.initRef(3)
            pageNo   <- Signal.initRef(1)
            volume   <- Signal.initRef(40.0)
            inner    <- Signal.initRef(0)
            detailed <- Signal.initRef(false)
            open     <- Signal.initRef(Set(0))
        yield page(
            section("Radio group")(
                RadioGroup(plan)(Plan.values.map(p => p.toString -> p).toSeq*).asHorizontal,
                Label(plan.map(p => s"Plan: $p"))
            ),
            section("Rating")(
                Rating(stars),
                Label(stars.map(n => s"$n of 5 stars"))
            ),
            section("Pagination")(
                Pagination(pageNo, 12),
                Label(pageNo.map(p => s"Page $p of 12"))
            ),
            section("Slider moving a progress bar")(
                Slider(volume).range(0, 100).step(5),
                Progress(volume.map(_ / 100)),
                Label(volume.map(v => s"Volume ${v.round}"))
            ),
            section("Tabs")(
                Tabs(inner)("Overview" -> Label("The overview panel."), "Details" -> Label("The details panel.")).segmented,
                Label(inner.map(i => s"Inner tab ${i + 1}"))
            ),
            section("Collapsible")(
                Collapsible(detailed, Label(detailed.map(o => if o then "Hide details" else "Show details")), Label("The details, shown."))
            ),
            section("Accordion")(
                Accordion(open)(
                    "What is kyo-gpui-kit?" -> Label("gpui-component widgets for kyo apps."),
                    "Does it need a GPU?"   -> Label("GPUI renders on the GPU, or a software renderer."),
                    "Can several open?"     -> Label("Yes, with asMultiple.")
                ).asMultiple,
                Label(open.map(s => s"Open panels: ${s.toSeq.sorted.map(_ + 1).mkString(", ")}"))
            )
        )

end ControlsPage
