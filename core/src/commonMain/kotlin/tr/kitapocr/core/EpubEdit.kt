package tr.kitapocr.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** [kind]: "bozuk", "korumali" (kopya koruması), "epub-degil". */
class EpubError(val kind: String) : Exception(kind)

enum class EpubKind { TITLE, HEADING, TEXT, ITEM, LOOSE, IMAGE }

/** Kitaptaki bir metin parçası. [index] dosyadaki sırası. */
class EpubBlock internal constructor(val index: Int, val kind: EpubKind, val text: String, internal val from: Int, internal val to: Int, internal val el: El?, /** Öğenin bütün içeriği */ internal val full: Boolean) {
    internal val tag get() = el?.local.orEmpty()
    /** Türü değiştirilebilir (paragraf, başlık) */
    val canChange: Boolean get() = full && kind != EpubKind.IMAGE && (tag == "p" || tag == "div" || tag.length == 2 && tag[0] == 'h')
    val splits: Boolean get() = canChange || full && tag in setOf("li", "blockquote", "dd", "dt")
}
/** Listedeki satır; [block] -1 ise bölüm adı. */
class EpubLine(val key: String, val path: String, val block: Int, val kind: EpubKind?, val text: String, val chapter: Int)
/** Bölümler listesinde bir satır. [entry] içindekilerdeki sırası (-1: içindekilerde yok). [movable] dosyaları tek başına taşınıp silinebilir. */
class EpubChapter(val index: Int, val title: String, val level: Int, val entry: Int, val path: String, val frag: String, val movable: Boolean, internal val docs: List<String>)
data class EpubInfo(val title: String, val authors: String, val publisher: String, val date: String, val language: String)
class EpubReplaced(val book: EpubBook, val count: Int)

/** Özgün dosyaya göre değişenler; saklanıp geri yüklenebilir. [binary]: dosya yolu → telefondaki yeni resim. */
@Serializable data class EpubState(val changes: Map<String, String> = emptyMap(), val removed: Set<String> = emptySet(), val binary: Map<String, String> = emptyMap()) {
    fun encode(): String = Json.encodeToString(this)
    val empty: Boolean get() = changes.isEmpty() && removed.isEmpty() && binary.isEmpty()
    companion object { fun decode(s: String): EpubState? = runCatching { Json.decodeFromString<EpubState>(s) }.getOrNull() }
}

internal class TocNode(val title: String, val path: String, val frag: String, val start: Int, val end: Int, val labelFrom: Int, val labelTo: Int, val kids: List<TocNode>, val depth: Int) { fun flat(): List<TocNode> = listOf(this) + kids.flatMap { it.flat() } }

internal class EpubDoc(val path: String, val src: String) {
    val toks = Markup.tokens(src); val root = Markup.tree(src, toks)
    class Run(val from: Int, val to: Int, val el: El?, val full: Boolean, val text: String, val image: Boolean)
    /** Blok sınırları arasındaki metin parçaları. */
    val runs: List<Run> by lazy {
        val body = root.all().firstOrNull { it.local == "body" } ?: root; val out = ArrayList<Run>(); var from = body.innerStart; val stack = ArrayList<El>(); stack += body; var open = body
        val els = HashMap<Int, El>(); for (e in body.all()) els[e.start] = e; var image = false; var hide = 0
        fun close(at: Int, own: Boolean) {
            if (at > from) { val p = Markup.plain(src, from, at, open.local == "pre").text; if (p.isNotBlank() || image) out += Run(from, at, open.takeIf { it !== body }, own && open !== body && from == open.innerStart, p, image && p.isBlank()) }
            image = false
        }
        for (t in toks) { if (t.start < body.innerStart || t.start >= body.innerEnd) continue; val n = t.name.substringAfter(':').lowercase()
            if (t.kind == Tok.OPEN) { if (n == "img" || n == "image" || n == "svg") image = true; if (n in RAW && !t.self) hide++ }
            if (t.kind == Tok.CLOSE && n in RAW) hide--
            if (hide > 0 || n !in BLOCK) continue
            if (t.kind == Tok.OPEN) { close(t.start, false); if (!t.self) { open = els[t.start]!!; stack += open }; from = t.end }
            else if (t.kind == Tok.CLOSE) { val own = open.innerEnd == t.start; close(t.start, own); while (stack.size > 1 && stack.last().innerEnd <= t.start) stack.removeAt(stack.lastIndex); open = stack.last(); from = t.end }
        }
        close(body.innerEnd, false); out
    }
    /** [id] taşıyan öğenin yeri; yoksa -1. */
    fun idAt(id: String): Int = ids[id] ?: -1
    private val ids: Map<String, Int> by lazy { val o = HashMap<String, Int>(); for (t in toks) if (t.kind == Tok.OPEN) { val g = src.substring(t.start, t.end); if (" id" !in g && " name" !in g && "\nid" !in g && "\tid" !in g) continue; for (n in listOf("id", "name")) Markup.tagAttr(g, n)?.let { if (it !in o) o[it] = t.start } }; o }
    companion object {
        private val RAW = setOf("svg", "math", "script", "style")
        val BLOCK = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "div", "blockquote", "td", "th", "dt", "dd", "figcaption", "caption", "pre", "section", "article", "aside", "header", "footer", "main", "figure", "ul", "ol", "dl", "table", "tr", "tbody", "thead", "tfoot", "nav", "hr", "address", "center", "details", "summary", "hgroup", "body")
    }
}

