package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code
import kyo.gpui.runtime.Rect

class LayoutTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.nonEmpty)

    private def shown(texts: String*)(s: Snapshot): Boolean = texts.forall(t => s.labelled(t).exists(_.bounds.nonEmpty))

    private def at(s: Snapshot, text: String): Rect = s.labelled(text).flatMap(_.bounds).getOrElse(Rect(-1, -1, 0, 0))

    private def bounds(s: Snapshot, code: Int): Rect = s.widgets(code).head.bounds.get

    private def value(code: Int)(s: Snapshot): String = s.widgets(code).headOption.fold("")(_.value)

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "a resizable group lays its panels out at their sizes, follows its ref, and a drag on the handle resizes them" in {
        Signal.initRef(Chunk(200.0, 440.0)).map { sizes =>
            show(Resizable(ResizablePanel(Label("left pane")), ResizablePanel(Label("right pane"))).withSizes(sizes)) { w =>
                for
                    s0 <- w.await(shown("left pane", "right pane"))
                    _  <- sizes.set(Chunk(400.0, 240.0))
                    s1 <- w.await(s => at(s, "right pane").x > 390)
                    // The handle is on the boundary between the panels.
                    y = bounds(s1, Code.Resizable).centerY
                    _      <- w.dragAt(400, y, 300, y)
                    dragged <- until(sizes)(_.headOption.exists(_ < 350))
                yield
                    assert(Math.abs(at(s0, "right pane").x - 200) < 20, s"right pane at ${at(s0, "right pane")}")
                    assert(dragged.headOption.exists(_ < 350), s"dragged the handle 100px left; sizes are $dragged")
            }
        }
    }

    "a stepper shows its steps, follows its ref, and clicking a step sets it" in {
        Signal.initRef(0).map { step =>
            show(Stepper(step)(Label("Cart"), Label("Ship"), Label("Pay"))) { w =>
                for
                    s0 <- w.await(shown("Cart", "Ship", "Pay"))
                    _  <- step.set(1)
                    _  <- w.await(value(Code.Stepper)(_) == "1")
                    b = at(s0, "Pay")
                    _ <- w.clickAt(b.centerX, b.centerY)
                    v <- until(step)(_ == 2)
                yield assert(v == 2)
            }
        }
    }

    "a carousel shows its slide, follows its ref, and its next button moves on" in {
        Signal.initRef(0).map { slide =>
            show(Carousel(slide)(Label("slide one"), Label("slide two"), Label("slide three")).height(160)) { w =>
                for
                    s0 <- w.await(shown("slide one"))
                    _  <- slide.set(2)
                    _  <- w.await(value(Code.Carousel)(_) == "2")
                    _  <- slide.set(0)
                    _  <- w.await(value(Code.Carousel)(_) == "0")
                    b = bounds(s0, Code.Carousel)
                    // The next button sits to the right of the slides, in the middle.
                    _ <- w.clickAt(b.right - 24, b.y + 80)
                    v <- until(slide)(_ == 1)
                yield assert(v == 1, s"clicked next; slide is $v")
            }
        }
    }

    "a form lays out its labelled fields, with an error that follows a signal" in {
        Signal.initRef("").map { error =>
            val form = Form(
                FormField("Name", Label("name field")).asRequired,
                FormField("Email", Label("email field")).description("We never share it").error(error)
            ).footer(Button("Save"))
            show(form) { w =>
                for
                    s0 <- w.await(shown("name field", "email field", "Save"))
                    _  <- error.set("Not an address")
                    s1 <- w.await(_.widgets(Code.Form).exists(_.props.get("error.1").contains("Not an address")))
                yield assert(at(s0, "name field").y < at(s0, "email field").y)
            }
        }
    }

    "a toolbar shows its buttons, and they run their actions" in {
        Signal.initRef(0).map { clicks =>
            show(Toolbar(Button("Bold").onClick(clicks.updateAndGet(_ + 1)), Separator().asVertical, Button("Italic"))) { w =>
                for
                    s <- w.await(shown("Bold", "Italic"))
                    b = at(s, "Bold")
                    _ <- w.clickAt(b.centerX, b.centerY)
                    n <- until(clicks)(_ == 1)
                yield
                    assert(at(s, "Bold").x < at(s, "Italic").x)
                    assert(n == 1)
            }
        }
    }

    "a status bar pins its left and right items to its ends" in {
        show(StatusBar(Label("Ready")).left(Label("Ln 1")).right(Label("UTF-8"))) { w =>
            w.await(shown("Ready", "Ln 1", "UTF-8")).map { s =>
                assert(at(s, "Ln 1").x < at(s, "Ready").x && at(s, "Ready").x < at(s, "UTF-8").x)
                assert(at(s, "UTF-8").right > 560, s"right item at ${at(s, "UTF-8")}")
            }
        }
    }

    "a title bar shows its children at the top" in {
        show(Column(TitleBar(Label("My App")), Label("body"))) { w =>
            w.await(shown("My App", "body")).map(s => assert(at(s, "My App").y < at(s, "body").y))
        }
    }

    "a scroll area scrolls its content" in {
        val rows = Column((0 until 30).map(i => Label(s"row $i"))*)
        show(ScrollArea(rows).height(120)) { w =>
            for
                s0 <- w.await(shown("row 0"))
                b = bounds(s0, Code.ScrollArea)
                _  <- w.scrollAt(b.centerX, b.centerY, -200)
                s1 <- w.await(s => at(s, "row 0").y < at(s0, "row 0").y - 100)
            yield assert(at(s1, "row 0").y < b.y)
        }
    }

    "a grid layout places its items by their areas, follows its ref, and a drag moves an item" in {
        Signal.initRef(Chunk(GridArea(0, 0, 6, 2), GridArea(6, 0, 6, 2))).map { areas =>
            show(GridLayout(areas)(Label("revenue"), Label("orders")).asEditable) { w =>
                for
                    s0 <- w.await(shown("revenue", "orders"))
                    _  <- areas.set(Chunk(GridArea(0, 0, 6, 2), GridArea(0, 2, 6, 2)))
                    s1 <- w.await(s => at(s, "orders").y > at(s, "revenue").y + 20)
                    b = at(s1, "orders")
                    _     <- w.dragAt(b.x + 4, b.centerY, b.x + 404, b.centerY)
                    moved <- until(areas)(_.lift(1).exists(_.col > 0))
                yield
                    assert(Math.abs(at(s0, "orders").y - at(s0, "revenue").y) < 2, "side by side at first")
                    assert(moved.lift(1).exists(_.col > 0), s"dragged the second item right; areas are $moved")
            }
        }
    }

    "a sidebar shows its groups' items and its selection, and clicking an item selects it" in {
        for
            page     <- Signal.initRef("inbox")
            narrowed <- Signal.initRef(false)
            sidebar = Sidebar(page)(
                SidebarGroup("Mail")(SidebarItem("Inbox", "inbox"), SidebarItem("Sent", "sent")),
                SidebarGroup("Labels")(SidebarItem("Work", "work", SidebarItem("Urgent", "urgent")))
            ).header(Label("Acme Mail")).withCollapsed(narrowed).height(400)
            r <- show(Row(sidebar, Label("content"))) { w =>
                for
                    s0 <- w.await(s => shown("Acme Mail", "content")(s) && value(Code.Sidebar)(s) == "0")
                    _  <- page.set("urgent")
                    _  <- w.await(value(Code.Sidebar)(_) == "3")
                    sb = bounds(s0, Code.Sidebar)
                    h  = at(s0, "Acme Mail")
                    // The rows below the header: the "Mail" group's label, then Inbox, then Sent.
                    _ <- w.clickAt(sb.x + 60, h.bottom + 84)
                    v <- until(page)(_ == "sent")
                    // The toggle button is left of the header.
                    _ <- w.clickAt(h.x - 16, h.centerY)
                    c <- until(narrowed)(identity)
                    s1 <- w.await(s => at(s, "content").x < at(s0, "content").x - 100)
                yield
                    assert(v == "sent", s"clicked the second item; selected is $v")
                    assert(c)
            }
        yield r
    }

    "settings show the page on display, follow its ref, and choosing a page sets it" in {
        Signal.initRef(0).map { page =>
            val settings = Settings(page)(
                SettingsPage("General")(SettingsGroup("Appearance")(SettingsItem("Theme", Label("theme field")).description("Light or dark"))),
                SettingsPage("Editor")(SettingsGroup("Text")(SettingsItem("Font size", Label("font field"))))
            ).height(400)
            show(settings) { w =>
                for
                    s0 <- w.await(shown("theme field"))
                    _  <- page.set(1)
                    s1 <- w.await(s => shown("font field")(s) && !shown("theme field")(s))
                    b = bounds(s1, Code.Settings)
                    // The sidebar lists the pages under the search field: General, then Editor.
                    _ <- w.clickAt(b.x + 60, b.y + 68)
                    v <- until(page)(_ == 0)
                    s2 <- w.await(shown("theme field"))
                yield assert(v == 0, s"clicked the first page; page is $v")
            }
        }
    }

    "a dock area shows its center and side panels, and clicking a tab shows its panel" in {
        val dock = DockArea(
            DockPanel("Editor", Label("editor panel")),
            DockPanel("Preview", Label("preview panel")),
            DockPanel("Files", Label("files panel"), DockSide.Left)
        )
        show(dock) { w =>
            for
                s0 <- w.await(shown("editor panel", "files panel"))
                b = bounds(s0, Code.Dock)
                // The center's tab bar is above its panel: Editor, then Preview.
                _  <- w.clickAt(at(s0, "editor panel").x + 90, b.y + 16)
                s1 <- w.await(shown("preview panel"))
            yield
                assert(at(s0, "files panel").x < at(s0, "editor panel").x)
                assert(!shown("preview panel")(s0), "a tab that isn't active shows nothing")
                assert(!shown("editor panel")(s1))
        }
    }

    "a questionnaire asks its questions, follows its ref, and choosing sets it" in {
        for
            answers   <- Signal.initRef(Map.empty[Int, Set[Int]])
            submitted <- Signal.initRef(false)
            q = Questionnaire(answers)(
                Question("Favourite color?")("Red", "Blue"),
                Question("Pets?")("Cat", "Dog").asMultiple
            ).onSubmit(submitted.set(true))
            r <- show(q) { w =>
                for
                    s0 <- w.await(shown("Red", "Blue"))
                    b = at(s0, "Blue")
                    _ <- w.clickAt(b.centerX, b.centerY)
                    a <- until(answers)(_.get(0).contains(Set(1)))
                    _ <- answers.set(Map(0 -> Set(0)))
                    _ <- w.await(value(Code.Questionnaire)(_) == "0:0")
                yield assert(a == Map(0 -> Set(1)), s"chose Blue; answers are $a")
            }
        yield r
    }

end LayoutTest
