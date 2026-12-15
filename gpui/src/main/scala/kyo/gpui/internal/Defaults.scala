package kyo.gpui.internal

import kyo.*
import kyo.UI.Ast.*
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.*

/** Default element styles, standing in for a browser's user-agent stylesheet.
  *
  * GPUI has flexbox but no inline text flow, so every element is a flex container: block elements stack their children in a column,
  * and inline elements, headings, paragraphs and any element with a direct text child lay theirs out in a wrapping row. A user style
  * is lowered after these defaults and overrides them.
  */
private[gpui] object Defaults:

    private def set(id: Long, prop: Int, i: Int = 0, a: Float = 0, b: Float = 0, c: Float = 0, d: Float = 0, state: Int = State.Base): Unit =
        Ffi.kg_style_set(id, state, prop, i, a, b, c, d)

    private def layout(id: Long, row: Boolean): Unit =
        set(id, Prop.Display)
        if row then
            set(id, Prop.FlexDirection, i = 0)
            set(id, Prop.FlexWrap, i = 1)
            set(id, Prop.AlignItems, i = 4)
        else set(id, Prop.FlexDirection, i = 1)
        end if
    end layout

    def root(id: Long): Unit =
        layout(id, row = false)
        set(id, Prop.Width, i = LengthUnit.Fraction, a = 1)
        set(id, Prop.Height, i = LengthUnit.Fraction, a = 1)
        set(id, Prop.Padding, a = 8, b = 8, c = 8, d = 8)
        set(id, Prop.BgColor, i = 0xffffffff)
        set(id, Prop.TextColor, i = 0x000000ff)
        set(id, Prop.FontSize, a = StyleLowering.RemPx)
    end root

    def container(id: Long, row: Boolean): Unit = layout(id, row)

    def isRow(e: Element): Boolean =
        val declared = e.attrs.uiStyle.props.collectFirst { case Style.Prop.FlexDirectionProp(d) => d }
        declared match
            case Some(d) => d == Style.FlexDirection.row || d == Style.FlexDirection.rowReverse
            case None =>
                e match
                    case _: SpanElement | _: Button | _: Anchor | _: Label | _: Li | _: P | _: H1 | _: H2 | _: H3 | _: H4 | _: H5 |
                        _: H6 | _: Td | _: Th | _: Tr | _: Code => true
                    case _ => e.children.exists(_.isInstanceOf[Text])
        end match
    end isRow

    private def heading(id: Long, size: Float): Unit =
        set(id, Prop.FontSize, a = size)
        set(id, Prop.FontWeight, a = 700)
        set(id, Prop.Margin, a = size * 0.67f, c = size * 0.67f)

    def element(id: Long, e: Element, row: Boolean): Unit =
        layout(id, row)
        e match
            case _: H1 => heading(id, 32)
            case _: H2 => heading(id, 24)
            case _: H3 => heading(id, 18.72f)
            case _: H4 => heading(id, 16)
            case _: H5 => heading(id, 13.28f)
            case _: H6 => heading(id, 10.72f)
            case _: P  => set(id, Prop.Margin, a = 16, c = 16)
            case _: Ul | _: Ol =>
                set(id, Prop.Margin, a = 16, c = 16)
                set(id, Prop.Padding, d = 40)
            case _: Button =>
                set(id, Prop.Padding, a = 4, b = 12, c = 4, d = 12)
                set(id, Prop.AlignItems, i = 1)
                set(id, Prop.Justify, i = 1)
                set(id, Prop.BgColor, i = 0xe9e9edff)
                set(id, Prop.BorderWidth, a = 1, b = 1, c = 1, d = 1)
                set(id, Prop.BorderColor, i = 0x8f8f9dff)
                set(id, Prop.BorderRadius, a = 4, b = 4, c = 4, d = 4)
                set(id, Prop.Cursor, i = 1)
                set(id, Prop.BgColor, i = 0xd0d0d7ff, state = State.Hover)
                set(id, Prop.BgColor, i = 0xb1b1b9ff, state = State.Active)
            case _: Anchor =>
                set(id, Prop.TextColor, i = 0x0000eeff)
                set(id, Prop.Underline)
                set(id, Prop.Cursor, i = 1)
            case _: Hr =>
                set(id, Prop.Height, a = 1)
                set(id, Prop.BgColor, i = 0x808080ff)
                set(id, Prop.Margin, a = 8, c = 8)
            case _: Section | _: Main | _: Header | _: Footer | _: Nav | _: Div => ()
            case _: Pre | _: Blockquote | _: Form =>
                set(id, Prop.Margin, a = 16, c = 16)
            case _ => ()
        end match
    end element

end Defaults
