package kyo.gpui.runtime

/** The `kg_*` C ABI that both builds of the Rust shim export (`native/src/lib.rs`): kyo-gpui's, and kyo-gpui-kit's with the `kit`
  * feature. [[Ffi]] implements it for Scala Native (`scala-native/`, linked into the app) and for the JVM (`scala-jvm/`, a shared
  * library loaded with the foreign function API). Codes in [[FfiCodes]] must match the constants in the shim.
  */
private[gpui] trait FfiApi:

    def kg_node_create(kind: Int): Long
    def kg_node_set_text(id: Long, text: String): Unit
    def kg_node_append_child(parent: Long, child: Long): Unit
    def kg_node_clear_children(parent: Long): Unit
    def kg_node_replace_children(target: Long, source: Long): Unit
    def kg_node_free(id: Long): Unit
    def kg_node_set_listeners(id: Long, mask: Int): Unit
    def kg_node_count(): Long
    def kg_set_root(id: Long): Unit
    def kg_style_reset(id: Long): Unit
    def kg_style_set(id: Long, state: Int, prop: Int, i: Int, a: Float, b: Float, c: Float, d: Float): Unit
    def kg_widget_set_kind(id: Long, widget: Int): Unit
    def kg_widget_set_key(id: Long, key: Long): Unit
    def kg_widget_set_variant(id: Long, variant: Int): Unit
    def kg_widget_set_placeholder(id: Long, text: String): Unit
    def kg_widget_set_value(id: Long, text: String): Unit
    def kg_widget_set_prop(id: Long, name: String, value: String): Unit
    def kg_commit(): Unit

    /** Sets the function the shim calls on the GPUI main thread with a node and an event kind. */
    def kg_set_event_callback(f: (Long, Int) => Unit): Unit

    /** Sets the function the shim calls on the GPUI main thread with a widget key, an event kind and the widget's text. */
    def kg_set_text_callback(f: (Long, Int, String) => Unit): Unit

    /** Runs the GPUI event loop on the calling (main) thread until the last window closes, returning false when GPUI fails to start. */
    def kg_run(title: String, width: Float, height: Float): Boolean

    /** Makes sure the shim is available: on Scala Native, brings its system libraries into the link (call it from code every link
      * reaches); on the JVM, loads it.
      */
    def ensureLinked(): Unit

end FfiApi

private[gpui] object FfiCodes:

    object NodeKind:
        val Element = 0
        val Text    = 1
        val Widget  = 2

    /** Widget codes for `kg_widget_set_kind` (`native/src/kit.rs`). */
    object Widget:
        val Label  = 1
        val Button = 2
        val Input    = 3
        val Checkbox = 4
        val Progress = 5
        val Switch   = 6
        val Tag      = 7
        // native/src/kit/display.rs
        val Alert           = 8
        val Badge           = 9
        val Separator       = 10
        val Spinner         = 11
        val Skeleton        = 12
        val Kbd             = 13
        val Link            = 14
        val Avatar          = 15
        val Breadcrumb      = 16
        val DescriptionList = 17
        val Empty           = 18
        val GroupBox        = 19
        // native/src/kit/controls.rs
        val RadioGroup  = 20
        val Rating      = 21
        val Pagination  = 22
        val Slider      = 23
        val Tabs        = 24
        val Collapsible = 25
        val Accordion   = 26
        // native/src/kit/overlays.rs
        val Tooltip       = 27
        val Popover       = 28
        val HoverCard     = 29
        val DropdownMenu  = 30
        val ContextMenu   = 31
        val Dialog        = 32
        val Sheet         = 33
        val Notifications = 34
        // native/src/kit/forms.rs
        val Textarea    = 35
        val NumberInput = 36
        val OtpInput    = 37
        val Select      = 38
        val Combobox    = 39
        val ColorPicker = 40
        val Calendar    = 41
        val DatePicker  = 42
        val TimeField   = 43
        // native/src/kit/data.rs
        val ListView    = 50
        val VirtualList = 51
        val TableView   = 52
        val TreeView    = 53
        // native/src/kit/layout.rs
        val Resizable  = 65
        val Stepper    = 66
        val Carousel   = 67
        val Form       = 68
        val Toolbar    = 69
        val StatusBar  = 70
        val TitleBar   = 71
        val ScrollArea = 72
        val GridLayout = 73
        // native/src/kit/structure.rs
        val Sidebar       = 74
        val Settings      = 75
        val Dock          = 76
        val Questionnaire = 77
        // native/src/kit/charts.rs
        val LineChart        = 90
        val AreaChart        = 91
        val BarChart         = 92
        val PieChart         = 93
        val RadarChart       = 94
        val CandlestickChart = 95
        val SankeyChart      = 96
        // native/src/kit/editor.rs
        val CodeEditor = 100
        val DiffView   = 101
        val Markdown   = 102
        // native/src/kit/chat.rs
        val ChatBubble      = 105
        val ChatMessage     = 106
        val Attachment      = 107
        val MessageScroller = 108
        // native/src/kit/misc.rs
        val CommandMenu    = 110
        val CommandPalette = 111
        val ShimmerText    = 115
        val CopyButton     = 116
        val LiveRegion     = 117
        val ChatMarker     = 118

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
