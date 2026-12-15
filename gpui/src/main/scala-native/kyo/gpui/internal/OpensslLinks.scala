package kyo.gpui.internal

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.*

/** OpenSSL for kyo-http's and kyo-net's bundled TLS C sources, which kyo-ui brings in. Linux only: on macOS it is the app's to link,
  * as for any kyo-http app there.
  */
private[gpui] object OpensslLinks:
    def ensure(): Unit = if LinktimeInfo.isLinux then LinuxOpensslLinks.kg_link()

@link("ssl")
@link("crypto")
@extern
private[gpui] object LinuxOpensslLinks:
    def kg_link(): Unit = extern
