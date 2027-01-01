package tr.kitapocr.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Metin tespit modelinin olasılık haritası (0..1). */
class TextMap(val width: Int, val height: Int, val prob: FloatArray)

/** Bir satır parçasının orta çizgisi: [x0]'dan başlayarak her sütunda y (görüntü pikseli, [step] aralıklı). */
class TextLine(val xs: FloatArray, val ys: FloatArray, val thick: Float) {
    val left get() = xs.first(); val right get() = xs.last()
    val midY: Float = ys.sorted()[ys.size / 2]
}

object LineTracer {
    /** Satırları harita bileşenlerinden izler; koordinatlar [imgW]×[imgH] görüntüsündedir. [short]: tek hecelik kırıntılar da gelir. */
    fun trace(m: TextMap, imgW: Int, imgH: Int, thresh: Float = 0.3f, short: Boolean = false): List<TextLine> {
        val w = m.width; val h = m.height; val sx = imgW.toFloat() / w; val sy = imgH.toFloat() / h
        val seen = BooleanArray(w * h); val stack = IntArray(w * h); val comp = IntArray(w * h)
        val sum = FloatArray(w); val wt = FloatArray(w); val cnt = IntArray(w)
        val out = ArrayList<TextLine>()
        for (s in 0 until w * h) {
            if (seen[s] || m.prob[s] <= thresh) continue
            var sp = 0; var n = 0; stack[sp++] = s; seen[s] = true
            var xa = w; var xb = -1
            while (sp > 0) {
                val p = stack[--sp]; comp[n++] = p; val y = p / w; val x = p - y * w
                if (x < xa) xa = x; if (x > xb) xb = x
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val q = ny * w + nx
                    if (!seen[q] && m.prob[q] > thresh) { seen[q] = true; stack[sp++] = q }
                }
            }
            val len = xb - xa + 1
            if (n < 20 || len < (if (short) 4 else 8)) continue
            for (x in xa..xb) { sum[x] = 0f; wt[x] = 0f; cnt[x] = 0 }
            for (k in 0 until n) { val p = comp[k]; val y = p / w; val x = p - y * w; sum[x] += y * m.prob[p]; wt[x] += m.prob[p]; cnt[x]++ }
            val thick = (xa..xb).map { cnt[it] }.sorted()[len / 2].toFloat()
            if (!short && len < 2.5f * thick) continue
            val xs = FloatArray(len); val ys = FloatArray(len)
            for (x in xa..xb) { xs[x - xa] = (x + 0.5f) * sx; ys[x - xa] = (sum[x] / wt[x] + 0.5f) * sy }
            out += TextLine(xs, ys, thick * sy)
        }
        return out
    }
}

/**
 * Fotoğraftan düz sayfa: çift sayfayı ayırma, kenardan giren parmağı silme ve kıvrık satırları düzleştirme.
 * Hepsi türev kopyaya uygulanır; özgün fotoğraf değişmez.
 */
object PagePrep {
    // ------------------------------------------------------------------ çift sayfa

    /** Kesim çizgisi: x = [a] + [b]·y (görüntü pikseli). */
    class Split(val a: Float, val b: Float) { fun at(y: Float) = a + b * y }

    private fun lum(img: RasterImage, x: Int, y: Int): Int {
        val i = (y * img.width + x) * 3
        return ((img.rgb[i].toInt() and 255) * 299 + (img.rgb[i + 1].toInt() and 255) * 587 + (img.rgb[i + 2].toInt() and 255) * 114) / 1000
    }

    /** Satırların üzerinde durduğu kâğıt alanının en/boy oranı; masa da kâğıt rengindeyse fotoğrafın oranına yaklaşır. */
    private fun paperAspect(img: RasterImage, lines: List<TextLine>): Float {
        val k = 320f / max(img.width, img.height); val w = max(8, (img.width * k).toInt()); val h = max(8, (img.height * k).toInt()); val s = img.resize(w, h); val n = w * h
        val r = FloatArray(n); val g = FloatArray(n); val y = FloatArray(n)
        for (i in 0 until n) { val a = s.rgb[i * 3].toInt() and 255; val b = s.rgb[i * 3 + 1].toInt() and 255; val c = s.rgb[i * 3 + 2].toInt() and 255; val t = a + b + c + 1f; r[i] = a / t; g[i] = b / t; y[i] = .299f * a + .587f * b + .114f * c }
        val pts = ArrayList<Int>()
        for (l in lines) for (q in l.xs.indices step 7) { val i = ((l.ys[q] + l.thick * 1.7f) * k).toInt().coerceIn(0, h - 1) * w + (l.xs[q] * k).toInt().coerceIn(0, w - 1); pts += i }
        val pr = pts.map { r[it] }.sorted()[pts.size / 2]; val pg = pts.map { g[it] }.sorted()[pts.size / 2]; val py = pts.map { y[it] }.sorted()[pts.size / 2]
        val ok = BooleanArray(n) { y[it] > py * 0.33f && abs(r[it] - pr) < 0.022f && abs(g[it] - pg) < 0.022f }; val on = BooleanArray(n); val st = IntArray(n); var sp = 0
        for (i in pts) if (ok[i] && !on[i]) { on[i] = true; st[sp++] = i }
        while (sp > 0) { val p = st[--sp]; val x = p % w; val yy = p / w
            for (dy in -2..2) for (dx in -2..2) { val nx = x + dx; val ny = yy + dy; if (nx in 0 until w && ny in 0 until h) { val q = ny * w + nx; if (ok[q] && !on[q]) { on[q] = true; st[sp++] = q } } } }
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>(); for (i in 0 until n) if (on[i]) { xs += i % w; ys += i / w }
        if (xs.size < n / 20) return img.width.toFloat() / img.height
        xs.sort(); ys.sort(); val e = xs.size / 100
        return (xs[xs.size - 1 - e] - xs[e] + 1f) / (ys[ys.size - 1 - e] - ys[e] + 1f)
    }

