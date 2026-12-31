package tr.kitapocr.core

/** Derleyici girdisi: bir sayfanın OCR sonucu (elle düzeltildiyse [edited] ve düzeltilmiş [text]). */
class SourcePage(val words: List<WordBox>, val text: String, val widthPx: Int, val heightPx: Int, val edited: Boolean = false)

enum class SectionKind(val epubType: String, private val tr: String, private val en: String, private val es: String) {
    TITLE("titlepage", "İç kapak", "Title page", "Portada"), COLOPHON("copyright-page", "Künye", "Copyright", "Créditos"), TOC("toc", "İçindekiler", "Contents", "Índice"), BODY("chapter", "Metin", "Text", "Texto");
    val label: String get() = BookLang.t(tr, en, es)
}

/** Akış öğeleri. [Piece.page] > 0: o taranmış sayfa bu parçadan önce başlar. */
sealed class Block {
    class Piece(val page: Int, val text: String)
    class Heading(val text: String, val level: Int, val page: Int) : Block()
    class Para(val pieces: MutableList<Piece>) : Block() { val text get() = pieces.joinToString(" ") { it.text } }
    /** Satır düzeni korunan metin (iç kapak, künye). */
    class Lines(val lines: List<String>, val page: Int, val big: Set<Int> = emptySet()) : Block()
    class TocEntry(val title: String, val printed: String, val level: Int, val page: Int) : Block() { var target: Int = 0 }
}

class Section(val kind: SectionKind, title: String, val blocks: MutableList<Block> = ArrayList(), val epubType: String = kind.epubType) {
    /** Dipnot işaretinden arındırılmış başlık. */
    var title: String = Footnotes.plain(title).trim()
}

/** Tek OCR'ın derlenmiş hâli. EPUB bu yapıdan, PDF aynı kitabın aynı sayfalarından üretilir. */
class CompiledBook(val meta: BookMeta, val sections: List<Section>, val pageCount: Int, val notes: List<BookNote> = emptyList()) {
}

/**
 * OCR sayfalarını kitaba dönüştürür: iç kapak, yayınevi/künye, içindekiler, önsöz ve bölümler ayrılır; üst başlık ve sayfa numaraları
 * atılır; sayfa sınırını aşan paragraf ve sözcükler birleşir; dipnotlar ayrılıp metindeki numaralarına bağlanır (EPUB'da aynı sayfada pencere olarak açılır).
 */
object BookCompiler {
    // ------------------------------------------------------------------ satırlar
    internal class Line(val text: String, val block: Int, val x0: Float, val x1: Float, val y0: Float, val y1: Float, var rel: Float = 1f) {
        fun withText(t: String) = Line(t, block, x0, x1, y0, y1, rel)
    }

    /** Türkçe harf ve noktalama farklarını yok sayan karşılaştırma anahtarı ("ÖNSÖz" = "Önsöz"). */
    internal fun fold(s: String): String = buildString {
        for (c in Lexicon.lower(s)) when (c) {
            'ı' -> append('i'); 'ö' -> append('o'); 'ü', 'û' -> append('u'); 'ş' -> append('s'); 'ç' -> append('c'); 'ğ' -> append('g'); 'â' -> append('a'); 'î' -> append('i')
            'á', 'à' -> append('a'); 'é', 'è', 'ê' -> append('e'); 'í' -> append('i'); 'ó' -> append('o'); 'ú' -> append('u'); 'ñ' -> append('n')
            else -> if (c.isLetterOrDigit()) append(c) else if (isNotEmpty() && last() != ' ') append(' ')
        }
    }.trim()

    internal fun similar(a: String, b: String): Boolean {
        val x = a.replace(" ", ""); val y = b.replace(" ", ""); val n = maxOf(x.length, y.length)
        if (n < 3 || kotlin.math.abs(x.length - y.length) > 2 + n / 10) return false
        return x == y || n >= 5 && TextMetrics.levenshtein(x.toList(), y.toList()) <= n / 8 + (if (n < 8) 1 else 0)
    }

    private fun lines(p: SourcePage): List<Line> {
        if (p.edited || p.words.isEmpty()) {
            var b = 0
            return p.text.trim().lines().mapNotNull { l -> if (l.isBlank()) { b++; null } else Line(Footnotes.plain(l.trim()), b, 0f, 0f, .5f, .5f) }
        }
        val out = ArrayList<Line>(); var cur = ArrayList<WordBox>()
        fun flush() { if (cur.isNotEmpty()) out += toLine(cur); cur = ArrayList() }
        for (w in p.words) { if (cur.isNotEmpty() && (cur.last().block != w.block || cur.last().line != w.line)) flush(); cur.add(w) }
        flush()
        val h = out.map { it.y1 - it.y0 }.sorted(); val med = h[h.size / 2].coerceAtLeast(1e-4f)
        for (l in out) l.rel = (l.y1 - l.y0) / med
        return out
    }
    private fun toLine(ws: List<WordBox>): Line {
        // eğik satırda kutu yüksekliği şişmesin: sözcük yüksekliklerinin üst değeri
        val top = ws.minOf { it.y }; val hh = ws.maxOf { it.h }
        return Line(Footnotes.plain(ws.joinToString(" ") { it.text }), ws[0].block, ws.minOf { it.x }, ws.maxOf { it.x + it.w }, top, top + hh)
    }

