package tr.kitapocr.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Düzenlenen kitabın öğe türleri. LINES: satır düzeni korunan metin (iç kapak, künye); TOC: basılı içindekiler satırı. */
enum class EditKind { CHAPTER, HEADING, TEXT, LINES, TOC }

/** Metnin, taranmış [page]. sayfadan (1'den başlar) gelen parçası. */
@Serializable data class EditPiece(val page: Int, val text: String)

@Serializable data class EditBlock(val id: Int, val kind: EditKind, val pieces: List<EditPiece>, val level: Int = 1, val printed: String = "", val target: Int = 0, val big: List<Int> = emptyList()) {
    val text: String get() = pieces.joinToString(" ") { it.text }
    val page: Int get() = pieces.firstOrNull()?.page ?: 0
    val blank: Boolean get() = pieces.all { it.text.isBlank() }
}

@Serializable data class EditSection(val id: Int, val kind: SectionKind, val title: String, val type: String, val blocks: List<EditBlock>)
@Serializable data class EditNote(val id: Int, val label: String, val page: Int, val text: String) {
    /** Not metninin önündeki yazılış: "3." ama "*". */
    val lead: String get() = Footnotes.lead(label)
}
/** Taranmış sayfa: [key] kalıcı kimliği, [hash] düzenlemenin dayandığı okuma. Okunmamış sayfa [WAITING] ile bildirilir. */
@Serializable data class EditPage(val key: String, val hash: Int) { companion object { const val WAITING = Int.MIN_VALUE } }

/** Emin olunmadan okunmuş sözcük ve kitaptaki yeri. Kutu, [page]. sayfanın görüntüsüne göre 0..1 aralığındadır. */
class Doubt(val key: String, val block: Int, val note: Int, val piece: Int, val start: Int, val word: String, val before: String, val after: String, val page: Int, val x: Float, val y: Float, val w: Float, val h: Float)
class Replaced(val book: EditBook, val count: Int)
class Refreshed(val book: EditBook, val added: Int, val redone: Int)

/**
 * Kullanıcının düzenlediği kitap. Taranan sayfalardan ayrı saklanır ve onları hiç değiştirmez; her işlem yeni bir kitap döndürür
 * (geri alma eski nesneye dönmekten ibarettir). Metindeki dipnot göndermeleri [Footnotes.mark] karakteridir; ekranda üst simge numara görünür.
 */
@Serializable data class EditBook(val sections: List<EditSection>, val notes: List<EditNote>, val pages: List<EditPage>, val checked: List<String> = emptyList(), val next: Int = 1) {
    fun encode(): String = json.encodeToString(this)
    fun section(id: Int) = sections.firstOrNull { it.id == id }
    fun sectionOf(block: Int) = sections.firstOrNull { s -> s.blocks.any { it.id == block } }
    fun block(id: Int): EditBlock? { for (s in sections) for (b in s.blocks) if (b.id == id) return b; return null }
    fun note(id: Int) = notes.firstOrNull { it.id == id }

    // ------------------------------------------------------------------ ekranda görünen metin
    private fun shown(t: String): String = if (t.none(Footnotes::isMark)) t else buildString { for (c in t) if (Footnotes.isMark(c)) append(sup(note(Footnotes.idOf(c))?.label.orEmpty())) else append(c) }
    /** Dipnot göndermeleri üst simge numara olarak: "geldi.³". */
    fun display(b: EditBlock): String = shown(b.text)
    /** Öğede göndermesi bulunan dipnotlar, geçiş sırasıyla. */
    fun notesOf(b: EditBlock): List<EditNote> = b.pieces.flatMap { p -> p.text.filter(Footnotes::isMark).mapNotNull { note(Footnotes.idOf(it)) } }
    /** Gönderme numaralarını geri çevirir; [ids] eski metindeki göndermelerdir. Numarası silinen dipnot kitaptan çıkar. */
    private fun marked(t: String, ids: List<Int>): String {
        if (ids.isEmpty()) return t
        val left = ids.toMutableList(); val out = StringBuilder(); var i = 0
        while (i < t.length) {
            if (Footnotes.isSym(t[i].toString())) { // yıldızlı gönderme
                var j = i; while (j < t.length && t[j] == t[i]) j++
                val k = left.indexOfFirst { note(it)?.label == t.substring(i, j) }
                if (k >= 0) out.append(Footnotes.mark(left.removeAt(k))) else out.append(t, i, j)
                i = j; continue
            }
            if (t[i] !in SUP) { out.append(t[i++]); continue }
            var j = i; while (j < t.length && t[j] in SUP) j++
            val n = t.substring(i, j).map { '0' + SUP.indexOf(it) }.joinToString(""); val k = left.indexOfFirst { note(it)?.label == n }
            if (k >= 0) out.append(Footnotes.mark(left.removeAt(k))) else out.append(t, i, j)
            i = j
        }
        return out.toString()
    }

