package tr.kitapocr.core

/** Kitabın bir dipnotu. [label] basılı numarası ya da işareti (*), [section] ait olduğu bölümün sırası. */
class BookNote(val id: Int, var label: String, val section: Int, val page: Int, val linked: Boolean) {
    internal val lines = ArrayList<String>()
    val text: String get() = Dehyphenate.apply(lines.joinToString("\n")).replace(Regex("\\s*\n\\s*"), " ").trim()
}

/** Sayfa altındaki dipnotları gövdeden ayırır ve metindeki gönderme numaralarını tek karakterlik işaretlere çevirir. */
internal class Footnotes {
    val notes = ArrayList<BookNote>()
    private var open: BookNote? = null
    private var lastNumber = 0
    private var lastSection = -1

    companion object {
        private const val BASE = 0xE000
        internal const val MAX = 6300 // Unicode özel alanı: OCR metninde bulunmaz
        fun mark(id: Int) = (BASE + id).toChar()
        fun isMark(c: Char) = c in '\uE000'..'\uF8FF'
        fun plain(s: String) = if (s.none(::isMark)) s else s.filterNot(::isMark)
        fun idOf(c: Char) = c.code - BASE

        private const val SUP = "⁰¹²³⁴⁵⁶⁷⁸⁹"
        private const val SYM = "*†‡"
        /** Numara yerine yıldız ya da haç: "*", "**", "†". */
        fun isSym(label: String) = label.isNotEmpty() && label.all { it in SYM }
        /** Not metninin önündeki yazılış: "3." ama "*". */
        fun lead(label: String) = if (isSym(label)) label else "$label."
        fun hasSup(s: String) = s.any { it in SUP }
        private fun supToInt(s: String) = s.map { '0' + SUP.indexOf(it) }.joinToString("").toIntOrNull()
        private fun toSup(n: Int) = n.toString().map { SUP[it - '0'] }.joinToString("")
        /** Numaradan sonraki noktalama atlanır; harf, rakam ya da açılış tırnağı/ayracı metnin başıdır. */
        private fun body(t: String): String { val i = t.indexOfFirst { it.isLetterOrDigit() || it in SUP || it in "\"“«([" }; return if (i < 0) "" else t.substring(i) }
        // Olumsuz karakter kümeleri iPhone'un düzenli ifade motorunda farklı davrandığından ayrıştırma elle yapılır
        internal fun supLabel(t: String): Pair<String, String>? { val n = t.takeWhile { it in SUP }.take(3); return if (n.isEmpty()) null else n to body(t.substring(n.length)) }
        internal fun numLabel(t: String): Pair<String, String>? { val n = t.takeWhile { it in '0'..'9' }; return if (n.length !in 1..3) null else n to body(t.substring(n.length)) }
        /** "* Bilecik…" → ("*", "Bilecik…"). Yalnız yıldızdan oluşan ayraç satırı ("* * *") not değildir. */
        internal fun symLabel(t: String): Pair<String, String>? {
            val n = t.takeWhile { it in SYM }; if (n.length !in 1..3 || n.any { it != n[0] }) return null
            val r = t.substring(n.length).trimStart(); return if (r.firstOrNull()?.let { it.isLetterOrDigit() || it in "\"“«([" } == true) n to r else null
        }
        /** [n] işaretinin sözcüğe bitişik göndermesi: "Lefke'de*". */
        internal fun symRef(n: String) = n.map { if (it == '*') "\\*" else it.toString() }.joinToString("").let { Regex("(?<=[\\p{L}0-9][.,;:!?…\"”»)\\]'’]{0,3}) ?$it(?![$SYM\\p{L}0-9])") }
        internal fun badLabel(t: String): String? {
            val n = t.takeWhile { !it.isWhitespace() }; if (n.length !in 1..2 || n.any { it.isLetterOrDigit() || it in SUP || it in "\"“«([-–—" }) return null
            return t.substring(n.length).trimStart().takeIf { it.firstOrNull()?.isLetter() == true }
        }
    }

    private fun charW(l: BookCompiler.Line) = if (l.text.length < 12) 0f else (l.x1 - l.x0) / l.text.length

    /** Dipnot bölgesinin başladığı satır; yoksa satır sayısı. */
    private fun start(ls: List<BookCompiler.Line>): Int {
        val n = ls.size
        if (ls.all { it.x1 <= it.x0 }) { // elle düzeltilmiş sayfa: konum yok, yalnızca göndermesi metinde bulunan numaralı son paragraflar
            var s = n
            for (i in n - 1 downTo 1) if (ls[i].block != ls[i - 1].block || ls[i - 1].text.let { supLabel(it) != null || numLabel(it) != null || symLabel(it) != null }) {
                if (symbolAt(ls, i)) { s = i; continue }
                val k = supLabel(ls[i].text)?.let { supToInt(it.first) } ?: numLabel(ls[i].text)?.first?.toInt()
                if (k != null && locate(ls.subList(0, i), k, 0 to 0) != null) s = i else if (ls[i].block != ls[i - 1].block) break
            }
            return s
        }
        return minOf(bySize(ls), symbolStart(ls))
    }