/** Dışarıdan gelen EPUB. Özgün dosya değişmez; dokunulmayan her girdi sıkıştırılmış hâliyle aynen kopyalanır. */
class EpubFile(source: ByteSource) {
    internal val zip = ZipIn(source); internal val byName = zip.entries.associateBy { it.name }
    internal val opf: String
    init {
        val c = byName["META-INF/container.xml"] ?: throw EpubError("epub-degil")
        byName["META-INF/encryption.xml"]?.let { e -> val t = zip.bytes(e).decodeToString(); val font = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
            if (Regex("EncryptionMethod[^>]*Algorithm\\s*=\\s*[\"']([^\"']+)").findAll(t).any { it.groupValues[1] !in font }) throw EpubError("korumali") }
        if ("META-INF/rights.xml" in byName || "META-INF/license.lcpl" in byName) throw EpubError("korumali")
        val t = zip.bytes(c).decodeToString(); opf = Markup.tree(t).all().firstOrNull { it.local == "rootfile" }?.let { Markup.attr(t, it, "full-path") }?.takeIf { it in byName } ?: throw EpubError("bozuk")
    }
    private val cache = HashMap<String, String?>()
    internal fun text(path: String): String? = cache.getOrPut(path) { byName[path]?.let { e -> runCatching { zip.bytes(e).decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF") }.getOrNull() } }
    internal fun bytes(path: String): ByteArray? = byName[path]?.let { zip.bytes(it) }
    fun book(state: EpubState = EpubState()): EpubBook = EpubBook(this, state, HashMap())
}

/** Düzenlenen kitap; değişmez, her işlem yenisini döndürür. */
class EpubBook internal constructor(private val file: EpubFile, val state: EpubState, private val docs: HashMap<String, EpubDoc>) {
    private fun text(path: String): String? = if (path in state.removed) null else state.changes[path] ?: file.text(path)
    private fun doc(path: String): EpubDoc? { val t = text(path) ?: return null; val d = docs[path]; if (d != null && d.src == t) return d; return EpubDoc(path, t).also { docs[path] = it } }
    private fun with(vararg c: Pair<String, String?>): EpubBook { val m = state.changes.toMutableMap(); for ((k, v) in c) if (v != null) { if (v == file.text(k)) m.remove(k) else m[k] = v }; return EpubBook(file, state.copy(changes = m), HashMap(docs)) }
    private fun with(s: EpubState) = EpubBook(file, s, HashMap(docs))

    /** Aynı kitabın hiç değiştirilmemiş hâli. */
    fun fresh(): EpubBook = file.book()

    // ------------------------------------------------------------------ paket
    private class Item(val id: String, val path: String, val type: String, val props: List<String>, val el: El)
    private val opfText = text(file.opf)!!; private val opfTree = Markup.xml(opfText); private val opfAll = opfTree.all().toList()
    private fun El.a(n: String) = Markup.attr(opfText, this, n)
    private val items = opfAll.filter { it.local == "item" && it.parent?.local == "manifest" }.map { Item(it.a("id").orEmpty(), resolve(file.opf, it.a("href").orEmpty()).first, it.a("media-type").orEmpty(), it.a("properties").orEmpty().split(' '), it) }
    private val refs = opfAll.filter { it.local == "itemref" }
    private val navPath = items.firstOrNull { "nav" in it.props }?.path
    private val ncxPath = opfAll.firstOrNull { it.local == "spine" }?.a("toc")?.let { id -> items.firstOrNull { it.id == id }?.path } ?: items.firstOrNull { it.type == "application/x-dtbncx+xml" }?.path
    private val v3 = opfAll.firstOrNull { it.local == "package" }?.a("version")?.startsWith("3") == true
    /** Okuma sırası */
    private val spine: List<String> = refs.mapNotNull { r -> val id = r.a("idref"); items.firstOrNull { it.id == id }?.path }

    private fun resolve(base: String, href: String): Pair<String, String> {
        val h = href.substringBefore('#'); val f = href.substringAfter('#', ""); if (h.isEmpty()) return base to f; if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(h)) return h to f
        val parts = ArrayList<String>(); if (!h.startsWith("/")) parts += base.split('/').dropLast(1); for (p in decode(h).split('/')) when (p) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex); else -> parts += p }
        val p = parts.joinToString("/"); return (if (p in file.byName || p in state.binary) p else file.byName.keys.firstOrNull { it.equals(p, true) } ?: p) to f
    }
    private fun decode(h: String): String { if ('%' !in h) return h; val o = ByteBuf(); var i = 0; while (i < h.length) { val c = if (h[i] == '%' && i + 2 < h.length + 0) h.substring(i + 1, minOf(i + 3, h.length)).toIntOrNull(16) else null; if (c != null) { o.write(c); i += 3 } else { o.write(h[i].toString().encodeToByteArray()); i++ } }; return o.toByteArray().decodeToString() }
    private fun relative(from: String, to: String): String { val a = from.split('/').dropLast(1); val b = to.split('/'); var k = 0; while (k < a.size && k < b.size - 1 && a[k] == b[k]) k++
        return ("../".repeat(a.size - k) + b.drop(k).joinToString("/")).encodeToByteArray().joinToString("") { x -> val c = x.toInt() and 255; if (c in 48..57 || c in 65..90 || c in 97..122 || c.toChar() in "/._-~()!*,") c.toChar().toString() else "%" + "%02X".fmt(c) } }

