package tr.kitapocr.export

import tr.kitapocr.tx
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
import tr.kitapocr.core.EditSession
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

enum class ExportKind(private val tr: String, private val en: String, private val es: String, val ext: String, val mime: String) {
    EPUB_TEXT("Yalnız EPUB (metin)", "EPUB only (text)", "Solo EPUB (texto)", "epub", "application/epub+zip"),
    PDF_LAYOUT("Yalnız PDF (sayfa düzeninde metin)", "PDF only (text in page layout)", "Solo PDF (texto con la disposición de la página)", "pdf", "application/pdf"),
    PDF_SEARCHABLE("PDF — fotoğraf + görünmez metin (arşiv)", "PDF — photo + invisible text (archive)", "PDF: foto + texto invisible (archivo)", "pdf", "application/pdf"),
    PDF_IMAGES("PDF — yalnız fotoğraflar", "PDF — photos only", "PDF: solo fotos", "pdf", "application/pdf"),
    EPUB_FXL("EPUB — fotoğraf + metin katmanı (arşiv)", "EPUB — photo + text layer (archive)", "EPUB: foto + capa de texto (archivo)", "epub", "application/epub+zip"),
    TXT("Düz metin (TXT)", "Plain text (TXT)", "Texto sin formato (TXT)", "txt", "text/plain"),
    HTML("HTML", "HTML", "HTML", "html", "text/html"),
    JSON("OCR verisi (JSON)", "OCR data (JSON)", "Datos de OCR (JSON)", "json", "application/json"),
    ZIP("Sayfa görüntüleri (ZIP)", "Page images (ZIP)", "Imágenes de las páginas (ZIP)", "zip", "application/zip");
    val label: String get() = tx(tr, en, es)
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
    private fun ex(pages: List<PageEntity>, jpegOnly: Boolean, lang: String): List<ExportPage> = tr.kitapocr.core.BookLang.with(lang) {
        val base = pages.mapIndexed { i, p -> exportPage(i, p, jpegOnly) }
        val body = tr.kitapocr.core.RunningHeaders.strip(base.map { it.text }, pages.map { it.correctedText == null })
        val texts = tr.kitapocr.core.Dehyphenate.joinAcrossPages(body)
        base.mapIndexed { i, e -> ExportPage(e.index, e.widthPx, e.heightPx, e.imageExt, e.words, texts[i], e.image) }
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
    private fun compile(meta: BookMeta, pages: List<PageEntity>): CompiledBook = tr.kitapocr.core.BookLang.with(meta.language) { BookCompiler.compile(meta, pages.map { p ->
        val base = p.ocrJson?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<OcrPageResult>(it) }.getOrNull() }?.words.orEmpty()
        SourcePage(base, tr.kitapocr.core.Dehyphenate.apply(p.effectiveText), p.width, p.height, edited = p.correctedText != null || base.isEmpty())
    }) }

    /** Düzenleme varsa kitabın bugünkü sayfalarına uydurulmuş hâliyle, yoksa taramadan yeni derlenmiş kitapla açılır. Yoğun iş: arka planda çağrılır. */
    class Opened(val session: EditSession, /** Düzenlenen kitabın sayfa sırasıyla */ val pages: List<PageEntity?>)
    suspend fun openEdit(book: BookEntity): Opened {
        val all = repo.pageList(book.id); val pages = all.filter { it.dupOf == null }.ifEmpty { all }; val js = Json { ignoreUnknownKeys = true }
        val src = pages.map { p -> if (p.effectiveText.isBlank() && p.status != tr.kitapocr.data.PageStatus.DONE.name) null else {
            val base = p.ocrJson?.let { runCatching { js.decodeFromString<OcrPageResult>(it) }.getOrNull() }?.words.orEmpty()
            SourcePage(base, tr.kitapocr.core.BookLang.with(book.language) { tr.kitapocr.core.Dehyphenate.apply(p.effectiveText) }, p.width, p.height, edited = p.correctedText != null || base.isEmpty()) } }
        val s = EditSession.open(meta(book), pages.map { "${it.id}" }, src, pages.map { it.effectiveText }, repo.readEdit(book.id))
        if (s.renewed) repo.writeEdit(book.id, s.edit)
        val by = pages.associateBy { "${it.id}" }; return Opened(s, s.edit.pages.map { by[it.key] })
    }
    private fun meta(book: BookEntity) = BookMeta(book.title, book.author, book.publisher, book.year, book.language,
        identifier = tr.kitapocr.core.Isbn.normalize(book.isbn)?.let { "urn:isbn:$it" } ?: ("urn:uuid:" + java.util.UUID.randomUUID()))

    /** Aynı OCR'dan EPUB ve PDF birlikte: ikisi de aynı sayfa seçimini, düzeltmeleri ve sırayı kullanır. Yeniden OCR yapılmaz. */
    suspend fun writeBoth(book: BookEntity, epub: OutputStream, pdf: OutputStream, onProgress: (Float) -> Unit = {}) {
        write(book, ExportKind.EPUB_TEXT, epub) { onProgress(it * .3f) }
        write(book, ExportKind.PDF_LAYOUT, pdf) { onProgress(.3f + it * .7f) }
    }

    /** Başka uygulamaya vermek için dosyayı paylaşılabilir önbelleğe yazar. */
    suspend fun shareable(book: BookEntity, kind: ExportKind, name: String): File {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }; dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        val f = File(dir, "$name.${kind.ext}"); val tmp = File(dir, "$name.tmp")
        try { tmp.outputStream().buffered().use { write(book, kind, it) }; f.delete(); check(tmp.renameTo(f)) } finally { tmp.delete() }
        return f
    }

    /** Sayfa görüntülerini galeriye ("Resimler/Papyrio Scan") kaydeder; kaydedilen sayı. Android 10 öncesinde galeri izni istememek için null döner. */
    fun saveToGallery(pages: List<PageEntity>, name: String): Int? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        var n = 0; val cr = ctx.contentResolver
        for ((i, p) in pages.withIndex()) {
            val (bytes, e) = imageBytes(p, jpegOnly = false)
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name + (if (pages.size > 1) " ${i + 1}" else "") + "." + e); put(android.provider.MediaStore.Images.Media.MIME_TYPE, if (e == "png") "image/png" else "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Papyrio Scan"); put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val u = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: continue
            try { cr.openOutputStream(u)!!.use { it.write(bytes) }; cr.update(u, android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.IS_PENDING, 0) }, null, null); n++ } catch (t: Throwable) { cr.delete(u, null, null); throw t }
        }
        return n
    }

    /** Tek sayfanın görüntüsü, paylaşmak için. */
    fun shareableImage(p: PageEntity, name: String): File { val (b, e) = imageBytes(p, jpegOnly = false); return File(File(ctx.cacheDir, "exports").apply { mkdirs() }, "$name.$e").apply { writeBytes(b) } }

    suspend fun write(book: BookEntity, kind: ExportKind, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val all = repo.pageList(book.id)
        val pages = all.filter { it.dupOf == null }.ifEmpty { all }
        require(pages.isNotEmpty()) { tx("Kitapta sayfa yok", "The book has no pages", "El libro no tiene páginas") }
        val needsText = kind !in setOf(ExportKind.PDF_IMAGES, ExportKind.ZIP, ExportKind.PDF_SEARCHABLE, ExportKind.EPUB_FXL)
        require(!needsText || pages.any { it.effectiveText.isNotBlank() }) { tx("Henüz okunmuş metin yok; önce OCR'ı çalıştırın", "No text has been read yet; read the pages first", "Todavía no se ha leído ningún texto; lee primero las páginas") }
        val meta = meta(book)
        // kullanıcı kitabı düzenlediyse metin oradan alınır
        val edited = if (repo.hasEdit(book.id) && kind in setOf(ExportKind.EPUB_TEXT, ExportKind.PDF_LAYOUT, ExportKind.TXT, ExportKind.HTML)) openEdit(book).session else null
        val coverPage = pages.firstOrNull { it.id == book.coverPageId } ?: pages.first()
        when (kind) {
            ExportKind.EPUB_FXL -> {
                val exs = ex(pages, false, book.language)
                val (cb, ce) = imageBytes(coverPage, false)
                EpubWriter.write(out, meta, exs, cb, ce)
            }
            ExportKind.EPUB_TEXT -> EpubWriter.writeText(out, edited?.edit?.compiled(meta) ?: compile(meta, pages))
            ExportKind.PDF_LAYOUT -> layoutPdf(out, meta, ex(pages, false, book.language).let { l -> if (edited == null) l else l.mapIndexed { i, e -> ExportPage(e.index, e.widthPx, e.heightPx, e.imageExt, edited.words("${pages[i].id}", e.words), e.text, e.image) } }, onProgress)
            ExportKind.PDF_SEARCHABLE -> PdfWriter.write(out, meta, ex(pages, true, book.language), withText = true)
            ExportKind.PDF_IMAGES -> PdfWriter.write(out, meta, ex(pages, true, book.language), withText = false)
            ExportKind.TXT -> out.write((edited?.edit?.plain() ?: TextExporters.txt(ex(pages, false, book.language))).toByteArray())
            ExportKind.HTML -> out.write((edited?.edit?.html(meta) ?: TextExporters.html(meta, ex(pages, false, book.language))).toByteArray())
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
                    z.putNextEntry(ZipEntry(tx("sayfa_%04d.%s", "page_%04d.%s", "pagina_%04d.%s").format(i + 1, ext(p.imagePath))))
                    z.write(File(p.imagePath).readBytes()); z.closeEntry(); onProgress((i + 1f) / pages.size)
                }
                z.finish()
            }
        }
        out.flush()
        onProgress(1f)
    }
}
