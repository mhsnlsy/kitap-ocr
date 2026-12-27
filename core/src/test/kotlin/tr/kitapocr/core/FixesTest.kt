package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 1.4.0'da düzeltilen hataların geri gelmemesi için. */
class HyphenTest {
    @Test fun crossPageKeepsPunctuationWithWord() {
        val r = Dehyphenate.joinAcrossPages(listOf("metin bura-", "da, devam eder."))
        assertEquals(listOf("metin burada,", "devam eder."), r)
        assertEquals(listOf("çarpıtılıp yanlış sunulduğunu.", "Sonra"), Dehyphenate.joinAcrossPages(listOf("çarpıtılıp yanlış sunul-", "duğunu. Sonra")))
        assertEquals(listOf("(yazılmış)”", "ve"), Dehyphenate.joinAcrossPages(listOf("(ya-", "zılmış)” ve")))
        assertEquals("İstanbul'da;", Dehyphenate.joinAcrossPages(listOf("İstan-", "bul'da; sonra"))[0])
    }
    @Test fun crossPageSkipsBlankPage() = assertEquals(listOf("yazılmış.", "", ""), Dehyphenate.joinAcrossPages(listOf("ya-", "", "zılmış.")))
    @Test fun realHyphensSurvive() {
        assertEquals("sosyo-ekonomik yapı", Dehyphenate.apply("sosyo-\nekonomik yapı"))
        assertEquals("sosyo-ekonomiklerin", Dehyphenate.apply("sosyo-\nekonomiklerin"))
        assertEquals("demir-çelik", Dehyphenate.apply("demir-\nçelik"))
        assertEquals("servet-i fünun", Dehyphenate.apply("servet-\ni fünun"))
        assertEquals("sosyo-ekonomik,", Dehyphenate.joinAcrossPages(listOf("sosyo-", "ekonomik, siyasi"))[0])
        assertEquals("1914-1918", Dehyphenate.apply("1914-\n1918"))
    }
    @Test fun syllableBreaksJoin() {
        for ((a, b) in listOf("sunul" to "duğunu", "yapıl" to "mıştır", "kitap" to "lar", "gele" to "cek", "ilgilen" to "dikleri", "Kara" to "deniz"))
            assertEquals(a + b, Dehyphenate.apply("$a-\n$b"))
        assertEquals("çarpıtılıp yanlış sunulduğunu", Dehyphenate.apply("çarpıtılıp yanlış sunul-\n\nduğunu"))
    }
    @Test fun dashAsAsideIsNotJoined() = assertEquals("yorumlara–\nbir", Dehyphenate.apply("yorumlara–\nbir"))

    /** Sözlükteki uzun sözcüklerin hecelerinden bölünüp yanlışlıkla tireli bırakılma oranı. */
    @Test fun syllableBreakErrorRate() {
        val words = java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/tr_words.txt.gz")!!).bufferedReader().readLines()
            .filter { w -> w.length >= 7 && w.all { it.isLowerCase() } }.shuffled(java.util.Random(1)).take(20000)
        var n = 0; var bad = 0
        for (w in words) { val v = w.indices.filter { w[it] in "aeıioöuü" }
            for ((x, y) in v.zipWithNext()) { val cut = if (y - x == 1) y else y - 1; if (cut < 2 || w.length - cut < 2) continue
                n++; if (Dehyphenate.apply(w.substring(0, cut) + "-\n" + w.substring(cut)) != w) bad++ } }
        println("hece bölmesi: $n deneme, birleşmeyen $bad"); assertTrue(bad < n * 0.005)
    }
}

class DupTest {
    private val long = "Bu sayfada anlatılan olaylar İstanbul tarihinin önemli dönemlerinden birine aittir ve kentin sokaklarında yaşayan insanların gündelik hayatını, ticaret ilişkilerini, mahalle dayanışmasını, bayram geleneklerini, deniz ulaşımını, çarşıların düzenini ayrıntılı biçimde ortaya koyan belgelere dayanmaktadır; araştırmacı bunları karşılaştırarak yorumlamıştır."
    private fun p(id: Long, pos: Int, t: String, dup: Long? = null, keep: Boolean = false) = DupLinks.Page(id, pos, dup, keep, true, t)

