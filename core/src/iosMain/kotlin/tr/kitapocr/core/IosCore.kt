@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package tr.kitapocr.core

import kotlinx.cinterop.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

/** Swift/ObjC++ tarafındaki ONNX Runtime. Bellek adresleri tam sayı olarak geçer; dönen tampon bir sonraki çağrıya dek geçerlidir. */
interface NativeNet {
    fun characters(): String
    fun classes(): Int
    /** [kind] 0 tespit, 1 tanıma. Sonuç float dizisinin adresi (0: hata). */
    fun run(kind: Int, input: Long, w: Int, h: Int): Long
    fun lastCount(): Int
}
interface NativeTess { fun recognize(lang: String, rgb: Long, w: Int, h: Int): String? }

private class IosNet(private val n: NativeNet) : TextNet {
    override val characters = n.characters(); override val classes = n.classes()
    private fun go(kind: Int, d: FloatArray, w: Int, h: Int): FloatArray {
        val p = d.usePinned { n.run(kind, it.addressOf(0).rawValue.toLong(), w, h) }
        check(p != 0L) { "ONNX Runtime çalışmadı" }
        val r = FloatArray(n.lastCount()); r.usePinned { memcpy(it.addressOf(0), p.toCPointer<FloatVar>(), (r.size * 4).convert()) }; return r
    }
    override fun detect(data: FloatArray, w: Int, h: Int) = go(0, data, w, h)
    override fun recognize(data: FloatArray, w: Int, h: Int) = go(1, data, w, h)
    override fun close() {}
}

/** Bir fotoğraftan çıkan sayfa(lar): dönüş, ayırma, düzleştirme uygulanmış. */
class PreparedPages(val images: List<RasterImage>, /** Çift sayfada düzleştirme öncesi yarılar; yoksa boş. */ val halves: List<RasterImage>, val notes: List<String>, val quarters: Int, /** Belgenin köşeleri (döndürülmüş kaynağa göre). */ val crop: String? = null)

class PdfWord(val text: String, val x: Double, val baseline: Double, val size: Double, val scaleX: Double)

class IosEngine(net: NativeNet, private val tess: NativeTess) {
    private val paddle = PaddleOcr(IosNet(net))

    /** [data] satır dolgusu olmayan RGBA pikselleri. */
    fun raster(data: NSData, w: Int, h: Int): RasterImage {
        val out = ByteArray(w * h * 3); val s = data.bytes!!.reinterpret<ByteVar>()
        for (i in 0 until w * h) { out[i * 3] = s[i * 4]; out[i * 3 + 1] = s[i * 4 + 1]; out[i * 3 + 2] = s[i * 4 + 2] }
        return RasterImage(w, h, out)
    }

    /** [spread]: 0 otomatik, 1 hiç ayırma, 2 mutlaka ayır. */
    @Throws(Throwable::class)
    fun prepare(src: RasterImage, orient: Boolean, spread: Int, flatten: Boolean, finger: Boolean, doc: Boolean, crop: String?, alone: Boolean): PreparedPages {
        var img = src; var q = 0
        if (orient) { val m = 1600f / maxOf(img.width, img.height); val small = if (m < 1) img.resize((img.width * m).toInt(), (img.height * m).toInt()) else img
            q = Orientation.detect(paddle, small).quarters; if (q != 0) img = Orientation.rotateCw(img, q) }
        var map: TextMap? = paddle.textMap(img, 1600); var used: String? = null; var lost = false
        val cutting = crop != "-" && (doc || crop != null)
        if (cutting) {
            val e = Quad.decode(crop) ?: DocBounds.detect(img, LineTracer.trace(map!!, img.width, img.height))
            if (e != null) { used = e.encode(); map = null; img = DocBounds.rectify(img, e, 3200); map = paddle.textMap(img, 1600) } else lost = true
        }
        // kenardan görünen komşu sayfa; "ikiye ayır" denmişse aranmaz
        var single = false
        if (alone && spread != 2 && !doc && !cutting) { val one = PagePrep.dropNeighbours(img, map!!); if (one !== img) { img = one; map = paddle.textMap(img, 1600); single = true } }
        val s = if (spread == 1 || doc || cutting || single) null else PagePrep.findSplit(img, map!!) ?: if (spread == 2) PagePrep.middle(img) else null
        val parts = if (s == null) listOf(img) else { map = null; listOf(PagePrep.half(img, s, false), PagePrep.half(img, s, true)) }
        val notes = ArrayList<String>()
        val out = parts.map { p ->
            if (!flatten && !finger) { notes += ""; p } else {
                val r = PagePrep.clean(p, map ?: paddle.textMap(p, 1600), flatten, finger) { paddle.textMap(it, 1600) }
                notes += if (r.fingerOnText) "parmak" else "" // metni arayüz dilinde Swift yazar
                r.image
            }
        }
        return PreparedPages(out, if (parts.size > 1) parts else emptyList(), if (lost && notes.all { it.isEmpty() }) notes.map { "kenar" } else notes, q, used)
    }