    // ------------------------------------------------------------------ yardımcılar
    private fun mapSection(id: Int, f: (EditSection) -> List<EditSection>) = copy(sections = sections.flatMap { if (it.id == id) f(it) else listOf(it) })
    private fun replaceBlock(id: Int, f: (EditBlock) -> List<EditBlock>): EditBook { val s = sectionOf(id) ?: return this; return mapSection(s.id) { listOf(it.copy(blocks = it.blocks.flatMap { b -> if (b.id == id) f(b) else listOf(b) })) } }
    /** Boş bölümler atılır; bir bölümde yinelenen dipnot numaraları sırayla yeniden verilir. */
    private fun tidy(): EditBook {
        val ss = sections.filter { s -> s.blocks.isNotEmpty() }; val label = HashMap<Int, String>(); val by = notes.associateBy { it.id }
        for (s in ss) {
            val ids = s.blocks.flatMap { b -> b.pieces.flatMap { p -> p.text.filter(Footnotes::isMark).map { Footnotes.idOf(it) } } }.filter { it in by && !Footnotes.isSym(by.getValue(it).label) }.distinct()
            if (ids.map { by.getValue(it).label }.let { it.distinct().size < it.size }) ids.forEachIndexed { i, n -> label[n] = (i + 1).toString() }
        }
        return copy(sections = ss, notes = if (label.isEmpty()) notes else notes.map { n -> label[n.id]?.let { n.copy(label = it) } ?: n })
    }
    private fun titled(s: EditSection): EditSection = s.blocks.firstOrNull()?.takeIf { s.kind == SectionKind.BODY && it.kind == EditKind.CHAPTER }?.let { s.copy(title = Footnotes.plain(it.text).trim()) } ?: s
    /** Basılı içindekiler sayfasında eski adıyla duran satır da değişir. */
    private fun renameToc(old: String, new: String): EditBook {
        val o = BookCompiler.fold(old); if (o.length < 3) return this
        return copy(sections = sections.map { s -> if (s.kind != SectionKind.TOC) s else s.copy(blocks = s.blocks.map { b -> if (b.kind == EditKind.TOC && BookCompiler.fold(b.text) == o) b.copy(pieces = listOf(EditPiece(b.page, new))) else b }) })
    }

    // ------------------------------------------------------------------ metin
    /** Öğenin metnini değiştirir. Paragrafta satır sonu yeni paragraf demektir; boş bırakılan öğe silinir. */
    fun setText(id: Int, shownText: String): EditBook {
        val b = block(id) ?: return this; val old = display(b); val new = shownText.replace("\r", "")
        if (new == old) return this
        if (new.isBlank()) return delete(id)
        val ids = b.pieces.flatMap { p -> p.text.filter(Footnotes::isMark).map { Footnotes.idOf(it) } }
        if (b.kind == EditKind.LINES) return replaceBlock(id) { listOf(it.copy(pieces = listOf(EditPiece(it.page, new.trim('\n'))), big = keepBig(b, new.trim('\n')))) }.tidy()
        if (b.kind != EditKind.TEXT) {
            val t = marked(new.replace('\n', ' ').trim(), ids); val r = replaceBlock(id) { listOf(it.copy(pieces = listOf(EditPiece(it.page, t)))) }
            val s = sectionOf(id)!!
            return (if (b.kind == EditKind.CHAPTER) r.mapSection(s.id) { listOf(titled(it)) }.renameToc(Footnotes.plain(b.text), Footnotes.plain(t)) else r).tidy()
        }
        // sayfa sınırları: değişmeyen baş ve son kısımda yerinde kalır, değişen kısmın içindeyse başına alınır
        var pre = 0; while (pre < old.length && pre < new.length && old[pre] == new[pre]) pre++
        var suf = 0; while (suf < old.length - pre && suf < new.length - pre && old[old.length - 1 - suf] == new[new.length - 1 - suf]) suf++
        val cuts = ArrayList<Pair<Int, Int>>(); var at = 0
        for ((i, p) in b.pieces.withIndex()) { if (i > 0) cuts += (when { at <= pre -> at; at >= old.length - suf -> at + new.length - old.length; else -> pre }) to p.page; at += shown(p.text).length + 1 }
        val out = ArrayList<List<EditPiece>>(); var cur = ArrayList<EditPiece>(); var page = b.page; var from = 0
        fun put(to: Int) { val t = new.substring(from.coerceAtMost(to), to).trim(); if (t.isNotEmpty()) cur.add(EditPiece(page, t)); from = to }
        for (i in 0..new.length) {
            for (c in cuts) if (c.first == i) { put(i); page = c.second }
            if (i == new.length || new[i] == '\n') { put(i); if (cur.isNotEmpty()) out += cur; cur = ArrayList(); from = i + 1 }
        }
        // göndermeler sırayla dağıtılır
        val rest = ids.toMutableList(); var n = next
        val blocks = out.mapIndexed { k, ps -> EditBlock(if (k == 0) id else n++, EditKind.TEXT, ps.map { p -> val t = marked(p.text, rest); t.filter(Footnotes::isMark).forEach { rest.remove(Footnotes.idOf(it)) }; p.copy(text = t) }) }
        return replaceBlock(id) { blocks }.copy(next = n).tidy()
    }
    private fun keepBig(b: EditBlock, new: String): List<Int> { val o = b.text.lines(); val big = b.big.mapNotNull { o.getOrNull(it) }.toSet(); val n = new.lines(); return n.indices.filter { n[it] in big || o.size == n.size && it in b.big } }
    fun setNote(id: Int, text: String): EditBook = copy(notes = notes.map { if (it.id == id) it.copy(text = text.replace(Regex("\\s*\n\\s*"), " ").trim()) else it })

    /** Öğeyi siler. Bölüm başlığı silinirse metni önceki bölümde sürer. */
    fun delete(id: Int): EditBook {
        val b = block(id) ?: return this; val s = sectionOf(id)!!
        return (if (b.kind == EditKind.CHAPTER && s.kind == SectionKind.BODY) attach(s, s.blocks.drop(1)) else replaceBlock(id) { emptyList() }).tidy()
    }
    /** [s] bölümünün yerine [blocks] önceki metin bölümüne eklenir; önceki bölüm metin değilse bölüm kalır. */
    private fun attach(s: EditSection, blocks: List<EditBlock>): EditBook {
        val i = sections.indexOf(s); val p = sections.getOrNull(i - 1)
        if (p == null || p.kind != SectionKind.BODY) return mapSection(s.id) { listOf(it.copy(blocks = blocks)) }
        return copy(sections = sections.toMutableList().also { it[i - 1] = p.copy(blocks = p.blocks + blocks); it.removeAt(i) })
    }