    @Test fun shortPagesDetected() {
        assertTrue(TextSimilarity.isDuplicate("BİRİNCİ BÖLÜM\nKuruluş Yılları", "BIRINCI BÖLÜM\nKuruluş Yılları"))
        assertTrue(TextSimilarity.isDuplicate("Anneme ve babama", "Anneme ve babama."))
        assertFalse(TextSimilarity.isDuplicate("BÖLÜM I", "BÖLÜM II"))
        assertFalse(TextSimilarity.isDuplicate("Bölüm 3", "Bölüm 4"))
        assertFalse(TextSimilarity.isDuplicate("BİRİNCİ BÖLÜM", "İKİNCİ BÖLÜM"))
        assertFalse(TextSimilarity.isDuplicate("BİRİNCİ BÖLÜM\nKuruluş", "İKİNCİ BÖLÜM\nKuruluş"))
        assertFalse(TextSimilarity.isDuplicate("ALTINCI BÖLÜM\nOsmanlı Döneminde İstanbul", "YEDİNCİ BÖLÜM\nOsmanlı Döneminde İstanbul"))
        assertFalse(TextSimilarity.isDuplicate("", ""))
    }
    @Test fun ocrNoiseStillDuplicate() = assertTrue(TextSimilarity.isDuplicate(long, long.replace("önemli", "onemlı").replace("ticaret", "tlcaret").replace("çarşıların", "carşıiarın")))
    @Test fun keepDecisionWins() {
        val a = p(1, 0, long); assertEquals(1L, DupLinks.find(p(2, 1, long), listOf(a, p(2, 1, long))))
        assertNull(DupLinks.find(p(2, 1, long, keep = true), listOf(a)))
    }
    @Test fun nonAdjacentRepeat() { assertEquals(1L, DupLinks.find(p(3, 2, long), listOf(p(1, 0, long), p(2, 1, "Bambaşka bir metin")))) }
    @Test fun deletingOriginalPromotesFirstCopy() {
        assertEquals(mapOf(2L to null, 5L to 2L), DupLinks.afterDelete(1, listOf(p(5, 4, long, 1), p(2, 1, long, 1), p(3, 2, "x"))))
        assertEquals(emptyMap(), DupLinks.afterDelete(9, listOf(p(2, 1, long, 1))))
    }
}

class CacheTrimmerTest {
    private fun dir() = kotlin.io.path.createTempDirectory("ct").toFile()
    private fun f(d: File, n: String, kb: Int, age: Long) = File(d, n).apply { writeBytes(ByteArray(kb * 1024)); setLastModified(System.currentTimeMillis() - age) }

    @Test fun usedAndFreshFilesSurvive() {
        val d = dir(); val t = CacheTrimmer({ listOf(d) })
        val used = f(d, "import.pdf", 100, 9_000_000); val old = f(d, "old", 100, 8_000_000); val fresh = f(d, "fresh", 100, 0)
        t.use(used) { t.trim(50 * 1024); assertTrue(used.exists()); assertTrue(fresh.exists()); assertFalse(old.exists()); t.clear(); assertTrue(used.exists()) }
        t.clear(); assertFalse(used.exists()); assertTrue(fresh.exists())
    }
    @Test fun oldestFirstUntilSeventyPercent() {
        val d = dir(); val t = CacheTrimmer({ listOf(d) }); val fs = (1..10).map { f(d, "f$it", 10, (11L - it) * 1_000_000) }
        t.trim(80 * 1024); assertEquals((6..10).map { "f$it" }, fs.filter { it.exists() }.map { it.name }); t.trim(80 * 1024); assertEquals(50 * 1024L, t.size())
    }
    @Test fun nestedLeases() { val d = dir(); val t = CacheTrimmer({ listOf(d) }); val a = f(d, "a", 1, 9_000_000); t.acquire(a); t.acquire(a); t.release(a); t.clear(); assertTrue(a.exists()); t.release(a); t.clear(); assertFalse(a.exists()) }
}

class HybridGapTest {
    private fun b(t: String, x: Float, y: Float, w: Float, l: Int, c: Float = .95f) = WordBox(t, x, y, w, .02f, c, l, 0)
    private fun r(ws: List<WordBox>) = OcrPageResult("t", "tur", 1000, 1400, ws, 0)
    private val paddle = r(listOf(b("yanlış", .1f, .1f, .1f, 0), b("sunul-", .21f, .1f, .1f, 0), b("duğunu", .1f, .13f, .1f, 1), b("belirtecek", .21f, .13f, .1f, 1),
        b("uzmanın", .32f, .13f, .1f, 1), b("sayısız", .43f, .125f, .1f, 1), b("eleştirisine", .1f, .16f, .2f, 2)))

