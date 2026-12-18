package tr.kitapocr.core

import java.text.Normalizer

/** CER / WER ve Türkçe karakter hata sayımı (Levenshtein hizalaması). */
object TextMetrics {
    val TURKISH_SPECIAL: Set<Char> = "ıİşŞğĞçÇöÖüÜ".toSet()

    data class Result(
        val cer: Double, val wer: Double,
        val charEdits: Int, val refChars: Int,
        val wordEdits: Int, val refWords: Int,
        /** Referanstaki Türkçe karakterlerin yanlış/eksik tanınma sayısı + fazladan eklenen Türkçe karakterler */
        val turkishCharErrors: Int,
        val turkishCharsInRef: Int,
    )

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFC).replace('\u00AD', ' ')
            .replace(Regex("\\s+"), " ").trim()

    fun evaluate(reference: String, hypothesis: String): Result {
        val r = normalize(reference); val h = normalize(hypothesis)
        val ops = alignChars(r, h)
        var edits = 0; var tr = 0
        for (op in ops) {
            when (op.kind) {
                'S' -> { edits++; if (op.ref in TURKISH_SPECIAL || op.hyp in TURKISH_SPECIAL) tr++ }
                'D' -> { edits++; if (op.ref in TURKISH_SPECIAL) tr++ }
                'I' -> { edits++; if (op.hyp in TURKISH_SPECIAL) tr++ }
            }
        }
        val rw = r.split(' ').filter { it.isNotEmpty() }; val hw = h.split(' ').filter { it.isNotEmpty() }
        val wEdits = levenshtein(rw, hw)
        return Result(
            cer = if (r.isEmpty()) 0.0 else edits.toDouble() / r.length,
            wer = if (rw.isEmpty()) 0.0 else wEdits.toDouble() / rw.size,
            charEdits = edits, refChars = r.length, wordEdits = wEdits, refWords = rw.size,
            turkishCharErrors = tr, turkishCharsInRef = r.count { it in TURKISH_SPECIAL },
        )
    }

    private class Op(val kind: Char, val ref: Char, val hyp: Char)

    private fun alignChars(a: String, b: String): List<Op> {
        val n = a.length; val m = b.length
        // Bellek: (n+1)*(m+1) kısa int; sayfa başı birkaç bin karakter için yeterli
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        for (i in 1..n) for (j in 1..m) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j - 1] + c, d[i - 1][j] + 1, d[i][j - 1] + 1)
        }
        val ops = ArrayList<Op>()
        var i = n; var j = m
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (a[i - 1] == b[j - 1]) 0 else 1)) {
                if (a[i - 1] != b[j - 1]) ops += Op('S', a[i - 1], b[j - 1]); i--; j--
            } else if (i > 0 && d[i][j] == d[i - 1][j] + 1) { ops += Op('D', a[i - 1], ' '); i-- }
            else { ops += Op('I', ' ', b[j - 1]); j-- }
        }
        return ops
    }

    fun <T> levenshtein(a: List<T>, b: List<T>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1); cur[0] = i
            for (j in 1..b.size) cur[j] = minOf(prev[j - 1] + (if (a[i - 1] == b[j - 1]) 0 else 1), prev[j] + 1, cur[j - 1] + 1)
            prev = cur
        }
        return prev[b.size]
    }
}
