package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextFixTest {
    @Test fun inPage() {
        assertEquals("Bu yazılmış bir metindir.\nDevamı var.", Dehyphenate.apply("Bu ya-\nzılmış bir metindir.\nDevamı var."))
        assertEquals("Türk-İslam sentezi", Dehyphenate.apply("Türk-\nİslam sentezi"))
        assertEquals("kitabın kapa\u011fı", Dehyphenate.apply("kitabın kapa-\n\u011fı"))
        assertEquals("tire - ayrı\nsatır", Dehyphenate.apply("tire - ayrı\nsatır"))
        assertEquals("sözcük ¬\nbaşka", Dehyphenate.apply("sözcük ¬\nbaşka"))
        assertEquals("yazılmış", Dehyphenate.apply("ya\u2013\nzılmış"))
        assertEquals("açıklama yapıldı", Dehyphenate.apply("açık-\nlama yapıldı"))
        assertEquals("a", Dehyphenate.apply("a"))
    }

    @Test fun acrossPages() {
        val r = Dehyphenate.joinAcrossPages(listOf("Birinci sayfanın sonu ya-", "zılmış devam eder.\nİkinci satır", "Üçüncü"))
        assertEquals("Birinci sayfanın sonu yazılmış", r[0])
        assertEquals("devam eder.\nİkinci satır", r[1])
        assertEquals("Üçüncü", r[2])
        val r2 = Dehyphenate.joinAcrossPages(listOf("Sonu tire-", "Büyük başlar"))
        assertEquals("Sonu tire-", r2[0])
    }

    @Test fun similarity() {
        val a = (1..60).joinToString(" ") { "kelime$it".replace(Regex("[0-9]"), { d -> ('a' + d.value.toInt()).toString() }) + "xyz" }
        assertTrue(TextSimilarity.jaccard(a, a) > 0.99f)
        val b = a.split(" ").drop(3).joinToString(" ") + " ekstra sözcükler burada"
        assertTrue(TextSimilarity.jaccard(a, b) >= TextSimilarity.DUPLICATE, "${TextSimilarity.jaccard(a, b)}")
        val c = (1..60).joinToString(" ") { "başka$it".replace(Regex("[0-9]"), { d -> ('k' + d.value.toInt()).toString() }) + "qrs" }
        assertTrue(TextSimilarity.jaccard(a, c) < 0.3f)
        assertEquals(-1f, TextSimilarity.jaccard("kısa metin", "kısa metin"))
    }
}

class PageNumbersTest {
    private fun w(t: String, y: Float, line: Int, block: Int = 0) = WordBox(t, 0.4f, y, 0.05f, 0.02f, 0.9f, line, block)

    @Test fun stripsBottomAndTopNumbers() {
        val words = listOf(w("Bu", 0.05f, 0, 0).copy(text = "12"), w("Metin", 0.3f, 1, 1), w("satırı", 0.3f, 1, 1), w("-", 0.95f, 2, 2), w("57", 0.95f, 2, 2), w("-", 0.95f, 2, 2))
        val r = PageNumbers.strip(words)
        assertEquals(listOf("Metin", "satırı"), r.map { it.text })
    }

    @Test fun keepsBodyNumbersAndHeaders() {
        val words = listOf(w("1923", 0.5f, 0, 0), w("Yılında", 0.96f, 1, 1), w("5", 0.96f, 1, 1), w("Başlık", 0.04f, 2, 2))
        assertEquals(words.map { it.text }, PageNumbers.strip(words).map { it.text })
    }
}

class RowOrderTest {
    private fun it(x0: Float, y0: Float, x1: Float, y1: Float, id: String) = OrderItem(x0, y0, x1, y1, id)

    /** 2° eğik sayfada satır kutuları dikeyde örtüşür; satırlar yine de karışmamalı. */
    @Test fun skewedLinesStaySeparate() {
        val items = (0 until 6).map { it(100f, 100f + it * 40, if (it == 3) 600f else 900f, 158f + it * 40, "s$it") }
        assertEquals((0 until 6).map { "s$it" }, ReadingOrder.rowsLeftToRight(items).map { it.payload as String })
    }

