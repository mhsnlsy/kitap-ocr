package tr.kitapocr.data

import android.content.Context
import java.io.File

/** Uygulama önbelleğini sınırlı tutar (en eski dosyalar önce silinir). Kalıcı veriler (kitaplar, sayfalar) önbellekte değildir. */
object CacheGuard {
    /** Android'in gösterdiği 250 MB sınırının altında kalmak için pay bırakılmış üst sınır. */
    const val LIMIT = 150L shl 20

    private fun dirs(ctx: Context): List<File> = listOfNotNull(ctx.cacheDir, ctx.externalCacheDir)

    fun size(ctx: Context): Long = dirs(ctx).sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    @Synchronized fun trim(ctx: Context, limit: Long = LIMIT) {
        runCatching {
            val files = dirs(ctx).flatMap { d -> d.walkTopDown().filter { it.isFile }.toList() }.sortedBy { it.lastModified() }
            var total = files.sumOf { it.length() }
            if (total <= limit) return
            for (f in files) {
                if (total <= limit * 0.7) break
                val l = f.length(); if (f.delete()) total -= l
            }
            dirs(ctx).forEach { d -> d.walkBottomUp().filter { it.isDirectory && it != d && it.list().isNullOrEmpty() }.forEach { it.delete() } }
        }
    }

    fun clear(ctx: Context) {
        runCatching { dirs(ctx).forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } } }
    }
}
