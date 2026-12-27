package tr.kitapocr.core

import kotlin.math.sqrt

/** Seri çekimde aynı sayfanın tekrar çekilip çekilmediğini anlamak için küçük gri görüntü karşılaştırması. */
object FrameDiff {
    const val N = 64
    /** Bu değerin üstü aynı sayfa sayılır (sentetik sette aynı sayfa ≈0,95, farklı sayfalar ≤0,54). */
    const val SAME_PAGE = 0.85f
    /**
     * Aralıklı çekimde fotoğrafı ATMAK için eşik. Aynı zemin ve düzendeki farklı iki sayfa ≈0,975 çıkabildiğinden yalnızca neredeyse özdeş
     * kareler atılır; kaymış tekrarları OCR metni yakalar.
     */
    const val SAME_SHOT = 0.99f

    /** ARGB pikselleri N×N ortalama-blok gri görüntüye indirger. */
    fun thumb(argb: IntArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(N * N)
        for (ty in 0 until N) for (tx in 0 until N) {
            val x0 = tx * w / N; val x1 = maxOf(x0 + 1, (tx + 1) * w / N)
            val y0 = ty * h / N; val y1 = maxOf(y0 + 1, (ty + 1) * h / N)
            var s = 0f; var c = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val p = argb[y * w + x]
                s += (((p shr 16) and 255) * 0.299f + ((p shr 8) and 255) * 0.587f + (p and 255) * 0.114f); c++
            }
            out[ty * N + tx] = s / c
        }
        return out
    }

    /** Normalize çapraz korelasyon (−1..1); 1'e yakınsa aynı sayfa. */
    fun ncc(a: FloatArray, b: FloatArray): Float {
        val ma = a.average().toFloat(); val mb = b.average().toFloat()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; sab += x * y; saa += x * x; sbb += y * y }
        if (saa < 1e-6 || sbb < 1e-6) return if (saa < 1e-6 && sbb < 1e-6) 1f else 0f
        return (sab / sqrt(saa * sbb)).toFloat()
    }

    /** Y (parlaklık) düzleminden N×N ortalama-blok küçük görüntü (kamera önizleme kareleri için). */
    fun thumbLuma(y: ByteArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(N * N)
        for (ty in 0 until N) for (tx in 0 until N) {
            val x0 = tx * w / N; val x1 = maxOf(x0 + 1, (tx + 1) * w / N)
            val y0 = ty * h / N; val y1 = maxOf(y0 + 1, (ty + 1) * h / N)
            var s = 0; var c = 0
            var yy = y0
            while (yy < y1) { var xx = x0; while (xx < x1) { s += y[yy * w + xx].toInt() and 255; c++; xx += 2 }; yy += 2 }
            out[ty * N + tx] = if (c == 0) 0f else s.toFloat() / c
        }
        return out
    }

    fun meanAbsDiff(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += kotlin.math.abs(a[i] - b[i]); return s / a.size }

    /** Küçük görüntünün standart sapması; düzgün/boş yüzeylerde düşüktür. */
    fun contrast(a: FloatArray): Float { val m = a.average().toFloat(); var s = 0.0; for (v in a) s += (v - m) * (v - m); return sqrt(s / a.size).toFloat() }
}
