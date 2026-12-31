package tr.kitapocr.core

/** Kaynak metindeki bir öğe: konumlar özgün dizgeye göredir, böylece dokunulmayan yerler harfi harfine kalır. */
internal class El(val name: String, val start: Int, val innerStart: Int, val parent: El?) {
    var innerEnd = -1; var end = -1; val kids = ArrayList<El>()
    val local get() = name.substringAfter(':').lowercase()
    fun all(): Sequence<El> = sequence { for (k in kids) { yield(k); yieldAll(k.all()) } }
}
internal class Tok(val kind: Int, val start: Int, val end: Int, val name: String, val self: Boolean) { companion object { const val TEXT = 0; const val OPEN = 1; const val CLOSE = 2; const val OTHER = 3 } }

/** Hoşgörülü (X)HTML/XML çözümleyici. */
internal object Markup {
    private val VOID = setOf("br", "img", "hr", "meta", "link", "input", "col", "area", "base", "wbr", "source", "track")

    fun tokens(s: String, from: Int = 0, to: Int = s.length, xml: Boolean = false): List<Tok> {
        val out = ArrayList<Tok>(); var i = from
        fun find(x: String, at: Int): Int { val k = s.indexOf(x, at); return if (k < 0 || k + x.length > to) to else k + x.length }
        while (i < to) {
            if (s[i] != '<') { var e = s.indexOf('<', i); if (e < 0 || e > to) e = to; out += Tok(Tok.TEXT, i, e, "", false); i = e; continue }
            if (s.startsWith("<!--", i)) { val e = find("-->", i + 4); out += Tok(Tok.OTHER, i, e, "", false); i = e; continue }
            if (s.startsWith("<![CDATA[", i)) { val e = find("]]>", i + 9); out += Tok(Tok.OTHER, i, e, "", false); i = e; continue }
            if (s.startsWith("<?", i)) { val e = find("?>", i + 2); out += Tok(Tok.OTHER, i, e, "", false); i = e; continue }
            if (s.startsWith("<!", i)) { var d = 0; var e = i + 2; while (e < to) { val c = s[e]; if (c == '[') d++ else if (c == ']') d-- else if (c == '>' && d <= 0) break; e++ }; e = minOf(e + 1, to); out += Tok(Tok.OTHER, i, e, "", false); i = e; continue }
            val close = i + 1 < to && s[i + 1] == '/'; var n = if (close) i + 2 else i + 1; val ns = n
            while (n < to && (s[n].isLetterOrDigit() || s[n] in ":_-.")) n++
            if (n == ns) { out += Tok(Tok.TEXT, i, i + 1, "", false); i++; continue } // tek başına "<"
            var e = n; var q = '\u0000'
            while (e < to) { val c = s[e]; if (q != '\u0000') { if (c == q) q = '\u0000' } else if (c == '"' || c == '\'') q = c else if (c == '>') break; e++ }
            e = minOf(e + 1, to); val name = s.substring(ns, n)
            out += Tok(if (close) Tok.CLOSE else Tok.OPEN, i, e, name, !close && (s[e - 2] == '/' || !xml && name.lowercase() in VOID)); i = e
        }
        return out
    }

    /** Paket ve NCX dosyaları: HTML'nin içeriksiz öğe kuralları geçmez (meta içerik taşır). */
    fun xml(s: String): El = tree(s, tokens(s, xml = true))
    fun tree(s: String, toks: List<Tok> = tokens(s)): El {
        val root = El("", 0, 0, null); root.innerEnd = s.length; root.end = s.length; var cur = root
        for (t in toks) when (t.kind) {
            Tok.OPEN -> { val e = El(t.name, t.start, t.end, cur); cur.kids += e; if (t.self) { e.innerEnd = t.end; e.end = t.end } else cur = e }
            Tok.CLOSE -> { var x: El? = cur; while (x != null && x !== root && x.name != t.name) x = x.parent
                if (x != null && x !== root) { while (cur !== x) { cur.innerEnd = t.start; cur.end = t.start; cur = cur.parent!! }; x.innerEnd = t.start; x.end = t.end; cur = x.parent!! } }
        }
        while (cur !== root) { cur.innerEnd = s.length; cur.end = s.length; cur = cur.parent!! }
        return root
    }

