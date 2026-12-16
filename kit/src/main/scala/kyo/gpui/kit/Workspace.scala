package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.Events
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** Where a [[DockPanel]] starts out in a [[DockArea]]. */
enum DockSide derives CanEqual:
    case Center, Left, Right, Bottom

/** A panel of a [[DockArea]]: `content` under a tab titled `title`, starting out on `side`. */
final case class DockPanel(title: String, content: View, side: DockSide = DockSide.Center)

/** An IDE-style workspace, [[height]] pixels tall: the center and the docks around it, each side's panels as tabs. The user drags
  * tabs between sides and into splits, resizes the docks and collapses them. The panels are fixed: the user can't close one.
  */
final case class DockArea(panels: Chunk[DockPanel], height: Double = 400) extends View with WidgetView:
    def height(px: Double): DockArea = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val props = Seq[(String, Prop)]("count" -> panels.size.toString, "height" -> height.toString) ++
            panels.zipWithIndex.flatMap((p, i) => Seq[(String, Prop)](s"title.$i" -> p.title, s"side.$i" -> p.side.toString.toLowerCase))
        Widgets.node(parent, Code.Dock, props*).map(id => Kyo.foreachDiscard(panels)(p => Widgets.slot(id, p.content)))
end DockArea

object DockArea:
    def apply(panels: DockPanel*): DockArea = DockArea(Chunk.from(panels))

/** A question of a [[Questionnaire]]: a title, its choices, and whether several may be chosen and an answer is needed. */
final case class Question(title: String, choices: Chunk[String], multiple: Boolean = false, required: Boolean = false, description: Maybe[String] = Absent):
    def asMultiple: Question                = copy(multiple = true)
    def asRequired: Question                = copy(required = true)
    def description(text: String): Question = copy(description = Present(text))

object Question:
    def apply(title: String)(choices: String*): Question = Question(title, Chunk.from(choices))

/** Questions asked one at a time, with previous, next and submit buttons, bound both ways to `answers`, each answered question's
  * index to the indices of its chosen choices: choosing sets it, and setting it marks those choices. Submitting checks that the
  * required questions are answered, then runs [[onSubmit]].
  */
final case class Questionnaire(answers: SignalRef[Map[Int, Set[Int]]], questions: Chunk[Question], onSubmit: Maybe[Any < Async] = Absent)
    extends View with WidgetView:
    def onSubmit(action: => Any < Async): Questionnaire = copy(onSubmit = Present(action))

    private[kit] def mount(parent: Long)(using Frame) =
        val props = Seq[(String, Prop)]("count" -> questions.size.toString) ++ questions.zipWithIndex.flatMap { (q, i) =>
            Seq[(String, Prop)](s"question.$i" -> q.title, s"multiple.$i" -> q.multiple.toString, s"required.$i" -> q.required.toString,
                s"choices.$i" -> q.choices.size.toString) ++ q.choices.zipWithIndex.map((c, k) => s"choice.$i.$k" -> (c: Prop)) ++
                q.description.toOption.map(d => s"description.$i" -> (d: Prop))
        }
        Widgets.node(parent, Code.Questionnaire, props*).map { id =>
            Kyo.foreachDiscard(questions.flatMap(_.choices))(c => Widgets.slot(id, Label(c)))
                .andThen(Widgets.value(id, answers)(Questionnaire.show))
                .andThen(Widgets.onChange(id)(s =>
                    s.split(' ').toList match
                        case "answer" :: q :: rest =>
                            val chosen = rest.headOption.toList.flatMap(_.split(',')).flatMap(_.toIntOption).toSet
                            q.toIntOption.fold(Kyo.unit)(q => answers.updateAndGet(a => if chosen.isEmpty then a - q else a + (q -> chosen)).unit)
                        case "submit" :: Nil => onSubmit.fold(Kyo.unit)(action => Sync.defer(Events.start(action)))
                        case _               => Kyo.unit
                ))
        }
    end mount
end Questionnaire

object Questionnaire:
    def apply(answers: SignalRef[Map[Int, Set[Int]]])(questions: Question*): Questionnaire = Questionnaire(answers, Chunk.from(questions))

    private def show(answers: Map[Int, Set[Int]]): String =
        answers.toSeq.sortBy(_._1).map((q, cs) => s"$q:${cs.toSeq.sorted.mkString(",")}").mkString(";")
end Questionnaire
