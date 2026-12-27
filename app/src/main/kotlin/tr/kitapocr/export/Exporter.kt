package tr.kitapocr.export

import android.content.Context
import android.graphics.Bitmap
import kotlinx.serialization.json.Json
import tr.kitapocr.core.BookCompiler
import tr.kitapocr.core.BookMeta
import tr.kitapocr.core.CompiledBook
import tr.kitapocr.core.EpubWriter
import tr.kitapocr.core.ExportPage
import tr.kitapocr.core.ImageSniff
import tr.kitapocr.core.ext
import tr.kitapocr.core.JsonBook
import tr.kitapocr.core.JsonExporter
import tr.kitapocr.core.JsonPage
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.PageLayoutText
import tr.kitapocr.core.PdfWriter
import tr.kitapocr.core.SourcePage
import tr.kitapocr.core.TextExporters
import tr.kitapocr.core.WordAligner
import tr.kitapocr.core.WordBox
import tr.kitapocr.data.BookEntity
import tr.kitapocr.data.PageEntity
import tr.kitapocr.data.Repository
import tr.kitapocr.ocr.BitmapIo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportKind(val label: String, val ext: String, val mime: String) {
    EPUB_TEXT("Yalnız EPUB (metin)", "epub", "application/epub+zip"),
    PDF_LAYOUT("Yalnız PDF (sayfa düzeninde metin)", "pdf", "application/pdf"),
    PDF_SEARCHABLE("PDF — fotoğraf + görünmez metin (arşiv)", "pdf", "application/pdf"),
    PDF_IMAGES("PDF — yalnız fotoğraflar", "pdf", "application/pdf"),
    EPUB_FXL("EPUB — fotoğraf + metin katmanı (arşiv)", "epub", "application/epub+zip"),
    TXT("Düz metin (TXT)", "txt", "text/plain"),
    HTML("HTML", "html", "text/html"),
    JSON("OCR verisi (JSON)", "json", "application/json"),
    ZIP("Sayfa görüntüleri (ZIP)", "zip", "application/zip"),
}

class Exporter(private val ctx: Context, private val repo: Repository) {