    private fun attrRange(tag: String, name: String): IntRange? {
        var i = 1; while (i < tag.length && !tag[i].isWhitespace() && tag[i] != '>') i++
        while (i < tag.length) {
            while (i < tag.length && (tag[i].isWhitespace() || tag[i] == '/')) i++
            val a = i; while (i < tag.length && !tag[i].isWhitespace() && tag[i] !in "=>/") i++
            if (i == a) return null; val n = tag.substring(a, i); while (i < tag.length && tag[i].isWhitespace()) i++
            if (i >= tag.length || tag[i] != '=') { if (n == name) return null; continue }
            i++; while (i < tag.length && tag[i].isWhitespace()) i++; if (i >= tag.length) return null
            val q = tag[i]; val v = if (q == '"' || q == '\'') i + 1 else i; var e = v
            while (e < tag.length && (if (v > i) tag[e] != q else !tag[e].isWhitespace() && tag[e] != '>')) e++
            if (n == name) return v until e; i = if (v > i) e + 1 else e
        }
        return null
    }
    fun attr(s: String, e: El, name: String): String? = tagAttr(s.substring(e.start, e.innerStart), name)
    fun tagAttr(tag: String, name: String): String? = attrRange(tag, name)?.let { unescape(tag.substring(it.first, it.last + 1)) }
    fun withAttr(tag: String, name: String, value: String): String { val r = attrRange(tag, name); if (r != null) return tag.replaceRange(r.first, r.last + 1, esc(value, true)); var i = 1; while (i < tag.length && !tag[i].isWhitespace() && tag[i] !in "/>") i++; return tag.substring(0, i) + " $name=\"${esc(value, true)}\"" + tag.substring(i) }
    fun withoutAttr(tag: String, name: String): String { val r = attrRange(tag, name) ?: return tag; var a = r.first; while (a > 0 && !tag[a - 1].isWhitespace()) { a--; if (tag.startsWith(name, a) && tag[a - 1].isWhitespace()) break }; while (a > 0 && tag[a - 1].isWhitespace()) a--; val e = if (r.first > 0 && tag[r.first - 1] in "\"'") r.last + 2 else r.last + 1; return tag.substring(0, a) + tag.substring(e) }

