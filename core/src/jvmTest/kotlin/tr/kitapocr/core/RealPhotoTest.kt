package tr.kitapocr.core

import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** Telefonla çekilmiş gerçek kitap sayfaları, uygulamadaki sırayla: yön, çift sayfa, düzleştirme, iki motor, dil tanıma. KITAPOCR_REAL klasörü ve KITAPOCR_TESS ile çalışır. */
class RealPhotoTest {
    private fun ppm(img: RasterImage, f: File) = f.outputStream().buffered().use { it.write("P6\n${img.width} ${img.height}\n255\n".toByteArray()); it.write(img.rgb) }

    @Test fun realPages() {
        val dir = System.getenv("KITAPOCR_REAL").orEmpty(); val models = System.getenv("KITAPOCR_MODELS").orEmpty(); val tess = System.getenv("KITAPOCR_TESS").orEmpty()
        if (dir.isEmpty() || models.isEmpty() || tess.isEmpty()) { println("[atlandı]"); return }
        val out = File(dir, "cikti").apply { mkdirs() }; val all = ArrayList<SourcePage>()
        PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2).use { ocr ->
            for (f in File(dir).listFiles { f -> f.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
                val bi = ImageIO.read(f); val px = bi.getRGB(0, 0, bi.width, bi.height, null, 0, bi.width); val rgb = ByteArray(px.size * 3)
                for (i in px.indices) { rgb[i * 3] = (px[i] shr 16).toByte(); rgb[i * 3 + 1] = (px[i] shr 8).toByte(); rgb[i * 3 + 2] = px[i].toByte() }
                var img = RasterImage(bi.width, bi.height, rgb); val k = 2800f / maxOf(img.width, img.height); if (k < 1) img = img.resize((img.width * k).toInt(), (img.height * k).toInt())
                val q = Orientation.detect(ocr, img).quarters; if (q != 0) img = Orientation.rotateCw(img, q)
                val map = ocr.textMap(img, 1600); val s = PagePrep.findSplit(img, map)
                val parts = if (s == null) listOf(img) else listOf(PagePrep.half(img, s, false), PagePrep.half(img, s, true))
                for ((i, p) in parts.withIndex()) {
                    val c = PagePrep.clean(p, if (s == null) map else ocr.textMap(p, 1600)); val name = f.name.removeSuffix(".jpg") + if (parts.size > 1) "-$i" else ""
                    val pf = File(out, "$name.ppm"); ppm(c.image, pf)
                    fun read(lang: String, mode: String) = BookLang.with(lang) {
                        val pb = ProcessBuilder(tess.split(' ') + pf.path).redirectError(ProcessBuilder.Redirect.DISCARD); pb.environment()["TESS_LANG"] = BookLang.tesseract(lang)
                        val t = TesseractTsv.parse(pb.start().inputStream.readBytes().decodeToString(), c.image.width, c.image.height, "T", 0)
                        val raw = when (mode) { "tess" -> t; "paddle" -> ocr.recognize(c.image); else -> HybridMerge.merge(t, ocr.recognize(c.image)) }
                        PageNumbers.strip(Consensus.repairAll(raw.words)).let { it to Dehyphenate.apply(it.toPlainText()) }
                    }
                    var lang = "tr"; var r = read(lang, "karma"); val d = BookLang.detect(r.second); File(out, "$name-tr.txt").writeText(r.second)
                    if (d != null && d != lang) { lang = d; r = read(lang, "karma") }
                    println("GERCEK $name çevrim=$q bölme=${s != null} parmak=${c.fingerOnText} dil=$d sözcük=${r.first.size}")
                    File(out, "$name.txt").writeText(r.second); for (m in listOf("tess", "paddle")) File(out, "$name-$m.txt").writeText(read(lang, m).second)
                    if (name.startsWith("boston")) all += SourcePage(r.first, r.second, c.image.width, c.image.height)
                }
            }
        }
        val o = ByteArrayOutputStream(); EpubWriter.writeText(o, BookCompiler.compile(BookMeta("The Boston Cooking-School Cook Book", "Fannie Merritt Farmer", "", "1896", "en"), all)); File(out, "boston.epub").writeBytes(o.toByteArray())
    }
}