    /** Fotoğrafta yan yana iki sayfa varsa kesim çizgisi, yoksa null. Emin olunmayan görüntü bölünmez. */
    fun findSplit(img: RasterImage, map: TextMap): Split? {
        val W = img.width; val H = img.height
        val lines = LineTracer.trace(map, W, H)
        if (lines.size < 4) return null
        val ts = lines.map { it.thick }.sorted()[lines.size / 2]
        val use = lines.filter { it.thick in ts * 0.4f..ts * 3f }
        val left = use.minOf { it.left }; val right = use.maxOf { it.right }
        val top = use.minOf { it.midY }; val bot = use.maxOf { it.midY }
        val tw = right - left; val th = bot - top + 2 * ts
        val my = (top + bot) / 2
        // En geniş boş dikey şerit; hafif eğik fotoğraf için eğim de aranır
        val bins = 400; var best: FloatArray? = null
        for (k in -8..8) {
            val b = k * 0.008f; val cover = FloatArray(bins + 1)
            for (l in use) {
                val o = -b * (l.midY - my)
                val i0 = ((l.left + o - left) / tw * bins).toInt().coerceIn(0, bins); val i1 = ((l.right + o - left) / tw * bins).toInt().coerceIn(0, bins)
                for (i in i0..i1) cover[i] += 1f
            }
            val allow = use.size * 0.03f
            var i = 0
            while (i <= bins) {
                if (cover[i] > allow) { i++; continue }
                var j = i; while (j + 1 <= bins && cover[j + 1] <= allow) j++
                val mid = (i + j) / 2f / bins; val gw = (j - i + 1f) / bins
                if (i > 0 && j < bins && mid in 0.3f..0.7f && (best == null || gw > best[0] + 0.002f)) best = floatArrayOf(gw, left + mid * tw, b)
                i = j + 1
            }
        }
        /** Cilt gölgesi: [cx] çevresindeki en koyu şeridin iki yandaki kâğıda oranı ve yeri. */
        fun valley(cx: Float, b: Float, half: Float): Triple<Float, Float, Boolean> {
            val n = 61; val v = FloatArray(n)
            for (i in 0 until n) {
                val s = ArrayList<Int>(); val off = (i / (n - 1f) * 2 - 1) * half * 2
                for (r in 0 until 60) { val y = top + (bot - top) * r / 59f; val x = cx + b * (y - my) + off; if (x >= 1 && x < W - 1 && y >= 0 && y < H) s += lum(img, x.toInt(), y.toInt()) }
                v[i] = if (s.size < 20) 255f else s.sorted()[s.size * 3 / 4].toFloat()
            }
            val mid = (n / 4..n * 3 / 4).minByOrNull { v[it] }!!
            val l = (0 until max(1, mid - 4)).maxOf { v[it] }; val rr = (min(n - 1, mid + 4) until n).maxOf { v[it] }
            // cilt gölgesi geniştir; sütun arasındaki ince çizgi gölge sayılmaz
            val pl = max(1f, min(l, rr)); val soft = v[mid - 2] < pl * 0.93f && v[mid + 2] < pl * 0.93f
            return Triple(v[mid] / pl, cx + (mid / (n - 1f) * 2 - 1) * half * 2, soft)
        }
        best?.let { (gw, cx, b) ->
            val gapPx = gw * tw
            fun side(l: TextLine) = (l.left + l.right) / 2 - b * (l.midY - my) - cx
            val nl = use.count { side(it) < 0 }; val nr = use.size - nl
            val (dark, dx, soft) = valley(cx, b, max(gapPx / 2, ts * 2))
            val shaded = dark < 0.88f && soft
            val aspect = tw / max(th, 1f)
            // Tek sayfadaki iki sütun ya da tablo: kâğıt dikey, ortada cilt gölgesi yok
            val wideGap = gapPx > ts * 3.2f; val pa = paperAspect(img, use)
            val ok = nl >= 2 && nr >= 2 && wideGap && if (pa >= 1f) (aspect >= 0.95f && gw >= 0.07f) || (aspect >= 0.6f && shaded) else aspect >= 0.95f && shaded
            if (ok) { val x = if (shaded && abs(dx - cx) < gapPx / 2) dx else cx; return Split(x - b * my, b) }
        }
        // Bir yanı boş ya da resimli çift sayfa: metin tek yanda, ortada belirgin cilt gölgesi, fotoğraf yatay
        if (W > H * 1.15f && tw < W * 0.55f) {
            var pick: Triple<Float, Float, Boolean>? = null
            for (k in 0..8) { val cx = W * (0.38f + 0.03f * k); val v = valley(cx, 0f, W * 0.04f); if (pick == null || v.first < pick.first) pick = v }
            val p = pick!!
            if (p.first < 0.8f && p.third && p.second in W * 0.36f..W * 0.64f && (right < p.second || left > p.second)) return Split(p.second, 0f)
        }
        return null
    }

    /** Kullanıcı ayırmayı istedi ama aralık bulunamadı: ortaya en yakın koyu cilt çizgisi, o da yoksa tam orta. */
    fun middle(img: RasterImage): Split {
        val W = img.width; val H = img.height; val n = 41
        val v = FloatArray(n) { i -> val x = (W * (0.4f + 0.2f * i / (n - 1))).toInt(); val s = (0 until 80).map { lum(img, x, H / 10 + H * 8 / 10 * it / 80) }.sorted(); s[60].toFloat() }
        val m = v.indices.minByOrNull { v[it] }!!
        return Split(if (v[m] < v.sorted()[n / 2] * 0.88f) W * (0.4f + 0.2f * m / (n - 1)) else W / 2f, 0f)
    }

