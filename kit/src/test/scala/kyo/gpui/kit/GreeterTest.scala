package kyo.gpui.kit

import examples.kit.Greeter
import kyo.*
import kyo.gpui.kit.KitHeadless.*

class GreeterTest extends KitTest:

    private def greeter[A](f: KitHeadless.Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(Greeter.width, Greeter.height)(Greeter.view)(f)

    /** Clicks the name input, so it has focus. */
    private def focusInput(w: KitHeadless.Window)(using Frame): Unit < Async =
        w.await(_.inputs.exists(_.bounds.nonEmpty)).map(s => w.click(s.inputs.head))

    "renders gpui-component widgets" in {
        greeter { w =>
            w.await(_.labelled("Shout").nonEmpty).map { s =>
                assert(s.widgetTexts == Chunk("What's your name?", "Clear", "Shout"), s.widgetTexts.toString)
                assert(s.inputs.size == 1)
            }
        }
    }

    "typing updates the SignalRef, which updates the label" in {
        greeter { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("Ada")
                s <- w.await(_.labelled("Hello, Ada!").nonEmpty)
            yield assert(s.labelled("Hello, Ada!").nonEmpty, s.widgetTexts.toString)
        }
    }

    "the input keeps focus and text while the label around it re-renders" in {
        greeter { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("A")
                _ <- w.await(_.labelled("Hello, A!").nonEmpty)
                _ <- w.typeText("da")
                s <- w.await(_.labelled("Hello, Ada!").nonEmpty)
            yield assert(s.labelled("Hello, Ada!").nonEmpty, s.widgetTexts.toString)
        }
    }

    "setting the SignalRef replaces the input's text" in {
        greeter { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("ada")
                s <- w.await(_.labelled("Hello, ada!").nonEmpty)
                _ <- w.click(s.labelled("Shout").getOrElse(throw new AssertionError("no Shout button")))
                _ <- w.await(_.labelled("Hello, ADA!").nonEmpty)
                // The input now holds ADA: typing appends to it.
                _ <- focusInput(w)
                _ <- w.typeText("!")
                s <- w.await(_.labelled("Hello, ADA!!").nonEmpty)
            yield assert(s.labelled("Hello, ADA!!").nonEmpty, s.widgetTexts.toString)
        }
    }

end GreeterTest
