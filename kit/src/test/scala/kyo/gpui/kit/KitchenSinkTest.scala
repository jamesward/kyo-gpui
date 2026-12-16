package kyo.gpui.kit

import examples.kit.KitchenSink
import examples.kit.sink.*
import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class KitchenSinkTest extends KitTest:

    private def sink[A](f: (KitHeadless.Window, SignalRef[Int]) => A < (Async & Scope))(using Frame): A < Async =
        Signal.initRef(0).map(tab => KitHeadless.withView(KitchenSink.width, KitchenSink.height)(KitchenSink.showing(tab))(f(_, tab)))

    private def basics[A](f: KitHeadless.Window => A < (Async & Scope))(using Frame): A < Async = sink((w, _) => f(w))

    /** The inputs on the page on display: the other pages' inputs aren't laid out. */
    private def shownInputs(s: Snapshot): Chunk[Snapshot] = s.inputs.filter(_.bounds.nonEmpty)

    /** Clicks the name input, the first input of the Basics tab, so it has focus. */
    private def focusInput(w: KitHeadless.Window)(using Frame): Unit < Async =
        w.await(shownInputs(_).nonEmpty).map(s => w.click(shownInputs(s).head))

    private def shown(text: String)(s: Snapshot): Boolean = s.labelled(text).exists(_.bounds.nonEmpty)

    "renders the Basics tab's name input, greeting and buttons" in {
        basics { w =>
            w.await(shown("Shout")).map { s =>
                assert(Seq("What's your name?", "Clear", "Shout").forall(shown(_)(s)), s.widgetTexts.toString)
                assert(shownInputs(s).size == 1)
            }
        }
    }

    "typing updates the SignalRef, which updates the label" in {
        basics { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("Ada")
                s <- w.await(shown("Hello, Ada!"))
            yield assert(shown("Hello, Ada!")(s), s.widgetTexts.toString)
        }
    }

    "the input keeps focus and text while the label around it re-renders" in {
        basics { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("A")
                _ <- w.await(shown("Hello, A!"))
                _ <- w.typeText("da")
                s <- w.await(shown("Hello, Ada!"))
            yield assert(shown("Hello, Ada!")(s), s.widgetTexts.toString)
        }
    }

    "setting the SignalRef replaces the input's text" in {
        basics { w =>
            for
                _ <- focusInput(w)
                _ <- w.typeText("ada")
                s <- w.await(shown("Hello, ada!"))
                _ <- w.click(s.labelled("Shout").getOrElse(throw new AssertionError("no Shout button")))
                _ <- w.await(shown("Hello, ADA!"))
                // The input now holds ADA: typing appends to it.
                _ <- focusInput(w)
                _ <- w.typeText("!")
                s <- w.await(shown("Hello, ADA!!"))
            yield assert(shown("Hello, ADA!!")(s), s.widgetTexts.toString)
        }
    }

    /** Each page's widgets that take space, and those that take none (overlays while closed). */
    private val expected: Seq[(Page, Seq[Int], Seq[Int])] = Seq(
        (BasicsPage, Seq(Code.Label, Code.Button, Code.Input, Code.Checkbox, Code.Switch, Code.Tag, Code.Progress, Code.ScrollArea), Nil),
        (
            DisplayPage,
            Seq(Code.Alert, Code.Badge, Code.Separator, Code.Spinner, Code.Skeleton, Code.Kbd, Code.Link, Code.Avatar, Code.Breadcrumb,
                Code.DescriptionList, Code.Empty, Code.GroupBox),
            Nil
        ),
        (ControlsPage, Seq(Code.RadioGroup, Code.Rating, Code.Pagination, Code.Slider, Code.Tabs, Code.Collapsible, Code.Accordion), Nil),
        (
            OverlaysPage,
            Seq(Code.Tooltip, Code.Popover, Code.HoverCard, Code.DropdownMenu, Code.ContextMenu),
            Seq(Code.Dialog, Code.Sheet, Code.Notifications)
        ),
        (
            FormsPage,
            Seq(Code.Form, Code.Textarea, Code.NumberInput, Code.OtpInput, Code.Select, Code.Combobox, Code.ColorPicker, Code.Calendar,
                Code.DatePicker, Code.TimeField),
            Nil
        ),
        (DataPage, Seq(Code.ListView, Code.VirtualList, Code.TableView, Code.TreeView), Nil),
        (
            LayoutPage,
            Seq(Code.Resizable, Code.Stepper, Code.Carousel, Code.GridLayout, Code.Toolbar, Code.StatusBar, Code.TitleBar),
            Nil
        ),
        (StructurePage, Seq(Code.Sidebar, Code.Settings, Code.Dock, Code.Questionnaire), Nil),
        (
            ChartsPage,
            Seq(Code.LineChart, Code.AreaChart, Code.BarChart, Code.PieChart, Code.RadarChart, Code.CandlestickChart, Code.SankeyChart),
            Nil
        ),
        (CodePage, Seq(Code.CodeEditor, Code.DiffView, Code.Markdown), Nil),
        (ChatPage, Seq(Code.MessageScroller, Code.ChatMessage, Code.ChatBubble, Code.Attachment, Code.ChatMarker), Nil),
        (CommandsPage, Seq(Code.CommandMenu, Code.ShimmerText, Code.CopyButton, Code.LiveRegion), Seq(Code.CommandPalette))
    )

    "every page is checked" in {
        assert(expected.map(_._1) == KitchenSink.pages.toSeq)
    }

    "each tab lays out its page's components" in {
        sink { (w, tab) =>
            Kyo.foreach(Chunk.from(expected.zipWithIndex)) { case ((page, sized, unsized), i) =>
                def missing(s: Snapshot): Seq[Int] =
                    sized.filterNot(code => s.widgets(code).exists(_.bounds.exists(b => b.width > 0 && b.height > 0))) ++
                        unsized.filterNot(code => s.widgets(code).nonEmpty)
                for
                    _ <- tab.set(i)
                    s <- w.await(s => s.widgets(Code.Tabs).headOption.exists(_.value == i.toString) && missing(s).isEmpty)
                yield assert(missing(s).isEmpty, s"the ${page.title} tab lays out none of widgets ${missing(s).mkString(", ")}")
            }.unit
        }
    }

end KitchenSinkTest
