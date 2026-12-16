package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** Props `count` and `item.<i>` for a list of labels, as the shim's controls read them. */
private[kit] def labelProps(labels: Chunk[String]): Seq[(String, Prop)] =
    ("count" -> (labels.size.toString: Prop)) +: labels.zipWithIndex.map((l, i) => s"item.$i" -> (l: Prop))

/** One choice of several, bound both ways to `selected`: clicking an option sets it, and setting it selects that option. A value
  * that isn't one of the options selects none.
  */
final case class RadioGroup[A](selected: SignalRef[A], options: Chunk[(String, A)], horizontal: Boolean = false)(using CanEqual[A, A])
    extends View with WidgetView:
    def asHorizontal: RadioGroup[A] = copy(horizontal = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.RadioGroup, (labelProps(options.map(_._1)) :+ ("horizontal" -> (horizontal.toString: Prop)))*).map { id =>
            Widgets.value(id, selected)(a => options.indexWhere(_._2 == a) match
                case -1 => ""
                case i  => i.toString)
                .andThen(Widgets.bind(id, selected)(s => Maybe.fromOption(s.toIntOption.flatMap(i => options.lift(i)).map(_._2))))
        }
end RadioGroup

object RadioGroup:
    def apply[A](selected: SignalRef[A])(options: (String, A)*)(using CanEqual[A, A]): RadioGroup[A] =
        RadioGroup(selected, Chunk.from(options))

/** A row of stars, bound both ways to `value`, from 0 to [[max]]. */
final case class Rating(value: SignalRef[Int], max: Int = 5) extends View with WidgetView:
    def max(n: Int): Rating = copy(max = n)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Rating, "max" -> max.toString).map { id =>
            Widgets.value(id, value)(_.toString).andThen(Widgets.bind(id, value)(s => Maybe.fromOption(s.toIntOption)))
        }
end Rating

/** Page buttons, bound both ways to `page`, from 1 to `total`. */
final case class Pagination(page: SignalRef[Int], total: Int | Signal[Int], visible: Int = 7) extends View with WidgetView:
    /** How many page buttons show at once. */
    def visible(n: Int): Pagination = copy(visible = n)

    private[kit] def mount(parent: Long)(using Frame) =
        val totalProp: Prop = total match
            case n: Int                    => n.toString
            case s: Signal[Int] @unchecked => s.map(_.toString)
        Widgets.node(parent, Code.Pagination, "total" -> totalProp, "visible" -> visible.toString).map { id =>
            Widgets.value(id, page)(_.toString).andThen(Widgets.bind(id, page)(s => Maybe.fromOption(s.toIntOption)))
        }
    end mount
end Pagination

/** A draggable thumb on a track, bound both ways to `value`, from [[min]] to [[max]] in steps of [[step]]. */
final case class Slider(value: SignalRef[Double], min: Double = 0, max: Double = 100, step: Double = 1, vertical: Boolean = false)
    extends View with WidgetView:
    def range(min: Double, max: Double): Slider = copy(min = min, max = max)
    def step(by: Double): Slider                = copy(step = by)
    def asVertical: Slider                      = copy(vertical = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Slider, "min" -> min.toString, "max" -> max.toString, "step" -> step.toString,
            "vertical" -> vertical.toString).map { id =>
            Widgets.value(id, value)(_.toString).andThen(Widgets.bind(id, value)(s => Maybe.fromOption(s.toDoubleOption)))
        }
end Slider

enum TabsVariant derives CanEqual:
    case Underline, Pill, Outline, Segmented

/** A tab bar over panels, one per tab, bound both ways to `selected`, the index of the tab whose panel shows. */
final case class Tabs(selected: SignalRef[Int], tabs: Chunk[(String, View)], variant: TabsVariant = TabsVariant.Underline)
    extends View with WidgetView:
    def pill: Tabs      = copy(variant = TabsVariant.Pill)
    def outline: Tabs   = copy(variant = TabsVariant.Outline)
    def segmented: Tabs = copy(variant = TabsVariant.Segmented)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Tabs, (labelProps(tabs.map(_._1)) :+ ("variant" -> (variant.toString.toLowerCase: Prop)))*).map { id =>
            Kyo.foreachDiscard(tabs)((_, panel) => Widgets.slot(id, panel))
                .andThen(Widgets.value(id, selected)(_.toString))
                .andThen(Widgets.bind(id, selected)(s => Maybe.fromOption(s.toIntOption)))
        }
end Tabs

object Tabs:
    def apply(selected: SignalRef[Int])(tabs: (String, View)*): Tabs = Tabs(selected, Chunk.from(tabs))

/** A header that shows or hides `content` when clicked, bound both ways to `open`. */
final case class Collapsible(open: SignalRef[Boolean], header: View, content: View) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Collapsible).map { id =>
            Widgets.slot(id, header).andThen(Widgets.slot(id, content))
                .andThen(Widgets.value(id, open)(_.toString))
                .andThen(Widgets.bind(id, open)(s => Maybe.fromOption(s.toBooleanOption)))
        }
end Collapsible

/** Titled panels that open and close, bound both ways to `open`, the indices of the open panels. With [[multiple]] several can be
  * open at once.
  */
final case class Accordion(open: SignalRef[Set[Int]], items: Chunk[(String, View)], multiple: Boolean = false, bordered: Boolean = true)
    extends View with WidgetView:
    def asMultiple: Accordion   = copy(multiple = true)
    def borderless: Accordion   = copy(bordered = false)

    private[kit] def mount(parent: Long)(using Frame) =
        val props = labelProps(items.map(_._1)) ++ Seq[(String, Prop)]("multiple" -> multiple.toString, "bordered" -> bordered.toString)
        Widgets.node(parent, Code.Accordion, props*).map { id =>
            Kyo.foreachDiscard(items)((_, panel) => Widgets.slot(id, panel))
                .andThen(Widgets.value(id, open)(_.toSeq.sorted.mkString(",")))
                .andThen(Widgets.bind(id, open)(s => Present(s.split(',').flatMap(_.trim.toIntOption).toSet)))
        }
    end mount
end Accordion

object Accordion:
    def apply(open: SignalRef[Set[Int]])(items: (String, View)*): Accordion = Accordion(open, Chunk.from(items))
