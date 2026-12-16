package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class ChatTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(640, 480)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.exists(b => b.width > 0 && b.height > 0))

    private def shown(texts: String*)(s: Snapshot): Boolean = texts.forall(t => s.labelled(t).exists(_.bounds.nonEmpty))

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "a message lays out its avatar, header, bubble and footer, and the user's own sits at the end" in {
        val view = Column(
            ChatMessage(ChatBubble("Hello there").variant(BubbleVariant.Secondary)).avatar(Label("AB")).header(Label("Ada")).footer(Label("10:02")),
            ChatMessage(ChatBubble("Hi Ada").atEnd).atEnd
        ).padding(8).gap(8)
        show(view) { w =>
            w.await(shown("AB", "Ada", "Hello there", "10:02", "Hi Ada")).map { s =>
                val (theirs, mine) = (s.labelled("Hello there").get.bounds.get, s.labelled("Hi Ada").get.bounds.get)
                assert(mine.x > theirs.x, s"the user's bubble at $mine, theirs at $theirs")
                assert(s.labelled("Ada").get.bounds.get.y < theirs.y)
                assert(s.widgets(Code.ChatBubble).head.props.get("variant").contains("secondary"))
            }
        }
    }

    "an attachment follows its status and progress, and clicking it runs onClick" in {
        for
            status   <- Signal.initRef(AttachmentStatus.Uploading)
            progress <- Signal.initRef(0.25)
            clicked  <- Signal.initRef(false)
            r <- show(Column(Attachment("report.pdf").description("2 MB").status(status).progress(progress).onClick(clicked.set(true))).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Attachment))
                    _  <- progress.set(1)
                    _  <- status.set(AttachmentStatus.Complete)
                    // Status and progress follow separate signals, so wait for both.
                    s1 <- w.await(_.widgets(Code.Attachment).exists(a =>
                        a.props.get("status").contains("complete") && a.props.get("progress").contains("100.0")
                    ))
                    b = s1.widgets(Code.Attachment).head.bounds.get
                    // The card is a fixed-width chip at the start of the row.
                    _ <- w.clickAt(b.x + 40, b.centerY)
                    c <- until(clicked)(identity)
                yield
                    val a = s0.widgets(Code.Attachment).head
                    assert(a.text == "report.pdf" && a.props.get("status").contains("uploading") && a.props.get("progress").contains("25.0"))
                    assert(s1.widgets(Code.Attachment).head.props.get("progress").contains("100.0"))
                    assert(c, "clicked the card")
            }
        yield r
    }

    "a message scroller shows its messages and the newest one as it arrives" in {
        Signal.initRef(Chunk.from((1 to 20).map(i => s"message $i"))).map { messages =>
            show(MessageScroller(messages)(m => ChatMessage(ChatBubble(m))).height(240)) { w =>
                for
                    s0 <- w.await(s => laidOut(Code.MessageScroller)(s) && shown("message 20")(s))
                    _  <- messages.updateAndGet(_.append("message 21"))
                    s1 <- w.await(shown("message 21"))
                yield
                    val box = s1.widgets(Code.MessageScroller).head.bounds.get
                    assert(s0.labelled("message 1").forall(_.bounds.forall(_.bottom <= box.y + 1)), "the oldest is scrolled out of view")
                    assert(s1.labelled("message 21").flatMap(_.bounds).exists(_.bottom <= box.bottom + 1), "the newest is in view")
            }
        }
    }

end ChatTest