    // ------------------------------------------------------------------ içindekiler
    private val entryEnd = Regex("^(.*?)(?:[.\\u2026\\u00B7\\u2022_]{2,}\\s*|\\s+)([0-9]{1,4}|[ivxl]{1,7})[.,]?$")
    private val leader = Regex("[.\\u2026\\u00B7\\u2022_\\-\\u2013\\u2014,:;'\u2019~*]+")
    private fun isLeader(t: String) = leader.matches(t) || t.length >= 5 && t.count { it in "eco.…·-_s," } >= t.length * 0.85 && t.toSet().size <= 3

    /** Sayfayı görsel satırlara dizer: başlık solda, sayfa numarası sağda ayrı sütun/blok okunmuş olsa da aynı satıra gelir. */
    internal fun visualRows(p: SourcePage): List<Pair<Float, String>> {
        if (p.edited || p.words.isEmpty()) return p.text.lines().filter { it.isNotBlank() }.map { l -> (l.length - l.trimStart().length) / 60f to l.trim() }
        val units = p.words.groupBy { it.block to it.line }.values.map { it.sortedBy { w -> w.x } }
        val pw = p.widthPx.toFloat(); val ph = p.heightPx.toFloat()
        // sayfa eğimi: uzun satırların ilk ve son sözcüğünden
        val slopes = units.filter { it.size >= 3 && (it.last().x - it.first().x) > .3f }
            .map { ((it.last().y + it.last().h / 2) - (it.first().y + it.first().h / 2)) * ph / ((it.last().x - it.first().x) * pw) }.sorted()
        val slope = if (slopes.size < 2) 0f else slopes[slopes.size / 2]
        val items = units.map { u ->
            val cy = u.map { (it.y + it.h / 2) * ph - slope * (it.x + it.w / 2) * pw }.average().toFloat(); val h = u.map { it.h }.sorted()[u.size / 2] * ph
            OrderItem(u.first().x * pw, cy - h / 2, u.maxOf { it.x + it.w } * pw, cy + h / 2, u)
        }
        return ReadingOrder.rows(items).map { r ->
            @Suppress("UNCHECKED_CAST") val ws = r.sortedBy { it.x0 }.flatMap { it.payload as List<WordBox> }
            // noktalı kılavuz çizgisi "ALLA ELLEN" gibi okunabilir: uçtakiler dışında çok düşük güvenli parçaları at
            val keep = ws.filterIndexed { i, w -> i == 0 || i == ws.lastIndex || w.conf >= .3f }
            ws.first().x to keep.joinToString(" ") { it.text }
        }
    }

    private class Toc(val heading: String?, val entries: List<Block.TocEntry>, val ratio: Float)

    private fun parseToc(p: SourcePage, page: Int): Toc {
        val rows = visualRows(p).map { (x, t) -> x to t.replace(Regex("(?<= )[.\u2026\u00B7\u2022_,]+(?=[0-9]{1,4}$)"), "").split(' ').filterNot { isLeader(it) }.joinToString(" ") }.filter { it.second.any(Char::isLetterOrDigit) }
            .filterNot { (_, t) -> t.matches(Regex("[0-9ivxl]{1,4}")) } // sayfanın kendi numarası
        var heading: String? = null; val entries = ArrayList<Block.TocEntry>(); var pending: Pair<Float, String>? = null; var numbered = 0
        val left = rows.minOfOrNull { it.first } ?: 0f
        fun add(x: Float, t: String, n: String) { entries += Block.TocEntry(t.trim().trimEnd('.', '…', '·', ' ', ','), n, if (x - left > .02f) 2 else 1, page) }
        fun drop() { pending?.let { add(it.first, it.second, "") }; pending = null }
        for ((i, r) in rows.withIndex()) {
            val (x, t) = r; val f = fold(t)
            if (i <= 1 && heading == null && isTocTitle(f)) { heading = t; continue }
            val m = entryEnd.find(t)
            if (m != null && m.groupValues[1].any(Char::isLetter)) {
                numbered++
                val pr = pending; pending = null
                add(pr?.first ?: x, if (pr != null) Dehyphenate.apply(pr.second + "\n" + m.groupValues[1]).replace('\n', ' ') else m.groupValues[1], m.groupValues[2])
            } else { drop(); if (chapter.matches(f) || t.length < 45) add(x, t, "") else pending = x to t }
        }
        drop()
        return Toc(heading, entries, if (rows.isEmpty()) 0f else numbered.toFloat() / rows.size)
    }
    private fun isTocTitle(f: String) = similar(f, "icindekiler") || f == "icerik" || f == "contents" || f == "table of contents" || BookLang.es && (similar(f, "indice") || f == "indice general" || similar(f, "contenido") || f == "sumario" || f == "tabla de contenidos" || f == "tabla de contenido")

