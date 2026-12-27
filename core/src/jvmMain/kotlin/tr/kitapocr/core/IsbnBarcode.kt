package tr.kitapocr.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

private val hints = mapOf(
    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.CODE_128),
    DecodeHintType.TRY_HARDER to true,
)

/** ARGB piksellerinden geçerli bir ISBN okumaya çalışır (normal, ters, 90° döndürülmüş denemeler). */
fun Isbn.decode(argb: IntArray, w: Int, h: Int): String? {
    fun rotate(src: IntArray, sw: Int, sh: Int): IntArray {
        val o = IntArray(src.size)
        for (y in 0 until sh) for (x in 0 until sw) o[x * sh + (sh - 1 - y)] = src[y * sw + x]
        return o
    }
    var px = argb; var cw = w; var ch = h
    for (rot in 0 until 2) {
        for (hybrid in listOf(true, false)) {
            val src = RGBLuminanceSource(cw, ch, px)
            for (inv in listOf(false, true)) {
                val s = if (inv) src.invert() else src
                val bb = BinaryBitmap(if (hybrid) HybridBinarizer(s) else GlobalHistogramBinarizer(s))
                val r = MultiFormatReader().apply { setHints(hints) }
                val text = try { r.decodeWithState(bb).text } catch (_: Exception) { null }
                text?.let { normalize(it) }?.let { return it }
            }
        }
        if (rot == 0) { px = rotate(px, cw, ch); val t = cw; cw = ch; ch = t }
    }
    return null
}

/**
 * Kamera önizleme karelerinden (Y/luma düzlemi, satır dolgusu yok) ISBN okur.
 * [rotationDegrees] görüntüyü dik hâle getirmek için saat yönünde döndürme açısıdır; ayrıca 90° döndürülmüş hâli de denenir.
 */
fun Isbn.decodeLuma(y: ByteArray, w: Int, h: Int, rotationDegrees: Int): String? {
    fun rot90(src: ByteArray, sw: Int, sh: Int): ByteArray {
        val o = ByteArray(src.size)
        for (yy in 0 until sh) for (xx in 0 until sw) o[xx * sh + (sh - 1 - yy)] = src[yy * sw + xx]
        return o
    }
    var data = y; var cw = w; var ch = h
    repeat(((rotationDegrees % 360) + 360) % 360 / 90) { data = rot90(data, cw, ch); val t = cw; cw = ch; ch = t }
    for (attempt in 0 until 2) {
        val src = com.google.zxing.PlanarYUVLuminanceSource(data, cw, ch, 0, 0, cw, ch, false)
        for (inv in listOf(false, true)) {
            val s = if (inv) src.invert() else src
            val bb = BinaryBitmap(HybridBinarizer(s))
            val text = try { MultiFormatReader().apply { setHints(hints) }.decodeWithState(bb).text } catch (_: Exception) { null }
            text?.let { normalize(it) }?.let { return it }
        }
        if (attempt == 0) { data = rot90(data, cw, ch); val t = cw; cw = ch; ch = t }
    }
    return null
}
