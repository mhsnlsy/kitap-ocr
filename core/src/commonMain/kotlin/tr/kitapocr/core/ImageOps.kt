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

    /**
     * Tesseract için okuma kopyası: kâğıdın gölgesini ve loşluğu böler, kontrastı gerer, hafif bulanıklığı keskinleştirir. Tesseract bulanık ya da
     * loş fotoğrafta satırları, bazen sayfanın tümünü sessizce atlıyordu. Boyut ve koordinatlar değişmez.
     */
    fun readable(img: RasterImage): GrayImage {
        val g = toGray(img); val w = g.width; val h = g.height
        if (w < 64 || h < 64) return g
        // 1) zemin parlaklığı: 1/8 ölçekte yerel en açık değer, yumuşatılmış
        val k = 8; val sw = w / k; val sh = h / k
        var bg = FloatArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) { var s = 0; for (dy in 0 until k) { val o = (y * k + dy) * w + x * k; for (dx in 0 until k) s += g.data[o + dx].toInt() and 255 }; bg[y * sw + x] = s / 64f }
        bg = widest(bg, sw, sh, 4); repeat(3) { bg = box(bg, sw, sh, 5) }
        // kapkara bölge (fotoğraf, masa) aydınlatılıp gürültüye çevrilmesin
        val floor = bg.copyOf().also { it.sort() }[bg.size * 9 / 10] * .3f + 1f
        val f = ByteArray(w * h)
        parallelFor(h) { y ->
            val fy = ((y + .5f) / k - .5f).coerceIn(0f, sh - 1f); val y0 = fy.toInt(); val y1 = min(y0 + 1, sh - 1); val wy = fy - y0
            for (x in 0 until w) {
                val fx = ((x + .5f) / k - .5f).coerceIn(0f, sw - 1f); val x0 = fx.toInt(); val x1 = min(x0 + 1, sw - 1); val wx = fx - x0
                val b = (bg[y0 * sw + x0] * (1 - wx) + bg[y0 * sw + x1] * wx) * (1 - wy) + (bg[y1 * sw + x0] * (1 - wx) + bg[y1 * sw + x1] * wx) * wy
                f[y * w + x] = min(255f, (g.data[y * w + x].toInt() and 255) / max(b, floor) * 255f + .5f).toInt().toByte()
            }
        }
        // 2) kontrast: en koyu %1 → 0, kâğıt → 245
        val hist = IntArray(256); for (v in f) hist[v.toInt() and 255]++
        fun pct(p: Float): Int { var a = 0; for (i in 0..255) { a += hist[i]; if (a >= f.size * p) return i }; return 255 }
        val lo = pct(.01f); val hi = pct(.6f); if (hi - lo < 12) return g
        val lut = ByteArray(256) { ((it - lo) * 245f / (hi - lo)).coerceIn(0f, 255f).toInt().toByte() }
        for (i in f.indices) f[i] = lut[f[i].toInt() and 255]
        // 3) gürültüyü yatıştır, sonra kenarları keskinleştir (tümü 8 bit: telefonda bellek taşmasın)
        val soft = blur(blur(f, w, h, 1), w, h, 1); val wide = blur(blur(soft, w, h, 2), w, h, 2)
        for (i in f.indices) { val v = soft[i].toInt() and 255; f[i] = (v + 1.5f * (v - (wide[i].toInt() and 255))).coerceIn(0f, 255f).toInt().toByte() }
        return GrayImage(w, h, f)
    }

    /** [box]'ın 8 bitlik karşılığı. */
    private fun blur(a: ByteArray, w: Int, h: Int, r: Int): ByteArray {
        val o = ByteArray(a.size); val s = IntArray(w); val n = (2 * r + 1) * (2 * r + 1)
        fun row(y: Int, sign: Int) { val b = y.coerceIn(0, h - 1) * w; for (x in 0 until w) s[x] += sign * (a[b + x].toInt() and 255) }
        for (i in -r..r) row(i, 1)
        for (y in 0 until h) {
            var t = 0; for (i in -r..r) t += s[i.coerceIn(0, w - 1)]
            for (x in 0 until w) { o[y * w + x] = ((t + n / 2) / n).toByte(); t += s[min(x + r + 1, w - 1)] - s[max(x - r, 0)] }
            row(y + r + 1, 1); row(y - r, -1)
        }
        return o
    }

    private fun widest(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size)
        for (y in 0 until h) for (x in 0 until w) { var m = 0f; for (i in max(0, x - r)..min(w - 1, x + r)) m = max(m, a[y * w + i]); t[y * w + x] = m }
        for (y in 0 until h) for (x in 0 until w) { var m = 0f; for (i in max(0, y - r)..min(h - 1, y + r)) m = max(m, t[i * w + x]); o[y * w + x] = m }
        return o
    }

    /** (2r+1)×(2r+1) kutu ortalaması; kenarda en yakın piksel yinelenir. */
    private fun box(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size); val n = 2f * r + 1
        parallelFor(h) { y -> val b = y * w; var s = 0f; for (i in -r..r) s += a[b + i.coerceIn(0, w - 1)]
            for (x in 0 until w) { t[b + x] = s / n; s += a[b + min(x + r + 1, w - 1)] - a[b + max(x - r, 0)] } }
        val s = FloatArray(w); for (i in -r..r) { val b = i.coerceIn(0, h - 1) * w; for (x in 0 until w) s[x] += t[b + x] }
        for (y in 0 until h) { val p = min(y + r + 1, h - 1) * w; val q = max(y - r, 0) * w; for (x in 0 until w) { o[y * w + x] = s[x] / n; s[x] += t[p + x] - t[q + x] } }
        return o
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
            val t = tan(toRadians(deg.toDouble()))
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
        val rad = toRadians(deg.toDouble()); val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        val cx = w / 2f; val cy = h / 2f
        val out = ByteArray(w * h * 3)
        out.fill(fill.toByte())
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
