package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** JVM'de ve iPhone'da aynı çalışması gereken davranışlar (düzenli ifadeler, yazım biçimi, ZIP, Türkçe harfler). */
class OrtakTest {
    @Test fun bicim() {
        assertEquals("page0007.xhtml 7", "page%04d.xhtml %d".fmt(7, 7)); assertEquals("<0A> <011F>", "<%02X> <%04X>".fmt(10, 'ğ'.code))
        assertEquals("12.35", fixed2(12.345)); assertEquals("-0.50", fixed2(-0.5)); assertEquals("0.00", fixed2(-0.001)); assertEquals(0xCBF43926.toInt(), ZipOut.crc32("123456789".encodeToByteArray()))
    }
    @Test fun turkce() {
        assertEquals("ığdır iğne", Lexicon.lower("IĞDIR İĞNE")); assertEquals("şimdi", TurkishText.fix("s\u0327imdi")); assertEquals("9789750719387", Isbn.normalize("ISBN-13: 978-975-07-1938-7"))
    }
    @Test fun tire() {
        assertEquals("yanlış sunulduğunu belirtecek", Dehyphenate.apply("yanlış sunul-\nduğunu belirtecek").replace('\n', ' '))
        assertEquals(listOf("Metin sunulduğunu,", "gösterir."), Dehyphenate.joinAcrossPages(listOf("Metin sunul-", "duğunu, gösterir.")).map { it.trim() })
    }
    @Test fun epub() {
        fun sayfa(vararg s: String): SourcePage { val w = ArrayList<WordBox>()
            s.forEachIndexed { i, l -> l.split(' ').let { k -> k.forEachIndexed { j, t -> w += WordBox(t, .1f + .8f * j / k.size, .1f + .03f * i, .8f / k.size * .9f, .02f, .95f, i, 0) } } }; return SourcePage(w, w.toPlainText(), 1000, 1500) }
        val g = "Bu sayfada anlatılan olaylar İstanbul tarihinin önemli dönemlerinden birine aittir ve kentin"
        val b = BookCompiler.compile(BookMeta("Deneme", identifier = "urn:x"), listOf(sayfa("BİRİNCİ BÖLÜM", g, g, g), sayfa(g, g, "sokaklarında geçer."), sayfa(g, g, g)))
        assertTrue(b.sections.isNotEmpty()); val o = ByteBuf(); EpubWriter.writeText(o, b); val d = o.toByteArray()
        assertEquals("PK", d.decodeToString(0, 2)); assertTrue(d.decodeToString(30, 58).contains("mimetype")); assertTrue(d.size > 2000)
    }
}