    private fun symbolAt(ls: List<BookCompiler.Line>, i: Int) = symLabel(ls[i].text)?.let { locateSym(ls.subList(0, i), it.first, 0 to 0) } != null

    /** Yıldızlı not: punto farkı da numara da aranmaz, aynı işaretin üstteki metinde bir sözcüğe bitişik durması yeter. */
    private fun symbolStart(ls: List<BookCompiler.Line>): Int {
        val n = ls.size; val s = (1 until n).firstOrNull { ls[it].y0 > .4f && symbolAt(ls, it) } ?: return n
        // altında gövde sürüyorsa (araya girmiş açıklama) sayfanın kalanı nota katılmaz
        for (j in s + 1 until n) { val l = ls[j]; if (l.y0 - ls[j - 1].y1 > (l.y1 - l.y0) * 1.2f && supLabel(l.text) == null && numLabel(l.text) == null && symLabel(l.text) == null) return n }
        return s
    }

    private fun bySize(ls: List<BookCompiler.Line>): Int {
        val n = ls.size
        val widths = ls.map(::charW).filter { it > 0f }.sorted(); val heights = ls.map { it.y1 - it.y0 }.sorted()
        if (widths.isEmpty()) return n
        val bw = widths[(widths.size * 3) / 4 - if (widths.size % 4 == 0) 1 else 0]; val bh = heights[heights.size / 2 + heights.size / 4].coerceAtLeast(1e-5f)
        fun small(l: BookCompiler.Line): Boolean? = charW(l).let { w -> if (w == 0f) null else kotlin.math.sqrt((w / bw) * ((l.y1 - l.y0) / bh)) <= .9f }
        var i = n; while (i > 0 && small(ls[i - 1]) != false) i--
        for (j in maxOf(i, 1) until n) {
            val l = ls[j]; if (l.y0 < .3f) continue
            val gap = l.y0 - ls[j - 1].y1
            if (supLabel(l.text) != null || numLabel(l.text) != null || badLabel(l.text) != null && gap > (l.y1 - l.y0) * .8f) return j
            // önceki sayfadan süren dipnot numarasız başlar
            if (open != null && small(l) == true && gap > (l.y1 - l.y0) * .9f) return j
        }
        // punto farkı olmasa da üst simge numarayla başlayan alt satırlar dipnottur
        for (j in 1 until n) if (ls[j].y0 > .4f && supLabel(ls[j].text) != null && ls.subList(j, n).none { small(it) == false && ls[j].let { a -> small(a) == true } }) return j
        return n
    }

    /** Sayfanın gövde satırlarını döndürür; dipnotlar [notes] listesine eklenir. */
    fun extract(ls: List<BookCompiler.Line>, section: Int, page: Int): List<BookCompiler.Line> {
        val s = start(ls)
        if (s >= ls.size) { open = null; return ls }
        val body = ls.subList(0, s).toMutableList()
        class Raw(var n: Int, val lines: ArrayList<String>, val guess: Boolean = false, val sym: String? = null)
        val found = ArrayList<Raw>()
        for (l in ls.subList(s, ls.size)) {
            val t = l.text; val cur = found.lastOrNull()
            val sup = supLabel(t); val num = numLabel(t); val bad = badLabel(t)
            val sym = symLabel(t)?.takeIf { cur?.sym != null || locateSym(body, it.first, 0 to 0) != null }
            if (sym != null) { found += Raw(cur?.n ?: lastNumber, arrayListOf(sym.second), sym = sym.first); continue }
            val k = when {
                sup != null -> supToInt(sup.first)
                num != null -> num.first.toInt().takeIf { cur == null || it == cur.n + 1 || it == cur.n && cur.lines.all(String::isBlank) }
                bad != null -> (cur?.n ?: lastNumber) + 1
                else -> null
            }
            val rest = (sup ?: num)?.second ?: bad ?: t
            when {
                k != null && cur != null && k == cur.n -> cur.lines += rest           // numara iki kez okunmuş
                k != null -> found += Raw(k, arrayListOf(rest), guess = sup == null && num == null)
                cur != null -> cur.lines += t
                else -> open?.lines?.add(t) ?: run { body += l }                       // sahipsiz satır kaybolmasın
            }
        }
        if (section != lastSection) lastSection = section
        // Numarası okunamamış ilk not "öncekinin devamı" sanılır; metinde o numara yok ama 1 varsa numaralama bu sayfada yeniden başlamıştır
        if (found.firstOrNull()?.guess == true && found[0].n > 1 && locate(body, found[0].n, 0 to 0) == null && locate(body, 1, 0 to 0) != null) {
            val d = found[0].n - 1; for (r in found.takeWhile { it.guess }) r.n -= d
        }
        // göndermeleri gövdede sırayla bul
        var at = 0 to 0; val places = arrayOfNulls<Triple<Int, Int, Int>>(found.size)
        for ((i, r) in found.withIndex()) (if (r.sym != null) locateSym(body, r.sym, at) else locate(body, r.n, at))?.let { places[i] = it; at = it.first to it.third }
        var i0 = 0
        while (i0 < found.size) { // art arda bulunamayan göndermeler: aradaki bozuk işaret sayısı tutuyorsa sırayla eşleştir
            if (places[i0] != null) { i0++; continue }
            var j0 = i0; while (j0 < found.size && places[j0] == null) j0++
            val from = places.getOrNull(i0 - 1)?.let { it.first to it.third } ?: (0 to 0)
            val to = places.getOrNull(j0)?.let { it.first to it.second } ?: (body.size to 0)
            garbled(body, from, to).takeIf { it.size == j0 - i0 }?.forEachIndexed { x, p -> places[i0 + x] = p }
            i0 = j0
        }
        val last = body.indices.lastOrNull { body[it].text.isNotBlank() && body[it].text.last() != '-' }
        for (i in found.indices.reversed()) { // sondan başa: konumlar kaymasın
            val id = notes.size + i; val p = places[i]
            if (id >= MAX) continue
            if (p != null) body[p.first] = body[p.first].withText(body[p.first].text.let { it.substring(0, p.second) + mark(id) + it.substring(p.third) })
        }
        for (i in found.indices) if (places[i] == null && last != null && notes.size + i < MAX) body[last] = body[last].withText(body[last].text + mark(notes.size + i))
        for ((i, r) in found.withIndex()) notes += BookNote(notes.size, r.sym ?: r.n.toString(), section, page, places[i] != null).also { it.lines += r.lines }
        if (found.isNotEmpty()) { open = notes.last(); lastNumber = found.last().n }
        return body
    }

