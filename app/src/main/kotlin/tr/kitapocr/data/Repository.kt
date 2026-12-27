package tr.kitapocr.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Kitap/sayfa veritabanı + dosya depolama. Orijinal dosyalar kopyalanır ve bir daha değiştirilmez. */
class Repository(private val ctx: Context, private val db: AppDatabase) {
    val books: Flow<List<BookEntity>> get() = db.books().observeAll()
    val stats: Flow<List<BookStats>> get() = db.pages().observeStats()
    fun book(id: Long) = db.books().observe(id)
    fun pages(bookId: Long) = db.pages().observeByBook(bookId)
    fun page(id: Long) = db.pages().observe(id)
    fun recent(n: Int = 8) = db.pages().observeRecent(n)
    suspend fun getBook(id: Long) = db.books().get(id)
    suspend fun getPage(id: Long) = db.pages().get(id)
    suspend fun pageList(bookId: Long) = db.pages().listByBook(bookId)
    suspend fun updatePage(p: PageEntity) = db.pages().update(p.copy(updatedAt = System.currentTimeMillis()))
    suspend fun updateBook(b: BookEntity) = db.books().update(b.copy(updatedAt = System.currentTimeMillis()))
    suspend fun nextPending(bookId: Long) = db.pages().nextPending(bookId)
    suspend fun pendingCount(bookId: Long) = db.pages().pendingCount(bookId)
    suspend fun booksWithPending() = db.pages().booksWithPending()
    suspend fun resetRunning() = db.pages().resetRunning()
    suspend fun requeueNotDone(bookId: Long) = db.pages().requeueNotDone(bookId)

    private fun bookDir(id: Long) = File(ctx.filesDir, "books/$id").also { it.mkdirs() }
    private fun origDir(id: Long) = File(bookDir(id), "orig").also { it.mkdirs() }
    private fun derivedDir(id: Long) = File(bookDir(id), "derived").also { it.mkdirs() }

    suspend fun createBook(title: String, author: String, publisher: String, year: String, lang: String, isbn: String = ""): Long =
        db.books().insert(BookEntity(title = title.ifBlank { "Adsız kitap" }, author = author, publisher = publisher, year = year, language = lang, isbn = isbn))

    /** Kapak fotoğrafını sayfa olarak içe aktarır, kitabın ilk sayfası yapar ve kapak olarak işaretler. */
    suspend fun importCover(bookId: Long, uri: Uri): Long? = withContext(Dispatchers.IO) {
        val id = importImage(bookId, uri) ?: return@withContext null
        val list = db.pages().listByBook(bookId)
        val item = list.firstOrNull { it.id == id } ?: return@withContext id
        val reordered = listOf(item) + list.filter { it.id != id }
        db.pages().updateAll(reordered.mapIndexed { k, q -> q.copy(position = k) })
        db.books().get(bookId)?.let { db.books().update(it.copy(coverPageId = id, updatedAt = System.currentTimeMillis())) }
        id
    }

    suspend fun deleteBook(b: BookEntity) = withContext(Dispatchers.IO) {
        db.pages().deleteByBook(b.id)
        db.books().delete(b)
        bookDir(b.id).deleteRecursively()
    }

    suspend fun deletePage(p: PageEntity) = withContext(Dispatchers.IO) {
        db.pages().delete(p)
        File(p.originalPath).delete()
        if (p.imagePath != p.originalPath) File(p.imagePath).delete()
        p.processedPath?.let { File(it).delete() }
        renumber(p.bookId)
    }

    private suspend fun renumber(bookId: Long) {
        val list = db.pages().listByBook(bookId)
        db.pages().updateAll(list.mapIndexed { i, p -> if (p.position == i) p else p.copy(position = i) })
    }

    suspend fun movePage(p: PageEntity, delta: Int) = withContext(Dispatchers.IO) {
        val list = db.pages().listByBook(p.bookId).toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        val j = i + delta
        if (i < 0 || j < 0 || j >= list.size) return@withContext
        val item = list.removeAt(i); list.add(j, item)
        db.pages().updateAll(list.mapIndexed { k, q -> q.copy(position = k) })
    }

