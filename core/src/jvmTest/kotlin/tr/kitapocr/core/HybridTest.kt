package tr.kitapocr.core

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class HybridTest {
    private val out = System.getProperty("kitapocr.out").orEmpty()
    private val pages = System.getProperty("kitapocr.pages").orEmpty()

    @Test fun skewEstimation() {
        if (pages.isEmpty()) return
        val bi = javax.imageio.ImageIO.read(File("$pages/sayfa01.jpg"))
        val w = bi.width; val h = bi.height; val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) { val p = bi.getRGB(x, y); val i = (y * w + x) * 3
            rgb[i] = (p shr 16).toByte(); rgb[i + 1] = (p shr 8).toByte(); rgb[i + 2] = p.toByte() }
        val img = RasterImage(w, h, rgb)
        val g0 = ImageOps.toGray(img)
        println("sayfa01 düz: tahmin=%.2f°".format(ImageOps.estimateSkew(g0)))
        for (deg in listOf(-2.5f, 1.2f, 3.0f)) {
            val rotated = ImageOps.rotate(img, deg)
            val est = ImageOps.estimateSkew(ImageOps.toGray(rotated))
            println("sayfa01 döndürülen=$deg° tahmin=%.2f°".format(est))
            // estimateSkew, rotate() ile aynı işaret kuralıyla açıyı verir; düzeltmek için -est kadar döndürülür
            assertTrue(abs(est - deg) < 0.4f, "eğiklik tahmini hatalı: beklenen $deg, bulunan $est")
        }
    }

    @Test fun hybridMeasure() {
        if (out.isEmpty() || pages.isEmpty()) return
        var te = 0; var tc = 0; var tw = 0; var twc = 0; var tt = 0; var ttc = 0
        println("karma;sayfa;CER;WER")
        for (f in File(pages).listFiles { x -> x.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
            val n = f.name.removeSuffix(".jpg")
            val tsv = File(out, "tess55/$n.tsv"); val pj = File(out, "$n.paddle.json")
            if (!tsv.exists() || !pj.exists()) continue
            val bi = javax.imageio.ImageIO.read(f)
            val tess = TesseractTsv.parse(tsv.readText(), bi.width, bi.height, "Tesseract 5", 0)
            val paddle = kotlinx.serialization.json.Json.decodeFromString<OcrPageResult>(pj.readText())
            val h = HybridMerge.merge(tess, paddle)
            val ref = File(pages, "$n.txt").readText()
            val m = TextMetrics.evaluate(ref, h.text)
            te += m.charEdits; tc += m.refChars; tw += m.wordEdits; twc += m.refWords; tt += m.turkishCharErrors; ttc += m.turkishCharsInRef
            println("karma;%s;%.4f;%.4f".format(n, m.cer, m.wer))
            File(out, "$n.hybrid.txt").writeText(h.text)
        }
        println("karma;TOPLAM;%.4f;%.4f;trHata=%d/%d".format(te.toDouble() / tc, tw.toDouble() / twc, tt, ttc))
    }
}
