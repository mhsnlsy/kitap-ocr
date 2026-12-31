package tr.kitapocr.core

/**
 * Sözcük listeleri: Türkçe (Tesseract "tur" LSTM listesi, ~430 bin çekimli biçim) ve İngilizce (SCOWL + Tesseract "eng" listesi, ~380 bin)
 * ve İspanyolca (RLA-ES sözlüğünün çekimli biçimleri + Tesseract "spa" listesi, ~690 bin).
 * Bellekte yalnızca kullanılan dilin 64 bit özetleri tutulur (~3-5,5 MB).
 */
object Lexicon {
    private fun load(lang: String): LongArray? = runCatching {
        BookLang.with(lang) {
            val out = LongArray(720_000); var n = 0
            if (!forEachLexiconWord(lang) { w -> if (w.isNotEmpty() && n < out.size) out[n++] = h(lower(w)) }) null
            else out.copyOf(n).also { it.sort() }
        }
    }.getOrNull()
    private val tr: LongArray? by lazy { load(BookLang.TR) }
    private val en: LongArray? by lazy { load(BookLang.EN) }
    private val es: LongArray? by lazy { load(BookLang.ES) }
    private val hashes: LongArray? get() = if (BookLang.en) en else if (BookLang.es) es else tr

    val available: Boolean get() = hashes != null

    fun lower(s: String): String = if (!BookLang.tr) s.replace("İ", "i").lowercase() else s.replace('I', 'ı').replace('İ', 'i').lowercase()

    private fun h(s: String): Long { var x = -3750763034362895579L; for (c in s) { x = x xor c.code.toLong(); x *= 1099511628211L }; return x }

    fun contains(word: String): Boolean {
        val a = hashes ?: return false
        val k = h(lower(word)); var lo = 0; var hi = a.size - 1
        while (lo <= hi) { val m = (lo + hi) ushr 1; if (a[m] < k) lo = m + 1 else if (a[m] > k) hi = m - 1 else return true }
        return false
    }
}

/**
 * İki motorun (Tesseract / Paddle) farklarını ve Türkçe'ye özgü karışan harfleri (ı/i, u/ü, g/ğ, c/ç, o/ö, s/ş) sözlükle çözer;
 * noktalama farklarında (" ' - _ ^ ( ) / & . , ; : < > !) iki motorun gördüğü işareti korur.
 */
object Consensus {
    private val pairs = listOf('ı' to 'i', 'I' to 'İ', 'u' to 'ü', 'U' to 'Ü', 'g' to 'ğ', 'G' to 'Ğ', 'c' to 'ç', 'C' to 'Ç', 'o' to 'ö', 'O' to 'Ö', 's' to 'ş', 'S' to 'Ş')
    private val swap: Map<Char, Char> = HashMap<Char, Char>().also { m -> for ((a, b) in pairs) { m[a] = b; m[b] = a } }

    private val FOREIGN = mapOf('ū' to 'ü', 'ù' to 'ü', 'ú' to 'ü', 'Ū' to 'Ü', 'Ù' to 'Ü', 'Ú' to 'Ü', 'ó' to 'ö', 'ò' to 'ö', 'ō' to 'ö', 'Ó' to 'Ö', 'Ò' to 'Ö', 'Ō' to 'Ö', 'í' to 'i', 'ì' to 'i', 'ž' to 'ş', 'Ž' to 'Ş')

    class Split(val lead: String, val core: String, val trail: String)

    fun split(t: String): Split {
        var i = 0; while (i < t.length && !t[i].isLetterOrDigit()) i++
        var j = t.length; while (j > i && !t[j - 1].isLetterOrDigit()) j--
        return Split(t.substring(0, i), t.substring(i, j), t.substring(j))
    }

    private fun checkable(core: String) = core.length >= 4 && core.all { it.isLetter() }

    private fun marks(s: String) = s.count { it in if (BookLang.es) "áéíóúüñÁÉÍÓÚÜÑ" else "öüşçğÖÜŞÇĞ" }
    private fun isAcronym(core: String) = core.length <= 6 && core.all { it.isUpperCase() }

    /** İki sözcük yalnızca karışan harflerde (ı/i, u/ü …) mi ayrılıyor? */
    private fun onlyConfusables(a: String, b: String) = a.length == b.length && a.indices.all { a[it] == b[it] || (if (BookLang.es) b[it] in (swapEs[a[it]] ?: "") else swap[a[it]] == b[it]) }