    // ------------------------------------------------------------------ içindekiler
    private fun tocOf(path: String?, ncx: Boolean): List<TocNode> {
        val t = path?.let { text(it) } ?: return emptyList(); val root = if (ncx) Markup.xml(t) else Markup.tree(t)
        fun node(e: El, d: Int): TocNode? {
            val label: El; val href: String
            if (ncx) { label = e.kids.firstOrNull { it.local == "navlabel" }?.kids?.firstOrNull { it.local == "text" } ?: return null; href = e.kids.firstOrNull { it.local == "content" }?.let { Markup.attr(t, it, "src") }.orEmpty() }
            else { val x = e.kids.firstOrNull { it.local == "a" || it.local == "span" } ?: e.kids.firstOrNull { it.local != "ol" }?.all()?.firstOrNull { it.local == "a" } ?: return null; label = x; href = Markup.attr(t, x, "href").orEmpty() }
            val r = if (href.isEmpty()) "" to "" else resolve(path, href); val kids = if (ncx) e.kids.filter { it.local == "navpoint" } else e.kids.filter { it.local == "ol" }.flatMap { o -> o.kids.filter { it.local == "li" } }
            return TocNode(Markup.plain(t, label.innerStart, label.innerEnd).text.replace('\n', ' ').trim(), r.first, r.second, e.start, e.end, label.innerStart, label.innerEnd, kids.mapNotNull { node(it, d + 1) }, d)
        }
        return tops(t, root, ncx)?.kids?.filter { it.local == (if (ncx) "navpoint" else "li") }?.mapNotNull { node(it, 1) }.orEmpty()
    }
    private fun tops(t: String, root: El, ncx: Boolean): El? = if (ncx) root.all().firstOrNull { it.local == "navmap" } else root.all().filter { it.local == "nav" }.let { ns -> ns.firstOrNull { "toc" in (Markup.attr(t, it, "epub:type") ?: Markup.attr(t, it, "role")).orEmpty().split(' ', '-') } }?.all()?.firstOrNull { it.local == "ol" }
    private val toc: List<TocNode> by lazy { tocOf(navPath, false).ifEmpty { tocOf(ncxPath, true) } }
    private val flat: List<TocNode> by lazy { toc.flatMap { it.flat() } }
    /** İki içindekiler dosyasına aynı işlemi uygular. */
    private fun tocEdit(f: (String, List<TocNode>, Boolean) -> String): EpubBook = with(navPath?.let { p -> text(p)?.let { p to f(it, tocOf(p, false), false) } } ?: ("" to null), ncxPath?.let { p -> text(p)?.let { p to order(f(it, tocOf(p, true), true)) } } ?: ("" to null))
    private fun order(t: String): String { var n = 0; return Regex("(\\splayOrder\\s*=\\s*[\"'])\\d+").replace(t) { it.groupValues[1] + ++n } }

    // ------------------------------------------------------------------ metin
    private val blockCache = HashMap<String, List<EpubBlock>>()
    fun blocks(path: String): List<EpubBlock> = blockCache.getOrPut(path) { makeBlocks(path) }
    private fun makeBlocks(path: String): List<EpubBlock> {
        val d = doc(path) ?: return emptyList(); if (path == navPath) return emptyList(); val titles = titlesOf(path, d)
        return d.runs.mapIndexed { i, r -> val tag = r.el?.local.orEmpty(); val head = tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6'
            EpubBlock(i, when { r.image -> EpubKind.IMAGE; i in titles -> EpubKind.TITLE; head -> EpubKind.HEADING; !r.full -> EpubKind.LOOSE; tag == "li" || tag == "dd" || tag == "dt" -> EpubKind.ITEM; else -> EpubKind.TEXT }, r.text, r.from, r.to, r.el, r.full) }
    }
    private fun isHead(r: EpubDoc.Run) = r.el?.local?.let { it.length == 2 && it[0] == 'h' && it[1] in '1'..'6' } == true
    /** İçindekilerin gösterdiği öğe sıraları → içindekilerdeki sırası. */
    private val byPath: Map<String, List<Int>> by lazy { flat.indices.groupBy { flat[it].path } }
    private val titleCache = HashMap<String, Map<Int, Int>>()
    private fun titlesOf(path: String, d: EpubDoc): Map<Int, Int> = titleCache.getOrPut(path) { makeTitles(path, d) }
    private fun makeTitles(path: String, d: EpubDoc): Map<Int, Int> {
        val o = LinkedHashMap<Int, Int>()
        byPath[path].orEmpty().forEach { k -> val n = flat[k]
            val i = if (n.frag.isEmpty()) d.runs.indexOfFirst(::isHead) else { val at = d.idAt(n.frag); if (at < 0) -1 else d.runs.indexOfFirst { it.to > at && !it.image } }
            if (i >= 0 && i !in o && (isHead(d.runs[i]) || n.frag.isNotEmpty() && d.runs[i].full && d.runs[i].text.length <= 120 && d.runs[i].el?.local in setOf("p", "div"))) o[i] = k }
        return o
    }
    private fun replaceRange(path: String, a: Int, b: Int, t: String) = with(path to doc(path)!!.src.replaceRange(a, b, t))

