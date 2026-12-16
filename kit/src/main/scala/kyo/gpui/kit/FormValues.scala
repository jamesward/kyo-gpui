package kyo.gpui.kit

import kyo.*

/** A calendar date, as [[Calendar]] and [[DatePicker]] show and set it. Only real dates exist: build one with [[Date.of]]. */
final case class Date private (year: Int, month: Int, day: Int) derives CanEqual:
    /** `YYYY-MM-DD`. */
    def iso: String = f"$year%04d-$month%02d-$day%02d"

object Date:
    /** The date, if `month` (1 to 12) has a day `day` in `year`. */
    def of(year: Int, month: Int, day: Int): Maybe[Date] =
        if year < 1 || year > 9999 || month < 1 || month > 12 || day < 1 || day > daysIn(year, month) then Absent
        else Present(Date(year, month, day))

    /** A date in `YYYY-MM-DD` form. */
    def parse(iso: String): Maybe[Date] =
        iso.split('-') match
            case Array(y, m, d) if y.length == 4 && m.length == 2 && d.length == 2 =>
                Maybe.fromOption(for yy <- y.toIntOption; mm <- m.toIntOption; dd <- d.toIntOption yield (yy, mm, dd))
                    .flatMap(of(_, _, _))
            case _ => Absent

    private def daysIn(year: Int, month: Int): Int =
        month match
            case 2                => if (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 then 29 else 28
            case 4 | 6 | 9 | 11   => 30
            case _                => 31
end Date

/** A time of day, as [[TimeField]] shows and sets it. Build one with [[Time.of]]. */
final case class Time private (hour: Int, minute: Int, second: Int) derives CanEqual:
    /** `HH:MM:SS`. */
    def iso: String = f"$hour%02d:$minute%02d:$second%02d"

object Time:
    /** The time, if `hour` is 0 to 23 and `minute` and `second` are 0 to 59. */
    def of(hour: Int, minute: Int, second: Int = 0): Maybe[Time] =
        if hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59 then Absent
        else Present(Time(hour, minute, second))

    /** A time in `HH:MM` or `HH:MM:SS` form; a fraction of a second is dropped. */
    def parse(iso: String): Maybe[Time] =
        iso.takeWhile(_ != '.').split(':') match
            case Array(h, m)    => parts(h, m, "00")
            case Array(h, m, s) => parts(h, m, s)
            case _              => Absent

    private def parts(h: String, m: String, s: String): Maybe[Time] =
        if Seq(h, m, s).exists(_.length != 2) then Absent
        else
            Maybe.fromOption(for hh <- h.toIntOption; mm <- m.toIntOption; ss <- s.toIntOption yield (hh, mm, ss))
                .flatMap(of(_, _, _))
end Time

/** A color, as [[ColorPicker]] shows and sets it: red, green, blue and alpha, each 0 to 255. Build one with [[Rgba.of]] or
  * [[Rgba.parse]].
  */
final case class Rgba private (red: Int, green: Int, blue: Int, alpha: Int) derives CanEqual:
    /** `#RRGGBB`, or `#RRGGBBAA` when it isn't opaque. */
    def hex: String =
        val rgb = f"#$red%02X$green%02X$blue%02X"
        if alpha == 255 then rgb else f"$rgb$alpha%02X"

object Rgba:
    /** The color, if each channel is 0 to 255. */
    def of(red: Int, green: Int, blue: Int, alpha: Int = 255): Maybe[Rgba] =
        if Seq(red, green, blue, alpha).exists(c => c < 0 || c > 255) then Absent
        else Present(Rgba(red, green, blue, alpha))

    /** A color in `#RRGGBB` or `#RRGGBBAA` form (the `#` is optional). */
    def parse(hex: String): Maybe[Rgba] =
        val digits = hex.stripPrefix("#")
        if (digits.length != 6 && digits.length != 8) || !digits.forall(Character.digit(_, 16) >= 0) then Absent
        else
            val channels = digits.grouped(2).map(Integer.parseInt(_, 16)).toSeq
            of(channels(0), channels(1), channels(2), if digits.length == 8 then channels(3) else 255)
    end parse
end Rgba
