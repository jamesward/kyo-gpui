package kyo.gpui

import examples.Workers
import kyo.*

class WorkersTest extends GpuiTest:

    private def workers[A](numbersPerWorker: Int)(f: Headless.Window => A < (Async & Scope))(using Frame): A < Async =
        Headless.withUI(Workers.width, Workers.height)(Workers.app(numbersPerWorker))(f)

    private def press(w: Headless.Window, label: String)(using Frame): Unit < Async =
        w.await(_.clickable(label).nonEmpty).map(s => w.click(s.clickable(label).get))

    /** Primes below `n`, by a sieve, to check the workers' trial division against. */
    private def primesBelow(n: Int): Int =
        val composite = new Array[Boolean](n)
        (2 until n).count { i =>
            val prime = !composite(i)
            if prime then (i.toLong * i until n.toLong by i).foreach(j => composite(j.toInt) = true)
            prime
        }
    end primesBelow

    "isPrime agrees with a sieve" in {
        assert((0 until 10_000).count(Workers.isPrime) == primesBelow(10_000))
    }

    "the workers together count every prime in range" in {
        val n        = 20_000
        val expected = primesBelow(Workers.workerCount * n)
        workers(n) { w =>
            for
                _ <- press(w, "Start")
                // Each line follows its own signal through its own region, so "idle" can render before the time does.
                s <- w.await(s =>
                    s.textContent.contains(s"Primes found: $expected") && s.textContent.contains("Status: idle") &&
                        !s.textContent.contains("Time: -")
                )
            yield
                assert(s.textContent.contains(s"Primes found: $expected"), s.textContent)
                assert(s.textContent.contains("Status: idle"), s.textContent)
                assert(!s.textContent.contains("Time: -"), s.textContent)
        }
    }

    "Cancel interrupts the workers while the heartbeat keeps ticking" in {
        workers(50_000_000) { w =>
            def heartbeat(s: Snapshot): Int =
                s.textContent.split("Heartbeat: ").lift(1).flatMap(_.takeWhile(_.isDigit).toIntOption).getOrElse(-1)
            for
                _      <- press(w, "Start")
                during <- w.await(s => s.textContent.contains("Status: running") && !s.textContent.contains("Worker 1: 0%,"))
                later  <- w.await(s => heartbeat(s) > heartbeat(during) + 2)
                _      <- press(w, "Cancel")
                after  <- w.await(_.textContent.contains("Status: idle"))
            yield
                assert(during.textContent.contains("Status: running"), during.textContent)
                assert(heartbeat(later) > heartbeat(during) + 2, s"heartbeat stalled: ${heartbeat(during)} -> ${heartbeat(later)}")
                assert(after.textContent.contains("Status: idle"), after.textContent)
                assert(after.textContent.contains("Time: -"), after.textContent)
        }
    }

end WorkersTest