    /** [mode]: 0 karma, 1 yalnız Paddle, 2 yalnız Tesseract. */
    @Throws(Throwable::class)
    fun recognize(img: RasterImage, lang: String, mode: Int, stripNumbers: Boolean, onProgress: (Float) -> Unit, onWords: (List<WordBox>) -> Unit): OcrPageResult = BookLang.with(lang) { read(img, mode, stripNumbers, onProgress, onWords) }

    private fun read(img: RasterImage, mode: Int, stripNumbers: Boolean, onProgress: (Float) -> Unit, onWords: (List<WordBox>) -> Unit): OcrPageResult {
        fun t(src: RasterImage = img): OcrPageResult { val t0 = nanoTime()
            val tsv = src.rgb.usePinned { tess.recognize(BookLang.tesseract(BookLang.current), it.addressOf(0).rawValue.toLong(), img.width, img.height) } ?: error("Tesseract başlatılamadı")
            return TesseractTsv.parse(tsv, img.width, img.height, "Tesseract 5", (nanoTime() - t0) / 1_000_000) }
        val raw = when (mode) {
            1 -> paddle.recognize(img, onProgress, onWords)
            2 -> t()
            else -> { val a = t(); onProgress(0.3f); HybridMerge.mergeBest(a, paddle.recognize(img, { onProgress(0.3f + 0.7f * it) }, onWords)) { t(ImageOps.readable(img).toRgb()) } }
        }
        val fixed = Consensus.repairAll(raw.words); val words = if (stripNumbers) PageNumbers.strip(fixed) else fixed
        return raw.copy(words = words, text = Dehyphenate.apply(words.toPlainText()), printed = PageSequence.printed(fixed))
    }
}

class EditLine(val key: String, val section: Int, val sectionKind: SectionKind, val block: Int, val note: Int, val kind: EditKind?, val text: String, val label: String, val printed: String, val level: Int, val page: Int)

