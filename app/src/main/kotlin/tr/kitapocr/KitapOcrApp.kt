package tr.kitapocr

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.room.Room
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tr.kitapocr.data.AppDatabase
import tr.kitapocr.data.Prefs
import tr.kitapocr.data.Repository
import tr.kitapocr.export.Exporter
import tr.kitapocr.ocr.Engines
import tr.kitapocr.ocr.ModelStore
import tr.kitapocr.ocr.OcrRunner
import tr.kitapocr.work.OcrWorker

class AppContainer(private val ctx: Context) {
    val db: AppDatabase = Room.databaseBuilder(ctx, AppDatabase::class.java, "kitapocr.db").addMigrations(*AppDatabase.MIGRATIONS).build()
    val repo = Repository(ctx, db)
    val prefs = Prefs(ctx)
    val store = ModelStore(ctx)
    val runner = OcrRunner(ctx, repo, prefs, Engines(ctx, store, prefs))
    val exporter = Exporter(ctx, repo)
    val epub by lazy { tr.kitapocr.export.EpubTools(ctx) }
    val pdf by lazy { tr.kitapocr.export.PdfTools(ctx) }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sp = ctx.getSharedPreferences("kitapocr_state", Context.MODE_PRIVATE)

    private fun active(): MutableSet<String> = sp.getStringSet("active", emptySet())!!.toMutableSet()
    fun setActive(bookId: Long, on: Boolean) {
        val s = active(); if (on) s.add(bookId.toString()) else s.remove(bookId.toString())
        sp.edit { putStringSet("active", s) }
    }
    fun isActive(bookId: Long) = active().contains(bookId.toString())

    private fun enqueue(bookId: Long) {
        val req = OneTimeWorkRequestBuilder<OcrWorker>()
            .setInputData(workDataOf("bookId" to bookId))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag("ocr")
            .build()
        // KEEP, iş tam biterken eklenen sayfaları sessizce atlayabiliyordu
        WorkManager.getInstance(ctx).enqueueUniqueWork("ocr_$bookId", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /** Seçilen görüntü/PDF dosyalarını kitaba ekler. Eklenen sayfalar OCR kuyruğuna girer. */
    suspend fun importUris(bookId: Long, uris: List<android.net.Uri>, progress: (String) -> Unit = {}): Int {
        var n = 0; var failed = 0
        for ((i, u) in uris.withIndex()) {
            val mime = ctx.contentResolver.getType(u).orEmpty()
            progress(tx("Aktarılıyor ${i + 1}/${uris.size}", "Importing ${i + 1}/${uris.size}", "Importando ${i + 1}/${uris.size}"))
            runCatching {
                if (mime.contains("pdf") || u.path.orEmpty().endsWith(".pdf", true)) n += repo.importPdf(bookId, u) { a, b -> progress(tx("PDF sayfası $a/$b", "PDF page $a/$b", "Página PDF $a/$b")) }
                else if (repo.importImage(bookId, u) != null) n++ else failed++
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; failed++ }
        }
        if (failed > 0) kotlinx.coroutines.withContext(Dispatchers.Main) {
            android.widget.Toast.makeText(ctx, tx("$failed dosya okunamadığı için eklenemedi.", "$failed file(s) could not be read and were not added.", "Archivos que no se pudieron leer y no se añadieron: $failed."), android.widget.Toast.LENGTH_LONG).show()
        }
        return n
    }

    fun startOcr(bookId: Long) { setActive(bookId, true); appScope.launch { enqueue(bookId) } }

    fun stopOcr(bookId: Long) {
        setActive(bookId, false)
        WorkManager.getInstance(ctx).cancelUniqueWork("ocr_$bookId")
        appScope.launch { repo.resetRunning() }
    }

    /** Süreç yeniden başladığında, kullanıcının başlattığı ve bitmemiş OCR işlerini kaldığı yerden sürdürür. */
    fun resumeOnLaunch() {
        appScope.launch {
            repo.resetRunning()
            val act = active()
            repo.booksWithPending().filter { act.contains(it.toString()) }.forEach { enqueue(it) }
        }
    }
}

class KitapOcrApp : Application() {
    lateinit var container: AppContainer
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.resumeOnLaunch()
        container.appScope.launch { tr.kitapocr.data.CacheGuard.trim(this@KitapOcrApp) }
    }
}
