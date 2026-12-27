package tr.kitapocr.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import tr.kitapocr.core.DupLinks
import tr.kitapocr.core.ImageSniff
import tr.kitapocr.ocr.BitmapIo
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
    suspend fun pageLites(bookId: Long) = db.pages().liteByBook(bookId)

    /**
     * Sayfayı GÜNCEL hâli üzerinden değiştirir. Eldeki eski kopyayı yazmak, OCR sürerken yapılan düzeltme, taşıma ya da
     * "tekrar değil" kararını eziyordu.
     */
    suspend fun mutatePage(id: Long, f: (PageEntity) -> PageEntity): PageEntity? = db.withTransaction {
        db.pages().get(id)?.let { cur -> f(cur).copy(id = cur.id, updatedAt = System.currentTimeMillis()).also { db.pages().update(it) } }
    }

    /** Elle düzeltme; OCR metniyle aynıysa ayrı kopya tutulmaz. */
    suspend fun setCorrected(id: Long, text: String?) = mutatePage(id) { p -> p.copy(correctedText = text?.takeIf { it != p.ocrText }) }

    /** "Tekrar değil, dahil et": kalıcı karar. */
    suspend fun keepPage(id: Long) = mutatePage(id) { it.copy(dupOf = null, dupKeep = true) }

    /** Sayfanın (ve ona bağlı sayfaların) tekrar işaretini metinlerden yeniden hesaplar. */
    suspend fun refreshDuplicates(id: Long) = db.withTransaction {
        val bookId = db.pages().get(id)?.bookId ?: return@withTransaction
        suspend fun all() = db.pages().textsByBook(bookId).map { DupLinks.Page(it.id, it.position, it.dupOf, it.dupKeep, it.status == PageStatus.DONE.name, it.text) }
        suspend fun check(pid: Long) {
            val list = all(); val t = list.firstOrNull { it.id == pid } ?: return
            val d = DupLinks.find(t, list); if (d != t.dupOf) db.pages().setDupOf(pid, d)
        }
        check(id)
        all().filter { it.dupOf == id }.sortedBy { it.position }.forEach { check(it.id) }
    }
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
        db.withTransaction {
            val ids = db.pages().liteByBook(bookId).map { it.id }.filter { it != id }
            (listOf(id) + ids).forEachIndexed { k, pid -> db.pages().setPosition(pid, k) }
            db.books().get(bookId)?.let { db.books().update(it.copy(coverPageId = id, updatedAt = System.currentTimeMillis())) }
        }
        id
    }

    suspend fun deleteBook(b: BookEntity) = withContext(Dispatchers.IO) {
        db.pages().deleteByBook(b.id)
        db.books().delete(b)
        bookDir(b.id).deleteRecursively()
    }

    /** Sayfayı siler; tekrarı varsa ilk tekrar asıl sayfa olur ve dışa aktarılır. */
    suspend fun deletePage(id: Long) = withContext(Dispatchers.IO) {
        val p = db.withTransaction {
            val p = db.pages().get(id) ?: return@withTransaction null
            val rest = db.pages().textsByBook(p.bookId).filter { it.id != id }
                .map { DupLinks.Page(it.id, it.position, it.dupOf, it.dupKeep, it.status == PageStatus.DONE.name, it.text) }
            DupLinks.afterDelete(id, rest).forEach { (pid, d) -> db.pages().setDupOf(pid, d) }
            db.pages().delete(p)
            db.pages().liteByBook(p.bookId).forEachIndexed { i, q -> if (q.position != i) db.pages().setPosition(q.id, i) }
            db.books().get(p.bookId)?.let { if (it.coverPageId == id) db.books().update(it.copy(coverPageId = null)) }
            p
        } ?: return@withContext
        setOf(p.originalPath, p.imagePath, p.processedPath).filterNotNull().forEach { File(it).delete() }
    }

    /** Yeniden taranan sayfa: [newId] eski sayfanın yerine geçer, eski sayfa silinir. */
    suspend fun replacePage(oldId: Long, newId: Long) {
        db.withTransaction {
            val old = db.pages().get(oldId) ?: return@withTransaction
            val order = db.pages().liteByBook(old.bookId).map { it.id }.filter { it != newId }.toMutableList()
            order.add(order.indexOf(oldId), newId)
            order.forEachIndexed { i, pid -> db.pages().setPosition(pid, i) }
            if (old.dupKeep) db.pages().get(newId)?.let { db.pages().update(it.copy(dupKeep = true)) }
        }
        deletePage(oldId)
    }

    suspend fun movePage(id: Long, delta: Int) = db.withTransaction {
        val bookId = db.pages().get(id)?.bookId ?: return@withTransaction
        val ids = db.pages().liteByBook(bookId).map { it.id }.toMutableList()
        val i = ids.indexOf(id); val j = i + delta
        if (i < 0 || j !in ids.indices) return@withTransaction
        ids.removeAt(i); ids.add(j, id)
        ids.forEachIndexed { k, pid -> db.pages().setPosition(pid, k) }
    }

    /** Görüntü dosyasını (JPG/PNG/WEBP) bayt bayt kopyalayarak içe aktarır. */
    suspend fun importImage(bookId: Long, uri: Uri): Long? = withContext(Dispatchers.IO) {
        val pos = db.pages().maxPosition(bookId) + 1
        val tmp = File(origDir(bookId), "aktarim_${System.nanoTime()}.part")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } } ?: return@withContext null
            val dest = File(origDir(bookId), "%05d_${System.nanoTime()}.${ImageSniff.ext(tmp) ?: "jpg"}".format(pos))
            if (!tmp.renameTo(dest)) return@withContext null
            registerImage(bookId, dest, pos)
        } finally { tmp.delete() }
    }

    private fun exifDegrees(path: String) = runCatching {
        when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90; ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0
        }
    }.getOrDefault(0)

    /** Okunamayan (bozuk/desteklenmeyen) görüntüde dosyayı siler ve null döner. */
    private suspend fun registerImage(bookId: Long, orig: File, pos: Int): Long? {
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(orig.path, opt)
        if (opt.outWidth <= 0 || opt.outHeight <= 0) { orig.delete(); return null }
        val exifDeg = exifDegrees(orig.path)
        val id = db.pages().insert(PageEntity(bookId = bookId, position = pos, originalPath = orig.path, imagePath = orig.path, width = opt.outWidth, height = opt.outHeight))
        if (exifDeg != 0) applyRotation(id, exifDeg, manual = false)
        touchBook(bookId)
        return id
    }

    /** PDF sayfalarını ~200 dpi'da görüntüye çevirip her birini ayrı sayfa olarak ekler. Taranmış ve metinli PDF'ler aynı şekilde işlenir. */
    suspend fun importPdf(bookId: Long, uri: Uri, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int = withContext(Dispatchers.IO) {
        // Yerel dosya doğrudan açılır; yalnızca konumlanamayan (bulut) kaynaklar geçici dosyaya kopyalanır
        val direct = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()?.let { fd ->
            runCatching { PdfRenderer(fd).close(); ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrElse { runCatching { fd.close() }; null }
        }
        if (direct != null) return@withContext renderPdf(bookId, direct, onProgress)
        val tmp = CacheGuard.of(ctx).acquire(File(ctx.cacheDir, "import_${System.nanoTime()}.pdf"))
        try {
            ctx.contentResolver.openInputStream(uri)?.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } } ?: return@withContext 0
            renderPdf(bookId, ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY), onProgress)
        } finally { CacheGuard.done(ctx, tmp) }
    }

    private suspend fun renderPdf(bookId: Long, fd: ParcelFileDescriptor, onProgress: (Int, Int) -> Unit): Int {
        var count = 0
        fd.use { pfd ->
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
                        if (registerImage(bookId, f, pos) != null) count++
                    }
                    onProgress(i + 1, r.pageCount)
                }
            }
        }
        return count
    }

    private suspend fun touchBook(bookId: Long) { db.books().get(bookId)?.let { db.books().update(it.copy(updatedAt = System.currentTimeMillis())) } }

    /**
     * Döndürme (saat yönü pozitif): orijinal dosya korunur; döndürülmüş görüntü ayrı bir türev dosyaya yazılır.
     * [manual]: kullanıcı döndürdüyse otomatik yön denetimi bir daha karışmaz.
     */
    suspend fun rotatePage(id: Long, delta: Int, manual: Boolean = true) = withContext(Dispatchers.IO) { applyRotation(id, delta, manual) }

    private suspend fun applyRotation(id: Long, deg: Int, manual: Boolean) {
        val p = db.pages().get(id) ?: return
        val total = ((p.rotation + deg) % 360 + 360) % 360
        val path: String; val w: Int; val h: Int
        if (total == 0 && exifDegrees(p.originalPath) == 0) {
            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(p.originalPath, opt)
            path = p.originalPath; w = opt.outWidth; h = opt.outHeight
        } else {
            // çok büyük fotoğraf (50–108 MP) belleği taşırmasın
            val src = BitmapIo.decodeSampled(p.originalPath, 5000)
            val rot = if (total == 0) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(total.toFloat()) }, true)
            if (rot !== src) src.recycle()
            val out = File(derivedDir(p.bookId), "rot_${p.id}_${total}_${System.nanoTime()}.jpg")
            FileOutputStream(out).use { rot.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            path = out.path; w = rot.width; h = rot.height; rot.recycle()
        }
        val old = p.imagePath
        mutatePage(id) { it.copy(rotation = total, imagePath = path, width = w, height = h, orientFixed = it.orientFixed || manual,
            status = PageStatus.PENDING.name, error = null, ocrJson = null, ocrText = null, wordCount = 0) }
        if (old != p.originalPath && old != path) File(old).delete()
    }

    suspend fun requeuePage(id: Long) = mutatePage(id) { it.copy(status = PageStatus.PENDING.name, error = null) }
    suspend fun requeueAll(bookId: Long) = db.pages().requeueAll(bookId)

    fun derivedFile(bookId: Long, name: String) = File(derivedDir(bookId), name)
}