/** Swift'in kullandığı işlevler. */
object IosCore {
    /** Sözlük dosyalarının (tr_words.txt, en_words.txt) klasörü. */
    var lexiconDir: String? = null
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** RGBA (alfa 255). */
    fun rgba(img: RasterImage): NSData {
        val n = img.width * img.height; val o = ByteArray(n * 4)
        for (i in 0 until n) { o[i * 4] = img.rgb[i * 3]; o[i * 4 + 1] = img.rgb[i * 3 + 1]; o[i * 4 + 2] = img.rgb[i * 3 + 2]; o[i * 4 + 3] = -1 }
        return o.toData()
    }
    fun rotated(img: RasterImage, quarters: Int) = Orientation.rotateCw(img, quarters)
    /** Basılı sayfa numarası; yoksa 0. */
    fun printed(r: OcrPageResult): Int = r.printed ?: 0
    /** [numbers] içinde 0: numara yok. */
    fun gaps(numbers: List<Int>): List<PageGap> = PageSequence.gaps(numbers.map { if (it > 0) it else null })
    fun shaky(r: OcrPageResult): Boolean = HybridMerge.shaky(r.words)
    fun encode(r: OcrPageResult): String = json.encodeToString(r)
    fun decode(s: String): OcrPageResult? = runCatching { json.decodeFromString<OcrPageResult>(s) }.getOrNull()
    fun duplicateOf(target: DupLinks.Page, all: List<DupLinks.Page>): Long = DupLinks.find(target, all) ?: -1L
    fun thumb(luma: NSData, w: Int, h: Int): FloatArray = FrameDiff.thumbLuma(luma.toBytes(), w, h)
    fun isbn(raw: String): String? = Isbn.normalize(raw)
    fun lexiconAvailable(lang: String): Boolean = BookLang.with(lang) { Lexicon.available }
    /** Kamera karesinden (satır dolgusu olmayan RGB, küçük) belge köşeleri; [quarters] kadar saat yönünde döndürülmüş. */
    fun edges(rgb: NSData, w: Int, h: Int, quarters: Int): Quad? = DocBounds.detect(RasterImage(w, h, rgb.toBytes()))?.rotated(quarters)
    fun edgesOf(img: RasterImage): String? = DocBounds.detect(img)?.encode()
    fun corners(crop: String?): List<Double> = (Quad.decode(crop) ?: Quad.FULL).p.map { it.toDouble() }
    /** Köşelerden kırpma bilgisi; geçersiz (kesişen) köşelerde null, bütün görüntüde "-". */
    fun cropOf(p: List<Double>): String? = Quad(FloatArray(8) { p[it].toFloat() }).let { if (!it.valid()) null else if (it.distance(Quad.FULL) < .005f) "-" else it.encode() }
    fun rotateCrop(crop: String?, quarters: Int): String? = Quad.decode(crop)?.rotated(quarters)?.encode() ?: crop

    /** Sayfa görüntüsü + görünmez (seçilebilir, aranabilir) metinli PDF. [images] JPEG. */
    @Throws(Throwable::class)
    fun imagePdf(lang: String, title: String, author: String, images: List<NSData>, jsons: List<String>, ws: List<Int>, hs: List<Int>): NSData {
        val pages = images.mapIndexed { i, d -> ExportPage(i, ws[i], hs[i], "jpg", decode(jsons[i])?.words.orEmpty(), "") { d.toBytes() } }
        val b = ByteBuf(); PdfWriter.write(b, meta(lang, title, author, "", "", ""), pages, withText = true); return b.toByteArray().toData()
    }
    fun language(isbn: String): String? = Isbn.language(isbn)
    fun detectLanguage(text: String): String? = BookLang.detect(text)
    fun majority(current: String, langs: List<String>, words: List<Int>): String = BookLang.majority(current, langs.zip(words))

    fun source(lang: String, json: String?, text: String, corrected: Boolean, w: Int, h: Int): SourcePage {
        val words = json?.let { decode(it) }?.words.orEmpty()
        return SourcePage(words, BookLang.with(lang) { Dehyphenate.apply(text) }, w, h, edited = corrected || words.isEmpty())
    }
    private fun meta(lang: String, title: String, author: String, publisher: String, year: String, isbn: String) =
        BookMeta(title, author, publisher, year, BookLang.of(lang), identifier = Isbn.normalize(isbn)?.let { "urn:isbn:$it" } ?: ("urn:uuid:" + randomUuid()))

