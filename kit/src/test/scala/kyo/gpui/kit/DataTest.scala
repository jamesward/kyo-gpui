package kyo.gpui.kit

import kyo.*
import kyo.gpui.kit.KitHeadless.*
import kyo.gpui.runtime.FfiCodes.Widget as Code

class DataTest extends KitTest:

    private def show[A](view: => View < (Async & Scope))(f: Window => A < (Async & Scope))(using Frame): A < Async =
        KitHeadless.withView(480, 480)(view)(f)

    private def laidOut(code: Int)(s: Snapshot): Boolean = s.widgets(code).exists(_.bounds.nonEmpty)

    private def shown(text: String)(s: Snapshot): Boolean = s.labelled(text).exists(_.bounds.nonEmpty)

    private def widget(s: Snapshot, code: Int): Snapshot = s.widgets(code).head

    /** Polls `ref` until `p` holds or about five seconds pass. */
    private def until[A](ref: SignalRef[A])(p: A => Boolean)(using Frame): A < Async =
        Loop(0)(i => ref.get.map(a => if p(a) || i > 500 then Loop.done(a) else Async.sleep(10.millis).andThen(Loop.continue(i + 1))))

    "a virtual list mounts the rows around the ones it shows" in {
        assert(VirtualList.around(RowRange(0, 8)) == RowRange(0, 16))
        assert(VirtualList.around(RowRange(100, 120)) == RowRange(80, 140))
        assert(VirtualList.remount(RowRange(0, 16), RowRange(2, 10)).isEmpty)
        assert(VirtualList.remount(RowRange(0, 16), RowRange(10, 18)).contains(RowRange(2, 26)))
    }

    "the shim's reports parse" in {
        import Data.Report.*
        assert(Data.Report.parse("select 3").contains(Select(Present(3))))
        assert(Data.Report.parse("select").contains(Select(Absent)))
        assert(Data.Report.parse("sort 1 descending").contains(Sort(1, Present(SortOrder.Descending))))
        assert(Data.Report.parse("sort 0").contains(Sort(0, Absent)))
        assert(Data.Report.parse("collapse 2").contains(Expand(2, false)))
        assert(Data.Report.parse("visible 4 12").contains(Visible(RowRange(4, 12))))
        assert(Data.Report.parse("select x").isEmpty)
    }

    "a tree numbers its items depth first, and a table sorts by its columns' orderings" in {
        val roots = Chunk(TreeNode("a", TreeNode("a1"), TreeNode("a2", TreeNode("a2x"))), TreeNode("b"))
        val flat  = TreeView.flatten(roots)
        assert(flat.map(p => (p.node.value, p.depth)) == Chunk(("a", 0), ("a1", 1), ("a2", 1), ("a2x", 2), ("b", 0)))
        assert(TreeView.openIndices(flat, Set("a2", "b", "a1")) == Chunk(2))
        val columns = Chunk(TableColumn[(String, Int)]("Name")(_._1), TableColumn[(String, Int)]("Age")(_._2.toString).sortBy(_._2))
        val rows    = Chunk(("Ada", 36), ("Bob", 7), ("Cy", 50))
        assert(TableView.sorted(rows, columns, Present(TableSort(1, SortOrder.Descending))).map(_._1) == Chunk("Cy", "Ada", "Bob"))
        assert(TableView.sorted(rows, columns, Present(TableSort(0, SortOrder.Ascending))) == rows, "an unsortable column")
        assert(TableView.pack(rows.take(2), columns) == "Ada\u001f36\u001eBob\u001f7")
    }

    "a list shows its rows and its selection, and clicking a row selects it" in {
        for
            fruit <- Signal.initRef(Chunk("Apple", "Banana", "Cherry"))
            pick  <- Signal.initRef(Maybe("Banana"))
            r <- show(ListView(fruit, pick)(Label(_)).height(200)) { w =>
                for
                    s0 <- w.await(s => laidOut(Code.ListView)(s) && shown("Cherry")(s))
                    _  <- pick.set(Present("Cherry"))
                    _  <- w.await(_.widgets(Code.ListView).exists(_.value == "2"))
                    _  <- w.click(s0.labelled("Apple").get)
                    v  <- until(pick)(_.contains("Apple"))
                    _  <- fruit.set(Chunk("Apple", "Banana", "Cherry", "Date"))
                    s1 <- w.await(shown("Date"))
                yield
                    assert(widget(s0, Code.ListView).value == "1")
                    assert(v.contains("Apple"), s"clicked Apple; ref is $v")
                    assert(s1.labelled("Date").exists(d => s1.labelled("Cherry").exists(_.bounds.get.bottom <= d.bounds.get.y)))
            }
        yield r
    }

    "a virtual list mounts only the rows near the screen, and remounts them as it scrolls" in {
        Signal.initRef(Chunk.from((0 until 10000).map(i => s"Row $i"))).map { rows =>
            show(VirtualList(rows)(Label(_)).rowHeight(30).height(300)) { w =>
                for
                    s0 <- w.await(s => laidOut(Code.VirtualList)(s) && shown("Row 0")(s))
                    b = widget(s0, Code.VirtualList).bounds.get
                    _  <- w.scrollAt(b.centerX, b.centerY, -3000)
                    s1 <- w.await(shown("Row 105"))
                    _  <- rows.set(Chunk("Only", "Three", "Rows"))
                    s2 <- w.await(shown("Rows"))
                yield
                    val list = widget(s0, Code.VirtualList)
                    assert(list.props.get("count").contains("10000"))
                    assert(list.children.size < 60, s"mounted ${list.children.size} rows")
                    assert(s0.labelled("Row 5000").isEmpty)
                    assert(s1.labelled("Row 0").isEmpty, s"row 0 is far above the screen once scrolled; mounted ${widget(s1, Code.VirtualList).widgetTexts}")
                    assert(widget(s2, Code.VirtualList).props.get("count").contains("3"))
            }
        }
    }

    final private case class Person(name: String, age: Int) derives CanEqual

    "a table shows its rows and selection, sorts by its sort ref, and clicking a row selects it" in {
        val ada = Person("Ada", 36)
        for
            people <- Signal.initRef(Chunk(ada, Person("Bob", 7), Person("Cy", 50)))
            pick   <- Signal.initRef(Maybe(ada))
            order  <- Signal.initRef(Maybe.empty[TableSort])
            table = TableView(people, pick)(
                TableColumn[Person]("Name")(_.name).sortable,
                TableColumn[Person]("Age")(_.age.toString).sortBy(_.age).width(80)
            ).withSort(order)
            r <- show(Column(table).padding(8)) { w =>
                for
                    s0 <- w.await(s => laidOut(Code.TableView)(s) && s.widgets(Code.TableView).exists(_.props.contains("cells")))
                    _  <- order.set(Present(TableSort(1, SortOrder.Descending)))
                    // Each prop follows its own signal, so wait for the sorted cells too, not just the sort.
                    s1 <- w.await(_.widgets(Code.TableView).exists(t =>
                        t.props.get("sort").contains("1 descending") && t.props.get("cells").exists(_.startsWith("Cy\u001f50"))
                    ))
                    _  <- w.await(_.widgets(Code.TableView).exists(_.value == "1"))
                    b = widget(s0, Code.TableView).bounds.get
                    // Under the header row, one 32 pixel row a person: the third is Bob's.
                    _ <- w.clickAt(b.x + 40, b.y + 32 + 2 * 32 + 16)
                    v <- until(pick)(_.exists(_.name == "Bob"))
                    _ <- people.updateAndGet(_ :+ Person("Dee", 90))
                    s2 <- w.await(_.widgets(Code.TableView).exists(t =>
                        t.props.get("rows").contains("4") && t.props.get("cells").exists(_.startsWith("Dee\u001f90")) && t.value == "3"
                    ))
                    // The sort button sits at the right end of the Name column's 120 pixel header cell.
                    _ <- w.clickAt(b.x + 120 - 14, b.y + 16)
                    o <- until(order)(_.exists(_.column == 0))
                yield
                    assert(o.contains(TableSort(0, SortOrder.Descending)), s"clicked Name's sort button; sort is $o")
                    assert(widget(s0, Code.TableView).value == "0")
                    assert(widget(s0, Code.TableView).props.get("cells").contains("Ada\u001f36\u001eBob\u001f7\u001eCy\u001f50"))
                    assert(widget(s1, Code.TableView).props.get("cells").exists(_.startsWith("Cy\u001f50")))
                    assert(v.exists(_.name == "Bob"), s"clicked Bob's row; ref is $v")
                    assert(widget(s2, Code.TableView).props.get("cells").exists(_.startsWith("Dee\u001f90")))
                    assert(widget(s2, Code.TableView).value == "3", "Bob stays selected, now fourth")
            }
        yield r
        end for
    }

    "a tree shows its open folders' items, follows its refs, and clicking a folder selects and opens it" in {
        val tree = Chunk(TreeNode("Fruit", TreeNode("Apple"), TreeNode("Banana")), TreeNode("Veg", TreeNode("Carrot")))
        for
            roots <- Signal.initRef(tree)
            pick  <- Signal.initRef(Maybe.empty[String])
            open  <- Signal.initRef(Set("Fruit"))
            r <- show(TreeView(roots, pick)(Label(_)).withExpanded(open)) { w =>
                for
                    s0 <- w.await(s => laidOut(Code.TreeView)(s) && shown("Banana")(s))
                    _  <- pick.set(Present("Banana"))
                    _  <- w.await(_.widgets(Code.TreeView).exists(_.value == "2"))
                    _  <- w.click(s0.labelled("Veg").get)
                    v  <- until(pick)(_.contains("Veg"))
                    o  <- until(open)(_.contains("Veg"))
                    s1 <- w.await(shown("Carrot"))
                    _  <- open.set(Set("Veg"))
                    s2 <- w.await(s => !shown("Apple")(s))
                    _  <- roots.set(tree :+ TreeNode("Nuts"))
                    s3 <- w.await(shown("Nuts"))
                yield
                    assert(widget(s0, Code.TreeView).props.get("structure").contains("0,1,1,0,1"))
                    assert(s0.labelled("Carrot").forall(_.bounds.isEmpty), "Veg starts closed")
                    assert(v.contains("Veg") && o == Set("Fruit", "Veg"), s"clicked Veg; selected $v, open $o")
                    assert(widget(s1, Code.TreeView).props.get("expanded").contains("0,3"))
                    assert(shown("Carrot")(s2))
                    assert(widget(s3, Code.TreeView).props.get("structure").contains("0,1,1,0,1,0"))
            }
        yield r
        end for
    }

end DataTest
