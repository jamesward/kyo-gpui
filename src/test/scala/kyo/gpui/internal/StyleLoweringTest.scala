package kyo.gpui.internal

import kyo.*
import kyo.Style.Color

class StyleLoweringTest extends kyo.test.Test[Any]:

    "hex colors in every accepted length" in {
        assert(Color.hex("#abc").map(StyleLowering.rgba).flatten == Present(0xaabbccff))
        assert(Color.hex("#abcd").map(StyleLowering.rgba).flatten == Present(0xaabbccdd))
        assert(Color.hex("#102030").map(StyleLowering.rgba).flatten == Present(0x102030ff))
        assert(Color.hex("#10203040").map(StyleLowering.rgba).flatten == Present(0x10203040))
    }

    "rgb, rgba and transparent" in {
        assert(StyleLowering.rgba(Color.rgb(255, 0, 128)) == Present(0xff0080ff))
        assert(StyleLowering.rgba(Color.rgba(0, 0, 0, 0.5)) == Present(0x00000080))
        assert(StyleLowering.rgba(Color.Transparent) == Present(0))
    }

end StyleLoweringTest
