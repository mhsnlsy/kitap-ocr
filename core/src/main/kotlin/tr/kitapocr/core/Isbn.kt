package tr.kitapocr.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/** ISBN doğrulama ve barkod okuma (çevrimdışı, ZXing çekirdeği). */
object Isbn {
    /** Metindeki ilk geçerli ISBN-13 (978/979) ya da ISBN-10'u bulur ve 13 haneye çevirir; "ISBN-13: 978-…" gibi etiketler sorun olmaz. */
    fun normalize(raw: String): String? {
        val s = raw.uppercase(java.util.Locale.ROOT).replace(Regex("[\\u2010-\\u2015]"), "-").replace(Regex("ISBN[- ]?1[03]\\b"), " ")
        for (m in Regex("[0-9X](?:[- ]?[0-9X])*").findAll(s)) {
            val c = m.value.filter { it in '0'..'9' || it == 'X' }
            for (i in 0..c.length - 13) c.substring(i, i + 13).let { w -> if ('X' !in w && (w.startsWith("978") || w.startsWith("979")) && ean13Ok(w)) return w }
            if (c.length == 10 && isbn10Ok(c)) return to13(c)
        }
        return null
    }

    private fun ean13Ok(s: String): Boolean {
        var sum = 0
        for (i in 0 until 12) sum += (s[i] - '0') * (if (i % 2 == 0) 1 else 3)
        return (10 - sum % 10) % 10 == s[12] - '0'
    }

    private fun isbn10Ok(s: String): Boolean {
        var sum = 0
        for (i in 0 until 10) {
            val c = s[i]
            val v = if (c == 'X') { if (i != 9) return false; 10 } else if (c.isDigit()) c - '0' else return false
            sum += v * (10 - i)
        }
        return sum % 11 == 0
    }

    fun to13(isbn10: String): String {
        val b = "978" + isbn10.substring(0, 9)
        var sum = 0
        for (i in 0 until 12) sum += (b[i] - '0') * (if (i % 2 == 0) 1 else 3)
        return b + ((10 - sum % 10) % 10)
    }

    /** Okunabilir gösterim: 978-975-... yerine yalın rakamlar; tire koymak ülke aralıklarını bilmeyi gerektirir. */
    fun display(isbn: String) = isbn

    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.CODE_128),
        DecodeHintType.TRY_HARDER to true,
    )

    /** ARGB piksellerinden geçerli bir ISBN okumaya çalışır (normal, ters, 90° döndürülmüş denemeler). */
    fun decode(argb: IntArray, w: Int, h: Int): String? {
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
    fun decodeLuma(y: ByteArray, w: Int, h: Int, rotationDegrees: Int): String? {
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
}
