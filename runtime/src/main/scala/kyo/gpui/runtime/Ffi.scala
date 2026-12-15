package kyo.gpui.runtime

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.*

/** Bindings to the `kg_*` C ABI that both builds of the Rust shim export (`native/src/lib.rs`): kyo-gpui's, and kyo-gpui-kit's with
  * the `kit` feature. Codes in [[FfiCodes]] must match the constants there.
  */
@extern
private[gpui] object Ffi:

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
    def kg_commit(): Unit                                                                           = extern

    /** Runs the GPUI event loop on the calling (main) thread until the last window closes, returning false when GPUI fails to start.
      * `@blocking` lets the GC run while this thread sits in native code.
      */
    @blocking def kg_run(title: CString, width: Float, height: Float): CBool = extern

end Ffi

/** Brings the system libraries the shim needs into the link, so applications need no linker flags. Call it from code every link
  * reaches.
  *
  * Linux libraries are `@link`s on [[LinuxLinks]], reached only behind `LinktimeInfo.isLinux`, which Scala Native resolves while
  * linking. On macOS the shim's assembly names its frameworks itself (`.linker_option`).
  */
private[gpui] object Links:
    def ensure(): Unit = if LinktimeInfo.isLinux then LinuxLinks.kg_link()

/** The libraries the Linux shim links (`cargo rustc --release -- --print native-static-libs`); both builds need the same. */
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

private[gpui] object FfiCodes:

    object NodeKind:
        val Element = 0
        val Text    = 1
        val Widget  = 2

    /** Widget codes for `kg_widget_set_kind` (`native/src/kit.rs`). */
    object Widget:
        val Label  = 1
        val Button = 2
        val Input  = 3

    object Listen:
        val Click = 1
        val Hover = 2

    object Event:
        val Click      = 0
        val HoverEnter = 1
        val HoverLeave = 2
        val Change     = 3

    object State:
        val Base   = 0
        val Hover  = 1
        val Active = 2

    object Prop:
        val BgColor        = 1
        val TextColor      = 2
        val Padding        = 3
        val Margin         = 4
        val Gap            = 5
        val FlexDirection  = 6
        val AlignItems     = 7
        val Justify        = 8
        val Width          = 9
        val Height         = 10
        val MinWidth       = 11
        val MaxWidth       = 12
        val MinHeight      = 13
        val MaxHeight      = 14
        val FontSize       = 15
        val FontWeight     = 16
        val BorderColor    = 17
        val BorderWidth    = 18
        val BorderRadius   = 19
        val Opacity        = 20
        val Cursor         = 21
        val FlexGrow       = 22
        val FlexShrink     = 23
        val Display        = 24
        val FlexWrap       = 25
        val TextAlign      = 26
        val OverflowHidden = 27
        val Italic         = 28
        val Underline      = 29
        val LineHeight     = 30
    end Prop

    object LengthUnit:
        val Px       = 0
        val Fraction = 1
        val Auto     = 2

end FfiCodes
