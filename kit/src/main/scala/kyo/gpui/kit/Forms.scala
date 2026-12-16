package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** A multi-line text input bound both ways to `value`: typing sets it, and setting it replaces the text. It is [[rows]] lines
  * tall.
  */
final case class Textarea(value: SignalRef[String], placeholder: String = "", rows: Int = 4) extends View with WidgetView:
    def placeholder(text: String): Textarea = copy(placeholder = text)
    def rows(n: Int): Textarea              = copy(rows = n)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Textarea, "placeholder" -> placeholder, "rows" -> rows.toString)
            .map(Widgets.edit(_, value)(identity)(Present(_)))
end Textarea

/** A number field with increment and decrement buttons, bound both ways to `value`. The buttons and the arrow keys step it by
  * [[step]], kept within [[min]] and [[max]] when they're set. Text that isn't a number leaves `value` as it was.
  */
final case class NumberInput(
    value: SignalRef[Double],
    step: Double = 1,
    min: Maybe[Double] = Absent,
    max: Maybe[Double] = Absent,
    placeholder: String = ""
) extends View with WidgetView:
    def step(by: Double): NumberInput                = copy(step = by)
    def range(min: Double, max: Double): NumberInput = copy(min = Present(min), max = Present(max))
    def placeholder(text: String): NumberInput       = copy(placeholder = text)

    private[kit] def mount(parent: Long)(using Frame) =
        val bounds = min.map(m => "min" -> (m.toString: Prop)).toList ++ max.map(m => "max" -> (m.toString: Prop)).toList
        Widgets.node(parent, Code.NumberInput, (Seq[(String, Prop)]("step" -> step.toString, "placeholder" -> placeholder) ++ bounds)*)
            .map(Widgets.edit(_, value)(NumberInput.show)(s => Maybe.fromOption(s.trim.toDoubleOption)))
    end mount
end NumberInput

object NumberInput:
    /** Whole numbers without a fraction, as they're typed. */
    private def show(v: Double): String = if v.isWhole && v.abs < 1e15 then v.toLong.toString else v.toString

/** A one-time code of [[length]] digits, in [[groups]] groups of cells, bound both ways to `code`, the digits entered so far. */
final case class OtpInput(code: SignalRef[String], length: Int = 6, groups: Int = 1, masked: Boolean = false)
    extends View with WidgetView:
    def length(n: Int): OtpInput = copy(length = n)
    def groups(n: Int): OtpInput = copy(groups = n)
    /** Shows each entered digit as an asterisk. */
    def asMasked: OtpInput       = copy(masked = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.OtpInput, "length" -> length.toString, "groups" -> groups.toString, "masked" -> masked.toString)
            .map(Widgets.edit(_, code)(identity)(Present(_)))
end OtpInput

/** The index of `a` in `options`, or empty when it isn't one. */
private def indexIn[A](options: Chunk[(String, A)], a: A)(using CanEqual[A, A]): String =
    options.indexWhere(_._2 == a) match
        case -1 => ""
        case i  => i.toString

/** A dropdown of `options`, bound both ways to `selected`: choosing an option sets it, and setting it shows that option. A value
  * that isn't one of the options shows the [[placeholder]]. With [[asSearchable]] the dropdown has a search field.
  */
final case class Select[A](selected: SignalRef[A], options: Chunk[(String, A)], placeholder: String = "", searchable: Boolean = false)(
    using CanEqual[A, A]
) extends View with WidgetView:
    def placeholder(text: String): Select[A] = copy(placeholder = text)
    def asSearchable: Select[A]              = copy(searchable = true)

    private[kit] def mount(parent: Long)(using Frame) =
        val props = labelProps(options.map(_._1)) ++ Seq[(String, Prop)]("placeholder" -> placeholder, "searchable" -> searchable.toString)
        Widgets.node(parent, Code.Select, props*).map { id =>
            Widgets.edit(id, selected)(indexIn(options, _))(s => Maybe.fromOption(s.toIntOption.flatMap(options.lift)).map(_._2))
        }
    end mount
