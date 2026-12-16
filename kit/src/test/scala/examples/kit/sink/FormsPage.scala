package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A form of every input, its values (including [[Date]], [[Time]] and [[Rgba]]) shown as they change. */
object FormsPage extends Page("Forms"):

    private def date(y: Int, m: Int, d: Int): Date = Date.of(y, m, d).getOrElse(throw IllegalArgumentException(s"$y-$m-$d"))
    private def time(h: Int, m: Int): Time         = Time.of(h, m).getOrElse(throw IllegalArgumentException(s"$h:$m"))
    private def rgba(hex: String): Rgba            = Rgba.parse(hex).getOrElse(throw IllegalArgumentException(hex))

    private val languages = Chunk("Scala", "Rust", "Kotlin", "Haskell", "OCaml")

    def view(using Frame): View < (Async & Scope) =
        for
            email     <- Signal.initRef("")
            bio       <- Signal.initRef("")
            seats     <- Signal.initRef(3.0)
            code      <- Signal.initRef("")
            plan      <- Signal.initRef(Plan.Free)
            langs     <- Signal.initRef(Set("Scala"))
            color     <- Signal.initRef(rgba("#3B82F6"))
            day       <- Signal.initRef(Maybe(date(2025, 6, 2)))
            due       <- Signal.initRef(Maybe.empty[Date])
            at        <- Signal.initRef(time(9, 30))
            submitted <- Signal.initRef(0)
        yield
            val emailError = email.map(e => if e.isEmpty || e.contains('@') then "" else "An email address has an @")
            val summary = Chunk(
                email.map(e => s"Email: $e"),
                bio.map(b => s"Bio: ${b.length} characters"),
                seats.map(n => s"Seats: ${n.round}"),
                code.map(c => s"Code: $c"),
                plan.map(p => s"Plan: $p"),
                langs.map(ls => s"Languages: ${ls.toSeq.sorted.mkString(", ")}"),
                color.map(c => s"Color: ${c.hex}"),
                day.map(d => s"Calendar: ${d.fold("none")(_.iso)}"),
                due.map(d => s"Due: ${d.fold("none")(_.iso)}"),
                at.map(t => s"Time: ${t.iso}"),
                submitted.map(n => s"Submitted $n times")
            )
            page(
                Form(
                    FormField("Email", Input(email).placeholder("you@example.com")).asRequired.error(emailError),
                    FormField("Seats", NumberInput(seats).range(1, 50)).description("From 1 to 50"),
                    FormField("Bio", Textarea(bio).placeholder("About you").rows(3)).span(2),
                    FormField("One-time code", OtpInput(code).groups(2)),
                    FormField("Plan", Select(plan)(Plan.values.map(p => p.toString -> p).toSeq*).placeholder("Choose a plan")),
                    FormField("Languages", Combobox(langs, languages.map(l => l -> l)).asMultiple.placeholder("Pick languages")),
                    FormField("Color", ColorPicker(color).label("Accent")),
                    FormField("Due date", DatePicker(due).placeholder("Pick a day").asCleanable),
                    FormField("Time", TimeField(at).asTwelveHour),
                    FormField("Calendar", Calendar(day)).span(2)
                ).columns(2).footer(Button("Submit").primary.onClick(submitted.getAndUpdate(_ + 1))),
                section("Values")(summary.map(Label(_)).toSeq*)
            )

end FormsPage
