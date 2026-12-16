package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.internal.WidgetView
import kyo.gpui.kit.internal.Widgets
import kyo.gpui.kit.internal.Widgets.Prop
import kyo.gpui.runtime.FfiCodes.Widget as Code

/** An item of a [[Sidebar]]: a label, the value it selects, and the items nested under it, shown open. */
final case class SidebarItem[A](label: String, value: A, children: Chunk[SidebarItem[A]])

object SidebarItem:
    def apply[A](label: String, value: A, children: SidebarItem[A]*): SidebarItem[A] = SidebarItem(label, value, Chunk.from(children))

/** A labelled group of [[SidebarItem]]s. */
final case class SidebarGroup[A](label: String, items: Chunk[SidebarItem[A]])

object SidebarGroup:
    def apply[A](label: String)(items: SidebarItem[A]*): SidebarGroup[A] = SidebarGroup(label, Chunk.from(items))

/** A navigation sidebar of `groups` of items, with an optional header and footer, bound both ways to `selected`: clicking an item
  * selects its value, and setting `selected` highlights the first item with it. [[withCollapsed]] adds a button that collapses it
  * to a narrow strip, bound both ways to a ref. It fills its parent's height, or [[height]] pixels.
  */
final case class Sidebar[A](
    selected: SignalRef[A],
    groups: Chunk[SidebarGroup[A]],
    collapsed: Maybe[SignalRef[Boolean]] = Absent,
    header: Maybe[View] = Absent,
    footer: Maybe[View] = Absent,
    height: Maybe[Double] = Absent
)(using CanEqual[A, A]) extends View with WidgetView:
    def withCollapsed(ref: SignalRef[Boolean]): Sidebar[A] = copy(collapsed = Present(ref))
    def header(view: View): Sidebar[A]                     = copy(header = Present(view))
    def footer(view: View): Sidebar[A]                     = copy(footer = Present(view))
    def height(px: Double): Sidebar[A]                     = copy(height = Present(px))

    private[kit] def mount(parent: Long)(using Frame) =
        val items = Sidebar.flatten(groups)
        val props = Seq[(String, Prop)]("groups" -> groups.size.toString, "count" -> items.size.toString,
            "header" -> header.nonEmpty.toString, "footer" -> footer.nonEmpty.toString, "collapsible" -> collapsed.nonEmpty.toString) ++
            groups.zipWithIndex.map((g, i) => s"group.$i" -> (g.label: Prop)) ++
            items.zipWithIndex.flatMap { case ((item, depth, group), i) =>
                Seq[(String, Prop)](s"item.$i" -> item.label, s"depth.$i" -> depth.toString, s"in.$i" -> group.toString)
            } ++ height.toOption.map(h => "height" -> (h.toString: Prop))
        Widgets.node(parent, Code.Sidebar, props*).map { id =>
            header.fold(Kyo.unit)(Widgets.slot(id, _))
                .andThen(footer.fold(Kyo.unit)(Widgets.slot(id, _)))
                .andThen(collapsed.fold(Kyo.unit)(c => Widgets.prop(id, "collapsed", c.map(_.toString))))
                .andThen(Widgets.value(id, selected)(a =>
                    items.indexWhere(_._1.value == a) match
                        case -1 => ""
                        case i  => i.toString
                ))
                .andThen(Widgets.onChange(id)(s =>
                    s.split(' ').toList match
                        case "select" :: i :: Nil      => Maybe.fromOption(i.toIntOption.flatMap(items.lift)).fold(Kyo.unit)(e => selected.set(e._1.value))
                        case "collapsed" :: b :: Nil   => collapsed.fold(Kyo.unit)(c => b.toBooleanOption.fold(Kyo.unit)(c.set))
                        case _                         => Kyo.unit
                ))
        }
    end mount
end Sidebar

object Sidebar:
    def apply[A](selected: SignalRef[A])(groups: SidebarGroup[A]*)(using CanEqual[A, A]): Sidebar[A] =
        Sidebar(selected, Chunk.from(groups))

    /** Every item in depth-first order, with its depth and its group's index. */
    private def flatten[A](groups: Chunk[SidebarGroup[A]]): Chunk[(SidebarItem[A], Int, Int)] =
        def walk(item: SidebarItem[A], depth: Int, group: Int): Chunk[(SidebarItem[A], Int, Int)] =
            Chunk((item, depth, group)) ++ item.children.flatMap(walk(_, depth + 1, group))
        groups.zipWithIndex.flatMap((g, i) => g.items.flatMap(walk(_, 0, i)))
end Sidebar

/** A setting: a title, an optional description, and the view that changes it (a switch, an input, a select). */
final case class SettingsItem(title: String, field: View, description: Maybe[String] = Absent):
    def description(text: String): SettingsItem = copy(description = Present(text))

/** A titled group of [[SettingsItem]]s on a [[SettingsPage]]. */
final case class SettingsGroup(title: String, items: Chunk[SettingsItem])

object SettingsGroup:
    def apply(title: String)(items: SettingsItem*): SettingsGroup = SettingsGroup(title, Chunk.from(items))

/** A page of [[Settings]]. */
final case class SettingsPage(title: String, groups: Chunk[SettingsGroup])

object SettingsPage:
    def apply(title: String)(groups: SettingsGroup*): SettingsPage = SettingsPage(title, Chunk.from(groups))

/** A settings window's content, [[height]] pixels tall: the pages' titles in a sidebar, with a search field ([[unsearchable]] leaves
  * it out) that filters the settings, beside the groups of the page on display, bound both ways to `page`, its index: choosing a
  * page in the sidebar sets it, and setting it shows that page. Only the fields of the page on display are built.
  */
final case class Settings(page: SignalRef[Int], pages: Chunk[SettingsPage], searchable: Boolean = true, height: Double = 400)
    extends View with WidgetView:
    def unsearchable: Settings        = copy(searchable = false)
    def height(px: Double): Settings  = copy(height = px)

    private[kit] def mount(parent: Long)(using Frame) =
        val groups = pages.zipWithIndex.flatMap((p, pi) => p.groups.map(_ -> pi))
        val items  = groups.zipWithIndex.flatMap { case ((g, _), gi) => g.items.map(_ -> gi) }
        val props = Seq[(String, Prop)]("pages" -> pages.size.toString, "groups" -> groups.size.toString, "count" -> items.size.toString,
            "searchable" -> searchable.toString, "height" -> height.toString) ++
            pages.zipWithIndex.map((p, i) => s"page.$i" -> (p.title: Prop)) ++
            groups.zipWithIndex.flatMap { case ((g, pi), i) => Seq[(String, Prop)](s"group.$i" -> g.title, s"on.$i" -> pi.toString) } ++
            items.zipWithIndex.flatMap { case ((item, gi), i) =>
                Seq[(String, Prop)](s"item.$i" -> item.title, s"in.$i" -> gi.toString) ++
                    item.description.toOption.map(d => s"description.$i" -> (d: Prop))
            }
        Widgets.node(parent, Code.Settings, props*).map { id =>
            Kyo.foreachDiscard(items)((item, _) => Widgets.slot(id, item.field))
                .andThen(Widgets.value(id, page)(_.toString))
                .andThen(Widgets.bind(id, page)(s => if s.startsWith("page ") then Maybe.fromOption(s.stripPrefix("page ").toIntOption) else Absent))
        }
    end mount
end Settings

object Settings:
    def apply(page: SignalRef[Int])(pages: SettingsPage*): Settings = Settings(page, Chunk.from(pages))
