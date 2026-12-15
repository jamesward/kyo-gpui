package kyo.gpui

import kyo.*
import kyo.gpui.internal.GpuiBackend

export kyo.gpui.runtime.Rect
export kyo.gpui.runtime.Snapshot

/** Runs kyo-ui values in GPUI's headless `TestApp` (`kyo.gpui.runtime.Headless`). */
object Headless:

    type Window = kyo.gpui.runtime.Headless.Window

    /** Mounts `ui` in a fresh `width` x `height` window for the duration of `f`, then tears it down. */
    def withUI[A, S](width: Int, height: Int)(ui: => UI < (Async & Scope))(f: Window => A < (S & Async & Scope))(using
        Frame
    ): A < (S & Async) =
        kyo.gpui.runtime.Headless.run(width, height)(ui.map(GpuiBackend.mount))(f)

end Headless

/** Base for suites that drive [[Headless]]: their tests share one window, so they run one at a time across the process. */
abstract class GpuiTest extends kyo.gpui.runtime.HeadlessTest
