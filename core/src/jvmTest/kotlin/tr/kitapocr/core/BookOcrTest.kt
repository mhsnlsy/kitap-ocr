package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Gerçek OCR (Paddle + Tesseract) -> karma -> derleme -> EPUB. KITAPOCR_BOOK (scripts/gen_book.py çıktısı + *.tsv) ve KITAPOCR_MODELS ile çalışır. */
class BookOcrTest {
    @Test fun fullBook() = book("KITAPOCR_BOOK", BookMeta("İşgal Yıllarında İstanbul", "Emine Karahan", "Boğaziçi Kitapları", "2019"))

    /** scripts/gen_book_en.py çıktısı (KITAPOCR_BOOK_EN): İngilizce bölüm adları, tireler, dipnotlar ve sözcük hatası. */
    @Test fun englishBook() = book("KITAPOCR_BOOK_EN", BookMeta("The Harbour Under Watch", "Margaret Holloway", "Lantern Hill Press", "2014", "en")) { b, mode, dir ->
        val got = (b.sections.filter { it.kind == SectionKind.BODY }.flatMap { it.blocks }.filterIsInstance<Block.Para>().map { it.text } + b.notes.map { it.text }).joinToString(" ").filterNot { Footnotes.isMark(it) }
        val gt = File(dir, "dogru.txt").readText().replace(Regex("\\^[0-9]"), "").replace("were under-\n", "were under")
            .replace("a considerable part of these registers\n", "a considerable part of these registers ")
        fun bag(x: String) = x.lowercase().split(Regex("[^\\p{L}\\p{N}'-]+")).filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
        val a = bag(gt); val g = bag(got); val miss = a.flatMap { (w, n) -> List(maxOf(0, n - (g[w] ?: 0))) { w } }; val extra = g.flatMap { (w, n) -> List(maxOf(0, n - (a[w] ?: 0))) { w } }
        println("OLCUM en $mode: ${a.values.sum()} sözcük, eksik ${miss.size} $miss, fazla ${extra.size} $extra")
        if (mode == "karma") {
            assertEquals(listOf("preface", "chapter", "chapter", "chapter", "bibliography"), b.sections.filter { it.kind == SectionKind.BODY }.map { it.epubType })
            assertEquals(listOf(SectionKind.TITLE, SectionKind.COLOPHON, SectionKind.TOC), b.sections.take(3).map { it.kind }); assertEquals("Contents", b.sections[2].title)
            assertEquals(5, b.notes.size); assertTrue(b.notes.all { it.linked }); assertEquals(emptyList(), miss)
        }
    }

    private fun book(env: String, meta: BookMeta, check: (CompiledBook, String, String) -> Unit = { _, _, _ -> }) = BookLang.with(meta.language) {
        val dir = System.getenv(env).orEmpty(); val models = System.getenv("KITAPOCR_MODELS").orEmpty()
        if (dir.isEmpty() || models.isEmpty()) { println("[atlandı]"); return@with }
        PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2).use { ocr ->
            for (mode in listOf("karma", "paddle", "tess")) {
                val pages = File(dir).listFiles { f -> f.name.endsWith(".jpg") }!!.sortedBy { it.name }.map { f ->
                    val bi = ImageIO.read(f); val w = bi.width; val h = bi.height; val px = bi.getRGB(0, 0, w, h, null, 0, w)
                    val rgb = ByteArray(w * h * 3); for (i in px.indices) { rgb[i * 3] = (px[i] shr 16).toByte(); rgb[i * 3 + 1] = (px[i] shr 8).toByte(); rgb[i * 3 + 2] = px[i].toByte() }
                    val t = TesseractTsv.parse(File(f.path.removeSuffix("jpg") + "tsv").readText(), w, h, "T", 0)
                    val raw = when (mode) { "tess" -> t; "paddle" -> ocr.recognize(RasterImage(w, h, rgb)); else -> HybridMerge.merge(t, ocr.recognize(RasterImage(w, h, rgb))) }
                    val ws = PageNumbers.strip(Consensus.repairAll(raw.words))
                    SourcePage(ws, Dehyphenate.apply(ws.toPlainText()), w, h)
                }
                val b = BookCompiler.compile(meta, pages)
                println("##### $mode"); for (s in b.sections) { println("== ${s.kind} | ${s.title} | ${s.epubType}")
                    for (x in s.blocks) println(when (x) { is Block.Heading -> "  H${x.level} ${x.text} @${x.page}"; is Block.Para -> "  P " + x.pieces.joinToString("") { (if (it.page > 0) "[${it.page}]" else "|") + it.text }
                        is Block.Lines -> "  L " + x.lines.joinToString(" / "); is Block.TocEntry -> "  T${x.level} ${x.title} … ${x.printed} -> ${x.target}" }.map { c -> if (Footnotes.isMark(c)) "{${b.notes.first { it.id == Footnotes.idOf(c) }.label}}" else c.toString() }.joinToString("")) }
                b.notes.forEach { println("  N ${it.label} (s${it.page}${if (it.linked) "" else ", yeri belirsiz"}) ${it.text}") }
                val out = ByteArrayOutputStream(); EpubWriter.writeText(out, b); File(dir, "kitap-$mode.epub").writeBytes(out.toByteArray()); check(b, mode, dir)
                assertEquals(BookLang.of(meta.language), BookLang.detect(pages.joinToString(" ") { it.text }))
            }
        }
    }
}

