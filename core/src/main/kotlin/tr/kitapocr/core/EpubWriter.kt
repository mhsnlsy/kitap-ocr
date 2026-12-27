package tr.kitapocr.core

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipOutputStream

/** EPUB 3 Fixed Layout (sayfa görüntüsü + görünmez, aranabilir/seçilebilir OCR metin katmanı). */
object EpubWriter {
    private val CSS = """
html, body { margin: 0; padding: 0; background: #ffffff; }
.page { position: relative; overflow: hidden; margin: 0; padding: 0; }
.page img { position: absolute; left: 0; top: 0; width: 100%; height: 100%; margin: 0; padding: 0; }
.ocr { position: absolute; left: 0; top: 0; width: 100%; height: 100%; margin: 0; padding: 0; }
.ocr span { position: absolute; color: transparent !important; -webkit-text-fill-color: transparent !important; opacity: 0 !important; white-space: pre; line-height: 1; margin: 0; padding: 0; overflow: visible; }
""".trimStart()

    /**
     * @param cover Kapak görüntüsü baytları (jpg/png) ya da null ise ilk sayfa görüntüsü kullanılır.
     */
    fun write(out: OutputStream, meta: BookMeta, pages: List<ExportPage>, cover: ByteArray? = null, coverExt: String = "jpg") {
        require(pages.isNotEmpty()) { "En az bir sayfa gerekli" }
        val zip = ZipOutputStream(out)
        zip.putStored("mimetype", "application/epub+zip".toByteArray())
        zip.putDeflated("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
""".toByteArray())
        zip.putDeflated("OEBPS/css/page.css", CSS.toByteArray())

        val coverBytes = cover ?: pages.first().image()
        val cExt = if (cover != null) coverExt else pages.first().imageExt
        val coverName = "images/cover.$cExt"
        zip.putStored("OEBPS/$coverName", coverBytes)

        for (p in pages) {
            val n = p.index + 1
            val imgName = "images/p%04d.%s".fmt(n, p.imageExt)
            zip.putStored("OEBPS/$imgName", p.image())
            zip.putDeflated("OEBPS/page%04d.xhtml".fmt(n), pageXhtml(meta, p, n, imgName).toByteArray(Charsets.UTF_8))
        }
        zip.putDeflated("OEBPS/nav.xhtml", nav(meta, pages).toByteArray(Charsets.UTF_8))
        zip.putDeflated("OEBPS/content.opf", opf(meta, pages, coverName, cExt).toByteArray(Charsets.UTF_8))
        zip.finish(); zip.flush()
    }

    private fun mime(ext: String) = when (ext.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }

    private fun pageXhtml(meta: BookMeta, p: ExportPage, n: Int, img: String): String {
        val w = p.widthPx; val h = p.heightPx
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="${xmlEscape(meta.language)}" xml:lang="${xmlEscape(meta.language)}">
<head>
<meta charset="utf-8"/>
<title>Sayfa $n</title>
<meta name="viewport" content="width=$w, height=$h"/>
<link rel="stylesheet" type="text/css" href="css/page.css"/>
</head>
<body style="width:${w}px;height:${h}px">
<div class="page" style="width:${w}px;height:${h}px" epub:type="bodymatter">
<img src="$img" alt="Sayfa $n" width="$w" height="$h"/>
<div class="ocr" lang="${xmlEscape(meta.language)}">
""")
        for (wb in p.words) {
            val left = (wb.x * w).toInt(); val top = (wb.y * h).toInt()
            val bw = (wb.w * w).toInt().coerceAtLeast(1); val bh = (wb.h * h).toInt().coerceAtLeast(1)
            val fs = minOf(bh.toDouble(), 2.2 * bw / wb.text.length.coerceAtLeast(1)).toInt().coerceAtLeast(4)
            sb.append("<span style=\"left:${left}px;top:${top}px;width:${bw}px;height:${bh}px;font-size:${fs}px\">")
                .append(xmlEscape(wb.text)).append("</span> \n")
        }
        sb.append("</div>\n</div>\n</body>\n</html>\n")
        return sb.toString()
    }

