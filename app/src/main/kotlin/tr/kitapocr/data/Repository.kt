package tr.kitapocr.data

import tr.kitapocr.tx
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
import tr.kitapocr.core.ext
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
    suspend fun updateBook(b: BookEntity) = db.books().update(withLanguage(b).copy(updatedAt = System.currentTimeMillis()))

    /** Otomatik dilde: okunmuş sayfaların çoğunluğu; hiç sayfa yoksa ISBN'in yayın grubu; o da yoksa eldeki dil. */
    private suspend fun withLanguage(b: BookEntity): BookEntity {
        if (!b.langAuto) return b
        val pages = db.pages().languages(b.id).filter { it.words > 0 }.map { it.language to it.words }
        return b.copy(language = if (pages.isEmpty()) tr.kitapocr.core.Isbn.language(b.isbn) ?: b.language else tr.kitapocr.core.BookLang.majority(b.language, pages))
    }
    /** Sayfa okunduktan sonra çağrılır. Güncel satır üzerinden yazar; o sırada yapılan künye değişikliğini ezmez. */
    suspend fun refreshLanguage(bookId: Long) = db.withTransaction { db.books().get(bookId)?.let { b -> val n = withLanguage(b); if (n.language != b.language) db.books().update(n) } }
    suspend fun nextPending(bookId: Long) = db.pages().nextPending(bookId)
    suspend fun pendingCount(bookId: Long) = db.pages().pendingCount(bookId)
    suspend fun booksWithPending() = db.pages().booksWithPending()
    suspend fun resetRunning() = db.pages().resetRunning()
    suspend fun requeueNotDone(bookId: Long) = db.pages().requeueNotDone(bookId)

    private fun bookDir(id: Long) = File(ctx.filesDir, "books/$id").also { it.mkdirs() }
    /** Kullanıcının düzenlediği kitap; sayfalardan ayrı durur. */
    private fun editFile(id: Long) = File(bookDir(id), "duzenleme.json")
    fun hasEdit(id: Long) = editFile(id).exists()
    fun readEdit(id: Long): tr.kitapocr.core.EditBook? = editFile(id).takeIf { it.exists() }?.let { f -> tr.kitapocr.core.EditBook.decode(f.readText()) ?: null.also { f.renameTo(File(f.path + ".okunamadi")) } }
    @Synchronized fun writeEdit(id: Long, e: tr.kitapocr.core.EditBook?) { val f = editFile(id); if (e == null) f.delete() else { val t = File(f.path + ".tmp"); t.writeText(e.encode()); check(t.renameTo(f)) } }
    private fun origDir(id: Long) = File(bookDir(id), "orig").also { it.mkdirs() }
    private fun derivedDir(id: Long) = File(bookDir(id), "derived").also { it.mkdirs() }

    suspend fun createBook(title: String, author: String, publisher: String, year: String, lang: String, isbn: String = "", langAuto: Boolean = true, doc: Boolean = false): Long =
        db.books().insert(BookEntity(title = title.ifBlank { tx("Adsız kitap", "Untitled book", "Libro sin título") }, author = author, publisher = publisher, year = year, language = if (langAuto) tr.kitapocr.core.Isbn.language(isbn) ?: lang else lang, langAuto = langAuto, isbn = isbn, doc = doc))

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
            p.pairId?.let { o -> db.pages().get(o)?.let { q -> if (q.pairId == p.id) db.pages().update(q.copy(pairId = null)) } }
            db.pages().liteByBook(p.bookId).forEachIndexed { i, q -> if (q.position != i) db.pages().setPosition(q.id, i) }
            db.books().get(p.bookId)?.let { if (it.coverPageId == id) db.books().update(it.copy(coverPageId = null)) }
            p
        } ?: return@withContext
        // çift sayfanın öteki yarısı aynı özgün fotoğrafı kullanıyor olabilir
        val shared = db.pages().countByOriginal(p.originalPath) > 0
        setOf(p.originalPath, p.imagePath, p.basePath, p.processedPath).filterNotNull().filter { !shared || it != p.originalPath }.forEach { File(it).delete() }
    }

    /** Seçilen sayfaları sırayla siler; tekrar ve çift sayfa bağları her adımda düzelir. */
    suspend fun deletePages(ids: Collection<Long>) { for (id in ids) deletePage(id) }

    /** Yeniden taranan sayfa: [newId] eski sayfanın yerine geçer, eski sayfa silinir. */
    suspend fun replacePage(oldId: Long, newId: Long) {
        // çift sayfa yeniden taranınca iki yarı birden değişir
        db.pages().get(oldId)?.pairId?.let { deletePage(it) }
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
        val base = p.basePath ?: p.originalPath
        val path: String; val w: Int; val h: Int
        if (total == 0 && (p.basePath != null || exifDegrees(p.originalPath) == 0)) {
            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(base, opt)
            path = base; w = opt.outWidth; h = opt.outHeight
        } else {
            // çok büyük fotoğraf (50–108 MP) belleği taşırmasın
            val src = BitmapIo.decodeSampled(base, 5000)
            val rot = if (total == 0) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(total.toFloat()) }, true)
            if (rot !== src) src.recycle()
            val out = File(derivedDir(p.bookId), "rot_${p.id}_${total}_${System.nanoTime()}.jpg")
            FileOutputStream(out).use { rot.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            path = out.path; w = rot.width; h = rot.height; rot.recycle()
        }
        val old = p.imagePath
        mutatePage(id) { it.copy(rotation = total, imagePath = path, width = w, height = h, orientFixed = it.orientFixed || manual,
            crop = tr.kitapocr.core.Quad.decode(it.crop)?.rotated(deg / 90)?.encode() ?: it.crop,
            status = PageStatus.PENDING.name, error = null, ocrJson = null, ocrText = null, wordCount = 0) }
        if (old != p.originalPath && old != p.basePath && old != path) File(old).delete()
    }

    /** Sayfanın düzleştirme/parmak silme öncesi görüntüsü (döndürülmüş), bellekte. */
    suspend fun sourceBitmap(p: PageEntity, maxSide: Int): Bitmap = withContext(Dispatchers.IO) {
        val src = BitmapIo.decodeSampled(p.basePath ?: p.originalPath, maxSide)
        if (p.rotation == 0) return@withContext src
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(p.rotation.toFloat()) }, true).also { if (it !== src) src.recycle() }
    }

    private fun saveJpeg(bookId: Long, name: String, bmp: Bitmap): File =
        File(derivedDir(bookId), "${name}_${System.nanoTime()}.jpg").also { f -> FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) } }

    /** Temizlenmiş türev görüntü ([bmp] null ise temizlenecek bir şey yoktu: döndürülmüş kaynak kullanılır). */
    suspend fun setCleaned(id: Long, bmp: Bitmap?, note: String?): PageEntity? = withContext(Dispatchers.IO) {
        val p = db.pages().get(id) ?: return@withContext null
        if (bmp == null) {
            if (File(p.imagePath).name.startsWith("flat_")) applyRotation(id, 0, manual = false)
            return@withContext mutatePage(id) { it.copy(note = note) }
        }
        val f = saveJpeg(p.bookId, "flat_$id", bmp)
        val r = mutatePage(id) { cur ->
            // bu arada döndürüldüyse eski yönde hazırlanan görüntü yazılmaz
            if (cur.rotation != p.rotation || cur.basePath != p.basePath) cur else cur.copy(imagePath = f.path, width = bmp.width, height = bmp.height, note = note)
        }
        if (r?.imagePath != f.path) f.delete()
        else if (p.imagePath != p.originalPath && p.imagePath != p.basePath) File(p.imagePath).delete()
        r
    }

    /** Çift sayfayı ikiye böler: [id] sol sayfa olur, sağ sayfa hemen arkasına OCR bekleyen yeni sayfa olarak girer. */
    suspend fun splitPage(id: Long, left: Bitmap, right: Bitmap): Long? = withContext(Dispatchers.IO) {
        val p0 = db.pages().get(id) ?: return@withContext null
        val lf = saveJpeg(p0.bookId, "sol_$id", left); val rf = saveJpeg(p0.bookId, "sag_$id", right)
        val nid = db.withTransaction {
            val p = db.pages().get(id)?.takeIf { it.basePath == null && it.rotation == p0.rotation } ?: return@withTransaction null
            val order = db.pages().liteByBook(p.bookId).map { it.id }.toMutableList()
            val now = System.currentTimeMillis()
            val n = db.pages().insert(PageEntity(bookId = p.bookId, position = p.position + 1, originalPath = p.originalPath, imagePath = rf.path, basePath = rf.path,
                width = right.width, height = right.height, pairId = id, splitRotation = p.rotation, spreadMode = p.spreadMode, orientFixed = true, dupKeep = p.dupKeep))
            db.pages().update(p.copy(imagePath = lf.path, basePath = lf.path, width = left.width, height = left.height, pairId = n, splitRotation = p.rotation, rotation = 0, orientFixed = true, updatedAt = now))
            order.add(order.indexOf(id) + 1, n)
            order.forEachIndexed { i, q -> db.pages().setPosition(q, i) }
            n
        }
        if (nid == null) { lf.delete(); rf.delete() } else if (p0.imagePath != p0.originalPath) File(p0.imagePath).delete()
        nid
    }

    /** "Çift sayfa değil": iki yarıyı tek sayfaya geri birleştirir; bir daha ayrılmaz. */
    suspend fun mergeSpread(id: Long) = withContext(Dispatchers.IO) {
        val p = db.pages().get(id) ?: return@withContext
        if (p.basePath == null) { mutatePage(id) { it.copy(spreadMode = 1) }; return@withContext }
        val other = p.pairId?.let { db.pages().get(it) }
        val keep = if (other != null && other.position < p.position) other else p
        if (other != null) deletePage(if (keep.id == p.id) other.id else p.id)
        val files = listOfNotNull(keep.basePath, keep.imagePath).toSet()
        mutatePage(keep.id) { it.copy(basePath = null, pairId = null, imagePath = it.originalPath, rotation = it.splitRotation, spreadMode = 1, note = null) }
        applyRotation(keep.id, 0, manual = false)
        files.filter { it != keep.originalPath }.forEach { File(it).delete() }
    }

    /** Otomatik algılanmayan çift sayfayı kullanıcı isteğiyle ayırmak üzere sıraya alır. */
    suspend fun forceSpread(id: Long) = mutatePage(id) { it.copy(spreadMode = 2, status = PageStatus.PENDING.name, error = null) }
    suspend fun setCleanOff(id: Long, off: Boolean) = mutatePage(id) { it.copy(cleanOff = off, status = PageStatus.PENDING.name, error = null) }

    /** Elle ayarlanan köşeler; null kendiliğinden bul, "-" kırpma. */
    suspend fun setCrop(id: Long, crop: String?) = mutatePage(id) { it.copy(crop = crop, status = PageStatus.PENDING.name, error = null) }

    suspend fun requeuePage(id: Long) = mutatePage(id) { it.copy(status = PageStatus.PENDING.name, error = null) }
    suspend fun requeueAll(bookId: Long) = db.pages().requeueAll(bookId)

    fun derivedFile(bookId: Long, name: String) = File(derivedDir(bookId), name)
}
