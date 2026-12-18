package tr.kitapocr.core

/**
 * Elle düzeltilmiş metni orijinal OCR kelime kutularına hizalar.
 * Böylece düzeltilmiş metin EPUB/PDF metin katmanında doğru konumda yer alır.
 */
object WordAligner {
    private const val GAP = 10

    private fun sub(a: String, b: String): Int {
        if (a == b) return 0
        val dist = TextMetrics.levenshtein(a.toList(), b.toList())
        return (dist * 10 / maxOf(a.length, b.length, 1)).coerceAtMost(9) + 1
    }

    fun align(original: List<WordBox>, corrected: String): List<WordBox> {
        val tokens = corrected.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (original.isEmpty() || tokens.isEmpty()) return emptyList()
        val n = original.size; val m = tokens.size
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i * GAP
        for (j in 0..m) d[0][j] = j * GAP
        for (i in 1..n) for (j in 1..m)
            d[i][j] = minOf(d[i - 1][j - 1] + sub(original[i - 1].text, tokens[j - 1]), d[i - 1][j] + GAP, d[i][j - 1] + GAP)
        val res = arrayOfNulls<WordBox>(m)
        var i = n; var j = m
        while (i > 0 && j > 0) {
            when {
                d[i][j] == d[i - 1][j - 1] + sub(original[i - 1].text, tokens[j - 1]) -> {
                    res[j - 1] = original[i - 1].copy(text = tokens[j - 1]); i--; j--
                }
                d[i][j] == d[i - 1][j] + GAP -> i--
                else -> j--
            }
        }
        // Eşleşmeyen (eklenen) kelimeler: önceki kutunun hemen sağına, yoksa sonrakinin soluna yerleştirilir
        for (k in 0 until m) if (res[k] == null) {
            val prev = (k - 1 downTo 0).firstNotNullOfOrNull { res[it] }
            val nxt = (k + 1 until m).firstNotNullOfOrNull { res[it] }
            val ref = prev ?: nxt ?: original.first()
            val w = ref.w.coerceAtLeast(0.01f)
            res[k] = if (prev != null)
                prev.copy(text = tokens[k], x = (prev.x + prev.w).coerceAtMost(0.995f), w = minOf(w, 1f - prev.x - prev.w).coerceAtLeast(0.005f), conf = 1f)
            else
                ref.copy(text = tokens[k], x = (ref.x - w).coerceAtLeast(0f), w = minOf(w, ref.x).coerceAtLeast(0.005f), conf = 1f)
        }
        return res.map { it!! }
    }
}
