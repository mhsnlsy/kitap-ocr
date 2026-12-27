package tr.kitapocr.core

/**
 * Sayfa yönü bulma: fotoğraf yan ya da ters çekilmişse OCR çöp üretir. Önce tespit kutularının uzanımından (dikey mi yatay mı)
 * 90° ekseni, sonra tanıma güveninden 180° ayrımı yapılır. Ek model gerekmez.
 */
object Orientation {
    /** Saat yönünde [quarters]×90° döndürülmüş kopya. */
    fun rotateCw(img: RasterImage, quarters: Int): RasterImage {
        var cur = img
        repeat(((quarters % 4) + 4) % 4) {
            val w = cur.width; val h = cur.height
            val out = ByteArray(cur.rgb.size)
            for (y in 0 until h) for (x in 0 until w) {
                val s = (y * w + x) * 3; val d = (x * h + (h - 1 - y)) * 3
                out[d] = cur.rgb[s]; out[d + 1] = cur.rgb[s + 1]; out[d + 2] = cur.rgb[s + 2]
            }
            cur = RasterImage(h, w, out)
        }
        return cur
    }

    private fun score(r: List<PaddleOcr.WordPart>): Double {
        val chars = r.sumOf { it.text.length }
        if (chars < 8) return 0.0
        return r.sumOf { it.conf.toDouble() * it.text.length } / chars
    }

    /** Dikey çizgi alanı / toplam çizgi alanı; > 0,5 ise sayfa yan dönük. */
    fun verticalFraction(boxes: List<PaddleOcr.RotBox>): Double {
        var v = 0.0; var hz = 0.0
        for (b in boxes) {
            val a = (b.w * b.h).toDouble()
            when {
                b.h > b.w * 1.3 -> v += a
                b.w > b.h * 1.3 -> hz += a
            }
        }
        return if (v + hz == 0.0) 0.0 else v / (v + hz)
    }

    class Result(val quarters: Int, val score: Double, val tried: Map<Int, Double>)

    /**
     * Sayfayı dik hâle getirmek için saat yönünde gereken çeyrek dönüş sayısı (0..3). [img] ~1600 px uzun kenar önerilir.
     * Tüm sayfa değil, en geniş [sample] satır okunur. Kanıt zayıfsa (az yazı, düşük güven) sayfaya dokunulmaz.
     */
    fun detect(ocr: PaddleOcr, img: RasterImage, good: Double = 0.85, sample: Int = 12): Result {
        val tried = LinkedHashMap<Int, Double>()
        val base = ocr.detect(img)
        fun s(q: Int): Double = tried.getOrPut(q) {
            val r = rotateCw(img, q)
            score(ocr.readSample(r, if (q == 0) base else ocr.detect(r), sample))
        }
        val first = if (verticalFraction(base) > 0.5) 1 else 0
        val a = s(first)
        if (a >= good) return Result(first, a, tried)
        val b = s((first + 2) % 4)
        var best = if (b > a + 0.03) (first + 2) % 4 else first
        if (maxOf(a, b) < 0.6) {
            // eksen tahmini yanlış olabilir: diğer çifti de dene
            val c = s((first + 1) % 4); val d = s((first + 3) % 4)
            val cand = listOf(first to a, (first + 2) % 4 to b, (first + 1) % 4 to c, (first + 3) % 4 to d)
            val top = cand.maxBy { it.second }
            if (top.second > maxOf(a, b) + 0.1) best = top.first
        }
        val sc = tried[best] ?: 0.0
        return if (sc < 0.6) Result(0, sc, tried) else Result(best, sc, tried)
    }
}