    /** İspanyolcada karışanlar: vurgulu/vurgusuz ünlü, ü ve ñ; bir de Türkçe modelden kalmış harfler. */
    private val swapEs: Map<Char, String> = mapOf('a' to "á", 'e' to "é", 'i' to "í", 'o' to "ó", 'u' to "úü", 'n' to "ñ", 'á' to "a", 'à' to "áa", 'â' to "áa", 'ã' to "áa", 'é' to "e", 'è' to "ée", 'ê' to "ée", 'í' to "i", 'ì' to "íi", 'î' to "íi", 'ï' to "íi", 'ı' to "ií",
        'ó' to "o", 'ò' to "óo", 'ô' to "óo", 'õ' to "óo", 'ö' to "óo", 'ú' to "uü", 'ù' to "úu", 'û' to "úu", 'ü' to "uú", 'ñ' to "n", 'ń' to "ñn", 'ň' to "ñn", 'ğ' to "g", 'ş' to "s", 'ç' to "c").let { m -> m + m.entries.associate { (k, v) -> k.uppercaseChar() to v.uppercase() }.filterKeys { it !in m } }

    /** Sözlükte olmayan İspanyolca sözcüğün tek harf işareti değişerek sözlüğe giren tek biçimi (corazon → corazón, senor → señor). */
    private fun repairSpanish(core: String): String? {
        val found = LinkedHashSet<String>()
        for (i in core.indices) for (c in swapEs[core[i]].orEmpty()) { val v = core.replaceRange(i, i + 1, c.toString()); if (Lexicon.contains(v)) found += v }
        if (found.isNotEmpty()) return found.singleOrNull()
        // vurgu yanlış ünlüye konmuş (corázon → corazón) ya da iki işaret birden düşmüş
        for (i in core.indices) for (c in swapEs[core[i]].orEmpty()) for (j in i + 1 until core.length) for (d in swapEs[core[j]].orEmpty()) {
            val a = core.toCharArray(); a[i] = c; a[j] = d; val v = a.concatToString(); if (Lexicon.contains(v)) found += v }
        return found.singleOrNull()
    }

    /**
     * Sözlükte OLAN sözcüğe asla dokunulmaz ("oldu" → "öldü" gibi bozulmaları önler).
     * Sözlükte olmayan bir sözcüğün tek (yoksa iki) karışan harf değişimiyle sözlüğe giren TEK biçimini döndürür; yoksa null. */
    fun repairCore(core: String): String? {
        if (BookLang.tr && Lexicon.available) {
            // İstanbul'un: ek ayrı tutulur, sözcüğün kendisi onarılır
            val q = core.indexOfFirst { it == '\'' || it == '\u2019' }
            if (q >= 2) return repairCore(core.substring(0, q))?.let { it + core.substring(q) }
            if (!isAcronym(core)) LetterPairs.wrong[Lexicon.lower(core)]?.let { return cased(it, core) }
            if (Lexicon.lower(core) in LetterPairs.valid) return null
        }
        // Paddle Türkçe harfi başka dilin harfiyle okuyabilir (bugünkū, gózüküyor). Çevriyazıdaki ā, ī ve sözlüğün tanımadığı biçimler olduğu gibi kalır
        if (BookLang.tr && Lexicon.available && core.any { it in FOREIGN }) {
            val t = core.map { FOREIGN[it] ?: it }.joinToString("")
            return if (Lexicon.contains(t)) t else repairCore(t)
        }
        if (!Lexicon.available || !checkable(core) || isAcronym(core) || Lexicon.contains(core)) return null
        if (BookLang.es) return if (core.length > 24) null else repairSpanish(core)
        // İngilizcede yalnızca yanlışlıkla konmuş Türkçe harf geri alınır (wıth → with), işaret eklenmez
        val idx = core.indices.filter { swap.containsKey(core[it]) && (!BookLang.en || core[it] in "ıİüÜğĞçÇöÖşŞ") }
        if (idx.isEmpty() || idx.size > 14) return null
        fun with(vararg at: Int): String { val c = core.toCharArray(); for (k in at) c[k] = swap[c[k]]!!; return c.concatToString() }
        val one = idx.map { with(it) }.filter { Lexicon.contains(it) }.distinct()
        if (one.size == 1) return one[0]
        if (one.size > 1) return null
        val two = HashSet<String>()
        // aynı harfin tüm geçişlerini birlikte değiştir (çarpitilip → çarpıtılıp)
        for (c in idx.map { core[it] }.distinct()) { val v = core.replace(c, swap[c]!!); if (Lexicon.contains(v)) two.add(v) }
        if (idx.size > 8) return if (two.size == 1) two.first() else null
        for (a in idx.indices) for (b in a + 1 until idx.size) { val v = with(idx[a], idx[b]); if (Lexicon.contains(v)) two.add(v) }
        if (two.isNotEmpty() || !BookLang.tr) return if (two.size == 1) two.first() else null
        return inflected(core, idx) ?: repairVY(core)
    }

