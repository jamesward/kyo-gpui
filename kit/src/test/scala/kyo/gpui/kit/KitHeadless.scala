package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.Inputs
import kyo.gpui.kit.internal.KitBackend
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.Widget

export kyo.gpui.runtime.Snapshot

/** Runs kit views in GPUI's headless `TestApp` (`kyo.gpui.runtime.Headless`), inside gpui-component's `Root`. */
object KitHeadless:

    type Window = kyo.gpui.runtime.Headless.Window

    /** Mounts `view` in a fresh `width` x `height` window for the duration of `f`, then tears it down. */
    def withView[A, S](width: Int, height: Int)(view: => View < (Async & Scope))(f: Window => A < (S & Async & Scope))(using
        Frame
    ): A < (S & Async) =
        Sync.defer(Ffi.kg_set_text_callback(Inputs.textCallback)).andThen(
            kyo.gpui.runtime.Headless.run(width, height)(view.map(KitBackend.mount))(f)
        )

    extension (s: Snapshot)
        def inputs: Chunk[Snapshot]               = s.widgets(Widget.Input)
        def labelled(text: String): Maybe[Snapshot] = s.widgetWithText(text)

end KitHeadless

/** Base for suites that drive [[KitHeadless]]: their tests share one window, so they run one at a time across the process. */
abstract class KitTest extends kyo.gpui.runtime.HeadlessTest
