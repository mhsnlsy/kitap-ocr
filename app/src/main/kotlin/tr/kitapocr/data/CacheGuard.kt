package tr.kitapocr.data

import android.content.Context
import tr.kitapocr.core.CacheTrimmer
import java.io.File

/** Uygulama önbelleğini sınırlı tutar; kullanımdaki dosyalara dokunmaz. Kalıcı veriler (kitaplar, sayfalar) önbellekte değildir. */
object CacheGuard {
    /** Kullanıcının koyduğu 250 MB sınırının altında kalmak için pay bırakılmış üst sınır. */
    const val LIMIT = 150L shl 20

    @Volatile private var trimmer: CacheTrimmer? = null
    fun of(ctx: Context): CacheTrimmer = trimmer ?: synchronized(this) {
        trimmer ?: ctx.applicationContext.let { app -> CacheTrimmer({ listOfNotNull(app.cacheDir, app.externalCacheDir) }) }.also { trimmer = it }
    }

    fun size(ctx: Context): Long = of(ctx).size()
    fun trim(ctx: Context, limit: Long = LIMIT) { runCatching { of(ctx).trim(limit) } }
    fun clear(ctx: Context) { runCatching { of(ctx).clear() } }

    /** Kamera için geçici dosya; [CacheTrimmer.release] çağrılana kadar temizlenmez. */
    fun scanFile(ctx: Context): File = of(ctx).acquire(File(File(ctx.cacheDir, "scan").apply { mkdirs() }, "s_" + System.nanoTime() + ".jpg"))
    fun done(ctx: Context, f: File) { f.delete(); of(ctx).release(f) }
}
