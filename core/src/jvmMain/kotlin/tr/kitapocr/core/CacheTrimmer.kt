package tr.kitapocr.core

import java.io.File

/** Önbellek temizleyici: kullanımdaki (kiralanmış) ve az önce yazılmış dosyalara dokunmaz. */
class CacheTrimmer(private val dirs: () -> List<File>, private val graceMs: Long = 60_000, private val now: () -> Long = System::currentTimeMillis) {
    private val leases = HashMap<String, Int>()

    fun acquire(f: File): File { synchronized(leases) { leases.merge(f.absolutePath, 1, Int::plus) }; return f }
    fun release(f: File) { synchronized(leases) { val n = (leases[f.absolutePath] ?: 0) - 1; if (n <= 0) leases.remove(f.absolutePath) else leases[f.absolutePath] = n } }
    inline fun <T> use(f: File, block: (File) -> T): T { acquire(f); try { return block(f) } finally { release(f) } }

    private fun busy(f: File) = synchronized(leases) { f.absolutePath in leases } || now() - f.lastModified() < graceMs
    private fun files() = dirs().flatMap { d -> d.walkTopDown().filter { it.isFile }.toList() }
    fun size(): Long = files().sumOf { it.length() }

    /** Sınır aşıldıysa en eski, kullanılmayan dosyaları sınırın %70'ine inene kadar siler. */
    @Synchronized fun trim(limit: Long) {
        val fs = files().map { Triple(it, it.length(), it.lastModified()) }.sortedBy { it.third }
        var total = fs.sumOf { it.second }
        if (total <= limit) return
        for ((f, len, _) in fs) { if (total <= limit * 0.7) break; if (!busy(f) && f.delete()) total -= len }
        pruneDirs()
    }

    /** Kullanımda olmayan her şeyi siler. */
    @Synchronized fun clear() { files().forEach { if (!busy(it)) it.delete() }; pruneDirs() }

    private fun pruneDirs() = dirs().forEach { d -> d.walkBottomUp().filter { it.isDirectory && it != d && it.list().isNullOrEmpty() && now() - it.lastModified() >= graceMs }.forEach { it.delete() } }
}

fun ImageSniff.ext(f: File): String? = f.inputStream().use { s -> val b = ByteArray(16); val n = s.read(b); if (n <= 0) null else ext(b.copyOf(n)) }