    // ------------------------------------------------------------------ sınıflandırma
    private val namedEn = mapOf("preface" to "preface", "foreword" to "foreword", "acknowledgments" to "acknowledgments", "acknowledgements" to "acknowledgments", "introduction" to "introduction",
        "prologue" to "prologue", "epilogue" to "epilogue", "abbreviations" to "chapter", "list of abbreviations" to "chapter", "list of illustrations" to "chapter", "bibliography" to "bibliography", "references" to "bibliography", "works cited" to "bibliography",
        "further reading" to "bibliography", "index" to "index", "conclusion" to "conclusion", "conclusions" to "conclusion", "afterword" to "afterword", "appendix" to "appendix", "appendices" to "appendix",
        "notes" to "endnotes", "endnotes" to "endnotes", "chronology" to "appendix", "glossary" to "glossary", "about the author" to "chapter")
    private val namedTr = mapOf("onsoz" to "preface", "on soz" to "preface", "sunus" to "foreword", "takdim" to "foreword", "tesekkur" to "acknowledgments", "giris" to "introduction",
        "baslarken" to "introduction", "kisaltmalar" to "chapter", "kaynakca" to "bibliography", "kaynaklar" to "bibliography", "bibliyografya" to "bibliography", "dizin" to "index",
        "indeks" to "index", "sonuc" to "conclusion", "sonsoz" to "afterword", "ekler" to "appendix", "notlar" to "endnotes", "kronoloji" to "appendix", "sozluk" to "glossary")
    // İspanyolca kitapta "Índice" içindekiler demektir; dizin "Índice onomástico/analítico" diye geçer
    private val namedEs = mapOf("prefacio" to "preface", "prologo" to "preface", "presentacion" to "foreword", "agradecimientos" to "acknowledgments", "introduccion" to "introduction", "nota preliminar" to "preface", "nota del autor" to "preface",
        "abreviaturas" to "chapter", "siglas" to "chapter", "lista de abreviaturas" to "chapter", "bibliografia" to "bibliography", "referencias" to "bibliography", "referencias bibliograficas" to "bibliography", "fuentes" to "bibliography",
        "indice onomastico" to "index", "indice analitico" to "index", "indice alfabetico" to "index", "indice de nombres" to "index", "conclusion" to "conclusion", "conclusiones" to "conclusion", "epilogo" to "epilogue", "apendice" to "appendix", "apendices" to "appendix",
        "anexo" to "appendix", "anexos" to "appendix", "notas" to "endnotes", "cronologia" to "appendix", "glosario" to "glossary", "sobre el autor" to "chapter", "sobre la autora" to "chapter")
    private val labelsEs = mapOf("prologo" to "Prólogo", "presentacion" to "Presentación", "introduccion" to "Introducción", "bibliografia" to "Bibliografía", "referencias bibliograficas" to "Referencias bibliográficas", "indice onomastico" to "Índice onomástico", "indice analitico" to "Índice analítico",
        "indice alfabetico" to "Índice alfabético", "indice de nombres" to "Índice de nombres", "conclusion" to "Conclusión", "epilogo" to "Epílogo", "apendice" to "Apéndice", "apendices" to "Apéndices", "cronologia" to "Cronología")
    private val named get() = if (BookLang.en) namedEn else if (BookLang.es) namedEs else namedTr
    private const val EN_NUM = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty(?: \\w+)?|thirty(?: \\w+)?"
    // "part I played" gibi cümle başı bölüm sayılmaz: tek "i" ancak satır sonunda numaradır
    private val chapterEn = Regex("^(?:chapter|part|book|section) (?:(?:$EN_NUM|[0-9]{1,2}|[ivxl]{2,6}|v|x)(?: .*)?|i)$")
    private const val ES_NUM = "uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce|trece|catorce|quince|dieciseis|diecisiete|dieciocho|diecinueve|veinte|veinti\\w+|treinta(?: y \\w+)?"
    private const val ES_ORD = "primer|primero|primera|segundo|segunda|tercer|tercero|tercera|cuarto|cuarta|quinto|quinta|sexto|sexta|septimo|septima|octavo|octava|noveno|novena|decimo|decima|ultimo|ultima"
    // "parte de los hombres" cümle başıdır: ardından sayı gelmeyen "parte" bölüm sayılmaz
    private val chapterEs = Regex("^(?:(?:capitulo|parte|libro|seccion) (?:$ES_NUM|$ES_ORD|[0-9]{1,2}|[ivxl]{1,6})(?: .*)?|(?:$ES_ORD) (?:capitulo|parte|libro|seccion))$")
    private val chapter get() = if (BookLang.en) chapterEn else if (BookLang.es) chapterEs else chapterTr
    private val chapterTr = Regex("^(?:(?:birinci|ikinci|ucuncu|dorduncu|besinci|altinci|yedinci|sekizinci|dokuzuncu|on(?: \\w+)?|onuncu|son|[0-9]{1,2}|[ivxl]{1,6}) (?:bolum|kisim|kitap)|(?:bolum|kisim) (?:[0-9]{1,2}|[ivxl]{1,6}))(?: .*)?$")

