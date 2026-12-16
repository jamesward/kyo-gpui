package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class DisplayTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(480, 360)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.nonEmpty)

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: AtomicRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "every display widget renders and lays out" in {
        val view = Column(
            Alert("Saved").title("Done").success,
            Badge(Button("Inbox")).count(3),
            Separator().label("or"),
            Spinner(),
            Skeleton(80, 12),
            Kbd("⌘K"),
            Hyperlink("Docs").href("https://example.com"),
            Avatar("Ada Lovelace"),
            Breadcrumb("Home", "Docs"),
            DescriptionList("Name" -> Label("Ada"), "Role" -> Label("Engineer")),
            EmptyState("No files").description("Upload one").content(Button("Upload")),
            GroupBox("Account")(Label("inside"))
        ).gap(4)
        show(view) { w =>
            val codes = Chunk(Code.Alert, Code.Badge, Code.Separator, Code.Spinner, Code.Skeleton, Code.Kbd, Code.Link, Code.Avatar,
                Code.Breadcrumb, Code.DescriptionList, Code.Empty, Code.GroupBox)
            w.await(s => codes.forall(c => laidOut(c)(s))).map { s =>
                assert(codes.forall(c => laidOut(c)(s)), codes.filterNot(c => laidOut(c)(s)).toString)
                assert(s.widgets(Code.Alert).head.props.get("title").contains("Done"))
                assert(s.widgets(Code.Alert).head.props.get("variant").contains("success"))
                // Child views render inside their widget.
                assert(s.labelled("Inbox").exists(_.bounds.nonEmpty))
                assert(s.labelled("Ada").exists(_.bounds.nonEmpty))
                assert(s.labelled("inside").exists(_.bounds.nonEmpty))
                assert(s.labelled("Upload").exists(_.bounds.nonEmpty))
            }
        }
    }

    "a badge's count follows its signal" in {
        Signal.initRef(1).map { n =>
            show(Badge(Label("Mail")).count(n)) { w =>
                for
                    s0 <- w.await(_.widgets(Code.Badge).exists(_.props.get("count").contains("1")))
                    _  <- n.set(5)
                    s1 <- w.await(_.widgets(Code.Badge).exists(_.props.get("count").contains("5")))
                yield assert(s1.widgets(Code.Badge).head.props.get("count").contains("5"))
            }
        }
    }

    "clicking a link runs its handler" in {
        for
            clicks <- AtomicInt.init
            n <- show(Hyperlink("Open").onClick(clicks.incrementAndGet)) { w =>
                w.await(laidOut(Code.Link)).map(s => w.click(s.widgets(Code.Link).head)).andThen(
                    Loop(0)(i => clicks.get.map(c => if c > 0 || i > 500 then Loop.done(c) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))
                )
            }
        yield assert(n == 1)
    }

    "clicking a breadcrumb item reports its index" in {
        for
            picked <- AtomicRef.init(-1)
            i <- show(Breadcrumb("Home", "Docs", "Install").onSelect(picked.set)) { w =>
                for
                    s <- w.await(laidOut(Code.Breadcrumb))
                    b = s.widgets(Code.Breadcrumb).head.bounds.get
                    // The first item starts at the left edge.
                    _ <- w.clickAt(b.x + 8, b.centerY)
                    i <- until(picked)(_ >= 0)
                yield i
            }
        yield assert(i == 0)
    }

    "an alert's close button runs onClose" in {
        for
            closed <- AtomicRef.init(false)
            done <- show(Alert("Heads up").title("Note").onClose(closed.set(true))) { w =>
                for
                    s <- w.await(laidOut(Code.Alert))
                    b = s.widgets(Code.Alert).head.bounds.get
                    // The close button sits at the top right, inside the padding.
                    _ <- w.clickAt(b.right - 20, b.y + 20)
                    c <- until(closed)(identity)
                yield c
            }
        yield assert(done)
    }

end DisplayTest
