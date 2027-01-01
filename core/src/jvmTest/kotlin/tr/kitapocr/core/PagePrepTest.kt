package tr.kitapocr.core

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** Kıvrık, çift sayfalı ve parmaklı fotoğraflar (scripts/gen_spread.py). KITAPOCR_SPREAD klasörü verilmezse atlanır. */
class PagePrepTest {
    private val dir = System.getProperty("kitapocr.spread").orEmpty()
    private val models = System.getProperty("kitapocr.models").orEmpty()
    private val out = System.getProperty("kitapocr.out").orEmpty().ifEmpty { "/tmp" }

    private fun load(f: File): RasterImage {
        val b = ImageIO.read(f); val px = b.getRGB(0, 0, b.width, b.height, null, 0, b.width); val o = ByteArray(px.size * 3)
        px.forEachIndexed { i, p -> o[i * 3] = (p shr 16).toByte(); o[i * 3 + 1] = (p shr 8).toByte(); o[i * 3 + 2] = p.toByte() }
        return RasterImage(b.width, b.height, o)
    }
    private fun save(r: RasterImage, name: String) {
        val b = BufferedImage(r.width, r.height, BufferedImage.TYPE_INT_RGB)
        b.setRGB(0, 0, r.width, r.height, IntArray(r.width * r.height) { ((r.rgb[it * 3].toInt() and 255) shl 16) or ((r.rgb[it * 3 + 1].toInt() and 255) shl 8) or (r.rgb[it * 3 + 2].toInt() and 255) }, 0, r.width)
        ImageIO.write(b, "jpg", File(out, name))
    }