    private val ES_OF = setOf("prologo", "prefacio", "nota")
    private fun namedType(f: String): String? {
        if (f.split(' ').size > 5) return null
        named.entries.firstOrNull { (k, _) -> similar(f, k) }?.let { return it.value }
        val bare = f.replace(Regex("^[0-9ivxl]{1,4} "), "")
        return named.entries.firstOrNull { (k, _) -> similar(bare, k) || bare.startsWith("$k ve ") || BookLang.en && (bare.startsWith("$k and ") || k == "preface" && bare.startsWith("preface to ")) || BookLang.es && (bare.startsWith("$k y ") || k in ES_OF && bare.startsWith("$k a la ") || k in ES_OF && bare.startsWith("$k del ") || k in ES_OF && bare.startsWith("$k de ")) || bare.endsWith(" ${k}u") && k == "onsoz" || bare.endsWith(" $k") && k == "onsoz" }?.value
    }

    private val colophonSigns = listOf("isbn", "sertifika", "yayin no", "baski", "basim", "yayin yonetmeni", "editor", "kapak tasarim", "matbaa", "tum haklari", "yayin haklari", "telif", "copyright",
        "www", "faks", "e posta", "redaksiyon", "duzelti", "dizgi", "cilt", "ozgun adi", "ceviren", "yayinlari", "yayinevi", "grafik uygulama", "sayfa duzeni", "genel yayin")
    private val colophonEn = listOf("isbn", "all rights reserved", "first published", "published by", "printed in", "printed and bound", "library of congress", "british library", "cataloguing", "cataloging", "copyright", "edition", "no part of this",
        "reproduced", "permission", "typeset", "cover design", "cover image", "www", "publisher", "university press", "reprinted", "paperback", "hardback", "translated by")
    private val colophonEs = listOf("isbn", "todos los derechos reservados", "reservados todos los derechos", "derechos reservados", "primera edicion", "segunda edicion", "edicion", "editorial", "ediciones", "deposito legal", "impreso en", "impresion", "imprenta", "copyright", "titulo original",
        "traduccion", "traducido por", "diseno de cubierta", "diseno de portada", "ilustracion de cubierta", "maquetacion", "prohibida", "reproduccion", "autorizacion", "www", "derechos de autor", "printed in", "queda rigurosamente", "correccion")
    private val labels = mapOf("onsoz" to "Önsöz", "sunus" to "Sunuş", "takdim" to "Takdim", "tesekkur" to "Teşekkür", "giris" to "Giriş", "baslarken" to "Başlarken", "kisaltmalar" to "Kısaltmalar",
        "kaynakca" to "Kaynakça", "kaynaklar" to "Kaynaklar", "bibliyografya" to "Bibliyografya", "dizin" to "Dizin", "indeks" to "İndeks", "sonuc" to "Sonuç", "sonsoz" to "Sonsöz", "ekler" to "Ekler", "notlar" to "Notlar", "kronoloji" to "Kronoloji", "sozluk" to "Sözlük")
    /** Tek sözcüklük bilinen başlıklar düzgün yazımıyla verilir ("ÖnsÖz" → "Önsöz"). */
    private fun label(raw: String): String { val f = fold(raw); if (BookLang.en) return namedEn.keys.firstOrNull { similar(f, it) }?.replaceFirstChar { it.uppercase() } ?: raw.trim(); if (BookLang.es) return namedEs.keys.firstOrNull { similar(f, it) }?.let { k -> labelsEs[k] ?: k.replaceFirstChar { it.uppercase() } } ?: raw.trim(); return labels.entries.firstOrNull { similar(f, it.key) }?.value ?: raw.trim() }

    private fun colophonScore(t: String): Int { val f = " " + fold(t) + " "; return (if (BookLang.en) colophonEn else if (BookLang.es) colophonEs else colophonSigns).count { " $it" in f } + (if ('©' in t) 2 else 0) + (if (Isbn.normalize(t) != null) 2 else 0) }

    // ------------------------------------------------------------------ derleme
    /** Bölüm adları ve kurallar kitabın diline ([BookMeta.language]) göre seçilir. */
    fun compile(meta: BookMeta, pages: List<SourcePage>): CompiledBook = BookLang.with(meta.language) { build(meta, pages) }