    /** Kullanıcının bildirdiği hata: Tesseract'ın atladığı "sayısız" araya paragraf olarak giriyordu. */
    @Test fun missedLineEndWordStaysInItsLine() {
        val t = r(paddle.words.filter { it.text != "sayısız" })
        assertEquals("yanlış sunulduğunu belirtecek uzmanın sayısız\neleştirisine", Dehyphenate.apply(HybridMerge.merge(t, paddle).text))
    }
    @Test fun droppedLowConfidenceWordIsReplacedNotLost() {
        val t = r(paddle.words.map { if (it.text == "belirtecek") it.copy(text = "bc1irt", conf = .2f) else it })
        assertTrue("duğunu belirtecek uzmanın" in HybridMerge.merge(t, paddle).text)
    }
    @Test fun wideBoxDoesNotDuplicateWords() {
        val t = r(listOf(b("ve", .1f, .1f, .05f, 0), b("bir", .16f, .1f, .06f, 0))); val p = r(listOf(b("vebir", .1f, .1f, .12f, 0)))
        assertEquals("ve bir", HybridMerge.merge(t, p).text)
    }
}

class LexiconSafetyTest {
    @Test fun correctWordsAreNeverChanged() {
        for (w in "oldu olsun olur gibi insan uzun kurt tarih kendi ordu onun gece bilgi eski İstanbul İngilizce Resim NATO siyasi".split(" ")) assertEquals(w, Consensus.repairWord(w))
    }
    @Test fun referenceTextsUnchanged() {
        val d = System.getProperty("kitapocr.pages").orEmpty(); if (d.isEmpty()) return
        val ws = File(d).listFiles { f -> f.name.endsWith(".txt") }!!.flatMap { it.readText().split(Regex("\\s+")) }
        val bad = ws.filter { Consensus.repairWord(it) != it }.map { it + ">" + Consensus.repairWord(it) }
        println("doğru metinde değişen: ${bad.size}/${ws.size} $bad"); assertTrue(bad.size <= ws.size * 0.005)
    }
}

class PageNumberSafetyTest {
    private fun w(t: String, x: Float, y: Float, l: Int, b: Int) = WordBox(t, x, y, .05f, .015f, .9f, l, b)
    @Test fun headerWithBulletRemoved() = assertEquals(listOf("Ayrıca"), PageNumbers.strip(listOf(w("12", .1f, .05f, 0, 0), w("•", .16f, .05f, 0, 0), w("Önsöz", .2f, .05f, 0, 0), w("Ayrıca", .1f, .09f, 1, 1))).map { it.text })
    @Test fun lastBodyLineKept() {
        val ws = listOf(w("yılı", .8f, .93f, 0, 0), w("1923.", .1f, .95f, 1, 0)); assertEquals(2, PageNumbers.strip(ws).size)
        assertEquals(1, PageNumbers.strip(listOf(w("dil", .1f, .95f, 0, 0))).size)
    }
    @Test fun runningHeaders() {
        val r = RunningHeaders.strip(listOf("12 Önsöz\nsunul-", "Önsöz 13\nduğunu, belirtir", "14 Önsöz\nSon", "Giriş\nMetin"))
        assertEquals(listOf("sunul-", "duğunu, belirtir", "Son", "Giriş\nMetin"), r)
    }
}

class IsbnLabelTest {
    @Test fun labels() {
        for (s in listOf("ISBN-13: 978-975-08-0294-2", "ISBN 978 975 08 0294 2", "9789750802942", "ISBN13 978–975–08–0294–2")) assertEquals("9789750802942", Isbn.normalize(s), s)
        assertEquals("9780306406157", Isbn.normalize("ISBN-10: 0-306-40615-2")); assertNull(Isbn.normalize("1234567890123"))
    }
    @Test fun wrongGoogleBookRejected() {
        val j = """{"items":[{"volumeInfo":{"title":"Başka","industryIdentifiers":[{"type":"ISBN_13","identifier":"9780306406157"}]}}]}"""
        assertNull(BookLookup.parseGoogle(j, "9789750802942")); assertEquals("Başka", BookLookup.parseGoogle(j, "0306406152")?.title)
    }
}

