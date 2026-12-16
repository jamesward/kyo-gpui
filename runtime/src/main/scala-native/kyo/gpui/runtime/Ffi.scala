package kyo.gpui.runtime

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.*

/** [[FfiApi]] on Scala Native: the shim is linked into the app, from the jar's assembly or this build's archive. */
private[gpui] object Ffi extends FfiApi:

    def kg_node_create(kind: Int): Long                              = Raw.kg_node_create(kind)
    def kg_node_set_text(id: Long, text: String): Unit               = Zone(Raw.kg_node_set_text(id, toCString(text)))
    def kg_node_append_child(parent: Long, child: Long): Unit        = Raw.kg_node_append_child(parent, child)
    def kg_node_clear_children(parent: Long): Unit                   = Raw.kg_node_clear_children(parent)
    def kg_node_replace_children(target: Long, source: Long): Unit   = Raw.kg_node_replace_children(target, source)
    def kg_node_free(id: Long): Unit                                 = Raw.kg_node_free(id)
    def kg_node_set_listeners(id: Long, mask: Int): Unit             = Raw.kg_node_set_listeners(id, mask)
    def kg_node_count(): Long                                        = Raw.kg_node_count()
    def kg_set_root(id: Long): Unit                                  = Raw.kg_set_root(id)
    def kg_style_reset(id: Long): Unit                               = Raw.kg_style_reset(id)
    def kg_style_set(id: Long, state: Int, prop: Int, i: Int, a: Float, b: Float, c: Float, d: Float): Unit =
        Raw.kg_style_set(id, state, prop, i, a, b, c, d)
    def kg_widget_set_kind(id: Long, widget: Int): Unit              = Raw.kg_widget_set_kind(id, widget)
    def kg_widget_set_key(id: Long, key: Long): Unit                 = Raw.kg_widget_set_key(id, key)
    def kg_widget_set_variant(id: Long, variant: Int): Unit          = Raw.kg_widget_set_variant(id, variant)
    def kg_widget_set_placeholder(id: Long, text: String): Unit      = Zone(Raw.kg_widget_set_placeholder(id, toCString(text)))
    def kg_widget_set_value(id: Long, text: String): Unit            = Zone(Raw.kg_widget_set_value(id, toCString(text)))
    def kg_widget_set_prop(id: Long, name: String, value: String): Unit =
        Zone(Raw.kg_widget_set_prop(id, toCString(name), toCString(value)))
    def kg_commit(): Unit                                            = Raw.kg_commit()
    def kg_run(title: String, width: Float, height: Float): Boolean = Zone(Raw.kg_run(toCString(title), width, height))

    // A C function pointer can't capture, so the static callbacks call whatever function is set here.
    @volatile private var onEvent: (Long, Int) => Unit        = (_, _) => ()
    @volatile private var onText: (Long, Int, String) => Unit = (_, _, _) => ()

    private val eventPtr = CFuncPtr2.fromScalaFunction[Long, Int, Unit]((node, kind) => Ffi.onEvent(node, kind))
    private val textPtr =
        CFuncPtr3.fromScalaFunction[Long, Int, CString, Unit]((key, kind, text) => Ffi.onText(key, kind, fromCString(text)))

    def kg_set_event_callback(f: (Long, Int) => Unit): Unit =
        onEvent = f
        Raw.kg_set_event_callback(eventPtr)

    def kg_set_text_callback(f: (Long, Int, String) => Unit): Unit =
        onText = f
        Raw.kg_set_text_callback(textPtr)

    def ensureLinked(): Unit = if LinktimeInfo.isLinux then LinuxLinks.kg_link()

end Ffi

@extern
private object Raw:
    def kg_node_create(kind: Int): Long                                                             = extern
    def kg_node_set_text(id: Long, text: CString): Unit                                             = extern
    def kg_node_append_child(parent: Long, child: Long): Unit                                       = extern
    def kg_node_clear_children(parent: Long): Unit                                                  = extern
    def kg_node_replace_children(target: Long, source: Long): Unit                                  = extern
    def kg_node_free(id: Long): Unit                                                                = extern
    def kg_node_set_listeners(id: Long, mask: Int): Unit                                            = extern
    def kg_node_count(): Long                                                                       = extern
    def kg_set_root(id: Long): Unit                                                                 = extern
    def kg_style_reset(id: Long): Unit                                                              = extern
    def kg_style_set(id: Long, state: Int, prop: Int, i: Int, a: Float, b: Float, c: Float, d: Float): Unit = extern
    def kg_set_event_callback(cb: CFuncPtr2[Long, Int, Unit]): Unit                                 = extern
    def kg_set_text_callback(cb: CFuncPtr3[Long, Int, CString, Unit]): Unit                         = extern
    def kg_widget_set_kind(id: Long, widget: Int): Unit                                             = extern
    def kg_widget_set_key(id: Long, key: Long): Unit                                                = extern
    def kg_widget_set_variant(id: Long, variant: Int): Unit                                         = extern
    def kg_widget_set_placeholder(id: Long, text: CString): Unit                                    = extern
    def kg_widget_set_value(id: Long, text: CString): Unit                                          = extern
    def kg_widget_set_prop(id: Long, name: CString, value: CString): Unit                           = extern
    def kg_commit(): Unit                                                                           = extern

    /** `@blocking` lets the GC run while this thread sits in GPUI's event loop. */
    @blocking def kg_run(title: CString, width: Float, height: Float): CBool = extern
end Raw

/** The libraries the Linux shim links (`cargo rustc --release -- --print native-static-libs`); both builds need the same. Only Linux
  * links reach this object (`LinktimeInfo.isLinux`). On macOS the shim's assembly names its frameworks itself (`.linker_option`).
  */
@link("xcb")
@link("freetype")
@link("xkbcommon")
@link("xkbcommon-x11")
@link("gcc_s")
@link("util")
@link("rt")
@extern
private[gpui] object LinuxLinks:
    def kg_link(): Unit = extern