    private fun build(meta: BookMeta, pages: List<SourcePage>): CompiledBook {
        val raw = pages.map { lines(it) }
        val kinds = arrayOfNulls<SectionKind>(pages.size); val tocs = arrayOfNulls<Toc>(pages.size)
        val frontEnd = maxOf(16, pages.size / 8)
        var bodySeen = false
        for (i in pages.indices) {
            val ls = raw[i]; val words = ls.sumOf { it.text.split(' ').size }
            if (words == 0 || ls.none { l -> l.text.any(Char::isLetter) }) continue
            val f0 = fold(ls[0].text)
            val heads = ls.take(2).any { namedType(fold(it.text)) != null || chapter.matches(fold(it.text)) }
            val toc = if (i < frontEnd || i >= pages.size - 6) parseToc(pages[i], i + 1) else null
            kinds[i] = when {
                toc != null && (toc.heading != null && toc.entries.isNotEmpty() || isTocTitle(f0)) -> SectionKind.TOC
                toc != null && i > 0 && kinds[i - 1] == SectionKind.TOC && toc.ratio >= .4f && toc.entries.size >= 2 -> SectionKind.TOC
                toc != null && !bodySeen && toc.ratio >= .65f && toc.entries.size >= 6 -> SectionKind.TOC
                (i < frontEnd || i >= pages.size - 3) && !heads && colophonScore(pages[i].text) >= 4 -> SectionKind.COLOPHON
                i < 8 && !bodySeen && !heads && words <= 45 && kinds.none { it == SectionKind.TOC } && ls.none { l -> // cümle akışı varsa iç kapak değil, kısa bir metin sayfasıdır
                    val w = l.text.split(' ').size; w > 1 && l.text.first().isLowerCase() || w > 2 && l.text.last() in ".,;" || l.text.last() == '-' } -> SectionKind.TITLE
                else -> SectionKind.BODY.also { bodySeen = true }
            }
            if (kinds[i] == SectionKind.TOC) tocs[i] = toc
        }
        val entries = tocs.filterNotNull().flatMap { it.entries }
        val titles = entries.map { fold(it.title) }.filter { it.length >= 3 }.toSet()

        val sections = ArrayList<Section>()
        val body = stripHeaders(raw, kinds, titles)
        val used = HashSet<String>()
        // kısa satırlı sayfalarda (liste, kısaltmalar) satır sonunu tanımak için kitabın olağan satır genişliği
        val bookWidth = body.indices.filter { kinds[it] == SectionKind.BODY && body[it].size >= 5 }.map { i -> body[i].maxOf { it.x1 } - body[i].minOf { it.x0 } }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        val foot = Footnotes()
        fun sec(kind: SectionKind, title: String, type: String = kind.epubType) = Section(kind, title, epubType = type).also { sections += it }

        for (i in pages.indices) {
            val n = i + 1
            when (kinds[i]) {
                null -> continue
                SectionKind.TITLE -> {
                    val t = fold(pages[i].text)
                    // yarım kapak (yalnızca kitap adı), ardından gelen iç kapakta zaten varsa yinelenmez
                    val next = (i + 1..minOf(i + 3, pages.lastIndex)).firstOrNull { kinds[it] == SectionKind.TITLE }
                    if (next != null && t.length >= 4 && fold(pages[next].text).contains(t)) continue
                    val tl = raw[i].filterNot { it.text.matches(Regex("[0-9]{1,4}")) }
                    sec(SectionKind.TITLE, SectionKind.TITLE.label).blocks += Block.Lines(tl.map { it.text }, n, bigLines(tl))
                }
                SectionKind.COLOPHON -> {
                    val s = sections.lastOrNull()?.takeIf { it.kind == SectionKind.COLOPHON } ?: sec(SectionKind.COLOPHON, SectionKind.COLOPHON.label)
                    raw[i].groupBy { it.block }.values.forEachIndexed { k, g -> s.blocks += Block.Lines(Dehyphenate.apply(g.joinToString("\n") { it.text }).lines(), if (k == 0) n else 0) }
                }
                SectionKind.TOC -> {
                    val s = sections.lastOrNull()?.takeIf { it.kind == SectionKind.TOC } ?: sec(SectionKind.TOC, SectionKind.TOC.label).also { it.blocks += Block.Heading(SectionKind.TOC.label, 1, n) }
                    s.blocks += tocs[i]!!.entries
                }
                SectionKind.BODY -> {
                    // yeni bölüm bu sayfada başlıyorsa dipnotlar ona aittir
                    val starts = headingAt(body[i], titles, used, pages[i].edited) != null || sections.lastOrNull()?.kind != SectionKind.BODY
                    val ls = foot.extract(body[i], if (starts) sections.size else sections.size - 1, n)
                    var k = headingAt(ls, titles, used, pages[i].edited)
                    if (k != null) {
                        used += fold(k.first); sec(SectionKind.BODY, k.first, k.third).blocks += Block.Heading(k.first, 1, n)
                    } else { if (sections.lastOrNull()?.kind != SectionKind.BODY) sec(SectionKind.BODY, SectionKind.BODY.label); k = Triple("", 0, "") }
                    addBody(sections.last(), ls.drop(k.second), if (k.second > 0) 0 else n, titles, used, bookWidth)
                }
            }
        }
        // ilk gövde bölümünün başlığı yoksa kitabın adını taşısın
        sections.filter { it.kind == SectionKind.BODY && it.title == SectionKind.BODY.label }.forEach { it.title = meta.title.ifBlank { SectionKind.BODY.label } }
        val notes = foot.finish()
        if (sections.none { it.kind == SectionKind.TITLE }) titleFromMeta(meta)?.let { sections.add(0, it) }
        linkToc(entries, sections, pages.size)
        return CompiledBook(named(meta, sections), sections, pages.size, notes)
    }

