package kyo.gpui.internal

import kyo.*
import kyo.UI.Ast.*
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*
import kyo.gpui.runtime.Regions
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.*

/** Renders a kyo-ui [[UI]] into the Rust shim's retained node tree.
  *
  * Each element becomes one GPUI `div`. Each `Reactive` or `Foreach` becomes a region ([[Regions]]) that re-renders its subtree on
  * every value of its signal.
  */
private[gpui] object GpuiBackend:

    /** Builds the root node for `ui`, makes it the window's content, and keeps its reactive regions running until the scope closes. */
    def mount(ui: UI)(using Frame): Unit < (Async & Scope) =
        for
            root <- Sync.defer {
                OpensslLinks.ensure()
                val id = Ffi.kg_node_create(NodeKind.Element)
                Defaults.root(id)
                id
            }
            _ <- render(ui, root, row = false)
            _ <- Regions.show(root)
        yield ()

    private def render(ui: UI, parent: Long, row: Boolean)(using Frame): Unit < (Async & Scope) =
        ui match
            case t: Text           => Regions.appendText(parent, t.value)
            case f: Fragment[?]    => Kyo.foreachDiscard(f.children)(render(_, parent, row))
            case k: KeyedChild[?]  => render(k.child, parent, row)
            case r: Reactive[?]    => Regions.reactive(parent, r.signal)(Defaults.container(_, row))(render(_, _, row))
            case fe: Foreach[a, ?] => renderForeach(fe, parent, row)
            case e: Element        => element(e, parent)
            case _: RawHtml        => Kyo.unit

    private def renderForeach[A](fe: Foreach[A, ?], parent: Long, row: Boolean)(using Frame): Unit < (Async & Scope) =
        Regions.reactive(parent, fe.signal)(Defaults.container(_, row)) { (items, target) =>
            Kyo.foreachDiscard(items.zipWithIndex)((a, i) => render(fe.render(i, a), target, row))
        }

    private def element(e: Element, parent: Long)(using Frame): Unit < (Async & Scope) =
        val attrs    = e.attrs
        val disabled = e match
            case b: Button => b.disabled.contains(true)
            case _         => false
        val row = Defaults.isRow(e)
        val h = Events.Handlers(
            click = if disabled then Absent else attrs.onClick.orElse(attrs.onClickSelf),
            hoverIn = attrs.onHover,
            hoverOut = attrs.onUnhover
        )
        Regions.append(parent, NodeKind.Element) { id =>
            Defaults.element(id, e, row)
            StyleLowering(id, attrs.uiStyle)
            if attrs.hidden.contains(true) then Ffi.kg_style_set(id, State.Base, Prop.Display, 2, 0, 0, 0, 0)
            if disabled then Ffi.kg_style_set(id, State.Base, Prop.Opacity, 0, 0.5f, 0, 0, 0)
        }.map(id => Events.register(id, h).andThen(Kyo.foreachDiscard(e.children)(render(_, id, row))))
    end element

end GpuiBackend

/** OpenSSL for kyo-http's and kyo-net's bundled TLS C sources, which kyo-ui brings in. Linux only: on macOS it is the app's to link,
  * as for any kyo-http app there.
  */
private[gpui] object OpensslLinks:
    def ensure(): Unit = if LinktimeInfo.isLinux then LinuxOpensslLinks.kg_link()

@link("ssl")
@link("crypto")
@extern
private[gpui] object LinuxOpensslLinks:
    def kg_link(): Unit = extern
