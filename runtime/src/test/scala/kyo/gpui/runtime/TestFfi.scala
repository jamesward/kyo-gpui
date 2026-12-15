package kyo.gpui.runtime

import scala.scalanative.unsafe.*

/** Bindings to the shim's headless harness (`native/src/testing.rs`), linked only into test binaries. */
@extern
private[gpui] object TestFfi:

    /** Runs GPUI's `TestApp` on the calling thread until [[kg_test_stop]]. */
    @blocking def kg_test_loop(): Unit = extern

    @blocking def kg_test_open(width: Float, height: Float): Unit = extern
    @blocking def kg_test_click(x: Float, y: Float): Unit         = extern
    @blocking def kg_test_hover(x: Float, y: Float): Unit         = extern
    @blocking def kg_test_type(text: CString): Unit               = extern
    @blocking def kg_test_stop(): Unit                            = extern
    @blocking def kg_test_snapshot(): CString                     = extern

    def kg_test_reset(): Unit            = extern
    def kg_string_free(s: CString): Unit = extern

end TestFfi