    /** Kitaba ad verilmemişse iç kapaktaki büyük satırlardan alınır. */
    internal fun named(meta: BookMeta, sections: List<Section>): BookMeta {
        val guess = sections.filter { it.kind == SectionKind.TITLE }.flatMap { it.blocks }.filterIsInstance<Block.Lines>().filter { it.big.isNotEmpty() }
            .maxByOrNull { it.lines.size }?.let { b -> b.big.sorted().joinToString(" ") { b.lines[it] } }
        return if (unnamed(meta.title) && !guess.isNullOrBlank()) meta.copy(title = guess) else meta
    }

    private fun unnamed(t: String) = t.isBlank() || t in setOf("Adsız kitap", "Yeni kitap", "Untitled book", "New book", "Libro sin título", "Libro nuevo")

    /** Taramada iç kapak yoksa Künye'deki bilgilerden üretilir; kitap her zaman iç kapakla başlar. */
    private fun titleFromMeta(m: BookMeta): Section? {
        val t = m.title.takeIf { !unnamed(it) } ?: return null
        val ls = listOf(m.author, t, listOf(m.publisher, m.year).filter { it.isNotBlank() }.joinToString(", ")).filter { it.isNotBlank() }
        return Section(SectionKind.TITLE, SectionKind.TITLE.label).also { it.blocks += Block.Lines(ls, 0, setOf(ls.indexOf(t))) }
    }

    /** İç kapakta kitap adı: en büyük puntolu satırlar. */
    private fun bigLines(ls: List<Line>): Set<Int> {
        val max = ls.maxOfOrNull { it.y1 - it.y0 } ?: return emptySet(); val min = ls.minOf { it.y1 - it.y0 }
        if (max < min * 1.3f) return emptySet()
        return ls.indices.filter { ls[it].y1 - ls[it].y0 >= max * .8f && ls[it].text.any(Char::isLetter) }.toSet()
    }

    private val outerNumber = Regex("^(?:([0-9]{1,4})\\b\\W*(.*\\p{L}.*)|(.*\\p{L}.*?)\\W*\\b([0-9]{1,4}))$")

    /** Üst başlık ("12 • Önsöz", yinelenen kitap/bölüm adı) ve tek başına sayfa numarası satırlarını gövdeden çıkarır. */
    private fun stripHeaders(raw: List<List<Line>>, kinds: Array<SectionKind?>, titles: Set<String>): List<List<Line>> {
        fun bare(t: String) = outerNumber.find(t.trim())?.let { m -> fold(m.groupValues[2].ifEmpty { m.groupValues[3] }) }
        fun short(l: Line) = l.text.split(' ').size <= 9
        val firsts = raw.indices.map { i -> if (kinds[i] == SectionKind.BODY) raw[i].firstOrNull()?.takeIf { short(it) }?.let { bare(it.text) ?: fold(it.text) } else null }
        val count = firsts.filterNotNull().groupingBy { it }.eachCount(); val seen = HashSet<String>()
        return raw.mapIndexed { i, ls ->
            if (kinds[i] != SectionKind.BODY || ls.isEmpty()) return@mapIndexed ls
            var out = ls; val k = firsts[i]
            if (k != null && k.length >= 3) {
                val b = bare(ls[0].text); val known = titles.any { similar(it, k) || k.length >= 6 && it.endsWith(" $k") } || namedType(k) != null || k in seen
                // Gövdeyle aynı blokta süren satır ("1919 Mayıs…") üst başlık değildir
                val alone = ls.size > 1 && (ls[1].block != ls[0].block || ls[1].y0 - ls[0].y1 > (ls[0].y1 - ls[0].y0) * 1.1f)
                val margin = alone && ls[0].y1 < .12f
                if (b != null && (known || margin || count.getValue(k) >= 2) || b == null && k in seen && (count.getValue(k) >= 3 || alone && known)) out = out.drop(1)
                seen += k
            }
            while (out.size > 1 && out.last().text.trim().matches(Regex("[-–— ]*[0-9]{1,4}[-–— ]*")) && out.last().block != out[out.size - 2].block) out = out.dropLast(1)
            out
        }
    }

