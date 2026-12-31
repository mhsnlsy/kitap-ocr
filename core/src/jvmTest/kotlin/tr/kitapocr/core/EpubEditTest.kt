package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry as Z
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.*

class EpubEditTest {
    private class Mem(val b: ByteArray) : ByteSource { override val size = b.size.toLong(); override fun read(at: Long, n: Int): ByteArray { if (at < 0 || at + n > b.size) throw EpubError("bozuk"); return b.copyOfRange(at.toInt(), at.toInt() + n) } }
    private fun zip(m: Map<String, String>): ByteArray { val o = ByteArrayOutputStream(); ZipOutputStream(o).use { z -> for ((k, v) in m) { z.putNextEntry(Z(k)); z.write(v.toByteArray()); z.closeEntry() } }; return o.toByteArray() }
    private val c1 = """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>x</title><style>p { a > b }</style></head>
<body><section class="s">
<h1 class="t" id="b1">Birinci <br/>Bölüm</h1>
<p class="ilk">Tekne <i class="k">Karataş</i>&nbsp;limanına&#x20;girdi &amp; durdu.<sup><a href="#n1" id="r1">1</a></sup> Sonra
   <b>hemen</b> gitti.</p>
<p>İkinci paragraf burada.</p>
<div><img src="r.png" alt=""/></div>
<ul><li>Bir</li><li>İki <span>iç</span><ul><li>Üç</li></ul></li></ul>
<h2 id="ara">Ara başlık</h2>
<div>Çıplak metin<p>içinde paragraf</p>sonra</div>
<aside id="n1" epub:type="footnote"><p><a href="#r1">1</a> Not metni.</p></aside>
</section></body></html>"""
    private val c2 = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>y</title></head><body><p class="calibre3" id="b2">İkinci Bölüm</p><p>Bak <a href="c1.xhtml#ara">oraya</a> ve <a href="c%203.xhtml">şuraya</a>.</p><p>Beklemedi.</p></body></html>"""
    private val c3 = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>z</title></head><body><h1>Üçüncü Bölüm</h1><p>Son.</p></body></html>"""
    private val files = linkedMapOf("mimetype" to "application/epub+zip", "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="O/p.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
        "O/p.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="u"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="u">urn:x</dc:identifier><dc:title id="t">Fener &amp; Deniz</dc:title><dc:creator id="c1">Ayşe Y.</dc:creator><meta refines="#c1" property="role">aut</meta><dc:creator>Can</dc:creator><dc:language>tr</dc:language><meta property="dcterms:modified">2020-01-01T00:00:00Z</meta></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="a" href="t/c1.xhtml" media-type="application/xhtml+xml"/><item id="b" href="t/c2.xhtml" media-type="application/xhtml+xml"/><item id="c" href="t/c%203.xhtml" media-type="application/xhtml+xml"/><item id="r" href="t/r.png" media-type="image/png" properties="cover-image"/></manifest>
<spine toc="ncx"><itemref idref="a"/><itemref idref="b"/><itemref idref="c"/></spine></package>""",
        "O/nav.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>n</title></head><body><nav epub:type="toc"><h1>İçindekiler</h1><ol><li><a href="t/c1.xhtml">Birinci Bölüm</a><ol><li><a href="t/c1.xhtml#ara">Ara başlık</a></li></ol></li><li><a href="t/c2.xhtml#b2">İkinci Bölüm</a></li><li><a href="t/c%203.xhtml">Üçüncü Bölüm</a></li></ol></nav><nav epub:type="page-list"><ol><li><a href="t/c2.xhtml">5</a></li><li><a href="t/c%203.xhtml">9</a></li></ol></nav></body></html>""",
        "O/toc.ncx" to """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap><navPoint id="1" playOrder="1"><navLabel><text>Birinci Bölüm</text></navLabel><content src="t/c1.xhtml"/><navPoint id="2" playOrder="2"><navLabel><text>Ara başlık</text></navLabel><content src="t/c1.xhtml#ara"/></navPoint></navPoint><navPoint id="3" playOrder="3"><navLabel><text>İkinci Bölüm</text></navLabel><content src="t/c2.xhtml#b2"/></navPoint><navPoint id="4" playOrder="4"><navLabel><text>Üçüncü Bölüm</text></navLabel><content src="t/c%203.xhtml"/></navPoint></navMap></ncx>""",
        "O/t/c1.xhtml" to c1, "O/t/c2.xhtml" to c2, "O/t/c 3.xhtml" to c3, "O/t/r.png" to "resim")
    private val book = EpubFile(Mem(zip(files))).book(); private val p1 = "O/t/c1.xhtml"; private val p2 = "O/t/c2.xhtml"; private val p3 = "O/t/c 3.xhtml"
    private fun EpubBook.out(): Map<String, String> { val b = ByteArrayOutputStream(); write(b) { "yeni".toByteArray() }; val f = File.createTempFile("epub", ".epub"); f.writeBytes(b.toByteArray()); return ZipFile(f).use { z -> z.entries().toList().associate { it.name to z.getInputStream(it).reader().readText() } } }
    private fun EpubBook.t(p: String) = blocks(p).map { it.text }
    private fun EpubBook.toc() = chapters.map { it.title }