    /** Yeni metin; satır başı paragrafı böler, boş metin öğeyi siler. Değişmeyen sözcüklerin biçimi ve bağlantıları kalır. */
    fun setText(path: String, block: Int, new: String): EpubBook {
        val b = blocks(path).getOrNull(block) ?: return this; val s = doc(path)!!.src; val pre = b.tag == "pre"; val n = new.replace("\r", "").let { if (pre) it else it.trim().replace(Regex("[ \\t]*\n\\s*"), "\n") }
        if (n == b.text) return this; if (n.isBlank()) return delete(path, block)
        val e = edit(s, b, Markup.diff(b.text, n)); val r = with(path to s.replaceRange(e.first.first, e.first.last + 1, e.second))
        return if (b.kind == EpubKind.TITLE) titlesOf(path, doc(path)!!)[block]?.let { k -> r.tocRename(k, n.lines().first()) } ?: r else r
    }
    private fun edit(s: String, b: EpubBlock, hs: List<Markup.Hunk>): Pair<IntRange, String> {
        val pre = b.tag == "pre"; val parts = Markup.apply(s, b.from, b.to, Markup.plain(s, b.from, b.to, pre), hs, b.splits, pre).let { l -> if (l.size == 1) l else l.filter { x -> Markup.plain(x, 0, x.length).text.isNotBlank() || "<img" in x } }
        val e = b.el; if (parts.size <= 1 || e == null) return (b.from until b.to) to parts.firstOrNull().orEmpty()
        val tag = s.substring(e.start, e.innerStart); val close = s.substring(e.innerEnd, e.end).ifEmpty { "</${e.name}>" }
        return (e.start until e.end) to parts.mapIndexed { i, p -> (if (i == 0) tag else Markup.withoutAttr(tag, "id")) + p.trim() + close }.joinToString("\n")
    }
    fun delete(path: String, block: Int): EpubBook {
        val b = blocks(path).getOrNull(block) ?: return this; val s = doc(path)!!.src; val k = titlesOf(path, doc(path)!!)[block]
        val ids = Markup.tokens(s, if (b.full) b.el!!.start else b.from, b.to).filter { it.kind == Tok.OPEN }.mapNotNull { Markup.tagAttr(s.substring(it.start, it.end), "id") }
        val keep = ids.joinToString("") { "<span id=\"${Markup.esc(it, true)}\"></span>" }
        // bağlantıların gösterdiği yer boşa düşmesin diye kimlikler kalır
        val r = if (b.full && b.tag !in setOf("li", "td", "th", "dt", "dd", "caption", "figcaption", "section", "article", "aside", "main")) replaceRange(path, b.el!!.start, b.el.end, if (keep.isEmpty()) "" else "<div>$keep</div>") else replaceRange(path, b.from, b.to, keep)
        return if (k != null) r.tocRemove(setOf(k)) else r
    }
    private fun prev(path: String, block: Int): Pair<EpubBlock, EpubBlock>? { val l = blocks(path); val b = l.getOrNull(block) ?: return null; val a = l.getOrNull(block - 1) ?: return null
        return if (b.canChange && a.canChange && a.kind == EpubKind.TEXT && b.kind == EpubKind.TEXT && a.el!!.parent === b.el!!.parent && doc(path)!!.src.substring(a.el.end, b.el.start).isBlank()) a to b else null }
    fun canMergeUp(path: String, block: Int): Boolean = prev(path, block) != null
    fun mergeUp(path: String, block: Int): EpubBook { val (a, b) = prev(path, block) ?: return this; val s = doc(path)!!.src; val id = Markup.attr(s, b.el!!, "id")?.let { "<span id=\"${Markup.esc(it, true)}\"></span>" }.orEmpty()
        return replaceRange(path, a.from, b.el.end, s.substring(a.from, a.to).trimEnd() + " " + id + s.substring(b.from, b.to).trimStart() + "</${a.el!!.name}>") }

    /** Paragraf, ara başlık ya da (içindekilere giren) bölüm başlığı yapar. */
    fun setKind(path: String, block: Int, kind: EpubKind): EpubBook {
        val b = blocks(path).getOrNull(block) ?: return this; if (!b.canChange || b.kind == kind) return this
        val d = doc(path)!!; val e = b.el!!; val k = titlesOf(path, d)[block]; val head = b.tag.length == 2 && b.tag[0] == 'h'
        val level = titleLevel(); val name = when (kind) { EpubKind.TITLE -> if (head && b.tag[1] - '0' <= level) b.tag else "h$level"; EpubKind.HEADING -> if (head && b.tag[1] - '0' > level) b.tag else "h${minOf(level + 1, 6)}"; else -> "p" }
        var tag = d.src.substring(e.start, e.innerStart); var id = Markup.tagAttr(tag, "id")
        if (name != b.tag) { val keep = listOf("id", "lang", "xml:lang", "dir").mapNotNull { n -> Markup.tagAttr(tag, n)?.let { n to it } }; tag = "<$name" + keep.joinToString("") { (n, v) -> " $n=\"${Markup.esc(v, true)}\"" } + ">" }
        if (kind == EpubKind.TITLE && id == null) { id = freshId(d.src); tag = Markup.withAttr(tag, "id", id) }
        val r = replaceRange(path, e.start, e.end, tag + d.src.substring(e.innerStart, e.innerEnd) + "</$name>")
        return if (kind == EpubKind.TITLE) r.tocAdd(path, id!!, b.text.replace('\n', ' '), block) else if (k != null) r.tocRemove(setOf(k)) else r
    }
    private fun freshId(s: String): String { var n = 1; while ("pb-$n\"" in s) n++; return "pb-$n" }
    private fun titleLevel(): Int { val c = IntArray(7); for (p in spine.distinct()) if (p != navPath) { val d = doc(p) ?: continue; for (i in titlesOf(p, d).keys) d.runs[i].el!!.local.let { if (it.length == 2 && it[0] == 'h') c[it[1] - '0']++ } }; return (1..6).maxByOrNull { c[it] }?.takeIf { c[it] > 0 } ?: 1 }