    private fun words(p: PageEntity): List<WordBox> {
        val r = p.ocrJson?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<OcrPageResult>(it) }.getOrNull() }
        val base = r?.words.orEmpty()
        val corrected = p.correctedText
        return if (corrected != null && base.isNotEmpty()) WordAligner.align(base, corrected) else base
    }

    private fun ext(path: String) = ImageSniff.ext(File(path)) ?: "jpg"

    /** Sayfa görüntüsünü JPEG/PNG verir; WEBP, HEIC ya da PDF için PNG olan dosyalar JPEG'e çevrilir. Tür uzantıdan değil içerikten anlaşılır. */
    private fun imageBytes(p: PageEntity, jpegOnly: Boolean): Pair<ByteArray, String> {
        val e = ext(p.imagePath)
        if (e == "jpg" || e == "png" && !jpegOnly) return File(p.imagePath).readBytes() to e
        val bmp = BitmapIo.decodeSampled(p.imagePath, 5000)
        val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        bmp.recycle()
        val out = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, 95, out); flat.recycle()
        return out.toByteArray() to "jpg"
    }

    private fun exportPage(i: Int, p: PageEntity, jpegOnly: Boolean): ExportPage {
        val e = if (ext(p.imagePath) == "png" && !jpegOnly) "png" else "jpg"
        return ExportPage(i, p.width, p.height, e, words(p), tr.kitapocr.core.Dehyphenate.apply(p.effectiveText)) { imageBytes(p, jpegOnly).first }
    }

    /** Sayfaları dışa aktarım biçimine çevirir; sayfa sonundaki tireli sözcükler sonraki sayfayla birleştirilir. */
    private fun ex(pages: List<PageEntity>, jpegOnly: Boolean): List<ExportPage> {
        val base = pages.mapIndexed { i, p -> exportPage(i, p, jpegOnly) }
        val body = tr.kitapocr.core.RunningHeaders.strip(base.map { it.text }, pages.map { it.correctedText == null })
        val texts = tr.kitapocr.core.Dehyphenate.joinAcrossPages(body)
        return base.mapIndexed { i, e -> ExportPage(e.index, e.widthPx, e.heightPx, e.imageExt, e.words, texts[i], e.image) }
    }

    /** Fotoğraf içermeyen PDF: her sayfa beyaz zemin üzerinde, OCR kelimeleri özgün konumlarında gerçek (seçilebilir) metin. */
    private fun layoutPdf(out: OutputStream, meta: BookMeta, pages: List<tr.kitapocr.core.ExportPage>, onProgress: (Float) -> Unit) {
        val doc = android.graphics.pdf.PdfDocument()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL)
        }
        val long = 842f
        pages.forEachIndexed { i, p ->
            val aspect = p.heightPx.toFloat() / p.widthPx.coerceAtLeast(1)
            val pw = if (aspect >= 1f) long / aspect else long
            val ph = if (aspect >= 1f) long else long * aspect
            val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(pw.toInt().coerceAtLeast(1), ph.toInt().coerceAtLeast(1), i + 1).create())
            val cv = page.canvas
            // ölçüm büyük puntoda yapılır: küçük puntoda genişlikler yuvarlanır
            paint.textScaleX = 1f; paint.textSize = 100f
            for (t in PageLayoutText.place(p.words, pw, ph) { paint.textScaleX = 1f; paint.textSize = 100f; paint.measureText(it) / 100f }) {
                paint.textSize = t.size; paint.textScaleX = t.scaleX
                cv.drawText(t.text, t.x, t.baseline, paint)
            }
            doc.finishPage(page)
            onProgress((i + 1f) / pages.size)
        }
        try { doc.writeTo(out) } finally { doc.close() }
    }

    /** Kitabın yapısı (iç kapak, künye, içindekiler, önsöz, bölümler) OCR sonucundan bir kez derlenir. */
    private fun compile(meta: BookMeta, pages: List<PageEntity>): CompiledBook = BookCompiler.compile(meta, pages.map { p ->
        val base = p.ocrJson?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<OcrPageResult>(it) }.getOrNull() }?.words.orEmpty()
        SourcePage(base, tr.kitapocr.core.Dehyphenate.apply(p.effectiveText), p.width, p.height, edited = p.correctedText != null || base.isEmpty())
    })

    /** Aynı OCR'dan EPUB ve PDF birlikte: ikisi de aynı sayfa seçimini, düzeltmeleri ve sırayı kullanır. Yeniden OCR yapılmaz. */
    suspend fun writeBoth(book: BookEntity, epub: OutputStream, pdf: OutputStream, onProgress: (Float) -> Unit = {}) {
        write(book, ExportKind.EPUB_TEXT, epub) { onProgress(it * .3f) }
        write(book, ExportKind.PDF_LAYOUT, pdf) { onProgress(.3f + it * .7f) }
    }

    suspend fun write(book: BookEntity, kind: ExportKind, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val all = repo.pageList(book.id)
        val pages = all.filter { it.dupOf == null }.ifEmpty { all }
        require(pages.isNotEmpty()) { "Kitapta sayfa yok" }
        val needsText = kind !in setOf(ExportKind.PDF_IMAGES, ExportKind.ZIP, ExportKind.PDF_SEARCHABLE, ExportKind.EPUB_FXL)
        require(!needsText || pages.any { it.effectiveText.isNotBlank() }) { "Henüz okunmuş metin yok; önce OCR'ı çalıştırın" }
        val meta = BookMeta(book.title, book.author, book.publisher, book.year, book.language,
            identifier = tr.kitapocr.core.Isbn.normalize(book.isbn)?.let { "urn:isbn:$it" } ?: ("urn:uuid:" + java.util.UUID.randomUUID()))
        val coverPage = pages.firstOrNull { it.id == book.coverPageId } ?: pages.first()
        when (kind) {
            ExportKind.EPUB_FXL -> {
                val exs = ex(pages, false)
                val (cb, ce) = imageBytes(coverPage, false)
                EpubWriter.write(out, meta, exs, cb, ce)
            }
            ExportKind.EPUB_TEXT -> EpubWriter.writeText(out, compile(meta, pages))
            ExportKind.PDF_LAYOUT -> layoutPdf(out, meta, ex(pages, false), onProgress)
            ExportKind.PDF_SEARCHABLE -> PdfWriter.write(out, meta, ex(pages, true), withText = true)
            ExportKind.PDF_IMAGES -> PdfWriter.write(out, meta, ex(pages, true), withText = false)
            ExportKind.TXT -> out.write(TextExporters.txt(ex(pages, false)).toByteArray())
            ExportKind.HTML -> out.write(TextExporters.html(meta, ex(pages, false)).toByteArray())
            ExportKind.JSON -> {
                val js = Json { ignoreUnknownKeys = true }
                val jp = pages.mapIndexed { i, p ->
                    val r = p.ocrJson?.let { runCatching { js.decodeFromString<OcrPageResult>(it) }.getOrNull() }
                    JsonPage(i + 1, p.width, p.height, p.engine.orEmpty(), p.language, p.ocrText.orEmpty(), p.correctedText,
                        p.durationMs, r?.words.orEmpty())
                }
                out.write(JsonExporter.encode(JsonBook(book.title, book.author, book.publisher, book.year, book.language, jp)).toByteArray())
            }
            ExportKind.ZIP -> {
                val z = ZipOutputStream(out)
                pages.forEachIndexed { i, p ->
                    z.putNextEntry(ZipEntry("sayfa_%04d.%s".format(i + 1, ext(p.imagePath))))
                    z.write(File(p.imagePath).readBytes()); z.closeEntry(); onProgress((i + 1f) / pages.size)
                }
                z.finish()
            }
        }
        out.flush()
        onProgress(1f)
    }
}