    fun esc(t: String, attr: Boolean = false) = buildString { for (c in t) when (c) { '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> if (attr) append("&quot;") else append(c); else -> append(c) } }

    private val NAMED = mapOf("amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'', "nbsp" to '\u00A0', "shy" to '\u00AD', "ndash" to '–', "mdash" to '—', "lsquo" to '‘', "rsquo" to '’', "sbquo" to '‚', "ldquo" to '“', "rdquo" to '”', "bdquo" to '„', "hellip" to '…', "laquo" to '«', "raquo" to '»', "copy" to '©', "reg" to '®', "trade" to '™', "deg" to '°', "middot" to '·', "bull" to '•', "times" to '×', "frac12" to '½', "euro" to '€', "pound" to '£', "sect" to '§', "para" to '¶', "ensp" to '\u2002', "emsp" to '\u2003', "thinsp" to '\u2009', "zwnj" to '\u200C', "zwj" to '\u200D',
        "agrave" to 'à', "aacute" to 'á', "acirc" to 'â', "atilde" to 'ã', "auml" to 'ä', "aring" to 'å', "aelig" to 'æ', "ccedil" to 'ç', "egrave" to 'è', "eacute" to 'é', "ecirc" to 'ê', "euml" to 'ë', "igrave" to 'ì', "iacute" to 'í', "icirc" to 'î', "iuml" to 'ï', "ntilde" to 'ñ', "ograve" to 'ò', "oacute" to 'ó', "ocirc" to 'ô', "otilde" to 'õ', "ouml" to 'ö', "oslash" to 'ø', "ugrave" to 'ù', "uacute" to 'ú', "ucirc" to 'û', "uuml" to 'ü', "szlig" to 'ß', "Agrave" to 'À', "Aacute" to 'Á', "Acirc" to 'Â', "Auml" to 'Ä', "AElig" to 'Æ', "Ccedil" to 'Ç', "Egrave" to 'È', "Eacute" to 'É', "Ecirc" to 'Ê', "Iacute" to 'Í', "Icirc" to 'Î', "Ntilde" to 'Ñ', "Oacute" to 'Ó', "Ocirc" to 'Ô', "Ouml" to 'Ö', "Oslash" to 'Ø', "Uacute" to 'Ú', "Ucirc" to 'Û', "Uuml" to 'Ü')
    /** [i] konumundaki "&…;": (karşılığı, sonu) ya da null. */
    fun entity(s: String, i: Int, to: Int): Pair<String, Int>? {
        val e = s.indexOf(';', i); if (e < 0 || e >= to || e - i > 12 || e == i + 1) return null; val n = s.substring(i + 1, e)
        val t = if (n[0] == '#') { val c = (if (n.length > 1 && n[1] in "xX") n.substring(2).toIntOrNull(16) else n.substring(1).toIntOrNull()) ?: return null; if (c <= 0 || c > 0x10FFFF) return null; if (c < 0x10000) c.toChar().toString() else charArrayOf((0xD7C0 + (c shr 10)).toChar(), (0xDC00 + (c and 0x3FF)).toChar()).concatToString() } else NAMED[n]?.toString() ?: return null
        return t to e + 1
    }
    fun unescape(s: String): String { if ('&' !in s) return s; val o = StringBuilder(); var i = 0; while (i < s.length) { val r = if (s[i] == '&') entity(s, i, s.length) else null; if (r != null) { o.append(r.first); i = r.second } else o.append(s[i++]) }; return o.toString() }

    /** Görünen metin ve her harfin kaynaktaki yeri. */
    class Plain(val text: String, val at: IntArray, val to: IntArray)
    private const val SUP = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private val HIDE = setOf("script", "style", "svg", "math", "head", "title", "rt", "rp")
    private fun space(c: Char) = c == ' ' || c == '\n' || c == '\t' || c == '\r'
    fun plain(s: String, from: Int, end: Int, pre: Boolean = false): Plain {
        val o = StringBuilder(); val a = IntList(); val b = IntList(); var sup = 0; var hide = 0
        fun put(c: Char, x: Int, y: Int) { o.append(c); a.add(x); b.add(y) }
        for (t in tokens(s, from, end)) { val n = t.name.substringAfter(':').lowercase()
            if (t.kind == Tok.OPEN) { if (n == "br") { if (hide == 0) { if (o.isNotEmpty() && o.last() == ' ') { o.deleteAt(o.lastIndex); a.pop(); b.pop() }; put('\n', t.start, t.end) } } else if (!t.self) { if (n == "sup") sup++; if (n in HIDE) hide++ } }
            else if (t.kind == Tok.CLOSE) { if (n == "sup" && sup > 0) sup--; if (n in HIDE && hide > 0) hide-- }
            else if (t.kind == Tok.TEXT && hide == 0) { var i = t.start
                while (i < t.end) { val c = s[i]
                    if (!pre && space(c)) { var j = i; while (j < t.end && space(s[j])) j++; if (o.isNotEmpty() && o.last() != ' ' && o.last() != '\n') put(' ', i, j); i = j; continue }
                    if (pre && c == '\r') { if (i + 1 < t.end && s[i + 1] == '\n') { put('\n', i, i + 2); i += 2 } else i++; continue }
                    val e = if (c == '&') entity(s, i, t.end) else null
                    if (e != null) { e.first.forEachIndexed { k, x -> put(x, if (k == 0) i else e.second, e.second) }; i = e.second }
                    else { put(if (sup > 0 && c in '0'..'9') SUP[c - '0'] else c, i, i + 1); i++ } } } }
        while (!pre && o.isNotEmpty() && (o.last() == ' ' || o.last() == '\n')) { o.deleteAt(o.lastIndex); a.pop(); b.pop() }
        return Plain(o.toString(), a.array(), b.array())
    }
    private class IntList { private var v = IntArray(64); private var n = 0; fun add(x: Int) { if (n == v.size) v = v.copyOf(n * 2); v[n++] = x }; fun pop() { n-- }; fun array() = v.copyOf(n) }

    class Hunk(val from: Int, val to: Int, val with: String)
    /** Sözcük düzeyinde fark: değişmeyen sözcüklerin biçimi (italik, bağlantı) korunur. */
    fun diff(old: String, new: String): List<Hunk> {
        fun split(t: String): List<String> { val o = ArrayList<String>(); var i = 0; while (i < t.length) { var j = i + 1; if (t[i].isLetterOrDigit()) while (j < t.length && t[j].isLetterOrDigit()) j++; o += t.substring(i, j); i = j }; return o }
        val a = split(old); val b = split(new); var p = 0; while (p < a.size && p < b.size && a[p] == b[p]) p++
        var q = 0; while (q < a.size - p && q < b.size - p && a[a.size - 1 - q] == b[b.size - 1 - q]) q++
        val x = a.subList(p, a.size - q); val y = b.subList(p, b.size - q); if (x.isEmpty() && y.isEmpty()) return emptyList()
        var at = a.take(p).sumOf { it.length }; if (x.size.toLong() * y.size > 4_000_000) return listOf(Hunk(at, at + x.sumOf { it.length }, y.joinToString("")))
        val w = y.size + 1; val l = IntArray((x.size + 1) * w); for (i in x.indices.reversed()) for (j in y.indices.reversed()) l[i * w + j] = if (x[i] == y[j]) l[(i + 1) * w + j + 1] + 1 else maxOf(l[(i + 1) * w + j], l[i * w + j + 1])
        val out = ArrayList<Hunk>(); var i = 0; var j = 0; var s = at; val ins = StringBuilder()
        fun flush() { if (at > s || ins.isNotEmpty()) out += Hunk(s, at, ins.toString()); ins.clear() }
        while (i < x.size || j < y.size) {
            if (i < x.size && j < y.size && x[i] == y[j]) { flush(); at += x[i].length; s = at; i++; j++ }
            else if (j >= y.size || i < x.size && l[(i + 1) * w + j] >= l[i * w + j + 1]) at += x[i++].length else ins.append(y[j++])
        }
        flush(); return out
    }

    private const val CUT = '\uE000'
    private val EMPTY = Regex("<(a|i|b|em|strong|span|sup|sub|small|u|cite|q|big|font)(\\s[^<>]*)?></\\1>")
    /** Değişiklikleri kaynağa uygular; yeni satır başlarında ([split] ise) içerik parçalara ayrılır, açık biçim etiketleri kapanıp yeniden açılır. */
    fun apply(s: String, from: Int, end: Int, p: Plain, hs: List<Hunk>, split: Boolean, pre: Boolean): List<String> {
        class E(val a: Int, val b: Int, val t: String)
        val es = ArrayList<E>(); val toks = tokens(s, from, end); val byStart = toks.associateBy { it.start }
        for (h in hs) {
            val t = buildString { for (c in h.with) if (c == '\n') append(if (split) CUT.toString() else if (pre) "\n" else "<br/>") else append(esc(c.toString())) }
            val pos = if (h.from < h.to) p.at[h.from] else if (h.from == 0) (if (p.text.isEmpty()) from else p.at[0]) else {
                val e = p.to[h.from - 1]; val nx = p.at.getOrNull(h.from); val prev = p.text[h.from - 1]
                if (nx == e || h.with.firstOrNull()?.isLetterOrDigit() == true && prev.isLetterOrDigit()) e
                else if (nx != null && h.with.lastOrNull()?.isLetterOrDigit() == true && p.text[h.from].isLetterOrDigit()) nx
                else { var x = e; while (true) { val k = byStart[x] ?: break; if (k.kind != Tok.CLOSE) break; x = k.end }; x } }
            if (t.isNotEmpty()) es += E(pos, pos, t)
            for (i in h.from until h.to) if (p.to[i] > p.at[i]) es += E(p.at[i], p.to[i], "")
        }
        val o = StringBuilder(); var c = from; for (e in es.sortedWith(compareBy({ it.a }, { it.b }))) { if (e.a > c) o.append(s, c, e.a); o.append(e.t); c = maxOf(c, e.b) }; o.append(s, c, end)
        fun clean(x: String): String { var t = x; repeat(4) { val n = EMPTY.replace(t) { m -> val a = m.groupValues[2]; if (Regex("(^|\\s)(id|name|epub:type|role)\\s*=").containsMatchIn(a)) m.value else "" }; if (n == t) return t; t = n }; return t }
        val r = o.toString(); if (CUT !in r) return listOf(clean(r))
        val parts = ArrayList<String>(); val open = ArrayList<Tok>(); val b = StringBuilder(); val rt = tokens(r)
        for (t in rt) when (t.kind) {
            Tok.TEXT -> r.substring(t.start, t.end).split(CUT).forEachIndexed { i, x -> if (i > 0) { for (k in open.reversed()) b.append("</${k.name}>"); parts += b.toString(); b.clear(); for (k in open) b.append(withoutAttr(r.substring(k.start, k.end), "id")) }; b.append(x) }
            else -> { if (t.kind == Tok.OPEN && !t.self) open += t else if (t.kind == Tok.CLOSE) { val k = open.indexOfLast { it.name == t.name }; if (k >= 0) open.removeAt(k) }; b.append(r, t.start, t.end) }
        }
        parts += b.toString(); return parts.map(::clean)
    }
}