    /** Kesimin [right] yanındaki sayfa; eğik kesimin ötesinde kalan üçgen, kesim kenarının rengiyle doldurulur. */
    fun half(img: RasterImage, s: Split, right: Boolean): RasterImage {
        val W = img.width; val H = img.height
        val m = s.at(H / 2f).toInt().coerceIn(1, W - 2); val x0 = if (right) m else 0; val x1 = if (right) W else m + 1
        val out = img.crop(x0, 0, x1, H); val w = out.width
        for (y in 0 until H) {
            val c = (s.at(y.toFloat()).toInt() - x0).coerceIn(0, w - 1); val src = (y * w + c) * 3
            for (x in if (right) 0 until c else c + 1 until w) { val d = (y * w + x) * 3; out.rgb[d] = out.rgb[src]; out.rgb[d + 1] = out.rgb[src + 1]; out.rgb[d + 2] = out.rgb[src + 2] }
        }
        return out
    }

    // ------------------------------------------------------------------ yandaki sayfa

    /** Fotoğrafa yandan giren komşu sayfa: [split] çizgisinin [right] yanındaki sayfa okunacak olandır. */
    class Neighbour(val split: Split, val right: Boolean)

    /**
     * Tek sayfa çekilirken kenardan görünen komşu sayfanın satır uçlarını bulur. Kırıntılar fotoğrafın kenarında kesilir ve asıl metinden
     * boş bir şeritle ayrılır; kenar notu, madde numarası ve tablo sütunu kenara değmediği için korunur. Emin olunmazsa boş döner.
     */
    fun findNeighbours(img: RasterImage, map: TextMap): List<Neighbour> {
        val W = img.width; val H = img.height
        val all = LineTracer.trace(map, W, H, short = true); val long = all.filter { it.right - it.left > W * 0.25f }
        if (long.size < 4) return emptyList()
        val ts = long.map { it.thick }.sorted()[long.size / 2]; val use = all.filter { it.thick in ts * 0.35f..ts * 3f }
        return listOf(true, false).mapNotNull { r -> neighbour(use, ts, W, H, r)?.let { Neighbour(it, r) } }
    }

    private fun neighbour(use: List<TextLine>, ts: Float, W: Int, H: Int, right: Boolean): Split? {
        // Sağdaki komşu için görüntü aynadan okunur: kırıntı hep solda
        class L(val a: Float, val b: Float, val y: Float, val ya: Float, val yb: Float)
        val ls = use.map { if (right) L(it.left, it.right, it.midY, it.ys.first(), it.ys.last()) else L(W - it.right, W - it.left, it.midY, it.ys.last(), it.ys.first()) }
        val my = H / 2f; val step = max(2f, ts / 6); val n = (W * 0.45f / step).toInt()
        var best: FloatArray? = null
        for (k in -16..16) {
            val s = k * 0.01f; val cover = IntArray(n + 1)
            for (l in ls) { // her uç kendi yüksekliğinde, çizgiye göre kaydırılmış
                val a = l.a - s * (l.ya - my); val b = l.b - s * (l.yb - my)
                for (i in max(0, (a / step).toInt())..min(n, (b / step).toInt())) cover[i]++
            }
            val allow = max(1, ls.size / 25); var i = 0
            while (i <= n) {
                if (cover[i] > allow) { i++; continue }
                var j = i; while (j < n && cover[j + 1] <= allow) j++
                if (i > 0 && j < n) {
                    val w = (j - i + 1) * step; val x = (i + j + 1) / 2f * step
                    val strip = ls.filter { it.b - s * (it.yb - my) < x }; val body = ls.filter { it.a - s * (it.ya - my) >= x }
                    if (w >= ts * 0.8f && strip.size >= 4 && body.size >= 4) {
                        val cut = strip.count { it.a <= ts * 1.3f }; val sw = strip.map { it.b - it.a }.sorted().let { it[it.size * 3 / 4] }; val bw = body.map { it.b - it.a }.sorted().let { it[it.size * 3 / 4] }
                        val sh = strip.maxOf { it.y } - strip.minOf { it.y }; val bh = body.maxOf { it.y } - body.minOf { it.y }
                        if (cut >= strip.size * 0.6f && cut >= 4 && sw < bw * (if (cut >= strip.size * 0.8f) 0.78f else 0.6f) && sh >= bh * 0.12f && (best == null || w > best[0])) best = floatArrayOf(w, x, s)
                    }
                }
                i = j + 1
            }
        }
        val (_, x, s) = best ?: return null
        return if (right) Split(x - s * my, s) else Split(W - x + s * my, -s)
    }

    /** Komşu sayfaları atar: çizginin ötesi kesilir, eğik kalan üçgen cilt kenarının rengiyle doldurulur. Asıl sayfadan hiçbir şey kesilmez. */
    fun dropNeighbours(img: RasterImage, map: TextMap): RasterImage = findNeighbours(img, map).fold(img to 0) { (cur, off), nb ->
        val s = Split(nb.split.a - off, nb.split.b); val w = cur.width; val h = cur.height; val e = listOf(s.at(0f), s.at(h - 1f))
        val x0 = if (nb.right) e.min().toInt().coerceIn(0, w - 2) else 0; val x1 = if (nb.right) w else e.max().toInt().coerceIn(1, w - 1) + 1
        val out = cur.crop(x0, 0, x1, h); val ow = out.width
        for (y in 0 until h) {
            val c = (s.at(y.toFloat()).toInt() - x0).coerceIn(0, ow - 1); val src = (y * ow + c) * 3
            for (x in if (nb.right) 0 until c else c + 1 until ow) { val d = (y * ow + x) * 3; for (q in 0..2) out.rgb[d + q] = out.rgb[src + q] }
        }
        out to off + x0
    }.first

    // ------------------------------------------------------------------ birleşik temizlik

    class Result(val image: RasterImage, val flattened: Boolean, val fingers: Int, val fingerOnText: Boolean, val curve: Float)

