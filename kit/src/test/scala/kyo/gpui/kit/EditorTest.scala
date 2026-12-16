package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class EditorTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def widget(s: Snapshot, code: Int): Maybe[Snapshot] = Maybe.fromOption(s.widgets(code).headOption)

    private def laidOut(code: Int)(s: Snapshot): Boolean = widget(s, code).exists(_.bounds.exists(b => b.width > 0 && b.height > 0))

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "a code editor follows its ref and language, and typing sets the ref" in {
        for
            code     <- Signal.initRef("val x = 1")
            language <- Signal.initRef("scala")
            r <- show(Column(CodeEditor(code).language(language).height(160)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.CodeEditor))
                    _  <- code.set("fn main() {}")
                    _  <- language.set("rust")
                    s1 <- w.await(s => widget(s, Code.CodeEditor).exists(e => e.value == "fn main() {}" && e.props.get("language").contains("rust")))
                    b = s1.widgets(Code.CodeEditor).head.bounds.get
                    _ <- w.clickAt(b.right - 20, b.y + 12)
                    _ <- w.typeText("//")
                    v <- until(code)(_.contains("//"))
                yield
                    assert(widget(s0, Code.CodeEditor).exists(_.value == "val x = 1"))
                    assert(widget(s0, Code.CodeEditor).exists(_.props.get("line_numbers").contains("true")))
                    assert(v.startsWith("fn main() {}") && v.contains("//"), s"typed at the end of the line; ref is $v")
            }
        yield r
    }

    "a read-only code editor ignores typing" in {
        Signal.initRef("fixed").map { code =>
            show(Column(CodeEditor(code).asReadOnly.withoutLineNumbers.height(80)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.CodeEditor))
                    b = s0.widgets(Code.CodeEditor).head.bounds.get
                    _ <- w.clickAt(b.centerX, b.y + 12)
                    _ <- w.typeText("typed")
                    _ <- Async.sleep(200.millis)
                    v <- code.get
                yield assert(v == "fixed")
            }
        }
    }

    "a diff view lays out the diff of its texts and follows them" in {
        Signal.initRef("one\ntwo\nthree\n").map { modified =>
            show(Column(DiffView("one\n2\nthree\n", modified).path("numbers.txt").asSplit.height(200)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.DiffView))
                    _  <- modified.set("one\n")
                    s1 <- w.await(s => widget(s, Code.DiffView).exists(_.props.get("modified").contains("one\n")))
                yield
                    assert(widget(s0, Code.DiffView).exists(_.props.get("split").contains("true")))
                    assert(widget(s0, Code.DiffView).flatMap(_.bounds).exists(b => Math.abs(b.height - 200) < 1))
                    assert(laidOut(Code.DiffView)(s1))
            }
        }
    }

    "markdown follows its source, and with onLink a clicked link runs it with the URL" in {
        for
            source  <- Signal.initRef("[docs](https://getkyo.io)")
            clicked <- Signal.initRef("")
            r <- show(Column(Markdown(source).onLink(clicked.set)).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Markdown))
                    b = s0.widgets(Code.Markdown).head.bounds.get
                    _   <- w.clickAt(b.x + 8, b.y + 8)
                    url <- until(clicked)(_.nonEmpty)
                    _   <- source.set("# Title\n\nSome *text*.")
                    s1  <- w.await(_.widgets(Code.Markdown).exists(_.text.startsWith("# Title")))
                yield
                    assert(url == "https://getkyo.io", s"clicked the link; got '$url'")
                    assert(laidOut(Code.Markdown)(s1))
            }
        yield r
    }

end EditorTest
