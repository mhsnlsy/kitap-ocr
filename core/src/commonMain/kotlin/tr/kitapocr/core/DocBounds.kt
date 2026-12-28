package tr.kitapocr.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Belgenin köşeleri: sol üst, sağ üst, sağ alt, sol alt; görüntüye göre 0..1. [score]: kenarların ne kadar belirgin olduğu (0..1). */
class Quad(val p: FloatArray, val score: Float = 1f) {
    init { require(p.size == 8) }
    fun encode(): String = p.joinToString(",") { ((it * 100000).toInt() / 100000f).toString() }

    /** Görüntü saat yönünde [quarters] çeyrek döndürülünce köşelerin yeni yeri. */
    fun rotated(quarters: Int): Quad {
        var q = p
        repeat(((quarters % 4) + 4) % 4) { val o = q; q = FloatArray(8) { i -> val c = (i / 2 + 3) % 4; if (i % 2 == 0) 1f - o[c * 2 + 1] else o[c * 2] } }
        return Quad(q, score)
    }

    /** İki dörtgenin köşeleri arasındaki en büyük uzaklık (canlı önizlemede "sabit duruyor mu"). */
    fun distance(o: Quad): Float = (0..3).maxOf { hypot(p[it * 2] - o.p[it * 2], p[it * 2 + 1] - o.p[it * 2 + 1]) }

    /** Dışbükey ve makul büyüklükte mi? Elle taşınan köşeler için. */
    fun valid(): Boolean {
        var area = 0f
        for (i in 0..3) {
            val j = (i + 1) % 4; val k = (i + 2) % 4
            val c = (p[j * 2] - p[i * 2]) * (p[k * 2 + 1] - p[j * 2 + 1]) - (p[j * 2 + 1] - p[i * 2 + 1]) * (p[k * 2] - p[j * 2])
            if (c <= 1e-4f) return false
            area += p[i * 2] * p[j * 2 + 1] - p[j * 2] * p[i * 2 + 1]
        }
        return area / 2 > 0.02f
    }

    companion object {
        val FULL get() = Quad(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), 0f)
        fun decode(s: String?): Quad? = s?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 8 }?.let { Quad(it.toFloatArray()) }
    }
}

/** Canlı önizlemede çerçeve: titremeyi yumuşatır, belge yeterince uzun süre aynı yerde ve kenarları belirginse çekime izin verir. */
class SteadyQuad(private val needMs: Long = 700, private val tol: Float = .014f) {
    var shown: Quad? = null; private set
    private var ref: Quad? = null; private var since = 0L; private var hits = 0; private var miss = 0
    fun reset() = locked(this) { shown = null; ref = null; hits = 0; miss = 0 }
    fun feed(q: Quad?, now: Long): Boolean = locked(this) {
        if (q == null) { if (++miss > 2) { shown = null; ref = null; hits = 0 }; return@locked false }
        miss = 0; val s = shown
        shown = if (s == null || s.distance(q) > .06f) q else Quad(FloatArray(8) { s.p[it] * .5f + q.p[it] * .5f }, q.score)
        val r = ref
        if (r == null || r.distance(q) > tol) { ref = q; since = now; hits = 1 } else hits++
        hits >= 4 && now - since >= needMs && q.score >= .7f
    }
}

/** Fotoğraftaki belgenin kenarlarını bulur ve belgeyi düz dikdörtgene çevirir. */
object DocBounds {
    private const val SIDE = 480

    /** Bir doğru: x·cos + y·sin = r. */
    private class Ln(val c: Float, val s: Float, val r: Float, val border: Boolean = false)
    private class Grid(val w: Int, val h: Int, val gx: FloatArray, val gy: FloatArray, val mag: FloatArray, val cut: Float, val ch: Array<FloatArray>)

