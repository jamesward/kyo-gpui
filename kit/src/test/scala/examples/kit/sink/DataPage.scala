package examples.kit.sink

import kyo.*
import kyo.gpui.kit.*

/** A planet, a row of the table. */
final case class Planet(name: String, moons: Int, radiusKm: Int) derives CanEqual

/** A list, a virtual list of 10,000 rows, a sortable table and a tree, each with its selection shown. */
object DataPage extends Page("Data"):

    private val fruit = Chunk("Apple", "Banana", "Cherry", "Damson", "Elderberry", "Fig", "Grape", "Huckleberry")

    private val planets = Chunk(
        Planet("Mercury", 0, 2440),
        Planet("Venus", 0, 6052),
        Planet("Earth", 1, 6371),
        Planet("Mars", 2, 3390),
        Planet("Jupiter", 95, 69911),
        Planet("Saturn", 146, 58232),
        Planet("Uranus", 28, 25362),
        Planet("Neptune", 16, 24622)
    )

    private val files = Chunk(
        TreeNode("src", TreeNode("main", TreeNode("App.scala"), TreeNode("View.scala")), TreeNode("test", TreeNode("AppTest.scala"))),
        TreeNode("build.sbt"),
        TreeNode("README.md")
    )

    private def chosen[A](selected: Signal[Maybe[A]])(show: A => String)(using Frame): View =
        Label(selected.map(_.fold("Nothing selected")(a => s"Selected: ${show(a)}")))

    def view(using Frame): View < (Async & Scope) =
        for
            pickedFruit  <- Signal.initRef(Maybe("Cherry"))
            pickedPlanet <- Signal.initRef(Maybe.empty[Planet])
            sort         <- Signal.initRef(Maybe(TableSort(2, SortOrder.Descending)))
            pickedFile   <- Signal.initRef(Maybe.empty[String])
            open         <- Signal.initRef(Set("src"))
        yield page(
            section("List")(ListView(fruit, pickedFruit)(f => Label(f)).height(200), chosen(pickedFruit)(identity)),
            section("Virtual list of 10,000 rows")(VirtualList(Chunk.from(1 to 10000))(i => Label(s"Row $i")).height(200)),
            section("Table, sorted by radius; the column buttons sort it")(
                TableView(planets, pickedPlanet)(
                    TableColumn[Planet]("Planet")(_.name).width(160).sortable,
                    TableColumn[Planet]("Moons")(_.moons.toString).sortBy(_.moons),
                    TableColumn[Planet]("Radius (km)")(_.radiusKm.toString).width(140).sortBy(_.radiusKm)
                ).withSort(sort).stripe.height(260),
                chosen(pickedPlanet)(_.name),
                Label(sort.map(_.fold("Unsorted")(s => s"Sorted by column ${s.column + 1}, ${s.order.toString.toLowerCase}")))
            ),
            section("Tree")(
                TreeView(files, pickedFile)(f => Label(f)).withExpanded(open).height(200),
                chosen(pickedFile)(identity)
            )
        )

end DataPage
