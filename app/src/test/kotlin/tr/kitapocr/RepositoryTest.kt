package tr.kitapocr

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tr.kitapocr.core.EpubWriter
import tr.kitapocr.data.AppDatabase
import tr.kitapocr.data.CacheGuard
import tr.kitapocr.data.PageEntity
import tr.kitapocr.data.PageStatus
import tr.kitapocr.data.Repository
import tr.kitapocr.data.gaps
import tr.kitapocr.export.ExportKind
import tr.kitapocr.export.Exporter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Kalıcı kararlar ve dosya işlemleri; gerçek Room/SQLite üzerinde. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepositoryTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private var book = 0L
    private val text = "Bu sayfada anlatılan olaylar İstanbul tarihinin önemli dönemlerinden birine aittir ve kentin sokaklarında yaşayan insanların gündelik hayatını, ticaret ilişkilerini, mahalle dayanışmasını, bayram geleneklerini, deniz ulaşımını, çarşıların düzenini ayrıntılı biçimde ortaya koyan belgelere dayanmaktadır; araştırmacı bunları karşılaştırarak yorumlamıştır."

    @Before fun open() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        repo = Repository(ctx, db); book = repo.createBook("Deneme", "", "", "", "tr")
    }
    @After fun close() = db.close()

    private suspend fun add(t: String): Long {
        val list = repo.pageLites(book); val f = File(ctx.filesDir, "x${System.nanoTime()}.jpg").apply { writeBytes(ByteArray(10)) }
        val id = db.pages().insert(PageEntity(bookId = book, position = list.size, originalPath = f.path, imagePath = f.path, width = 10, height = 14))
        ocr(id, t); return id
    }
    /** OcrRunner'ın sonuç yazma adımının aynısı. */
    private suspend fun ocr(id: Long, t: String) { repo.mutatePage(id) { it.copy(status = PageStatus.DONE.name, ocrText = t) }; repo.refreshDuplicates(id) }
    private suspend fun export(k: ExportKind) = ByteArrayOutputStream().also { Exporter(ctx, repo).write(repo.getBook(book)!!, k, it) }.toByteArray()

    @Test fun keepDecisionSurvivesOcrAndCorrection() = runBlocking<Unit> {
        val a = add(text); val b = add(text); assertEquals(a, repo.getPage(b)!!.dupOf)
        repo.keepPage(b); assertNull(repo.getPage(b)!!.dupOf)
        ocr(b, text); assertNull(repo.getPage(b)!!.dupOf)
        repo.setCorrected(b, "$text düzeltildi"); ocr(b, text); ocr(a, text)
        repo.requeueAll(book); ocr(a, text); ocr(b, text); repo.movePage(b, -1); ocr(a, text); ocr(b, text)
        val p = repo.getPage(b)!!; assertNull(p.dupOf); assertTrue(p.dupKeep); assertEquals("$text düzeltildi", p.correctedText)
    }

    @Test fun deletingOriginalReleasesCopyAndExportsIt() = runBlocking<Unit> {
        val a = add(text); val b = add(text); val c = add(text); assertEquals(a, repo.getPage(c)!!.dupOf)
        val before = export(ExportKind.TXT).decodeToString(); assertEquals(1, Regex("=== Sayfa").findAll(before).count())
        repo.deletePage(a)
        assertNull(repo.getPage(b)!!.dupOf); assertEquals(b, repo.getPage(c)!!.dupOf)
        assertEquals(listOf(0, 1), repo.pageLites(book).map { it.position })
        add("Bambaşka bir sayfa."); val out = export(ExportKind.TXT).decodeToString()
        assertTrue("dayanmaktadır" in out); assertEquals(2, Regex("=== Sayfa").findAll(out).count())
    }

    @Test fun shortRepeatFlagged() = runBlocking<Unit> { val a = add("BİRİNCİ BÖLÜM\nKuruluş"); assertEquals(a, repo.getPage(add("BİRİNCİ BÖLÜM\nKuruluş"))!!.dupOf); assertNull(repo.getPage(add("İKİNCİ BÖLÜM\nKuruluş"))!!.dupOf) }

    @Test fun reOcrOfOriginalUpdatesItsCopies() = runBlocking<Unit> { val a = add(text); val b = add(text); ocr(a, "Artık bambaşka okunan bir metin"); assertNull(repo.getPage(b)!!.dupOf) }

    @Test fun concurrentEditsAreNotLost() = runBlocking<Unit> {
        val a = add("ilk"); add("diğer"); repo.setCorrected(a, "elle"); repo.movePage(a, 1)
        ocr(a, "ikinci okuma"); val p = repo.getPage(a)!!; assertEquals("elle", p.correctedText); assertEquals(1, p.position)
    }

    @Test fun retakeTakesTheSamePlace() = runBlocking<Unit> {
        add("bir"); val old = add("iki"); add("üç"); val new = add("iki yeni"); repo.replacePage(old, new)
        assertNull(repo.getPage(old)); assertEquals(listOf("bir", "iki yeni", "üç"), repo.pageList(book).map { it.ocrText })
    }

    /** Atlanan yaprak bulunur; tekrar sayılan sayfa hesabı bozmaz; araya sayfa girince uyarı kalkar. */
    @Test fun skippedLeafIsReported() = runBlocking<Unit> {
        suspend fun p(n: Int?, t: String = "Sayfa $n için kendine özgü metin ${n?.times(7919)}") = add(t).also { id -> repo.mutatePage(id) { it.copy(printed = n) } }
        val ids = listOf(41, 42, 43, 46, 47, 48).map { p(it) }; val g = repo.pageLites(book).gaps().single()
        assertEquals(ids[3], g.first.id); assertEquals(Triple(43, 46, 2), Triple(g.second.after, g.second.before, g.second.missing))
        for (n in listOf(44, 45)) { val id = p(n); repeat(3) { repo.movePage(id, -1) } }
        assertEquals(listOf(41, 42, 43, 44, 45, 46, 47, 48), repo.pageLites(book).map { it.printed }); assertTrue(repo.pageLites(book).gaps().isEmpty())
    }

    private fun jpeg(w: Int, h: Int): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); setPixel(0, 0, Color.RED) }
        return File(ctx.cacheDir, "s${System.nanoTime()}.jpg").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    }

    @Test fun importRotateAndCorruptFiles() = runBlocking<Unit> {
        val src = jpeg(60, 40); val id = assertNotNull(repo.importImage(book, Uri.fromFile(src)))
        val orig = repo.getPage(id)!!; val bytes = File(orig.originalPath).readBytes()
        repo.rotatePage(id, 90, manual = false); var p = repo.getPage(id)!!; assertEquals(40 to 60, p.width to p.height); assertFalse(p.orientFixed)
        repo.rotatePage(id, 90); p = repo.getPage(id)!!; assertEquals(180, p.rotation); assertTrue(p.orientFixed); assertTrue(File(p.imagePath).exists())
        repo.rotatePage(id, 180); p = repo.getPage(id)!!; assertEquals(p.originalPath, p.imagePath); assertTrue(bytes.contentEquals(File(p.originalPath).readBytes()))
        val bad = File(ctx.cacheDir, "bad.jpg").apply { writeText("bu bir görüntü değil") }
        assertNull(repo.importImage(book, Uri.fromFile(bad))); assertEquals(1, repo.pageLites(book).size)
    }

    private fun bmp(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    /** Çift sayfa: sağ sayfa hemen arkaya girer; yarının silinmesi ortak fotoğrafı silmez; birleştirme özgün hâle döner. */
    @Test fun spreadSplitDeleteAndMerge() = runBlocking<Unit> {
        val first = add("önceki"); val id = assertNotNull(repo.importImage(book, Uri.fromFile(jpeg(80, 50)))); val last = add("sonraki")
        val orig = repo.getPage(id)!!.originalPath; val bytes = File(orig).readBytes()
        val r = assertNotNull(repo.splitPage(id, bmp(40, 50), bmp(41, 50)))
        assertEquals(listOf(first, id, r, last), repo.pageLites(book).map { it.id }); assertEquals(listOf(0, 1, 2, 3), repo.pageLites(book).map { it.position })
        assertEquals(PageStatus.PENDING.name, repo.getPage(r)!!.status); assertNull(repo.splitPage(id, bmp(20, 50), bmp(20, 50)))
        repo.setCleaned(r, bmp(44, 52), "uyarı"); var p = repo.getPage(r)!!; assertEquals(44 to 52, p.width to p.height); assertEquals("uyarı", p.note); assertTrue(File(p.basePath!!).exists())
        repo.rotatePage(r, 90); p = repo.getPage(r)!!; assertEquals(50 to 41, p.width to p.height)
        repo.mergeSpread(r); assertEquals(listOf(first, id, last), repo.pageLites(book).map { it.id })
        p = repo.getPage(id)!!; assertEquals(80 to 50, p.width to p.height); assertEquals(orig, p.imagePath); assertEquals(1, p.spreadMode); assertNull(p.pairId)
        val r2 = assertNotNull(repo.splitPage(id, bmp(40, 50), bmp(41, 50))); repo.deletePage(id)
        assertTrue(bytes.contentEquals(File(orig).readBytes())); assertNull(repo.getPage(r2)!!.pairId); repo.deletePage(r2); assertFalse(File(orig).exists())
    }

    @Test fun cleanedImageCanBeUndoneAndRetakeReplacesBothHalves() = runBlocking<Unit> {
        val id = assertNotNull(repo.importImage(book, Uri.fromFile(jpeg(60, 80)))); repo.setCleaned(id, bmp(64, 80), null); val f = repo.getPage(id)!!.imagePath
        repo.setCleaned(id, null, null); val p = repo.getPage(id)!!; assertEquals(p.originalPath, p.imagePath); assertEquals(60, p.width); assertFalse(File(f).exists())
        val r = assertNotNull(repo.splitPage(id, bmp(30, 80), bmp(30, 80))); val end = add("son"); val new = add("yeni")
        repo.replacePage(id, new); assertNull(repo.getPage(r)); assertEquals(listOf(new, end), repo.pageLites(book).map { it.id })
    }

    @Test fun cacheCleanupKeepsFileInUse() {
        val f = CacheGuard.scanFile(ctx).apply { writeBytes(ByteArray(2048)); setLastModified(1000) }
        CacheGuard.trim(ctx, 1024); CacheGuard.clear(ctx); assertTrue(f.exists())
        CacheGuard.done(ctx, f); assertFalse(f.exists())
    }

    /** 1.3.5 veritabanı (sürüm 3) veri kaybetmeden açılır ve aslı silinmiş tekrar serbest kalır. */
    @Test fun migrationFrom135() = runBlocking<Unit> {
        val name = "eski.db"; ctx.deleteDatabase(name); val path = ctx.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { d ->
            d.execSQL("CREATE TABLE books (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, author TEXT NOT NULL, publisher TEXT NOT NULL, year TEXT NOT NULL, isbn TEXT NOT NULL, language TEXT NOT NULL, coverPageId INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
            d.execSQL("CREATE TABLE pages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId INTEGER NOT NULL, position INTEGER NOT NULL, originalPath TEXT NOT NULL, imagePath TEXT NOT NULL, processedPath TEXT, width INTEGER NOT NULL, height INTEGER NOT NULL, rotation INTEGER NOT NULL, status TEXT NOT NULL, engine TEXT, language TEXT NOT NULL, ocrJson TEXT, ocrText TEXT, correctedText TEXT, durationMs INTEGER NOT NULL, meanConf REAL NOT NULL, wordCount INTEGER NOT NULL, error TEXT, dupOf INTEGER, updatedAt INTEGER NOT NULL)")
            d.execSQL("INSERT INTO books VALUES (1,'Kitap','','','','','tr',NULL,1,1)")
            for ((id, dup) in listOf(1 to "NULL", 2 to "1", 3 to "99")) d.execSQL("INSERT INTO pages VALUES ($id,1,$id,'o','i',NULL,1,1,0,'DONE',NULL,'tur',NULL,'metin','duzeltme',0,0,0,NULL,$dup,1)")
            d.version = 3
        }
        val m = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(*AppDatabase.MIGRATIONS).allowMainThreadQueries().build()
        val ps = m.pages().listByBook(1); assertEquals(listOf(null, 1L, null), ps.map { it.dupOf }); assertTrue(ps.none { it.dupKeep }); assertEquals("duzeltme", ps[0].correctedText); m.close()
    }

    /** Kitabın dili okunan sayfaların çoğunluğunu izler; ISBN ilk tahmindir; elle seçilen dil değişmez. */
    @Test fun bookLanguageFollowsPages() = runBlocking<Unit> {
        val en = repo.createBook("Book", "", "", "", "tr", "9780306406157"); assertEquals("en", repo.getBook(en)!!.language)
        val b = repo.createBook("Kitap", "", "", "", "tr"); suspend fun page(l: String, n: Int) { val id = assertNotNull(repo.importImage(b, Uri.fromFile(jpeg(20, 30)))); repo.mutatePage(id) { it.copy(status = PageStatus.DONE.name, language = l, wordCount = n) }; repo.refreshLanguage(b) }
        page("tur", 40); assertEquals("tr", repo.getBook(b)!!.language); page("eng", 300); assertEquals("en", repo.getBook(b)!!.language)
        repo.updateBook(repo.getBook(b)!!.copy(langAuto = false, language = "tr")); page("eng", 300); assertEquals("tr", repo.getBook(b)!!.language)
    }

    @Test fun textEpubHasNoImages() = runBlocking<Unit> {
        add("Metin sunul-"); add("duğunu, gösterir."); val z = java.util.zip.ZipInputStream(export(ExportKind.EPUB_TEXT).inputStream()); val names = ArrayList<String>(); var body = ""
        while (true) { val e = z.nextEntry ?: break; names += e.name; val t = z.readBytes().decodeToString(); if (e.name.endsWith("s0002.xhtml")) body = t }
        assertTrue(names.none { it.contains("images") }); assertTrue("Metin sunulduğunu, " in body, body)
    }
}
