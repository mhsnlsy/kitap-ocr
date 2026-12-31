package tr.kitapocr.core

/**
 * Sayfaya konan imza. Köşeler sayfanın döndürülmemiş içeriğine göre tutulur (0..1, y aşağı): sol alt, sağ alt, sol üst.
 * Sayfa sonradan döndürülse de imza sayfayla birlikte döner. [image] imza resminin dosya adıdır.
 */
data class PdfMark(val corners: List<Double>, val image: String) {
    /** Köşelerin, içerik saat yönünde [turn] çeyrek döndürülünce ekranda düştüğü yer. */
    fun shown(turn: Int): List<Double> = corners.chunked(2).flatMap { (a, b) -> when (turn.mod(4)) { 0 -> listOf(a, b); 1 -> listOf(1 - b, a); 2 -> listOf(1 - a, 1 - b); else -> listOf(b, 1 - a) } }
    /** Birim kareyi (resim) sayfa kutusuna taşıyan PDF dönüşümü: a b c d e f. */
    fun matrix(x: Double, y: Double, w: Double, h: Double): List<Double> {
        val p = corners.chunked(2).map { (a, b) -> (x + a * w) to (y + (1 - b) * h) }
        return listOf(p[1].first - p[0].first, p[1].second - p[0].second, p[2].first - p[0].first, p[2].second - p[0].second, p[0].first, p[0].second)
    }
    companion object {
        /** Ekranda [turn] çeyrek dönmüş duran sayfada (u, v) köşesine w×h boyunda dik konan imza. */
        fun place(u: Double, v: Double, w: Double, h: Double, turn: Int, image: String): PdfMark =
            PdfMark(listOf(u to v + h, u + w to v + h, u to v).flatMap { (s, t) -> when (turn.mod(4)) { 0 -> listOf(s, t); 1 -> listOf(t, 1 - s); 2 -> listOf(1 - s, 1 - t); else -> listOf(1 - t, s) } }, image)
    }
}

/** Yeni PDF'in bir sayfası: [file] dosyasının [page] sayfası (0'dan), özgün yönüne ek [turn] çeyrek dönüşle. */
data class PdfSheet(val id: Int, val file: Int, val page: Int, val turn: Int = 0, val marks: List<PdfMark> = emptyList())

/** Birleştirilecek, bölünecek, imzalanacak sayfaların sırası. Değişmez; her işlem yenisini döndürür. */
data class PdfPlan(val sheets: List<PdfSheet> = emptyList(), private val next: Int = 1) {
    fun add(file: Int, pages: Int): PdfPlan = PdfPlan(sheets + List(pages) { PdfSheet(next + it, file, it) }, next + pages)
    fun remove(ids: Set<Int>): PdfPlan = copy(sheets = sheets.filter { it.id !in ids })
    fun turn(ids: Set<Int>, by: Int): PdfPlan = copy(sheets = sheets.map { if (it.id in ids) it.copy(turn = (it.turn + by).mod(4)) else it })
    fun canMove(ids: Set<Int>, by: Int): Boolean = move(ids, by) != this
    /** Seçilenler bir adım kayar; bitişik seçim blok hâlinde kalır. */
    fun move(ids: Set<Int>, by: Int): PdfPlan {
        val l = sheets.toMutableList(); val order = if (by < 0) l.indices.toList() else l.indices.reversed().toList(); val d = if (by < 0) -1 else 1
        for (i in order) { val j = i + d; if (l[i].id in ids && j in l.indices && l[j].id !in ids) { val t = l[i]; l[i] = l[j]; l[j] = t } }
        return copy(sheets = l)
    }
    /** Seçilenler sırasıyla en başa ya da en sona gider. */
    fun moveToEnd(ids: Set<Int>, start: Boolean): PdfPlan { val (a, b) = sheets.partition { it.id in ids }; return copy(sheets = if (start) a + b else b + a) }
    fun mark(id: Int, marks: List<PdfMark>): PdfPlan = copy(sheets = sheets.map { if (it.id == id) it.copy(marks = marks) else it })
    fun only(ids: Set<Int>): List<PdfSheet> = sheets.filter { it.id in ids }
    /** Her [n] sayfa ayrı parça. */
    fun every(n: Int): List<List<PdfSheet>> = sheets.chunked(n.coerceAtLeast(1))
    /** Seçilen her sayfada yeni parça başlar. */
    fun before(ids: Set<Int>): List<List<PdfSheet>> { val o = ArrayList<MutableList<PdfSheet>>(); for (s in sheets) if (o.isEmpty() || s.id in ids) o += mutableListOf(s) else o.last() += s; return o }
}