class BookCompilerTest {
    private fun words(vararg ls: Triple<String, Float, Float>): List<WordBox> = ls.flatMapIndexed { i, (t, x, y) ->
        var cx = x; t.split(' ').map { w -> val ww = w.length * .015f; WordBox(w, cx, y, ww, .016f, .9f, i, i).also { cx += ww + .01f } } }
    private fun page(vararg ls: Triple<String, Float, Float>) = words(*ls).let { SourcePage(it, it.toPlainText(), 1000, 1500) }
    private fun txt(t: String, edited: Boolean = true) = SourcePage(emptyList(), t, 1000, 1500, edited)

    private fun front() = listOf(txt("Emine Karahan\nİşgal Yıllarında İstanbul\nBoğaziçi Kitapları"),
        txt("© Boğaziçi Kitapları\nSertifika No: 12\nISBN: 978-975-08-0294-2\n1. Baskı: 2019\nEditör: S. A."),
        // başlık ve numara sütunu ayrı bloklar olarak okunmuş
        page(Triple("İÇİNDEKİLER", .4f, .1f), Triple("Önsöz", .1f, .2f), Triple("Kuruluş Yılları", .1f, .24f), Triple("Limanlar", .14f, .28f), Triple("Dizin", .1f, .32f), Triple("7", .9f, .2f), Triple("9", .9f, .24f), Triple("10", .9f, .28f), Triple("90", .9f, .32f)),
        txt("ÖNSÖz\n\nBu kitap uzun yıl-"), txt("8 • Önsöz\n\nların, emeğidir."), txt("KURULUŞ YILLARI\n\nMetin başlar"), txt("ve sürer.\n\nLimanlar\n\nGemi geldi."))
    private val meta = BookMeta("İşgal Yıllarında İstanbul", "Emine Karahan", "Boğaziçi Kitapları", "2019")

