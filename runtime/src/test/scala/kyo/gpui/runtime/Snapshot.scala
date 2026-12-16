package kyo.gpui.runtime

import kyo.*

/** A node's laid-out bounds in window coordinates. */
final case class Rect(x: Double, y: Double, width: Double, height: Double) derives CanEqual:
    def centerX: Double = x + width / 2
    def centerY: Double = y + height / 2
    def right: Double   = x + width
    def bottom: Double  = y + height

/** One node of the shim's retained tree, as `kg_test_snapshot` reports it after drawing a frame.
  *
  * @param widget
  *   a widget node's `FfiCodes.Widget` code, else 0
  * @param value
  *   the value the shim holds for a widget: an input's last set text, a checkbox's `true` or `false`, a progress bar's percentage
  */
final case class Snapshot(
    id: Long,
    kind: Int,
    widget: Int,
    clickable: Boolean,
    bounds: Maybe[Rect],
    text: String,
    children: Chunk[Snapshot],
    value: String = "",
    props: Map[String, String] = Map.empty
):
    def isText: Boolean   = kind == FfiCodes.NodeKind.Text
    def isWidget: Boolean = kind == FfiCodes.NodeKind.Widget

    /** The concatenated text of every text node and widget under this one, in order. */
    def textContent: String = if isText || isWidget then text else children.map(_.textContent).mkString

    /** The text of every widget under this one that has text, in order. */
    def widgetTexts: Chunk[String] = all.filter(_.isWidget).map(_.text).filter(_.nonEmpty)

    /** The widgets of `FfiCodes.Widget` code `code`, in order. */
    def widgets(code: Int): Chunk[Snapshot] = all.filter(n => n.isWidget && n.widget == code)

    /** The widget whose text is `value`. */
    def widgetWithText(value: String): Maybe[Snapshot] = find(n => n.isWidget && n.text == value)

    def all: Chunk[Snapshot] = Chunk(this) ++ children.flatMap(_.all)

    def find(p: Snapshot => Boolean): Maybe[Snapshot] = Maybe.fromOption(all.find(p))

    /** The clickable node whose text content is `label`. */
    def clickable(label: String): Maybe[Snapshot] = find(n => n.clickable && n.textContent == label)

    /** The text node whose text is `value`. */
    def textNode(value: String): Maybe[Snapshot] = find(n => n.isText && n.text == value)

end Snapshot

object Snapshot:

    val empty: Snapshot = Snapshot(0, 0, 0, false, Absent, "", Chunk.empty)

    final private case class Row(depth: Int, node: Snapshot)

    /** Parses `kg_test_snapshot`'s format: one node a line, depth first, tab-separated fields. */
    def parse(s: String): Snapshot =
        val rows = s.linesIterator.filter(_.nonEmpty).map(row).toList

        def node(head: Row, rest: List[Row]): (Snapshot, List[Row]) =
            val (children, remaining) = siblings(head.depth + 1, rest, Chunk.empty)
            (head.node.copy(children = children), remaining)

        def siblings(depth: Int, rest: List[Row], acc: Chunk[Snapshot]): (Chunk[Snapshot], List[Row]) =
            rest match
                case head :: tail if head.depth == depth =>
                    val (n, remaining) = node(head, tail)
                    siblings(depth, remaining, acc :+ n)
                case _ => (acc, rest)

        rows match
            case head :: tail => node(head, tail)._1
            case Nil          => empty
    end parse

    private def row(line: String): Row =
        val f = line.split('\t')
        val bounds =
            if f(4) == "-" then Absent
            else Present(Rect(f(4).toDouble, f(5).toDouble, f(6).toDouble, f(7).toDouble))
        val text = if f.length > 8 then unescape(f(8)) else ""
        // A widget's kind reads `2.<widget code>`.
        val kind = f(2).split('.')
        val widget = if kind.length > 1 then kind(1).toInt else 0
        val value  = if f.length > 9 then unescape(f(9)) else ""
        val props = if f.length > 10 && f(10).nonEmpty then
            unescape(f(10)).split('\u0001').toSeq.map(_.split("=", 2)).collect { case Array(k, v) => k -> v }.toMap
        else Map.empty[String, String]
        Row(f(0).toInt, Snapshot(f(1).toLong, kind(0).toInt, widget, (f(3).toInt & 1) != 0, bounds, text, Chunk.empty, value, props))
    end row

    private def unescape(s: String): String =
        val out     = new StringBuilder
        var escaped = false
        s.foreach { c =>
            if escaped then
                out.append(c match
                    case 't' => '\t'
                    case 'n' => '\n'
                    case o   => o)
                escaped = false
            else if c == '\\' then escaped = true
            else discard(out.append(c))
        }
        out.toString
    end unescape

end Snapshot
