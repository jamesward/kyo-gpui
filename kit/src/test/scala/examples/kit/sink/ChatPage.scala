package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A chat message, a row of the conversation. */
final case class Message(id: Int, text: String, mine: Boolean) derives CanEqual

/** A conversation in a message scroller with a composer, bubble variants, attachments and chat markers. */
object ChatPage extends Page("Chat"):

    private def render(m: Message): View =
        val bubble  = ChatBubble(m.text)
        val message = if m.mine then ChatMessage(bubble.atEnd).atEnd else ChatMessage(bubble.variant(BubbleVariant.Secondary))
        message.avatar(Avatar(if m.mine then "You" else "Ada Lovelace")).header(Label(if m.mine then "You" else "Ada"))

    def view(using Frame): View < (Async & Scope) =
        for
            messages <- Signal.initRef(Chunk(Message(0, "Hello! How is the kitchen sink?", false), Message(1, "Every component is in it.", true)))
            draft    <- Signal.initRef("")
            status   <- Signal.initRef(AttachmentStatus.Uploading)
            progress <- Signal.initRef(0.3)
            thinking <- Signal.initRef(true)
            opened   <- Signal.initRef(0)
        yield
            val send: Unit < Sync = draft.get.map { text =>
                if text.trim.isEmpty then Kyo.unit
                else messages.getAndUpdate(all => all :+ Message(all.size, text, true)).andThen(draft.set(""))
            }
            page(
                section("Message scroller")(
                    MessageScroller(messages)(render).height(260),
                    Row(Input(draft).placeholder("Write a message"), Button("Send").primary.onClick(send)).gap(8)
                ),
                section("Bubble variants")(
                    Row(BubbleVariant.values.toSeq.map(v => ChatBubble(v.toString).variant(v): View)*).gap(8)
                ),
                section("Attachments")(
                    Attachment("report.pdf").description("2.4 MB").status(status).progress(progress)
                        .onClick(opened.getAndUpdate(_ + 1)).onRemove(status.set(AttachmentStatus.Pending))
                        .onRetry(status.set(AttachmentStatus.Uploading)),
                    Attachment("broken.zip").description("Upload failed").status(AttachmentStatus.Failed).onRetry(Kyo.unit),
                    Row(
                        Button("Advance the upload").onClick(progress.getAndUpdate(p => (p + 0.2).min(1)).map(p =>
                            if p >= 0.99 then status.set(AttachmentStatus.Complete) else Kyo.unit
                        )),
                        Button("Fail it").onClick(status.set(AttachmentStatus.Failed)),
                        Label(opened.map(n => s"Opened $n times"))
                    ).gap(8)
                ),
                section("Chat markers")(
                    ChatMarker("Ada joined the chat"),
                    ChatMarker("Today").variant(MarkerVariant.Separator).align(MarkerAlign.Center),
                    ChatMarker("Searching the web").variant(MarkerVariant.Border).loading(thinking),
                    ChatMarker("Thinking").loading(thinking).withShimmer,
                    Switch(thinking).label("Loading")
                )
            )

end ChatPage
