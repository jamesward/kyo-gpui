package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class FormsTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(480, 480)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.nonEmpty)

    private def bounds(s: Snapshot, code: Int): kyo.gpui.runtime.Rect = s.widgets(code).head.bounds.get

    private def shows(code: Int, value: String)(s: Snapshot): Boolean = s.widgets(code).exists(_.value == value)

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    private def date(y: Int, m: Int, d: Int): Date = Date.of(y, m, d).getOrElse(throw IllegalArgumentException(s"$y-$m-$d"))
    private def time(h: Int, m: Int): Time         = Time.of(h, m).getOrElse(throw IllegalArgumentException(s"$h:$m"))

    "dates, times and colors parse only real values" in {
        assert(Date.parse("2024-02-29").map(_.iso).contains("2024-02-29"))
        assert(Date.parse("2023-02-29").isEmpty)
        assert(Date.parse("2024-13-01").isEmpty)
        assert(Time.parse("09:30:15.5").map(_.iso).contains("09:30:15"))
        assert(Time.parse("24:00").isEmpty)
        assert(Rgba.parse("#ff8000").map(_.hex).contains("#FF8000"))
        assert(Rgba.parse("#FF800080").map(_.alpha).contains(128))
        assert(Rgba.parse("#ff80").isEmpty)
    }

    "a textarea follows its ref, and typing sets it" in {
        Signal.initRef("first").map { text =>
            show(Textarea(text).rows(3)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Textarea))
                    _  <- text.set("second")
                    _  <- w.await(shows(Code.Textarea, "second"))
                    _  <- w.click(s0.widgets(Code.Textarea).head)
                    _  <- w.typeText("!")
                    v  <- until(text)(_.contains("!"))
                yield
                    assert(s0.widgets(Code.Textarea).head.value == "first")
                    assert(v.contains("second") && v.contains("!"), s"typed into the textarea; ref is $v")
            }
        }
    }

    "a number input follows its ref, and its increment button steps it" in {
        Signal.initRef(5.0).map { n =>
            show(Row(NumberInput(n).range(0, 10))) { w =>
                for
                    s0 <- w.await(laidOut(Code.NumberInput))
                    _  <- n.set(7)
                    _  <- w.await(shows(Code.NumberInput, "7"))
                    b = bounds(s0, Code.NumberInput)
                    _ <- w.clickAt(b.right - 10, b.centerY)
                    v <- until(n)(_ != 7)
                yield
                    assert(s0.widgets(Code.NumberInput).head.value == "5")
                    assert(v == 8 || v == 6, s"clicked a step button; value is $v")
            }
        }
    }

    "a one-time code input follows its ref, and typing digits sets it" in {
        Signal.initRef("").map { code =>
            show(Row(OtpInput(code).length(4))) { w =>
                for
                    s0 <- w.await(laidOut(Code.OtpInput))
                    b = bounds(s0, Code.OtpInput)
                    _ <- w.clickAt(b.x + 8, b.centerY)
                    _ <- w.typeText("12")
                    v <- until(code)(_ == "12")
                    _ <- code.set("9")
                    _ <- w.await(shows(Code.OtpInput, "9"))
                yield
                    assert(s0.widgets(Code.OtpInput).head.props.get("length").contains("4"))
                    assert(v == "12")
            }
        }
    }

    "a select shows its ref, and choosing an option sets it" in {
        Signal.initRef("b").map { choice =>
            show(Column(Select(choice)("Apple" -> "a", "Banana" -> "b", "Cherry" -> "c")).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Select))
                    _  <- choice.set("c")
                    _  <- w.await(shows(Code.Select, "2"))
                    b = bounds(s0, Code.Select)
                    _ <- w.clickAt(b.centerX, b.centerY)
                    // The menu opens below the trigger, one row an option: the first is just under it.
                    _ <- w.clickAt(b.x + 20, b.bottom + b.height * 0.75)
                    v <- until(choice)(_ == "a")
                yield
                    assert(s0.widgets(Code.Select).head.value == "1")
                    assert(v == "a", s"chose the first option; ref is $v")
            }
        }
    }

    "a combobox shows its ref, and choosing an option toggles it" in {
        Signal.initRef(Set(2)).map { picked =>
            show(Column(Combobox(picked)("One" -> 1, "Two" -> 2, "Three" -> 3).asMultiple).padding(8)) { w =>
                for
                    s0 <- w.await(laidOut(Code.Combobox))
                    _  <- picked.set(Set(1, 3))
                    _  <- w.await(shows(Code.Combobox, "0,2"))
                    b = bounds(s0, Code.Combobox)
                    _ <- w.clickAt(b.centerX, b.centerY)
                    // The menu opens below the trigger: a search field, then one row an option.
                    _ <- w.clickAt(b.x + 20, b.bottom + b.height * 1.75)
                    v <- until(picked)(_ != Set(1, 3))
                yield
                    assert(s0.widgets(Code.Combobox).head.value == "1")
                    assert(v.size == 1 || v.size == 3, s"toggled one option of {1, 3}; ref is $v")
            }
        }
    }

    "a color picker shows its ref, and picking a swatch sets it" in {
        Signal.initRef(Rgba.parse("#3366CC").getOrElse(throw IllegalStateException("hex"))).map { color =>
            show(Row(ColorPicker(color).label("Accent"))) { w =>
                for
                    s0 <- w.await(laidOut(Code.ColorPicker))
                    _  <- color.set(Rgba.of(255, 0, 0).getOrElse(throw IllegalStateException("rgb")))
                    s1 <- w.await(shows(Code.ColorPicker, "#FF0000"))
                    b = bounds(s0, Code.ColorPicker)
                    _ <- w.clickAt(b.x + 8, b.centerY)
                    // The popover opens below the swatch: a tab bar, featured colors, then rows of palette colors.
                    _ <- w.clickAt(b.x + 60, b.bottom + 160)
                    v <- until(color)(_.hex != "#FF0000")
                yield
                    assert(v.hex != "#FF0000", s"picked a swatch; ref is ${v.hex}")
                    assert(s0.widgets(Code.ColorPicker).head.value == "#3366CC")
                    assert(s1.widgets(Code.ColorPicker).head.props.get("label").contains("Accent"))
            }
        }
    }

    "a calendar shows its ref, and clicking a day selects it" in {
        Signal.initRef(Maybe(date(2024, 3, 14))).map { day =>
            show(Row(Calendar(day))) { w =>
                for
                    s0 <- w.await(laidOut(Code.Calendar))
                    _  <- day.set(Absent)
                    _  <- w.await(shows(Code.Calendar, ""))
                    _  <- day.set(Present(date(2024, 3, 1)))
                    _  <- w.await(shows(Code.Calendar, "2024-03-01"))
                    b = bounds(s0, Code.Calendar)
                    // The middle of the grid is a day in the middle of the month shown, March 2024.
                    _ <- w.clickAt(b.centerX, b.y + b.height * 0.6)
                    v <- until(day)(d => d.exists(x => x.month == 3 && x.day > 1))
                yield
                    assert(s0.widgets(Code.Calendar).head.value == "2024-03-14")
                    assert(v.exists(d => d.year == 2024 && d.month == 3 && d.day > 1), s"clicked a day; ref is $v")
            }
        }
    }

    "a date picker shows its ref, and picking a day sets it" in {
        Signal.initRef(Maybe.empty[Date]).map { day =>
            show(Row(DatePicker(day).placeholder("Pick a date").asCleanable)) { w =>
                for
                    s0 <- w.await(laidOut(Code.DatePicker))
                    _  <- day.set(Present(date(2025, 12, 31)))
                    s1 <- w.await(shows(Code.DatePicker, "2025-12-31"))
                    b = bounds(s0, Code.DatePicker)
                    _ <- w.clickAt(b.centerX, b.centerY)
                    // The calendar opens below the field; its middle is a day in December 2025.
                    _ <- w.clickAt(b.x + 130, b.bottom + 170)
                    v <- until(day)(d => d.exists(_.day != 31))
                yield
                    assert(s0.widgets(Code.DatePicker).head.value == "")
                    assert(v.exists(d => d.year == 2025 && d.month == 12 && d.day != 31), s"picked a day; ref is $v")
                    assert(s1.widgets(Code.DatePicker).head.props.get("placeholder").contains("Pick a date"))
            }
        }
    }

    "a time field follows its ref, and typing digits sets it" in {
        Signal.initRef(time(9, 30)).map { t =>
            show(Row(TimeField(t))) { w =>
                for
                    s0 <- w.await(laidOut(Code.TimeField))
                    _  <- t.set(time(10, 45))
                    _  <- w.await(shows(Code.TimeField, "10:45:00"))
                    b = bounds(s0, Code.TimeField)
                    // The hour is the first segment.
                    _ <- w.clickAt(b.x + 14, b.centerY)
                    _ <- w.typeText("7")
                    v <- until(t)(_.hour != 10)
                yield
                    assert(s0.widgets(Code.TimeField).head.value == "09:30:00")
                    assert(v.hour == 7 && v.minute == 45, s"typed 7 into the hour; ref is ${v.iso}")
            }
        }
    }

end FormsTest
