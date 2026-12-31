package tr.kitapocr.core

/** Satır ve sayfa sonu tirelerini birleştirme (saf metin işlemleri). */
object Dehyphenate {
    private const val HY = "\\-\\u2010\\u2011\\u2012\\u2013\\u00AD\\u00AC"
    /** Bölünmüş sözcüğün sonraki parçası: harfler, kesme işaretli ek, iç tireler ve ARDINDAKİ noktalama + dipnot sayısı. */
    private const val TAIL = "(\\p{L}[\\p{L}\\p{M}]*)((?:['\\u2019]\\p{L}+)?(?:-\\p{L}+)*[.,;:!?\\u2026)\\]\\u00BB\"\\u201D'\\u2019]*(?:[0-9]{1,3}(?=\\s|$))?)"
    private val inPage = Regex("(?<![\\p{L}\\p{M}])([\\p{L}\\p{M}]{2,})([$HY])[ \\t]*\\r?\\n([ \\t]*\\r?\\n)?[ \\t]*(\\p{L}[\\p{L}\\p{M}]*)")
    private val dotHyphen = Regex("(?<![\\p{L}\\p{M}.])(\\p{L}{3,})\\.[ \\t]*\\r?\\n[ \\t]*(\\p{Ll}{2,})(?![\\p{L}\\p{M}])")
    private val numberRange = Regex("([0-9])[-\\u2013][ \\t]*\\r?\\n[ \\t]*([0-9])")
    private val endsHyphen = Regex("(?<![\\p{L}\\p{M}])([\\p{L}\\p{M}]{2,})([$HY])[ \\t]*$")
    private val startsWord = Regex("^\\s*$TAIL")
    private val HYPHENATING = setOf("well", "self", "half", "high", "full", "long", "short", "left", "right", "ill", "far", "middle", "present", "old", "hard", "deep")
    private const val VOWELS = "aeıioöuüâîûáéíóúAEIİOÖUÜÂÎÛÁÉÍÓÚ"

    /** Bölünmüş iki parçanın nasıl birleşeceğini söyler: bitişik sözcük, gerçek tireli sözcük ya da null (dokunma). */
    fun join(a: String, hyphen: Char, b: String): String? {
        val glued = a + b; val real = "$a-$b"
        if (hyphen == '\u00AD' || hyphen == '\u00AC') return glued                       // yumuşak tire: her zaman satır sonu bölmesi
        if (b[0].isUpperCase() && !a.all { it.isUpperCase() }) return if (a[0].isUpperCase()) real else null  // Türk-İslam
        if (!Lexicon.available) return glued
        if (BookLang.en) {
            if (a.lowercase() in HYPHENATING && Lexicon.contains(real)) return real        // well-known (sözlükte "wellknown" da var)
            if (Lexicon.contains(glued)) return glued                                      // under-standing
            if (Lexicon.contains(real)) return real                                        // well-known
            if (hyphen == '\u2013' || hyphen == '\u2012') return null
            // bitişiği bilinmeyen, iki yanı da geçerli sözcük gerçek birleşiktir: twentieth-century, ship-owner
            return if (b.length >= 3 && Lexicon.contains(a) && Lexicon.contains(b)) real else glued
        }
        if (Lexicon.contains(real)) return real                                            // sosyo-ekonomik, demir-çelik
        if (Lexicon.contains(glued)) return glued                                          // ya-zılmış
        if (hyphen == '\u2013' || hyphen == '\u2012') return null                         // uzun çizgi ara söz de olabilir; sözlük onaylamadıkça birleştirme
        // çekim eki almış gerçek tireli sözcük: sosyo-ekonomik|lerin
        for (k in b.length - 1 downTo 4) if (Lexicon.contains("$a-${b.substring(0, k)}")) return real
        // Türkçe hece bölmesinde ünsüzle biten parçadan sonra ünlü gelmez (servet-i, sosyal-ekonomik)
        if (a.last() !in VOWELS && b[0] in VOWELS && Lexicon.contains(a) && (b.length == 1 || b.length >= 4)) return real
        // iki tarafı da uzun ve geçerli, bitişiği bilinmeyen sözcük: kültürel-ekonomik
        if (a.length >= 6 && b.length >= 6 && Lexicon.contains(a) && Lexicon.contains(b)) return real
        return glued
    }