    fun detect(img: RasterImage, text: List<TextLine> = emptyList()): Quad? {
        val k = SIDE.toFloat() / max(img.width, img.height); val s = if (k < 1) shrink(img, k) else img
        val g = gradients(s); val W = s.width; val H = s.height
        // Yazı kutuları belgenin içinde kalmalı; kenar onları kesmemeli
        val pts = ArrayList<FloatArray>(); val tk = W.toFloat() / img.width
        for (l in text) { pts += floatArrayOf(l.left * tk, l.ys.first() * tk); pts += floatArrayOf(l.right * tk, l.ys.last() * tk) }
        val (hor, ver) = lines(g).let { (a, b) -> val x = regions(g); (a + x.first) to (b + x.second) }
        var best: FloatArray? = null; var bs = 0f; var bq = 0f; var bb = 0; var bf = 0f
        val hp = pairs(hor, H.toFloat(), W, H, false); val vp = pairs(ver, W.toFloat(), W, H, true)
        for ((t, b) in hp) for ((l, r) in vp) {
            if (listOf(t, b, l, r).count { it.border } > 2) continue
            val q = FloatArray(8)
            if (!cross(t, l, q, 0) || !cross(t, r, q, 2) || !cross(b, r, q, 4) || !cross(b, l, q, 6)) continue
            if ((0..3).any { q[it * 2] < -W * .03f || q[it * 2] > W * 1.03f || q[it * 2 + 1] < -H * .03f || q[it * 2 + 1] > H * 1.03f }) continue
            if (!shape(q)) continue
            var area = 0f; for (i in 0..3) { val j = (i + 1) % 4; area += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1] }; area = area / 2 / (W * H)
            if (area < .07f) continue
            val upper = 1f + .34f * sqrt(area) + .08f; if (upper <= bs) continue
            val ls = arrayOf(t, r, b, l); var sum = 0f; var mn = 1f; var ext = 0f; var bright = 0f; var nb = 0; var own = 0f
            for (i in 0..3) {
                if (ls[i].border) { sum += .38f; mn = min(mn, .38f); nb++; continue }
                val j = (i + 1) % 4; val f = side(g, q[i * 2], q[i * 2 + 1], q[j * 2], q[j * 2 + 1]); sum += f[0]; own += f[0]; mn = min(mn, f[0]); ext += f[1]; bright += f[2]
            }
            if (mn < .36f) continue
            var sc = .55f * sum / 4 + .45f * mn + .34f * sqrt(area) - .22f * ext / 4 + .08f * bright / 4
            if (sc <= bs) continue
            if (pts.isNotEmpty()) { val o = pts.count { !inside(q, it[0], it[1]) }; sc -= 1.2f * o / pts.size + (if (o > 2) .12f else 0f) }
            if (sc > bs) { bs = sc; best = q; bq = .5f * sum / 4 + .5f * mn; bb = nb; bf = own / (4 - nb) }
        }
        val q = best ?: return null
        // görüntü sınırına dayanan aday ancak öteki kenarları çok belirginse belgedir; yoksa fotoğraf zaten kırpılmıştır
        if (bb > 0 && bf < .8f || bf < .55f) return null
        refine(img, q, 1f / tk)
        return Quad(FloatArray(8) { (q[it] / (if (it % 2 == 0) img.width else img.height)).coerceIn(0f, 1f) }, bq)
    }

    /** Alan ortalamasıyla küçültme: ince yazı ve doku kenar gibi görünmesin. */
    private fun shrink(img: RasterImage, k: Float): RasterImage {
        val w = max(16, (img.width * k).toInt()); val h = max(16, (img.height * k).toInt()); val out = ByteArray(w * h * 3); val src = img.rgb
        parallelFor(h) { y ->
            val y0 = (y.toLong() * img.height / h).toInt(); val y1 = max(y0 + 1, ((y + 1L) * img.height / h).toInt())
            for (x in 0 until w) {
                val x0 = (x.toLong() * img.width / w).toInt(); val x1 = max(x0 + 1, ((x + 1L) * img.width / w).toInt())
                var a = 0; var b = 0; var c = 0; val n = (y1 - y0) * (x1 - x0)
                for (v in y0 until y1) { var i = (v * img.width + x0) * 3; for (u in x0 until x1) { a += src[i].toInt() and 255; b += src[i + 1].toInt() and 255; c += src[i + 2].toInt() and 255; i += 3 } }
                val o = (y * w + x) * 3; out[o] = (a / n).toByte(); out[o + 1] = (b / n).toByte(); out[o + 2] = (c / n).toByte()
            }
        }
        return RasterImage(w, h, out)
    }

    private fun gradients(s: RasterImage): Grid {
        val w = s.width; val h = s.height; val n = w * h; val ch = Array(3) { FloatArray(n) }
        for (i in 0 until n) { val r = s.rgb[i * 3].toInt() and 255; val g = s.rgb[i * 3 + 1].toInt() and 255; val b = s.rgb[i * 3 + 2].toInt() and 255
            // karanlık fotoğrafta da kenarlar görünsün: karekök ölçeği
            ch[0][i] = sqrt((.299f * r + .587f * g + .114f * b) / 255f) * 255f; 
            // kâğıt renksizdir: üç kanal da kâğıda doğru artsın ki kenar boyunca yön değişmesin
            ch[1][i] = -abs(r - g) * 1.1f; ch[2][i] = -abs(g + r - 2 * b) * .5f }
        val gx = FloatArray(n); val gy = FloatArray(n); val mag = FloatArray(n)
        for (c in ch.indices) {
            val a = blur(blur(ch[c], w, h), w, h)
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                val dx = (a[i + 1] - a[i - 1]) * 2 + a[i - w + 1] - a[i - w - 1] + a[i + w + 1] - a[i + w - 1]; val dy = (a[i + w] - a[i - w]) * 2 + a[i + w - 1] - a[i - w - 1] + a[i + w + 1] - a[i - w + 1]
                val m = hypot(dx, dy); if (m > mag[i]) { mag[i] = m; gx[i] = dx; gy[i] = dy }
            }
        }
        val srt = mag.copyOf().also { it.sort() }
        return Grid(w, h, gx, gy, mag, max(8f, min(srt[(n * .84f).toInt()], 26f)), Array(3) { blur(ch[it], w, h) })
    }

    private fun blur(a: FloatArray, w: Int, h: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size)
        for (y in 0 until h) for (x in 0 until w) t[y * w + x] = (a[y * w + max(0, x - 1)] + 2 * a[y * w + x] + a[y * w + min(w - 1, x + 1)]) / 4
        for (y in 0 until h) for (x in 0 until w) o[y * w + x] = (t[max(0, y - 1) * w + x] + 2 * t[y * w + x] + t[min(h - 1, y + 1) * w + x]) / 4
        return o
    }

    private const val TH = 180

    /** Doğruyu çevresindeki aynı yönlü kenar piksellerine en küçük karelerle oturtur (Hough'un 1°'lik adımı uzun kenarda birkaç piksel kaçırır). */
    private fun tighten(g: Grid, l0: Ln): Ln {
        var l = l0
        for (rad in intArrayOf(4, 2)) {
            var n = 0.0; var st = 0.0; var so = 0.0; var stt = 0.0; var sto = 0.0; val v = abs(l.c) > abs(l.s); val len = if (v) g.h else g.w
            for (a in 2 until len - 2) {
                val b = if (v) (l.r - l.s * a) / l.c else (l.r - l.c * a) / l.s; var bm = 0f; var bo = 0
                for (o in -rad..rad) { val q = (b + o + .5f).toInt(); if (q < 2 || q >= (if (v) g.w else g.h) - 2) continue; val i = if (v) a * g.w + q else q * g.w + a; val m = g.mag[i]; if (m < g.cut || m <= bm || abs(g.gx[i] * l.c + g.gy[i] * l.s) < .93f * m) continue; bm = m; bo = q }
                if (bm > 0) { val w = min(bm, 60f).toDouble(); n += w; st += w * a; so += w * bo; stt += w * a * a; sto += w * a * bo }
            }
            val d = n * stt - st * st; if (n < 200 || d < 1) return l
            val k = (n * sto - st * so) / d; val c = (so - k * st) / n; if (abs(k - (if (v) -l.s / l.c else -l.c / l.s)) > .06) return l
            val h = sqrt(1 + k * k); val e = if (v) Ln((1 / h).toFloat(), (-k / h).toFloat(), (c / h).toFloat()) else Ln((-k / h).toFloat(), (1 / h).toFloat(), (c / h).toFloat()); l = e
        }
        return l
    }

    /** Desenli zeminde (kareli örtü, parke) doğru sayısı çok olur; kâğıt ise kenarlarla çevrili en büyük düz alandır. Büyük alanların dış çizgisinden ek adaylar. */
    private fun regions(g: Grid): Pair<List<Ln>, List<Ln>> {
        val w = g.w; val h = g.h; val lim = max(6f, g.cut * .55f); val seen = BooleanArray(w * h); val st = IntArray(w * h); val hor = ArrayList<Ln>(); val ver = ArrayList<Ln>()
        class C(val n: Int, val lo: IntArray, val hi: IntArray)
        val cs = ArrayList<C>()
        for (s in 0 until w * h) {
            if (seen[s] || g.mag[s] >= lim) continue
            var sp = 0; var n = 0; st[sp++] = s; seen[s] = true; val lo = IntArray(h) { w }; val hi = IntArray(h) { -1 }
            while (sp > 0) { val p = st[--sp]; n++; val y = p / w; val x = p - y * w; if (x < lo[y]) lo[y] = x; if (x > hi[y]) hi[y] = x
                if (x > 0 && !seen[p - 1] && g.mag[p - 1] < lim) { seen[p - 1] = true; st[sp++] = p - 1 }; if (x < w - 1 && !seen[p + 1] && g.mag[p + 1] < lim) { seen[p + 1] = true; st[sp++] = p + 1 }
                if (y > 0 && !seen[p - w] && g.mag[p - w] < lim) { seen[p - w] = true; st[sp++] = p - w }; if (y < h - 1 && !seen[p + w] && g.mag[p + w] < lim) { seen[p + w] = true; st[sp++] = p + w } }
            if (n > w * h * .03f) cs += C(n, lo, hi)
        }
        for (c in cs.sortedByDescending { it.n }.take(4)) {
            val pt = ArrayList<FloatArray>(); for (y in 0 until h) if (c.hi[y] >= 0) { pt += floatArrayOf(c.lo[y].toFloat(), y.toFloat()); pt += floatArrayOf(c.hi[y].toFloat(), y.toFloat()) }
            pt.sortWith(compareBy({ it[0] }, { it[1] }))
            fun half(q: List<FloatArray>): List<FloatArray> { val o = ArrayList<FloatArray>(); for (p in q) { while (o.size > 1 && (o[o.size - 1][0] - o[o.size - 2][0]) * (p[1] - o[o.size - 2][1]) - (o[o.size - 1][1] - o[o.size - 2][1]) * (p[0] - o[o.size - 2][0]) <= 0) o.removeAt(o.size - 1); o += p }; return o }
            val hull = half(pt).dropLast(1) + half(pt.asReversed()).dropLast(1); if (hull.size < 3) continue
            // küçük kırıklar birleşsin: çevre boyunca eşit aralıklı noktalardan uzun ve düz parçalar
            val per = ArrayList<FloatArray>(); for (i in hull.indices) { val a = hull[i]; val b = hull[(i + 1) % hull.size]; val L = hypot(b[0] - a[0], b[1] - a[1]); val m = max(1, (L / 4).toInt()); for (k in 0 until m) per += floatArrayOf(a[0] + (b[0] - a[0]) * k / m, a[1] + (b[1] - a[1]) * k / m) }
            val N = per.size; val run = max(8, N / 14); var i = 0
            while (i < N) {
                var len = run; fun ok(l: Int): Boolean { val a = per[i]; val b = per[(i + l) % N]; val L = hypot(b[0] - a[0], b[1] - a[1]); if (L < 4) return false; for (k in 1 until l step 2) { val p = per[(i + k) % N]; if (abs((b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0])) / L > 2.2f) return false }; return true }
                if (!ok(len)) { i++; continue }
                while (len < N / 2 && ok(len + 1)) len++
                val a = per[i]; val b = per[(i + len) % N]; val L = hypot(b[0] - a[0], b[1] - a[1]); val nx = -(b[1] - a[1]) / L; val ny = (b[0] - a[0]) / L; val l = tighten(g, Ln(nx, ny, nx * a[0] + ny * a[1]))
                val edge = min(min(a[0], b[0]), min(a[1], b[1])) > 4 && max(a[0], b[0]) < w - 5 && max(a[1], b[1]) < h - 5 || L < min(w, h) * .3f
                if (edge) { if (abs(ny) > .7f) hor += l; if (abs(nx) > .57f) ver += l }
                i += len
            }
        }
        return hor to ver
    }

    /** Yönlü Hough: her kenar pikseli yalnız kendi eğim yönüne oy verir. Yataya ve düşeye yakın adaylar + görüntü sınırları. */
    private fun lines(g: Grid): Pair<List<Ln>, List<Ln>> {
        val rMax = hypot(g.w.toFloat(), g.h.toFloat()).toInt() + 2; val rn = rMax * 2 + 1; val acc = FloatArray(TH * rn)
        val cs = FloatArray(TH) { cos(it * PI / TH).toFloat() }; val sn = FloatArray(TH) { sin(it * PI / TH).toFloat() }
        for (y in 2 until g.h - 2) for (x in 2 until g.w - 2) {
            val i = y * g.w + x; val m = g.mag[i]; if (m < g.cut) continue
            // eğim yönünde yerel tepe
            val sx = if (abs(g.gx[i]) > abs(g.gy[i]) * .41f) (if (g.gx[i] > 0) 1 else -1) else 0; val sy = if (abs(g.gy[i]) > abs(g.gx[i]) * .41f) (if (g.gy[i] > 0) 1 else -1) else 0
            if (g.mag[i + sy * g.w + sx] > m || g.mag[i - sy * g.w - sx] >= m) continue
            var a = kotlin.math.atan2(g.gy[i], g.gx[i]) * TH / PI.toFloat(); if (a < 0) a += TH
            val v = min(m, 60f).let { sqrt(it) }
            for (d in -4..4) { val t = ((a.toInt() + d) % TH + TH) % TH; val r = (x * cs[t] + y * sn[t] + rMax + .5f).toInt(); acc[t * rn + r] += v }
        }
        class P(val t: Int, val r: Int, val v: Float)
        fun peaks(ok: (Int) -> Boolean): List<Ln> {
            val all = ArrayList<P>()
            for (t in 0 until TH) if (ok(t)) for (r in 2 until rn - 2) { val v = acc[t * rn + r] + .5f * (acc[t * rn + r - 1] + acc[t * rn + r + 1]); if (v > 60f && acc[t * rn + r] >= acc[t * rn + r - 1] && acc[t * rn + r] >= acc[t * rn + r + 1]) all += P(t, r, v) }
            all.sortByDescending { it.v }
            val keep = ArrayList<P>(); val c = g.w / 2f; val e = g.h / 2f
            for (p in all) {
                if (keep.size >= 26) break
                // merkezdeki uzaklığı ve açısı yakın olan aynı doğrudur
                val rc = p.r - rMax - c * cs[p.t] - e * sn[p.t]
                if (keep.none { q -> var dt = abs(q.t - p.t); var rq = q.r - rMax - c * cs[q.t] - e * sn[q.t]; if (dt > TH / 2) { dt = TH - dt; rq = -rq }; dt <= 5 && abs(rq - rc) < 6 }) keep += p
            }
            return keep.map { tighten(g, Ln(cs[it.t], sn[it.t], (it.r - rMax).toFloat())) }
        }
        val hor = peaks { it in TH / 4..TH * 3 / 4 }; val ver = peaks { it < TH * 11 / 36 || it > TH * 25 / 36 }
        return hor + listOf(Ln(0f, 1f, 1f, true), Ln(0f, 1f, g.h - 2f, true)) to ver + listOf(Ln(1f, 0f, 1f, true), Ln(1f, 0f, g.w - 2f, true))
    }

    /** Karşılıklı kenar çiftleri; ilk eleman üst/sol. */
    private fun pairs(l: List<Ln>, len: Float, W: Int, H: Int, vertical: Boolean): List<Pair<Ln, Ln>> {
        fun pos(a: Ln) = if (vertical) (a.r - a.s * H / 2f) / a.c else (a.r - a.c * W / 2f) / a.s
        val o = l.filter { abs(if (vertical) it.c else it.s) > .3f }.map { it to pos(it) }.sortedBy { it.second }; val out = ArrayList<Pair<Ln, Ln>>()
        for (i in o.indices) for (j in i + 1 until o.size) if (o[j].second - o[i].second > len * .16f) out += o[i].first to o[j].first
        return out
    }

    private fun cross(a: Ln, b: Ln, q: FloatArray, o: Int): Boolean {
        val d = a.c * b.s - b.c * a.s; if (abs(d) < .35f) return false
        q[o] = (a.r * b.s - b.r * a.s) / d; q[o + 1] = (a.c * b.r - b.c * a.r) / d; return true
    }

    /** Dışbükey, köşe açıları ve karşılıklı kenarları bir belgenin perspektifine uygun. */
    private fun shape(q: FloatArray): Boolean {
        val len = FloatArray(4)
        for (i in 0..3) {
            val j = (i + 1) % 4; val m = (i + 3) % 4
            val ax = q[j * 2] - q[i * 2]; val ay = q[j * 2 + 1] - q[i * 2 + 1]; val bx = q[m * 2] - q[i * 2]; val by = q[m * 2 + 1] - q[i * 2 + 1]
            val la = hypot(ax, ay); val lb = hypot(bx, by); len[i] = la; if (la < 20 || lb < 20) return false
            if (ax * by - ay * bx <= 0) return false
            if (abs(ax * bx + ay * by) / (la * lb) > .66f) return false
        }
        fun r(a: Float, b: Float) = max(a, b) / min(a, b)
        return r(len[0], len[2]) < 1.9f && r(len[1], len[3]) < 1.9f && max(len[0], len[2]) / min(len[1], len[3]) < 6f && max(len[1], len[3]) / min(len[0], len[2]) < 6f
    }

    private fun inside(q: FloatArray, x: Float, y: Float): Boolean = (0..3).all { i -> val j = (i + 1) % 4; val dx = q[j * 2] - q[i * 2]; val dy = q[j * 2 + 1] - q[i * 2 + 1]; (dx * (y - q[i * 2 + 1]) - dy * (x - q[i * 2])) / hypot(dx, dy) > -2f }

    /** Kenar boyunca: belirgin ve aynı yönlü kenar oranı, köşenin ötesine süren kısım, içerisi dışarıdan aydınlık mı. */
    private fun side(g: Grid, x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
        val L = hypot(x1 - x0, y1 - y0); val dx = (x1 - x0) / L; val dy = (y1 - y0) / L; val nx = -dy; val ny = dx // içe bakan normal
        fun hit(t: Float): Int {
            val x = x0 + dx * t; val y = y0 + dy * t; var bm = 0f; var sg = 0
            for (o in -2..2) { val u = (x + nx * o + .5f).toInt(); val v = (y + ny * o + .5f).toInt(); if (u < 1 || v < 1 || u >= g.w - 1 || v >= g.h - 1) continue
                val i = v * g.w + u; val m = g.mag[i]; if (m < g.cut * .6f || m <= bm) continue
                val d = (g.gx[i] * nx + g.gy[i] * ny) / m; if (abs(d) > .9f) { bm = m; sg = if (d > 0) 1 else -1 } }
            if (sg == 0) return 0
            // tablo ve defter çizgisinin iki yanı aynıdır; belge kenarının iki yanı farklıdır
            fun at(o: Float): Int { val u = (x + nx * o + .5f).toInt().coerceIn(0, g.w - 1); val v = (y + ny * o + .5f).toInt().coerceIn(0, g.h - 1); return v * g.w + u }
            var df = 0f; for (c in g.ch) df = max(df, abs(c[at(5f)] + c[at(7f)] - c[at(-5f)] - c[at(-7f)]) / 2)
            return if (df >= 4.5f) sg else 0
        }
        var pos = 0; var neg = 0; val n = max(24, (L / 5).toInt())
        for (i in 0 until n) { val h = hit(L * (.02f + .96f * i / (n - 1))); if (h > 0) pos++ else if (h < 0) neg++ }
        var e = 0; for (i in 1..6) { if (hit(-4f - i * L * .018f) != 0) e++; if (hit(L + 4f + i * L * .018f) != 0) e++ }
        return floatArrayOf((max(pos, neg) - .5f * min(pos, neg)) / n, e / 12f, if (pos >= neg) 1f else 0f)
    }

    /** Köşeleri özgün çözünürlükte keskinleştirir: her kenar için en güçlü geçiş noktalarına sağlam doğru uydurulur. [q] burada özgün piksele çevrilir. */
    private fun refine(img: RasterImage, q: FloatArray, up: Float) {
        for (i in q.indices) q[i] = q[i] * up
        val W = img.width; val H = img.height
        fun ch(x: Float, y: Float, o: FloatArray) { val u = x.toInt().coerceIn(0, W - 1); val v = y.toInt().coerceIn(0, H - 1); val i = (v * W + u) * 3; o[0] = (img.rgb[i].toInt() and 255).toFloat(); o[1] = (img.rgb[i + 1].toInt() and 255).toFloat(); o[2] = (img.rgb[i + 2].toInt() and 255).toFloat() }
        val ls = arrayOfNulls<Ln>(4); val rad = (up * 3.2f).coerceAtLeast(3f)
        for (i in 0..3) {
            val j = (i + 1) % 4; val x0 = q[i * 2]; val y0 = q[i * 2 + 1]; val x1 = q[j * 2]; val y1 = q[j * 2 + 1]; val L = hypot(x1 - x0, y1 - y0); val dx = (x1 - x0) / L; val dy = (y1 - y0) / L; val nx = -dy; val ny = dx
            fun keep() { ls[i] = Ln(nx, ny, nx * x0 + ny * y0) }
            // görüntü sınırına dayanan kenar olduğu yerde kalır
            if (max(x0, x1) < up * 2.5f || max(y0, y1) < up * 2.5f || min(x0, x1) > W - up * 3.5f || min(y0, y1) > H - up * 3.5f) { keep(); continue }
            val ps = ArrayList<FloatArray>(); val m = 80; val R = rad.toInt() + 2; val prof = Array(2 * R + 1) { FloatArray(3) }; val a = FloatArray(3)
            for (k in 0 until m) {
                val t = L * (.04f + .92f * k / (m - 1)); val cx = x0 + dx * t; val cy = y0 + dy * t
                for (o in -R..R) { val p = prof[o + R]; p.fill(0f); for (z in -3..3) { ch(cx + nx * o + dx * z * up * .4f, cy + ny * o + dy * z * up * .4f, a); for (c in 0..2) p[c] += a[c] / 7 } }
                var bo = 0; var bm = 0f; val b = max(1, (up * .5f).toInt())
                for (o in -R + b..R - b) { val u = prof[o + R - b]; val v = prof[o + R + b]; val d = abs(u[0] - v[0]) + abs(u[1] - v[1]) + abs(u[2] - v[2]); if (d > bm) { bm = d; bo = o } }
                if (bm > 18f) ps += floatArrayOf(t, bo.toFloat())
            }
            if (ps.size < m / 3) { keep(); continue }
            var bestN = 0; var ba = 0f; var bb = 0f; val tol = max(1.5f, up * .5f)
            for (u in ps.indices step 3) for (v in u + ps.size / 4 until ps.size step 3) { val s = (ps[v][1] - ps[u][1]) / (ps[v][0] - ps[u][0]); val c = ps[u][1] - s * ps[u][0]; val n = ps.count { abs(it[1] - c - s * it[0]) < tol }; if (n > bestN) { bestN = n; ba = c; bb = s } }
            val inl = ps.filter { abs(it[1] - ba - bb * it[0]) < tol }; if (inl.size < ps.size / 3) { keep(); continue }
            val mt = inl.map { it[0] }.average().toFloat(); val mo = inl.map { it[1] }.average().toFloat(); val den = inl.sumOf { ((it[0] - mt) * (it[0] - mt)).toDouble() }.toFloat()
            val s = if (den > 1f) inl.sumOf { ((it[0] - mt) * (it[1] - mo)).toDouble() }.toFloat() / den else 0f; val c = mo - s * mt
            // kıl payı içeriden: kenarda masa çizgisi kalmasın
            val inset = max(1f, L * .0015f); val ax = x0 + nx * (c + inset); val ay = y0 + ny * (c + inset); val bx = x1 + nx * (c + s * L + inset); val by = y1 + ny * (c + s * L + inset); val l2 = hypot(bx - ax, by - ay)
            val c2 = -(by - ay) / l2; val s2 = (bx - ax) / l2; ls[i] = Ln(c2, s2, c2 * ax + s2 * ay)
        }
        val o = FloatArray(8); if (cross(ls[0]!!, ls[3]!!, o, 0) && cross(ls[0]!!, ls[1]!!, o, 2) && cross(ls[2]!!, ls[1]!!, o, 4) && cross(ls[2]!!, ls[3]!!, o, 6)) o.copyInto(q)
    }

    // ------------------------------------------------------------------ düzleştirme

    /** Birim kareden dörtgene perspektif dönüşümü (8 katsayı). */
    private fun homography(q: FloatArray): DoubleArray {
        val x0 = q[0].toDouble(); val y0 = q[1].toDouble(); val x1 = q[2].toDouble(); val y1 = q[3].toDouble(); val x2 = q[4].toDouble(); val y2 = q[5].toDouble(); val x3 = q[6].toDouble(); val y3 = q[7].toDouble()
        val sx = x0 - x1 + x2 - x3; val sy = y0 - y1 + y2 - y3; val dx1 = x1 - x2; val dx2 = x3 - x2; val dy1 = y1 - y2; val dy2 = y3 - y2; val d = dx1 * dy2 - dx2 * dy1
        val g = (sx * dy2 - dx2 * sy) / d; val h = (dx1 * sy - sx * dy1) / d
        return doubleArrayOf(x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h)
    }

    /** Belgenin gerçek en/boy oranı (genişlik / yükseklik); perspektiften kestirilir, bilinen kâğıt boylarına çok yakınsa oraya oturtulur. */
    fun aspect(q: FloatArray, W: Int, H: Int): Float {
        fun len(i: Int, j: Int) = hypot(q[j * 2] - q[i * 2], q[j * 2 + 1] - q[i * 2 + 1])
        val plain = (len(0, 1) + len(3, 2)) / (len(0, 3) + len(1, 2)); var a = plain
        // Zhang & He: köşegen kaçış noktalarından odak uzaklığı, oradan oran
        val u0 = W / 2.0; val v0 = H / 2.0; val m = homography(FloatArray(8) { (q[it] - (if (it % 2 == 0) u0 else v0)).toFloat() })
        val h1 = doubleArrayOf(m[0], m[3], m[6]); val h2 = doubleArrayOf(m[1], m[4], m[7])
        if (abs(h1[2] * h2[2]) > 1e-9) {
            val f2 = -(h1[0] * h2[0] + h1[1] * h2[1]) / (h1[2] * h2[2]); val mx = max(W, H).toDouble()
            // telefon kameralarının olağan odak aralığı dışındaysa kestirim güvenilmez
            if (f2 > mx * mx * .3 && f2 < mx * mx * 9) { val r = sqrt(((h1[0] * h1[0] + h1[1] * h1[1]) / f2 + h1[2] * h1[2]) / ((h2[0] * h2[0] + h2[1] * h2[1]) / f2 + h2[2] * h2[2])).toFloat(); if (r / plain in .6f..1.7f) a = r }
        } else if (abs(h1[2]) > 1e-7 || abs(h2[2]) > 1e-7) { // yalnız bir yönde eğik: olağan telefon odağı varsayılır
            val f2 = max(W, H).toDouble().let { it * it * .62 }; val r = sqrt(((h1[0] * h1[0] + h1[1] * h1[1]) / f2 + h1[2] * h1[2]) / ((h2[0] * h2[0] + h2[1] * h2[1]) / f2 + h2[2] * h2[2])).toFloat(); if (r / plain in .6f..1.7f) a = r
        }
        val long = max(a, 1 / a); val snap = floatArrayOf(1.4142f, 1.2941f).minBy { abs(it - long) }
        return if (abs(snap - long) / snap < .03f) (if (a < 1) 1 / snap else snap) else a
    }

    /** [quad] içindeki belge, düz ve dik; [maxSide] uzun kenar sınırı. */
    fun rectify(img: RasterImage, quad: Quad, maxSide: Int = 3600): RasterImage {
        val q = FloatArray(8) { quad.p[it] * (if (it % 2 == 0) img.width else img.height) }
        fun len(i: Int, j: Int) = hypot(q[j * 2] - q[i * 2], q[j * 2 + 1] - q[i * 2 + 1])
        val a = aspect(q, img.width, img.height); val area = max(len(0, 1), len(3, 2)) * max(len(0, 3), len(1, 2))
        var h = sqrt(area / a); var w = h * a; val k = min(1f, maxSide / max(w, h)); w *= k; h *= k
        val ow = max(32, w.toInt()); val oh = max(32, h.toInt()); val m = homography(q); val out = ByteArray(ow * oh * 3); val src = img.rgb; val iw = img.width; val ih = img.height
        parallelFor(oh) { y ->
            val v = (y + .5) / oh; val wx = FloatArray(4); val wy = FloatArray(4)
            for (x in 0 until ow) {
                val u = (x + .5) / ow; val z = m[6] * u + m[7] * v + 1
                val sx = ((m[0] * u + m[1] * v + m[2]) / z - .5).toFloat().coerceIn(0f, iw - 1f); val sy = ((m[3] * u + m[4] * v + m[5]) / z - .5).toFloat().coerceIn(0f, ih - 1f)
                val ix = sx.toInt(); val iy = sy.toInt(); Dewarp.cubic(sx - ix, wx); Dewarp.cubic(sy - iy, wy); val o = (y * ow + x) * 3
                for (c in 0..2) { var s = 0f
                    for (n in 0..3) { val r = (iy + n - 1).coerceIn(0, ih - 1) * iw; var t = 0f; for (e in 0..3) t += wx[e] * (src[(r + (ix + e - 1).coerceIn(0, iw - 1)) * 3 + c].toInt() and 255); s += wy[n] * t }
                    out[o + c] = (s + .5f).toInt().coerceIn(0, 255).toByte() }
            }
        }
        return RasterImage(ow, oh, out)
    }
}
