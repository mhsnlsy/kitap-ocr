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
<head><meta charset="utf-8"/><title>${xmlEscape(meta.title)}</title></head>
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
        if (meta.year.isNotBlank()) sb.append("<dc:date>${xmlEscape(meta.year)}</dc:date>\n")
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

    /** Sabit düzeni desteklemeyen okuyucular için yalnızca metinden oluşan yeniden akışlı (reflowable) EPUB 3. */
    fun writeReflowable(out: OutputStream, meta: BookMeta, pages: List<ExportPage>) {
        val zip = ZipOutputStream(out)
        zip.putStored("mimetype", "application/epub+zip".toByteArray())
        zip.putDeflated("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
""".toByteArray())
        val lang = xmlEscape(meta.language)
        for (p in pages) {
            val n = p.index + 1
            val body = StringBuilder()
            for (para in p.text.trim().split(Regex("\n{2,}")).filter { it.isNotBlank() })
                body.append("<p>").append(xmlEscape(para.trim()).replace("\n", " ")).append("</p>\n")
            zip.putDeflated("OEBPS/s%04d.xhtml".fmt(n), """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$lang" xml:lang="$lang">
<head><meta charset="utf-8"/><title>Sayfa $n</title></head>
<body><span epub:type="pagebreak" role="doc-pagebreak" id="p$n" aria-label="$n"></span>
$body</body></html>
""".toByteArray(Charsets.UTF_8))
        }
        val nav = StringBuilder("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$lang" xml:lang="$lang">
<head><meta charset="utf-8"/><title>${xmlEscape(meta.title)}</title></head>
<body><nav epub:type="toc"><h1>İçindekiler</h1><ol>
""")
        for (p in pages) nav.append("<li><a href=\"s%04d.xhtml\">Sayfa %d</a></li>\n".fmt(p.index + 1, p.index + 1))
        nav.append("</ol></nav></body></html>\n")
        zip.putDeflated("OEBPS/nav.xhtml", nav.toString().toByteArray(Charsets.UTF_8))
        val modified = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())
        val opf = StringBuilder("""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="$lang">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">${xmlEscape(meta.identifier)}</dc:identifier>
<dc:title>${xmlEscape(meta.title.ifBlank { "Adsız kitap" })}</dc:title>
<dc:language>$lang</dc:language>
""")
        if (meta.author.isNotBlank()) opf.append("<dc:creator>${xmlEscape(meta.author)}</dc:creator>\n")
        if (meta.publisher.isNotBlank()) opf.append("<dc:publisher>${xmlEscape(meta.publisher)}</dc:publisher>\n")
        if (meta.year.isNotBlank()) opf.append("<dc:date>${xmlEscape(meta.year)}</dc:date>\n")
        opf.append("<meta property=\"dcterms:modified\">$modified</meta>\n</metadata>\n<manifest>\n")
        opf.append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
        for (p in pages) opf.append("<item id=\"s%04d\" href=\"s%04d.xhtml\" media-type=\"application/xhtml+xml\"/>\n".fmt(p.index + 1, p.index + 1))
        opf.append("</manifest>\n<spine>\n")
        for (p in pages) opf.append("<itemref idref=\"s%04d\"/>\n".fmt(p.index + 1))
        opf.append("</spine>\n</package>\n")
        zip.putDeflated("OEBPS/content.opf", opf.toString().toByteArray(Charsets.UTF_8))
        zip.finish(); zip.flush()
    }
}