    // ------------------------------------------------------------------ bul ve değiştir
    /** Bulunan yerlerin satır anahtarları, kitap sırasıyla (bir satırda birden çoksa yinelenir). */
    fun find(find: String, lang: String, case: Boolean, whole: Boolean): List<String> = BookLang.with(BookLang.of(lang)) { spine.distinct().flatMap { p -> blocks(p).flatMap { b -> List(EditBook.ranges(b.text, find, case, whole).size) { "$p#${b.index}" } } } }
    fun spans(text: String, find: String, lang: String, case: Boolean, whole: Boolean): List<Int> = BookLang.with(BookLang.of(lang)) { EditBook.ranges(text, find, case, whole) }
    fun replaceAll(find: String, with: String, lang: String, case: Boolean, whole: Boolean): EpubReplaced = BookLang.with(BookLang.of(lang)) {
        var n = 0; val out = ArrayList<Pair<String, String?>>(); val names = ArrayList<Pair<Int, String>>()
        for (p in spine.distinct()) { val bs = blocks(p); if (bs.isEmpty()) continue; val d = doc(p)!!; var s = d.src; val t = titlesOf(p, d)
            for (b in bs.reversed()) { val at = EditBook.ranges(b.text, find, case, whole); if (at.isEmpty()) continue; n += at.size; val e = edit(d.src, b, at.map { Markup.Hunk(it, it + find.length, with) }); s = s.replaceRange(e.first.first, e.first.last + 1, e.second)
                t[b.index]?.let { k -> val sb = StringBuilder(); var q = 0; for (i in at) { sb.append(b.text, q, i).append(with); q = i + find.length }; names += k to sb.append(b.text, q, b.text.length).toString() } }
            if (s != d.src) out += p to s }
        var r = if (out.isEmpty()) this else with(*out.toTypedArray()); for ((k, v) in names) r = r.tocRename(k, v); EpubReplaced(r, n)
    }

    // ------------------------------------------------------------------ bölümler
    val chapters: List<EpubChapter> by lazy {
        class G(val docs: ArrayList<String>, val entries: List<Int>, val title: String)
        val gs = ArrayList<G>(); val by = flat.indices.groupBy { flat[it].path }
        for (p in spine.distinct()) { val e = by[p].orEmpty(); val d = if (p == navPath) null else doc(p)
            if (e.isNotEmpty()) gs += G(arrayListOf(p), e, flat[e[0]].title)
            else if (p == navPath) gs += G(arrayListOf(p), e, BookLang.t("İçindekiler", "Contents", "Índice"))
            else { val h = d?.runs?.firstOrNull { it.el?.local == "h1" || it.el?.local == "h2" }?.text; val last = gs.lastOrNull()
                if (h == null && last != null && last.docs[0] != navPath && last.entries.isNotEmpty()) last.docs += p
                else gs += G(arrayListOf(p), e, (h ?: d?.runs?.firstOrNull { !it.image }?.text ?: if (gs.isEmpty()) BookLang.t("Kapak", "Cover", "Cubierta") else BookLang.t("Resim sayfası", "Picture page", "Página de imagen")).replace('\n', ' ').let { if (it.length > 60) it.take(57).trimEnd() + "…" else it }) } }
        val o = ArrayList<EpubChapter>()
        for (g in gs) { val f = g.entries.firstOrNull(); o += EpubChapter(o.size, g.title, f?.let { flat[it].depth } ?: 1, f ?: -1, g.docs[0], f?.let { flat[it].frag }.orEmpty(), true, g.docs)
            for (k in g.entries.drop(1)) o += EpubChapter(o.size, flat[k].title, maxOf(flat[k].depth, 2), k, g.docs[0], flat[k].frag, false, emptyList()) }
        o
    }
    fun lines(): List<EpubLine> { val o = ArrayList<EpubLine>(); for (c in chapters) if (c.movable) { o += EpubLine("c${c.docs[0]}", c.docs[0], -1, null, c.title, c.index); for (p in c.docs) for (b in blocks(p)) o += EpubLine("$p#${b.index}", p, b.index, b.kind, b.text, c.index) }; return o }
    /** Bölümün listede açılacağı satır. */
    fun lineOf(c: EpubChapter): String { if (c.movable) return "c${c.path}"; val d = doc(c.path) ?: return "c${c.path}"; return titlesOf(c.path, d).entries.firstOrNull { it.value == c.entry }?.let { "${c.path}#${it.key}" } ?: "c${c.path}" }