    @Test fun frontMatterIsSeparatedAndLinked() {
        val b = BookCompiler.compile(meta, front())
        assertEquals(listOf(SectionKind.TITLE, SectionKind.COLOPHON, SectionKind.TOC, SectionKind.BODY, SectionKind.BODY), b.sections.map { it.kind })
        assertEquals(listOf("Önsöz" to "preface", "KURULUŞ YILLARI" to "chapter"), b.sections.drop(3).map { it.title to it.epubType })
        val e = b.sections[2].blocks.filterIsInstance<Block.TocEntry>()
        assertEquals(listOf("Önsöz 7 4 1", "Kuruluş Yılları 9 6 1", "Limanlar 10 7 2", "Dizin 90 0 1"), e.map { "${it.title} ${it.printed} ${it.target} ${it.level}" })
        assertEquals(listOf("Bu kitap uzun yılların, emeğidir."), b.sections[3].blocks.filterIsInstance<Block.Para>().map { it.text })
        assertTrue(b.sections[4].blocks.any { it is Block.Heading && it.text == "Limanlar" && it.level == 2 })
    }
    /** Kıvrık sayfa: kenar aşağı doğru kayar ve motor her satırı ayrı blok sayar; paragraf bölünmez, ortalanmış ara başlık başlık olur. */
    @Test fun curvedPageKeepsParagraphsAndHeadings() {
        fun ln(t: String, x: Float, y: Float, x1: Float, id: Int): List<WordBox> { val ws = t.split(' '); val w = (x1 - x) / ws.size; return ws.mapIndexed { i, a -> WordBox(a, x + i * w, y, w * .9f, .016f, .9f, id, id) } }
        val full = listOf("Pour off the liquid in the pan and keep it warm.", "From the liquid skim off all of the fat and return", "it to the pan with flour and then add the stock.", "Cook for five minutes and season with salt and then", "strain it through a very fine sieve before serving it.")
        var y = .1f; var id = 0; val ws = ArrayList<WordBox>()
        for (h in listOf("Plain Gravy", "Braised Chicken")) { ws += ln(h, .46f, y, .63f, id++); y += .05f
            for ((i, t) in full.withIndex()) { val l = .24f - y * .05f; ws += ln(t, if (i == 0) l + .03f else l, y, .85f - y * .02f, id++); y += .03f }; y += .02f }
        val b = BookCompiler.compile(BookMeta("Cook Book", language = "en"), listOf(SourcePage(ws, ws.toPlainText(), 1000, 1500)))
        val x = b.sections.last().blocks; assertEquals(listOf("Plain Gravy", "Braised Chicken"), x.filterIsInstance<Block.Heading>().filter { it.level == 2 }.map { it.text })
        assertEquals(listOf(full.joinToString(" "), full.joinToString(" ")), x.filterIsInstance<Block.Para>().map { it.text }.filter { it.isNotBlank() })
    }
    @Test fun titlePageIsAlwaysPresent() {
        val b = BookCompiler.compile(meta, listOf(txt("Düz metin burada başlar ve bir süre devam eder. ".repeat(12))))
        assertEquals(SectionKind.TITLE, b.sections[0].kind); assertEquals("İşgal Yıllarında İstanbul", b.sections[1].title)
    }
    @Test fun everyWordOfBodySurvives() {
        val b = BookCompiler.compile(meta, front()); val all = b.sections.flatMap { it.blocks }.joinToString(" ") { when (it) { is Block.Para -> it.text; is Block.Heading -> it.text; is Block.Lines -> it.lines.joinToString(" "); else -> "" } }
        for (w in "Metin başlar ve sürer Gemi geldi Sertifika Editör Emine".split(" ")) assertTrue(w in all, w)
    }
    @Test fun numberedBodyLineIsNotAHeader() {
        val b = BookCompiler.compile(meta, listOf(txt("Giriş\n\nMetin sürüyor ve"), txt("1919 yılında İzmir işgal edildi ve şehirde büyük tepki doğdu.\nSonra devam etti.")))
        assertTrue(b.sections.flatMap { it.blocks }.filterIsInstance<Block.Para>().any { "1919 yılında" in it.text })
    }
}

