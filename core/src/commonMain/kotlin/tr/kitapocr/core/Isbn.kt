package tr.kitapocr.core

/** ISBN doğrulama (çevrimdışı). Barkodu Android'de ZXing, iPhone'da sistem okur. */
object Isbn {
    /** Metindeki ilk geçerli ISBN-13 (978/979) ya da ISBN-10'u bulur ve 13 haneye çevirir; "ISBN-13: 978-…" gibi etiketler sorun olmaz. */
    fun normalize(raw: String): String? {
        val s = raw.uppercase().replace(Regex("[\\u2010-\\u2015]"), "-").replace(Regex("ISBN[- ]?1[03]\\b"), " ")
        for (m in Regex("[0-9X](?:[- ]?[0-9X])*").findAll(s)) {
            val c = m.value.filter { it in '0'..'9' || it == 'X' }
            for (i in 0..c.length - 13) c.substring(i, i + 13).let { w -> if ('X' !in w && (w.startsWith("978") || w.startsWith("979")) && ean13Ok(w)) return w }
            if (c.length == 10 && isbn10Ok(c)) return to13(c)
        }
        return null
    }

    /** Yayın grubundan kitabın olası dili: 975/605/625 979-8-/978-0,1, 978-84 gibi; bilinmiyorsa null. */
    fun language(isbn: String): String? { val n = normalize(isbn) ?: return null
        return when { listOf("978975", "978605", "978625", "978994").any { n.startsWith(it) } -> if (n.startsWith("978994") && !n.startsWith("9789944")) null else BookLang.TR; n.startsWith("9780") || n.startsWith("9781") || n.startsWith("9798") -> BookLang.EN
            listOf("97884", "978950", "978987", "978607", "978968", "978970", "978956", "978958", "978980", "978612", "9789972", "9789974").any { n.startsWith(it) } -> BookLang.ES; else -> null } }

    private fun ean13Ok(s: String): Boolean {
        var sum = 0
        for (i in 0 until 12) sum += (s[i] - '0') * (if (i % 2 == 0) 1 else 3)
        return (10 - sum % 10) % 10 == s[12] - '0'
    }

    private fun isbn10Ok(s: String): Boolean {
        var sum = 0
        for (i in 0 until 10) {
            val c = s[i]
            val v = if (c == 'X') { if (i != 9) return false; 10 } else if (c.isDigit()) c - '0' else return false
            sum += v * (10 - i)
        }
        return sum % 11 == 0
    }

    fun to13(isbn10: String): String {
        val b = "978" + isbn10.substring(0, 9)
        var sum = 0
        for (i in 0 until 12) sum += (b[i] - '0') * (if (i % 2 == 0) 1 else 3)
        return b + ((10 - sum % 10) % 10)
    }

    /** Okunabilir gösterim: 978-975-... yerine yalın rakamlar; tire koymak ülke aralıklarını bilmeyi gerektirir. */
    fun display(isbn: String) = isbn
}
