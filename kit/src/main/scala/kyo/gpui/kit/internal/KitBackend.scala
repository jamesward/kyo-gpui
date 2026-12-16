package kyo.gpui.kit.internal

import kyo.*
import kyo.gpui.kit.*
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*
import kyo.gpui.runtime.Regions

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

    private[kit] def render(view: View, parent: Long)(using Frame): Unit < (Async & Scope) =
        view match
            case View.Fragment(children) => Kyo.foreachDiscard(children)(render(_, parent))
            case View.Reactive(signal)   => Regions.reactive(parent, signal)(column)(render)
            case f: View.Foreach[a] =>
                Regions.reactive(parent, f.signal)(column)((items, target) => Kyo.foreachDiscard(items)(a => render(f.render(a), target)))
            case s: Stack  => stack(s, parent)
            case l: Label  => widget(parent, Widget.Label)(_ => ()).map(text(_, l.text))
            case b: Button => button(b, parent)
            case i: Input  => Inputs.render(i, parent)
            case c: Checkbox => toggle(Widget.Checkbox, c.checked, c.label, parent)
            case s: Switch   => toggle(Widget.Switch, s.on, s.label, parent)
            case t: Chip     => widget(parent, Widget.Tag)(Ffi.kg_widget_set_variant(_, t.variant.ordinal)).map(text(_, t.text))
            case p: Progress => progress(p, parent)
            case w: WidgetView => w.mount(parent)
            case other       => throw IllegalStateException(s"kyo-gpui-kit can't render $other")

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
    private[kit] def text(id: Long, content: View.Content)(using Frame): Unit < (Async & Scope) =
        content match
            case s: String                    => Sync.defer(Regions.setText(id, s))
            case s: Signal[String] @unchecked => Regions.bindText(id, s)

    /** Checkboxes' and switches' refs by node id, for [[textCallback]]. */
    private val checkboxes = new java.util.concurrent.ConcurrentHashMap[java.lang.Long, SignalRef[Boolean]]()

    /** The kit's text callback, on the GPUI main thread: an input's edit (by its key), or a checkbox's requested value (by its node
      * id; input keys are above every node id).
      */
    def textCallback(key: Long, kind: Int, value: String): Unit =
        if Widgets.changed(key, value) then ()
        else Option(checkboxes.get(key)) match
            case Some(ref) if kind == Event.Change =>
                import AllowUnsafe.embrace.danger
                given Frame = Frame.internal
                discard(Sync.Unsafe.evalOrThrow(ref.set(value == "true")))
            case _ => Inputs.textCallback(key, kind, value)

    /** A controlled checkbox or switch: the shim shows the ref's value, and a click sets the ref, which the shim then shows. */
    private def toggle(kind: Int, ref: SignalRef[Boolean], label: View.Content, parent: Long)(using Frame): Unit < (Async & Scope) =
        // The ref's value from the first frame on; the observer below keeps it current.
        ref.get.map(initial => widget(parent, kind)(Ffi.kg_widget_set_value(_, initial.toString))).map { id =>
            Sync.defer(discard(checkboxes.put(id, ref)))
                .andThen(Scope.ensure(Sync.defer(discard(checkboxes.remove(id)))))
                .andThen(text(id, label))
                .andThen(Fiber.init(ref.observe(v => Sync.defer { Ffi.kg_widget_set_value(id, v.toString); Ffi.kg_commit() })).unit)
        }

    private def progress(p: Progress, parent: Long)(using Frame): Unit < (Async & Scope) =
        def set(id: Long, v: Double): Unit = Ffi.kg_widget_set_value(id, (v.max(0).min(1) * 100).toFloat.toString)
        widget(parent, Widget.Progress)(_ => ()).map { id =>
            p.value match
                case v: Double                    => Sync.defer(set(id, v))
                case s: Signal[Double] @unchecked => Fiber.init(s.observe(v => Sync.defer { set(id, v); Ffi.kg_commit() })).unit
        }

    private def button(b: Button, parent: Long)(using Frame): Unit < (Async & Scope) =
        widget(parent, Widget.Button)(Ffi.kg_widget_set_variant(_, b.variant.ordinal)).map { id =>
            Events.register(id, Events.Handlers(click = b.onClick)).andThen(text(id, b.text))
        }

end KitBackend
