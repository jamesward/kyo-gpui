package kyo.gpui.runtime

import scala.scalanative.unsafe.*

/** [[TestFfiApi]] on Scala Native, linked only into test binaries. */
private[gpui] object TestFfi extends TestFfiApi:
    def kg_test_loop(): Unit                            = RawTest.kg_test_loop()
    def kg_test_open(width: Float, height: Float): Unit = RawTest.kg_test_open(width, height)
    def kg_test_click(x: Float, y: Float): Unit         = RawTest.kg_test_click(x, y)
    def kg_test_hover(x: Float, y: Float): Unit         = RawTest.kg_test_hover(x, y)
    def kg_test_scroll(x: Float, y: Float, dx: Float, dy: Float): Unit = RawTest.kg_test_scroll(x, y, dx, dy)
    def kg_test_drag(x0: Float, y0: Float, x1: Float, y1: Float): Unit = RawTest.kg_test_drag(x0, y0, x1, y1)
    def kg_test_type(text: String): Unit                = Zone(RawTest.kg_test_type(toCString(text)))
    def kg_test_keys(text: String): Unit                = Zone(RawTest.kg_test_keys(toCString(text)))
    def kg_test_stop(): Unit                            = RawTest.kg_test_stop()
    def kg_test_reset(): Unit                           = RawTest.kg_test_reset()

    def kg_test_snapshot(): String =
        val s = RawTest.kg_test_snapshot()
        try fromCString(s)
        finally RawTest.kg_string_free(s)
end TestFfi

@extern
private object RawTest:
    @blocking def kg_test_loop(): Unit                            = extern
    @blocking def kg_test_open(width: Float, height: Float): Unit = extern
    @blocking def kg_test_click(x: Float, y: Float): Unit         = extern
    @blocking def kg_test_hover(x: Float, y: Float): Unit         = extern
    @blocking def kg_test_scroll(x: Float, y: Float, dx: Float, dy: Float): Unit = extern
    @blocking def kg_test_drag(x0: Float, y0: Float, x1: Float, y1: Float): Unit = extern
    @blocking def kg_test_type(text: CString): Unit               = extern
    @blocking def kg_test_keys(keys: CString): Unit               = extern
    @blocking def kg_test_stop(): Unit                            = extern
    @blocking def kg_test_snapshot(): CString                     = extern
    def kg_test_reset(): Unit                                     = extern
    def kg_string_free(s: CString): Unit                          = extern
end RawTest
