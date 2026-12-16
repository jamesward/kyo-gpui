package kyo.gpui.runtime

import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.*

/** [[TestFfiApi]] on the JVM, from the shared library built with the `test-support` feature. */
private[gpui] object TestFfi extends TestFfiApi:
    private lazy val loop     = Ffi.handle("kg_test_loop", None)
    private lazy val open     = Ffi.handle("kg_test_open", None, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val click    = Ffi.handle("kg_test_click", None, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val hover    = Ffi.handle("kg_test_hover", None, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val scroll   = Ffi.handle("kg_test_scroll", None, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val drag     = Ffi.handle("kg_test_drag", None, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val typeText = Ffi.handle("kg_test_type", None, ADDRESS)
    private lazy val keys     = Ffi.handle("kg_test_keys", None, ADDRESS)
    private lazy val stop     = Ffi.handle("kg_test_stop", None)
    private lazy val snapshot = Ffi.handle("kg_test_snapshot", Some(ADDRESS))
    private lazy val reset    = Ffi.handle("kg_test_reset", None)
    private lazy val free     = Ffi.handle("kg_string_free", None, ADDRESS)

    def kg_test_loop(): Unit                            = (loop.invokeExact(): Unit)
    def kg_test_open(width: Float, height: Float): Unit = (open.invokeExact(width, height): Unit)
    def kg_test_click(x: Float, y: Float): Unit         = (click.invokeExact(x, y): Unit)
    def kg_test_hover(x: Float, y: Float): Unit         = (hover.invokeExact(x, y): Unit)
    def kg_test_scroll(x: Float, y: Float, dx: Float, dy: Float): Unit = (scroll.invokeExact(x, y, dx, dy): Unit)
    def kg_test_drag(x0: Float, y0: Float, x1: Float, y1: Float): Unit = (drag.invokeExact(x0, y0, x1, y1): Unit)
    def kg_test_type(text: String): Unit                = Ffi.withCString(text)(t => (typeText.invokeExact(t): Unit))
    def kg_test_keys(text: String): Unit                = Ffi.withCString(text)(t => (keys.invokeExact(t): Unit))
    def kg_test_stop(): Unit                            = (stop.invokeExact(): Unit)
    def kg_test_reset(): Unit                           = (reset.invokeExact(): Unit)

    def kg_test_snapshot(): String =
        val s = (snapshot.invokeExact(): MemorySegment)
        try Ffi.readCString(s)
        finally (free.invokeExact(s): Unit)
end TestFfi