    /** Bölümün adını hem içindekilerde hem (aynıysa) sayfadaki başlıkta değiştirir. */
    fun rename(chapter: Int, title: String): EpubBook {
        val c = chapters.getOrNull(chapter) ?: return this; val t = title.trim().replace('\n', ' '); if (t.isEmpty() || t == c.title) return this; val d = doc(c.path)
        val i = if (d == null || c.path == navPath) null else if (c.entry >= 0) titlesOf(c.path, d).entries.firstOrNull { it.value == c.entry }?.key else d.runs.indexOfFirst(::isHead).takeIf { it >= 0 }
        val same = i != null && d!!.runs[i].text.replace('\n', ' ').trim().equals(c.title, true); val r = if (same) setText(c.path, i!!, t) else this
        return if (c.entry >= 0) r.tocRename(c.entry, t) else r
    }
    private fun movables() = chapters.filter { it.movable }
    fun canMove(chapter: Int, by: Int): Boolean { val l = movables(); val i = l.indexOfFirst { it.index == chapter }; return i >= 0 && i + by in l.indices }
    fun move(chapter: Int, by: Int): EpubBook { if (!canMove(chapter, by)) return this; val l = movables().toMutableList(); val i = l.indexOfFirst { it.index == chapter }; l.add(i + by, l.removeAt(i)); return reorder(l.flatMap { it.docs }).tocSort() }
    private fun reorder(paths: List<String>): EpubBook {
        if (refs.isEmpty()) return this; val by = refs.groupBy { r -> items.firstOrNull { it.id == r.a("idref") }?.path }; val l = paths.distinct().flatMap { by[it].orEmpty() } + by[null].orEmpty()
        return with(file.opf to opfText.replaceRange(refs.first().start, refs.last().end, l.joinToString("\n    ") { opfText.substring(it.start, it.end) }))
    }
    fun canDelete(chapter: Int): Boolean = chapters.getOrNull(chapter)?.movable == true && chapters[chapter].docs.none { it == navPath } && movables().size > 1
    /** Bölümü dosyalarıyla çıkarır; içindekiler, sayfa listesi ve ona giden bağlantılar da temizlenir. */
    fun deleteChapter(chapter: Int): EpubBook {
        if (!canDelete(chapter)) return this; val gone = chapters[chapter].docs.toSet(); val smil = items.filter { it.path in gone }.mapNotNull { it.el.a("media-overlay") }.toSet()
        val out = items.filter { it.path in gone || it.id in smil }; val goneRefs = refs.filter { r -> r.a("idref") in out.map { it.id } }; val ids = (out.map { it.id } + goneRefs.mapNotNull { it.a("id") }).toSet()
        // dizin gibi derlemeler: içindeki bağlantıların hepsi gidiyorsa derleme de gider
        fun dead(e: El) = e.local == "link" && resolve(file.opf, e.a("href").orEmpty()).first in gone
        val cols = opfAll.filter { it.local == "collection" }.filter { c -> c.all().filter { it.local == "link" }.toList().let { l -> l.any(::dead) && l.all(::dead) } }; val inCols = cols.flatMap { it.all().toList() }.toSet()
        val cut = (out.map { it.el } + goneRefs + cols.filter { it !in inCols } + opfAll.filter { dead(it) && it.parent?.local == "collection" && it !in inCols } + opfAll.filter { it.local == "reference" && resolve(file.opf, it.a("href").orEmpty()).first in gone } + opfAll.filter { (it.local == "meta" || it.local == "link") && it.a("refines")?.removePrefix("#") in ids }).sortedByDescending { it.start }
        var o = opfText; for (e in cut) o = o.removeRange(e.start, e.end)
        o = Regex("<guide>\\s*</guide>").replace(o, "")
        val r = tocRemove(gone) { n -> n.path in gone }.let { b -> b.with(b.state.copy(changes = b.state.changes - gone + (file.opf to o), removed = state.removed + out.map { it.path })) }
        // öteki sayfalardan ve sayfa listesinden bu bölüme giden bağlantılar
        val ch = ArrayList<Pair<String, String?>>()
        for (p in (r.items.filter { it.type == "application/xhtml+xml" }.map { it.path } + listOfNotNull(ncxPath)).distinct()) { var t = r.text(p) ?: continue; if (gone.none { it.substringAfterLast('/').let { n -> n in t || relative(p, it) in t } }) continue
            val els = (if (p == ncxPath) Markup.xml(t) else Markup.tree(t)).all().toList()
            fun dead(e: El, n: String) = Markup.attr(t, e, n)?.let { resolve(p, it).first in gone } == true
            val ed = if (p == ncxPath) els.filter { it.local == "pagetarget" && it.kids.any { k -> k.local == "content" && dead(k, "src") } }.map { Triple(it.start, it.end, "") }
                else els.filter { it.local == "a" && dead(it, "href") }.map { a -> val li = a.parent?.takeIf { it.local == "li" && p == navPath }; if (li != null) Triple(li.start, li.end, "") else Triple(a.start, a.innerStart, Markup.withoutAttr(t.substring(a.start, a.innerStart), "href")) }
            if (ed.isEmpty()) continue; for ((a, b, x) in ed.sortedByDescending { it.first }) t = t.replaceRange(a, b, x); if (p == navPath) t = prune(t) else if (p == ncxPath) Markup.xml(t).all().filter { it.local == "pagelist" && it.all().none { k -> k.local == "pagetarget" } }.toList().reversed().forEach { e -> t = t.removeRange(e.start, e.end) }; ch += p to (if (p == ncxPath) order(t) else t) }
        return if (ch.isEmpty()) r else r.with(*ch.toTypedArray())
    }

