package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class OverlaysTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def shown(text: String)(s: Snapshot): Boolean  = s.labelled(text).exists(_.bounds.nonEmpty)
    private def hidden(text: String)(s: Snapshot): Boolean = !shown(text)(s)

    "a dialog shows its body and footer while its ref is true" in {
        Signal.initRef(false).map { open =>
            show(Column(Button("Open").onClick(open.set(true)), Dialog(open, "Confirm", Label("Are you sure?")).footer(Button("OK")))) { w =>
                for
                    s0 <- w.await(_.labelled("Open").exists(_.bounds.nonEmpty))
                    _  <- w.click(s0.labelled("Open").get)
                    s1 <- w.await(shown("Are you sure?"))
                    _  <- open.set(false)
                    s2 <- w.await(hidden("Are you sure?"))
                yield
                    assert(hidden("Are you sure?")(s0))
                    assert(shown("Are you sure?")(s1) && shown("OK")(s1))
                    assert(hidden("Are you sure?")(s2))
            }
        }
    }

    "a sheet shows its body while its ref is true" in {
        Signal.initRef(false).map { open =>
            show(Sheet(open, "Settings", Label("sheet body")).side(SheetSide.Left)) { w =>
                for
                    s0 <- w.await(_.widgets(Code.Sheet).nonEmpty)
                    _  <- open.set(true)
                    s1 <- w.await(shown("sheet body"))
                    _  <- open.set(false)
                    s2 <- w.await(hidden("sheet body"))
                yield
                    assert(hidden("sheet body")(s0))
                    assert(shown("sheet body")(s1))
                    assert(hidden("sheet body")(s2))
            }
        }
    }

    "a popover shows its content while its ref is true" in {
        Signal.initRef(false).map { open =>
            show(Popover(open, "More", Label("popover content"))) { w =>
                for
                    s0 <- w.await(_.widgets(Code.Popover).exists(_.bounds.nonEmpty))
                    _  <- open.set(true)
                    s1 <- w.await(shown("popover content"))
                yield
                    assert(hidden("popover content")(s0))
                    assert(shown("popover content")(s1))
            }
        }
    }

    "tooltips, hover cards, menus and notifications render" in {
        Signal.initRef(Chunk.empty[Note]).map { notes =>
            val view = Column(
                Tooltip("Saves the file")(Button("Save")),
                HoverCard(Label("hover me"), Label("card")),
                DropdownMenu("File")(MenuItem("Open")(Kyo.unit), MenuItem.Separator, MenuItem("Quit")(Kyo.unit)),
                ContextMenu(Label("right-click me"))(MenuItem("Copy")(Kyo.unit)),
                Notifications(notes)
            )
            show(view) { w =>
                for
                    s0 <- w.await(s => shown("Save")(s) && shown("hover me")(s) && shown("right-click me")(s))
                    _  <- notes.set(Chunk(Note("Saved", kind = NoteKind.Success)))
                    s1 <- w.await(_.widgets(Code.Notifications).exists(_.props.get("count").contains("1")))
                yield
                    assert(s0.widgets(Code.DropdownMenu).exists(_.bounds.nonEmpty))
                    assert(s1.widgets(Code.Notifications).head.props.get("note.0.message").contains("Saved"))
            }
        }
    }

end OverlaysTest
