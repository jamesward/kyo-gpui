package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class MiscTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.exists(b => b.width > 0 && b.height > 0))

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "command reports parse" in {
        import Commands.Report.*
        assert(Commands.Report.parse("run 2").contains(Run(2)))
        assert(Commands.Report.parse("cancel").contains(Cancel))
        assert(Commands.Report.parse("open false").contains(Open(false)))
        assert(Commands.Report.parse("run x").isEmpty)
        val props = Commands.props(Chunk(PaletteCommand("Save")(()).group("File").keywords("write", "store")), "Search", 200).toMap
        assert(props.get("item.0").contains("Save") && props.get("group.0").contains("File") && props.get("keywords.0").contains("write store"))
    }

    "a command menu filters as the user types, and Enter runs the highlighted command" in {
        Signal.initRef("").map { ran =>
            val menu = CommandMenu(
                PaletteCommand("Open file")(ran.set("open")).group("File"),
                PaletteCommand("Save file")(ran.set("save")).group("File"),
                PaletteCommand("Toggle theme")(ran.set("theme")).keywords("dark", "light")
            )
            show(Column(menu).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.CommandMenu))
                    b = s0.widgets(Code.CommandMenu).head.bounds.get
                    _ <- w.clickAt(b.centerX, b.y + 16)
                    _ <- w.typeText("dark")
                    _ <- w.press("enter")
                    v <- until(ran)(_.nonEmpty)
                yield assert(v == "theme", s"searched for a keyword and pressed Enter; ran '$v'")
            }
        }
    }

    "a command palette opens with its ref, and running a command closes it" in {
        for
            open <- Signal.initRef(false)
            ran  <- Signal.initRef("")
            r <- show(CommandPalette(open)(PaletteCommand("Save")(ran.set("save")), PaletteCommand("Quit")(ran.set("quit")))) { w =>
                for
                    _ <- w.await(_.widgets(Code.CommandPalette).nonEmpty)
                    _ <- open.set(true)
                    _ <- w.await(_.widgets(Code.CommandPalette).exists(_.value == "true"))
                    _ <- Async.sleep(100.millis)
                    _ <- w.typeText("qu")
                    _ <- w.press("enter")
                    v <- until(ran)(_.nonEmpty)
                    o <- until(open)(!_)
                yield
                    assert(v == "quit", s"typed 'qu' and pressed Enter; ran '$v'")
                    assert(!o, "running a command closes the palette")
            }
        yield r
    }

    "a copy button copies its text and runs onCopied" in {
        Signal.initRef(false).map { copied =>
            show(Row(CopyButton("secret").label("Copy").onCopied(copied.set(true))).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.CopyButton))
                    _  <- w.click(s0.widgets(Code.CopyButton).head)
                    c  <- until(copied)(identity)
                yield assert(c, "clicked the copy button")
            }
        }
    }

    "shimmering text, live regions and markers lay out and follow their text" in {
        for
            status  <- Signal.initRef("Saving...")
            loading <- Signal.initRef(true)
            r <- show(Column(
                ShimmerText("Thinking"),
                LiveRegion(status).asAssertive,
                ChatMarker("Searching").variant(MarkerVariant.Separator).align(MarkerAlign.Center).loading(loading).withShimmer
            ).padding(8)) { w =>
                for
                    s0 <- w.await(s => Chunk(Code.ShimmerText, Code.LiveRegion, Code.ChatMarker).forall(laidOut(_)(s)))
                    _  <- status.set("Saved")
                    _  <- loading.set(false)
                    s1 <- w.await(s => s.widgets(Code.LiveRegion).exists(_.text == "Saved") && s.widgets(Code.ChatMarker).exists(_.props.get("loading").contains("false")))
                yield
                    assert(s0.widgets(Code.ShimmerText).head.text == "Thinking")
                    assert(s0.widgets(Code.ChatMarker).head.props.get("variant").contains("separator"))
                    assert(laidOut(Code.LiveRegion)(s1))
            }
        yield r
    }

end MiscTest
