@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package tr.kitapocr.core

import kotlinx.cinterop.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSData
import platform.posix.memcpy

/** Swift/ObjC++ tarafındaki ONNX Runtime. Bellek adresleri tam sayı olarak geçer; dönen tampon bir sonraki çağrıya dek geçerlidir. */
interface NativeNet {
    fun characters(): String
    fun classes(): Int
    /** [kind] 0 tespit, 1 tanıma. Sonuç float dizisinin adresi (0: hata). */
    fun run(kind: Int, input: Long, w: Int, h: Int): Long
    fun lastCount(): Int
}
interface NativeTess { fun recognize(rgb: Long, w: Int, h: Int): String? }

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
class PreparedPages(val images: List<RasterImage>, /** Çift sayfada düzleştirme öncesi yarılar; yoksa boş. */ val halves: List<RasterImage>, val notes: List<String>, val quarters: Int)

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
    fun prepare(src: RasterImage, orient: Boolean, spread: Int, flatten: Boolean, finger: Boolean): PreparedPages {
        var img = src; var q = 0
        if (orient) { val m = 1600f / maxOf(img.width, img.height); val small = if (m < 1) img.resize((img.width * m).toInt(), (img.height * m).toInt()) else img
            q = Orientation.detect(paddle, small).quarters; if (q != 0) img = Orientation.rotateCw(img, q) }
        var map: TextMap? = paddle.textMap(img, 1600)
        val s = if (spread == 1) null else PagePrep.findSplit(img, map!!) ?: if (spread == 2) PagePrep.middle(img) else null
        val parts = if (s == null) listOf(img) else { map = null; listOf(PagePrep.half(img, s, false), PagePrep.half(img, s, true)) }
        val notes = ArrayList<String>()
        val out = parts.map { p ->
            if (!flatten && !finger) { notes += ""; p } else {
                val r = PagePrep.clean(p, map ?: paddle.textMap(p, 1600), flatten, finger)
                notes += if (r.fingerOnText) "Parmak yazının bir kısmını kapatıyor; o kısım okunamaz. Sayfayı yeniden çekin." else ""
                r.image
            }
        }
        return PreparedPages(out, if (parts.size > 1) parts else emptyList(), notes, q)
    }

    /** [mode]: 0 karma, 1 yalnız Paddle, 2 yalnız Tesseract. */
    @Throws(Throwable::class)
    fun recognize(img: RasterImage, mode: Int, stripNumbers: Boolean, onProgress: (Float) -> Unit, onWords: (List<WordBox>) -> Unit): OcrPageResult {
        fun t(): OcrPageResult { val t0 = nanoTime()
            val tsv = img.rgb.usePinned { tess.recognize(it.addressOf(0).rawValue.toLong(), img.width, img.height) } ?: error("Tesseract başlatılamadı")
            return TesseractTsv.parse(tsv, img.width, img.height, "Tesseract 5", (nanoTime() - t0) / 1_000_000) }
        val raw = when (mode) {
            1 -> paddle.recognize(img, onProgress, onWords)
            2 -> t()
            else -> { val a = t(); onProgress(0.3f); HybridMerge.merge(a, paddle.recognize(img, { onProgress(0.3f + 0.7f * it) }, onWords)) }
        }
        val fixed = Consensus.repairAll(raw.words); val words = if (stripNumbers) PageNumbers.strip(fixed) else fixed
        return raw.copy(words = words, text = Dehyphenate.apply(words.toPlainText()))
    }
}

/** Swift'in kullandığı işlevler. */
object IosCore {
    /** Test paketinde sözlük ana pakette değilse yolu. */
    var lexiconPath: String? = null
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** RGBA (alfa 255). */
    fun rgba(img: RasterImage): NSData {
        val n = img.width * img.height; val o = ByteArray(n * 4)
        for (i in 0 until n) { o[i * 4] = img.rgb[i * 3]; o[i * 4 + 1] = img.rgb[i * 3 + 1]; o[i * 4 + 2] = img.rgb[i * 3 + 2]; o[i * 4 + 3] = -1 }
        return o.toData()
    }
    fun rotated(img: RasterImage, quarters: Int) = Orientation.rotateCw(img, quarters)
    fun encode(r: OcrPageResult): String = json.encodeToString(r)
    fun decode(s: String): OcrPageResult? = runCatching { json.decodeFromString<OcrPageResult>(s) }.getOrNull()
    fun duplicateOf(target: DupLinks.Page, all: List<DupLinks.Page>): Long = DupLinks.find(target, all) ?: -1L
    fun thumb(luma: NSData, w: Int, h: Int): FloatArray = FrameDiff.thumbLuma(luma.toBytes(), w, h)
    fun isbn(raw: String): String? = Isbn.normalize(raw)
    fun lexiconAvailable(): Boolean = Lexicon.available

    fun source(json: String?, text: String, corrected: Boolean, w: Int, h: Int): SourcePage {
        val words = json?.let { decode(it) }?.words.orEmpty()
        return SourcePage(words, Dehyphenate.apply(text), w, h, edited = corrected || words.isEmpty())
    }
    private fun meta(title: String, author: String, publisher: String, year: String, isbn: String) =
        BookMeta(title, author, publisher, year, "tr", identifier = Isbn.normalize(isbn)?.let { "urn:isbn:$it" } ?: ("urn:uuid:" + randomUuid()))

    @Throws(Throwable::class)
    fun epub(title: String, author: String, publisher: String, year: String, isbn: String, pages: List<SourcePage>): NSData {
        val b = ByteBuf(); EpubWriter.writeText(b, BookCompiler.compile(meta(title, author, publisher, year, isbn), pages)); return b.toByteArray().toData()
    }
    fun pdfWords(words: List<WordBox>, w: Double, h: Double, measure: (String) -> Double): List<PdfWord> =
        PageLayoutText.place(words, w.toFloat(), h.toFloat()) { measure(it).toFloat() }.map { PdfWord(it.text, it.x.toDouble(), it.baseline.toDouble(), it.size.toDouble(), it.scaleX.toDouble()) }
    /** Sayfaların düz metni; üst başlıklar atılmış, sayfa sonu tireleri birleştirilmiş. */
    fun plainText(texts: List<String>, automatic: List<Boolean>): String =
        Dehyphenate.joinAcrossPages(RunningHeaders.strip(texts.map { Dehyphenate.apply(it) }, automatic)).joinToString("\n\n")
    fun collect() { @OptIn(kotlin.native.runtime.NativeRuntimeApi::class) kotlin.native.runtime.GC.collect() }
}
