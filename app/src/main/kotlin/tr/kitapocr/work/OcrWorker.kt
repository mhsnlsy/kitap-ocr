package tr.kitapocr.work

import tr.kitapocr.tx
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.delay
import tr.kitapocr.KitapOcrApp
import tr.kitapocr.R

/**
 * Bir kitabın bekleyen sayfalarını sırayla işler. Durum her sayfa sonunda veritabanına yazıldığı için
 * uygulama kapansa/süreç öldürülse bile kaldığı yerden devam eder.
 */
class OcrWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val bookId get() = inputData.getLong("bookId", -1)

    private fun notification(text: String, done: Int, total: Int): android.app.Notification {
        val mgr = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && mgr.getNotificationChannel(CHANNEL) == null)
            mgr.createNotificationChannel(NotificationChannel(CHANNEL, tx("OCR işlemleri", "Page reading", "Lectura de páginas"), NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Papyrio Scan")
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(total, done, total == 0)
            .build()
    }

    private fun info(text: String, done: Int = 0, total: Int = 0): ForegroundInfo {
        val n = notification(text, done, total)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIF_ID + (bookId % 1000).toInt(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIF_ID + (bookId % 1000).toInt(), n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(tx("OCR hazırlanıyor…", "Getting ready to read…", "Preparando la lectura…"))

    override suspend fun doWork(): Result {
        val app = ctx.applicationContext as KitapOcrApp
        val c = app.container
        val book = c.repo.getBook(bookId) ?: return Result.success()
        runCatching { setForeground(info(tx("${book.title}: başlıyor", "${book.title}: starting", "${book.title}: empezando"))) }
        val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            while (!isStopped) {
                // Isınma koruması: cihaz ciddi derecede ısındıysa soğumasını bekle
                while (Build.VERSION.SDK_INT >= 29 && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && !isStopped) {
                    runCatching { setForeground(info(tx("Cihaz ısındı, soğuması bekleniyor…", "The device is hot, waiting for it to cool…", "El dispositivo está caliente, esperando a que se enfríe…"))) }
                    delay(20_000)
                }
                val page = c.repo.nextPending(bookId) ?: break
                val total = c.repo.pageLites(bookId).size
                val pending = c.repo.pendingCount(bookId)
                val done = total - pending
                runCatching { setForeground(info(tx("${book.title}: sayfa ${page.position + 1}/$total", "${book.title}: page ${page.position + 1}/$total", "${book.title}: página ${page.position + 1}/$total"), done, total)) }
                setProgress(androidx.work.workDataOf("done" to done, "total" to total))
                c.runner.process(page.id, c.prefs.engine)
            }
            if (isStopped) {
                return Result.retry()
            }
            if (c.repo.pendingCount(bookId) == 0) c.setActive(bookId, false)
            return Result.success()
        } finally {
            c.runner.releaseEngines()
        }
    }

    companion object {
        const val CHANNEL = "ocr"
        const val NOTIF_ID = 4200
    }
}
