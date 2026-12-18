package tr.kitapocr.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.serialization.json.Json
import tr.kitapocr.core.BookMeta
import tr.kitapocr.core.EpubWriter
import tr.kitapocr.core.ExportPage
import tr.kitapocr.core.JsonBook
import tr.kitapocr.core.JsonExporter
import tr.kitapocr.core.JsonPage
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.PdfWriter
import tr.kitapocr.core.TextExporters
import tr.kitapocr.core.WordAligner
import tr.kitapocr.core.WordBox
import tr.kitapocr.data.BookEntity
import tr.kitapocr.data.PageEntity
import tr.kitapocr.data.Repository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportKind(val label: String, val ext: String, val mime: String) {
    EPUB_FXL("EPUB 3 Sabit Düzen (görüntü + metin katmanı)", "epub", "application/epub+zip"),
    EPUB_TEXT("EPUB 3 Yalnızca metin (sabit düzen desteklemeyen okuyucular)", "epub", "application/epub+zip"),
    PDF_SEARCHABLE("Aranabilir PDF (görünmez metin katmanlı)", "pdf", "application/pdf"),
    PDF_IMAGES("Orijinal görüntülerden PDF", "pdf", "application/pdf"),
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

    private fun ext(path: String) = path.substringAfterLast('.', "jpg").lowercase()

    /** Sayfa görüntüsünü (JPEG/PNG olarak) verir; JPEG/PNG olmayan (WEBP) ya da PDF için PNG olan dosyalar JPEG'e çevrilir. */
    private fun imageBytes(p: PageEntity, jpegOnly: Boolean): Pair<ByteArray, String> {
        val e = ext(p.imagePath)
        val f = File(p.imagePath)
        if (e == "jpg" || e == "jpeg") return f.readBytes() to "jpg"
        if (e == "png" && !jpegOnly) return f.readBytes() to "png"
        val bmp = BitmapFactory.decodeFile(p.imagePath) ?: error("Görüntü okunamadı")
        val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        bmp.recycle()
        val out = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, 95, out); flat.recycle()
        return out.toByteArray() to "jpg"
    }

    private fun exportPage(i: Int, p: PageEntity, jpegOnly: Boolean): ExportPage {
        val e = if (ext(p.imagePath) == "png" && !jpegOnly) "png" else "jpg"
        return ExportPage(i, p.width, p.height, e, words(p), p.effectiveText) { imageBytes(p, jpegOnly).first }
    }

    suspend fun write(book: BookEntity, kind: ExportKind, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val pages = repo.pageList(book.id)
        require(pages.isNotEmpty()) { "Kitapta sayfa yok" }
        val meta = BookMeta(book.title, book.author, book.publisher, book.year, book.language)
        val coverPage = pages.firstOrNull { it.id == book.coverPageId } ?: pages.first()
        when (kind) {
            ExportKind.EPUB_FXL -> {
                val ex = pages.mapIndexed { i, p -> exportPage(i, p, false) }
                val (cb, ce) = imageBytes(coverPage, false)
                EpubWriter.write(out, meta, ex, cb, ce)
            }
            ExportKind.EPUB_TEXT -> EpubWriter.writeReflowable(out, meta, pages.mapIndexed { i, p -> exportPage(i, p, false) })
            ExportKind.PDF_SEARCHABLE -> PdfWriter.write(out, meta, pages.mapIndexed { i, p -> exportPage(i, p, true) }, withText = true)
            ExportKind.PDF_IMAGES -> PdfWriter.write(out, meta, pages.mapIndexed { i, p -> exportPage(i, p, true) }, withText = false)
            ExportKind.TXT -> out.write(TextExporters.txt(pages.mapIndexed { i, p -> exportPage(i, p, false) }).toByteArray())
            ExportKind.HTML -> out.write(TextExporters.html(meta, pages.mapIndexed { i, p -> exportPage(i, p, false) }).toByteArray())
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