    @Test fun lineEndPieceJoinsItsRow() {
        // satır 4: uzun kutu + sağ uçta ayrı "sayısız" kutusu, eğri sayfa nedeniyle 12 px yukarıda ve 14 px'e kadar 'aşağıda' bitiyor
        val items = listOf(
            it(100f, 100f, 900f, 130f, "r1"), it(100f, 140f, 900f, 170f, "r2"), it(100f, 180f, 900f, 210f, "r3"),
            it(100f, 222f, 760f, 252f, "r4a"), it(790f, 205f, 900f, 236f, "r4b"),
            it(100f, 262f, 900f, 292f, "r5"))
        val order = ReadingOrder.rowsLeftToRight(items).map { (it.payload as String) }
        assertEquals(listOf("r1", "r2", "r3", "r4a", "r4b", "r5"), order)
    }
}

class ConsensusTest {
    private fun w(t: String, conf: Float = 0.9f) = WordBox(t, 0.1f, 0.1f, 0.1f, 0.02f, conf)

    @Test fun lexiconLoads() { assertTrue(Lexicon.available); assertTrue(Lexicon.contains("sığdırmaya")); assertTrue(Lexicon.contains("Yanlış")); assertTrue(Lexicon.contains("IŞIK")) }

    @Test fun repairsConfusableLetters() {
        assertEquals("sığdırmaya", Consensus.repairWord("siğdırmaya"))
        assertEquals("kalkışmak,", Consensus.repairWord("kalkişmak,"))
        assertEquals("(sunulduğunu)", Consensus.repairWord("(sunuldugunu)"))
    }

    @Test fun repairsDotsAndVY() {
        for ((a, b) in listOf("kisik" to "kısık", "birakıyordum." to "bırakıyordum.", "Ister" to "İster", "Iki" to "İki", "Istanbul'un" to "İstanbul'un", "yayrum,”" to "yavrum,”")) assertEquals(b, Consensus.repairWord(a))
        for (t in listOf("ışık", "Işık", "ılık", "sinir", "sınır", "adi", "adı", "ye", "yar", "kız", "Vedat", "Yavuz", "Işıl'ın", "ısı")) assertEquals(t, Consensus.repairWord(t))
        assertEquals("ve", Consensus.choose(w("ye", 0.9f), w("ve", 0.85f)).text); assertEquals("var", Consensus.choose(w("var", 0.8f), w("yar", 0.95f)).text)
        fun row(vararg t: String) = t.mapIndexed { i, x -> WordBox(x, .1f + i * .1f, .1f, .08f, .02f, .9f) }
        assertEquals(listOf("kadın", "ışığı", "yaktı"), Consensus.reconcile(row("kadın", "Işığı", "yaktı"), row("kadın", "ışığı", "yaktı")).map { it.text })
        assertEquals(listOf("gibi,", "o", "gece"), Consensus.repairAll(row("gibi,", "©", "gece")).map { it.text })
    }

    @Test fun leavesValidAndUnknownWordsAlone() {
        for (t in listOf("kitabı", "Almanya'nın", "McFarland,", "1871'den", "ve", "Blackbourn")) assertEquals(t, Consensus.repairWord(t))
    }

    @Test fun chooseByLexicon() {
        assertEquals("sığdırmaya", Consensus.choose(w("siğdırmaya", 0.95f), w("sığdırmaya", 0.8f)).text)
        assertEquals("kısa", Consensus.choose(w("kısa", 0.7f), w("kisa", 0.99f)).text)
        assertEquals("Öte", Consensus.choose(w("Ote", 0.9f), w("Öte", 0.9f)).text)
    }

    @Test fun punctuationIsKeptWhenEitherEngineSawIt() {
        assertEquals("yandan,", Consensus.choose(w("yandan", 0.9f), w("yandan,", 0.9f)).text)
        assertEquals("(şey)", Consensus.choose(w("şey)", 0.9f), w("(şey", 0.9f)).text)
        assertEquals("yandan", Consensus.choose(w("yandan", 0.9f), w("yandan,", 0.3f)).text)
    }
}