    /** Sağdaki küçük harfli biçimi [like] gibi büyük harfle yazar (Ister → İster). */
    private fun cased(w: String, like: String): String {
        fun up(c: Char) = if (c == 'i') 'İ' else if (c == 'ı') 'I' else c.uppercaseChar()
        return if (like.length > 1 && like.all { it.isUpperCase() }) w.map { up(it) }.joinToString("") else if (like[0].isUpperCase()) up(w[0]) + w.substring(1) else w
    }

    /** Sözlüğün bilmediği çekim: "birakıyordum" yok, "bırakıyordum" da yok ama "bırakıyor" var, "birakıyor" yok. Kökü en az üç harf daha uzun tanınan tek biçim seçilir. */
    private fun inflected(core: String, idx: List<Int>): String? {
        val at = idx.filter { core[it] in "ıiIİ" }; if (core.length < 7 || at.isEmpty()) return null
        fun stem(w: String): Int { for (k in w.length downTo 4) if (Lexicon.contains(w.substring(0, k))) return k; return 3 }
        val own = stem(core); val seen = HashMap<String, Int>()
        for (a in at.indices) for (b in a until at.size) {
            val c = core.toCharArray(); c[at[a]] = swap[c[at[a]]]!!; if (b != a) c[at[b]] = swap[c[at[b]]]!!
            val v = c.concatToString(); val k = stem(v)
            if (at[b] < k && k >= 5 && k >= own + 3 && core.length - k <= 7) seen[v] = k
        }
        val top = seen.values.maxOrNull() ?: return null
        return seen.filterValues { it == top }.keys.singleOrNull()
    }

    /** Sözlükte olmayan sözcükte y ile okunmuş v (ya da tersi): yayrum → yavrum. Büyük harfle başlayan özel ad olabilir, ona dokunulmaz. */
    private fun repairVY(core: String): String? {
        // "kov|dum" gibi tanınan kök + olağan ek geçerli sözcüktür (koydum yapılmaz); "yay|rum" değildir
        if (core[0].isUpperCase() || (3 until core.length).any { Lexicon.contains(core.substring(0, it)) && core[it] in "dtmlnsaeıiuüycğ" }) return null
        return core.indices.filter { core[it] == 'v' || core[it] == 'y' }.map { core.replaceRange(it, it + 1, if (core[it] == 'v') "y" else "v") }.filter { Lexicon.contains(it) }.distinct().singleOrNull()
    }

    fun repairWord(text: String): String {
        val s = split(text)
        val r = repairCore(s.core) ?: return text
        return s.lead + r + s.trail
    }

    fun repairAll(words: List<WordBox>): List<WordBox> = words.mapIndexed { i, w ->
        // tek başına "©": ardından küçük harfli sözcük geliyorsa telif işareti değil, "o" sözcüğüdür
        val t = if (BookLang.tr && w.text == "©" && words.getOrNull(i + 1)?.text?.firstOrNull()?.isLowerCase() == true) "o" else repairWord(w.text)
        if (t == w.text) w else w.copy(text = t) }

    private fun punct(a: String, b: String, bTrusted: Boolean): String = if (a.isEmpty() && bTrusted) b else a

