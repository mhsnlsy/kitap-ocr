package tr.kitapocr.ocr

import tr.kitapocr.tx
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import tr.kitapocr.core.GrayImage
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.PaddleOcr
import tr.kitapocr.core.RasterImage
import tr.kitapocr.core.TesseractTsv
import java.io.File
import java.io.FileOutputStream

/** Modelleri APK varlıklarından (assets) bir kez cihaz deposuna açar. Sonrasında internet gerekmez. */
class ModelStore(private val ctx: Context) {
    val dir = File(ctx.filesDir, "models").also { it.mkdirs() }
    val paddleDet get() = File(dir, "paddle_det.onnx")
    val paddleRec get() = File(dir, "paddle_rec.onnx")
    fun tessDir(best: Boolean) = File(dir, if (best) "tessdata_best" else "tessdata_fast")

    private fun copyAsset(name: String, dest: File) {
        val size = ctx.assets.openFd(name).use { it.length }
        if (dest.exists() && dest.length() == size) return
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".tmp")
        ctx.assets.open(name).use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 1 shl 16) } }
        tmp.renameTo(dest)
    }

    @Synchronized fun ensure() {
        copyAsset("paddle_det.onnx", paddleDet)
        copyAsset("paddle_rec.onnx", paddleRec)
        for (l in LANGS) for (b in listOf(true, false)) copyAsset("${tessDir(b).name}/$l.traineddata", File(tessDir(b), "$l.traineddata"))
    }

    fun report(): List<Pair<String, Long>> = listOf(
        tx("PaddleOCR tespit modeli (PP-OCRv6 det)", "PaddleOCR detection model (PP-OCRv6 det)", "Modelo de detección PaddleOCR (PP-OCRv6 det)") to paddleDet.length(),
        tx("PaddleOCR tanıma modeli (PP-OCRv6 rec, çok dilli, Türkçe dahil)", "PaddleOCR recognition model (PP-OCRv6 rec, multilingual)", "Modelo de reconocimiento PaddleOCR (PP-OCRv6 rec, multilingüe)") to paddleRec.length(),
    ) + LANGS.flatMap { l -> listOf(true, false).map { b -> "Tesseract $l.traineddata (${tessDir(b).name})" to File(tessDir(b), "$l.traineddata").length() } }
    private val LANGS get() = listOf("tur", "eng", "spa")

    fun reset() { dir.deleteRecursively(); dir.mkdirs(); ensure() }
}

/** Bitmap <-> ham görüntü dönüşümleri; büyük görüntüler örneklenerek (inSampleSize) yüklenir. */
object BitmapIo {
    fun decodeSampled(path: String, maxSide: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > maxSide * 1.5) sample *= 2
        val opt = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeFile(path, opt) ?: error(tx("Görüntü okunamadı: $path", "Could not read the image: $path", "No se pudo leer la imagen: $path"))
        val m = maxOf(bmp.width, bmp.height)
        if (m > maxSide) {
            val k = maxSide.toFloat() / m
            val s = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
            if (s !== bmp) bmp.recycle(); bmp = s
        }
        return bmp
    }

    fun toRaster(bmp: Bitmap): RasterImage {
        val w = bmp.width; val h = bmp.height
        val out = ByteArray(w * h * 3)
        val row = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var o = y * w * 3
            for (x in 0 until w) { val p = row[x]; out[o++] = (p shr 16).toByte(); out[o++] = (p shr 8).toByte(); out[o++] = p.toByte() }
        }
        return RasterImage(w, h, out)
    }

    fun toBitmap(img: RasterImage): Bitmap {
        val bmp = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(img.width)
        for (y in 0 until img.height) {
            var o = y * img.width * 3
            for (x in 0 until img.width) {
                row[x] = (0xFF shl 24) or ((img.rgb[o].toInt() and 255) shl 16) or ((img.rgb[o + 1].toInt() and 255) shl 8) or (img.rgb[o + 2].toInt() and 255); o += 3
            }
            bmp.setPixels(row, 0, img.width, 0, y, img.width, 1)
        }
        return bmp
    }
}

class TesseractEngine(dataDir: String, lang: String) : AutoCloseable {
    private val handle: Long = TessNative.create(dataDir, lang)
    init { require(handle != 0L) { tx("Tesseract başlatılamadı ($lang.traineddata yüklenemedi)", "Could not start Tesseract ($lang.traineddata)", "No se pudo iniciar Tesseract ($lang.traineddata)") } }

    fun recognize(rgb: RasterImage, gray: GrayImage?): OcrPageResult {
        val t0 = System.nanoTime()
        val tsv = if (gray != null) TessNative.recognize(handle, gray.data, gray.width, gray.height, 1, 3, 0)
        else TessNative.recognize(handle, rgb.rgb, rgb.width, rgb.height, 3, 3, 0)
        return TesseractTsv.parse(tsv, rgb.width, rgb.height, "Tesseract 5", (System.nanoTime() - t0) / 1_000_000)
    }

    override fun close() = TessNative.destroy(handle)
}
