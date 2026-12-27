package tr.kitapocr.core

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** Kullanıcının gerçek kitap fotoğrafında satır sonu sözcüğünün (sayısız) yerinde kalması. KITAPOCR_PHOTO ile çalışır. */
class PhotoOrderTest {
    @Test fun lineEndWordStaysInRow() {
        val photo = System.getenv("KITAPOCR_PHOTO").orEmpty(); val models = System.getenv("KITAPOCR_MODELS").orEmpty()
        if (photo.isEmpty() || models.isEmpty()) { println("[atlandı]"); return }
        val bi = ImageIO.read(File(photo)); val w = bi.width; val h = bi.height
        val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) { val p = bi.getRGB(x, y); val i = (y * w + x) * 3; rgb[i] = (p shr 16).toByte(); rgb[i + 1] = (p shr 8).toByte(); rgb[i + 2] = p.toByte() }
        val ocr = PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2)
        val res = ocr.recognize(RasterImage(w, h, rgb))
        val txt = Dehyphenate.apply(res.text)
        println("-----\n$txt\n-----")
        val flat = txt.replace(Regex("\\s+"), " ")
        assertTrue(flat.contains("sunulduğunu"), "sunulduğunu birleşmedi")
        assertTrue(flat.contains("uzmanın sayısız"), "sayısız satır sonunda olmalı")
        assertTrue(!txt.contains("\n\n"), "tek paragraf bölünmemeli")
    }
}
