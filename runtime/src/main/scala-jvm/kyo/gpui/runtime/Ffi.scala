package kyo.gpui.runtime

import java.lang.foreign.*
import java.lang.foreign.ValueLayout.*
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType

/** [[FfiApi]] on the JVM, for development: the shim as a shared library, called through the foreign function API.
  *
  * [[NativeLibrary]] finds the library. Calls from GPUI's thread back into Scala are upcall stubs, which attach that thread to the
  * JVM. The JVM needs `--enable-native-access=ALL-UNNAMED` (else it warns), and on macOS `-XstartOnFirstThread`, since AppKit only
  * runs on the process's first thread.
  */
private[gpui] object Ffi extends FfiApi:

    private val linker = Linker.nativeLinker()

    private lazy val lookup: SymbolLookup = SymbolLookup.libraryLookup(NativeLibrary.path, Arena.global())

    private def fn(name: String, result: Option[MemoryLayout], args: MemoryLayout*): MethodHandle =
        val symbol = lookup.find(name).orElseThrow(() => IllegalStateException(s"the shim has no $name"))
        val descriptor = result.fold(FunctionDescriptor.ofVoid(args*))(r => FunctionDescriptor.of(r, args*))
        linker.downcallHandle(symbol, descriptor)

    private lazy val nodeCreate         = fn("kg_node_create", Some(JAVA_LONG), JAVA_INT)
    private lazy val nodeSetText        = fn("kg_node_set_text", None, JAVA_LONG, ADDRESS)
    private lazy val nodeAppendChild    = fn("kg_node_append_child", None, JAVA_LONG, JAVA_LONG)
    private lazy val nodeClearChildren  = fn("kg_node_clear_children", None, JAVA_LONG)
    private lazy val nodeReplace        = fn("kg_node_replace_children", None, JAVA_LONG, JAVA_LONG)
    private lazy val nodeFree           = fn("kg_node_free", None, JAVA_LONG)
    private lazy val nodeSetListeners   = fn("kg_node_set_listeners", None, JAVA_LONG, JAVA_INT)
    private lazy val nodeCount          = fn("kg_node_count", Some(JAVA_LONG))
    private lazy val setRoot            = fn("kg_set_root", None, JAVA_LONG)
    private lazy val styleReset         = fn("kg_style_reset", None, JAVA_LONG)
    private lazy val styleSet           =
        fn("kg_style_set", None, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT)
    private lazy val widgetSetKind      = fn("kg_widget_set_kind", None, JAVA_LONG, JAVA_INT)
    private lazy val widgetSetKey       = fn("kg_widget_set_key", None, JAVA_LONG, JAVA_LONG)
    private lazy val widgetSetVariant   = fn("kg_widget_set_variant", None, JAVA_LONG, JAVA_INT)
    private lazy val widgetPlaceholder  = fn("kg_widget_set_placeholder", None, JAVA_LONG, ADDRESS)
    private lazy val widgetValue        = fn("kg_widget_set_value", None, JAVA_LONG, ADDRESS)
    private lazy val widgetProp         = fn("kg_widget_set_prop", None, JAVA_LONG, ADDRESS, ADDRESS)
    private lazy val commit             = fn("kg_commit", None)
    private lazy val setEventCallback   = fn("kg_set_event_callback", None, ADDRESS)
    private lazy val setTextCallback    = fn("kg_set_text_callback", None, ADDRESS)
    private lazy val run                = fn("kg_run", Some(JAVA_BOOLEAN), ADDRESS, JAVA_FLOAT, JAVA_FLOAT)

    /** Runs `f` with `s` as a NUL-terminated UTF-8 string that lives until `f` returns. */
    def withCString[A](s: String)(f: MemorySegment => A): A =
        val arena = Arena.ofConfined()
        try f(arena.allocateFrom(s))
        finally arena.close()

    /** Reads the NUL-terminated UTF-8 string at `ptr`, which the shim owns. */
    def readCString(ptr: MemorySegment): String = ptr.reinterpret(Long.MaxValue).getString(0)

    def kg_node_create(kind: Int): Long                            = (nodeCreate.invokeExact(kind): Long)
    def kg_node_set_text(id: Long, text: String): Unit             = withCString(text)(t => (nodeSetText.invokeExact(id, t): Unit))
    def kg_node_append_child(parent: Long, child: Long): Unit      = (nodeAppendChild.invokeExact(parent, child): Unit)
    def kg_node_clear_children(parent: Long): Unit                 = (nodeClearChildren.invokeExact(parent): Unit)
    def kg_node_replace_children(target: Long, source: Long): Unit = (nodeReplace.invokeExact(target, source): Unit)
    def kg_node_free(id: Long): Unit                               = (nodeFree.invokeExact(id): Unit)
    def kg_node_set_listeners(id: Long, mask: Int): Unit           = (nodeSetListeners.invokeExact(id, mask): Unit)
    def kg_node_count(): Long                                      = (nodeCount.invokeExact(): Long)
    def kg_set_root(id: Long): Unit                                = (setRoot.invokeExact(id): Unit)
    def kg_style_reset(id: Long): Unit                             = (styleReset.invokeExact(id): Unit)
    def kg_style_set(id: Long, state: Int, prop: Int, i: Int, a: Float, b: Float, c: Float, d: Float): Unit =
        (styleSet.invokeExact(id, state, prop, i, a, b, c, d): Unit)
    def kg_widget_set_kind(id: Long, widget: Int): Unit         = (widgetSetKind.invokeExact(id, widget): Unit)
    def kg_widget_set_key(id: Long, key: Long): Unit            = (widgetSetKey.invokeExact(id, key): Unit)
    def kg_widget_set_variant(id: Long, variant: Int): Unit     = (widgetSetVariant.invokeExact(id, variant): Unit)
    def kg_widget_set_placeholder(id: Long, text: String): Unit = withCString(text)(t => (widgetPlaceholder.invokeExact(id, t): Unit))
    def kg_widget_set_value(id: Long, text: String): Unit       = withCString(text)(t => (widgetValue.invokeExact(id, t): Unit))
    def kg_widget_set_prop(id: Long, name: String, value: String): Unit =
        withCString(name)(n => withCString(value)(v => (widgetProp.invokeExact(id, n, v): Unit)))
    def kg_commit(): Unit                                       = (commit.invokeExact(): Unit)

    def kg_run(title: String, width: Float, height: Float): Boolean =
        // The title outlives this call in GPUI's window, which copies it; a global arena keeps it simple.
        (run.invokeExact(Arena.global().allocateFrom(title), width, height): Boolean)

    @volatile private var onEvent: (Long, Int) => Unit        = (_, _) => ()
    @volatile private var onText: (Long, Int, String) => Unit = (_, _, _) => ()

    /** Upcall targets. An exception escaping an upcall would crash the JVM, so they report it instead. */
    def eventUpcall(node: Long, kind: Int): Unit =
        try onEvent(node, kind)
        catch case e: Throwable => java.lang.System.err.println(s"kyo-gpui: event callback failed: $e")

    def textUpcall(key: Long, kind: Int, text: MemorySegment): Unit =
        try onText(key, kind, readCString(text))
        catch case e: Throwable => java.lang.System.err.println(s"kyo-gpui: text callback failed: $e")

    private lazy val eventStub: MemorySegment =
        val target = MethodHandles.lookup().bind(this, "eventUpcall", MethodType.methodType(classOf[Unit], classOf[Long], classOf[Int]))
        linker.upcallStub(target, FunctionDescriptor.ofVoid(JAVA_LONG, JAVA_INT), Arena.global())

    private lazy val textStub: MemorySegment =
        val target = MethodHandles.lookup().bind(
            this,
            "textUpcall",
            MethodType.methodType(classOf[Unit], classOf[Long], classOf[Int], classOf[MemorySegment])
        )
        linker.upcallStub(target, FunctionDescriptor.ofVoid(JAVA_LONG, JAVA_INT, ADDRESS), Arena.global())

    def kg_set_event_callback(f: (Long, Int) => Unit): Unit =
        onEvent = f
        (setEventCallback.invokeExact(eventStub): Unit)

    def kg_set_text_callback(f: (Long, Int, String) => Unit): Unit =
        onText = f
        (setTextCallback.invokeExact(textStub): Unit)

    /** Loads the library now, so a missing one fails here rather than at the first call. */
    def ensureLinked(): Unit = discard(lookup)

    /** Looks up a symbol of the shim, for the test harness's bindings. */
    def handle(name: String, result: Option[MemoryLayout], args: MemoryLayout*): MethodHandle = fn(name, result, args*)

    private def discard(a: Any): Unit = ()

end Ffi
