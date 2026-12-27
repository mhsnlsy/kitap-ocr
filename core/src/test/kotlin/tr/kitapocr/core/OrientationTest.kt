package tr.kitapocr.core

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class OrientationTest {
    private val models = System.getProperty("kitapocr.models").orEmpty()
    private val pagesDir = System.getProperty("kitapocr.pages").orEmpty()

    private fun load(f: File): RasterImage {
        val bi = ImageIO.read(f); val w = bi.width; val h = bi.height
        val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) { val p = bi.getRGB(x, y); val i = (y * w + x) * 3; rgb[i] = (p shr 16).toByte(); rgb[i + 1] = (p shr 8).toByte(); rgb[i + 2] = p.toByte() }
        return RasterImage(w, h, rgb)
    }

    @Test fun rotateCwMapping() {
        val img = RasterImage(2, 1, byteArrayOf(1, 1, 1, 2, 2, 2))
        val r = Orientation.rotateCw(img, 1)
        assertEquals(1, r.width); assertEquals(2, r.height)
        assertEquals(1, r.rgb[0].toInt()); assertEquals(2, r.rgb[3].toInt())
        assertEquals(img.rgb.toList(), Orientation.rotateCw(img, 4).rgb.toList())
    }

    @Test fun detectsRotatedPages() {
        if (models.isEmpty() || pagesDir.isEmpty()) { println("[atlandı] model yok"); return }
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2)
        val files = File(pagesDir).listFiles { f -> f.name.endsWith(".jpg") }!!.sortedBy { it.name }
        var ok = 0; var n = 0
        for (f in files) {
            val base = load(f)
            for (q in 0..3) {
                val img = Orientation.rotateCw(base, q)
                val r = Orientation.detect(ocr, img)
                val expect = (4 - q) % 4
                n++; if (r.quarters == expect) ok++
                println("%s döndürme=%d beklenen=%d bulunan=%d skor=%.2f denenen=%s".format(f.name, q, expect, r.quarters, r.score, r.tried))
            }
        }
        println("ORIENTATION $ok/$n")
        ocr.close()
        assertEquals(n, ok)
    }
}
