package tr.kitapocr.core

/**
 * İşlenen kitabın dili ("tr" ya da "en"). Sözlük, harf onarımı, tire birleştirme, bölüm adları ve EPUB etiketleri buna göre seçilir.
 * Değer iş parçacığına özeldir: Türkçe kitap okunurken İngilizce kitap dışa aktarılabilir.
 */
object BookLang {
    const val TR = "tr"; const val EN = "en"
    val current: String get() = langSlot() ?: TR
    val en: Boolean get() = current == EN

    /** Desteklenmeyen dil kodu İngilizce sayılır (Latin harfli genel kurallar). */
    fun of(code: String?): String = if (code.isNullOrBlank() || code.lowercase().let { it.startsWith("tr") || it.startsWith("tur") }) TR else EN
    fun tesseract(code: String?): String = if (of(code) == TR) "tur" else "eng"

    fun <T> with(code: String?, block: () -> T): T { val old = langSlot(); setLangSlot(of(code)); try { return block() } finally { setLangSlot(old) } }
    private val trWords = "ve bir bu için ile olarak gibi daha çok olan ama ancak değil kadar sonra ise her göre kendi olduğu olduğunu ya şu en ne da de".split(' ').toSet() - setOf("en", "ne", "ya", "da", "de")
    private val enWords = "the of and to in is that was for with as on by at from which his her their were this had not are be it he they have but or an we you she has been would when who there".split(' ').toSet()

    /** Metnin dili ("tr"/"en"); az ya da karışık metinde ve başka dillerde null. Sık geçen küçük sözcükler sayılır; sözlük gerekmez. */
    fun detect(text: String): String? {
        var tr = 0; var en = 0; var n = 0; val seen = HashSet<String>()
        for (w in text.lowercase().split(Regex("[^a-zçğıöşü]+"))) { if (w.isEmpty()) continue; n++; if (w in trWords) tr++; if (w in enWords) { en++; seen += w } }
        if (n < 20) return null
        return when { tr >= 3 && tr >= en * 3 && tr * 25 >= n -> TR; en >= 4 && en >= tr * 3 && en * 8 >= n -> EN; else -> {
            // az sözcüklü sayfa (tablo, örnek listesi): en az üç ayrı İngilizce sözcük ve neredeyse hiç Türkçe yok
            if (en >= 5 && en >= tr * 4 && en * 20 >= n && seen.size >= 3) EN else null } }
    }

    /** Kitabın dili: sayfaların (dil, sözcük sayısı) toplamında çoğunluk; eşitlikte eldeki dil kalır. */
    fun majority(current: String, pages: List<Pair<String, Int>>): String {
        val s = pages.groupBy { of(it.first) }.mapValues { e -> e.value.sumOf { it.second } }
        val c = of(current); return s.entries.maxByOrNull { it.value }?.takeIf { it.value > (s[c] ?: 0) }?.key ?: c
    }

    internal fun t(tr: String, english: String) = if (en) english else tr
}

/** İş parçacığına özel dil gözü. */
internal expect fun langSlot(): String?
internal expect fun setLangSlot(v: String?)