    private fun tocRename(k: Int, title: String): EpubBook { val n = flat.getOrNull(k) ?: return this; val same = flat.take(k).count { it.path == n.path && it.frag == n.frag }
        return tocEdit { t, l, _ -> l.flatMap { it.flat() }.filter { it.path == n.path && it.frag == n.frag }.let { it.getOrNull(same) ?: it.firstOrNull() }?.let { if (it.title == title) t else t.replaceRange(it.labelFrom, it.labelTo, Markup.esc(title)) } ?: t } }
    /** Boş kalan listeleri, başlıkları ve nav öğelerini kaldırır. */
    private fun prune(x: String): String { var t = x; while (true) { val n = Regex("<li[^>]*>\\s*(<span[^>]*>[^<]*</span>)?\\s*</li>").replace(Regex("<ol[^>]*>\\s*</ol>").replace(t, ""), ""); if (n == t) break; t = n }
        for (e in Markup.tree(t).all().filter { it.local == "nav" }.toList().reversed()) if (e.all().none { it.local == "ol" }) t = t.removeRange(e.start, e.end); return t }
    private fun tocRemove(ks: Set<Int>): EpubBook { if (ks.isEmpty()) return this; val gone = ks.map { flat[it].path to flat[it].frag }.toSet(); return tocRemove { (it.path to it.frag) in gone } }
    private fun tocRemove(paths: Set<String> = emptySet(), gone: (TocNode) -> Boolean): EpubBook {
        // içindekiler hiç boş kalamaz: kalan ilk sayfaya kitabın adıyla tek satır
        fun last(ncx: Boolean, ns: String): String { val p = spine.firstOrNull { it !in paths && it != navPath } ?: return ""; val href = Markup.esc(relative((if (ncx) ncxPath else navPath)!!, p), true); val n = Markup.esc(info.title.ifBlank { "1" }); return if (ncx) "<${ns}navPoint id=\"pb-ilk\" playOrder=\"1\"><${ns}navLabel><${ns}text>$n</${ns}text></${ns}navLabel><${ns}content src=\"$href\"/></${ns}navPoint>" else "<li><a href=\"$href\">$n</a></li>" }
        return tocEdit { t, l, ncx ->
            fun out(n: TocNode): String { val dead = gone(n); if (n.kids.isEmpty()) return if (dead) "" else t.substring(n.start, n.end); val kids = n.kids.joinToString("\n") { out(it) }
                if (dead || n.path.isEmpty() && kids.isBlank()) return kids; val a = n.kids.first().start; val b = n.kids.last().end; val r = t.substring(n.start, a) + kids + t.substring(b, n.end); return if (kids.isBlank() && !ncx) Regex("<ol[^>]*>\\s*</ol>").replace(r, "") else r }
            if (l.isEmpty()) t else l.joinToString("\n") { out(it) }.let { x -> t.replaceRange(l.first().start, l.last().end, x.ifBlank { last(ncx, prefix(t, l[0], ncx)) }) } } }
    private fun prefix(t: String, n: TocNode, ncx: Boolean): String = if (!ncx) "" else Regex("^<([A-Za-z0-9_.-]+:)").find(t.substring(n.start, minOf(t.length, n.start + 40)))?.groupValues?.get(1).orEmpty()
    private fun tocSort(): EpubBook { val at = spine.withIndex().associate { it.value to it.index }; fun key(n: TocNode) = n.flat().mapNotNull { at[it.path] }.minOrNull() ?: Int.MAX_VALUE
        return tocEdit { t, l, _ -> val s = l.sortedBy(::key); if (s == l) t else t.replaceRange(l.first().start, l.last().end, s.joinToString("\n") { t.substring(it.start, it.end) }) } }
    private fun tocAdd(path: String, id: String, title: String, block: Int): EpubBook {
        val at = spine.withIndex().associate { it.value to it.index }; val me = at[path] ?: return this; val d = doc(path)!!; val my = d.idAt(id)
        // kendisinden önce gelen son satırın ardına
        fun before(n: TocNode): Boolean { val s = at[n.path] ?: return false; return s < me || s == me && (n.frag.isEmpty() || d.idAt(n.frag) in 0 until my) }
        return tocEdit { t, l, ncx -> val p = (if (ncx) ncxPath else navPath)!!; val href = Markup.esc(relative(p, path) + "#" + id, true); val ns = l.firstOrNull()?.let { prefix(t, it, ncx) }.orEmpty()
            val x = if (ncx) "<${ns}navPoint id=\"pb-$me-$block\" playOrder=\"1\"><${ns}navLabel><${ns}text>${Markup.esc(title)}</${ns}text></${ns}navLabel><${ns}content src=\"$href\"/></${ns}navPoint>" else "<li><a href=\"$href\">${Markup.esc(title)}</a></li>"
            val prev = l.flatMap { it.flat() }.lastOrNull(::before); val top = l.firstOrNull()
            when { prev != null -> { val pos = if (prev.kids.isEmpty()) prev.end else l.last { it.start <= prev.start }.end; t.replaceRange(pos, pos, "\n$x") }; top != null -> t.replaceRange(top.start, top.start, "$x\n"); else -> tops(t, if (ncx) Markup.xml(t) else Markup.tree(t), ncx)?.let { t.replaceRange(it.innerStart, it.innerStart, "\n$x\n") } ?: t } }
    }

