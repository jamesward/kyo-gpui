package kyo.gpui.kit.internal

import kyo.*
import kyo.gpui.kit.*
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*
import kyo.gpui.runtime.Regions
import scala.scalanative.unsafe.*

/** Renders a [[View]] into the shim's retained node tree, with kyo-gpui's reactive regions (`kyo.gpui.runtime.Regions`) and
  * gpui-component's widgets (`native/src/kit.rs`).
  */
private[kit] object KitBackend:

    def mount(view: View)(using Frame): Unit < (Async & Scope) =
        for
            root <- Sync.defer {
                val id = Ffi.kg_node_create(NodeKind.Element)
                column(id)
                style(id, Prop.Width, i = LengthUnit.Fraction, a = 1)
                style(id, Prop.Height, i = LengthUnit.Fraction, a = 1)
                style(id, Prop.BgColor, i = 0xffffffff)
                style(id, Prop.TextColor, i = 0x000000ff)
                style(id, Prop.FontSize, a = 14)
                id
            }
            _ <- render(view, root)
            _ <- Regions.show(root)
        yield ()

    private def style(id: Long, prop: Int, i: Int = 0, a: Float = 0, b: Float = 0, c: Float = 0, d: Float = 0): Unit =
        Ffi.kg_style_set(id, State.Base, prop, i, a, b, c, d)

    private def column(id: Long): Unit =
        style(id, Prop.Display)
        style(id, Prop.FlexDirection, i = 1)

    private def render(view: View, parent: Long)(using Frame): Unit < (Async & Scope) =
        view match
            case View.Fragment(children) => Kyo.foreachDiscard(children)(render(_, parent))
            case View.Reactive(signal)   => Regions.reactive(parent, signal)(column)(render)
            case f: View.Foreach[a] =>
                Regions.reactive(parent, f.signal)(column)((items, target) => Kyo.foreachDiscard(items)(a => render(f.render(a), target)))
            case s: Stack  => stack(s, parent)
            case l: Label  => widget(parent, Widget.Label)(_ => ()).map(text(_, l.text))
            case b: Button => button(b, parent)
            case i: Input  => Inputs.render(i, parent)

    private def stack(s: Stack, parent: Long)(using Frame): Unit < (Async & Scope) =
        Regions.append(parent, NodeKind.Element) { id =>
            val row = s.direction == Direction.Row
            style(id, Prop.Display)
            style(id, Prop.FlexDirection, i = if row then 0 else 1)
            if row then style(id, Prop.AlignItems, i = 1)
            style(id, Prop.Gap, a = s.gap.toFloat)
            val p = s.padding.toFloat
            style(id, Prop.Padding, a = p, b = p, c = p, d = p)
        }.map(id => Kyo.foreachDiscard(s.children)(render(_, id)))

    /** Appends a widget node of `kind`, set up by `init`. */
    def widget(parent: Long, kind: Int)(init: Long => Unit)(using Frame): Long < Sync =
        Regions.append(parent, NodeKind.Widget) { id =>
            Ffi.kg_widget_set_kind(id, kind)
            init(id)
        }

    /** Sets the widget's text, and for a signal keeps it current for the rest of the enclosing `Scope`. */
    private def text(id: Long, content: View.Content)(using Frame): Unit < (Async & Scope) =
        content match
            case s: String                    => Sync.defer(Regions.setText(id, s))
            case s: Signal[String] @unchecked => Regions.bindText(id, s)

    private def button(b: Button, parent: Long)(using Frame): Unit < (Async & Scope) =
        widget(parent, Widget.Button)(Ffi.kg_widget_set_variant(_, b.variant.ordinal)).map { id =>
            Events.register(id, Events.Handlers(click = b.onClick)).andThen(text(id, b.text))
        }

end KitBackend
