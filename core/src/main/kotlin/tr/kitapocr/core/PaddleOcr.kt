package tr.kitapocr.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * PP-OCRv6 (PP-OCRv5 ailesinin çok dilli ardılı; Türkçe dahil) için ONNX tabanlı metin tespiti (DB) + tanıma (CTC) hattı.
 * Android'de onnxruntime-android, JVM testlerinde masaüstü onnxruntime ile aynı API üzerinden çalışır.
 */
class PaddleOcr(
    detModelPath: String,
    recModelPath: String,
    threads: Int = 4,
    private val detMaxSide: Int = 2000,
    private val detMinSide: Int = 736,
    private val detThresh: Float = 0.3f,
    private val boxThresh: Float = 0.5f,
    private val unclipRatio: Float = 1.6f,
) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val det: OrtSession
    private val rec: OrtSession
    private val charset: List<String>
    private val detInput: String
    private val recInput: String

    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(false)
            setCPUArenaAllocator(false)
        }
        det = env.createSession(detModelPath, opts)
        rec = env.createSession(recModelPath, opts)
        detInput = det.inputNames.first()
        recInput = rec.inputNames.first()
        val meta = rec.metadata.customMetadata["character"] ?: error("rec modelinde karakter sözlüğü yok")
        val outDim = (rec.outputInfo.values.first().info as TensorInfo).shape.last().toInt()
        // CTC: 0 = blank, 1..n = sözlük, n+1 (son sınıf) = boşluk. n = çıktı boyutu - 2
        val n = outDim - 2
        val chars = meta.split("\n").toMutableList()
        while (chars.size > n) chars.removeAt(chars.size - 1)
        while (chars.size < n) chars.add("")
        charset = listOf("") + chars + listOf(" ")
    }

    class RotBox(val cx: Float, val cy: Float, val w: Float, val h: Float, val cosA: Float, val sinA: Float) {
        /** (u, v) yerel koordinatından görüntü koordinatına */
        fun toImage(u: Float, v: Float): Pair<Float, Float> = Pair(cx + u * cosA - v * sinA, cy + u * sinA + v * cosA)
        fun aabb(): FloatArray {
            val pts = listOf(toImage(-w / 2, -h / 2), toImage(w / 2, -h / 2), toImage(w / 2, h / 2), toImage(-w / 2, h / 2))
            return floatArrayOf(pts.minOf { it.first }, pts.minOf { it.second }, pts.maxOf { it.first }, pts.maxOf { it.second })
        }
    }

    data class WordPart(val text: String, val u0: Float, val u1: Float, val conf: Float)
    class Line(val box: RotBox, val text: String, val conf: Float, val words: List<WordPart>) {
        val bb = box.aabb()
    }

    fun recognize(img: RasterImage, onProgress: ((Float) -> Unit)? = null, onWords: ((List<WordBox>) -> Unit)? = null): OcrPageResult {
        val t0 = System.nanoTime()
        val boxes = detect(img)
        onProgress?.invoke(0.25f)
        val lines = ArrayList<Line>()
        val liveWords = ArrayList<WordBox>()
        boxes.forEachIndexed { i, b ->
            recognizeLine(img, b)?.let { l ->
                lines += l
                if (onWords != null) { liveWords.addAll(lineBoxes(l, img)); onWords(liveWords.toList()) }
            }
            onProgress?.invoke(0.25f + 0.75f * (i + 1) / boxes.size.coerceAtLeast(1))
        }
        val ordered = ReadingOrder.order(lines.map { OrderItem(it.bb[0], it.bb[1], it.bb[2], it.bb[3], it) })
        val words = ArrayList<WordBox>()
        var lineNo = 0
        var blockNo = 0
        var prev: Line? = null
        var prevColumn = -1
        for (grp in ordered) {
            if (prevColumn != -1 && grp.column != prevColumn) blockNo++
            for (item in grp.items) {
                val l = item.payload as Line
                val p = prev
                val pi = p?.let { OrderItem(it.bb[0], it.bb[1], it.bb[2], it.bb[3], it) }
                val sameRow = pi != null && grp.column == prevColumn && item.x0 >= pi.x0 &&
                    ReadingOrder.xOverlap(pi, item) <= 0.3f && ReadingOrder.vOverlap(pi, item) >= 0.35f
                if (p != null && grp.column == prevColumn && !sameRow) {
                    val lh = (l.bb[3] - l.bb[1]).coerceAtLeast(1f)
                    if (l.bb[1] - p.bb[3] > lh * 0.9f) blockNo++
                }
                for (wp in l.words) {
                    val a = l.box.toImage(wp.u0 - l.box.w / 2, -l.box.h / 2)
                    val b = l.box.toImage(wp.u1 - l.box.w / 2, -l.box.h / 2)
                    val c = l.box.toImage(wp.u0 - l.box.w / 2, l.box.h / 2)
                    val d = l.box.toImage(wp.u1 - l.box.w / 2, l.box.h / 2)
                    val xs = listOf(a.first, b.first, c.first, d.first); val ys = listOf(a.second, b.second, c.second, d.second)
                    val x0 = xs.min().coerceIn(0f, img.width.toFloat()); val x1 = xs.max().coerceIn(0f, img.width.toFloat())
                    val y0 = ys.min().coerceIn(0f, img.height.toFloat()); val y1 = ys.max().coerceIn(0f, img.height.toFloat())
                    words += WordBox(wp.text, x0 / img.width, y0 / img.height, (x1 - x0) / img.width, (y1 - y0) / img.height, wp.conf, if (sameRow) lineNo - 1 else lineNo, blockNo)
                }
                if (!sameRow) lineNo++
                prev = l
                prevColumn = grp.column
            }
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        return OcrPageResult("PaddleOCR (PP-OCRv6)", "tur", img.width, img.height, words, ms)
    }

    /** Yön denetimi için yalnızca en geniş [max] satırı okur. */
    fun readSample(img: RasterImage, boxes: List<RotBox>, max: Int): List<WordPart> =
        boxes.sortedByDescending { it.w * it.h }.take(max).mapNotNull { recognizeLine(img, it) }.flatMap { it.words }

    /** Canlı gösterim için bir satırın kelime kutuları (normalize; satır/blok sırası henüz kesin değil). */
    private fun lineBoxes(l: Line, img: RasterImage): List<WordBox> = l.words.map { wp ->
        val pts = listOf(l.box.toImage(wp.u0 - l.box.w / 2, -l.box.h / 2), l.box.toImage(wp.u1 - l.box.w / 2, -l.box.h / 2),
            l.box.toImage(wp.u0 - l.box.w / 2, l.box.h / 2), l.box.toImage(wp.u1 - l.box.w / 2, l.box.h / 2))
        val x0 = pts.minOf { it.first }.coerceIn(0f, img.width.toFloat()); val x1 = pts.maxOf { it.first }.coerceIn(0f, img.width.toFloat())
        val y0 = pts.minOf { it.second }.coerceIn(0f, img.height.toFloat()); val y1 = pts.maxOf { it.second }.coerceIn(0f, img.height.toFloat())
        WordBox(wp.text, x0 / img.width, y0 / img.height, (x1 - x0) / img.width, (y1 - y0) / img.height, wp.conf)
    }

    // ---------------------------------------------------------------- tespit (DB)

    /** Metin olasılık haritası; satırların gerçek (kıvrık) gidişi bundan izlenir. */
    fun textMap(img: RasterImage, maxSide: Int = detMaxSide): TextMap {
        var scale = 1f
        val minS = min(img.width, img.height); val maxS = max(img.width, img.height)
        if (minS < detMinSide) scale = detMinSide.toFloat() / minS
        if (maxS * scale > maxSide) scale = maxSide.toFloat() / maxS
        val rw = max(32, ((img.width * scale) / 32f).roundToInt() * 32)
        val rh = max(32, ((img.height * scale) / 32f).roundToInt() * 32)
        val small = img.resize(rw, rh)
        val plane = rw * rh
        val data = FloatArray(3 * plane)
        for (i in 0 until plane) { // BGR, (x/255-0.5)/0.5
            data[i] = (small.rgb[i * 3 + 2].toInt() and 255) / 127.5f - 1f
            data[plane + i] = (small.rgb[i * 3 + 1].toInt() and 255) / 127.5f - 1f
            data[2 * plane + i] = (small.rgb[i * 3].toInt() and 255) / 127.5f - 1f
        }
        val prob = FloatArray(plane)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, rh.toLong(), rw.toLong())).use { t ->
            det.run(mapOf(detInput to t)).use { out ->
                @Suppress("UNCHECKED_CAST")
                val arr = out[0].value as Array<Array<Array<FloatArray>>>
                for (y in 0 until rh) System.arraycopy(arr[0][0][y], 0, prob, y * rw, rw)
            }
        }
        return TextMap(rw, rh, prob)
    }

    fun detect(img: RasterImage): List<RotBox> {
        val map = textMap(img)
        val rw = map.width; val rh = map.height; val prob = map.prob
        val plane = rw * rh
        val bin = BooleanArray(plane) { prob[it] > detThresh }
        val dil = BooleanArray(plane)
        for (y in 0 until rh) for (x in 0 until rw) if (bin[y * rw + x]) {
            dil[y * rw + x] = true
            if (x + 1 < rw) dil[y * rw + x + 1] = true
            if (y + 1 < rh) dil[(y + 1) * rw + x] = true
            if (x + 1 < rw && y + 1 < rh) dil[(y + 1) * rw + x + 1] = true
        }
        val visited = BooleanArray(plane)
        val stack = IntArray(plane)
        val comp = IntArray(plane)
        val boxes = ArrayList<RotBox>()
        val sx = img.width.toFloat() / rw; val sy = img.height.toFloat() / rh
        for (start in 0 until plane) {
            if (!dil[start] || visited[start]) continue
            var sp = 0; var cn = 0
            stack[sp++] = start; visited[start] = true
            while (sp > 0) {
                val p = stack[--sp]
                comp[cn++] = p
                val py = p / rw; val px = p - py * rw
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = px + dx; val ny = py + dy
                    if (nx < 0 || ny < 0 || nx >= rw || ny >= rh) continue
                    val np = ny * rw + nx
                    if (dil[np] && !visited[np]) { visited[np] = true; stack[sp++] = np }
                }
            }
            if (cn < 12) continue
            // skor (ikili piksellerde ortalama olasılık) ve PCA
            var sum = 0f; var binN = 0
            var mx = 0.0; var my = 0.0
            for (k in 0 until cn) { val p = comp[k]; val py = p / rw; val px = p - py * rw; mx += px; my += py; if (bin[p]) { sum += prob[p]; binN++ } }
            if (binN == 0 || sum / binN < boxThresh) continue
            mx /= cn; my /= cn
            var cxx = 0.0; var cxy = 0.0; var cyy = 0.0
            for (k in 0 until cn) { val p = comp[k]; val py = p / rw; val px = p - py * rw; val dx = px - mx; val dy = py - my; cxx += dx * dx; cxy += dx * dy; cyy += dy * dy }
            var theta = 0.5 * atan2(2 * cxy, cxx - cyy)
            // aksları belirle ve ölçüleri çıkar
            fun extents(th: Double): DoubleArray {
                val c = cos(th); val s = sin(th)
                var u0 = 1e9; var u1 = -1e9; var v0 = 1e9; var v1 = -1e9
                for (k in 0 until cn) {
                    val p = comp[k]; val py = p / rw; val px = p - py * rw
                    val u = (px - mx) * c + (py - my) * s; val v = -(px - mx) * s + (py - my) * c
                    if (u < u0) u0 = u; if (u > u1) u1 = u; if (v < v0) v0 = v; if (v > v1) v1 = v
                }
                return doubleArrayOf(u0, u1 + 1, v0, v1 + 1)
            }
            var e = extents(theta)
            val elong = (e[1] - e[0]) / (e[3] - e[2]).coerceAtLeast(1.0)
            // Çok eğimli ya da yeterince uzun olmayan bileşenler: eksen hizalı kabul et
            if (abs(theta) > Math.toRadians(20.0) || elong < 1.5) { theta = 0.0; e = extents(0.0) }
            val bw = e[1] - e[0]; val bh = e[3] - e[2]
            if (min(bw, bh) < 3.0) continue
            val d = bw * bh * unclipRatio / (2 * (bw + bh))
            val u0 = e[0] - d; val u1 = e[1] + d; val v0 = e[2] - d; val v1 = e[3] + d
            val c = cos(theta); val s = sin(theta)
            val cu = (u0 + u1) / 2; val cv = (v0 + v1) / 2
            val cxd = mx + cu * c - cv * s; val cyd = my + cu * s + cv * c
            // görüntü uzayına (anizotropik ölçekte güvenli yaklaşım: eksenleri ayrı ölçekle dönüştür)
            val ux = (c * sx).toFloat(); val uy = (s * sy).toFloat(); val vx = (-s * sx).toFloat(); val vy = (c * sy).toFloat()
            val wImg = ((u1 - u0) * sqrt((ux * ux + uy * uy).toDouble())).toFloat()
            val hImg = ((v1 - v0) * sqrt((vx * vx + vy * vy).toDouble())).toFloat()
            if (hImg < 6f || wImg < 6f) continue
            val ang = atan2(uy.toDouble(), ux.toDouble())
            boxes += RotBox((cxd * sx).toFloat(), (cyd * sy).toFloat(), wImg, hImg, cos(ang).toFloat(), sin(ang).toFloat())
            if (boxes.size >= 1000) break
        }
        return boxes
    }

    // ---------------------------------------------------------------- tanıma (CTC)

    private fun recognizeLine(img: RasterImage, b: RotBox): Line? {
        val padU = b.h * 0.1f
        val box = RotBox(b.cx, b.cy, b.w + 2 * padU, b.h, b.cosA, b.sinA)
        val h = 48
        val w = ceil(h * box.w / box.h).toInt().coerceIn(16, 4000)
        val data = FloatArray(3 * w * h)
        val plane = w * h
        for (j in 0 until h) {
            val v = ((j + 0.5f) / h - 0.5f) * box.h
            for (i in 0 until w) {
                val u = ((i + 0.5f) / w - 0.5f) * box.w
                val (px, py) = box.toImage(u, v)
                // bilinear örnekleme
                val fx = (px - 0.5f).coerceIn(0f, img.width - 1f); val fy = (py - 0.5f).coerceIn(0f, img.height - 1f)
                val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, img.width - 1); val y1 = min(y0 + 1, img.height - 1)
                val wx = fx - x0; val wy = fy - y0
                val o = j * w + i
                for (ch in 0 until 3) {
                    val a = img.rgb[(y0 * img.width + x0) * 3 + ch].toInt() and 255
                    val bb = img.rgb[(y0 * img.width + x1) * 3 + ch].toInt() and 255
                    val c = img.rgb[(y1 * img.width + x0) * 3 + ch].toInt() and 255
                    val d = img.rgb[(y1 * img.width + x1) * 3 + ch].toInt() and 255
                    val vv = (a * (1 - wx) + bb * wx) * (1 - wy) + (c * (1 - wx) + d * wx) * wy
                    data[(2 - ch) * plane + o] = vv / 127.5f - 1f // BGR
                }
            }
        }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            rec.run(mapOf(recInput to t)).use { out ->
                @Suppress("UNCHECKED_CAST")
                val logits = out[0].value as Array<Array<FloatArray>>
                return decode(logits[0], box)
            }
        }
    }

    private fun decode(steps: Array<FloatArray>, box: RotBox): Line? {
        val T = steps.size
        class Ch(val s: String, val t: Int, val p: Float)
        val chars = ArrayList<Ch>()
        var last = 0
        for (t in 0 until T) {
            val row = steps[t]
            var best = 0; var bv = row[0]
            for (k in 1 until row.size) if (row[k] > bv) { bv = row[k]; best = k }
            if (best != 0 && best != last && best < charset.size) chars += Ch(charset[best], t, bv)
            last = best
        }
        if (chars.none { it.s.isNotBlank() }) return null
        val words = ArrayList<WordPart>()
        var cur = StringBuilder(); var cs = -1; var ce = -1; var sumP = 0f; var n = 0
        fun flush() {
            if (cur.isNotEmpty()) {
                words += WordPart(cur.toString(), box.w * cs.toFloat() / T, box.w * (ce + 1).toFloat() / T, sumP / n)
            }
            cur = StringBuilder(); cs = -1; ce = -1; sumP = 0f; n = 0
        }
        for (c in chars) {
            if (c.s.isBlank()) { flush(); continue }
            if (cs < 0) cs = c.t
            ce = c.t
            cur.append(TurkishText.fixChar(c.s)); sumP += c.p; n++
        }
        flush()
        if (words.isEmpty()) return null
        // kenarlara oturt, komşu kelimeler arasındaki boşluğu ortadan böl
        val fixed = words.toMutableList()
        fixed[0] = fixed[0].copy(u0 = 0f)
        fixed[fixed.size - 1] = fixed.last().copy(u1 = box.w)
        for (i in 0 until fixed.size - 1) {
            val mid = (fixed[i].u1 + fixed[i + 1].u0) / 2
            fixed[i] = fixed[i].copy(u1 = mid); fixed[i + 1] = fixed[i + 1].copy(u0 = mid)
        }
        val conf = chars.filter { it.s.isNotBlank() }.map { it.p }.average().toFloat()
        return Line(box, fixed.joinToString(" ") { it.text }, conf, fixed)
    }

    override fun close() { det.close(); rec.close() }
}