class FootnoteTest {
    private var li = 0
    private fun ln(t: String, y: Float, h: Float, cw: Float = .012f, block: Int = 0): List<WordBox> { val id = li++; var x = .1f; return t.split(' ').map { w -> WordBox(w, x, y, w.length * cw, h, .9f, id, block).also { x += (w.length + 1) * cw } } }
    private fun body(t: String, y: Float) = ln(t, y, .018f)
    private fun small(t: String, y: Float) = ln(t, y, .014f, .009f, 9)
    private fun pg(vararg w: List<WordBox>) = w.toList().flatten().let { SourcePage(it, it.toPlainText(), 1000, 1500) }
    private val meta = BookMeta("Kitap")
    private fun epub(b: CompiledBook): Map<String, String> { val o = ByteArrayOutputStream(); EpubWriter.writeText(o, b); val m = HashMap<String, String>()
        java.util.zip.ZipInputStream(o.toByteArray().inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; m[e.name] = z.readBytes().toString(Charsets.UTF_8) } }; return m }

    private val p1 = arrayOf(body("Şehirde büyük bir tepki uyandırdı.¹ Gazeteler ve belediye", .2f), body("kayıtları aynı günlerde farklı sayılar kullanıyordu.2 Bu yüzden", .23f), body("araştırmacılar 1919 yılını dikkatle ele aldı ve", .26f))

    /** KURAL: her dipnot, gönderildiği dosyanın içinde ve iki yönlü bağlı; kitap sonuna atan bağlantı yok. */
    private fun assertPopups(m: Map<String, String>, count: Int) {
        assertTrue(m.keys.none { "notlar" in it }); var n = 0
        for ((f, x) in m) for (r in Regex("<a [^>]*noteref[^>]*>").findAll(x)) { n++
            val id = Regex("href=\"#n(\\d+)\"").find(r.value)?.groupValues?.get(1) ?: error("$f: not başka dosyada: ${r.value}")
            assertTrue("id=\"r$id\"" in r.value); assertTrue(Regex("<aside id=\"n$id\"[^>]*epub:type=\"footnote\"[^>]*><p><a [^>]*href=\"#r$id\">[^<]+</a> [^<]+</p></aside>").containsMatchIn(x), "$f n$id") }
        assertEquals(count, n)
    }
    @Test fun notesOpenInPlaceAndLinkBothWays() {
        val b = BookCompiler.compile(meta, listOf(pg(*p1, small("¹ Kordon çevresindeki olaylar için gazetelere bakınız.", .8f), small("2 Konsolosluk raporlarındaki ölçü birimleri uyuş-", .82f)),
            pg(body("belgeleri karşılaştırdı. Sonuç olarak bu dönem bütünüyle", .2f), body("yeniden yorumlandı.³ Kitap böyle sürer ve biter gider.", .23f), small("maz; ayrıntı için arşive bakılmalıdır.", .8f), small("3 age., s. 52, 1923 baskısı.", .82f))))
        assertEquals(listOf("1 Kordon çevresindeki olaylar için gazetelere bakınız.", "2 Konsolosluk raporlarındaki ölçü birimleri uyuşmaz; ayrıntı için arşive bakılmalıdır.", "3 age., s. 52, 1923 baskısı."), b.notes.map { "${it.label} ${it.text}" })
        assertTrue(b.notes.all { it.linked }); val m = epub(b); val x = m.filterKeys { it.matches(Regex(".*s\\d+.xhtml")) }.values.joinToString("")
        assertTrue("uyandırdı.<a class=\"ref\"" in x && "kullanıyordu.<a class=\"ref\"" in x, x); assertTrue("Kordon" !in x.substringBefore("<aside") && "arşive" !in x.substringBefore("<aside"))
        assertTrue("ele aldı ve <span" in x && "</span>belgeleri karşılaştırdı" in x, x) // araya dipnot girmez
        assertPopups(m, 3)
    }
    /** Yıldızlı not gövdeyle aynı puntoda bile bağlanır; numaralı notların numarasını bozmaz. */
    @Test fun starNotesAreLinked() {
        val star = arrayOf(body("Eskişehir'e varamadık, bu geceyi Lefke'de* geçireceğiz, diyordu.", .6f), body("İnşallah her işleri rast gider ve yarın biter.", .7f), body("* Bilecik il sınırları içinde yer alan Osmaneli'nin eski", .9f), body("adı.", .925f))
        val b = BookCompiler.compile(meta, listOf(pg(*star), pg(body("Ertesi gün kasabada* yine durdular ve beklediler orada.", .2f), body("Yola çıkınca.¹ Hava açıktı ve herkes buna sevindi.", .23f), small("* Bugünkü adı başkadır ve kimse bilmez.", .8f), small("1 Bkz. gazeteler ve hatıralar.", .82f))))
        assertEquals(listOf("* Bilecik il sınırları içinde yer alan Osmaneli'nin eski adı.", "* Bugünkü adı başkadır ve kimse bilmez.", "1 Bkz. gazeteler ve hatıralar."), b.notes.map { "${it.label} ${it.text}" })
        assertTrue(b.notes.all { it.linked }); val m = epub(b); assertPopups(m, 3); val x = m.values.joinToString("")
        assertTrue("Lefke'de<a class" in x.replace("&apos;", "'").replace("&#39;", "'") && ">*</a> Bilecik" in x, x)
        // düzenleme ekranında metin değişince bağ kopmaz
        val e = EditBook.of(b, emptyList()); val p = e.sections.flatMap { it.blocks }.first { "Lefke" in it.text }
        assertTrue("Lefke'de* geç" in e.display(p)); val e2 = e.setText(p.id, e.display(p).replace("geceyi", "akşamı")); assertEquals(3, e2.notes.size); assertEquals(1, e2.notesOf(e2.block(p.id)!!).size)
        val t = e2.noteToText(e2.notesOf(e2.block(p.id)!!)[0].id); assertEquals(2, t.notes.size)
    }
    @Test fun starsWithoutReferenceStayInText() {
        fun paras(vararg w: List<WordBox>) = BookCompiler.compile(meta, listOf(pg(*w)))
        val list = paras(body("Yanına alacağın şeyler şunlardır, iyi düşün taşın.", .5f), body("* Bir battaniye ile kalın bir çift çorap al.", .6f), body("* Bir de el feneri ve yedek pil bulundur.", .63f))
        assertTrue(list.notes.isEmpty()); assertTrue(paras(body("Gece böyle bitti ve kimse uyuyamadı o evde.", .5f), body("* * *", .6f), body("Sabah olunca yola çıktılar ve hiç konuşmadılar.", .7f)).notes.isEmpty())
        val mid = paras(body("O geceyi Lefke'de* geçirdiler ve çok üşüdüler orada.", .42f), body("* Osmaneli'nin eski adı olarak bilinir hep.", .5f), body("Ertesi sabah yola koyuldular ve dağları aştılar.", .6f), body("Akşama doğru şehre vardılar ve dinlendiler.", .63f))
        assertTrue(mid.sections.flatMap { it.blocks }.filterIsInstance<Block.Para>().any { "Ertesi sabah" in it.text })
    }
    /** Dipnot çizgisi Tesseract'ta harfe dönüşür; Paddle'ın not kutusuna değse de metne girmez. */
    @Test fun footnoteRuleIsNotText() {
        var k = 0; fun row(t: String, y: Float, h: Float, c: Float, b: Int): List<WordBox> { var x = .05f; val id = k++; return t.split(' ').map { w -> WordBox(w, x, y, w.length * .012f, h, c, id, b).also { x += (w.length + 1) * .012f } } }
        val lines = listOf("Yarın sefer kaldığı yerden devam edecek ve bitecek.", "İnşallah her işleri rast gider de dönerler.", "Bu geceyi Lefke'de* geçireceğiz, diyordu telgrafta.")
        val p = lines.flatMapIndexed { i, t -> row(t, .7f + i * .03f, .022f, .97f, 0) } + row("* Bilecik il sınırları içinde yer alan", .92f, .03f, .95f, 1)
        val t = lines.flatMapIndexed { i, s -> row(s, .7f + i * .03f, .02f, .95f, 0) } + row("ZE TE SARE NE SEA A", .915f, .008f, .82f, 1) + row("* Bilecik il sınırları içinde yer alan", .925f, .02f, .95f, 2)
        val m = HybridMerge.merge(OcrPageResult("T", "tur", 1000, 1500, t, 0), OcrPageResult("P", "tur", 1000, 1500, p, 0)).words.joinToString(" ") { it.text }
        assertTrue("SARE" !in m && "ZE" !in m, m); assertTrue("Bilecik il sınırları içinde yer alan" in m && "Yarın sefer" in m, m)
    }
    /** Tesseract'ın yarım ya da çöp okuduğu yerde Paddle'ın sözcüğü kaybolmaz; ikisi boşlukta ayrılıyorsa Tesseract'a dokunulmaz. */
    @Test fun halfReadWordsDoNotHideGoodOnes() {
        fun w(t: String, x: Float, y: Float, ww: Float, c: Float, l: Int, h: Float = .02f) = WordBox(t, x, y, ww, h, c, l, 0)
        val same = (0..19).map { w("yolda", .1f + it % 5 * .12f, .1f + it / 5 * .04f, .08f, .95f, it / 5) }
        val p = same + listOf(w("İnşallah", .1f, .5f, .12f, .93f, 5), w("gider.", .24f, .5f, .06f, .97f, 5), w("rağmen", .17f, .6f, .08f, 1f, 6), w("geldi.", .27f, .6f, .06f, .99f, 6), w("evde", .1f, .7f, .08f, .95f, 7))
        val t = same + listOf(w("lah", .18f, .5f, .04f, .97f, 5), w("gider.", .24f, .5f, .06f, .95f, 5), w("helin", .1f, .6f, .12f, .23f, 6, .05f), w("geldi.", .27f, .6f, .06f, .95f, 6), w("ev", .1f, .7f, .035f, .95f, 7), w("de", .145f, .7f, .035f, .95f, 7))
        val m = HybridMerge.merge(OcrPageResult("T", "tur", 1000, 1500, t, 0), OcrPageResult("P", "tur", 1000, 1500, p, 0)).words.joinToString(" ") { it.text }
        assertTrue(m.endsWith("İnşallah gider. rağmen geldi. ev de"), m)
    }
    @Test fun repeatedNumbersAreRenumberedPerChapter() {
        fun p(t: String) = pg(body("$t anlatılan olaylar burada sona erdi.¹ Sonra yeni dönem", .2f), body("başladı ve herkes buna kısa sürede alıştı gitti.", .23f), small("1 $t için ayrıntılı kaynakçaya bakınız.", .85f))
        assertEquals(listOf("1", "2"), BookCompiler.compile(meta, listOf(p("Birincide"), p("İkincide"))).notes.map { it.label })
    }
    @Test fun unreadableLabelRestartsAtOne() {
        val b = BookCompiler.compile(meta, listOf(pg(*p1, small("1 Kordon çevresindeki olaylar için gazetelere bakınız.", .8f), small("2 Konsolosluk raporlarındaki ölçü birimleri uyuşmaz.", .82f)),
            pg(body("Yeni bölümde liman yeniden açıldı ve kayıt tutuldu.1 Yollar", .2f), body("yalnızca geceleri kullanılırdı ve kimse bunu bilmezdi.", .23f), small("! Akşin, İstanbul Hükümetleri, s. 110.", .85f))))
        assertEquals(3, b.notes.size); assertTrue(b.notes.last().linked, b.notes.last().text)
    }
    @Test fun lostReferenceIsStillReachable() {
        val b = BookCompiler.compile(meta, listOf(pg(body("Numarası okunamayan bir cümle burada yer alıyor ve", .2f), body("ikinci satırda metin bütünüyle sona eriyor artık.", .23f), small("1 Bu notun yeri okunamadı ama kaybolmamalı.", .85f))))
        assertEquals(listOf(false), b.notes.map { it.linked }); assertTrue(epub(b).values.any { "eriyor artık.<a class=\"ref\"" in it })
    }
    @Test fun bodyNumbersAndListsAreNotNotes() {
        val b = BookCompiler.compile(meta, listOf(pg(*p1, body("1 Birinci madde aynı puntoyla gövdede yazılmıştır.", .8f), body("2 İkinci madde de aynı puntoyla gövdede durur.", .83f))))
        assertTrue(b.notes.isEmpty()); assertTrue(b.sections.flatMap { it.blocks }.filterIsInstance<Block.Para>().any { "Birinci madde" in it.text })
    }
    @Test fun editedPageKeepsNotes() {
        val b = BookCompiler.compile(meta, listOf(SourcePage(emptyList(), "Uzun bir cümle burada bitti.¹ Sonra metin sürüp gitti ve bitti.\n\n1 Bkz. Akşin, s. 4.", 1000, 1500, true)))
        assertEquals(listOf("Bkz. Akşin, s. 4."), b.notes.map { it.text })
    }
    @Test fun hybridKeepsSuperscriptFromPaddle() {
        fun w(t: String, c: Float) = WordBox(t, .1f, .1f, .1f, .02f, c)
        assertEquals("uyguluyordu.¹", Consensus.choose(w("uyguluyordu.'", .9f), w("uyguluyordu.¹", .8f)).text)
        assertEquals("oldu,²", Consensus.choose(w("oldu,”", .9f), w("oldu,²", .8f)).text)
        assertEquals("1919'da⁴", Consensus.choose(w("1919'da/", .9f), w("1919'da⁴", .8f)).text)
        assertEquals("sıkı³", Consensus.choose(w("sıkı", .9f), w("siki³", .8f)).text)
    }
}
