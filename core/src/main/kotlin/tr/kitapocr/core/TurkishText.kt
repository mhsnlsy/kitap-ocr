package tr.kitapocr.core

/** Çok dilli OCR modellerinin Türkçe için sık ürettiği benzer-glif karakterlerini düzeltir. */
object TurkishText {
    private val map = mapOf(
        "ș" to "ş", "Ș" to "Ş", "ş" to "ş", "ŝ" to "ş", "Ŝ" to "Ş",
        "ț" to "ţ".let { "t" }, "ǧ" to "ğ", "ĝ" to "ğ", "Ĝ" to "Ğ",
        "ı" to "ı", "ɪ" to "ı",
    )
    fun fixChar(c: String): String = map[c] ?: c
    fun fix(s: String): String = buildString { for (ch in java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)) append(fixChar(ch.toString())) }
}
