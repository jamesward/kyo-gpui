package kyo.gpui.kit

import kyo.*

/** A kyo-gpui-kit UI: an immutable tree of gpui-component widgets and layout, made reactive by the [[Signal]]s inside it.
  *
  * Values are plain data, as in kyo-ui: building one has no effects, and the backend keeps it live. A `Signal[String]` in a label or
  * button updates that one widget's text; [[View.reactive]], [[View.foreach]] and [[View.when]] rebuild a region when their signal
  * changes. An [[Input]] keeps its caret and focus while everything around it updates, and also when a region rebuilds it, as
  * long as it is bound to the same `SignalRef`.
  */
abstract class View private[kit] () derives CanEqual

object View:

    /** Text that is fixed, or follows a signal. */
    type Content = String | Signal[String]

    final case class Fragment(children: Chunk[View]) extends View

    /** A region rebuilt from each value of `signal`. */
    final case class Reactive(signal: Signal[View]) extends View

    /** A region rebuilt with one view per item each time `signal` changes. */
    final case class Foreach[A](signal: Signal[Chunk[A]], render: A => View) extends View

    def fragment(children: View*): View = Fragment(Chunk.from(children))

    /** The view of each value of `signal`. */
    def reactive[A](signal: Signal[A])(render: A => View)(using Frame): View = Reactive(signal.map(render))

    /** One view per item of `signal`'s value. */
    def foreach[A](signal: Signal[Chunk[A]])(render: A => View): View = Foreach(signal, render)

    /** `view` while `signal` is true, and nothing otherwise. */
    def when(signal: Signal[Boolean])(view: => View)(using Frame): View =
        reactive(signal)(shown => if shown then view else Fragment(Chunk.empty))

end View

enum Direction derives CanEqual:
    case Column, Row

/** A flex container laying out `children` in a column or a row, with `gap` pixels between them and `padding` pixels around them.
  * Rows center their children vertically.
  */
final case class Stack(direction: Direction, children: Chunk[View], gap: Double = 0, padding: Double = 0) extends View:
    def gap(px: Double): Stack     = copy(gap = px)
    def padding(px: Double): Stack = copy(padding = px)

object Column:
    def apply(children: View*): Stack = Stack(Direction.Column, Chunk.from(children))

object Row:
    def apply(children: View*): Stack = Stack(Direction.Row, Chunk.from(children))

final case class Label(text: View.Content) extends View

enum ButtonVariant derives CanEqual:
    case Default, Primary, Secondary, Danger, Ghost, Outline

final case class Button(text: View.Content, variant: ButtonVariant = ButtonVariant.Default, onClick: Maybe[Any < Async] = Absent)
    extends View:
    def primary: Button                         = copy(variant = ButtonVariant.Primary)
    def secondary: Button                       = copy(variant = ButtonVariant.Secondary)
    def danger: Button                          = copy(variant = ButtonVariant.Danger)
    def ghost: Button                           = copy(variant = ButtonVariant.Ghost)
    def outline: Button                         = copy(variant = ButtonVariant.Outline)
    def onClick(action: => Any < Async): Button = copy(onClick = Present(action))
end Button

/** A checkbox bound both ways to `checked`: clicking sets it, and setting it checks or clears the box. */
final case class Checkbox(checked: SignalRef[Boolean], label: View.Content = "") extends View:
    def label(text: View.Content): Checkbox = copy(label = text)

/** A toggle switch bound both ways to `on`, like [[Checkbox]]. */
final case class Switch(on: SignalRef[Boolean], label: View.Content = "") extends View:
    def label(text: View.Content): Switch = copy(label = text)

enum ChipVariant derives CanEqual:
    case Secondary, Primary, Success, Warning, Danger, Info

/** A small colored label, such as a status: gpui-component's `Tag`, named so it doesn't clash with `kyo.Tag`. */
final case class Chip(text: View.Content, variant: ChipVariant = ChipVariant.Secondary) extends View:
    def primary: Chip = copy(variant = ChipVariant.Primary)
    def success: Chip = copy(variant = ChipVariant.Success)
    def warning: Chip = copy(variant = ChipVariant.Warning)
    def danger: Chip = copy(variant = ChipVariant.Danger)
    def info: Chip   = copy(variant = ChipVariant.Info)

/** A progress bar showing `value`, from 0 to 1. */
final case class Progress(value: Double | Signal[Double]) extends View

/** A single-line text input bound both ways to `value`: typing sets it, and setting it replaces the text. */
final case class Input(value: SignalRef[String], placeholder: String = "") extends View:
    def placeholder(text: String): Input = copy(placeholder = text)
