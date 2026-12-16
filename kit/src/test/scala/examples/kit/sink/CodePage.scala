package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** The code editor, the diff of its text against where it started, and Markdown. */
object CodePage extends Page("Code & text"):

    private val original =
        """object Hello:
          |    def main(args: Array[String]): Unit =
          |        println("Hello")
          |""".stripMargin

    private val readme =
        """## Markdown
          |
          |Rendered with **bold**, *italic*, `code` and [a link](https://getkyo.io).
          |
          |- Lists
          |- And code blocks:
          |
          |```scala
          |val greeting = "Hello, kyo!"
          |```
          |""".stripMargin

    def view(using Frame): View < (Async & Scope) =
        for
            code      <- Signal.initRef(original)
            language  <- Signal.initRef("scala")
            split     <- Signal.initRef(false)
            lastLink  <- Signal.initRef(Maybe.empty[String])
        yield page(
            section("Code editor: edit it, and the diff below follows")(
                Row(
                    Button("Scala").onClick(language.set("scala")),
                    Button("Plain text").onClick(language.set("")),
                    Button("Reset").onClick(code.set(original)),
                    Label(code.map(c => s"${c.linesIterator.size} lines"))
                ).gap(8),
                CodeEditor(code).language(language).height(180),
                CodeEditor(code).language("scala").asReadOnly.withoutLineNumbers.height(100)
            ),
            section("Diff view")(
                Switch(split).label("Side by side"),
                View.reactive(split)(s =>
                    val diff = DiffView(original, code).path("Hello.scala").height(220)
                    if s then diff.asSplit else diff
                )
            ),
            section("Markdown")(
                Markdown(readme).onLink(url => lastLink.set(Present(url))),
                Label(lastLink.map(_.fold("No link clicked")(url => s"Clicked $url")))
            )
        )

end CodePage
