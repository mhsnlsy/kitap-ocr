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
    /** Kenardan görünen komşu sayfa metne karışmaz, sayfa ikiye de bölünmez; seçenek kapatılabilir. */
    @Test fun t9_facingPage() = runBlocking<Unit> {
        val c = app.container; val id = c.repo.createBook("Komsu", "", "", "", "tr"); val f = File(app.cacheDir, "komsu.jpg"); ins.context.assets.open("komsu.jpg").use { i -> f.outputStream().use { i.copyTo(it) } }
        c.prefs.dropNeighbour = true; val pid = assertNotNull(c.repo.importImage(id, Uri.fromFile(f)))
        val a = c.runner.process(pid, EngineChoice.HYBRID).getOrThrow().effectiveText; println("SONUC komsu ${a.length}: ${a.take(160)}"); assertEquals(1, c.repo.pageList(id).size)
        assertTrue(a.trimStart().startsWith("Çanakkale Boğazı'ndaki savunma hattı, 1915"), a)
        c.prefs.dropNeighbour = false; c.prefs.splitSpread = false; val b = c.runner.process(pid, EngineChoice.HYBRID).getOrThrow().effectiveText; c.prefs.dropNeighbour = true; c.prefs.splitSpread = true; c.runner.releaseEngines()
        println("SONUC komsu kapali ${b.length}"); assertTrue(b.length > a.length + 60, b); c.repo.pageList(id).forEach { c.repo.deletePage(it.id) }
    }

    /** Basılı tutunca seçim açılır; yalnız seçilen sayfalar silinir, kitap ve öteki sayfalar kalır. */
    @Test fun u1_selectPages() = runBlocking<Unit> {
        val c = app.container; val id = c.repo.createBook("Select pages", "", "", "", "en", langAuto = false)
        val ids = (1..6).map { n -> val b = android.graphics.Bitmap.createBitmap(600, 850, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
            android.graphics.Canvas(b).drawText("$n", 220f, 500f, android.graphics.Paint().apply { textSize = 300f }); val f = File(app.cacheDir, "sec$n.png"); f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; assertNotNull(c.repo.importImage(id, Uri.fromFile(f))) }
        suspend fun left() = c.repo.pageList(id).map { it.id }
        fun wait(d: String): androidx.test.uiautomator.UiObject2 { val o = dev.wait(Until.findObject(By.desc(d)), 15_000); if (o == null) { shot("48-yok"); java.io.ByteArrayOutputStream().also { dev.dumpWindowHierarchy(it) }.toString().chunked(3000).forEach { println("SONUC $it") }; error("bulunamadı: $d") }; return o }
        fun thumb(n: Int): androidx.test.uiautomator.UiObject2 { dev.findObject(By.scrollable(true))?.takeIf { dev.findObject(By.desc("Page $n")) == null }?.scroll(androidx.test.uiautomator.Direction.DOWN, 1f); return wait("Page $n") }
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); assertNotNull(dev.wait(Until.findObject(By.text("Select pages")), 60_000)).click(); Thread.sleep(2500)
        thumb(6); Thread.sleep(800); thumb(2).longClick(); assertNotNull(dev.wait(Until.findObject(By.text("1 selected")), 5000), "seçim açılmadı")
        shot("40-uzun"); fun sel(n: Int) { val o = dev.wait(Until.findObject(By.text("$n selected")), 5000); if (o == null) shot("49-hata$n"); assertNotNull(o, "$n seçili olmadı") }
        thumb(4).click(); sel(2); thumb(5).click(); sel(3); thumb(5).click(); assertNotNull(dev.wait(Until.findObject(By.text("2 selected")), 5000)); shot("41-secim")
        wait("Delete selected").click(); assertNotNull(dev.wait(Until.findObject(By.text("Delete 2 pages?")), 5000)); shot("42-onay"); dev.findObject(By.text("Cancel")).click(); Thread.sleep(600); assertEquals(6, left().size)
        wait("Delete selected").click(); assertNotNull(dev.wait(Until.findObject(By.text("Delete")), 5000)).click(); Thread.sleep(2500); shot("43-silindi"); assertEquals(listOf(ids[0], ids[2], ids[4], ids[5]), left()); assertNotNull(c.repo.getBook(id))
        // geri tuşu seçimi kapatır, kitaptan çıkmaz
        thumb(1).longClick(); wait("Select all").click(); assertNotNull(dev.wait(Until.findObject(By.text("4 selected")), 5000)); dev.pressBack(); wait("Delete book"); assertEquals(4, left().size)
        c.repo.deleteBook(c.repo.getBook(id)!!)
    }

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

    /** PDF: birleştirme, sıra, bölme, silme, döndürme, imza. Metin kalır; çıkarılan sayfanın içeriği dosyada kalmaz. */
    @Test fun t7_pdfTools() = runBlocking<Unit> {
        val t = app.container.pdf; t.fresh(); t.deleteSignature(); com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
        fun make(tag: String, n: Int, rot: Int, link: Boolean): File { val d = com.tom_roush.pdfbox.pdmodel.PDDocument()
            val ps = List(n) { i -> com.tom_roush.pdfbox.pdmodel.PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle(0f, 0f, 420f, 595f)).also { p -> d.addPage(p); p.rotation = rot
                com.tom_roush.pdfbox.pdmodel.PDPageContentStream(d, p).use { c -> c.beginText(); c.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD, 40f); c.newLineAtOffset(60f, 480f); c.showText("$tag${i + 1}"); c.endText() } } }
            if (link) { ps[0].annotations = listOf(com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink().apply { rectangle = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(60f, 480f, 100f, 40f); destination = com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination().apply { page = ps[n - 1] }; page = ps[0] })
                val o = com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline(); d.documentCatalog.documentOutline = o; o.addLast(com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem().apply { title = "son"; setDestination(ps[n - 1]) }) }
            return File(app.getExternalFilesDir(null), "$tag.pdf").also { d.save(it); d.close() } }
        fun texts(f: File) = com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { d -> List(d.numberOfPages) { i -> com.tom_roush.pdfbox.text.PDFTextStripper().apply { startPage = i + 1; endPage = i + 1 }.getText(d).filter { !it.isWhitespace() } } }
        fun pageObjects(f: File) = com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { d -> d.document.objects.count { ((it.`object` as? com.tom_roush.pdfbox.cos.COSDictionary)?.getNameAsString("Type")) == "Page" } }
        val a = make("Elma", 4, 0, true); val b = make("Armut", 2, 90, false); val s = listOf(t.open(a, "Elma"), t.open(b, "Armut")); assertEquals(listOf(1, 1), s[1].turns); assertTrue(s[1].aspects[0] > 1.3f)
        // birleştir: Armut araya girer; yer imi kalır
        var p = tr.kitapocr.core.PdfPlan().add(0, 4).add(1, 2); p = p.move(setOf(5, 6), -1).move(setOf(5, 6), -1)
        val m = t.write(s, listOf(p.sheets), "birlesik").single(); assertEquals(listOf("Elma1", "Elma2", "Armut1", "Armut2", "Elma3", "Elma4"), texts(m)); com.tom_roush.pdfbox.pdmodel.PDDocument.load(m).use { d -> assertNotNull(d.documentCatalog.documentOutline); assertEquals(90, d.getPage(2).rotation) }
        // böl ve sil: çıkan sayfalar dosyada gerçekten yok (bağlantı ve yer imi üzerinden de)
        val q = t.write(s, p.every(4), "parca"); assertEquals(listOf("parca 1.pdf", "parca 2.pdf"), q.map { it.name }); assertEquals(listOf("Elma3", "Elma4"), texts(q[1])); assertEquals(4, pageObjects(q[0])); assertEquals(2, pageObjects(q[1]))
        val x = t.write(s, listOf(p.remove(setOf(2, 3, 4, 5, 6)).sheets), "tek").single(); assertEquals(listOf("Elma1"), texts(x)); assertEquals(1, pageObjects(x))
        // imza: dört yönde de konduğu yerde ve dik; metin yerinde kalır
        val sig = android.graphics.Bitmap.createBitmap(200, 100, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE); for (i in 0 until 100) for (j in 0 until 100) setPixel(i, j, android.graphics.Color.RED) }; val name = t.saveSignature(sig).name
        for ((file, turn) in listOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 1 to 2)) {
            val base = tr.kitapocr.core.PdfSheet(1, file, 0, turn); val mk = tr.kitapocr.core.PdfMark.place(.5, .6, .4, .1, s[file].turns[0] + turn, name); val sheet = base.copy(marks = listOf(mk))
            val f = t.write(s, listOf(listOf(sheet)), "imza").single(); val r = t.open(f, "i"); val img = r.render(0, 1000); val pre = t.preview(s, sheet, 1000)
            for ((w, bm) in listOf("pdf" to img, "önizleme" to pre)) {
                fun at(u: Double, v: Double) = bm.getPixel((u * bm.width).toInt(), (v * bm.height).toInt())
                assertTrue(at(.55, .65).let { android.graphics.Color.red(it) > 200 && android.graphics.Color.blue(it) < 80 }, "$w $file $turn sol"); assertTrue(at(.85, .65).let { android.graphics.Color.blue(it) > 200 && android.graphics.Color.red(it) < 80 }, "$w $file $turn sağ"); assertEquals(android.graphics.Color.WHITE, at(.55, .75), "$w $file $turn dış") }
            assertEquals(listOf(if (file == 0) "Elma1" else "Armut1"), texts(f)); r.close()
        }
        s.forEach { it.close() }; t.deleteSignature()
        // ekran: taranan belgeden PDF araçları, sonra imza
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); assertNotNull(dev.wait(Until.findObject(By.text("PDF tools")), 60_000), "düğme yok"); shot("21-ana"); dev.findObject(By.text("PDF tools")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Choose PDFs")), 10_000)); Thread.sleep(800); shot("22-pdf-bos"); dev.pressBack(); Thread.sleep(800)
        dev.wait(Until.findObject(By.text("Tek sayfa")), 10_000).click(); assertNotNull(dev.wait(Until.findObject(By.text("Sign or merge with another PDF")), 20_000), "belgede düğme yok").click()
        assertNotNull(dev.wait(Until.findObject(By.text("Get the PDF")), 60_000), "PDF açılmadı"); Thread.sleep(2500); shot("23-pdf"); assertNotNull(dev.wait(Until.findObject(By.desc("Page 1")), 10_000), "sayfa gelmedi").click(); val sg = dev.wait(Until.findObject(By.text("Sign")), 5000); if (sg == null) shot("23-hata"); assertNotNull(sg, "imzala yok"); Thread.sleep(600); shot("23-pdf-secili"); dev.findObject(By.text("Rotate")).click(); Thread.sleep(1200); dev.findObject(By.desc("Undo")).click(); Thread.sleep(800); dev.findObject(By.desc("Page 1")).click(); Thread.sleep(500); dev.findObject(By.text("Sign")).click()
        assertNotNull(dev.wait(Until.findObject(By.text("Draw your signature")), 10_000)); val w = dev.displayWidth; val y = dev.displayHeight / 4
        dev.swipe(arrayOf(android.graphics.Point(w / 5, y), android.graphics.Point(w * 2 / 5, y - 120), android.graphics.Point(w * 2 / 5 + 40, y + 90), android.graphics.Point(w * 3 / 5, y - 60), android.graphics.Point(w * 4 / 5, y + 20)), 12); Thread.sleep(600); shot("24-imza-ciz"); dev.findObject(By.text("Use")).click()
        assertNotNull(dev.wait(Until.findObject(By.desc("Signature")), 15_000), "imza sayfada yok"); Thread.sleep(800); val i0 = dev.findObject(By.desc("Signature")).visibleBounds; dev.swipe(i0.centerX(), i0.centerY(), i0.centerX() - 150, i0.centerY() - 200, 30); Thread.sleep(500); val i1 = dev.findObject(By.desc("Signature")).visibleBounds; assertTrue(i1.centerY() < i0.centerY() - 100, "$i0 $i1"); shot("25-imza-yer")
        dev.findObject(By.text("Place")).click(); Thread.sleep(2500); shot("26-imzali"); dev.findObject(By.text("Get the PDF")).click(); Thread.sleep(800); shot("27-al"); dev.findObject(By.text("Share")).click(); Thread.sleep(5000); shot("28-paylas"); assertTrue(File(app.cacheDir, "exports").walk().any { it.name == "Tek sayfa.pdf" && it.parentFile!!.name.startsWith("pdf_") && it.length() > 50_000 }); dev.pressBack(); t.deleteSignature()
    }

    /** Dışarıdan gelen EPUB: açma, taslaktan sürdürme, metin, tür, bul-değiştir, bölümler, künye, kapak ve yeni dosya. */
    @Test fun t8_editEpub() = runBlocking<Unit> {
        val t = app.container.epub; t.clear(); val f = File(app.cacheDir, "test-epub3.epub"); ins.context.assets.open("test-epub3.epub").use { i -> f.outputStream().use { i.copyTo(it) } }
        val s = t.open(Uri.fromFile(f)); val l = s.book.lines(); val p = l.first { it.kind == tr.kitapocr.core.EpubKind.TEXT && it.text.length > 60 }; println("SONUC epub ${s.name} satır=${l.size} ${s.book.info}")
        t.save(s.book.setText(p.path, p.block, "Taslaktaki cümle. " + p.text)); s.close(); assertEquals("test-epub3", t.pending())
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); assertNotNull(dev.wait(Until.findObject(By.text("Edit an EPUB")), 60_000), "düğme yok"); Thread.sleep(800); shot("31-ana"); dev.findObject(By.text("Edit an EPUB")).click()
        assertNotNull(dev.wait(Until.findObject(By.text("Continue")), 15_000), "taslak kartı yok"); shot("32-epub-bos"); dev.findObject(By.text("Continue")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Get the EPUB")), 20_000), "kitap açılmadı"); Thread.sleep(2500); shot("33-epub")
        dev.findObject(By.desc("Chapters")).click(); assertNotNull(dev.wait(Until.findObject(By.desc("Chapter actions")), 5000)); Thread.sleep(700); shot("34-epub-bolum"); dev.findObjects(By.desc("Chapter actions"))[1].click(); Thread.sleep(600); shot("35-epub-bolum-menu"); dev.findObject(By.text("Rename")).click(); Thread.sleep(600); dev.findObject(By.clazz("android.widget.EditText")).text = "Yeni Bölüm Adı"; dev.findObject(By.text("Save")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Yeni Bölüm Adı")), 5000), "ad değişmedi"); dev.findObject(By.text("Yeni Bölüm Adı")).click(); Thread.sleep(1500); shot("36-epub-gidildi")
        dev.findObject(By.desc("Find and replace")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Find")), 5000)).click(); ins.sendStringSync("bir"); Thread.sleep(2500); shot("37-epub-bul"); dev.pressBack(); Thread.sleep(500); if (dev.hasObject(By.text("Replace all"))) { dev.pressBack(); Thread.sleep(700) }
        dev.findObject(By.desc("More")).click(); Thread.sleep(500); dev.findObject(By.text("Book details and cover")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Change the cover")), 5000)); Thread.sleep(1200); shot("38-epub-kunye"); val e = dev.findObjects(By.clazz("android.widget.EditText")).first(); e.text = "Yepyeni Kitap"; Thread.sleep(500); dev.findObject(By.text("Save")).click(); assertNotNull(dev.wait(Until.findObject(By.text("Yepyeni Kitap")), 8000), "başlık değişmedi")
        dev.findObjects(By.clickable(true)).first { o -> o.visibleBounds.let { it.width() > dev.displayWidth * 3 / 4 && it.centerY() in dev.displayHeight / 4..dev.displayHeight * 3 / 4 } }.click(); Thread.sleep(1500); shot("39-epub-oge"); dev.pressBack(); Thread.sleep(800)
        Thread.sleep(1500); val r = t.resume(); val png = android.graphics.Bitmap.createBitmap(300, 450, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }; val cf = File(app.cacheDir, "kapak.png").apply { outputStream().use { png.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        val b = r.book.setCover(t.addCover(Uri.fromFile(cf), r.book.coverFormat)).replaceAll("bir", "BİR", "tr", true, true).book; val out = t.export(b, "deneme"); r.close(); val n = t.open(Uri.fromFile(out)); assertEquals("Yepyeni Kitap", n.book.info.title); assertTrue(n.book.chapters.any { it.title == "Yeni Bölüm Adı" }); assertTrue(n.book.lines().any { it.text.startsWith("Taslaktaki cümle. ") })
        val k = n.book.coverBytes()!!; val px = android.graphics.BitmapFactory.decodeByteArray(k, 0, k.size).getPixel(100, 100); assertTrue(android.graphics.Color.red(px) > 230 && android.graphics.Color.green(px) < 30, "kapak rengi"); n.close(); t.clear()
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