    private fun nav(meta: BookMeta, pages: List<ExportPage>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="${xmlEscape(meta.language)}" xml:lang="${xmlEscape(meta.language)}">
<head><meta charset="utf-8"/><title>${xmlEscape(meta.title.ifBlank { "Adsız kitap" })}</title></head>
<body>
<nav epub:type="toc" id="toc"><h1>İçindekiler</h1><ol>
<li><a href="page0001.xhtml">${xmlEscape(meta.title)}</a></li>
</ol></nav>
<nav epub:type="page-list" hidden="hidden"><ol>
""")
        for (p in pages) sb.append("<li><a href=\"page%04d.xhtml\">%d</a></li>\n".fmt(p.index + 1, p.index + 1))
        sb.append("</ol></nav>\n<nav epub:type=\"landmarks\" hidden=\"hidden\"><ol><li><a epub:type=\"bodymatter\" href=\"page0001.xhtml\">Başlangıç</a></li></ol></nav>\n</body>\n</html>\n")
        return sb.toString()
    }

    private fun opf(meta: BookMeta, pages: List<ExportPage>, coverName: String, coverExt: String): String {
        val modified = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="${xmlEscape(meta.language)}" prefix="rendition: http://www.idpf.org/vocab/rendition/#">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">${xmlEscape(meta.identifier)}</dc:identifier>
<dc:title>${xmlEscape(meta.title.ifBlank { "Adsız kitap" })}</dc:title>
<dc:language>${xmlEscape(meta.language)}</dc:language>
""")
        if (meta.author.isNotBlank()) sb.append("<dc:creator>${xmlEscape(meta.author)}</dc:creator>\n")
        if (meta.publisher.isNotBlank()) sb.append("<dc:publisher>${xmlEscape(meta.publisher)}</dc:publisher>\n")
        validDate(meta.year)?.let { sb.append("<dc:date>$it</dc:date>\n") }
        if (meta.description.isNotBlank()) sb.append("<dc:description>${xmlEscape(meta.description)}</dc:description>\n")
        sb.append("""<meta property="dcterms:modified">$modified</meta>
<meta property="rendition:layout">pre-paginated</meta>
<meta property="rendition:orientation">auto</meta>
<meta property="rendition:spread">none</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="css" href="css/page.css" media-type="text/css"/>
<item id="cover-image" href="$coverName" media-type="${mime(coverExt)}" properties="cover-image"/>
""")
        for (p in pages) {
            val n = p.index + 1
            sb.append("<item id=\"img%04d\" href=\"images/p%04d.%s\" media-type=\"%s\"/>\n".fmt(n, n, p.imageExt, mime(p.imageExt)))
            sb.append("<item id=\"page%04d\" href=\"page%04d.xhtml\" media-type=\"application/xhtml+xml\"/>\n".fmt(n, n))
        }
        sb.append("</manifest>\n<spine>\n")
        for (p in pages) sb.append("<itemref idref=\"page%04d\"/>\n".fmt(p.index + 1))
        sb.append("</spine>\n</package>\n")
        return sb.toString()
    }

    private val TEXT_CSS = """
body { margin: 0 4%; line-height: 1.45; }
p { margin: 0; text-indent: 1.4em; text-align: justify; }
h1, h2 { text-align: center; line-height: 1.25; margin: 1.6em 0 1em; }
h2 { font-size: 1.15em; }
h1 + p, h2 + p { text-indent: 0; }
.title { text-align: center; margin-top: 18%; }
.title p { text-align: center; text-indent: 0; margin: 0.5em 0; font-size: 1.15em; }
.title h1 { font-size: 1.7em; }
.colophon p { text-indent: 0; text-align: left; margin: 0 0 0.9em; font-size: 0.9em; }
.toc p { text-indent: 0; text-align: left; margin: 0.35em 0; }
.toc p.l2 { margin-left: 1.5em; }
.toc a { text-decoration: none; color: inherit; }
a.ref { text-decoration: none; }
sup { font-size: 0.7em; line-height: 0; }
.notes p { text-indent: 0; text-align: left; margin: 0 0 0.6em; font-size: 0.92em; }
""".trimStart()

    /** Yalnızca metinden oluşan, yeniden akışlı EPUB 3; bölümleri [BookCompiler] belirler. */
    fun writeText(out: OutputStream, book: CompiledBook, pagesPerFile: Int = 30) {
        val meta = book.meta; val lang = xmlEscape(meta.language); val bookTitle = xmlEscape(meta.title.ifBlank { "Adsız kitap" })
        // 1) Bölümleri dosyalara ayır (çok uzun bölüm yalnızca paragraf arasında bölünür)
        class Part(val section: Section, val blocks: List<Block>, val first: Boolean)
        fun pageOf(b: Block) = when (b) { is Block.Heading -> b.page; is Block.Lines -> b.page; is Block.Para -> b.pieces[0].page; else -> 0 }
        val parts = ArrayList<Part>()
        for (s in book.sections) {
            var cur = ArrayList<Block>(); var n = 0; var first = true
            for (b in s.blocks) {
                if (pageOf(b) > 0) { if (n >= pagesPerFile) { parts += Part(s, cur, first); first = false; cur = ArrayList(); n = 0 }; n++ }
                cur.add(b)
            }
            parts += Part(s, cur, first)
        }
        fun name(i: Int) = "s%04d.xhtml".fmt(i + 1)
        val notes = book.notes.associateBy { it.id }; val refFile = HashMap<Int, String>()
        /** Metni kaçışlar; dipnot işaretlerini kitabın sonundaki nota giden bağlantıya çevirir. */
        fun rich(t: String, file: String): String {
            val e = xmlEscape(t); if (e.none(Footnotes::isMark)) return e
            return buildString { for (c in e) if (!Footnotes.isMark(c)) append(c) else notes[Footnotes.idOf(c)]?.let { n ->
                refFile[n.id] = file; append("<a class=\"ref\" epub:type=\"noteref\" role=\"doc-noteref\" id=\"r${n.id}\" href=\"notlar.xhtml#n${n.id}\"><sup>${xmlEscape(n.label)}</sup></a>") } }
        }
        val pageFile = java.util.TreeMap<Int, String>()
        parts.forEachIndexed { i, p -> for (b in p.blocks) when (b) {
            is Block.Para -> b.pieces.forEach { if (it.page > 0) pageFile.putIfAbsent(it.page, name(i)) }
            else -> pageOf(b).let { if (it > 0) pageFile.putIfAbsent(it, name(i)) } } }

        val zip = ZipOutputStream(out)
        zip.putStored("mimetype", "application/epub+zip".toByteArray())
        zip.putDeflated("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
""".toByteArray())
        zip.putDeflated("OEBPS/text.css", TEXT_CSS.toByteArray())
        fun doc(title: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$lang" xml:lang="$lang">
<head><meta charset="utf-8"/><title>${xmlEscape(title)}</title><link rel="stylesheet" type="text/css" href="text.css"/></head>
<body>
$body</body></html>
""".toByteArray(Charsets.UTF_8)

        val nav = StringBuilder(); var hId = 0; val written = HashSet<Int>()
        fun mark(p: Int) = if (p > 0 && written.add(p)) "<span epub:type=\"pagebreak\" role=\"doc-pagebreak\" id=\"p$p\" aria-label=\"$p\"></span>" else ""
        parts.forEachIndexed { i, part ->
            val s = part.section; val b = StringBuilder(); val subs = StringBuilder()
            val cls = when (s.kind) { SectionKind.TITLE -> " class=\"title\""; SectionKind.COLOPHON -> " class=\"colophon\""; SectionKind.TOC -> " class=\"toc\""; else -> "" }
            // basılı içindekiler "toc" türünü taşımaz: o tür nav belgesine aittir
            val type = if (s.kind == SectionKind.TOC) "" else " epub:type=\"${s.epubType}\""
            b.append("<section$type$cls>\n")
            for (x in part.blocks) when (x) {
                is Block.Heading -> { val id = "h${++hId}"; b.append("<h${x.level} id=\"$id\">").append(mark(x.page)).append(rich(x.text, name(i))).append("</h${x.level}>\n")
                    if (x.level > 1) subs.append("<li><a href=\"${name(i)}#$id\">").append(xmlEscape(Footnotes.plain(x.text))).append("</a></li>\n") }
                is Block.Para -> { val t = x.pieces.joinToString(" ") { mark(it.page) + rich(it.text, name(i)) }
                    if (x.text.isBlank()) b.append("<div>$t</div>\n") else b.append("<p>$t</p>\n") }
                is Block.Lines -> if (s.kind == SectionKind.TITLE) {
                    // kitap adı: iç kapaktaki en büyük satırlar; punto farkı yoksa Künye'deki adla eşleşenler
                    val want = BookCompiler.fold(meta.title)
                    b.append("<div>").append(mark(x.page)).append("</div>\n")
                    for ((li, l) in x.lines.withIndex()) { val f = BookCompiler.fold(l); val h = if (x.big.isNotEmpty()) li in x.big else f.length >= 3 && want.isNotEmpty() && (BookCompiler.similar(f, want) || f.length >= 5 && want.contains(f))
                        b.append(if (h) "<h1>" else "<p>").append(xmlEscape(l)).append(if (h) "</h1>\n" else "</p>\n") }
                } else b.append("<p>").append(mark(x.page)).append(x.lines.joinToString("<br/>") { xmlEscape(it) }).append("</p>\n")
                is Block.TocEntry -> { b.append(if (x.level > 1) "<p class=\"l2\">" else "<p>").append(mark(x.page))
                    val label = xmlEscape(x.title) + (if (x.printed.isNotEmpty()) " \u2013 " + x.printed else ""); val f = pageFile[x.target]
                    b.append(if (f != null) "<a href=\"$f#p${x.target}\">$label</a>" else label).append("</p>\n") }
            }
            b.append("</section>\n")
            zip.putDeflated("OEBPS/" + name(i), doc(s.title, b.toString()))
            if (part.first) nav.append("<li><a href=\"${name(i)}\">").append(xmlEscape(s.title)).append("</a>").append(if (subs.isEmpty()) "" else "<ol>\n$subs</ol>").append("</li>\n")
        }
        // 2) Dipnotlar en sonda, bölüm bölüm; numaraya dokununca metindeki yerine dönülür
        if (book.notes.isNotEmpty()) {
            val b = StringBuilder("<section epub:type=\"endnotes\" role=\"doc-endnotes\" class=\"notes\">\n<h1>Dipnotlar</h1>\n")
            var owner: Section? = null
            for (n in book.notes) {
                val o = book.noteOwner[n.id]; if (o != null && o !== owner) { owner = o; b.append("<h2>").append(xmlEscape(o.title)).append("</h2>\n") }
                val back = refFile[n.id]?.let { "$it#r${n.id}" }
                b.append("<p id=\"n${n.id}\">").append(if (back != null) "<a role=\"doc-backlink\" href=\"$back\">${xmlEscape(n.label)}.</a> " else "${xmlEscape(n.label)}. ").append(xmlEscape(n.text)).append("</p>\n")
            }
            zip.putDeflated("OEBPS/notlar.xhtml", doc("Dipnotlar", b.append("</section>\n").toString()))
            nav.append("<li><a href=\"notlar.xhtml\">Dipnotlar</a></li>\n")
        }
        val pageList = pageFile.filterKeys { it in written }.entries.joinToString("") { (p, f) -> "<li><a href=\"$f#p$p\">$p</a></li>\n" }
        zip.putDeflated("OEBPS/nav.xhtml", doc(meta.title.ifBlank { "Adsız kitap" }, "<nav epub:type=\"toc\"><h1>İçindekiler</h1><ol>\n$nav</ol></nav>\n" +
            (if (pageList.isEmpty()) "" else "<nav epub:type=\"page-list\" hidden=\"hidden\"><ol>\n$pageList</ol></nav>\n")))
        val modified = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())
        val opf = StringBuilder("""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="$lang">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">${xmlEscape(meta.identifier)}</dc:identifier>
<dc:title>$bookTitle</dc:title>
<dc:language>$lang</dc:language>
""")
        if (meta.author.isNotBlank()) opf.append("<dc:creator>${xmlEscape(meta.author)}</dc:creator>\n")
        if (meta.publisher.isNotBlank()) opf.append("<dc:publisher>${xmlEscape(meta.publisher)}</dc:publisher>\n")
        validDate(meta.year)?.let { opf.append("<dc:date>$it</dc:date>\n") }
        opf.append("<meta property=\"dcterms:modified\">$modified</meta>\n</metadata>\n<manifest>\n<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n<item id=\"css\" href=\"text.css\" media-type=\"text/css\"/>\n")
        parts.indices.forEach { opf.append("<item id=\"s${it + 1}\" href=\"${name(it)}\" media-type=\"application/xhtml+xml\"/>\n") }
        if (book.notes.isNotEmpty()) opf.append("<item id=\"notlar\" href=\"notlar.xhtml\" media-type=\"application/xhtml+xml\"/>\n")
        opf.append("</manifest>\n<spine>\n"); parts.indices.forEach { opf.append("<itemref idref=\"s${it + 1}\"/>\n") }
        if (book.notes.isNotEmpty()) opf.append("<itemref idref=\"notlar\"/>\n")
        opf.append("</spine>\n</package>\n")
        zip.putDeflated("OEBPS/content.opf", opf.toString().toByteArray(Charsets.UTF_8))
        zip.finish(); zip.flush()
    }

    fun writeReflowable(out: OutputStream, meta: BookMeta, pages: List<ExportPage>) =
        writeText(out, BookCompiler.compile(meta, pages.map { SourcePage(it.words, it.text, it.widthPx, it.heightPx) }))
}
