package tr.kitapocr.core

import java.io.File

/** Sayfa tekrar bağları için veritabanından bağımsız kararlar. */
object DupLinks {
    class Page(val id: Long, val position: Int, val dupOf: Long?, val keep: Boolean, val done: Boolean, val text: String)

    /** [target] hangi sayfanın tekrarı? Kullanıcı "tekrar değil" dediyse ([Page.keep]) her zaman null. */
    fun find(target: Page, all: List<Page>): Long? {
        if (target.keep || !target.done) return null
        val before = all.filter { it.position < target.position && it.dupOf == null && it.done && it.id != target.id }.sortedByDescending { it.position }
        if (before.isEmpty()) return null
        // Kısa sayfada (kitap adı, bölüm başlığı) yinelenen metin olağandır: yalnızca hemen önceki sayfayla karşılaştır
        val cand = if (TextSimilarity.isShort(target.text)) before.take(1) else before
        return cand.firstOrNull { TextSimilarity.isDuplicate(it.text, target.text) }?.id
    }

    /** Asıl sayfa silinince: ilk tekrar asıl olur (null), kalanlar ona bağlanır. Dönen eşleme yalnızca değişen sayfaları içerir. */
    fun afterDelete(deletedId: Long, rest: List<Page>): Map<Long, Long?> {
        val dups = rest.filter { it.dupOf == deletedId }.sortedBy { it.position }
        if (dups.isEmpty()) return emptyMap()
        val heir = dups.first().id
        return dups.associate { it.id to (if (it.id == heir) null else heir) }
    }
}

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

/**
 * Canlı taramada "yeni sayfa hazır" kararı. Aynı zemin ve sayfa düzeni yüzünden farklı iki sayfanın küçük görüntüsü çok benzeyebilir;
 * bu yüzden benzerliğin yanında sayfa çevirme HAREKETİ de izlenir.
 */
class PageTurnDetector(private val stableNeeded: Int = 4) {
    private var ref: FloatArray? = null
    private var prev: FloatArray? = null
    private var stable = 0
    private var moved = false

    /** Çekilen sayfanın karesi; null ise ilk/yeniden tarama: hareket beklenmez. */
    @Synchronized fun reset(reference: FloatArray?) { ref = reference; prev = null; stable = 0; moved = false }

    /** Kareyi işler; sayfa değişmiş ve görüntü sabitlenmişse true. */
    @Synchronized fun feed(t: FloatArray): Boolean {
        val p = prev; prev = t
        if (p != null && FrameDiff.meanAbsDiff(p, t) < 2.5f) stable++ else stable = 0
        if (p != null && FrameDiff.meanAbsDiff(p, t) > 8f) moved = true
        val r = ref
        if (r != null && (FrameDiff.ncc(r, t) < FrameDiff.SAME_PAGE || FrameDiff.meanAbsDiff(r, t) > 14f)) moved = true
        return (r == null || moved) && stable >= stableNeeded && FrameDiff.contrast(t) > 12f
    }
}

/** Dosya türünü uzantıya değil içeriğe göre belirler (telefonlar HEIC dosyasını .jpg adıyla verebilir). */
object ImageSniff {
    fun ext(b: ByteArray): String? {
        fun u(i: Int) = b[i].toInt() and 255
        return when {
            b.size >= 3 && u(0) == 0xFF && u(1) == 0xD8 && u(2) == 0xFF -> "jpg"
            b.size >= 8 && u(0) == 0x89 && u(1) == 0x50 && u(2) == 0x4E && u(3) == 0x47 -> "png"
            b.size >= 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "webp"
            b.size >= 12 && String(b, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> "heic"
            else -> null
        }
    }
    fun ext(f: File): String? = f.inputStream().use { s -> val b = ByteArray(16); val n = s.read(b); if (n <= 0) null else ext(b.copyOf(n)) }
}

/** Fotoğrafsız PDF için yazı yerleşimi: satır başına tek punto ve ortak taban çizgisi. */
object PageLayoutText {
    class Placed(val text: String, val x: Float, val baseline: Float, val size: Float, val scaleX: Float)

    private const val DESC = "gjpqyçşĞ,;()[]{}QÇŞ/|"
    private const val XONLY = "aceımnorsuvwxz.…-–"

    /** [measure]: sözcüğün 1 puntodaki doğal genişliği. Koordinatlar [pw]×[ph] sayfaya göredir. */
    fun place(words: List<WordBox>, pw: Float, ph: Float, measure: (String) -> Float): List<Placed> {
        val lines = words.filter { it.text.isNotBlank() && it.w > 0 && it.h > 0 }.groupBy { it.block to it.line }.values
        val raw = lines.associateWith { ws ->
            val nat = ws.sumOf { measure(it.text).toDouble() }.toFloat().coerceAtLeast(1e-3f)
            val byWidth = ws.sumOf { (it.w * pw).toDouble() }.toFloat() / nat
            // genişlikten bulunan punto, satır yüksekliğini aşamaz
            minOf(byWidth, ws.maxOf { it.h } * ph * 1.25f).coerceIn(3f, 120f)
        }
        // aynı paragrafta puntolar yakınsa ortanca değerde eşitle
        val byBlock = lines.groupBy { it.first().block }.mapValues { (_, ls) -> ls.map { raw.getValue(it) }.sorted().let { it[it.size / 2] } }
        val out = ArrayList<Placed>()
        for (ws in lines) {
            val med = byBlock.getValue(ws.first().block); val r = raw.getValue(ws)
            val size = if (kotlin.math.abs(r - med) <= med * 0.2f) med else r
            val base = ws.map { w ->
                val hh = w.h * ph; val cy = (w.y + w.h / 2) * ph
                val desc = w.text.any { it in DESC }; val xonly = w.text.all { it in XONLY }
                cy + size * when { hh > size * 1.05f || desc && !xonly && w.text.any { it !in XONLY && it !in DESC } -> 0.25f; desc -> 0.13f; xonly -> 0.23f; else -> 0.35f }
            }
            // eğik satır: taban çizgisini doğru ile uydur
            val xs = ws.map { (it.x + it.w / 2) * pw }
            val mx = xs.average().toFloat(); val my = base.average().toFloat()
            val sxx = xs.sumOf { ((it - mx) * (it - mx)).toDouble() }.toFloat()
            val slope = if (ws.size < 4 || sxx < 1f) 0f else (xs.indices.sumOf { ((xs[it] - mx) * (base[it] - my)).toDouble() }.toFloat() / sxx).coerceIn(-0.12f, 0.12f)
            for ((i, w) in ws.withIndex()) {
                val nat = measure(w.text) * size
                // Paddle kutuları birbirine değer: sözcükler yapışmasın diye bitişik kenarlardan boşluk payı bırak
                val need = 0.2f * size
                fun lack(l: WordBox, r: WordBox) = (need - (r.x - l.x - l.w) * pw).coerceIn(0f, need) / 2
                val left = if (i > 0) lack(ws[i - 1], w) else 0f; val right = if (i < ws.lastIndex) lack(w, ws[i + 1]) else 0f
                val target = (w.w * pw - left - right).coerceAtLeast(1f)
                // sondaki boşluk karakteri kopyalama ve aramada sözcükleri ayırır
                out += Placed(if (i < ws.lastIndex) w.text + " " else w.text, w.x * pw + left, my + slope * (xs[i] - mx), size, if (nat > 0) (target / nat).coerceIn(0.6f, 1.5f) else 1f)
            }
        }
        return out
    }
}
