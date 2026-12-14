package examples

import kyo.*
import kyo.UI.*
import kyo.gpui.GpuiApp
import scala.annotation.tailrec

/** Parallel prime counting. Start runs one fiber per worker on kyo's scheduler threads; each publishes its progress, and the thread it
  * last ran on, after every batch. A heartbeat fiber keeps ticking while they run, showing the window stays responsive. Cancel
  * interrupts the workers.
  */
object Workers extends GpuiApp:

    override def title  = "kyo-gpui workers"
    override def width  = 520
    override def height = 560

    val workerCount = 4

    def ui: UI < (Async & Scope) = app(numbersPerWorker = 2_000_000)

    /** How far one worker has got through its range. */
    final case class Progress(checked: Int, primes: Int, thread: Maybe[String]) derives CanEqual

    object Progress:
        val idle: Progress = Progress(0, 0, Absent)

    def isPrime(n: Int): Boolean =
        @tailrec def noDivisorFrom(d: Int): Boolean = d.toLong * d > n || (n % d != 0 && noDivisorFrom(d + 2))
        n == 2 || (n > 2 && n % 2 != 0 && noDivisorFrom(3))

    private val batch = 10_000

    /** Counts the primes in `[from, from + count)` a batch at a time, publishing progress into slot `slot` of `state`. */
    private def work(slot: Int, from: Int, count: Int, state: SignalRef[Chunk[Progress]])(using Frame): Unit < Async =
        Loop(0, 0) { (checked, primes) =>
            if checked >= count then Loop.done(())
            else
                val n = math.min(batch, count - checked)
                Sync.defer {
                    val start = from + checked
                    ((start until start + n).count(isPrime), java.lang.Thread.currentThread().getName)
                }.map { (found, thread) =>
                    val next = Progress(checked + n, primes + found, Present(thread))
                    state.updateAndGet(_.updated(slot, next)).andThen(Loop.continue(checked + n, primes + found))
                }
        }

    /** The app, with each worker checking `numbersPerWorker` numbers: worker `i` takes `[i * n, (i + 1) * n)`. */
    def app(numbersPerWorker: Int)(using Frame): UI < (Async & Scope) =
        for
            state   <- Signal.initRef(Chunk.fill(workerCount)(Progress.idle))
            running <- Signal.initRef(false)
            elapsed <- Signal.initRef(Maybe.empty[Duration])
            ticks   <- Signal.initRef(0)
            job     <- AtomicRef.init(Maybe.empty[Fiber[Unit, Any]])
            _       <- Fiber.init(Loop.forever(Async.sleep(100.millis).andThen(ticks.getAndUpdate(_ + 1).unit)))
        yield
            val run: Unit < Async =
                for
                    _     <- state.set(Chunk.fill(workerCount)(Progress.idle))
                    _     <- elapsed.set(Absent)
                    watch <- Clock.stopwatch
                    _ <- Async.foreachDiscard(0 until workerCount, workerCount)(i =>
                        work(i, i * numbersPerWorker, numbersPerWorker, state)
                    )
                    took <- watch.elapsed
                    _    <- elapsed.set(Present(took))
                yield ()

            val start: Unit < Async =
                running.compareAndSet(false, true).map {
                    case false => ()
                    case true =>
                        Fiber.initUnscoped(Sync.ensure(running.set(false))(run)).map(f => job.set(Present(f)))
                }

            val cancel: Unit < Async =
                job.getAndSet(Absent).map {
                    case Present(f) => f.interrupt.unit
                    case Absent     => ()
                }

            val total   = state.map(_.map(_.primes).sum)
            val threads = state.map(_.flatMap(_.thread.toChunk).distinct.size)

            def worker(i: Int): UI =
                val progress = state.map(_(i))
                div.style(_.gap(4.px))(
                    p(progress.map(pr =>
                        s"Worker ${i + 1}: ${pr.checked * 100L / numbersPerWorker}%, ${pr.primes} primes, ${pr.thread.getOrElse("not started")}"
                    )).style(_.margin(0.px)),
                    div.style(_.height(8.px).bg(Style.Color.rgb(220, 220, 228)).rounded(4.px))(
                        progress.map(pr =>
                            div.style(_.height(8.px).width((pr.checked * 100.0 / numbersPerWorker).pct).bg(Style.Color.rgb(60, 110, 220)).rounded(4.px))
                        )
                    )
                )
            end worker

            div.style(_.padding(16.px).gap(10.px))(
                h2("Parallel prime counting").style(_.margin(0.px)),
                p(s"$workerCount fibers each check ${numbersPerWorker} numbers.").style(_.margin(0.px)),
                div.style(_.row.gap(8.px))(
                    button("Start").onClick(start),
                    button("Cancel").onClick(cancel)
                ),
                fragment((0 until workerCount).map(worker)*),
                p("Status: ", running.map(if _ then "running" else "idle")).style(_.margin(0.px)),
                p("Primes found: ", total.map(_.toString)).style(_.margin(0.px)),
                p("Threads used: ", threads.map(_.toString)).style(_.margin(0.px)),
                p("Time: ", elapsed.map(_.fold("-")(d => s"${d.toMillis} ms"))).style(_.margin(0.px)),
                p("Heartbeat: ", ticks.map(_.toString)).style(_.margin(0.px))
            )
    end app

end Workers