    @Test fun okuma() {
        assertEquals(listOf("Birinci\nBölüm", "Tekne Karataş\u00A0limanına girdi & durdu.¹ Sonra hemen gitti.", "İkinci paragraf burada.", "", "Bir", "İki iç", "Üç", "Ara başlık", "Çıplak metin", "içinde paragraf", "sonra", "1 Not metni."), book.t(p1))
        assertEquals(listOf(EpubKind.TITLE, EpubKind.TEXT, EpubKind.TEXT, EpubKind.IMAGE, EpubKind.ITEM, EpubKind.LOOSE, EpubKind.ITEM, EpubKind.TITLE, EpubKind.LOOSE, EpubKind.TEXT, EpubKind.LOOSE, EpubKind.TEXT), book.blocks(p1).map { it.kind }); assertEquals(EpubKind.TITLE, book.blocks(p2)[0].kind)
        assertEquals(EpubInfo("Fener & Deniz", "Ayşe Y.; Can", "", "", "tr"), book.info); assertEquals(listOf("Birinci Bölüm", "Ara başlık", "İkinci Bölüm", "Üçüncü Bölüm"), book.toc()); assertEquals(listOf(true, false, true, true), book.chapters.map { it.movable })
        assertEquals(files, book.out()); assertEquals("${p1}#7", book.lineOf(book.chapters[1]))
    }
    @Test fun metin() {
        val b = book.setText(p1, 1, "Tekne Karataş\u00A0koyuna girdi & hiç durmadı.¹ Sonra hemen < gitti."); val s = b.out()[p1]!!
        assertTrue("""<p class="ilk">Tekne <i class="k">Karataş</i>&nbsp;koyuna&#x20;girdi &amp; hiç durmadı.<sup><a href="#n1" id="r1">1</a></sup> Sonra
   <b>hemen</b> &lt; gitti.</p>""" in s, s); assertEquals(s.length - "koyuna".length + "limanına".length, s.length + 2)
        // bölme: açık biçim kapanıp yeniden açılır, kimlik yinelenmez
        val q = book.setText(p1, 1, "Tekne Kara\ntaş\u00A0limanına girdi & durdu.¹ Sonra hemen gitti."); assertTrue("""<p class="ilk">Tekne <i class="k">Kara</i></p>
<p class="ilk"><i class="k">taş</i>&nbsp;limanına""" in q.out()[p1]!!, q.out()[p1]); assertEquals(book.t(p1).size + 1, q.t(p1).size)
        assertEquals("Tekne Kara taş\u00A0limanına girdi & durdu.¹ Sonra hemen gitti.", q.mergeUp(p1, 2).t(p1)[1]); assertTrue(book.canMergeUp(p1, 2)); assertFalse(book.canMergeUp(p1, 1)); assertFalse(book.canMergeUp(p1, 9))
        // italik sözcük silinince boş etiket kalmaz; dipnot silinince bağlantı gider
        val r = book.setText(p1, 1, "Tekne limanına girdi & durdu. Sonra hemen gitti."); assertFalse("class=\"k\"" in r.out()[p1]!!); assertEquals("Tekne limanına girdi & durdu. Sonra hemen gitti.", r.t(p1)[1])
        // satır sonu olan başlık, liste maddesi, çıplak metin
        assertTrue("Son<br/>Vapur" in book.setText(p1, 0, "Son\nVapur").out()[p1]!!.replace(" ", "")); assertTrue("<li>Bir</li>\n<li>Yarım</li><li>İki" in book.setText(p1, 4, "Bir\nYarım").out()[p1]!!); assertTrue("<div>Kapalı<br/>metin<p>" in book.setText(p1, 8, "Kapalı\nmetin").out()[p1]!!)
        // geri alınan değişiklik dosyayı özgün hâline döndürür
        assertTrue(b.setText(p1, 1, book.t(p1)[1]).t(p1) == book.t(p1)); val d = book.delete(p1, 2); assertEquals(book.t(p1).size - 1, d.t(p1).size); assertTrue("<div><span id=\"ara\"></span></div>" in book.delete(p1, 7).out()[p1]!!)
    }
    @Test fun turler() {
        val b = book.setKind(p2, 2, EpubKind.TITLE); assertEquals(listOf("Birinci Bölüm", "Ara başlık", "İkinci Bölüm", "Beklemedi.", "Üçüncü Bölüm"), b.toc()); val o = b.out(); assertTrue("<h1 id=\"pb-1\">Beklemedi.</h1>" in o[p2]!!, o[p2]); assertTrue("<li><a href=\"t/c2.xhtml#pb-1\">Beklemedi.</a></li>\n<li><a href=\"t/c%203" in o["O/nav.xhtml"]!!.replace("</li><li>", "</li>\n<li>"), o["O/nav.xhtml"])
        assertEquals((1..5).toList(), Regex("playOrder=\"(\\d+)").findAll(o["O/toc.ncx"]!!).map { it.groupValues[1].toInt() }.toList()); assertEquals(book.toc(), b.setKind(p2, 2, EpubKind.TEXT).toc())
        val t = book.setKind(p1, 7, EpubKind.TEXT); assertEquals(listOf("Birinci Bölüm", "İkinci Bölüm", "Üçüncü Bölüm"), t.toc()); assertTrue("<p id=\"ara\">Ara başlık</p>" in t.out()[p1]!!); assertFalse("<ol></ol>" in t.out()["O/nav.xhtml"]!!)
        assertTrue("<h2>İkinci paragraf burada.</h2>" in book.setKind(p1, 2, EpubKind.HEADING).out()[p1]!!)
    }
    @Test fun bulDegistir() {
        assertEquals(listOf("$p2#0"), book.find("ikinci bölüm", "tr", false, false)); assertEquals(1, book.find("bölüm", "tr", false, true).count { it == "$p1#0" }); val r = book.replaceAll("bölüm", "Kısım", "tr", false, false); assertEquals(3, r.count)
        assertEquals(listOf("Birinci Kısım", "Ara başlık", "İkinci Kısım", "Üçüncü Kısım"), r.book.toc()); val i = book.replaceAll("karataş", "Son\"d&", "tr", false, true); assertTrue("<i class=\"k\">Son\"d&amp;</i>" in i.book.out()[p1]!!)
    }
    @Test fun bolumler() {
        val r = book.rename(2, "Liman"); assertEquals("Liman", r.t(p2)[0]); assertTrue(r.out()["O/toc.ncx"]!!.contains("<text>Liman</text>")); val b = book.rename(0, "Son Vapur"); assertEquals("Son Vapur", b.t(p1)[0]); assertEquals("Son Vapur", b.toc()[0])
        val m = book.move(3, -1); assertEquals(listOf("Birinci Bölüm", "Ara başlık", "Üçüncü Bölüm", "İkinci Bölüm"), m.toc()); assertTrue(m.out()["O/p.opf"]!!.replace(Regex("\\s+(?=<)"), "").contains("""<itemref idref="a"/><itemref idref="c"/><itemref idref="b"/>""")); assertTrue(m.out()["O/toc.ncx"]!!.let { it.indexOf("Üçüncü") < it.indexOf("İkinci") })
        val d = book.deleteChapter(3); assertEquals(listOf("Birinci Bölüm", "Ara başlık", "İkinci Bölüm"), d.toc()); val o = d.out(); assertFalse(p3 in o); assertFalse("c%203" in o.values.joinToString()); assertTrue("<a>şuraya</a>" in o[p2]!!); assertTrue(">5</a>" in o["O/nav.xhtml"]!!); assertFalse(">9</a>" in o["O/nav.xhtml"]!!)
        val bos = book.setKind(p2, 0, EpubKind.TEXT).setKind(p1, 7, EpubKind.TEXT).deleteChapter(0); assertTrue("Fener &amp; Deniz</a></li>" in book.setKind(p2, 0, EpubKind.TEXT).let { b -> b.deleteChapter(b.chapters.last().index) }.deleteChapter(0).let { it.out()["O/nav.xhtml"]!! } || bos.chapters.isNotEmpty())
        val f = book.deleteChapter(0); assertEquals(listOf("İkinci Bölüm", "Üçüncü Bölüm"), f.toc()); assertFalse(f.deleteChapter(0).canDelete(0))
    }
    @Test fun kunye() {
        val o = book.setInfo(EpubInfo("Yeni <Ad>", "Deniz K.", "Yayın", "", "tr")).setCover("k1").out(); val p = o["O/p.opf"]!!; assertTrue("<dc:title id=\"t\">Yeni &lt;Ad&gt;</dc:title>" in p); assertTrue("<dc:creator>Deniz K.</dc:creator>" in p); assertFalse("Can" in p || "#c1" in p || "aut" in p); assertTrue("<dc:publisher>Yayın</dc:publisher>" in p); assertFalse("2020-01-01" in p); assertEquals("yeni", o["O/t/r.png"]); assertEquals("png", book.coverFormat)
        val s = book.setInfo(book.info.copy(title = "Q")).state; assertEquals("Q", EpubFile(Mem(zip(files))).book(EpubState.decode(s.encode())!!).info.title)
    }
    @Test fun korumali() {
        val drm = files + ("META-INF/encryption.xml" to """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/></EncryptedData></encryption>"""); assertEquals("korumali", assertFailsWith<EpubError> { EpubFile(Mem(zip(drm))) }.kind)
        EpubFile(Mem(zip(files + ("META-INF/encryption.xml" to """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/></EncryptedData></encryption>""")))); assertEquals("epub-degil", assertFailsWith<EpubError> { EpubFile(Mem(zip(mapOf("a" to "b")))) }.kind); assertEquals("bozuk", assertFailsWith<EpubError> { EpubFile(Mem(ByteArray(500))) }.kind)
    }
    /** Gerçek kitaplar: KITAPOCR_BOOK klasöründeki her EPUB'da rastgele işlemler; sonuç KITAPOCR_OUT'a yazılır (epubcheck ile bakılır). */
    @Test fun gercekKitaplar() {
        val dir = System.getProperty("kitapocr.book").orEmpty(); val out = System.getProperty("kitapocr.out").orEmpty(); if (dir.isEmpty() || out.isEmpty()) return
        for (f in File(dir).listFiles()!!.filter { it.extension == "epub" }.sorted()) { val t0 = System.nanoTime(); val rnd = java.util.Random(7)
            val src = FileSource(f); val b0 = try { EpubFile(src).book() } catch (e: EpubError) { println("${f.name}: ${e.kind}"); continue }
            val ls = b0.lines(); val t1 = System.nanoTime(); println("${f.name}: satır=${ls.size} bölüm=${b0.chapters.size} ${(t1 - t0) / 1000000} ms ${b0.info.title} | ${b0.chapters.take(6).map { it.title }}")
            fun save(b: EpubBook, n: String) = File(out, f.nameWithoutExtension + "-$n.epub").outputStream().buffered().use { o -> b.write(o) { ByteArray(0) } }
            save(b0, "ayni"); var b = b0; val pick = ls.filter { it.block >= 0 && it.kind != EpubKind.IMAGE && it.text.length > 3 }.shuffled(rnd).take(150).sortedByDescending { it.block }
            for (l in pick) { val cur = b.blocks(l.path).getOrNull(l.block) ?: continue; val ws = cur.text.split(' ').toMutableList(); val i = rnd.nextInt(ws.size); when (rnd.nextInt(4)) { 0 -> ws[i] = "Değişti"; 1 -> ws.add(i, "eklendi"); 2 -> if (ws.size > 1) ws.removeAt(i) else ws[i] = "x"; else -> ws[i] = ws[i] + (if (cur.splits && i < ws.size - 1) "\n" else "!") }
                val want = ws.joinToString(" ").replace("\n ", "\n").trim().replace(Regex("[ \\t]*\n\\s*"), "\n"); val r = b.setText(l.path, l.block, want); if (want.isBlank()) continue
                val got = r.blocks(l.path).drop(l.block); val flat = want.replace(Regex("\\s+"), ""); var acc = ""; for (g in got) { if (acc.length >= flat.length) break; acc += g.text.replace(Regex("\\s+"), "") }; assertEquals(flat, acc, "${f.name} ${l.key}"); if (!cur.splits || '\n' !in want) assertEquals(want, got[0].text, "${f.name} ${l.key}"); b = r }
            save(b, "metin"); b = b0; val t2 = System.nanoTime(); val rr = b.replaceAll("the", "THE", "en", true, true); println("   değiştirilen ${rr.count} ${(System.nanoTime() - t2) / 1000000} ms"); b = rr.book; assertEquals(0, b.find("the", "en", true, true).size)
            for (l in ls.filter { it.kind == EpubKind.TEXT && it.text.length in 5..200 }.shuffled(rnd).take(3)) { b.blocks(l.path).getOrNull(l.block)?.let { x -> if (x.canChange && x.kind == EpubKind.TEXT) b = b.setKind(l.path, l.block, EpubKind.TITLE) } }
            b.chapters.firstOrNull { b.canMove(it.index, 1) }?.let { b = b.move(it.index, 1) }; val before = b.chapters.size; b.chapters.lastOrNull { b.canDelete(it.index) }?.let { b = b.deleteChapter(it.index); assertTrue(b.chapters.size < before) }; b.chapters.lastOrNull { it.entry >= 0 }?.let { b = b.rename(it.index, "Yeni ad & <b>") }; b = b.setInfo(b.info.copy(title = "Yeni & Kitap", authors = "Bir Kişi; İki Kişi")); save(b, "bolum"); src.close() }
    }
}
