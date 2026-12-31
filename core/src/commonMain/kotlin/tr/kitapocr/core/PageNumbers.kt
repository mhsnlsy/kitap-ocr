package tr.kitapocr.core

/** Sayfa numarası satırlarını (sayfanın en üst/alt şeridinde, tek başına duran sayılar) OCR sonucundan çıkarır. */
object PageNumbers {
    private const val DECOR = "[\\-\\u2013\\u2014.\\u2022\\u00B7*|\\s]*"
    // Roma rakamı yalnızca i/v/x: "dil", "mil", "ilim" gibi sözcükler sayı sanılmasın
    private val numberLine = Regex("^$DECOR([0-9]{1,4}|[ivx]{1,7}|[IVX]{1,7})$DECOR$")
    private val headerLeft = Regex("^[0-9]{1,4}\\s*[\\u2022\\u00B7|\\u25A0\\u25AA\\u25CF*]\\s*\\p{L}.*$")
    private val headerRight = Regex("^.*\\p{L}\\s*[\\u2022\\u00B7|\\u25A0\\u25AA\\u25CF*]\\s*[0-9]{1,4}$")

    fun strip(words: List<WordBox>, edge: Float = 0.12f): List<WordBox> {
        if (words.isEmpty()) return words
        val lines = words.groupBy { it.block to it.line }
        // İçindekiler sayfası: satır sonlarındaki/ayrı sütundaki numaralar içeriktir; sayfanın kendi numarasını derleyici ayıklar
        if (lines.values.count { ws -> ws.last().text.matches(Regex(".*[0-9]")) } >= 5 && lines.values.take(3).any { ws -> BookCompiler.fold(ws.joinToString(" ") { it.text }).let { f -> f.startsWith("icindekiler") || BookLang.es && (f == "indice" || f == "contenido" || f == "sumario") } }) return words
        if (lines.values.count { ws -> numberLine.matches(ws.joinToString(" ") { it.text }) } >= 4) return words
        val remove = HashSet<Pair<Int, Int>>()
        for ((key, ws) in lines) {
            if (ws.size > 9) continue
            val cy = ws.map { it.y + it.h / 2 }.average()
            if (cy > edge && cy < 1 - edge) continue
            // Gövdenin parçası olan satır (ör. son satırda tek kalan "1923.") sayfa numarası değildir
            val top = ws.minOf { it.y }; val bottom = ws.maxOf { it.y + it.h }; val lh = bottom - top
            val gap = lines.filterKeys { it != key }.values.minOfOrNull { o -> maxOf(o.minOf { it.y } - bottom, top - o.maxOf { it.y + it.h }) } ?: 1f
            if (gap < lh * 0.6f && lines.keys.any { it != key && it.first == key.first }) continue
            val text = ws.joinToString(" ") { it.text }
            if (ws.size <= 4 && numberLine.matches(text) || headerLeft.matches(text) || headerRight.matches(text)) remove += key
        }
        return if (remove.isEmpty()) words else words.filter { (it.block to it.line) !in remove }
    }
}

/**
 * Kitap boyunca yinelenen üst başlıkları ("12 Önsöz", "Önsöz 13") akan metinden çıkarır; aksi hâlde sayfa sonu/başı birleşmesi araya giren
 * başlıkta kopar. Yalnızca en az [MIN] sayfada aynı metinle başlayan kısa ilk satırlar silinir.
 */
object RunningHeaders {
    const val MIN = 3
    private fun key(line: String): String? {
        val k = Lexicon.lower(line).filter { it.isLetter() }
        return if (k.length < 3 || line.trim().split(Regex("\\s+")).size > 8) null else k
    }

    /** [editable] false olan (elle düzeltilmiş) sayfalar sayıma katılır ama değiştirilmez. */
    fun strip(texts: List<String>, editable: List<Boolean> = texts.map { true }): List<String> {
        val firsts = texts.map { t -> t.trimStart().lineSequence().firstOrNull()?.let { key(it) } }
        val freq = firsts.filterNotNull().groupingBy { it }.eachCount()
        val seen = HashSet<String>()
        return texts.mapIndexed { i, t ->
            val k = firsts[i]
            // numarasız ilk geçiş bölümün kendi başlığıdır, silinmez
            val heading = k != null && seen.add(k) && t.trimStart().lineSequence().first().none { it.isDigit() }
            if (k == null || heading || !editable[i] || freq.getValue(k) < MIN) t
            else t.trimStart().substringAfter('\n', "").trimStart('\n', ' ', '\r')
        }
    }
}
