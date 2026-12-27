package tr.kitapocr.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** Gerçek PP-OCRv6 modelleriyle uçtan uca ölçüm. KITAPOCR_MODELS / KITAPOCR_PAGES / KITAPOCR_OUT ortam değişkenleriyle çalışır. */
class PipelineTest {
    private val models = System.getProperty("kitapocr.models").orEmpty()
    private val pagesDir = System.getProperty("kitapocr.pages").orEmpty()
    private val outDir = System.getProperty("kitapocr.out").orEmpty()

    private fun load(f: File): RasterImage {
        val bi = ImageIO.read(f)
        val w = bi.width; val h = bi.height
        val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) {
            val p = bi.getRGB(x, y); val i = (y * w + x) * 3
            rgb[i] = (p shr 16).toByte(); rgb[i + 1] = (p shr 8).toByte(); rgb[i + 2] = p.toByte()
        }
        return RasterImage(w, h, rgb)
    }

    @Test fun paddleEndToEnd() {
        if (models.isEmpty() || pagesDir.isEmpty()) { println("[atlandı] model/sayfa klasörü verilmedi"); return }
        val out = File(outDir.ifEmpty { "/tmp/kitapocr-out" }).also { it.mkdirs() }
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2)
        val json = Json { prettyPrint = true }
        val pages = File(pagesDir).listFiles { f -> f.name.endsWith(".jpg") }!!.sortedBy { it.name }
        val exportPages = ArrayList<ExportPage>()
        println("sayfa;sure_ms;kelime;guven;CER;WER;trHata;trToplam")
        var totMs = 0L; var totEdits = 0; var totChars = 0; var totWEd = 0; var totW = 0; var totTr = 0; var totTrRef = 0
        for ((i, f) in pages.withIndex()) {
            val img = load(f)
            val res = ocr.recognize(img)
            val ref = File(f.path.removeSuffix(".jpg") + ".txt").readText()
            val m = TextMetrics.evaluate(ref, res.text)
            totMs += res.durationMs; totEdits += m.charEdits; totChars += m.refChars; totWEd += m.wordEdits; totW += m.refWords
            totTr += m.turkishCharErrors; totTrRef += m.turkishCharsInRef
            println("%s;%d;%d;%.3f;%.4f;%.4f;%d;%d".format(f.name, res.durationMs, res.words.size, res.meanConfidence, m.cer, m.wer, m.turkishCharErrors, m.turkishCharsInRef))
            File(out, f.name.removeSuffix(".jpg") + ".paddle.json").writeText(json.encodeToString(res))
            File(out, f.name.removeSuffix(".jpg") + ".paddle.txt").writeText(res.text)
            val bytes = f.readBytes()
            exportPages += ExportPage(i, img.width, img.height, "jpg", res.words, res.text) { bytes }
        }
        println("TOPLAM;%d;;;%.4f;%.4f;%d;%d".format(totMs, totEdits.toDouble() / totChars, totWEd.toDouble() / totW, totTr, totTrRef))

        val meta = BookMeta("Test Kitabı: İşgal Yıllarında İstanbul", "Test Yazar", "Test Yayınları", "2026")
        File(out, "ornek.epub").outputStream().use { EpubWriter.write(it, meta, exportPages) }
        File(out, "ornek-metin.epub").outputStream().use { EpubWriter.writeReflowable(it, meta, exportPages) }
        File(out, "ornek-aranabilir.pdf").outputStream().use { PdfWriter.write(it, meta, exportPages, withText = true) }
        File(out, "ornek-goruntu.pdf").outputStream().use { PdfWriter.write(it, meta, exportPages, withText = false) }
        File(out, "ornek.txt").writeText(TextExporters.txt(exportPages))
        File(out, "ornek.html").writeText(TextExporters.html(meta, exportPages))
        ocr.close()
    }
}
