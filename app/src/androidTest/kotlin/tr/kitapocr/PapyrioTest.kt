package tr.kitapocr

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import tr.kitapocr.data.EngineChoice
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Emülatörde uçtan uca: gerçek kitap fotoğrafı -> okuma (dil kendiliğinden) -> "Papyrio'da aç". Sıra: t1 (Papyrio yok), Papyrio kurulur, t2. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PapyrioTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as KitapOcrApp
    private val dev = UiDevice.getInstance(ins)
    private val title = "Boston Cook Book"
    private fun shot(n: String) { val d = app.getExternalFilesDir(null)!!; dev.takeScreenshot(File(d, "$n.png")) }

    private fun openBook() {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(dev.wait(Until.findObject(By.text(title)), 60_000), "kitap listede yok").click()
        assertNotNull(dev.wait(Until.findObject(By.textContains("done")), 30_000), "kitap sayfası açılmadı"); dev.waitForIdle()
    }

    @Test fun t1_realPhotosAreReadInEnglish() = runBlocking<Unit> {
        val c = app.container;
        val id = c.repo.createBook(title, "Fannie Farmer", "", "1896", "tr") // Türkçe telefonda eklenmiş gibi
        val want = mapOf("en-a" to listOf("for frying potatoes, or for basting", "drumsticks crossed just below second joints"), "en-b" to listOf("two tablespoons green pepper", "well-greased dripping-pan"))
        for ((n, parts) in want) {
            val f = File(app.cacheDir, "$n.jpg"); ins.context.assets.open("$n.jpg").use { i -> f.outputStream().use { i.copyTo(it) } }
            val pid = assertNotNull(c.repo.importImage(id, Uri.fromFile(f))); val t = System.currentTimeMillis()
            val p = c.runner.process(pid, EngineChoice.HYBRID).getOrThrow(); println("SONUC $n ${p.wordCount} sözcük ${System.currentTimeMillis() - t} ms dil=${p.language}")
            assertEquals("eng", p.language); val flat = p.effectiveText.replace(Regex("\\s+"), " "); for (w in parts) assertTrue(w in flat, "$w yok: $flat")
        }
        c.runner.releaseEngines(); assertEquals("en", c.repo.getBook(id)!!.language)
        openBook(); shot("1-papyrio-yok"); assertNotNull(dev.findObject(By.text("Open or share EPUB")), "paylaş düğmesi yok")
    }

    /** Tek sayfa: eğik belge düzleşir, okunur, galeriye kaydedilir, PDF çıkar; köşe düzeltme ekranı açılır. */
    @Test fun t3_singlePage() = runBlocking<Unit> {
        val c = app.container; val id = c.repo.createBook("Tek sayfa", "", "", "", "en", doc = true)
        val f = File(app.cacheDir, "belge.jpg"); ins.context.assets.open("belge.jpg").use { i -> f.outputStream().use { i.copyTo(it) } }
        val pid = assertNotNull(c.repo.importImage(id, Uri.fromFile(f))); val p = c.runner.process(pid, EngineChoice.HYBRID).getOrThrow(); c.runner.releaseEngines()
        val gt = floatArrayOf(0.06147f, 0.15951f, 0.71408f, 0.11806f, 0.90934f, 0.81088f, 0.18007f, 0.92727f); val q = assertNotNull(tr.kitapocr.core.Quad.decode(p.crop)); println("SONUC belge ${p.width}x${p.height} fark=${q.distance(tr.kitapocr.core.Quad(gt))} dil=${p.language}")
        assertTrue(q.distance(tr.kitapocr.core.Quad(gt)) < .008f); assertEquals(1.414f, p.height.toFloat() / p.width, .03f); assertTrue("Sivas Kongresi" in p.effectiveText, p.effectiveText); assertEquals("tur", p.language)
        val pdf = c.exporter.shareable(c.repo.getBook(id)!!, tr.kitapocr.export.ExportKind.PDF_SEARCHABLE, "belge"); assertTrue(pdf.length() > 50_000)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); dev.wait(Until.findObject(By.text("Scan a single page")), 60_000); shot("6-ana")
        dev.wait(Until.findObject(By.text("Tek sayfa")), 10_000).click(); assertNotNull(dev.wait(Until.findObject(By.text("Save as image")), 20_000)); Thread.sleep(2500); shot("7-belge"); dev.findObject(By.text("Save as image")).click(); Thread.sleep(3000)
        app.contentResolver.query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf("relative_path", "_display_name", "width", "height"), "relative_path LIKE '%Papyrio Scan%'", null, null)!!.use { k -> assertTrue(k.moveToFirst(), "galeride yok"); println("SONUC galeri ${k.getString(0)}${k.getString(1)} ${k.getInt(2)}x${k.getInt(3)}") }
        dev.findObject(By.textStartsWith("Read")) ; dev.findObjects(By.text("⋮")).first().click(); dev.wait(Until.findObject(By.text("Adjust edges")), 5000).click(); assertNotNull(dev.wait(Until.findObject(By.text("Apply")), 10_000)); Thread.sleep(2500); shot("8-kose")
    }

    /** Kamera ekranı belge kipinde açılır ve çeker (emülatörün yapay kamerası). */
    @Test fun t4_documentCamera() {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        dev.wait(Until.findObject(By.text("Scan a single page")), 60_000).click(); val b = assertNotNull(dev.wait(Until.findObject(By.text("Capture now").enabled(true)), 40_000), "kamera açılmadı"); Thread.sleep(6000); shot("9-kamera")
        dev.findObject(By.text("Capture now"))?.click(); Thread.sleep(8000); shot("9-okunuyor"); val r = dev.wait(Until.findObject(By.text("Done")), 420_000); if (r == null) shot("9-hata"); assertNotNull(r, "sonuç gelmedi"); shot("9-sonuc"); dev.findObject(By.text("Done")).click()
        assertNotNull(dev.wait(Until.findObject(By.text("Share as PDF")), 20_000), "belge sayfası açılmadı")
    }

    /** Basılı numaralar gerçekten okunur; atlanan yaprak kitap ekranında görünür ve "Not missing" ile kalıcı olarak kapanır. */
    @Test fun t5_missingPages() = runBlocking<Unit> {
        val c = app.container; val id = c.repo.createBook("Missing pages", "", "", "", "en", langAuto = false)
        val words = "harbour winter letter garden silver morning captain window bridge candle market river soldier paper stone village evening doctor island mountain".split(" ")
        for (n in listOf(41, 42, 43, 46, 47)) {
            val b = android.graphics.Bitmap.createBitmap(1240, 1754, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }; val cv = android.graphics.Canvas(b); val r = java.util.Random(n.toLong())
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 38f; typeface = android.graphics.Typeface.SERIF }
            for (l in 0 until 12) cv.drawText(List(7) { words[r.nextInt(words.size)] }.joinToString(" "), 130f, 260f + l * 62, p); cv.drawText("$n", 600f, 1660f, p)
            val f = File(app.cacheDir, "n$n.jpg"); f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            val pg = c.runner.process(assertNotNull(c.repo.importImage(id, Uri.fromFile(f))), EngineChoice.PADDLE).getOrThrow(); println("SONUC numara $n -> ${pg.printed}")
        }
        c.runner.releaseEngines()
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(dev.wait(Until.findObject(By.text("Missing pages")), 60_000)).click(); val warn = "Pages 44–45 seem to be missing."
        val seen = dev.wait(Until.findObject(By.text(warn)), 30_000); Thread.sleep(1500); shot("10-eksik"); assertNotNull(seen, "uyarı yok")
        dev.findObject(By.text("Not missing")).click(); assertTrue(dev.wait(Until.gone(By.text(warn)), 10_000)); assertTrue(c.prefs.gapHidden(id, "43-46"))
    }

    /** Kitabı düzenleme: gerçek sayfalar; ekrandaki değişiklik saklanır ve EPUB'a, PDF'e, metne yansır; sayfalar değişmez. */
    @Test fun t6_editBook() = runBlocking<Unit> {
        val c = app.container; val b = c.repo.books.first().first { it.title == title }; val before = c.repo.pageList(b.id).map { it.effectiveText }
        c.repo.writeEdit(b.id, null); c.prefs.lowConf = .93f; openBook(); shot("11-kitap"); assertNotNull(dev.wait(Until.findObject(By.text("Edit the book")), 10_000)).click()
        assertNotNull(dev.wait(Until.findObject(By.textStartsWith("Tap a paragraph")), 60_000), "düzenleme açılmadı"); Thread.sleep(3000); shot("12-duzenle")
        // bul ve değiştir
        dev.findObject(By.desc("Find and replace")).click(); val f = assertNotNull(dev.wait(Until.findObject(By.text("Find")), 5000)); f.click(); ins.sendStringSync("butter"); Thread.sleep(3000); shot("13-bul")
        dev.findObject(By.text("Replace with")).click(); ins.sendStringSync("margarine"); Thread.sleep(800); assertNotNull(dev.findObject(By.text("Replace all"))).click(); Thread.sleep(2500); shot("14-degisti")
        assertNotNull(dev.findObject(By.textEndsWith(" replaced")), "değiştirme bildirimi yok"); dev.pressBack(); Thread.sleep(700); dev.findObject(By.desc("Find and replace"))?.let { if (dev.hasObject(By.text("Replace all"))) it.click() }; Thread.sleep(1000)
        var e = assertNotNull(c.repo.readEdit(b.id)); println("SONUC düzenleme bölüm=${e.sections.size} not=${e.notes.size}"); assertTrue("margarine" in e.plain() && !Regex("\\bbutter\\b").containsMatchIn(e.plain()), e.plain().take(400))
        // bölümler
        dev.findObject(By.desc("Chapters")).click(); assertNotNull(dev.wait(Until.findObject(By.desc("Chapter actions")), 5000)); Thread.sleep(800); shot("15-bolumler"); dev.findObject(By.desc("Chapter actions")).click(); Thread.sleep(800); shot("16-bolum-islemleri"); dev.pressBack(); Thread.sleep(500); dev.findObject(By.desc("Close")).click(); Thread.sleep(800)
        // emin olunmayan sözcükler
        dev.findObject(By.desc("More")).click(); Thread.sleep(600); shot("16-menu"); assertNotNull(dev.wait(Until.findObject(By.textStartsWith("Uncertain words")), 5000), "şüpheli düğmesi yok").let { it.click(); Thread.sleep(4000); shot("17-supheli"); val n = dev.findObject(By.textContains(" / ")).text; assertNotNull(dev.findObject(By.text("Correct"))).click(); Thread.sleep(2500); shot("18-supheli-2"); println("SONUC şüpheli $n -> ${dev.findObject(By.textContains(" / "))?.text}"); dev.findObject(By.desc("Close"))?.click(); Thread.sleep(800) }
        // paragraf
        repeat(3) { dev.swipe(dev.displayWidth / 2, dev.displayHeight / 3, dev.displayWidth / 2, dev.displayHeight * 9 / 10, 12); Thread.sleep(500) }
        val p = e.sections.flatMap { it.blocks }.first { it.kind == tr.kitapocr.core.EditKind.TEXT && it.text.length > 60 }; assertNotNull(dev.wait(Until.findObject(By.text(e.display(p))), 5000), "paragraf görünmüyor").click()
        assertNotNull(dev.wait(Until.findObject(By.text("Paragraph")), 5000)); Thread.sleep(800); dev.findObject(By.text("Show the photo of the page"))?.click(); Thread.sleep(3500); shot("19-paragraf")
        dev.findObjects(By.text("Heading")).last().click(); Thread.sleep(400); dev.findObject(By.text("Save")).click(); Thread.sleep(2500); shot("20-ara-baslik")
        e = assertNotNull(c.repo.readEdit(b.id)); assertEquals(tr.kitapocr.core.EditKind.HEADING, e.block(p.id)!!.kind)
        dev.findObject(By.desc("Undo")).click(); Thread.sleep(2000); assertEquals(tr.kitapocr.core.EditKind.TEXT, c.repo.readEdit(b.id)!!.block(p.id)!!.kind)
        // çıktılar
        val ep = c.exporter.shareable(b, tr.kitapocr.export.ExportKind.EPUB_TEXT, "edit"); val all = java.util.zip.ZipFile(ep).use { z -> z.entries().toList().filter { it.name.endsWith("html") }.joinToString(" ") { z.getInputStream(it).reader().readText() } }; assertTrue("margarine" in all)
        assertTrue("margarine" in c.exporter.shareable(b, tr.kitapocr.export.ExportKind.TXT, "edit").readText()); assertTrue(c.exporter.shareable(b, tr.kitapocr.export.ExportKind.PDF_LAYOUT, "edit").length() > 2000)
        assertEquals(before, c.repo.pageList(b.id).map { it.effectiveText }); c.repo.writeEdit(b.id, null); c.prefs.lowConf = .6f
    }

    @Test fun t2_opensInPapyrio() {
        openBook(); shot("2-kitap")
        assertNotNull(dev.wait(Until.findObject(By.text("Open in Papyrio")), 10_000), "Papyrio'da aç düğmesi yok").click()
        assertTrue(dev.wait(Until.hasObject(By.pkg("app.papyrio.reader").depth(0)), 60_000), "Papyrio öne gelmedi: ${dev.currentPackageName}")
        Thread.sleep(25_000); shot("3-papyrio"); assertEquals("app.papyrio.reader", dev.currentPackageName)
        repeat(2) { dev.click(dev.displayWidth * 9 / 10, dev.displayHeight / 2); Thread.sleep(4000); shot("${4 + it}-papyrio") }
        val seen = dev.findObjects(By.pkg("app.papyrio.reader")).mapNotNull { it.text ?: it.contentDescription }.joinToString(" | "); println("SONUC papyrio metni: ${seen.take(600)}")
    }
}
