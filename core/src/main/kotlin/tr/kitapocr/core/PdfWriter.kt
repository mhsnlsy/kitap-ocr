package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Bağımlılıksız PDF yazıcı. Sayfa görüntüsü (JPEG) olduğu gibi (DCTDecode) gömülür; OCR metni
 * "görünmez metin" (text render mode 3) olarak eklenir. Metin ToUnicode eşlemesiyle çıkarılabilir/aranabilir.
 */
object PdfWriter {

    private class Counting(val out: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() { out.flush() }
    }

    class JpegInfo(val width: Int, val height: Int, val components: Int)

    fun jpegInfo(b: ByteArray): JpegInfo {
        require(b.size > 4 && (b[0].toInt() and 255) == 0xFF && (b[1].toInt() and 255) == 0xD8) { "JPEG değil" }
        var i = 2
        while (i + 9 < b.size) {
            if ((b[i].toInt() and 255) != 0xFF) { i++; continue }
            val m = b[i + 1].toInt() and 255
            if (m == 0xFF) { i++; continue }
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                val h = ((b[i + 5].toInt() and 255) shl 8) or (b[i + 6].toInt() and 255)
                val w = ((b[i + 7].toInt() and 255) shl 8) or (b[i + 8].toInt() and 255)
                return JpegInfo(w, h, b[i + 9].toInt() and 255)
            }
            val len = ((b[i + 2].toInt() and 255) shl 8) or (b[i + 3].toInt() and 255)
            i += 2 + len
        }
        error("JPEG boyutu okunamadı")
    }

    private fun f(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    /**
     * @param pages Her sayfanın görüntüsü JPEG olmalıdır ([ExportPage.imageExt] "jpg").
     * @param withText false ise yalnızca görüntülerden PDF üretilir.
     * @param longSidePts Sayfanın uzun kenarı (pt); en-boy oranı görüntüden korunur.
     */
    fun write(out: OutputStream, meta: BookMeta, pages: List<ExportPage>, withText: Boolean, longSidePts: Double = 842.0) {
        val cs = Counting(out.buffered(1 shl 16))
        val offsets = ArrayList<Long>()
        fun w(s: String) = cs.write(s.toByteArray(Charsets.ISO_8859_1))

        // karakter -> tek baytlık kod (1..255)
        val codeOf = LinkedHashMap<Char, Int>()
        if (withText) for (p in pages) for (wd in p.words) for (c in wd.text + " ") {
            if (c !in codeOf && codeOf.size < 250) codeOf[c] = codeOf.size + 1
        }

        // nesne numaraları: 1 Katalog, 2 Sayfalar, 3 Font, 4 ToUnicode, 5 Info, sonra sayfa başına 3 nesne
        val firstPageObj = 6
        fun pageObj(i: Int) = firstPageObj + i * 3
        fun contentObj(i: Int) = pageObj(i) + 1
        fun imageObj(i: Int) = pageObj(i) + 2
        val totalObjs = firstPageObj - 1 + pages.size * 3

        fun beginObj(n: Int) { offsets.add(cs.count); w("$n 0 obj\n") }

        w("%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n")
        beginObj(1); w("<< /Type /Catalog /Pages 2 0 R /Lang (${meta.language}) >>\nendobj\n")
        beginObj(2)
        w("<< /Type /Pages /Count ${pages.size} /Kids [" + pages.indices.joinToString(" ") { "${pageObj(it)} 0 R" } + "] >>\nendobj\n")

        // Font
        beginObj(3)
        val diffs = StringBuilder()
        for ((ch, code) in codeOf) diffs.append("$code /uni${"%04X".fmt(ch.code)} ")
        w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /FirstChar 1 /LastChar 255 /Widths [${(1..255).joinToString(" ") { "500" }}] /Encoding << /Type /Encoding /Differences [ $diffs] >> /ToUnicode 4 0 R >>\nendobj\n")
        // ToUnicode
        val cmap = StringBuilder()
        cmap.append("/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def /CMapType 2 def\n1 begincodespacerange <00> <FF> endcodespacerange\n")
        codeOf.entries.chunked(100).forEach { chunk ->
            cmap.append("${chunk.size} beginbfchar\n")
            for ((ch, code) in chunk) cmap.append("<%02X> <%04X>\n".fmt(code, ch.code))
            cmap.append("endbfchar\n")
        }
        cmap.append("endcmap CMapName currentdict /CMap defineresource pop end end\n")
        val cmapBytes = cmap.toString().toByteArray(Charsets.ISO_8859_1)
        beginObj(4); w("<< /Length ${cmapBytes.size} >>\nstream\n"); cs.write(cmapBytes); w("\nendstream\nendobj\n")
        // Info
        fun u16(s: String): String = "<FEFF" + s.map { "%04X".fmt(it.code) }.joinToString("") + ">"
        beginObj(5)
        w("<< /Title ${u16(meta.title)} /Author ${u16(meta.author)} /Producer ${u16("Kitap OCR")} >>\nendobj\n")

        for ((i, p) in pages.withIndex()) {
            val jpg = p.image()
            val info = jpegInfo(jpg)
            val aspect = info.height.toDouble() / info.width
            val pw: Double; val ph: Double
            if (aspect >= 1) { ph = longSidePts; pw = longSidePts / aspect } else { pw = longSidePts; ph = longSidePts * aspect }
            beginObj(pageObj(i))
            w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(pw)} ${f(ph)}] /Resources << /XObject << /Im0 ${imageObj(i)} 0 R >> /Font << /F1 3 0 R >> /ProcSet [/PDF /Text /ImageC /ImageB] >> /Contents ${contentObj(i)} 0 R >>\nendobj\n")

            val cb = ByteArrayOutputStream()
            fun c(s: String) = cb.write(s.toByteArray(Charsets.ISO_8859_1))
            c("q ${f(pw)} 0 0 ${f(ph)} 0 0 cm /Im0 Do Q\n")
            if (withText && p.words.isNotEmpty()) {
                c("BT 3 Tr\n")
                for ((wi, wd) in p.words.withIndex()) {
                    if (wd.text.isEmpty()) continue
                    val hh = (wd.h * ph).coerceAtLeast(2.0)
                    val size = hh * 0.8
                    // kutular birbirine değiyorsa PDF okuyucu sözcükleri birleştirir: aralık bırak
                    val nx = p.words.getOrNull(wi + 1)?.takeIf { it.line == wd.line && it.block == wd.block && it.x > wd.x }
                    val lack = if (nx == null) 0.0 else (0.25 * size - (nx.x - wd.x - wd.w) * pw).coerceIn(0.0, 0.25 * size)
                    val target = (wd.w * pw - lack).coerceAtLeast(1.0)
                    val natural = size * 0.5 * wd.text.length
                    val tz = (target / natural * 100.0).coerceIn(5.0, 2000.0)
                    val x = wd.x * pw
                    val y = ph - (wd.y + wd.h) * ph + hh * 0.2
                    c("/F1 ${f(size)} Tf ${f(tz)} Tz 1 0 0 1 ${f(x)} ${f(y)} Tm (")
                    for (ch in wd.text + " ") { // boşluk: arama ve kopyalamada sözcükler yapışmasın
                        val code = codeOf[ch] ?: continue // 250'den fazla farklı karakter: yanlış harf yazmaktansa atla
                        when (code) {
                            // ham CR/LF bayt dizge içinde LF'ye çevrilir; kaçış dizisi şart
                            10 -> { cb.write(92); cb.write('n'.code) }
                            13 -> { cb.write(92); cb.write('r'.code) }
                            40, 41, 92 -> { cb.write(92); cb.write(code) }
                            else -> cb.write(code) }
                    }
                    c(") Tj\n")
                }
                c("ET\n")
            }
            val content = cb.toByteArray()
            beginObj(contentObj(i)); w("<< /Length ${content.size} >>\nstream\n"); cs.write(content); w("endstream\nendobj\n")
            beginObj(imageObj(i))
            val cspace = when (info.components) { 1 -> "/DeviceGray"; 4 -> "/DeviceCMYK"; else -> "/DeviceRGB" }
            w("<< /Type /XObject /Subtype /Image /Width ${info.width} /Height ${info.height} /ColorSpace $cspace /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpg.size} >>\nstream\n")
            cs.write(jpg); w("\nendstream\nendobj\n")
        }

        val xref = cs.count
        w("xref\n0 ${totalObjs + 1}\n0000000000 65535 f \n")
        for (o in offsets) w("%010d 00000 n \n".fmt(o))
        w("trailer\n<< /Size ${totalObjs + 1} /Root 1 0 R /Info 5 0 R >>\nstartxref\n$xref\n%%EOF\n")
        cs.flush()
    }
}