    /** Aynı konumdaki iki motor kelimesinden doğru olanı seçer. [a] Tesseract, [b] Paddle. */
    fun choose(a: WordBox, b: WordBox): WordBox {
        if (a.text == b.text) return a
        val sa = split(a.text); val sb = split(b.text)
        // Dipnot göndermesi: Paddle üst simgeyi (¹²³) okur, Tesseract onu tırnak ya da eğik çizgi sanır
        if (b.conf >= 0.4f && Footnotes.hasSup(b.text) && !Footnotes.hasSup(a.text)) {
            if (sb.core.isEmpty()) return a.copy(text = b.text)
            val w = if (sa.core == sb.core) sa.core else split(choose(a.copy(text = sa.core), b.copy(text = sb.core)).text).core
            return a.copy(text = (if (Footnotes.hasSup(sb.lead)) sb.lead else sa.lead) + w + (if (Footnotes.hasSup(sb.trail)) sb.trail else sa.trail))
        }
        // "uyandırdı.1": sözcük aynı, Paddle ardındaki gönderme numarasını da görmüş
        if (b.conf >= 0.5f && sa.core.isNotEmpty() && Regex(Regex.escape(sa.core) + "[.,;:!?)\"”’']{0,2}[0-9]{1,3}").matches(sb.core) && sa.core.last().isLetter()) return a.copy(text = sa.lead + sb.core + sb.trail)
        val bTrust = b.conf >= 0.5f; val aTrust = a.conf >= 0.5f
        val winner: WordBox; val ws: Split; val other: Split; val otherTrust: Boolean
        if (sa.core == sb.core) { winner = a; ws = sa; other = sb; otherTrust = bTrust }
        else {
            val ia = Lexicon.contains(sa.core); val ib = Lexicon.contains(sb.core)
            val la = Lexicon.lower(sa.core); val lb = Lexicon.lower(sb.core)
            val pickA = when {
                // biri Türkçede olmayan ya da çok seyrek biçim (kisik/kısık, ye/ve, yar/var)
                BookLang.tr && (LetterPairs.wrong[la] ?: LetterPairs.rare[la]) == lb -> b.conf + 0.3f < a.conf && la !in LetterPairs.wrong
                BookLang.tr && (LetterPairs.wrong[lb] ?: LetterPairs.rare[lb]) == la -> a.conf + 0.3f >= b.conf || lb in LetterPairs.wrong
                ia && !ib -> true
                ib && !ia -> false
                // ikisi de geçerli ve yalnızca ı/i, u/ü … farkı var: ölçümde Tesseract bu harflerde belirgin biçimde daha doğru
                ia && ib && onlyConfusables(sa.core, sb.core) -> {
                    val dots = sa.core.indices.any { sa.core[it] != sb.core[it] && sa.core[it] !in "ıiIİ" }
                    // ö/ü/ş/ç/ğ işareti gürültüyle eklenmez, düşer: işareti güvenle gören motor kazanır
                    if (dots) marks(sa.core) >= marks(sb.core) || b.conf < 0.7f else aTrust || !bTrust
                }
                else -> {
                    val ra = if (!ia) repairCore(sa.core) else null; val rb = if (!ib) repairCore(sb.core) else null
                    when {
                        ra != null && rb == null -> return a.copy(text = mergeP(Split(sa.lead, ra, sa.trail), sb, bTrust))
                        rb != null && ra == null -> return b.copy(text = mergeP(Split(sb.lead, rb, sb.trail), sa, aTrust), x = a.x, y = a.y, w = a.w, h = a.h, line = a.line, block = a.block)
                        ra != null && ra == rb -> return a.copy(text = mergeP(Split(sa.lead, ra, sa.trail), sb, bTrust))
                        else -> a.conf + 0.05f >= b.conf
                    }
                }
            }
            if (pickA) { winner = a; ws = sa; other = sb; otherTrust = bTrust }
            else { winner = b.copy(x = a.x, y = a.y, w = a.w, h = a.h, line = a.line, block = a.block); ws = sb; other = sa; otherTrust = aTrust }
        }
        return winner.copy(text = mergeP(ws, other, otherTrust))
    }

    /** Kazanan sözcüğün noktalaması; boş olan kenara diğer motorun güvenilir işareti eklenir. */
    private fun mergeP(w: Split, other: Split, otherTrust: Boolean): String =
        punct(w.lead, other.lead, otherTrust) + w.core + punct(w.trail, other.trail, otherTrust)