    /** [remap]: temizlenmiş görüntünün tespit haritası. Köşesi kalkan sayfada ilk düzleştirmeden artan bükülme ikinci geçişte giderilir. */
    fun clean(img: RasterImage, map: TextMap, dewarp: Boolean = true, finger: Boolean = true, remap: ((RasterImage) -> TextMap)? = null): Result {
        val lines = LineTracer.trace(map, img.width, img.height)
        val f = if (finger) FingerRemover.remove(img, lines) else FingerRemover.Out(img, 0, false)
        val w = if (dewarp) Dewarp.fit(lines, img.width, img.height) else null
        var out = if (w != null) w.apply(f.image) else f.image; var flat = w != null; var curve = w?.curve ?: 0f
        if (dewarp && remap != null && out !== img) {
            val again = LineTracer.trace(remap(out), out.width, out.height)
            Dewarp.fit(again, out.width, out.height)?.let { out = it.apply(out); flat = true; curve = max(curve, it.curve) }
        }
        return Result(out, flat, f.count, f.onText, curve)
    }
}

/** Satır eğrilerine silindirik sayfa modeli uydurup görüntüyü düzleştirir. */
class Dewarp private constructor(
    private val W: Int, private val H: Int, private val xa: Float, private val xb: Float, private val ym: Float, private val yh: Float,
    private val c: Array<DoubleArray>, private val le: FloatArray, private val re: FloatArray, private val uOf: FloatArray, val outW: Int,
    /** En büyük satır sapması / satır yüksekliği */
    val curve: Float,
) {
    private fun f(x: Float, t: Float): Float = eval(c, x, t, xa, xb, ym, yh)

    /** Düz (X, T) noktasının özgün görüntüdeki yeri. */
    private fun source(X: Float, T: Float, out: FloatArray, o: Int) {
        // uOf: özgün x sütununun düz x'i (artan); tersini ara
        var lo = 0; var hi = uOf.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (uOf[m] <= X) lo = m else hi = m }
        val d = uOf[hi] - uOf[lo]; val xm = lo + if (d > 1e-6f) (X - uOf[lo]) / d else 0f
        val t = T - ym
        val L = le[0] + le[1] * t; val R = re[0] + re[1] * t
        val x = L + (xm - le[0]) / (re[0] - le[0]) * (R - L)
        out[o] = x; out[o + 1] = T + f(x, T)
    }

    fun apply(img: RasterImage): RasterImage {
        val g = 16; val gw = outW / g + 2; val gh = H / g + 2
        val grid = FloatArray(gw * gh * 2)
        parallelFor(gh) { j -> for (i in 0 until gw) source(i * g.toFloat(), j * g.toFloat(), grid, (j * gw + i) * 2) }
        val out = ByteArray(outW * H * 3); val src = img.rgb; val w = img.width; val h = img.height
        parallelFor(H) { y ->
            val j = y / g; val fy = (y - j * g) / g.toFloat(); val wx = FloatArray(4); val wy = FloatArray(4)
            for (x in 0 until outW) {
                val i = x / g; val fx = (x - i * g) / g.toFloat(); val p = (j * gw + i) * 2; val q = p + gw * 2
                val sx = ((grid[p] * (1 - fx) + grid[p + 2] * fx) * (1 - fy) + (grid[q] * (1 - fx) + grid[q + 2] * fx) * fy).coerceIn(0f, w - 1f)
                val sy = ((grid[p + 1] * (1 - fx) + grid[p + 3] * fx) * (1 - fy) + (grid[q + 1] * (1 - fx) + grid[q + 3] * fx) * fy).coerceIn(0f, h - 1f)
                val ix = sx.toInt(); val iy = sy.toInt(); cubic(sx - ix, wx); cubic(sy - iy, wy)
                var r = 0f; var gg = 0f; var b = 0f
                for (n in 0..3) {
                    val yy = (iy + n - 1).coerceIn(0, h - 1) * w; var rr = 0f; var g2 = 0f; var bb = 0f
                    for (m in 0..3) { val s = (yy + (ix + m - 1).coerceIn(0, w - 1)) * 3; rr += wx[m] * (src[s].toInt() and 255); g2 += wx[m] * (src[s + 1].toInt() and 255); bb += wx[m] * (src[s + 2].toInt() and 255) }
                    r += wy[n] * rr; gg += wy[n] * g2; b += wy[n] * bb
                }
                val o = (y * outW + x) * 3
                out[o] = (r + .5f).toInt().coerceIn(0, 255).toByte(); out[o + 1] = (gg + .5f).toInt().coerceIn(0, 255).toByte(); out[o + 2] = (b + .5f).toInt().coerceIn(0, 255).toByte()
            }
        }
        return RasterImage(outW, H, out)
    }

    companion object {
        private const val K = 11 // x boyunca düğüm sayısı
        private const val J = 3 // t'nin 0., 1., 2. kuvvetleri

        internal fun cubic(t: Float, w: FloatArray) {
            w[0] = ((-0.5f * t + 1f) * t - 0.5f) * t; w[1] = (1.5f * t - 2.5f) * t * t + 1f; w[2] = ((-1.5f * t + 2f) * t + 0.5f) * t; w[3] = (0.5f * t - 0.5f) * t * t
        }

        /** Tekdüze kübik B-spline ağırlıkları; aralık dışında uç eğimiyle sürer. */
        private fun basis(x: Float, xa: Float, xb: Float, w: DoubleArray): Int {
            val seg = K - 3; val u = ((x - xa) / (xb - xa) * seg).toDouble()
            val i = u.toInt().coerceIn(0, seg - 1); val uc = u.coerceIn(0.0, seg.toDouble()); val t = uc - i; val e = u - uc
            val a = 1 - t
            w[0] = a * a * a / 6 - e * a * a / 2; w[1] = (3 * t * t * t - 6 * t * t + 4) / 6 + e * (9 * t * t - 12 * t) / 6
            w[2] = (-3 * t * t * t + 3 * t * t + 3 * t + 1) / 6 + e * (-9 * t * t + 6 * t + 3) / 6; w[3] = t * t * t / 6 + e * t * t / 2
            return i
        }

        private fun eval(c: Array<DoubleArray>, x: Float, t: Float, xa: Float, xb: Float, ym: Float, yh: Float): Float {
            val w = DoubleArray(4); val m = (xb - xa) * 0.12f; val i = basis(x.coerceIn(xa - m, xb + m), xa, xb, w)
            val tau = ((t - ym) / yh).toDouble().coerceIn(-1.25, 1.25)
            var s = 0.0; for (k in 0..3) s += w[k] * (c[0][i + k] + tau * (c[1][i + k] + tau * c[2][i + k]))
            return s.toFloat()
        }

        private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? { // Cholesky
            val n = b.size
            for (j in 0 until n) {
                var d = a[j][j]; for (k in 0 until j) d -= a[j][k] * a[j][k]
                if (d <= 1e-12) return null
                a[j][j] = sqrt(d)
                for (i in j + 1 until n) { var s = a[i][j]; for (k in 0 until j) s -= a[i][k] * a[j][k]; a[i][j] = s / a[j][j] }
            }
            for (i in 0 until n) { var s = b[i]; for (k in 0 until i) s -= a[i][k] * b[k]; b[i] = s / a[i][i] }
            for (i in n - 1 downTo 0) { var s = b[i]; for (k in i + 1 until n) s -= a[k][i] * b[k]; b[i] = s / a[i][i] }
            return b
        }

        /** Satır başları (ya da sonları) için sağlam doğru: en çok satırın hizalandığı kenar. */
        private fun edge(pts: List<FloatArray>, tol: Float, slopeMid: Float): FloatArray? {
            var best: FloatArray? = null; var bn = 0
            for (i in pts.indices) for (j in i + 1 until pts.size) {
                val dt = pts[j][1] - pts[i][1]; if (abs(dt) < tol * 6) continue
                val b = (pts[j][0] - pts[i][0]) / dt; if (abs(b - slopeMid) > 0.10f) continue
                val a = pts[i][0] - b * pts[i][1]; val n = pts.count { abs(it[0] - a - b * it[1]) < tol }
                if (n > bn) { bn = n; best = floatArrayOf(a, b) }
            }
            val e = best ?: return null
            if (bn < max(4, (pts.size * 0.35f).roundToInt())) return null
            val inl = pts.filter { abs(it[0] - e[0] - e[1] * it[1]) < tol }
            val mt = inl.map { it[1] }.average(); val mx = inl.map { it[0] }.average()
            val den = inl.sumOf { (it[1] - mt) * (it[1] - mt) }; if (den < 1) return e
            val b = inl.sumOf { (it[1] - mt) * (it[0] - mx) } / den
            return floatArrayOf((mx - b * mt).toFloat(), b.toFloat())
        }

        /** Sayfa zaten düzse, satır azsa ya da model satırlara uymuyorsa null: görüntüye dokunulmaz. */
        fun fit(all: List<TextLine>, W: Int, H: Int): Dewarp? {
            if (all.size < 4) return null
            val th = all.map { it.thick }.sorted()[all.size / 2]
            val lines = all.filter { it.thick in th * 0.5f..th * 2f && it.right - it.left > th * 5 }
            if (lines.size < 4) return null
            val xa = lines.minOf { it.left }; val xb = lines.maxOf { it.right }
            if (xb - xa < W * 0.3f || lines.count { it.right - it.left > (xb - xa) * 0.5f } < 3) return null
            val ya = lines.minOf { it.midY }; val yb = lines.maxOf { it.midY }; val ym = (ya + yb) / 2; val yh = max((yb - ya) / 2, th * 3)
            val n = lines.size; val N = n + K * J; val step = (xb - xa) / 70
            class S(val l: Int, val x: Float, val y: Float, val i: Int, val w: DoubleArray)
            val smp = ArrayList<S>()
            lines.forEachIndexed { li, l ->
                // uçlardaki yarım harfler merkezi kaydırır
                var x = l.left + th * 0.4f; val px = (l.right - l.left) / (l.xs.size - 1)
                while (x <= l.right - th * 0.4f) {
                    val r = max(1, (th / px).toInt()); val c = ((x - l.left) / px).toInt(); var s = 0f; var m = 0
                    for (q in max(0, c - r)..min(l.ys.size - 1, c + r)) { s += l.ys[q]; m++ }
                    val w = DoubleArray(4); val i = basis(x, xa, xb, w); smp += S(li, x, s / m, i, w); x += step
                }
            }
            if (smp.size < 60) return null
            val t = DoubleArray(n) { lines[it].midY.toDouble() }; val c = Array(J) { DoubleArray(K) }
            val rw = DoubleArray(smp.size) { 1.0 }
            // dayanak sütunu: en çok satırın geçtiği yer
            val xref = (0..20).map { xa + (xb - xa) * (0.2f + 0.03f * it) }.maxByOrNull { x -> lines.count { it.left < x && it.right > x } }!!
            val wr = DoubleArray(4); val ir = basis(xref, xa, xb, wr)
            for (iter in 0 until 7) {
                val a = Array(N) { DoubleArray(N) }; val b = DoubleArray(N)
                val idx = IntArray(1 + 4 * J); val v = DoubleArray(1 + 4 * J)
                smp.forEachIndexed { si, s ->
                    val tau = (t[s.l] - ym) / yh; idx[0] = s.l; v[0] = 1.0; var o = 1; var p = 1.0
                    for (j in 0 until J) { for (k in 0..3) { idx[o] = n + j * K + s.i + k; v[o] = s.w[k] * p; o++ }; p *= tau }
                    for (q in 0 until o) { b[idx[q]] += rw[si] * v[q] * s.y; for (r in 0 until o) a[idx[q]][idx[r]] += rw[si] * v[q] * v[r] }
                }
                val sw = smp.size.toDouble()
                for (j in 0 until J) {
                    // eğrilik cezası (düzgünlük), 2. kuvvette daha sıkı; dayanakta f = 0
                    val lam = sw * doubleArrayOf(3e-5, 1e-4, 3e-3)[j]
                    for (k in 0 until K - 2) { val q = intArrayOf(k, k + 1, k + 2); val d = doubleArrayOf(1.0, -2.0, 1.0); for (e in 0..2) for (g in 0..2) a[n + j * K + q[e]][n + j * K + q[g]] += lam * d[e] * d[g] }
                    for (k in 0 until K) a[n + j * K + k][n + j * K + k] += sw * doubleArrayOf(1e-8, 1e-6, 1e-4)[j]
                    for (e in 0..3) for (g in 0..3) a[n + j * K + ir + e][n + j * K + ir + g] += sw * wr[e] * wr[g]
                }
                for (i in 0 until n) a[i][i] += 1e-9
                val s = solve(a, b) ?: return null
                for (i in 0 until n) t[i] = s[i]; for (j in 0 until J) for (k in 0 until K) c[j][k] = s[n + j * K + k]
                val sc = th * 0.12
                smp.forEachIndexed { si, q -> val r = q.y - t[q.l] - eval(c, q.x, t[q.l].toFloat(), xa, xb, ym, yh); rw[si] = 1 / (1 + (r / sc) * (r / sc)) }
            }
            // uyum: satırların çoğu modele oturmalı
            val res = smp.map { abs(it.y - t[it.l] - eval(c, it.x, t[it.l].toFloat(), xa, xb, ym, yh)) }.sorted()
            if (res[res.size * 8 / 10] > th * 0.3) return null
            var mx = 0f; for (l in lines.indices) { var lo = 1e9f; var hi = -1e9f; for (q in 0..20) { val x = lines[l].left + (lines[l].right - lines[l].left) * q / 20; val v = eval(c, x, t[l].toFloat(), xa, xb, ym, yh); lo = min(lo, v); hi = max(hi, v) }; mx = max(mx, hi - lo) }
            if (mx < th * 0.35f) return null
            // katlanma olmamalı
            for (i in 0..30) for (j in -10..9) {
                val x = xa + (xb - xa) * i / 30; val t0 = ym + yh * j / 10; val d = yh / 10
                if (d + eval(c, x, t0 + d, xa, xb, ym, yh) - eval(c, x, t0, xa, xb, ym, yh) < d * 0.5f) return null
            }
            // kenarlar: fotoğraf eğikse sol/sağ hizayı da dikleştir
            val slope = -(eval(c, xa + (xb - xa) * .75f, ym, xa, xb, ym, yh) - eval(c, xa + (xb - xa) * .25f, ym, xa, xb, ym, yh)) / ((xb - xa) / 2)
            val ty = { i: Int -> (t[i] - ym).toFloat() }
            val eL = edge(lines.indices.map { floatArrayOf(lines[it].left, ty(it)) }, th * 0.6f, slope); val eR = edge(lines.indices.map { floatArrayOf(lines[it].right, ty(it)) }, th * 0.6f, slope)
            val bL = eL?.get(1) ?: eR?.get(1) ?: slope; val bR = eR?.get(1) ?: bL
            val le = floatArrayOf(eL?.get(0) ?: xa, bL); val re = floatArrayOf(eR?.get(0) ?: xb, bR)
            if (re[0] - le[0] < W * 0.2f) { le[0] = xa; re[0] = xb }
            // Ciltte yandan görünen harfler daralır: dikey ölçekten derinliği, derinlikten yay uzunluğunu kestir
            val cam = 0.8f * max(W, H); val px = W / 2f; val uOf = FloatArray(W + 1)
            fun zeta(x: Float): Float { val g = (eval(c, x, ym + yh * .5f, xa, xb, ym, yh) - eval(c, x, ym - yh * .5f, xa, xb, ym, yh)) / yh; return 1 / (1 + g).coerceIn(0.5f, 1.6f) - 1 }
            val ds = FloatArray(W); val hs = max(4f, (xb - xa) * 0.02f)
            for (x in 0 until W) {
                val xc = x.toFloat().coerceIn(xa, xb); val z = zeta(xc); val dz = (zeta(xc + hs) - zeta(xc - hs)) / (2 * hs)
                val dx = 1 + z + (xc - px) * dz; ds[x] = sqrt(dx * dx + (cam * dz) * (cam * dz)).coerceIn(0.8f, 1.8f)
            }
            for (x in 0 until W) uOf[x + 1] = uOf[x] + ds[x]
            return Dewarp(W, H, xa, xb, ym, yh, c, le, re, uOf, uOf[W].roundToInt().coerceIn(W / 2, W * 2), mx / th)
        }
    }
}