end Select

object Select:
    def apply[A](selected: SignalRef[A])(options: (String, A)*)(using CanEqual[A, A]): Select[A] = Select(selected, Chunk.from(options))

/** A dropdown of `options` with a search field, bound both ways to `selected`. Choosing an option replaces the selection; with
  * [[asMultiple]] it adds or removes the option, and the dropdown stays open.
  */
final case class Combobox[A](
    selected: SignalRef[Set[A]],
    options: Chunk[(String, A)],
    placeholder: String = "",
    multiple: Boolean = false
)(using CanEqual[A, A]) extends View with WidgetView:
    def placeholder(text: String): Combobox[A] = copy(placeholder = text)
    def asMultiple: Combobox[A]                = copy(multiple = true)

    private[kit] def mount(parent: Long)(using Frame) =
        val props = labelProps(options.map(_._1)) ++ Seq[(String, Prop)]("placeholder" -> placeholder, "multiple" -> multiple.toString)
        Widgets.node(parent, Code.Combobox, props*).map { id =>
            Widgets.edit(id, selected)(set => options.zipWithIndex.collect { case ((_, a), i) if set.contains(a) => i }.mkString(","))(
                s => Present(Chunk.from(s.split(',')).flatMap(_.trim.toIntOption).flatMap(options.lift).map(_._2).toSet)
            )
        }
    end mount
end Combobox

object Combobox:
    def apply[A](selected: SignalRef[Set[A]])(options: (String, A)*)(using CanEqual[A, A]): Combobox[A] =
        Combobox(selected, Chunk.from(options))

/** A swatch that opens a palette, sliders and a hex field, bound both ways to `color`. With [[label]] the label shows next to the
  * swatch.
  */
final case class ColorPicker(color: SignalRef[Rgba], label: Maybe[String] = Absent) extends View with WidgetView:
    def label(text: String): ColorPicker = copy(label = Present(text))

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.ColorPicker, label.map(l => "label" -> (l: Prop)).toList*)
            .map(Widgets.edit(_, color)(_.hex)(Rgba.parse))
end ColorPicker

/** A month of days, bound both ways to `selected`: clicking a day selects it. */
final case class Calendar(selected: SignalRef[Maybe[Date]]) extends View with WidgetView:
    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.Calendar).map(Widgets.edit(_, selected)(_.fold("")(_.iso))(s => Present(Date.parse(s))))

/** A field that opens a [[Calendar]], bound both ways to `selected`. With [[cleanable]] it has a button that clears it. */
final case class DatePicker(selected: SignalRef[Maybe[Date]], placeholder: String = "", cleanable: Boolean = false)
    extends View with WidgetView:
    def placeholder(text: String): DatePicker = copy(placeholder = text)
    def asCleanable: DatePicker               = copy(cleanable = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.DatePicker, "placeholder" -> placeholder, "cleanable" -> cleanable.toString)
            .map(Widgets.edit(_, selected)(_.fold("")(_.iso))(s => Present(Date.parse(s))))
end DatePicker

/** A time of day edited a segment at a time (digits, or the arrow keys), bound both ways to `time`. It edits hours and minutes,
  * and with [[withSeconds]] seconds too; [[asTwelveHour]] shows AM and PM.
  */
final case class TimeField(time: SignalRef[Time], seconds: Boolean = false, twelveHour: Boolean = false) extends View with WidgetView:
    def withSeconds: TimeField  = copy(seconds = true)
    def asTwelveHour: TimeField = copy(twelveHour = true)

    private[kit] def mount(parent: Long)(using Frame) =
        Widgets.node(parent, Code.TimeField, "seconds" -> seconds.toString, "twelve_hour" -> twelveHour.toString)
            .map(Widgets.edit(_, time)(_.iso)(Time.parse))
end TimeField
