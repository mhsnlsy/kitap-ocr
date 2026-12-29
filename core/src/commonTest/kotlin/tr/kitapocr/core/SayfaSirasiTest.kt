package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SayfaSirasiTest {
    private fun g(vararg n: Int?) = PageSequence.gaps(n.toList()).map { "${it.after}>${it.before}:${it.missing}@${it.index}" }
    private fun ln(t: String, y: Float, l: Int) = t.split(' ').mapIndexed { i, w -> WordBox(w, .1f + i * .08f, y, .07f, .015f, .9f, l, l) }

    @Test fun completeBookIsSilent() { assertEquals(emptyList(), g(1, 2, 3, 4, 5, 6)); assertEquals(emptyList(), g(null, null, 7, 8, null, 10, 11)); assertEquals(emptyList(), g()) }
    @Test fun skippedLeaf() { assertEquals(listOf("43>46:2@3"), g(41, 42, 43, 46, 47, 48)); assertEquals(listOf("42>47:2@4"), g(41, 42, null, null, 47, 48)) }
    @Test fun skippedLeafIsSeenWhileScanning() = assertEquals(listOf("43>46:2@3"), g(41, 42, 43, 46))
    @Test fun misreadNumberIsIgnored() { assertEquals(emptyList(), g(41, 42, 4, 44, 45, 95, 47, 48)); assertEquals(emptyList(), g(41, 42, 43, 49)); assertEquals(emptyList(), g(41, 42, 43, 4, 5, 46, 47, 48)); assertEquals(emptyList(), g(41, 42, 43, 1923)) }
    @Test fun unnumberedPlateIsNotAGap() = assertEquals(emptyList(), g(10, 11, 12, null, null, 13, 14, 15))
    @Test fun mixedOrder() = assertEquals(listOf("48>45:0@3"), g(46, 47, 48, 45, 46, 47))
    @Test fun pagesPutInTheWrongPlaceAreStillReported() = assertEquals(2, g(41, 42, 43, 12, 13, 44, 45, 46).size)
    @Test fun printedNumber() {
        val body = ln("Metin burada sürer", .4f, 5)
        assertEquals(57, PageSequence.printed(body + ln("- 57 -", .95f, 6))); assertEquals(12, PageSequence.printed(ln("12 • Önsöz", .05f, 0) + body)); assertEquals(13, PageSequence.printed(ln("Gizli Yollar 13", .05f, 0) + body))
        assertNull(PageSequence.printed(body)); assertNull(PageSequence.printed(body + ln("1 Bkz. Akşin, s.", .94f, 6))); assertEquals(8, PageSequence.printed(body + ln("1 Bkz. Akşin", .92f, 6) + ln("8", .96f, 7)))
    }
}