    /** [k] numaralı göndermenin (satır, başlangıç, bitiş) yeri. */
    private fun locate(ls: List<BookCompiler.Line>, k: Int, from: Pair<Int, Int>): Triple<Int, Int, Int>? {
        val d = k.toString()
        val pats = listOf(Regex("(?<![$SUP])${toSup(k)}(?![$SUP])"),
            Regex("(?<=\\p{L}[.,;:!?…\"”»)\\]'’]{0,3})$d(?![0-9\\p{L}])"), Regex("(?<=[12][0-9]{3}[.,;:)])$d(?![0-9\\p{L}])"))
        for (p in pats) for (i in from.first until ls.size) {
            val m = p.find(ls[i].text, if (i == from.first) from.second.coerceAtMost(ls[i].text.length) else 0) ?: continue
            return Triple(i, m.range.first, m.range.last + 1)
        }
        return null
    }

    private fun locateSym(ls: List<BookCompiler.Line>, sym: String, from: Pair<Int, Int>): Triple<Int, Int, Int>? {
        val p = symRef(sym)
        for (i in from.first until ls.size) {
            val m = p.find(ls[i].text, if (i == from.first) from.second.coerceAtMost(ls[i].text.length) else 0) ?: continue
            return Triple(i, m.range.first, m.range.last + 1)
        }
        return null
    }

    /** Tırnak/eğik çizgi gibi okunmuş olabilecek gönderme yerleri. */
    private fun garbled(ls: List<BookCompiler.Line>, from: Pair<Int, Int>, to: Pair<Int, Int>): List<Triple<Int, Int, Int>> {
        val r = Regex("(?<=\\p{L}[.,;:]?)['’”\"/°*?](?=\\s|$)"); val all = ArrayList<Triple<Int, Int, Int>>()
        for (i in from.first..minOf(to.first, ls.lastIndex)) for (m in r.findAll(ls[i].text)) {
            if (i == from.first && m.range.first < from.second || i == to.first && m.range.first >= to.second) continue
            val before = ls.subList(maxOf(0, i - 6), i).joinToString(" ") { it.text } + " " + ls[i].text.substring(0, m.range.first)
            val q = m.value[0]
            if (q == '?' && ls[i].text[m.range.first - 1].isLetter()) continue
            if (q in "”\"" && (before.count { it in "“„" } > before.count { it == '”' } || before.count { it == '"' } % 2 == 1)) continue // gerçek kapanış tırnağı
            all += Triple(i, m.range.first, m.range.last + 1)
        }
        return all
    }

    /** Aynı bölümde numaralar her sayfada yeniden başlıyorsa bölüm içinde sıralı numara verilir. */
    fun finish(): List<BookNote> {
        for ((_, g) in notes.filterNot { isSym(it.label) }.groupBy { it.section }) if (g.map { it.label }.distinct().size < g.size) g.forEachIndexed { i, n -> n.label = (i + 1).toString() }
        return notes.filter { it.text.isNotEmpty() || it.linked }
    }
}
