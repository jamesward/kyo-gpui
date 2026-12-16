package kyo.gpui.kit.internal

import java.util.concurrent.ConcurrentHashMap
import kyo.*
import kyo.gpui.kit.View
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*
import kyo.gpui.runtime.Regions

/** A view that mounts itself as one gpui-component widget node (`native/src/kit/`), with the helpers below. The widgets beyond the
  * first few are these, each in the file of its group.
  */
private[kit] trait WidgetView:
    private[kit] def mount(parent: Long)(using Frame): Unit < (Async & Scope)

/** What widgets share: setting properties that may follow a signal, mounting child views, and reporting changes and clicks. */
private[kit] object Widgets:

    /** A property's value: fixed, or following a signal. */
    type Prop = String | Signal[String]

    /** Appends a widget node of widget code `code` (`FfiCodes.Widget`), with `props` set, and returns its id. */
    def node(parent: Long, code: Int, props: (String, Prop)*)(using Frame): Long < (Async & Scope) =
        KitBackend.widget(parent, code)(_ => ()).map(id => Kyo.foreachDiscard(props)((k, v) => prop(id, k, v)).andThen(id))

    /** Sets `name` on `id`, and for a signal keeps it current for the rest of the enclosing `Scope`. */
    def prop(id: Long, name: String, value: Prop)(using Frame): Unit < (Async & Scope) =
        value match
            case s: String => Sync.defer(Ffi.kg_widget_set_prop(id, name, s))
            case s: Signal[String] @unchecked =>
                // The current value from the first frame on; the observer keeps it current.
                s.current.map(v => Sync.defer(Ffi.kg_widget_set_prop(id, name, v))).andThen(
                    Fiber.init(s.observe(v => Sync.defer { Ffi.kg_widget_set_prop(id, name, v); Ffi.kg_commit() })).unit
                )

    /** Sets the widget's text (its label, title or content), fixed or following a signal. */
    def text(id: Long, content: View.Content)(using Frame): Unit < (Async & Scope) = KitBackend.text(id, content)

    /** Sets the widget's value (`kg_widget_set_value`) to each of `signal`'s values, the current one first. */
    def value[A](id: Long, signal: Signal[A])(show: A => String)(using Frame): Unit < (Async & Scope) =
        signal.current.map(v => Sync.defer(Ffi.kg_widget_set_value(id, show(v)))).andThen(
            Fiber.init(signal.observe(v => Sync.defer { Ffi.kg_widget_set_value(id, show(v)); Ffi.kg_commit() })).unit
        )

    /** Mounts `views` as the widget's child views, in order. */
    def children(id: Long, views: Chunk[View])(using Frame): Unit < (Async & Scope) =
        Kyo.foreachDiscard(views)(KitBackend.render(_, id))

    /** Mounts `view` as one child slot of the widget: an element node whose children are `view`'s nodes, so a widget can place each
      * slot (a tab's panel, a dialog's footer) on its own. The widget finds its slots in order, or by the `props` set on them.
      */
    def slot(id: Long, view: View, props: (String, String)*)(using Frame): Unit < (Async & Scope) =
        Regions.append(id, NodeKind.Element) { slot =>
            Ffi.kg_style_set(slot, State.Base, Prop.Display, 0, 0, 0, 0, 0)
            Ffi.kg_style_set(slot, State.Base, Prop.FlexDirection, 1, 0, 0, 0, 0)
            props.foreach((k, v) => Ffi.kg_widget_set_prop(slot, k, v))
        }.map(KitBackend.render(view, _))

    private val changes = new ConcurrentHashMap[java.lang.Long, String => Unit < Sync]()

    /** Calls `f` with each value the widget reports (`EVENT_CHANGE` on the text callback) for the rest of the enclosing `Scope`. */
    def onChange(id: Long)(f: String => Unit < Sync)(using Frame): Unit < (Sync & Scope) =
        Sync.defer(discard(changes.put(id, f))).andThen(Scope.ensure(Sync.defer(discard(changes.remove(id)))))

    /** Sets `ref` from each value the widget reports, parsed by `parse`; a value it can't parse is ignored. */
    def bind[A](id: Long, ref: SignalRef[A])(parse: String => Maybe[A])(using Frame): Unit < (Sync & Scope) =
        onChange(id)(s => parse(s).fold(Kyo.unit)(ref.set))

    /** Binds an editable widget both ways to `ref`: [[value]] and [[bind]], except that the widget is only sent values it doesn't
      * already show. A value it reported isn't sent back, and later values are read from the ref when they're sent, so a burst of
      * edits never replays a stale one into the widget.
      */
    def edit[A](id: Long, ref: SignalRef[A])(show: A => String)(parse: String => Maybe[A])(using Frame, CanEqual[A, A])
        : Unit < (Async & Scope) =
        for
            initial <- ref.get
            shown   <- AtomicRef.init(initial)
            _       <- Sync.defer(Ffi.kg_widget_set_value(id, show(initial)))
            _       <- onChange(id)(s => parse(s).fold(Kyo.unit)(a => shown.set(a).andThen(ref.set(a))))
            _ <- Fiber.init(ref.observe { _ =>
                ref.get.map { latest =>
                    shown.getAndSet(latest).map(previous =>
                        if previous == latest then Kyo.unit
                        else Sync.defer { Ffi.kg_widget_set_value(id, show(latest)); Ffi.kg_commit() }
                    )
                }
            })
        yield ()

    /** Runs `action` when the widget reports a click. */
    def onClick(id: Long, action: Maybe[Any < Async])(using Frame): Unit < (Sync & Scope) =
        Events.register(id, Events.Handlers(click = action))

    /** Whether a reported change was handled here, for [[KitBackend.textCallback]]. */
    def changed(id: Long, value: String): Boolean =
        Option(changes.get(id)) match
            case Some(f) =>
                import AllowUnsafe.embrace.danger
                given Frame = Frame.internal
                Sync.Unsafe.evalOrThrow(f(value))
                true
            case None => false

end Widgets