class PageTurnTest {
    // Aynı halı zemin ve aynı sayfa düzeni üzerinde farklı metin
    private fun frame(seed: Int, noise: Int = 0): FloatArray {
        val w = 640; val h = 360; val y = ByteArray(w * h); val bg = java.util.Random(7); val tx = java.util.Random(seed.toLong()); val nz = java.util.Random(noise.toLong())
        for (i in y.indices) y[i] = (40 + bg.nextInt(50)).toByte()
        for (yy in 30 until 330) for (xx in 120 until 520) y[yy * w + xx] = 205.toByte()
        for (l in 0 until 24) { var x = 150; while (x < 480) { val len = 10 + tx.nextInt(35); for (yy in 45 + l * 11 until 51 + l * 11) for (xx in x until minOf(x + len, 490)) if (tx.nextInt(3) > 0) y[yy * w + xx] = 90; x += len + 6 } }
        if (noise != 0) for (i in y.indices) y[i] = ((y[i].toInt() and 255) + nz.nextInt(7) - 3).coerceIn(0, 255).toByte()
        return FrameDiff.thumbLuma(y, w, h)
    }
    private fun hand(): FloatArray = frame(1).also { for (i in it.indices) if (i % 64 > 20) it[i] = 120f }

    @Test fun turnDetectedDespiteIdenticalLayout() {
        val a = frame(1); val b = frame(2); println("aynı zemin/düzen, farklı sayfa ncc=${FrameDiff.ncc(a, b)}; aynı sayfa ncc=${FrameDiff.ncc(a, frame(1, 5))}")
        val d = PageTurnDetector(); d.reset(a)
        assertFalse((1..20).any { d.feed(frame(1, it)) }) // çevrilmedi: yeniden çekilmez
        assertFalse(d.feed(hand())); var ok = false; repeat(6) { ok = d.feed(b) }; assertTrue(ok)
    }
    @Test fun firstPageNeedsOnlyStability() { val d = PageTurnDetector(); d.reset(null); assertEquals(5, (1..9).first { d.feed(frame(1)) }) }
}

class LayoutAndEpubTest {
    @Test fun oneSizePerLine() {
        val ws = listOf(WordBox("Bu", .1f, .1f, .04f, .02f, 1f, 0, 0), WordBox("ve", .15f, .106f, .04f, .012f, 1f, 0, 0), WordBox("değişken", .2f, .1f, .16f, .025f, 1f, 0, 0))
        val r = PageLayoutText.place(ws, 600f, 842f) { it.length * .5f }
        assertEquals(listOf("Bu ", "ve ", "değişken"), r.map { it.text }); assertEquals(1, r.map { it.size }.distinct().size); assertTrue(r.all { kotlin.math.abs(it.baseline - r[0].baseline) < 0.01f }); assertEquals(24f, r[0].size, 1.5f)
    }
    private fun pg(i: Int, t: String) = ExportPage(i, 100, 140, "jpg", emptyList(), t) { ByteArray(0) }
    @Test fun textEpubFlowsAcrossPagesWithoutImages() {
        val out = ByteArrayOutputStream(); EpubWriter.writeReflowable(out, BookMeta("K", year = "bilinmiyor"), listOf(pg(0, "Cümle burada\nsürüyor ve"), pg(1, "devam ediyor.\n\nYeni paragraf."), pg(2, "Üçüncü.")))
        val m = HashMap<String, String>(); ZipInputStream(out.toByteArray().inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; m[e.name] = z.readBytes().toString(Charsets.UTF_8) } }
        val x = m.getValue("OEBPS/s0002.xhtml"); assertTrue(Regex("sürüyor ve <span[^>]*id=\"p2\"[^>]*></span>devam ediyor").containsMatchIn(x), x)
        assertTrue(m.keys.none { it.endsWith("jpg") }); assertFalse("dc:date" in m.getValue("OEBPS/content.opf"))
        System.getProperty("kitapocr.out").orEmpty().ifEmpty { null }?.let { File(it, "akis.epub").writeBytes(out.toByteArray()) }
    }
    @Test fun invalidXmlCharsDropped() = assertEquals("a😀b", xmlEscape("a\uFFFE😀\uD800b\u0001"))
    @Test fun pdfStringsEscapeCrLfCodes() {
        val jpg = byteArrayOf(-1, -40, -1, -64, 0, 11, 8, 0, 10, 0, 10, 1, 1, 17, 0, -1, -39)
        val o = ByteArrayOutputStream(); PdfWriter.write(o, BookMeta("K"), listOf(ExportPage(0, 10, 10, "jpg", listOf(WordBox("abcdefghijklmno", .1f, .1f, .5f, .05f, 1f)), "") { jpg }), true)
        assertTrue("\\n\u000B\u000C\\r" in o.toByteArray().toString(Charsets.ISO_8859_1))
    }
    @Test fun sniff() { assertEquals("heic", ImageSniff.ext(byteArrayOf(0, 0, 0, 24) + "ftypheic0000".toByteArray())); assertNull(ImageSniff.ext(ByteArray(12))) }
}
