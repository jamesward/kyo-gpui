package kyo.gpui.internal

/** On the JVM, kyo-http's TLS is the JVM's own, so there is nothing to link. */
private[gpui] object OpensslLinks:
    def ensure(): Unit = ()
