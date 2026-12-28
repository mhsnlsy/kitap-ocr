package tr.kitapocr

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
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

    @Test fun t2_opensInPapyrio() {
        openBook(); shot("2-kitap")
        assertNotNull(dev.wait(Until.findObject(By.text("Open in Papyrio")), 10_000), "Papyrio'da aç düğmesi yok").click()
        assertTrue(dev.wait(Until.hasObject(By.pkg("app.papyrio.reader").depth(0)), 60_000), "Papyrio öne gelmedi: ${dev.currentPackageName}")
        Thread.sleep(25_000); shot("3-papyrio"); assertEquals("app.papyrio.reader", dev.currentPackageName)
        repeat(2) { dev.click(dev.displayWidth * 9 / 10, dev.displayHeight / 2); Thread.sleep(4000); shot("${4 + it}-papyrio") }
        val seen = dev.findObjects(By.pkg("app.papyrio.reader")).mapNotNull { it.text ?: it.contentDescription }.joinToString(" | "); println("SONUC papyrio metni: ${seen.take(600)}")
    }
}
