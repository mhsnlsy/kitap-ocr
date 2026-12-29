package tr.kitapocr.core

/**
 * Atlanan sayfa. [index]: boşluktan sonraki sayfanın listedeki sırası; [after] ve [before] boşluğun iki yanındaki basılı numaralar.
 * [missing] eksik sayfa sayısı; 0 ise numara geriye gitmiştir (sıra karışık).
 */
class PageGap(val index: Int, val after: Int, val before: Int, val missing: Int) {
    val mixed: Boolean get() = missing == 0
    val key: String get() = "$after-$before"
}

/** Basılı sayfa numaralarından atlanmış yaprağı ve karışmış sırayı bulur. */
object PageSequence {
    private val alone = Regex("^[^\\p{L}0-9]*([0-9]{1,4})[^\\p{L}0-9]*$")
    private val left = Regex("^([0-9]{1,4})[^\\p{L}0-9]+\\p{L}[^0-9]*$")
    private val right = Regex("^[^0-9]*\\p{L}[^\\p{L}0-9]+([0-9]{1,4})$")

    /** Sayfanın üstünde ya da altında basılı numara; yoksa veya birden çok aday varsa null. Numaralar ayıklanmadan önceki sözcüklerle çağrılır. */
    fun printed(words: List<WordBox>, edge: Float = .12f): Int? {
        val found = HashSet<Int>()
        for (ws in words.groupBy { it.block to it.line }.values) {
            if (ws.size > 9) continue
            val cy = ws.map { it.y + it.h / 2 }.average(); if (cy > edge && cy < 1 - edge) continue
            val t = ws.sortedBy { it.x }.joinToString(" ") { it.text }.trim()
            // yazıyla birlikte duran numara yalnızca üst başlıkta geçerlidir: alttaki "1 Bkz. …" dipnottur
            val m = alone.find(t) ?: if (cy <= edge) left.find(t) ?: right.find(t) else null
            m?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }?.let { found += it }
        }
        return found.singleOrNull()
    }

    /**
     * [numbers]: kitaptaki sırayla sayfaların basılı numaraları (okunamayan ya da numarasız sayfa null). Yanlış okunmuş tek numara uyarı doğurmasın diye
     * numara, yakınındaki başka bir sayfayla aynı düzene uyuyorsa sayılır. Tarama sürerken en son sayfanın doğrulayanı henüz yoktur; o yalnızca küçük
     * ve çift sayılı (yaprak atlama) boşlukta kabul edilir.
     */
    fun gaps(numbers: List<Int?>): List<PageGap> {
        val v = numbers.withIndex().filter { it.value != null }.map { it.index to it.value!! }
        fun backed(j: Int) = (maxOf(0, j - 3)..minOf(v.lastIndex, j + 3)).any { it != j && v[it].second - v[it].first == v[j].second - v[j].first }
        val ok = ArrayList<Pair<Int, Int>>()
        for (j in v.indices) {
            val p = ok.lastOrNull(); val skip = if (p == null) 0 else (v[j].second - p.second) - (v[j].first - p.first)
            if (backed(j) || j == v.lastIndex && p != null && ok.size >= 2 && skip in 2..10 && skip % 2 == 0) ok += v[j]
        }
        // iki yanı aynı düzende olan kısa ada, hep aynı biçimde yanlış okunmuş numaralardır (43, 4, 5, 46): sayfalar yerli yerindedir
        fun off(k: Int) = ok[k].second - ok[k].first
        var i = 1
        while (i < ok.size) {
            val e = if (off(i) == off(i - 1)) null else (i + 1..minOf(i + 3, ok.lastIndex)).firstOrNull { off(it) == off(i - 1) }
            if (e != null) repeat(e - i) { ok.removeAt(i) } else i++
        }
        return ok.zipWithNext().mapNotNull { (a, b) ->
            val d = (b.second - a.second) - (b.first - a.first)
            when { d > 0 -> PageGap(b.first, a.second, b.second, d); b.second <= a.second -> PageGap(b.first, a.second, b.second, 0); else -> null } // araya giren numarasız levha sorun değildir
        }
    }
}
