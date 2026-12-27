package tr.kitapocr.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookupFrameTest {
    @Test fun google() {
        val j = """{"kind":"books#volumes","totalItems":1,"items":[{"volumeInfo":{"title":"Çalıkuşu","subtitle":"Roman","authors":["Reşat Nuri Güntekin"],"publisher":"Can Yayınları","publishedDate":"2019-05-01","language":"tr"}}]}"""
        assertEquals(BookInfo("Çalıkuşu: Roman", "Reşat Nuri Güntekin", "Can Yayınları", "2019", "tr"), BookLookup.parseGoogle(j))
        assertNull(BookLookup.parseGoogle("""{"kind":"books#volumes","totalItems":0}"""))
        assertNull(BookLookup.parseGoogle("bozuk"))
    }

    @Test fun openLibrary() {
        val j = """{"ISBN:9780306406157":{"title":"Example","authors":[{"name":"A. One"},{"name":"B. Two"}],"publishers":[{"name":"Pub"}],"publish_date":"May 3, 1999"}}"""
        assertEquals(BookInfo("Example", "A. One, B. Two", "Pub", "1999"), BookLookup.parseOpenLibrary(j))
        assertNull(BookLookup.parseOpenLibrary("{}"))
    }

    private fun gray(code: String, scale: Int, noise: Boolean): Triple<ByteArray, Int, Int> {
        val m = MultiFormatWriter().encode(code, BarcodeFormat.EAN_13, 95, 40)
        val q = 40; val w = m.width * scale + q * 2; val h = m.height * scale + q * 2
        val b = ByteArray(w * h) { 255.toByte() }
        for (y in 0 until m.height * scale) for (x in 0 until m.width * scale) if (m[x / scale, y / scale]) b[(y + q) * w + x + q] = 0
        if (noise) { val r = java.util.Random(2); for (i in b.indices) b[i] = ((b[i].toInt() and 255) + r.nextInt(50) - 25).coerceIn(0, 255).toByte() }
        return Triple(b, w, h)
    }

    @Test fun decodeLuma() {
        val code = "9789750719387"
        val (b, w, h) = gray(code, 3, true)
        assertEquals(code, Isbn.decodeLuma(b, w, h, 0))
        // sensör görüntüsü 90° dönük gelirse (rotationDegrees = 90) dik hâle getirilip okunmalı
        val rot = ByteArray(b.size); for (y in 0 until h) for (x in 0 until w) rot[x * h + (h - 1 - y)] = b[y * w + x]
        assertEquals(code, Isbn.decodeLuma(rot, h, w, 270))
        assertEquals(code, Isbn.decodeLuma(rot, h, w, 0))
        assertNull(Isbn.decodeLuma(ByteArray(w * h) { 200.toByte() }, w, h, 0))
    }

    private fun load(n: String): Triple<IntArray, Int, Int> {
        val im = ImageIO.read(File("/work/testset/$n"))
        val px = IntArray(im.width * im.height); im.getRGB(0, 0, im.width, im.height, px, 0, im.width)
        return Triple(px, im.width, im.height)
    }

    @Test fun frameDiff() {
        if (!File("/work/testset/sayfa01.jpg").exists()) return
        val (p1, w1, h1) = load("sayfa01.jpg")
        val t1 = FrameDiff.thumb(p1, w1, h1)
        // aynı sayfa, hafif kayma + gürültü
        val sh = IntArray(p1.size); val r = java.util.Random(3)
        for (y in 0 until h1) for (x in 0 until w1) {
            val sx = (x + 6).coerceAtMost(w1 - 1); val sy = (y + 4).coerceAtMost(h1 - 1)
            val c = p1[sy * w1 + sx]; val n = r.nextInt(30) - 15
            fun ch(v: Int) = (v + n).coerceIn(0, 255)
            sh[y * w1 + x] = (0xFF shl 24) or (ch((c shr 16) and 255) shl 16) or (ch((c shr 8) and 255) shl 8) or ch(c and 255)
        }
        val same = FrameDiff.ncc(t1, FrameDiff.thumb(sh, w1, h1))
        var worstOther = -1f
        for (n in listOf("sayfa02.jpg", "sayfa03.jpg", "sayfa04.jpg", "sayfa05.jpg", "sayfa06.jpg", "sayfa07.jpg")) {
            val (p, w, h) = load(n); worstOther = maxOf(worstOther, FrameDiff.ncc(t1, FrameDiff.thumb(p, w, h)))
        }
        println("ncc aynı=$same en yüksek farklı=$worstOther")
        assertTrue(same > FrameDiff.SAME_PAGE, "aynı sayfa $same")
        assertTrue(worstOther < FrameDiff.SAME_PAGE, "farklı sayfa $worstOther")
    }
}
