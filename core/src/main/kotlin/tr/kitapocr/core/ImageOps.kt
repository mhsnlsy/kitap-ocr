package tr.kitapocr.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

class GrayImage(val width: Int, val height: Int, val data: ByteArray) {
    init { require(data.size == width * height) }
    fun toRgb(): RasterImage {
        val out = ByteArray(width * height * 3)
        for (i in 0 until width * height) { val v = data[i]; out[i * 3] = v; out[i * 3 + 1] = v; out[i * 3 + 2] = v }
        return RasterImage(width, height, out)
    }
}

/** OCR için ayrı (türev) görüntüler üreten ön işleme adımları. Orijinal görüntüye dokunmaz. */
object ImageOps {
    fun toGray(img: RasterImage): GrayImage {
        val out = ByteArray(img.width * img.height)
        for (i in out.indices) {
            val r = img.rgb[i * 3].toInt() and 255; val g = img.rgb[i * 3 + 1].toInt() and 255; val b = img.rgb[i * 3 + 2].toInt() and 255
            out[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
        return GrayImage(img.width, img.height, out)
    }

    /** Histogramın alt/üst yüzdelik dilimlerini 0..255'e gererek kontrastı iyileştirir. */
    fun stretchContrast(g: GrayImage, lowPct: Float = 0.01f, highPct: Float = 0.99f): GrayImage {
        val hist = IntArray(256)
        for (b in g.data) hist[b.toInt() and 255]++
        val total = g.data.size
        var acc = 0; var lo = 0; var hi = 255
        for (i in 0..255) { acc += hist[i]; if (acc >= total * lowPct) { lo = i; break } }
        acc = 0
        for (i in 0..255) { acc += hist[i]; if (acc >= total * highPct) { hi = i; break } }
        if (hi - lo < 20) return g
        val lut = ByteArray(256) { (((it - lo) * 255f / (hi - lo)).toInt().coerceIn(0, 255)).toByte() }
        return GrayImage(g.width, g.height, ByteArray(g.data.size) { lut[g.data[it].toInt() and 255] })
    }

    /** 3x3 kutu bulanıklığı (hafif gürültü azaltma). */
    fun denoise(g: GrayImage): GrayImage {
        val w = g.width; val h = g.height; val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; var n = 0
            for (dy in -1..1) { val yy = y + dy; if (yy < 0 || yy >= h) continue
                for (dx in -1..1) { val xx = x + dx; if (xx < 0 || xx >= w) continue; s += g.data[yy * w + xx].toInt() and 255; n++ } }
            out[y * w + x] = (s / n).toByte()
        }
        return GrayImage(w, h, out)
    }

    /** Yerel ortalamaya dayalı uyarlamalı eşikleme (integral görüntü). Eşitsiz aydınlatmada işe yarar. */
    fun adaptiveThreshold(g: GrayImage, window: Int = 0, k: Float = 0.12f): GrayImage {
        val w = g.width; val h = g.height
        val win = if (window > 0) window else (min(w, h) / 16).coerceAtLeast(15) or 1
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) { var row = 0L
            for (x in 0 until w) { row += g.data[y * w + x].toInt() and 255; integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + row } }
        val r = win / 2
        val out = ByteArray(w * h)
        for (y in 0 until h) { val y0 = max(0, y - r); val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                val x0 = max(0, x - r); val x1 = min(w - 1, x + r)
                val sum = integral[(y1 + 1) * (w + 1) + x1 + 1] - integral[y0 * (w + 1) + x1 + 1] - integral[(y1 + 1) * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
                val mean = sum.toFloat() / ((x1 - x0 + 1) * (y1 - y0 + 1))
                out[y * w + x] = if ((g.data[y * w + x].toInt() and 255) < mean * (1f - k)) 0 else 255.toByte()
            } }
        return GrayImage(w, h, out)
    }

    /**
     * Eğiklik tahmini (derece; [rotate] ile aynı işaret kuralı). Düzeltmek için `rotate(img, -skew)` çağrılır. Yansıtma (projeksiyon) profili varyansının
     * en yüksek olduğu açı aranır. Aralık ±[range] derece.
     */
    fun estimateSkew(g: GrayImage, range: Float = 6f): Float {
        val scale = max(1, max(g.width, g.height) / 900)
        val w = g.width / scale; val h = g.height / scale
        if (w < 50 || h < 50) return 0f
        // küçült + ikili hâle getir (yerel ortalamadan koyu olanlar = metin)
        val small = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (dy in 0 until scale) for (dx in 0 until scale) s += g.data[(y * scale + dy) * g.width + x * scale + dx].toInt() and 255
            small[y * w + x] = (s / (scale * scale)).toByte()
        }
        val bin = adaptiveThreshold(GrayImage(w, h, small), window = max(15, h / 25) or 1, k = 0.15f)
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        for (y in 0 until h) for (x in 0 until w) if (bin.data[y * w + x].toInt() == 0) { xs.add(x); ys.add(y) }
        if (xs.size < 200) return 0f
        fun score(deg: Float): Double {
            val t = tan(Math.toRadians(deg.toDouble()))
            val bins = IntArray(h + w + 4)
            val off = (w + 2)
            for (i in xs.indices) { val yy = (ys[i] - xs[i] * t).toInt() + off; if (yy in bins.indices) bins[yy]++ }
            var s = 0.0; for (b in bins) s += b.toDouble() * b; return s
        }
        var best = 0f; var bestS = -1.0
        var a = -range
        while (a <= range + 1e-3) { val s = score(a); if (s > bestS) { bestS = s; best = a }; a += 0.25f }
        var fine = best - 0.25f
        while (fine <= best + 0.25f + 1e-3) { val s = score(fine); if (s > bestS) { bestS = s; best = fine }; fine += 0.05f }
        return best
    }

    /** Görüntüyü [deg] derece (saat yönü pozitif) döndürür; kenarlar [fill] ile doldurulur. Boyut korunur. */
    fun rotate(img: RasterImage, deg: Float, fill: Int = 255): RasterImage {
        if (abs(deg) < 0.01f) return img
        val w = img.width; val h = img.height
        val rad = Math.toRadians(deg.toDouble()); val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        val cx = w / 2f; val cy = h / 2f
        val out = ByteArray(w * h * 3)
        java.util.Arrays.fill(out, fill.toByte())
        for (y in 0 until h) for (x in 0 until w) {
            // hedeften kaynağa ters dönüşüm
            val dx = x - cx; val dy = y - cy
            val sx = c * dx + s * dy + cx; val sy = -s * dx + c * dy + cy
            if (sx < 0 || sy < 0 || sx >= w - 1 || sy >= h - 1) continue
            val x0 = floor(sx).toInt(); val y0 = floor(sy).toInt(); val fx = sx - x0; val fy = sy - y0
            for (ch in 0 until 3) {
                val a = img.rgb[(y0 * w + x0) * 3 + ch].toInt() and 255; val b = img.rgb[(y0 * w + x0 + 1) * 3 + ch].toInt() and 255
                val d = img.rgb[((y0 + 1) * w + x0) * 3 + ch].toInt() and 255; val e = img.rgb[((y0 + 1) * w + x0 + 1) * 3 + ch].toInt() and 255
                out[(y * w + x) * 3 + ch] = ((a * (1 - fx) + b * fx) * (1 - fy) + (d * (1 - fx) + e * fx) * fy + 0.5f).toInt().toByte()
            }
        }
        return RasterImage(w, h, out)
    }
}
