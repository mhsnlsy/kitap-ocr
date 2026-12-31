package tr.kitapocr.core

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** Köşesi kalkan sayfa ve yazıya vuran parmak ışığı (scripts/gen_curl.py), uygulamadaki sırayla. KITAPOCR_CURL, KITAPOCR_MODELS ve KITAPOCR_TESS verilmezse atlanır. */
class CurlTest {
    private fun load(f: File): RasterImage {
        val b = ImageIO.read(f); val px = b.getRGB(0, 0, b.width, b.height, null, 0, b.width); val o = ByteArray(px.size * 3)
        px.forEachIndexed { i, p -> o[i * 3] = (p shr 16).toByte(); o[i * 3 + 1] = (p shr 8).toByte(); o[i * 3 + 2] = p.toByte() }
        return RasterImage(b.width, b.height, o)
    }
    private fun save(r: RasterImage, f: File) {
        val b = BufferedImage(r.width, r.height, BufferedImage.TYPE_INT_RGB)
        b.setRGB(0, 0, r.width, r.height, IntArray(r.width * r.height) { ((r.rgb[it * 3].toInt() and 255) shl 16) or ((r.rgb[it * 3 + 1].toInt() and 255) shl 8) or (r.rgb[it * 3 + 2].toInt() and 255) }, 0, r.width)
        ImageIO.write(b, "jpg", f)
    }

    @Test fun curled() {
        val dir = System.getenv("KITAPOCR_CURL").orEmpty(); val models = System.getenv("KITAPOCR_MODELS").orEmpty(); val tess = System.getenv("KITAPOCR_TESS").orEmpty()
        if (dir.isEmpty() || models.isEmpty() || tess.isEmpty()) { println("[atlandı]"); return }
        val out = File(dir, "cikti").apply { mkdirs() }; val bad = ArrayList<String>(); var sum = 0; var all = 0
        PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2).use { ocr ->
            fun tess(img: RasterImage): OcrPageResult {
                val p = File.createTempFile("sayfa", ".ppm"); p.outputStream().buffered().use { it.write("P6\n${img.width} ${img.height}\n255\n".toByteArray()); it.write(img.rgb) }
                val t = ProcessBuilder(tess.split(' ') + p.path).redirectError(ProcessBuilder.Redirect.DISCARD).start().inputStream.readBytes().decodeToString(); p.delete()
                return TesseractTsv.parse(t, img.width, img.height, "T", 0)
            }
            for (f in File(dir).listFiles { x -> x.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
                val name = f.name.removeSuffix(".jpg"); val img = load(f)
                val c = PagePrep.clean(img, ocr.textMap(img, 1600)) { ocr.textMap(it, 1600) }; save(c.image, File(out, "$name.jpg"))
                val m = HybridMerge.mergeBest(tess(c.image), ocr.recognize(c.image)) { tess(ImageOps.readable(c.image).toRgb()) }
                val words = PageNumbers.strip(Consensus.repairAll(m.words)); val text = Dehyphenate.apply(words.toPlainText()); File(out, "$name.txt").writeText(text)
                val ref = File(dir, "$name.txt"); if (!ref.exists()) { println("KIVRIK $name parmak=${c.fingers}/${c.fingerOnText} düz=${c.flattened}\n$text"); continue }
                fun toks(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val e = TextMetrics.evaluate(ref.readText(), text); sum += e.wordEdits; all += e.refWords
                val g = toks(text).groupingBy { it }.eachCount().toMutableMap(); val miss = toks(ref.readText()).filter { w -> (g[w] ?: 0).let { n -> if (n > 0) { g[w] = n - 1; false } else true } }
                println("KIVRIK %s parmak=%d/%b düz=%b(%.2f) WER=%.4f paragraf=%d/%d eksik=%s fazla=%s".format(name, c.fingers, c.fingerOnText, c.flattened, c.curve, e.wer, text.split("\n\n").size, ref.readText().split("\n\n").size, miss, g.filter { it.value > 0 }.keys))
                if (e.wer > 0.03 || c.fingerOnText) bad += name
            }
        }
        println("KIVRIK TOPLAM $sum/$all"); assertTrue(bad.isEmpty(), bad.toString())
    }
}