    /** Sayfa başındaki bölüm başlığı: (başlık, kaç satır kapladığı, epub türü) ya da null. */
    private fun headingAt(ls: List<Line>, titles: Set<String>, used: Set<String>, edited: Boolean): Triple<String, Int, String>? {
        if (ls.isEmpty()) return null
        val f = fold(ls[0].text)
        fun shortHead(l: Line) = l.text.split(' ').size <= 12 && l.text.last() !in ".,;:-"
        if (chapter.matches(f) && ls[0].text.split(' ').size <= 14) {
            // "BİRİNCİ BÖLÜM" + altındaki bölüm adı (bir iki satır)
            var n = 1; val sub = ArrayList<String>()
            while (n < ls.size && n <= 3 && shortHead(ls[n]) && ls[n].block != ls.getOrNull(n + 1)?.block.let { b -> if (n + 1 < ls.size && ls[n + 1].text.split(' ').size > 12) b else -99 } &&
                (edited || ls[n].rel >= 1.1f || titles.any { t -> similar(t, fold(ls[n].text)) || t.endsWith(fold(ls[n].text)) } || ls[n].block != ls[0].block && blockSize(ls, n) <= 2)) { sub += ls[n].text; n++ }
            return Triple(listOf(ls[0].text, sub.joinToString(" ")).filter { it.isNotBlank() }.joinToString(": "), n, "chapter")
        }
        val single = ls.size == 1 || ls[1].block != ls[0].block || ls[0].rel >= 1.25f || (ls[0].x1 - ls[0].x0) < .5f * (ls.maxOf { it.x1 } - ls.minOf { it.x0 })
        namedType(f)?.let { if (single) return Triple(label(ls[0].text), 1, it) }
        // içindekilerde adı geçen başlık; iki üç satıra bölünmüş olabilir
        for (n in minOf(3, ls.size) downTo 1) {
            val t = fold(ls.take(n).joinToString(" ") { it.text })
            if (t !in used && titles.any { similar(it, t) }) return Triple(ls.take(n).joinToString(" ") { it.text }, n, "chapter")
        }
        // içindekiler yoksa: sayfanın en üstünde gövdeden belirgin büyük kısa satır
        if (!edited && titles.isEmpty() && ls.size > 4 && ls[0].rel >= 1.45f && shortHead(ls[0]) && ls[0].text.count(Char::isLetter) >= 3) {
            val n = if (ls[1].rel >= 1.45f && shortHead(ls[1])) 2 else 1
            return Triple(ls.take(n).joinToString(" ") { it.text }, n, "chapter")
        }
        return null
    }
    private fun blockSize(ls: List<Line>, i: Int) = ls.count { it.block == ls[i].block }

    private const val ENDS = ".!?…:»”\")"