/** Sayfa kenarından içeri giren parmağı bulur ve çevresindeki kâğıt rengiyle kapatır. */
object FingerRemover {
    class Out(val image: RasterImage, val count: Int, val onText: Boolean)

    /** Kareli Öklid uzaklığı: her pikselden en yakın [on] pikseline (Felzenszwalb–Huttenlocher). */
    private fun dist2(on: BooleanArray, w: Int, h: Int): FloatArray {
        val inf = 1e12f; val d = FloatArray(w * h) { if (on[it]) 0f else inf }; val m = max(w, h)
        val f = FloatArray(m); val v = IntArray(m); val z = FloatArray(m + 1)
        fun pass(n: Int, get: (Int) -> Int) {
            for (i in 0 until n) f[i] = d[get(i)]
            var k = 0; v[0] = 0; z[0] = -inf; z[1] = inf
            for (q in 1 until n) {
                var s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2 * v[k])
                while (k > 0 && s <= z[k]) { k--; s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2 * v[k]) }
                if (s <= z[k]) { v[k] = q; z[k + 1] = inf } else { k++; v[k] = q; z[k] = s; z[k + 1] = inf }
            }
            k = 0
            for (q in 0 until n) { while (z[k + 1] < q) k++; d[get(q)] = (q - v[k]).toFloat() * (q - v[k]) + f[v[k]] }
        }
        for (x in 0 until w) pass(h) { it * w + x }
        for (y in 0 until h) pass(w) { y * w + it }
        return d
    }
    private fun dilate(a: BooleanArray, w: Int, h: Int, r: Float): BooleanArray { val d = dist2(a, w, h); return BooleanArray(a.size) { d[it] <= r * r } }
    private fun erode(a: BooleanArray, w: Int, h: Int, r: Float): BooleanArray { val d = dist2(BooleanArray(a.size) { !a[it] }, w, h); return BooleanArray(a.size) { d[it] > r * r } }

    /** Kapama; çerçeve dışı, kenar pikselinin devamı sayılır (masa masa, kâğıt kâğıt olarak sürer). */
    private fun close(a: BooleanArray, w: Int, h: Int, r: Float): BooleanArray {
        val p = r.toInt() + 2; val W = w + 2 * p; val H = h + 2 * p
        val b = BooleanArray(W * H) { a[(it / W - p).coerceIn(0, h - 1) * w + (it % W - p).coerceIn(0, w - 1)] }
        val c = erode(dilate(b, W, H, r), W, H, r)
        return BooleanArray(w * h) { c[(it / w + p) * W + it % w + p] || a[it] }
    }

    fun remove(img: RasterImage, lines: List<TextLine>): Out {
        val none = Out(img, 0, false)
        if (lines.size < 3) return none
        val k = 640f / max(img.width, img.height); if (k >= 1f) return none
        val w = (img.width * k).roundToInt(); val h = (img.height * k).roundToInt(); val s = img.resize(w, h); val n = w * h
        val R = FloatArray(n); val G = FloatArray(n); val Y = FloatArray(n)
        for (i in 0 until n) {
            val r = s.rgb[i * 3].toInt() and 255; val g = s.rgb[i * 3 + 1].toInt() and 255; val b = s.rgb[i * 3 + 2].toInt() and 255; val t = (r + g + b + 1).toFloat()
            R[i] = r / t; G[i] = g / t; Y[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }
        // kâğıt rengi: satırların hemen üst/altındaki açık pikseller
        val sr = ArrayList<Float>(); val sg = ArrayList<Float>(); val sy = ArrayList<Float>()
        for (l in lines) for (q in l.xs.indices step 9) for (o in floatArrayOf(-1.1f, 1.1f)) {
            val x = (l.xs[q] * k).toInt(); val y = ((l.ys[q] + o * l.thick * 1.6f) * k).toInt()
            if (x in 0 until w && y in 0 until h) { val i = y * w + x; sr += R[i]; sg += G[i]; sy += Y[i] }
        }
        if (sr.size < 30) return none
        val pr = sr.sorted()[sr.size / 2]; val pg = sg.sorted()[sg.size / 2]; val py = sy.sorted()[sy.size / 2]
        val skin = BooleanArray(n) { val dr = R[it] - pr; dr > 0.022f && G[it] - pg < -0.004f && dr < 0.22f && Y[it] > py * 0.22f }
        val th = lines.map { it.thick }.sorted()[lines.size / 2] * k
        // Metin kapatılarak (küçük kapama) kâğıt alanı; sonra metin satırlarına bağlı parça = sayfa
        var paper = BooleanArray(n) { !skin[it] && Y[it] > py * 0.3f && abs(R[it] - pr) < 0.022f && abs(G[it] - pg) < 0.022f }
        paper = erode(dilate(paper, w, h, th * 0.9f), w, h, th * 0.9f)
        for (i in 0 until n) if (skin[i]) paper[i] = false
        val page = BooleanArray(n); val st = IntArray(n); var sp = 0
        for (l in lines) for (q in l.xs.indices step 5) { val i = (l.ys[q] * k).toInt().coerceIn(0, h - 1) * w + (l.xs[q] * k).toInt().coerceIn(0, w - 1); if (paper[i] && !page[i]) { page[i] = true; st[sp++] = i } }
        while (sp > 0) { val p = st[--sp]; val x = p % w
            fun go(q: Int) { if (paper[q] && !page[q]) { page[q] = true; st[sp++] = q } }
            if (x > 0) go(p - 1); if (x < w - 1) go(p + 1); if (p >= w) go(p - w); if (p < n - w) go(p + w) }
        val area = page.count { it }; if (area < n / 12) return none
        var x0 = w; var x1 = 0; for (i in 0 until n) if (page[i]) { val x = i % w; if (x < x0) x0 = x; if (x > x1) x1 = x }
        // Büyük kapama düz kenarı genişletmez, parmağın açtığı girintiyi doldurur
        val r = (x1 - x0) * 0.13f
        val hull = close(page, w, h, r)
        val cand = BooleanArray(n) { hull[it] && !page[it] && skin[it] }
        val seen = BooleanArray(n); val mask = BooleanArray(n); var count = 0
        val minD = max(3f, (x1 - x0) * 0.016f); val inner = dist2(BooleanArray(n) { !hull[it] }, w, h)
        for (i0 in 0 until n) if (cand[i0] && !seen[i0]) {
            sp = 0; st[sp++] = i0; seen[i0] = true; val comp = ArrayList<Int>(); var edge = false; var deep = 0f
            while (sp > 0) {
                val p = st[--sp]; comp += p; val x = p % w; val y = p / w; deep = max(deep, inner[p])
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) edge = true
                for (q in intArrayOf(if (x > 0) p - 1 else p, if (x < w - 1) p + 1 else p, if (y > 0) p - w else p, if (y < h - 1) p + w else p)) {
                    if (!hull[q] ) edge = true
                    if (cand[q] && !seen[q]) { seen[q] = true; st[sp++] = q }
                }
            }
            // ince artık (masa şeridi), sayfanın içindeki renkli resim ve çok büyük alan parmak değildir
            if (!edge || deep < minD * minD || comp.size > area * 0.07f || comp.size < minD * minD) continue
            count++; for (p in comp) mask[p] = true
        }
        if (count == 0) return none
        // Tespit modelinin yazı gördüğü yer parmak değildir: objektife yakın parmağın kâğıda vuran sıcak ışığı ten renginde görünür ama altındaki yazı okunur
        val text = BooleanArray(n)
        for (l in lines) {
            val e = l.thick * k * 0.8f; val up = l.thick * k * 1.15f + 1; val a = (l.left * k - e).toInt().coerceIn(0, w - 1); val b = (l.right * k + e).toInt().coerceIn(0, w - 1); val px = (l.right - l.left) / max(1, l.xs.size - 1)
            for (x in a..b) { val c = l.ys[(((x + .5f) / k - l.left) / px).toInt().coerceIn(0, l.ys.size - 1)] * k
                for (y in (c - up).toInt().coerceIn(0, h - 1)..(c + up).toInt().coerceIn(0, h - 1)) text[y * w + x] = true }
        }
        for (i in 0 until n) if (text[i]) mask[i] = false
        // tırnak/parlama boşlukları ve parmağın kenar gölgesi
        val fill = dilate(mask, w, h, max(3f, (x1 - x0) * 0.022f)); for (i in 0 until n) if (!hull[i] || text[i]) fill[i] = false
        // kâğıt yüzeyi: maskesiz açık piksellerden kaba-ince doldurma
        val good = BooleanArray(n) { page[it] && !fill[it] && Y[it] > py * 0.35f }
        val near = dilate(BooleanArray(n) { page[it] && Y[it] < localMax(Y, it, w, h) * 0.86f }, w, h, 1.5f)
        val bg = surface(s, BooleanArray(n) { good[it] && !near[it] }, w, h)
        val soft = dist2(BooleanArray(n) { !fill[it] }, w, h)
        val out = img.rgb.copyOf(); val W = img.width; val H = img.height; val rnd = kotlin.random.Random(7)
        for (y in 0 until H) { val fy = ((y + .5f) * k - .5f).coerceIn(0f, h - 1.001f); val iy = fy.toInt(); val ay = fy - iy
            for (x in 0 until W) {
                val fx = ((x + .5f) * k - .5f).coerceIn(0f, w - 1.001f); val ix = fx.toInt(); val i = iy * w + ix
                if (!fill[i] && !fill[i + 1] && !fill[i + w] && !fill[i + w + 1]) continue
                val ax = fx - ix
                fun li(a: FloatArray, m: Int, c: Int) = (a[i * m + c] * (1 - ax) + a[(i + 1) * m + c] * ax) * (1 - ay) + (a[(i + w) * m + c] * (1 - ax) + a[(i + w + 1) * m + c] * ax) * ay
                val al = (sqrt(li(soft, 1, 0)) / 2f).coerceIn(0f, 1f); val o = (y * W + x) * 3; val g = (rnd.nextFloat() + rnd.nextFloat() + rnd.nextFloat() - 1.5f) * 3f
                for (c in 0..2) out[o + c] = ((out[o + c].toInt() and 255) * (1 - al) + (li(bg, 3, c) + g) * al + .5f).toInt().coerceIn(0, 255).toByte()
            } }
        // Parmak yazı bloğunun içine giriyorsa altındaki metin okunamaz
        val L = lines.map { it.left }.sorted()[lines.size / 5] * k; val Rr = lines.map { it.right }.sorted()[lines.size * 4 / 5] * k
        val T = lines.minOf { it.midY } * k; val B = lines.maxOf { it.midY } * k
        val clear = dist2(text, w, h); val far = 2.25f * th * th // satır araları kapanmış yazı sayılmaz
        var hit = 0; for (i in 0 until n) if (mask[i] && clear[i] > far) { val x = i % w; val y = i / w; if (x > L + th && x < Rr - th && y > T - th && y < B + th) hit++ }
        return Out(RasterImage(W, H, out), count, hit > th * th * 1.5f)
    }

    private fun localMax(a: FloatArray, i: Int, w: Int, h: Int): Float {
        val x = i % w; val y = i / w; var m = 0f
        for (dy in -3..3) for (dx in -3..3) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) m = max(m, a[yy * w + xx]) }
        return m
    }

    /** Boşlukları komşu piksellerden dolduran piramit (push–pull). */
    private fun surface(s: RasterImage, ok: BooleanArray, w: Int, h: Int): FloatArray {
        class L(val w: Int, val h: Int, val v: FloatArray, val a: FloatArray)
        val lv = ArrayList<L>(); lv += L(w, h, FloatArray(w * h * 3) { if (ok[it / 3]) (s.rgb[it].toInt() and 255).toFloat() else 0f }, FloatArray(w * h) { if (ok[it]) 1f else 0f })
        while (min(lv.last().w, lv.last().h) > 2) {
            val p = lv.last(); val nw = (p.w + 1) / 2; val nh = (p.h + 1) / 2; val v = FloatArray(nw * nh * 3); val a = FloatArray(nw * nh)
            for (y in 0 until p.h) for (x in 0 until p.w) { val i = y * p.w + x; val j = (y / 2) * nw + x / 2; val m = p.a[i]; if (m > 0) { a[j] += m; for (c in 0..2) v[j * 3 + c] += m * p.v[i * 3 + c] } }
            for (j in a.indices) if (a[j] > 0) { for (c in 0..2) v[j * 3 + c] /= a[j]; a[j] = min(1f, a[j]) }
            lv += L(nw, nh, v, a)
        }
        for (q in lv.size - 2 downTo 0) {
            val p = lv[q]; val u = lv[q + 1]
            for (y in 0 until p.h) for (x in 0 until p.w) {
                val i = y * p.w + x; val m = p.a[i]; if (m >= 1f) continue
                val fx = ((x + .5f) / 2 - .5f).coerceIn(0f, u.w - 1f); val fy = ((y + .5f) / 2 - .5f).coerceIn(0f, u.h - 1f); val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, u.w - 1); val y1 = min(y0 + 1, u.h - 1); val ax = fx - x0; val ay = fy - y0
                for (c in 0..2) { val b = (u.v[(y0 * u.w + x0) * 3 + c] * (1 - ax) + u.v[(y0 * u.w + x1) * 3 + c] * ax) * (1 - ay) + (u.v[(y1 * u.w + x0) * 3 + c] * (1 - ax) + u.v[(y1 * u.w + x1) * 3 + c] * ax) * ay
                    p.v[i * 3 + c] = p.v[i * 3 + c] * m + b * (1 - m) }
                p.a[i] = 1f
            }
        }
        return lv[0].v
    }
}