    fun canMergeUp(id: Int): Boolean { val s = sectionOf(id) ?: return false; val i = s.blocks.indexOfFirst { it.id == id }; return s.kind == SectionKind.BODY && i > 0 && s.blocks[i].kind == EditKind.TEXT && prevText(s, i) != null }
    private fun prevText(s: EditSection, i: Int) = (i - 1 downTo 0).firstOrNull { !s.blocks[it].blank }?.takeIf { s.blocks[it].kind == EditKind.TEXT }
    /** Paragrafı bir öncekine ekler; satır sonu tiresi varsa sözcük birleşir. */
    fun mergeUp(id: Int): EditBook {
        if (!canMergeUp(id)) return this
        val s = sectionOf(id)!!; val i = s.blocks.indexOfFirst { it.id == id }; val j = prevText(s, i)!!; val a = s.blocks[j]; val b = s.blocks[i]
        val x = Dehyphenate.joinAcrossPages(listOf(a.pieces.last().text, b.pieces.first().text))
        val ps = a.pieces.dropLast(1) + a.pieces.last().copy(text = x[0]) + b.pieces.first().copy(text = x[1]) + b.pieces.drop(1)
        return mapSection(s.id) { listOf(it.copy(blocks = it.blocks.take(j) + a.copy(pieces = joinSame(ps)) + it.blocks.drop(i + 1))) }.tidy()
    }
    private fun joinSame(ps: List<EditPiece>): List<EditPiece> { val o = ArrayList<EditPiece>(); for (p in ps) { val l = o.lastOrNull(); if (p.text.isBlank() && l != null) continue; if (l != null && l.page == p.page) o[o.lastIndex] = l.copy(text = (l.text + " " + p.text).trim()) else o += p }; return o }

    // ------------------------------------------------------------------ öğe türü
    /** CHAPTER, HEADING ya da TEXT yapar. Bölüm başlığı olan öğe yeni bölüm açar; bölüm başlığı olmaktan çıkan, metniyle önceki bölüme katılır. */
    fun setKind(id: Int, kind: EditKind): EditBook {
        val s = sectionOf(id) ?: return this; val i = s.blocks.indexOfFirst { it.id == id }; val b = s.blocks[i]
        if (b.kind == kind || s.kind != SectionKind.BODY || kind == EditKind.LINES || kind == EditKind.TOC) return this
        val nb = b.copy(kind = kind, pieces = if (kind == EditKind.TEXT) b.pieces else listOf(EditPiece(b.page, b.text)))
        return when {
            kind == EditKind.CHAPTER && s.blocks.take(i).any { !it.blank } ->
                mapSection(s.id) { listOf(it.copy(blocks = it.blocks.take(i)), titled(EditSection(next, SectionKind.BODY, "", "chapter", listOf(nb) + it.blocks.drop(i + 1)))) }.copy(next = next + 1)
            kind == EditKind.CHAPTER -> mapSection(s.id) { listOf(titled(it.copy(blocks = listOf(nb) + it.blocks.take(i) + it.blocks.drop(i + 1)))) }
            b.kind == EditKind.CHAPTER -> attach(s, listOf(nb) + s.blocks.drop(1))
            else -> replaceBlock(id) { listOf(nb) }
        }.tidy()
    }