    private fun addBody(s: Section, ls: List<Line>, firstPage: Int, titles: Set<String>, used: MutableSet<String>, bookWidth: Float) {
        val groups = ArrayList<MutableList<Line>>()
        val left = ls.minOfOrNull { it.x0 } ?: 0f; val right = ls.maxOfOrNull { it.x1 } ?: 0f; val width = maxOf(right - left, bookWidth)
        /** Motor aynı bloğa koysa da yeni paragraf: önceki satır kısa bitmiş (liste, paragraf sonu) ya da bu satır içeriden başlıyor. */
        // Kıvrık ya da eğik sayfada kenarlar yukarıdan aşağıya kayar: kenar, çevredeki satırlardan ölçülür
        val at = HashMap<Line, Int>().also { m -> ls.forEachIndexed { i, l -> m[l] = i } }
        fun near(l: Line) = at.getValue(l).let { ls.subList(maxOf(0, it - 5), minOf(ls.size, it + 6)) }
        fun leftAt(l: Line) = near(l).minOf { it.x0 }.coerceAtMost(left + .07f)
        fun rightAt(l: Line) = near(l).maxOf { it.x1 }.coerceAtLeast(right - .07f)
        val steps = ls.zipWithNext { a, b -> b.y0 - a.y0 }.filter { it > .004f }.sorted(); val pitch = if (steps.isEmpty()) 0f else steps[steps.size / 2]
        /** Motor aynı paragrafı satır satır bloklara bölmüş: önceki satır sağ kenara kadar dolu, bu satır sol kenardan başlıyor ve aralık olağan. */
        fun continues(p: Line, l: Line) = width >= .3f && pitch > 0f && l.y0 - p.y0 in pitch * .5f..pitch * 1.4f && p.x1 >= maxOf(rightAt(p), leftAt(p) + .93f * width) - .035f && l.x0 <= leftAt(l) + .015f && p.x0 <= leftAt(p) + .15f * width
        /** Ortalanmış, tek satırlık ara başlık ("Braised Chicken"). */
        fun centred(l: Line): Boolean {
            if (width < .3f || l.x1 <= l.x0) return false
            val a = l.x0 - leftAt(l); val b = rightAt(l) - l.x1; val t = Footnotes.plain(l.text).trim()
            return a > .12f * width && b > .12f * width && kotlin.math.abs(a - b) < .1f * width && t.first().isUpperCase() && t.last().let { it.isLetter() || it == ')' } && t.count { it.isLetter() } >= 3 &&
                t.split(' ').size <= 8 && !Regex("^(sekil|harita|resim|tablo|fotograf|figure|fig|map|table|plate|illustration|figura|mapa|tabla|cuadro|grafico|lamina|imagen|foto|fotografia|ilustracion)( .*)?$").matches(fold(t))
        }
        fun breaks(p: Line, l: Line): Boolean {
            if (width < .3f) return false
            val c = l.text.first { !it.isWhitespace() }; val fresh = c.isUpperCase() || c.isDigit() || c in "“\"«—–-•*"
            val shortEnd = p.x1 < leftAt(p) + .9f * width; val indent = l.x0 - leftAt(l)
            return fresh && (shortEnd || indent in .022f..(.15f) && Footnotes.plain(p.text).last() in ENDS && l.x0 - p.x0 > .015f)
        }
        for (l in ls) if (groups.isNotEmpty() && groups.last().last().let { (it.block == l.block || continues(it, l)) && !centred(it) && !centred(l) && !breaks(it, l) }) groups.last().add(l) else groups.add(mutableListOf(l))
        var page = firstPage
        if (groups.isEmpty()) { if (page > 0) s.blocks += Block.Para(mutableListOf(Block.Piece(page, ""))); return }
        for ((gi, g) in groups.withIndex()) {
            val f = fold(g.joinToString(" ") { it.text })
            if (g.size <= 2 && f.length >= 3 && f !in used && titles.any { similar(it, f) }) {
                used += f; s.blocks += Block.Heading(g.joinToString(" ") { it.text }, 2, page); page = 0; continue
            }
            if (g.size == 1 && centred(g[0]) && gi < groups.lastIndex && !centred(groups[gi + 1][0]) && (gi == 0 || !centred(groups[gi - 1].last())) && groups[gi + 1].joinToString(" ") { it.text }.length > 40) {
                s.blocks += Block.Heading(g[0].text, 2, page); page = 0; continue
            }
            val txt = Dehyphenate.apply(g.joinToString("\n") { it.text }).replace(Regex("\\s*\n\\s*"), " ").trim()
            val prev = s.blocks.lastOrNull() as? Block.Para; val pt = prev?.pieces?.lastOrNull()?.text.orEmpty()
            val joined = if (pt.isEmpty()) null else Dehyphenate.joinAcrossPages(listOf(pt, txt)).takeIf { it[0] != pt }
            when {
                // sözcük sayfa/paragraf sınırında bölünmüş
                joined != null && prev != null -> {
                    prev.pieces[prev.pieces.lastIndex] = Block.Piece(prev.pieces.last().page, joined[0])
                    if (joined[1].isNotEmpty() || page > 0) prev.pieces += Block.Piece(page, joined[1])
                }
                pt.isNotEmpty() && prev != null && Footnotes.plain(pt).trim().let { it.isNotEmpty() && it.last() !in ENDS } && txt.first().isLowerCase() -> prev.pieces += Block.Piece(page, txt)
                else -> s.blocks += Block.Para(mutableListOf(Block.Piece(page, txt)))
            }
            page = 0
        }
    }

    /** İçindekiler satırlarını bölümlere bağlar; adı bulunamayanlar basılı sayfa numarası kaymasından hesaplanır. */
    private fun linkToc(entries: List<Block.TocEntry>, sections: List<Section>, pages: Int) {
        val heads = ArrayList<Pair<String, Int>>()
        for (s in sections) { var pg = 0
            for (b in s.blocks) { when (b) { is Block.Heading -> { if (b.page > 0) pg = b.page; if (s.kind == SectionKind.BODY) heads += fold(b.text) to pg }
                is Block.Para -> b.pieces.forEach { if (it.page > 0) pg = it.page }; else -> Unit } } }
        for (e in entries) { val t = fold(e.title); e.target = heads.firstOrNull { (h, _) -> similar(h, t) || t.length >= 6 && (h.endsWith(" $t") || t.endsWith(" $h") && h.length >= 6) }?.second ?: 0 }
        val shifts = entries.mapNotNull { e -> e.printed.toIntOrNull()?.takeIf { e.target > 0 }?.let { e.target - it } }.sorted()
        if (shifts.isEmpty()) return
        val shift = shifts[shifts.size / 2]
        for (e in entries) if (e.target == 0) e.printed.toIntOrNull()?.let { val t = it + shift; if (t in 1..pages) e.target = t }
    }
}