    @Throws(Throwable::class)
    fun epub(lang: String, title: String, author: String, publisher: String, year: String, isbn: String, pages: List<SourcePage>): NSData {
        val b = ByteBuf(); EpubWriter.writeText(b, BookCompiler.compile(meta(lang, title, author, publisher, year, isbn), pages)); return b.toByteArray().toData()
    }
    /** Düzenleme ekranı için kitabı açar; [pages] içinde okunmayı bekleyen sayfa null, [old] kayıtlı düzenleme. */
    @Throws(Throwable::class)
    fun openEdit(lang: String, title: String, author: String, publisher: String, year: String, isbn: String, keys: List<String>, pages: List<SourcePage?>, texts: List<String>, old: String?): EditSession =
        EditSession.open(meta(lang, title, author, publisher, year, isbn), keys, pages, texts, old?.let { EditBook.decode(it) })
    @Throws(Throwable::class)
    fun epubOf(lang: String, title: String, author: String, publisher: String, year: String, isbn: String, book: EditBook): NSData {
        val b = ByteBuf(); EpubWriter.writeText(b, book.compiled(meta(lang, title, author, publisher, year, isbn))); return b.toByteArray().toData()
    }
    /** Düzenleme listesinin satırları: bölüm adı (block ve note 0), öğe ya da dipnot. */
    fun rows(b: EditBook): List<EditLine> = b.sections.flatMap { s ->
        val own = s.kind == SectionKind.BODY && s.blocks.firstOrNull()?.kind == EditKind.CHAPTER; val live = s.blocks.filter { !it.blank }
        (if (own) emptyList() else listOf(EditLine("s${s.id}", s.id, s.kind, 0, 0, null, s.title, "", "", 1, 0))) +
            live.map { EditLine("b${it.id}", s.id, s.kind, it.id, 0, it.kind, b.display(it), "", it.printed, it.level, it.page) } +
            live.flatMap { b.notesOf(it) }.distinctBy { it.id }.map { EditLine("n${it.id}", s.id, s.kind, 0, it.id, null, it.text, it.label, "", 1, it.page) }
    }
    fun spans(b: EditBook, text: String, find: String, lang: String, case: Boolean, whole: Boolean): List<Int> = b.spans(text, find, lang, case, whole)
    /** Bölümün ilk ve son sayfası; yoksa boş. */
    fun pagesOf(s: EditSection): List<Int> { val n = s.blocks.flatMap { it.pieces }.map { it.page }.filter { it > 0 }; return if (n.isEmpty()) emptyList() else listOf(n.min(), n.max()) }

    /** Dışarıdan gelen EPUB'u açar; [state] kayıtlı taslak. Hata "bozuk", "korumali" ya da "epub-degil" iletisiyle gelir. */
    @Throws(Throwable::class)
    fun openEpub(path: String, state: String?): EpubBook = EpubFile(FileSource(path)).book(state?.let { EpubState.decode(it) } ?: EpubState()).also { it.chapters }
    @Throws(Throwable::class)
    fun writeEpub(book: EpubBook, path: String, images: String) {
        val f = platform.posix.fopen(path, "wb") ?: error("yazılamadı")
        try { book.write(object : OutStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) { if (len > 0) check(b.usePinned { platform.posix.fwrite(it.addressOf(off), 1u, len.convert(), f) }.toInt() == len) { "yer yok" } }
        }) { n -> NSData.dataWithContentsOfFile("$images/$n")?.toBytes() ?: error("resim yok") } } finally { check(platform.posix.fclose(f) == 0) { "yer yok" } }
    }
    fun epubCover(b: EpubBook): NSData? = runCatching { b.coverBytes() }.getOrNull()?.toData()

    fun pdfWords(words: List<WordBox>, w: Double, h: Double, measure: (String) -> Double): List<PdfWord> =
        PageLayoutText.place(words, w.toFloat(), h.toFloat()) { measure(it).toFloat() }.map { PdfWord(it.text, it.x.toDouble(), it.baseline.toDouble(), it.size.toDouble(), it.scaleX.toDouble()) }
    /** Sayfaların düz metni; üst başlıklar atılmış, sayfa sonu tireleri birleştirilmiş. */
    fun plainText(lang: String, texts: List<String>, automatic: List<Boolean>): String =
        BookLang.with(lang) { Dehyphenate.joinAcrossPages(RunningHeaders.strip(texts.map { Dehyphenate.apply(it) }, automatic)).joinToString("\n\n") }
    fun collect() { @OptIn(kotlin.native.runtime.NativeRuntimeApi::class) kotlin.native.runtime.GC.collect() }
}
