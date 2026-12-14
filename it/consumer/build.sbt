// An app built the way kyo-gpui's users build theirs: the Scala Native plugin and the published
// jar, with no Rust toolchain or extra plugin. CI copies the jar `package` builds into lib/ and
// links this; see DEV.md.
enablePlugins(ScalaNativePlugin)

name         := "kyo-gpui-consumer"
scalaVersion := "3.9.0"

scalacOptions ++= Seq("-language:strictEquality", "-deprecation", "-Werror")

// kyo-gpui's own dependency; the kyo-gpui jar itself is in lib/.
libraryDependencies += "io.getkyo" %% "kyo-ui" % "1.0.0-RC7"

// On macOS, kyo-http's bundled TLS code needs Homebrew's OpenSSL (`brew install openssl@3`), as in
// any kyo-http app there.
nativeConfig ~= { c =>
  val openssl = file("/opt/homebrew/opt/openssl@3")
  if (sys.props("os.name").toLowerCase.contains("mac"))
    c.withCompileOptions(c.compileOptions :+ s"-I$openssl/include")
      .withLinkingOptions(c.linkingOptions ++ Seq(s"-L$openssl/lib", "-lssl", "-lcrypto"))
  else c
}
