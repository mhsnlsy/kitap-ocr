package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Gerçek OCR (Paddle + Tesseract) -> karma -> derleme -> EPUB. KITAPOCR_BOOK (scripts/gen_book.py çıktısı + *.tsv) ve KITAPOCR_MODELS ile çalışır. */
class BookOcrTest {
    @Test fun fullBook() {
        val dir = System.getenv("KITAPOCR_BOOK").orEmpty(); val models = System.getenv("KITAPOCR_MODELS").orEmpty()
        if (dir.isEmpty() || models.isEmpty()) { println("[atlandı]"); return }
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
                val b = BookCompiler.compile(BookMeta("İşgal Yıllarında İstanbul", "Emine Karahan", "Boğaziçi Kitapları", "2019"), pages)
                println("##### $mode"); for (s in b.sections) { println("== ${s.kind} | ${s.title} | ${s.epubType}")
                    for (x in s.blocks) println(when (x) { is Block.Heading -> "  H${x.level} ${x.text} @${x.page}"; is Block.Para -> "  P " + x.pieces.joinToString("") { (if (it.page > 0) "[${it.page}]" else "|") + it.text }
                        is Block.Lines -> "  L " + x.lines.joinToString(" / "); is Block.TocEntry -> "  T${x.level} ${x.title} … ${x.printed} -> ${x.target}"; is Block.Note -> "  N ${x.text}" }) }
                val out = ByteArrayOutputStream(); EpubWriter.writeText(out, b); File(dir, "kitap-$mode.epub").writeBytes(out.toByteArray())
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
