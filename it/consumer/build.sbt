// Apps built the way users build theirs: the Scala Native plugin and the published jars, with no Rust
// toolchain or extra plugin. CI copies the jars `package` builds into lib/ and links both; see DEV.md.

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / scalacOptions ++= Seq("-language:strictEquality", "-deprecation", "-Werror")

val kyoVersion = "1.0.0-RC7"

/** An app on the jars in lib/ named `<artifact>_native0.5_3-<version>.jar` for each of `artifacts`. */
def app(id: String, artifacts: Seq[String]): Project =
  Project(id, file(id))
    .enablePlugins(ScalaNativePlugin)
    .settings(
      name := s"kyo-gpui-consumer-$id",
      unmanagedBase := (ThisBuild / baseDirectory).value / "lib",
      // Uncached: sbt 2's cache key for this task leaves out `artifacts`, which differs per project.
      Compile / unmanagedJars := Def.uncached((Compile / unmanagedJars).value.filter { jar =>
        artifacts.exists(a => s"${a}_native0\\.5_3-[0-9].*\\.jar".r.matches(jar.data.name))
      }),
    )

lazy val root = (project in file(".")).aggregate(gpui, kit)

// kyo-gpui with its own dependency, kyo-ui. On macOS, kyo-http's bundled TLS code needs Homebrew's
// OpenSSL (`brew install openssl@3`), as in any kyo-http app there.
lazy val gpui = app("gpui", Seq("kyo-gpui", "kyo-gpui-runtime"))
  .settings(
    libraryDependencies += "io.getkyo" %% "kyo-ui" % kyoVersion,
    nativeConfig ~= { c =>
      val openssl = file("/opt/homebrew/opt/openssl@3")
      if (sys.props("os.name").toLowerCase.contains("mac"))
        c.withCompileOptions(c.compileOptions :+ s"-I$openssl/include")
          .withLinkingOptions(c.linkingOptions ++ Seq(s"-L$openssl/lib", "-lssl", "-lcrypto"))
      else c
    },
  )

// kyo-gpui-kit with its own dependency, kyo-core.
lazy val kit = app("kit", Seq("kyo-gpui-kit", "kyo-gpui-runtime"))
  .settings(libraryDependencies += "io.getkyo" %% "kyo-core" % kyoVersion)