    /** Tesseract aradaki boşluğu görmemiş ("Customsand"): Paddle aynı harfleri ayrı ve sözlükte olan sözcükler hâlinde okuduysa onların sırası. */
    private fun gluedParts(w: WordBox, cx: Float, cy: Float, other: List<WordBox>, used: BooleanArray): List<Int>? {
        fun key(t: String) = BookCompiler.fold(t).replace(" ", "")
        val k = key(w.text); if (k.length < 5 || Lexicon.contains(split(w.text).core)) return null
        val ix = other.indices.filter { i -> val o = other[i]; val ox = o.x + o.w / 2; !used[i] && ox > w.x && ox < w.x + w.w && kotlin.math.abs(o.y + o.h / 2 - cy) <= w.h * 0.6f && o.text.any { it.isLetter() } }.sortedBy { other[it].x }
        if (ix.size < 2 || !ix.all { Lexicon.contains(split(other[it].text).core) }) return null
        val j = ix.joinToString("") { key(other[it].text) }
        return ix.takeIf { j == k || k.length >= 8 && kotlin.math.abs(j.length - k.length) <= 1 && TextMetrics.levenshtein(j.toList(), k.toList()) <= 1 }
    }

    /** İki motorun anlaşamadığı ve sözlüğün de doğrulamadığı sözcüğün güveni buna indirilir: kullanıcıya "düşük güvenli" görünür. */
    const val DOUBT = 0.5f
    internal fun doubt(w: WordBox): WordBox {
        val t = repairWord(w.text); val core = split(t).core
        val sure = core.none { it.isLetterOrDigit() } || t.trimEnd().last() in "-\u2010\u2011\u00AD" || w.conf >= .8f && Lexicon.contains(core)
        return w.copy(text = t, conf = if (sure) w.conf else minOf(w.conf, DOUBT))
    }

    /** Motorlar yalnız ilk harfin büyüklüğünde ayrılıyorsa (Işığı / ışığı) cümle ortasında küçüğü, cümle başında büyüğü alınır. */
    private fun sentenceCase(c: WordBox, a: WordBox, b: WordBox, prev: WordBox?): WordBox {
        val s = split(c.text); val x = split(a.text).core; val y = split(b.text).core
        if (prev == null || s.core.length < 2 || x == y || x.isEmpty() || y.isEmpty() || Lexicon.lower(x) != Lexicon.lower(y) || x.drop(1) != y.drop(1)) return c
        val start = prev.text.trimEnd('"', '\'', '\u201D', '\u2019', ')', '\u00BB').lastOrNull()?.let { it in ".!?:\u2026" } ?: true
        if (!start && !prev.text.last().let { it.isLetter() || it == ',' || it == ';' }) return c
        val pick = if (x[0].isUpperCase() == start) x else y
        return c.copy(text = s.lead + pick + s.trail)
    }

    /** Tesseract tabanlı kelime listesindeki her kelimeyi, kutusuyla örtüşen Paddle kelimesiyle birebir eşleştirip karşılaştırır. */
    fun reconcile(base: List<WordBox>, other: List<WordBox>): List<WordBox> {
        val used = BooleanArray(other.size)
        val out = ArrayList<WordBox>(base.size)
        for (w in base) {
            val cx = w.x + w.w / 2; val cy = w.y + w.h / 2
            val parts = gluedParts(w, cx, cy, other, used)
            if (parts != null) { for (i in parts) { used[i] = true; val o = other[i]; out += o.copy(line = w.line, block = w.block) }; continue }
            var best = -1; var bestOv = 0f
            for ((i, o) in other.withIndex()) {
                if (used[i]) continue
                val ocy = o.y + o.h / 2
                if (kotlin.math.abs(ocy - cy) > w.h * 0.6f) continue
                val ov = minOf(w.x + w.w, o.x + o.w) - maxOf(w.x, o.x)
                val r = ov / minOf(w.w, o.w).coerceAtLeast(1e-4f)
                // bir Paddle kutusu birden çok sözcüğü kapsıyorsa birebir eşleşme değildir
                if (ov / maxOf(w.w, o.w).coerceAtLeast(1e-4f) < 0.55f) continue
                if (r > bestOv && r >= 0.5f && cx in (o.x - o.w * 0.2f)..(o.x + o.w * 1.2f)) { bestOv = r; best = i }
            }
            if (best >= 0) { used[best] = true; val o = other[best]; val c = sentenceCase(choose(w, o), w, o, out.lastOrNull()); out += if (split(w.text).core == split(o.text).core) c else doubt(c) } else out += doubt(w)
        }
        return repairAll(out)
    }
}