    /** Görüntü dosyasını (JPG/PNG/WEBP) bayt bayt kopyalayarak içe aktarır. */
    suspend fun importImage(bookId: Long, uri: Uri): Long? = withContext(Dispatchers.IO) {
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val ext = when {
            mime.contains("png") -> "png"; mime.contains("webp") -> "webp"; else -> "jpg"
        }
        val pos = db.pages().maxPosition(bookId) + 1
        val dest = File(origDir(bookId), "%05d_${System.nanoTime()}.$ext".format(pos))
        ctx.contentResolver.openInputStream(uri)?.use { i -> FileOutputStream(dest).use { o -> i.copyTo(o) } } ?: return@withContext null
        registerImage(bookId, dest, pos)
    }

    private suspend fun registerImage(bookId: Long, orig: File, pos: Int): Long {
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(orig.path, opt)
        val exifDeg = runCatching {
            when (ExifInterface(orig.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90; ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0
            }
        }.getOrDefault(0)
        val (w, h) = if (exifDeg % 180 == 90) opt.outHeight to opt.outWidth else opt.outWidth to opt.outHeight
        val page = PageEntity(bookId = bookId, position = pos, originalPath = orig.path, imagePath = orig.path, width = w, height = h, rotation = 0)
        val id = db.pages().insert(page)
        if (exifDeg != 0) applyRotation(db.pages().get(id)!!, exifDeg, absolute = true)
        touchBook(bookId)
        return id
    }

    /** PDF sayfalarını ~200 dpi'da görüntüye çevirip her birini ayrı sayfa olarak ekler. Taranmış ve metinli PDF'ler aynı şekilde işlenir. */
    suspend fun importPdf(bookId: Long, uri: Uri, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int = withContext(Dispatchers.IO) {
        val tmp = File(ctx.cacheDir, "import_${System.nanoTime()}.pdf")
        ctx.contentResolver.openInputStream(uri)?.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } } ?: return@withContext 0
        var count = 0
        ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { pg ->
                        val scale = 200f / 72f
                        var w = (pg.width * scale).toInt(); var h = (pg.height * scale).toInt()
                        val mx = maxOf(w, h)
                        if (mx > 3600) { val k = 3600f / mx; w = (w * k).toInt(); h = (h * k).toInt() }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pos = db.pages().maxPosition(bookId) + 1
                        val f = File(origDir(bookId), "%05d_pdf_${System.nanoTime()}.jpg".format(pos))
                        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                        bmp.recycle()
                        registerImage(bookId, f, pos)
                        count++
                    }
                    onProgress(i + 1, r.pageCount)
                }
            }
        }
        tmp.delete()
        count
    }

    private suspend fun touchBook(bookId: Long) { db.books().get(bookId)?.let { db.books().update(it.copy(updatedAt = System.currentTimeMillis())) } }

    /** Döndürme: orijinal dosya korunur; döndürülmüş görüntü ayrı bir türev dosyaya yazılır. */
    suspend fun rotatePage(p: PageEntity, delta: Int) = withContext(Dispatchers.IO) { applyRotation(p, delta, absolute = false) }

    private suspend fun applyRotation(p: PageEntity, deg: Int, absolute: Boolean) {
        val total = if (absolute) ((deg % 360) + 360) % 360 else ((p.rotation + deg) % 360 + 360) % 360
        if (p.imagePath != p.originalPath) File(p.imagePath).delete()
        if (total == 0) {
            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(p.originalPath, opt)
            db.pages().update(p.copy(rotation = 0, imagePath = p.originalPath, width = opt.outWidth, height = opt.outHeight,
                status = PageStatus.PENDING.name, ocrJson = null, ocrText = null, wordCount = 0, updatedAt = System.currentTimeMillis()))
            return
        }
        val src = BitmapFactory.decodeFile(p.originalPath) ?: return
        val m = Matrix().apply { postRotate(total.toFloat()) }
        val rot = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        src.recycle()
        val out = File(derivedDir(p.bookId), "rot_${p.id}_$total.jpg")
        FileOutputStream(out).use { rot.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val w = rot.width; val h = rot.height; rot.recycle()
        db.pages().update(p.copy(rotation = total, imagePath = out.path, width = w, height = h,
            status = PageStatus.PENDING.name, ocrJson = null, ocrText = null, wordCount = 0, updatedAt = System.currentTimeMillis()))
    }

    suspend fun requeuePage(p: PageEntity) = updatePage(p.copy(status = PageStatus.PENDING.name, error = null))

    fun derivedFile(bookId: Long, name: String) = File(derivedDir(bookId), name)
}
