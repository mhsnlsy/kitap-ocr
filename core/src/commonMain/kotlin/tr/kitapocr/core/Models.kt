package tr.kitapocr.core

import kotlinx.serialization.Serializable

/** Kelime kutusu. Koordinatlar sayfa görüntüsünün genişlik/yüksekliğine göre 0..1 aralığında normalize edilir. */
@Serializable
data class WordBox(
    val text: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /** 0..1 */
    val conf: Float,
    val line: Int = 0,
    val block: Int = 0,
)

@Serializable
data class OcrPageResult(
    val engine: String,
    val language: String,
    val imageWidth: Int,
    val imageHeight: Int,
    val words: List<WordBox>,
    val durationMs: Long,
    val text: String = words.toPlainText(),
    /** Kâğıtta basılı sayfa numarası (bkz. [PageSequence]); okunamadıysa null. */
    val printed: Int? = null,
) {
    val meanConfidence: Float
        get() = if (words.isEmpty()) 0f else words.map { it.conf }.average().toFloat()
}

/** Kelimeleri (block, line) sırasına göre satırlara, bloklar arasına boş satır koyarak metne çevirir. */
fun List<WordBox>.toPlainText(): String {
    val sb = StringBuilder()
    var prevBlock = Int.MIN_VALUE
    var prevLine = Int.MIN_VALUE
    for (w in this) {
        if (prevBlock != Int.MIN_VALUE) {
            if (w.block != prevBlock) sb.append("\n\n")
            else if (w.line != prevLine) sb.append('\n')
            else sb.append(' ')
        }
        sb.append(w.text)
        prevBlock = w.block
        prevLine = w.line
    }
    return sb.toString()
}

/** RGB (kanal başına 8 bit, iç içe) ham görüntü. JVM ve Android'den bağımsızdır. */
class RasterImage(val width: Int, val height: Int, val rgb: ByteArray) {
    init { require(rgb.size == width * height * 3) { "rgb boyutu uyumsuz" } }

    fun crop(x0: Int, y0: Int, x1: Int, y1: Int): RasterImage {
        val cx0 = x0.coerceIn(0, width - 1); val cy0 = y0.coerceIn(0, height - 1)
        val cx1 = x1.coerceIn(cx0 + 1, width); val cy1 = y1.coerceIn(cy0 + 1, height)
        val w = cx1 - cx0; val h = cy1 - cy0
        val out = ByteArray(w * h * 3)
        for (y in 0 until h) rgb.copyInto(out, y * w * 3, ((cy0 + y) * width + cx0) * 3, ((cy0 + y) * width + cx0) * 3 + w * 3)
        return RasterImage(w, h, out)
    }

    /** Çift doğrusal (bilinear) yeniden boyutlandırma. */
    fun resize(nw: Int, nh: Int): RasterImage {
        if (nw == width && nh == height) return this
        val out = ByteArray(nw * nh * 3)
        val sx = width.toFloat() / nw; val sy = height.toFloat() / nh
        for (y in 0 until nh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (height - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, height - 1); val wy = fy - y0
            for (x in 0 until nw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (width - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, width - 1); val wx = fx - x0
                for (c in 0 until 3) {
                    val a = rgb[(y0 * width + x0) * 3 + c].toInt() and 255
                    val b = rgb[(y0 * width + x1) * 3 + c].toInt() and 255
                    val d = rgb[(y1 * width + x0) * 3 + c].toInt() and 255
                    val e = rgb[(y1 * width + x1) * 3 + c].toInt() and 255
                    val v = (a * (1 - wx) + b * wx) * (1 - wy) + (d * (1 - wx) + e * wx) * wy
                    out[(y * nw + x) * 3 + c] = (v + 0.5f).toInt().coerceIn(0, 255).toByte()
                }
            }
        }
        return RasterImage(nw, nh, out)
    }
}