    // ------------------------------------------------------------------ künye ve kapak
    private val metaEl get() = opfAll.firstOrNull { it.local == "metadata" }
    private fun dc(n: String) = opfAll.filter { it.local == n && it.name != n && it.parent?.let { p -> p.local == "metadata" || p.local == "dc-metadata" } == true }
    private fun inner(e: El) = Markup.plain(opfText, e.innerStart, e.innerEnd).text.trim()
    val info: EpubInfo get() = EpubInfo(dc("title").firstOrNull()?.let(::inner).orEmpty(), dc("creator").joinToString("; ") { inner(it) }, dc("publisher").firstOrNull()?.let(::inner).orEmpty(), dc("date").firstOrNull()?.let(::inner).orEmpty(), dc("language").firstOrNull()?.let(::inner).orEmpty())
    fun setInfo(n: EpubInfo): EpubBook {
        val o = info; if (o == n) return this; val m = metaEl ?: return this; val p = opfAll.firstOrNull { it.local == "title" && it.name.contains(':') }?.name?.substringBefore(':') ?: "dc"; val ed = ArrayList<Triple<Int, Int, String>>()
        fun drop(e: El) { ed += Triple(e.start, e.end, ""); val id = e.a("id") ?: return; opfAll.filter { it.local == "meta" && it.a("refines") == "#$id" }.forEach { ed += Triple(it.start, it.end, "") } }
        fun one(name: String, old: String, new: String, need: Boolean = false) { val v = new.trim(); if (v == old || v.isEmpty() && need) return; val e = dc(name).firstOrNull(); if (e == null) ed += Triple(m.innerEnd, m.innerEnd, "  <$p:$name>${Markup.esc(v)}</$p:$name>\n  ") else if (v.isEmpty()) drop(e) else ed += Triple(e.start, e.end, opfText.substring(e.start, e.innerStart).trimEnd('>', '/').trimEnd() + ">${Markup.esc(v)}</${e.name}>") }
        one("title", o.title, n.title, true); one("publisher", o.publisher, n.publisher); one("date", o.date, n.date); one("language", o.language, n.language, true)
        val a = n.authors.split(';').map { it.trim() }.filter { it.isNotEmpty() }; val cs = dc("creator")
        if (a != cs.map(::inner)) { cs.forEach(::drop); val x = a.joinToString("\n    ") { "<$p:creator>${Markup.esc(it)}</$p:creator>" }; val at = cs.firstOrNull()?.start ?: m.innerEnd; ed += Triple(at, at, x) }
        var t = opfText; for ((x, y, v) in ed.distinct().sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second })) t = t.replaceRange(x, y, v)
        return with(file.opf to t)
    }
    private val coverItem: Item? = items.firstOrNull { "cover-image" in it.props } ?: opfAll.firstOrNull { it.local == "meta" && it.a("name") == "cover" }?.a("content")?.let { c -> items.firstOrNull { it.id == c && it.type.startsWith("image/") } }
    /** Yeni kapağın kaydedileceği biçim: "png" ya da "jpg". */
    val coverFormat: String get() = if (coverItem?.type == "image/png") "png" else "jpg"
    /** Kapak resmi: telefondaki yeni resmin adı ([EpubState.binary]) ya da kitaptaki baytlar. */
    val newCover: String? get() = coverItem?.let { state.binary[it.path] }
    fun coverBytes(): ByteArray? = coverItem?.let { file.bytes(it.path) }
    fun setCover(name: String): EpubBook {
        val c = coverItem; if (c != null && (c.type == "image/png" || c.type == "image/jpeg")) return with(state.copy(binary = state.binary + (c.path to name)))
        val man = opfAll.firstOrNull { it.local == "manifest" } ?: return this; val path = file.opf.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "pb-cover.jpg"; val ed = ArrayList<Triple<Int, Int, String>>()
        ed += Triple(man.innerEnd, man.innerEnd, "  <item id=\"pb-cover\" href=\"pb-cover.jpg\" media-type=\"image/jpeg\"${if (v3) " properties=\"cover-image\"" else ""}/>\n  ")
        if (c != null) { val tag = opfText.substring(c.el.start, c.el.innerStart); val left = c.props.filter { it != "cover-image" && it.isNotEmpty() }.joinToString(" "); if ("cover-image" in c.props) ed += Triple(c.el.start, c.el.innerStart, if (left.isEmpty()) Markup.withoutAttr(tag, "properties") else Markup.withAttr(tag, "properties", left)) }
        opfAll.filter { it.local == "meta" && it.a("name") == "cover" }.forEach { ed += Triple(it.start, it.end, "") }; metaEl?.let { ed += Triple(it.innerEnd, it.innerEnd, "  <meta name=\"cover\" content=\"pb-cover\"/>\n  ") }
        var t = opfText; for ((x, y, v) in ed.sortedByDescending { it.first }) t = t.replaceRange(x, y, v)
        return with(state.copy(changes = state.changes + (file.opf to t), binary = state.binary + (path to name)))
    }

    // ------------------------------------------------------------------ yazma
    /** [image]: [EpubState.binary] içindeki resmin baytları. */
    fun write(out: OutStream, image: (String) -> ByteArray) {
        val z = ZipOut(out); z.putStored("mimetype", "application/epub+zip".encodeToByteArray()); val done = hashSetOf("mimetype")
        val opfNew = Regex("(<([A-Za-z]+:)?meta\\s[^>]*property\\s*=\\s*[\"']dcterms:modified[\"'][^>]*>)[^<]*").replace(opfText) { it.groupValues[1] + utcNow().substringBefore('.').removeSuffix("Z") + "Z" }
        for (e in file.zip.entries) { if (e.name in state.removed || !done.add(e.name)) continue; val b = state.binary[e.name]; val t = if (e.name == file.opf) opfNew.takeIf { !state.empty } else state.changes[e.name]
            if (b != null) z.putStored(e.name, image(b)) else if (t != null) z.putDeflated(e.name, t.encodeToByteArray()) else z.putRaw(e.name, e.method, e.crc, e.raw, file.zip.raw(e)) }
        for ((p, b) in state.binary) if (done.add(p)) z.putStored(p, image(b))
        z.finish()
    }
}
