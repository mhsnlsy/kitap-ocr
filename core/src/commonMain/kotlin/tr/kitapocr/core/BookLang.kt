package tr.kitapocr.core

/**
 * İşlenen kitabın dili ("tr", "en" ya da "es"). Sözlük, harf onarımı, tire birleştirme, bölüm adları ve EPUB etiketleri buna göre seçilir.
 * Değer iş parçacığına özeldir: Türkçe kitap okunurken İngilizce kitap dışa aktarılabilir.
 */
object BookLang {
    const val TR = "tr"; const val EN = "en"; const val ES = "es"
    val current: String get() = langSlot() ?: TR
    val en: Boolean get() = current == EN
    val es: Boolean get() = current == ES
    val tr: Boolean get() = current == TR

    /** Desteklenmeyen dil kodu İngilizce sayılır (Latin harfli genel kurallar). */
    fun of(code: String?): String { val c = code?.lowercase().orEmpty(); return if (c.isBlank() || c.startsWith("tr") || c.startsWith("tur")) TR else if (c == "es" || c.startsWith("es-") || c.startsWith("es_") || c.startsWith("spa")) ES else EN }
    fun tesseract(code: String?): String = when (of(code)) { TR -> "tur"; ES -> "spa"; else -> "eng" }

    fun <T> with(code: String?, block: () -> T): T { val old = langSlot(); setLangSlot(of(code)); try { return block() } finally { setLangSlot(old) } }
    private val trWords = "ve bir bu için ile olarak gibi daha çok olan ama ancak değil kadar sonra ise her göre kendi olduğu olduğunu ya şu en ne da de".split(' ').toSet() - setOf("en", "ne", "ya", "da", "de")
    private val enWords = "the of and to in is that was for with as on by at from which his her their were this had not are be it he they have but or an we you she has been would when who there".split(' ').toSet()
    private val esWords = "el la los las un una unos unas que y del con por para su sus se al como más pero fue era muy sin sobre también hasta desde donde había lo es son esta este entre cuando ya porque todo ni si nos le les yo sólo solo estaba tenía hay cada otra otro".split(' ').toSet()
    /** Öteki Latin dillerinde bulunmayan sık sözcükler: Portekizce, İtalyanca, Fransızca sayfa İspanyolca sanılmaz. */
    private val esOnly = "el los las y pero muy había también hasta estaba tenía hay unos unas fue son".split(' ').toSet()

    /** Metnin dili ("tr"/"en"/"es"); az ya da karışık metinde ve başka dillerde null. Sık geçen küçük sözcükler sayılır; sözlük gerekmez. */
    fun detect(text: String): String? {
        var tr = 0; var en = 0; var es = 0; var n = 0; val seen = HashSet<String>(); val esSeen = HashSet<String>()
        for (w in text.lowercase().split(Regex("[^a-zçğıöşüáéíóúñ]+"))) { if (w.isEmpty()) continue; n++; if (w in trWords) tr++; if (w in enWords) { en++; seen += w }; if (w in esWords) { es++; if (w in esOnly) esSeen += w } }
        if (n < 20) return null
        if (es >= 5 && es * 6 >= n && es >= (tr + en) * 3 && esSeen.size >= 2 && ("y" in esSeen || "el" in esSeen || "los" in esSeen)) return ES
        return when { tr >= 3 && tr >= en * 3 && tr * 25 >= n -> TR; en >= 4 && en >= tr * 3 && en * 8 >= n -> EN; else -> {
            // az sözcüklü sayfa (tablo, örnek listesi): en az üç ayrı İngilizce sözcük ve neredeyse hiç Türkçe yok
            if (en >= 5 && en >= tr * 4 && en * 20 >= n && seen.size >= 3) EN else null } }
    }

    /** Kitabın dili: sayfaların (dil, sözcük sayısı) toplamında çoğunluk; eşitlikte eldeki dil kalır. */
    fun majority(current: String, pages: List<Pair<String, Int>>): String {
        val s = pages.groupBy { of(it.first) }.mapValues { e -> e.value.sumOf { it.second } }
        val c = of(current); return s.entries.maxByOrNull { it.value }?.takeIf { it.value > (s[c] ?: 0) }?.key ?: c
    }

    internal fun t(tr: String, english: String, spanish: String) = if (en) english else if (es) spanish else tr
}

/** İş parçacığına özel dil gözü. */
internal expect fun langSlot(): String?
internal expect fun setLangSlot(v: String?)