    @Test fun photos() {
        if (dir.isEmpty() || models.isEmpty()) { println("[atlandı] KITAPOCR_SPREAD verilmedi"); return }
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2)
        val fingers = mapOf("parmak1" to 2, "parmak2" to 1, "parmakyazi" to 1, "cift1" to 2)
        val bad = ArrayList<String>(); fun chk(ok: Boolean, m: String) { if (!ok) bad += m }
        /** Uygulamadaki varsayılan: Tesseract + Paddle (bilgisayarda aynı kaynaktan derlenmiş ikiliyle). */
        fun read(p: RasterImage): OcrPageResult {
            val d = ocr.recognize(p); val tess = System.getProperty("kitapocr.tess").orEmpty(); if (tess.isEmpty()) return d
            val ppm = File.createTempFile("sayfa", ".ppm"); ppm.outputStream().use { it.write("P6\n${p.width} ${p.height}\n255\n".toByteArray()); it.write(p.rgb) }
            val pr = ProcessBuilder(tess.split(" ").let { listOf(it[0], it[1], ppm.path, "0", "3") }).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val tsv = pr.inputStream.bufferedReader().readText(); pr.waitFor(); ppm.delete()
            val m = HybridMerge.merge(TesseractTsv.parse(tsv, p.width, p.height, "Tesseract 5", 0), d); val w = PageNumbers.strip(Consensus.repairAll(m.words))
            return m.copy(words = w, text = w.toPlainText())
        }
        println("dosya;parça;sapma_önce;sapma_sonra;düzleştirildi;parmak;yazıda;CER_önce;CER_sonra;ms")
        for (f in File(dir).listFiles { x -> x.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
            val name = f.name.removeSuffix(".jpg"); val img = load(f); val refs = File(dir, "$name.txt").takeIf { it.exists() }?.readText()?.split("\n=====\n")
            val map = ocr.textMap(img, 1600); val sp = PagePrep.findSplit(img, map)
            if (refs != null) chk((refs.size == 2) == (sp != null), "$name: çift sayfa kararı")
            val parts = if (sp == null) listOf(img) else listOf(PagePrep.half(img, sp, false), PagePrep.half(img, sp, true))
            var fc = 0
            parts.forEachIndexed { i, p ->
                val t0 = System.nanoTime(); val r = PagePrep.clean(p, ocr.textMap(p, 1600)) { ocr.textMap(it, 1600) }; val ms = (System.nanoTime() - t0) / 1_000_000; fc += r.fingers
                val again = LineTracer.trace(ocr.textMap(r.image, 1600), r.image.width, r.image.height)
                fun dev(l: List<TextLine>) = l.filter { it.right - it.left > p.width * .35 }.map { q -> (q.ys.drop(4).dropLast(4).max() - q.ys.drop(4).dropLast(4).min()) / q.thick }.maxOrNull() ?: 0f
                val before = LineTracer.trace(ocr.textMap(p, 1600), p.width, p.height)
                val a = refs?.getOrNull(i)?.let { TextMetrics.evaluate(it, read(p).text).cer }; val b = refs?.getOrNull(i)?.let { TextMetrics.evaluate(it, read(r.image).also { q -> File(out, "prep_${name}_$i.txt").writeText(q.text) }.text).cer }
                println("%s;%d;%.2f;%.2f;%b;%d;%b;%.4f;%.4f;%d".format(name, i, dev(before), dev(again), r.flattened, r.fingers, r.fingerOnText, a ?: -1.0, b ?: -1.0, ms))
                save(r.image, "prep_${name}_$i.jpg")
                if (refs != null && refs.size == parts.size) { chk((name == "parmakyazi") == r.fingerOnText, "$name: parmak yazıda mı"); chk(dev(again) < 0.45, "$name: satırlar düz değil"); chk(name == "parmakyazi" || b!! <= a!! + 0.006, "$name: OCR kötüleşti") }
            }
            if (refs != null) chk((fingers[name] ?: 0) == fc, "$name: parmak sayısı $fc")
        }
        ocr.close()
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Kadraja taşan komşu sayfa atılır, kenar notu ve tablo kalır (scripts/gen_neighbour.py). KITAPOCR_YAN klasörü verilmezse atlanır. */
    @Test fun neighbours() {
        val d = System.getenv("KITAPOCR_YAN").orEmpty(); if (d.isEmpty() || models.isEmpty()) { println("[atlandı] KITAPOCR_YAN verilmedi"); return }
        val only = System.getenv("KITAPOCR_ONLY").orEmpty(); val read = System.getenv("KITAPOCR_OKU").orEmpty() == "1"
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 4); val bad = ArrayList<String>()
        for (f in File(d).listFiles { x -> x.name.endsWith(".jpg") && only in x.name }!!.sortedBy { it.name }) {
            val n = f.name.removeSuffix(".jpg"); val img = load(f); val map = ocr.textMap(img, 1600); val nb = PagePrep.findNeighbours(img, map)
            val ok = if (n.startsWith("yok")) nb.isEmpty() else nb.size == 1 && ("sag" !in n || !nb[0].right) && ("sol" !in n || nb[0].right)
            var cer = ""
            if (!n.startsWith("yok")) { val out = PagePrep.dropNeighbours(img, map); save(out, "yan_$n.jpg")
                if (read) { fun t(p: RasterImage): String { val c = PagePrep.clean(p, ocr.textMap(p, 1600)) { ocr.textMap(it, 1600) }; return ocr.recognize(c.image).text }
                    val a = t(img); val b = t(out); File(this.out, "yan_$n.once.txt").writeText(a); File(this.out, "yan_$n.txt").writeText(b)
                    File(d, "$n.txt").takeIf { it.exists() }?.readText()?.let { r -> val ca = TextMetrics.evaluate(r, a).cer; val cb = TextMetrics.evaluate(r, b).cer; cer = " CER %.4f -> %.4f".format(ca, cb); if (cb > 0.03) bad += "$n: okuma $cb" } } }
            println("YAN $n ${if (ok) "tamam" else "YANLIS"} ${nb.map { (if (it.right) "sol" else "sag") + " x=%.3f b=%.2f".format(it.split.at(img.height / 2f) / img.width, it.split.b) }}$cer"); if (!ok) bad += n
        }
        ocr.close(); assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Düz sayfalar: bölünmez, parmak sanılmaz, okuma bozulmaz. */
    @Test fun plainPagesUntouched() {
        val pages = System.getProperty("kitapocr.pages").orEmpty(); if (pages.isEmpty() || models.isEmpty()) return
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2); val bad = ArrayList<String>()
        for (f in File(pages).listFiles { x -> x.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
            val img = load(f); val map = ocr.textMap(img, 1600); val r = PagePrep.clean(img, map) { ocr.textMap(it, 1600) }; val ref = File(f.path.removeSuffix(".jpg") + ".txt").readText()
            val a = TextMetrics.evaluate(ref, ocr.recognize(img).text).cer; val b = if (r.image === img) a else TextMetrics.evaluate(ref, ocr.recognize(r.image).text).cer
            println("%s;bölündü=%b;düzleştirildi=%b(%.2f);parmak=%d;%.4f;%.4f".format(f.name, PagePrep.findSplit(img, map) != null, r.flattened, r.curve, r.fingers, a, b))
            if (PagePrep.findSplit(img, map) != null || r.fingers > 0 || b > a + 0.004) bad += f.name
        }
        ocr.close(); assertTrue(bad.isEmpty(), bad.toString())
    }

    @Test fun shadowMarksDroppedButDialogueDashKept() {
        fun w(t: String, x: Float, y: Float, w: Float, c: Float, l: Int) = WordBox(t, x, y, w, .02f, c, l)
        val p = ArrayList<WordBox>(); val t = ArrayList<WordBox>()
        for (l in 0..5) for (k in 0..3) { val b = w("kelime", .2f + k * .15f, .1f + l * .04f, .12f, .95f, l); p += b; t += b }
        t += w("—", .9f, .1f, .02f, .9f, 0); t += w(":", .85f, .14f, .005f, .5f, 1); t.add(8, w("—", .165f, .18f, .02f, .9f, 2)); t += w("teshir", .4f, .8f, .1f, .4f, 9); t += w("sonradan", .4f, .9f, .1f, .93f, 10)
        fun r(x: List<WordBox>) = OcrPageResult("", "", 1000, 1400, x, 0)
        val s = HybridMerge.merge(r(t.sortedBy { it.line }), r(p)).text
        assertTrue("—" in s && s.count { it == '—' } == 1, s); assertTrue(":" !in s && "teshir" !in s, s); assertTrue("sonradan" in s, s)
    }
}
