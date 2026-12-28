package tr.kitapocr.core

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** KITAPOCR_DOC klasörü: d-*.jpg gerçek belgeler, s-*.jpg + s-*.txt (8 sayı) köşesi bilinen yapay fotoğraflar. */
class DocBoundsTest {
    private fun load(f: File): RasterImage { val bi = ImageIO.read(f); val px = bi.getRGB(0, 0, bi.width, bi.height, null, 0, bi.width); val b = ByteArray(px.size * 3); for (i in px.indices) { b[i * 3] = (px[i] shr 16).toByte(); b[i * 3 + 1] = (px[i] shr 8).toByte(); b[i * 3 + 2] = px[i].toByte() }; return RasterImage(bi.width, bi.height, b) }
    private fun save(r: RasterImage, f: File) { val bi = BufferedImage(r.width, r.height, BufferedImage.TYPE_INT_RGB); for (y in 0 until r.height) for (x in 0 until r.width) { val i = (y * r.width + x) * 3; bi.setRGB(x, y, ((r.rgb[i].toInt() and 255) shl 16) or ((r.rgb[i + 1].toInt() and 255) shl 8) or (r.rgb[i + 2].toInt() and 255)) }; ImageIO.write(bi, "jpg", f) }

    @Test fun photos() {
        val dir = System.getenv("KITAPOCR_DOC").orEmpty(); if (dir.isEmpty()) { println("[atlandı]"); return }
        val models = System.getenv("KITAPOCR_MODELS").orEmpty(); val out = File(dir, "cikti").apply { mkdirs() }; val errs = ArrayList<Float>(); var missed = 0
        val ocr = if (models.isEmpty()) null else PaddleOcr("$models/PP-OCRv6_det_small.onnx", "$models/PP-OCRv6_rec_small.onnx", threads = 2)
        for (f in File(dir).listFiles { f -> f.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
            val img = load(f); val t0 = System.nanoTime(); val live = DocBounds.detect(img); val ms = (System.nanoTime() - t0) / 1e6
            val q = if (ocr == null) live else DocBounds.detect(img, LineTracer.trace(ocr.textMap(img, 1600), img.width, img.height)); val n = f.name.removeSuffix(".jpg")
            File(out, "$n.q").writeText((q?.encode() ?: "-") + "\n" + (live?.encode() ?: "-"))
            val gt = File(dir, "$n.txt").takeIf { it.exists() }?.readText()?.trim()?.split(Regex("[ ,]+"))?.map { it.toFloat() }?.toFloatArray()
            fun err(a: Quad?) = if (a == null || gt == null) null else (0..3).maxOf { hypot((a.p[it * 2] - gt[it * 2]) * img.width, (a.p[it * 2 + 1] - gt[it * 2 + 1]) * img.height) } / maxOf(img.width, img.height) * 100
            if (gt != null) { val e = err(q); if (e == null || e > 3f) missed++ else errs += e }
            val r = q?.let { DocBounds.rectify(img, it) }; if (r != null) save(r, File(out, "$n.jpg"))
            println("BELGE $n puan=${q?.score} boy=${r?.width}x${r?.height} süre=${ms.toInt()}ms hata%=${err(q)} canlı%=${err(live)}")
        }
        ocr?.close(); if (errs.isNotEmpty()) println("BELGE OZET: ${errs.size} doğru, $missed kaçan; köşe hatası ort=%${errs.average()} en çok=%${errs.max()}")
    }
}

class QuadTest {
    @Test fun steadyQuadWaitsForStillness() {
        val s = SteadyQuad(); var t = 0L
        fun f(d: Float): Boolean { t += 250; return s.feed(Quad(floatArrayOf(.1f + d, .1f, .8f + d, .1f, .8f + d, .9f, .1f + d, .9f)), t) }
        for (d in listOf(0f, .05f, .1f, .1f, .101f)) assertEquals(false, f(d))
        assertEquals(true, f(.1f)); s.reset(); assertEquals(false, f(.1f)); repeat(3) { s.feed(null, t) }; assertEquals(null, s.shown)
    }
    @Test fun rotateAndEncode() {
        val q = Quad(floatArrayOf(.1f, .2f, .8f, .25f, .9f, .9f, .05f, .8f)); assertTrue(q.valid()); assertTrue(q.rotated(1).valid())
        assertEquals(0f, q.distance(q.rotated(1).rotated(3)), 1e-5f); assertEquals(0f, q.distance(Quad.decode(q.encode())!!), 1e-4f); assertEquals(null, Quad.decode("1,2")); assertTrue(!Quad(floatArrayOf(.8f, .2f, .1f, .25f, .9f, .9f, .05f, .8f)).valid())
        val r = q.rotated(1).p; assertEquals(1 - .8f, r[0], 1e-5f); assertEquals(.05f, r[1], 1e-5f)
    }
    /** Koyu masada eğik duran beyaz kâğıt; oran ve köşeler geri bulunur. */
    @Test fun findsPaperOnDesk() {
        val w = 900; val h = 1200; val px = ByteArray(w * h * 3); val c = floatArrayOf(180f, 200f, 700f, 240f, 760f, 1000f, 120f, 940f); val rnd = kotlin.random.Random(1)
        for (y in 0 until h) for (x in 0 until w) { val ins = (0..3).all { i -> val j = (i + 1) % 4; (c[j * 2] - c[i * 2]) * (y - c[i * 2 + 1]) - (c[j * 2 + 1] - c[i * 2 + 1]) * (x - c[i * 2]) > 0 }; val v = (if (ins) 215 else 90) + rnd.nextInt(-9, 10); for (k in 0..2) px[(y * w + x) * 3 + k] = v.toByte() }
        val q = DocBounds.detect(RasterImage(w, h, px))!!; for (i in 0..3) assertTrue(hypot(q.p[i * 2] * w - c[i * 2], q.p[i * 2 + 1] * h - c[i * 2 + 1]) < 7, "$i ${q.encode()}")
        assertEquals(null, DocBounds.detect(RasterImage(w, h, ByteArray(w * h * 3) { 120 })))
    }
}