    /** Paragrafı dipnota çevirir. Başındaki numara metinde bulunursa oraya, bulunmazsa önceki paragrafın sonuna bağlanır. */
    fun toNote(id: Int): EditBook {
        val s = sectionOf(id) ?: return this; val i = s.blocks.indexOfFirst { it.id == id }; val b = s.blocks[i]
        val nid = (notes.maxOfOrNull { it.id } ?: -1) + 1
        if (s.kind != SectionKind.BODY || b.kind != EditKind.TEXT || nid >= Footnotes.MAX) return this
        val raw = Footnotes.plain(b.text).trim(); val lead = Footnotes.supLabel(raw)?.let { l -> l.first.map { '0' + SUP.indexOf(it) }.joinToString("") to l.second } ?: Footnotes.numLabel(raw) ?: Footnotes.symLabel(raw)
        val text = (lead?.second ?: raw).trim().ifEmpty { raw }
        val before = (i - 1 downTo 0).filter { s.blocks[it].kind == EditKind.TEXT && !s.blocks[it].blank }
        val host = before.firstOrNull() ?: (i + 1..s.blocks.lastIndex).firstOrNull { s.blocks[it].kind == EditKind.TEXT && !s.blocks[it].blank } ?: return this
        var place: Triple<Int, Int, IntRange>? = null
        if (lead != null) search@ for (k in before.take(12)) for (pi in s.blocks[k].pieces.indices.reversed()) { val at = refer(s.blocks[k].pieces[pi].text, lead.first); if (at != null) { place = Triple(k, pi, at); break@search } }
        val (k, pi, r) = place ?: Triple(host, s.blocks[host].pieces.lastIndex, s.blocks[host].pieces.last().text.length.let { it until it })
        val label = lead?.first ?: ((s.blocks.flatMap { notesOf(it) }.mapNotNull { it.label.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
        val h = s.blocks[k]; val t = h.pieces[pi].text
        val nh = h.copy(pieces = h.pieces.toMutableList().also { it[pi] = it[pi].copy(text = t.substring(0, r.first) + Footnotes.mark(nid) + t.substring(r.last + 1)) })
        return mapSection(s.id) { listOf(it.copy(blocks = it.blocks.mapNotNull { x -> if (x.id == id) null else if (x.id == h.id) nh else x })) }.copy(notes = notes + EditNote(nid, label, b.page, text)).tidy()
    }
    private fun refer(t: String, n: String): IntRange? {
        if (Footnotes.isSym(n)) return Footnotes.symRef(n).findAll(t).lastOrNull()?.range
        val up = n.map { SUP[it - '0'] }.joinToString("")
        return Regex("(?<![$SUP])$up(?![$SUP])").findAll(t).lastOrNull()?.range ?: Regex("(?<=\\p{L}[.,;:!?…\"”»)\\]'’]{0,3})$n(?![0-9\\p{L}])").findAll(t).lastOrNull()?.range
    }
    /** Dipnotu, göndermesinin bulunduğu öğenin ardına paragraf olarak koyar. */
    fun noteToText(id: Int): EditBook {
        val n = note(id) ?: return this; val m = Footnotes.mark(id); val b = sections.flatMap { it.blocks }.firstOrNull { x -> x.pieces.any { m in it.text } } ?: return this
        val clean = b.copy(pieces = b.pieces.map { it.copy(text = it.text.replace(m.toString(), "")) })
        return replaceBlock(b.id) { listOf(clean, EditBlock(next, EditKind.TEXT, listOf(EditPiece(n.page, "${n.lead} ${n.text}".trim())))) }.copy(notes = notes - n, next = next + 1).tidy()
    }
    fun deleteNote(id: Int): EditBook { val m = Footnotes.mark(id).toString(); return copy(notes = notes.filter { it.id != id }, sections = sections.map { s -> s.copy(blocks = s.blocks.map { b -> if (b.pieces.any { m in it.text }) b.copy(pieces = b.pieces.map { it.copy(text = it.text.replace(m, "")) }) else b }) }).tidy() }

    // ------------------------------------------------------------------ bölümler
    fun rename(section: Int, title: String): EditBook {
        val s = section(section) ?: return this; val t = title.replace('\n', ' ').trim(); if (t.isEmpty() || t == s.title) return this
        val h = s.blocks.firstOrNull()?.takeIf { it.kind == EditKind.CHAPTER && s.kind == SectionKind.BODY }
        return if (h != null) setText(h.id, t + shown(h.text.filter(Footnotes::isMark))) else mapSection(section) { listOf(it.copy(title = t)) }
    }
    fun canMove(section: Int, by: Int): Boolean { val i = sections.indexOfFirst { it.id == section }; return i >= 0 && i + by in sections.indices }
    fun move(section: Int, by: Int): EditBook { if (!canMove(section, by)) return this; val i = sections.indexOfFirst { it.id == section }; return copy(sections = sections.toMutableList().also { it.add(i + by, it.removeAt(i)) }) }
    fun canJoin(section: Int): Boolean { val i = sections.indexOfFirst { it.id == section }; return i > 0 && sections[i].kind == SectionKind.BODY && sections[i - 1].kind == SectionKind.BODY }
    /** Bölümü öncekine katar; başlığı ara başlık olarak kalır. */
    fun join(section: Int): EditBook {
        if (!canJoin(section)) return this
        val s = section(section)!!; val h = s.blocks.first()
        return attach(s, if (h.kind == EditKind.CHAPTER) listOf(h.copy(kind = EditKind.HEADING)) + s.blocks.drop(1) else s.blocks).tidy()
    }
    fun deleteSection(section: Int): EditBook = if (sections.size <= 1) this else copy(sections = sections.filter { it.id != section }).tidy()
    /** Yanlışlıkla iç kapak, künye ya da içindekiler sanılmış bölümü düz metne çevirir. */
    fun toBody(section: Int): EditBook = mapSection(section) { s -> if (s.kind == SectionKind.BODY) listOf(s) else listOf(s.copy(kind = SectionKind.BODY, type = "chapter", blocks = s.blocks.map { b -> when (b.kind) {
        EditKind.LINES -> b.copy(kind = EditKind.TEXT, big = emptyList(), pieces = b.pieces.map { it.copy(text = it.text.replace(Regex("\\s*\n\\s*"), " ").trim()) })
        EditKind.TOC -> b.copy(kind = EditKind.TEXT, printed = "", target = 0, pieces = b.pieces.map { it.copy(text = (it.text + " " + b.printed).trim()) })
        else -> b } })) }.tidy()

    // ------------------------------------------------------------------ bul ve değiştir
    /** Öğenin görünen metninde ([display]) bulunan yerlerin başlangıçları. */
    fun spans(text: String, find: String, lang: String, case: Boolean, whole: Boolean): List<Int> = BookLang.with(lang) { ranges(text, find, case, whole) }
    /** Bulunan yerlerin öğe kimlikleri, kitap sırasıyla; dipnotta bulunan, göndermesinin öğesiyle bildirilir. */
    fun find(find: String, lang: String, case: Boolean, whole: Boolean): List<Int> = BookLang.with(lang) {
        sections.flatMap { s -> s.blocks.flatMap { b -> val n = b.pieces.sumOf { ranges(it.text, find, case, whole).size } + notesOf(b).sumOf { ranges(it.text, find, case, whole).size }; List(n) { b.id } } }
    }
    fun replaceAll(find: String, with: String, lang: String, case: Boolean, whole: Boolean): Replaced = BookLang.with(lang) {
        var n = 0
        fun r(t: String): String { val at = ranges(t, find, case, whole); if (at.isEmpty()) return t; n += at.size; val sb = StringBuilder(); var p = 0; for (i in at) { sb.append(t, p, i).append(with); p = i + find.length }; return sb.append(t, p, t.length).toString() }
        val live = sections.flatMap { s -> s.blocks.flatMap { notesOf(it) } }.map { it.id }.toSet()
        val ss = sections.map { s -> titled(s.copy(blocks = s.blocks.map { b -> val ps = b.pieces.map { p -> val t = r(p.text); if (t == p.text) p else p.copy(text = t) }; if (ps == b.pieces) b else b.copy(pieces = ps) })) }
        val ns = notes.map { if (it.id in live) it.copy(text = r(it.text)) else it }
        if (n == 0) Replaced(this, 0) else Replaced(copy(sections = ss, notes = ns), n)
    }

    // ------------------------------------------------------------------ emin olunmayan sözcükler
    private class Seg(val block: Int, val note: Int, val piece: Int, val text: String)
    private fun segments(page: Int): List<Seg> = byPage[page].orEmpty()
    private val byPage: Map<Int, List<Seg>> by lazy {
        val m = HashMap<Int, MutableList<Seg>>()
        for (s in sections) for (b in s.blocks) b.pieces.forEachIndexed { i, p -> m.getOrPut(p.page) { ArrayList() }.add(Seg(b.id, -1, i, p.text)) }
        for (s in sections) for (b in s.blocks) for (n in notesOf(b)) m.getOrPut(n.page) { ArrayList() }.add(Seg(b.id, n.id, 0, n.text))
        m
    }
    /** [sources] [pages] ile aynı sıradadır; okunmamış sayfa için null. Kullanıcının onayladığı ya da değiştirdiği sözcükler listelenmez. */
    fun doubts(sources: List<SourcePage?>, threshold: Float): List<Doubt> {
        val done = checked.toHashSet(); val out = ArrayList<Doubt>()
        for ((pi, src) in sources.withIndex()) {
            if (src == null || src.edited || pi >= pages.size || src.words.none { it.conf < threshold }) continue
            val segs = segments(pi + 1); var si = 0; var pos = 0
            for ((wi, w) in src.words.withIndex()) {
                val core = Consensus.split(w.text).core.filter { it !in SUP }; if (core.isEmpty()) continue
                var s = si; var p = pos; var hit = -1
                while (s < segs.size && s <= si + 2) { hit = word(segs[s].text, core, p, if (s == si) 260 else 120); if (hit >= 0) break; s++; p = 0 }
                if (hit < 0) continue
                if (core.length > 2 || s == si && hit - pos < 40) { si = s; pos = hit + core.length }
                val key = "${pages[pi].key}:$wi:${w.text}"
                if (w.conf >= threshold || core.none { it.isLetter() } || key in done) continue
                val g = segs[s]; val t = g.text
                out += Doubt(key, g.block, g.note, g.piece, hit, core, shown(t.substring(maxOf(0, hit - 60), hit)), shown(t.substring(hit + core.length, minOf(t.length, hit + core.length + 60))), pi + 1, w.x, w.y, w.w, w.h)
            }
        }
        return out
    }
    private fun word(t: String, w: String, from: Int, reach: Int): Int {
        var i = t.indexOf(w, from)
        while (i >= 0) {
            if (i - from > reach) return -1
            if ((i == 0 || !t[i - 1].isLetterOrDigit()) && (i + w.length >= t.length || !t[i + w.length].isLetterOrDigit())) return i
            i = t.indexOf(w, i + 1)
        }
        return -1
    }
    /** Sözcük doğru okunmuş: bir daha sorulmaz. */
    fun confirm(d: Doubt): EditBook = copy(checked = checked + d.key)
    fun fix(d: Doubt, word: String): EditBook {
        val w = word.replace('\n', ' ').trim()
        fun put(t: String) = if (t.startsWith(d.word, d.start)) t.substring(0, d.start) + w + t.substring(d.start + d.word.length) else t
        val r = if (d.note >= 0) copy(notes = notes.map { if (it.id == d.note) it.copy(text = put(it.text)) else it })
        else replaceBlock(d.block) { b -> listOf(b.copy(pieces = b.pieces.mapIndexed { i, p -> if (i == d.piece) p.copy(text = put(p.text).replace("  ", " ").trim()) else p })) }.let { x -> x.copy(sections = x.sections.map { s -> x.titled(s) }) }
        return r.confirm(d)
    }

    // ------------------------------------------------------------------ dışa aktarma
    fun compiled(meta: BookMeta): CompiledBook {
        val seen = HashSet<Int>(); fun first(p: Int) = if (p > 0 && seen.add(p)) p else 0
        val ss = sections.map { s -> Section(s.kind, s.title, s.blocks.mapTo(ArrayList()) { b -> when (b.kind) {
            EditKind.CHAPTER -> Block.Heading(b.text, 1, first(b.page)); EditKind.HEADING -> Block.Heading(b.text, 2, first(b.page))
            EditKind.TEXT -> Block.Para(b.pieces.mapTo(ArrayList()) { Block.Piece(first(it.page), it.text) })
            EditKind.LINES -> Block.Lines(b.text.lines(), first(b.page), b.big.toSet())
            EditKind.TOC -> Block.TocEntry(b.text, b.printed, b.level, first(b.page)).also { it.target = b.target } } }, s.type) }
        return CompiledBook(BookCompiler.named(meta, ss), ss, pages.size, notes.map { n -> BookNote(n.id, n.label, 0, n.page, true).also { it.lines += n.text } })
    }
    /** Bölümleri ve bölüm sonunda dipnotlarıyla düz metin. */
    fun plain(): String = buildString {
        for (s in sections) {
            if (isNotEmpty()) append("\n\n")
            for (b in s.blocks) if (!b.blank) append(display(b)).append(if (b.kind == EditKind.TOC && b.printed.isNotEmpty()) " – ${b.printed}" else "").append(if (b.kind == EditKind.TOC) "\n" else "\n\n")
            for (n in s.blocks.flatMap { notesOf(it) }) append(sup(n.label)).append(' ').append(n.text).append('\n')
        }
    }.trim() + "\n"
    fun html(meta: BookMeta): String = buildString {
        append("<!DOCTYPE html>\n<html lang=\"").append(xmlEscape(meta.language)).append("\"><head><meta charset=\"utf-8\"/><title>").append(xmlEscape(meta.title)).append("</title>")
        append("<style>body{font-family:Georgia,serif;max-width:42em;margin:2em auto;padding:0 1em;line-height:1.6}h1,h2{text-align:center}aside{font-size:.9em}</style></head><body>")
        fun rich(t: String) = buildString { for (c in xmlEscape(t)) if (Footnotes.isMark(c)) note(Footnotes.idOf(c))?.let { append("<sup><a id=\"r${it.id}\" href=\"#n${it.id}\">${xmlEscape(it.label)}</a></sup>") } else append(c) }
        for (s in sections) { append("<section>")
            for (b in s.blocks) if (!b.blank) when (b.kind) {
                EditKind.CHAPTER -> append("<h1>").append(rich(b.text)).append("</h1>"); EditKind.HEADING -> append("<h2>").append(rich(b.text)).append("</h2>")
                else -> append("<p>").append(rich(b.text).replace("\n", "<br/>")).append(if (b.kind == EditKind.TOC && b.printed.isNotEmpty()) " – ${xmlEscape(b.printed)}" else "").append("</p>") }
            for (n in s.blocks.flatMap { notesOf(it) }) append("<aside id=\"n${n.id}\"><a href=\"#r${n.id}\">").append(xmlEscape(n.lead)).append("</a> ").append(xmlEscape(n.text)).append("</aside>")
            append("</section>") }
        append("</body></html>")
    }

    private fun tokens(page: Int) = segments(page).flatMap { s -> Footnotes.plain(s.text).split(' ', '\n', '\t').filter { it.isNotEmpty() } }
    /**
     * Sayfa düzenli PDF için: düzenlemede değişen sözcükler sayfadaki yerlerinde de değişir. [original] aynı sayfaların düzenlenmemiş kitabıdır.
     * [from], sayfanın orada kaçıncı olduğudur. Sayfanın bütün metni kitaptan çıkarılmışsa sayfa olduğu gibi kalır.
     */
    fun words(page: Int, original: EditBook, from: Int, words: List<WordBox>): List<WordBox> {
        val m = remap(words.map { it.text }, original.tokens(from), tokens(page)) ?: return words
        return words.mapIndexedNotNull { i, w -> val t = m[i]; if (t == w.text) w else if (t.isEmpty()) null else w.copy(text = t) }
    }
    /** Elle düzeltilmiş (kutusuz yazılan) sayfa için [words] ile aynı iş. */
    fun text(page: Int, original: EditBook, from: Int, text: String): String {
        val parts = Regex("\\S+").findAll(text).toList(); val m = remap(parts.map { it.value }, original.tokens(from), tokens(page)) ?: return text
        return buildString { var p = 0; for ((i, r) in parts.withIndex()) { append(text, p, r.range.first); append(m[i]); p = r.range.last + 1 }; append(text, p, text.length) }
    }

    companion object {
        private const val SUP = "⁰¹²³⁴⁵⁶⁷⁸⁹"
        private val json = Json { ignoreUnknownKeys = true }
        private fun sup(n: String) = n.map { if (it in '0'..'9') SUP[it - '0'] else it }.joinToString("")
        /** Uzunluğu değiştirmeyen küçük harf; Türkçe kitapta I/ı ayrıdır. */
        internal fun ranges(t: String, find: String, case: Boolean, whole: Boolean): List<Int> {
            if (find.isEmpty() || t.length < find.length) return emptyList()
            val a = if (case) t else foldCase(t); val f = if (case) find else foldCase(find); val out = ArrayList<Int>(); var i = a.indexOf(f)
            while (i >= 0) {
                val ok = !whole || (i == 0 || !t[i - 1].isLetterOrDigit()) && (i + f.length >= t.length || !t[i + f.length].isLetterOrDigit())
                if (ok) out += i; i = a.indexOf(f, if (ok) i + f.length else i + 1)
            }
            return out
        }
        internal fun foldCase(s: String): String { val c = CharArray(s.length) { i -> Lexicon.lower(s[i].toString()).let { if (it.length == 1) it[0] else s[i] } }; return c.concatToString() }
        fun decode(s: String): EditBook? = runCatching { json.decodeFromString<EditBook>(s) }.getOrNull()
        /** Sayfanın okunan metninin özeti. */
        fun hash(text: String): Int { var h = -2128831035; for (c in text) { h = h xor c.code; h *= 16777619 }; return if (h == EditPage.WAITING) 0 else h }

        /** Derlenmiş kitaptan düzenlenecek kopya. [pages], derlenen sayfalarla aynı sıradadır. */
        fun of(c: CompiledBook, pages: List<EditPage>): EditBook {
            var id = 1; var cur = 0
            fun at(p: Int): Int { if (p > 0) cur = p; return cur }
            val ss = c.sections.map { s -> EditSection(id++, s.kind, s.title, s.epubType, s.blocks.map { b -> when (b) {
                is Block.Heading -> EditBlock(id++, if (b.level == 1) EditKind.CHAPTER else EditKind.HEADING, listOf(EditPiece(at(b.page), b.text)))
                is Block.Para -> EditBlock(id++, EditKind.TEXT, b.pieces.map { EditPiece(at(it.page), it.text) })
                is Block.Lines -> EditBlock(id++, EditKind.LINES, listOf(EditPiece(at(b.page), b.lines.joinToString("\n"))), big = b.big.sorted())
                is Block.TocEntry -> EditBlock(id++, EditKind.TOC, listOf(EditPiece(at(b.page), b.title)), level = b.level, printed = b.printed, target = b.target) } }) }
            return EditBook(ss, c.notes.map { EditNote(it.id, it.label, it.page, it.text) }, pages, next = id)
        }

        /** Eski ve yeni sözcük dizilerinin farkını [words] üzerine uygular; fark yoksa null. Silinen sözcük boş metin olur. */
        private fun remap(words: List<String>, old: List<String>, new: List<String>): List<String>? {
            if (old == new || new.isEmpty()) return null
            val n = old.size; val m = new.size; val l = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) l[i][j] = if (old[i] == new[j]) l[i + 1][j + 1] + 1 else maxOf(l[i + 1][j], l[i][j + 1])
            // eski sözcük -> kutu
            fun core(s: String) = Consensus.split(s).core.filter { it !in SUP }.trimEnd { it.isDigit() }.ifEmpty { s }
            val box = IntArray(n) { -1 }; var w = 0
            for (i in 0 until n) { val c = core(old[i]); val k = (w until minOf(words.size, w + 40)).firstOrNull { words[it] == old[i] || core(words[it]) == c } ?: continue; box[i] = k; w = k + 1 }
            val out = words.toMutableList(); var i = 0; var j = 0; var last = -1
            while (i < n || j < m) {
                if (i < n && j < m && old[i] == new[j]) { if (box[i] >= 0) last = box[i]; i++; j++; continue }
                val i0 = i; val j0 = j
                while (i < n || j < m) { if (i < n && j < m && old[i] == new[j]) break; if (j >= m || i < n && l[i + 1][j] >= l[i][j + 1]) i++ else j++ }
                val bs = (i0 until i).map { box[it] }.filter { it >= 0 }; val ns = new.subList(j0, j)
                if (bs.isEmpty()) { if (ns.isNotEmpty() && i0 == i) { if (last >= 0) out[last] = out[last] + " " + ns.joinToString(" ") else if (out.isNotEmpty()) out[0] = ns.joinToString(" ") + " " + out[0] }; continue }
                for ((k, b) in bs.withIndex()) out[b] = when { k < bs.lastIndex -> ns.getOrNull(k).orEmpty(); else -> ns.drop(k).joinToString(" ") }
                last = bs.last()
            }
            return out
        }

        /**
         * Kitabın sayfaları değiştiyse düzenlemeyi günceller: yeni sayfalar yerlerine eklenir, yeniden okunan ya da yeri değişen sayfaların metni
         * [fresh] kitabından yeniden alınır, silinen sayfaların metni çıkar; öteki sayfalardaki düzenlemeler olduğu gibi kalır.
         * [now] kitabın bugünkü bütün sayfaları; [fresh] yalnız okunmuş olanlardan derlenmiştir. Sırası bekleyen sayfa eski metniyle kalır.
         */
        fun refresh(old: EditBook, now: List<EditPage>, fresh: EditBook): Refreshed {
            val known = old.pages.associate { it.key to it.hash }; val pages = now.filter { it.hash != EditPage.WAITING || it.key in known }.map { if (it.hash == EditPage.WAITING) it.copy(hash = known.getValue(it.key)) else it }
            if (pages == old.pages) return Refreshed(old, 0, 0)
            val ready = now.filter { it.hash != EditPage.WAITING }.map { it.key }.toSet(); val oldAt = old.pages.withIndex().associate { it.value.key to it.index }; val newAt = pages.withIndex().associate { it.value.key to it.index + 1 }
            // sırası bozulmamış en uzun dizi yerinde kalır; ötekiler yeni sayfa gibi işlenir
            val same = pages.filter { known[it.key] == it.hash }.map { it.key }; val idx = same.map { oldAt.getValue(it) }; val len = IntArray(idx.size) { 1 }; val prev = IntArray(idx.size) { -1 }
            for (a in idx.indices) for (b in 0 until a) if (idx[b] < idx[a] && len[b] + 1 > len[a]) { len[a] = len[b] + 1; prev[a] = b }
            val stay = HashSet<String>(); var z = len.indices.maxByOrNull { len[it] } ?: -1; while (z >= 0) { stay += same[z]; z = prev[z] }
            val changed = pages.map { it.key }.filter { it !in stay && it in ready }.toSet()
            val moveOld = old.pages.map { p -> if (p.key in changed) 0 else newAt[p.key] ?: 0 }; val moveNew = fresh.pages.map { newAt[it.key] ?: 0 }; val fill = changed.map { newAt.getValue(it) }.toSet()
            fun o(p: Int) = if (p <= 0) 0 else moveOld.getOrElse(p - 1) { 0 }
            fun f(p: Int) = if (p <= 0) 0 else moveNew.getOrElse(p - 1) { 0 }
            // 1) kalanlar
            class S(val kind: SectionKind, val title: String, val type: String, val id: Int, val blocks: MutableList<EditBlock>)
            val out = ArrayList<S>(); var next = old.next
            for (s in old.sections) {
                val bs = s.blocks.mapNotNull { b -> val ps = b.pieces.filter { it.page <= 0 || o(it.page) > 0 }.map { it.copy(page = o(it.page)) }; if (ps.isEmpty()) null else b.copy(pieces = ps, target = if (b.target > 0) o(b.target).let { t -> if (t > 0) t else old.pages.getOrNull(b.target - 1)?.let { newAt[it.key] } ?: 0 } else 0) }
                if (bs.isEmpty()) continue
                val lost = s.kind == SectionKind.BODY && s.blocks.first().kind == EditKind.CHAPTER && bs.first().kind != EditKind.CHAPTER
                if (lost && out.lastOrNull()?.kind == SectionKind.BODY) out.last().blocks += bs else out += S(s.kind, s.title, s.type, s.id, bs.toMutableList())
            }
            val notes = old.notes.filter { it.page <= 0 || o(it.page) > 0 }.map { it.copy(page = o(it.page)) }.toMutableList(); val noteId = HashMap<Int, Int>(); var nn = (old.notes.maxOfOrNull { it.id } ?: -1) + 1
            for (n in fresh.notes) if (f(n.page) in fill && nn < Footnotes.MAX) { noteId[n.id] = nn; notes += n.copy(id = nn++, page = f(n.page)) }
            fun conv(t: String) = if (t.none(Footnotes::isMark)) t else buildString { for (c in t) if (!Footnotes.isMark(c)) append(c) else noteId[Footnotes.idOf(c)]?.let { append(Footnotes.mark(it)) } }
            // 2) değişen sayfaların metni
            val flat = fresh.sections.flatMap { s -> s.blocks.mapIndexed { i, b -> Triple(s, b, i == 0) } }
            for (p in fill.sorted()) {
                var si = -1; var bi = -1; var best = 0
                out.forEachIndexed { a, s -> s.blocks.forEachIndexed { b, x -> val q = x.pieces.map { it.page }.filter { it < p }.maxOrNull() ?: 0; if (q > 0 && q >= best) { best = q; si = a; bi = b } } }
                if (si < 0 && out.isNotEmpty() && out[0].blocks.all { it.page == 0 }) { si = 0; bi = out[0].blocks.lastIndex } // Künye'den üretilmiş iç kapak
                for ((s, b, first) in flat) {
                    val ps = b.pieces.filter { f(it.page) == p }.map { EditPiece(p, conv(it.text)) }; if (ps.isEmpty()) continue
                    val before = b.pieces.any { f(it.page) in 1 until p }
                    val host = out.getOrNull(si)?.blocks?.getOrNull(bi)
                    if (before && host != null && host.kind == EditKind.TEXT && b.kind == EditKind.TEXT) { out[si].blocks[bi] = host.copy(pieces = host.pieces + ps); continue }
                    var nb = b.copy(id = next++, pieces = ps, target = f(b.target))
                    // paragraf sonraki (değişmemiş) sayfada sürüyordu
                    val rest = out.getOrNull(si)?.let { it.blocks.getOrNull(bi + 1) ?: out.getOrNull(si + 1)?.blocks?.firstOrNull() }
                    if (b.kind == EditKind.TEXT && rest != null && rest.kind == EditKind.TEXT && rest.page == p + 1 && p + 1 !in fill && b.pieces.any { f(it.page) == p + 1 }) { nb = nb.copy(pieces = nb.pieces + rest.pieces); out.forEach { it.blocks.remove(rest) } }
                    val here = out.getOrNull(si)
                    if (here != null && here.kind == s.kind && !(first && s.kind == SectionKind.BODY && b.kind == EditKind.CHAPTER)) { here.blocks.add(bi + 1, nb); bi++; continue }
                    val tail = here?.blocks?.drop(bi + 1).orEmpty(); val ns = S(s.kind, s.title, s.type, next++, mutableListOf(nb))
                    if (here != null) repeat(tail.size) { here.blocks.removeAt(here.blocks.lastIndex) }
                    out.add(si + 1, ns); if (tail.isNotEmpty()) { if (s.kind == here!!.kind) ns.blocks += tail else out.add(si + 2, S(here.kind, here.title, here.type, next++, tail.toMutableList())) }
                    si++; bi = 0
                }
            }
            val book = EditBook(out.map { EditSection(it.id, it.kind, it.title, it.type, it.blocks.toList()) }, notes, pages, old.checked.filter { c -> changed.none { c.startsWith("$it:") } }, next).tidy()
            return Refreshed(book, changed.count { it !in known }, changed.count { it in known })
        }
    }
}

/** Kitabın bugünkü sayfalarıyla açılmış düzenlemesi. [sources], [edit] kitabının sayfa sırasındadır (bilinmiyorsa null). */
class EditSession(val edit: EditBook, /** Aynı sayfaların düzenlenmemiş hâli */ val original: EditBook, val sources: List<SourcePage?>, val redone: Int, /** Kayıttaki düzenleme sayfalar değiştiği için yenilendi */ val renewed: Boolean) {
    private val at = original.pages.withIndex().associate { it.value.key to it.index + 1 }
    private val now = edit.pages.withIndex().associate { it.value.key to it.index + 1 }
    fun words(key: String, w: List<WordBox>): List<WordBox> { val n = now[key] ?: return w; return edit.words(n, original, at[key] ?: return w, w) }
    fun text(key: String, t: String): String { val n = now[key] ?: return t; return edit.text(n, original, at[key] ?: return t, t) }

    companion object {
        /** [keys] kitabın bütün sayfaları; [pages] okunmuş olanlar, okunmayı bekleyenler null; [texts] sayfaların geçerli metni. */
        fun open(meta: BookMeta, keys: List<String>, pages: List<SourcePage?>, texts: List<String>, old: EditBook?): EditSession {
            val stamp = keys.indices.map { EditPage(keys[it], if (pages[it] == null) EditPage.WAITING else EditBook.hash(texts[it])) }; val ready = keys.indices.filter { pages[it] != null }
            val fresh = EditBook.of(BookCompiler.compile(meta, ready.map { pages[it]!! }), ready.map { stamp[it] })
            val r = old?.let { BookLang.with(meta.language) { EditBook.refresh(it, stamp, fresh) } }; val e = r?.book ?: fresh; val by = keys.indices.associate { keys[it] to pages[it] }
            return EditSession(e, fresh, e.pages.map { by[it.key] }, r?.redone ?: 0, r != null && r.book != old)
        }
    }
}
