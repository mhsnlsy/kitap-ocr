package tr.kitapocr.core

/** Satır sonu tirelerini birleştirme ve sayfa tekrarı algılama (saf metin işlemleri). */
object Dehyphenate {
    private const val HY = "\\-\\u2010\\u2011\\u2012\\u2013\\u00AD\\u00AC"
    private val inPage = Regex("(\\p{L}{2,})[$HY][ \\t]*\\r?\\n[ \\t]*(\\p{Ll}\\p{L}*)")
    private val endsHyphen = Regex("\\p{L}{2,}[$HY][ \\t]*$")
    private val startsWord = Regex("^\\s*(\\p{Ll}\\p{L}*)")

    /**
     * Satır sonunda tireyle bölünmüş sözcükleri birleştirir: "ya-\nzılmış" → "yazılmış".
     * Sonraki satır büyük harfle başlıyorsa (örn. "Türk-\nİslam") gerçek tire sayılır ve korunur.
     */
    fun apply(text: String): String = inPage.replace(text) { it.groupValues[1] + it.groupValues[2] }

    /** Sayfa sonundaki tireli sözcüğü sonraki sayfanın ilk sözcüğüyle birleştirir. */
    fun joinAcrossPages(texts: List<String>): List<String> {
        val out = texts.toMutableList()
        for (i in 0 until out.size - 1) {
            val a = out[i].trimEnd()
            if (!endsHyphen.containsMatchIn(a)) continue
            val m = startsWord.find(out[i + 1]) ?: continue
            out[i] = a.dropLast(1) + m.groupValues[1]
            out[i + 1] = out[i + 1].substring(m.range.last + 1).trimStart(' ', '\t')
        }
        return out
    }
}

object TextSimilarity {
    private fun tokens(s: String): Set<String> =
        Regex("\\p{L}{3,}").findAll(s.lowercase(java.util.Locale("tr"))).map { it.value }.toSet()

    /** Jaccard benzerliği (0..1); çok kısa metinlerde (≤ [minTokens] sözcük) -1 döner: karşılaştırma güvenilmez. */
    fun jaccard(a: String, b: String, minTokens: Int = 25): Float {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.size < minTokens || tb.size < minTokens) return -1f
        val inter = ta.count { it in tb }
        return inter.toFloat() / (ta.size + tb.size - inter)
    }

    const val DUPLICATE = 0.9f
}
