/** Held around each cargo run in build.sbt and the copy of its outputs: sbt runs the builds in parallel, and in the shared target
  * directory the next one would replace the outputs before they were copied.
  */
object CargoLock
