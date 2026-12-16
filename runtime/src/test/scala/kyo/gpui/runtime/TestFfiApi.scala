package kyo.gpui.runtime

/** The shim's headless harness (`native/src/testing.rs`, the `test-support` feature), on Scala Native (`scala-native/`) or the JVM
  * (`scala-jvm/`).
  */
private[gpui] trait TestFfiApi:

    /** Runs GPUI's `TestApp` on the calling thread until [[kg_test_stop]]. */
    def kg_test_loop(): Unit

    def kg_test_open(width: Float, height: Float): Unit
    def kg_test_click(x: Float, y: Float): Unit
    def kg_test_hover(x: Float, y: Float): Unit
    def kg_test_scroll(x: Float, y: Float, dx: Float, dy: Float): Unit
    def kg_test_drag(x0: Float, y0: Float, x1: Float, y1: Float): Unit
    def kg_test_type(text: String): Unit
    def kg_test_keys(keys: String): Unit
    def kg_test_stop(): Unit

    /** Draws a frame and returns the tree, in the format [[Snapshot.parse]] reads. */
    def kg_test_snapshot(): String

    def kg_test_reset(): Unit

end TestFfiApi