    /** Satır sonunda tireyle bölünmüş sözcükleri birleştirir: "ya-\nzılmış" → "yazılmış", "sosyo-\nekonomik" → "sosyo-ekonomik". */
    fun apply(text: String): String {
        // Solgun baskıda satır sonu tiresi nokta okunabilir ("fry." + "ing"): sonraki satır küçük harfle sürüyor ve bitişiği sözlükteyse birleştir
        var cur = if (Lexicon.available) dotHyphen.replace(text) { m -> val g = m.groupValues[1] + m.groupValues[2]; if (Lexicon.contains(g) && !(Lexicon.contains(m.groupValues[2]) && m.groupValues[2].length > 3)) g else m.value } else text
        repeat(4) { // "siyasi-\nekonomik-\ntoplumsal" gibi zincirler için yinele
            val next = inPage.replace(cur) { m ->
                val (a, h, para, b) = m.destructured
                val j = join(a, h[0], b)
                // araya paragraf girmişse yalnızca sözlük sonucu doğruluyorsa birleştir
                if (j == null || para.isNotEmpty() && !Lexicon.contains(j)) m.value else j
            }
            if (next == cur) return numberRange.replace(cur) { m -> m.groupValues[1] + "-" + m.groupValues[2] }
            cur = next
        }
        return numberRange.replace(cur) { m -> m.groupValues[1] + "-" + m.groupValues[2] }
    }

    /** Sayfa sonundaki tireli sözcüğü sonraki (boş olmayan) sayfanın ilk sözcüğüyle, ardındaki noktalamayla birlikte birleştirir. */
    fun joinAcrossPages(texts: List<String>): List<String> {
        val out = texts.toMutableList()
        for (i in 0 until out.size - 1) {
            val a = out[i].trimEnd()
            val e = endsHyphen.find(a) ?: continue
            val n = (i + 1 until out.size).firstOrNull { out[it].isNotBlank() } ?: break
            val m = startsWord.find(out[n]) ?: continue
            val j = join(e.groupValues[1], e.groupValues[2][0], m.groupValues[1]) ?: continue
            out[i] = a.substring(0, e.range.first) + j + m.groupValues[2]
            out[n] = out[n].substring(m.range.last + 1).trimStart(' ', '\t', '\r', '\n')
        }
        return out
    }
}

/** Sayfa tekrarı algılama. */
object TextSimilarity {
    private fun lower(s: String) = Lexicon.lower(s)
    private fun tokens(s: String): Set<String> = Regex("\\p{L}{3,}|[0-9]{2,}").findAll(lower(s)).map { it.value }.toSet()
    /** Rakamlar ve Roma rakamları: "Bölüm I" ile "Bölüm II" aynı sayfa değildir. */
    private fun numbers(s: String): List<String> = Regex("[0-9]+|\\b[IVXL]+\\b").findAll(s).map { it.value }.sorted().toList()

    /** Jaccard benzerliği (0..1); çok kısa metinlerde (< [minTokens] sözcük) -1 döner. */
    fun jaccard(a: String, b: String, minTokens: Int = 25): Float {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.size < minTokens || tb.size < minTokens) return -1f
        val inter = ta.count { it in tb }
        return inter.toFloat() / (ta.size + tb.size - inter)
    }

    /** Aynı sayfanın iki ayrı OCR'ında birkaç sözcük farklı okunur; farklı sayfalar bu değerin çok altında kalır. */
    const val DUPLICATE = 0.7f
    private const val SHORT = 0.88f

    /** İki sayfa metni aynı sayfanın tekrarı mı? Kısa sayfalar (bölüm başlığı, ithaf) harf dizisi karşılaştırmasıyla denetlenir. */
    fun isDuplicate(a: String, b: String): Boolean {
        val j = jaccard(a, b)
        if (j >= 0f) return j >= DUPLICATE
        if (numbers(a) != numbers(b)) return false
        val wa = BookCompiler.fold(a).split(' ').filter { it.isNotEmpty() }; val wb = BookCompiler.fold(b).split(' ').filter { it.isNotEmpty() }
        val ca = wa.joinToString(""); val cb = wb.joinToString(""); val longest = maxOf(ca.length, cb.length)
        if (ca.length < 4 || cb.length < 4) return false
        if (ca == cb) return true
        if (kotlin.math.abs(ca.length - cb.length) > longest * (1 - SHORT)) return false
        val sim = 1f - TextMetrics.levenshtein(ca.toList(), cb.toList()).toFloat() / longest
        // OCR gürültüsü sözcük başına bir harfi bozar; "birinci" ile "ikinci" ise farklı sözcüktür
        if (wa.size == wb.size) return sim >= SHORT && wa.indices.all { wa[it] == wb[it] || wa[it].length >= 5 && wb[it].length >= 5 && TextMetrics.levenshtein(wa[it].toList(), wb[it].toList()) <= 1 }
        return sim >= 0.95f
    }

    fun isShort(s: String) = tokens(s).size < 25
}
