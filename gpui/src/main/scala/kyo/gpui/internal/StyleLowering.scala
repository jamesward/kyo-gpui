package kyo.gpui.internal

import kyo.*
import kyo.Style.Color
import kyo.Style.Prop
import kyo.gpui.runtime.Ffi
import kyo.gpui.runtime.FfiCodes.LengthUnit
import kyo.gpui.runtime.FfiCodes.State
import kyo.gpui.runtime.FfiCodes.Prop as P

/** Lowers a kyo-ui [[Style]] onto a GPUI node through `kg_style_set`.
  *
  * GPUI has no CSS engine, so only the properties with a direct GPUI equivalent are lowered; the rest (filters, transitions, grids,
  * `Var` colors, `calc`, ...) are skipped.
  */
private[gpui] object StyleLowering:

    /** Root font size, used to resolve `em`. */
    val RemPx: Float = 16f

    def apply(node: Long, style: Style): Unit = lower(node, State.Base, style)

    private def lower(node: Long, state: Int, style: Style): Unit =
        style.props.foreach {
            case Prop.HoverProp(s)  => lower(node, State.Hover, s)
            case Prop.ActiveProp(s) => lower(node, State.Active, s)
            case p                  => lowerProp(node, state, p)
        }

    private def set(node: Long, state: Int, prop: Int, i: Int = 0, a: Float = 0, b: Float = 0, c: Float = 0, d: Float = 0): Unit =
        Ffi.kg_style_set(node, state, prop, i, a, b, c, d)

    private def color(node: Long, state: Int, prop: Int, c: Color): Unit =
        rgba(c).foreach(v => set(node, state, prop, i = v))

    private def edges(node: Long, state: Int, prop: Int, t: Length, r: Length, b: Length, l: Length): Unit =
        set(node, state, prop, a = px(t), b = px(r), c = px(b), d = px(l))

    private def sized(node: Long, state: Int, prop: Int, v: Length): Unit =
        v match
            case Length.Px(x)  => set(node, state, prop, i = LengthUnit.Px, a = x.toFloat)
            case Length.Em(x)  => set(node, state, prop, i = LengthUnit.Px, a = x.toFloat * RemPx)
            case Length.Pct(x) => set(node, state, prop, i = LengthUnit.Fraction, a = (x / 100).toFloat)
            case Length.Auto   => set(node, state, prop, i = LengthUnit.Auto)
            case _             => ()

    /** Absolute pixels for edge-like values; units GPUI can't express there resolve to 0. */
    private def px(v: Length): Float =
        v match
            case Length.Px(x) => x.toFloat
            case Length.Em(x) => x.toFloat * RemPx
            case _            => 0f

    private def lowerProp(node: Long, state: Int, p: Prop): Unit =
        p match
            case Prop.BgColor(c)                   => color(node, state, P.BgColor, c)
            case Prop.TextColor(c)                 => color(node, state, P.TextColor, c)
            case Prop.Padding(t, r, b, l)          => edges(node, state, P.Padding, t, r, b, l)
            case Prop.Margin(t, r, b, l)           => edges(node, state, P.Margin, t, r, b, l)
            case Prop.Gap(v)                       => set(node, state, P.Gap, a = px(v))
            case Prop.FlexDirectionProp(v)         => set(node, state, P.FlexDirection, i = v.ordinal)
            case Prop.FlexWrapProp(v)              => set(node, state, P.FlexWrap, i = if v == Style.FlexWrap.wrap then 1 else 0)
            case Prop.Align(v)                     => set(node, state, P.AlignItems, i = v.ordinal)
            case Prop.Justify(v)                   => set(node, state, P.Justify, i = v.ordinal)
            case Prop.Width(v)                     => sized(node, state, P.Width, v)
            case Prop.Height(v)                    => sized(node, state, P.Height, v)
            case Prop.MinWidth(v)                  => sized(node, state, P.MinWidth, v)
            case Prop.MaxWidth(v)                  => sized(node, state, P.MaxWidth, v)
            case Prop.MinHeight(v)                 => sized(node, state, P.MinHeight, v)
            case Prop.MaxHeight(v)                 => sized(node, state, P.MaxHeight, v)
            case Prop.FontSizeProp(v)              => set(node, state, P.FontSize, a = px(v))
            case Prop.FontWeightProp(v)            => set(node, state, P.FontWeight, a = fontWeight(v))
            case Prop.FontStyleProp(v)             => if v == Style.FontStyle.italic then set(node, state, P.Italic)
            case Prop.TextDecorationProp(v)        => if v == Style.TextDecoration.underline then set(node, state, P.Underline)
            case Prop.TextAlignProp(v)             => set(node, state, P.TextAlign, i = textAlign(v))
            case Prop.LineHeightProp(v)            => set(node, state, P.LineHeight, a = v.toFloat)
            case Prop.BorderColorProp(t, _, _, _)  => color(node, state, P.BorderColor, t)
            case Prop.BorderWidthProp(t, r, b, l)  => edges(node, state, P.BorderWidth, t, r, b, l)
            case Prop.BorderRadiusProp(a, b, c, d) => edges(node, state, P.BorderRadius, a, b, c, d)
            case Prop.OpacityProp(v)               => set(node, state, P.Opacity, a = v.toFloat)
            case Prop.CursorProp(v)                => set(node, state, P.Cursor, i = cursor(v))
            case Prop.FlexGrowProp(v)              => set(node, state, P.FlexGrow, a = v.toFloat)
            case Prop.FlexShrinkProp(v)            => set(node, state, P.FlexShrink, a = v.toFloat)
            case Prop.OverflowProp(v)              => if v != Style.Overflow.visible then set(node, state, P.OverflowHidden)
            case Prop.HiddenProp                   => set(node, state, P.Display, i = 2)
            case Prop.DisplayProp(v)               => display(node, state, v)
            case _                                 => ()

    private def display(node: Long, state: Int, v: Style.Display): Unit =
        import Style.Display
        v match
            case Display.inline | Display.inlineBlock | Display.inlineFlex | Display.tableRow =>
                set(node, state, P.Display)
                set(node, state, P.FlexDirection, i = 0)
            case Display.flex => set(node, state, P.Display)
            case _ =>
                set(node, state, P.Display)
                set(node, state, P.FlexDirection, i = 1)
        end match
    end display

    private def fontWeight(v: Style.FontWeight): Float =
        v match
            case Style.FontWeight.normal => 400
            case Style.FontWeight.bold   => 700
            case w                       => w.toString.drop(1).toFloat // w100 .. w900

    private def textAlign(v: Style.TextAlign): Int =
        v match
            case Style.TextAlign.center => 1
            case Style.TextAlign.right  => 2
            case _                      => 0

    private def cursor(v: Style.Cursor): Int =
        v match
            case Style.Cursor.pointer    => 1
            case Style.Cursor.text       => 2
            case Style.Cursor.notAllowed => 3
            case _                       => 0

    /** `0xRRGGBBAA`, or `Absent` for colors that need a CSS context (`Var`). */
    def rgba(c: Color): Maybe[Int] =
        c match
            case Color.Hex(v)           => parseHex(v)
            case Color.Rgb(r, g, b)     => Present(pack(r, g, b, 255))
            case Color.Rgba(r, g, b, a) => Present(pack(r, g, b, (a * 255).round.toInt))
            case Color.Transparent      => Present(0)
            case _: Color.Var => Absent

    private def pack(r: Int, g: Int, b: Int, a: Int): Int =
        def c(v: Int) = math.max(0, math.min(255, v))
        (c(r) << 24) | (c(g) << 16) | (c(b) << 8) | c(a)

    private def parseHex(v: String): Maybe[Int] =
        val h = v.stripPrefix("#")
        def at(i: Int, n: Int): Int = Integer.parseInt(h.substring(i, i + n), 16)
        def dup(i: Int): Int        = at(i, 1) * 17
        try
            h.length match
                case 3 => Present(pack(dup(0), dup(1), dup(2), 255))
                case 4 => Present(pack(dup(0), dup(1), dup(2), dup(3)))
                case 6 => Present(pack(at(0, 2), at(2, 2), at(4, 2), 255))
                case 8 => Present(pack(at(0, 2), at(2, 2), at(4, 2), at(6, 2)))
                case _ => Absent
        catch case _: NumberFormatException => Absent
        end try
    end parseHex

end StyleLowering
