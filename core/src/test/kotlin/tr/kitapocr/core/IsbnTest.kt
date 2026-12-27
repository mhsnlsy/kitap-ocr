package tr.kitapocr.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IsbnTest {
    @Test fun normalize() {
        assertEquals("9780306406157", Isbn.normalize("978-0-306-40615-7"))
        assertEquals("9780306406157", Isbn.normalize("0-306-40615-2"))
        assertEquals("9780306406157", Isbn.normalize("ISBN 0306406152"))
        assertNull(Isbn.normalize("9780306406158"))
        assertNull(Isbn.normalize("1234567890123"))
        assertNull(Isbn.normalize("abc"))
        assertEquals("9789750719387", Isbn.normalize("9789750719387").also { println("tr isbn ok: $it") }.takeIf { true } ?: "")
    }

    private fun render(code: String, scale: Int, quiet: Int, rotate: Boolean, noise: Boolean): Triple<IntArray, Int, Int> {
        val m = MultiFormatWriter().encode(code, BarcodeFormat.EAN_13, 95, 40)
        val bw = m.width; val bh = m.height
        var w = bw * scale + quiet * 2; var h = bh * scale + quiet * 2
        var px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 0 until bh * scale) for (x in 0 until bw * scale) if (m[x / scale, y / scale]) px[(y + quiet) * w + x + quiet] = 0xFF000000.toInt()
        if (noise) { val r = java.util.Random(1); for (i in px.indices) { val g = (px[i] and 0xFF) + r.nextInt(60) - 30; val c = g.coerceIn(0, 255); px[i] = (0xFF shl 24) or (c shl 16) or (c shl 8) or c } }
        if (rotate) { val o = IntArray(px.size); for (y in 0 until h) for (x in 0 until w) o[x * h + (h - 1 - y)] = px[y * w + x]; px = o; val t = w; w = h; h = t }
        return Triple(px, w, h)
    }

    @Test fun decodeBarcode() {
        for (code in listOf("9789750719387", "9780306406157")) for (rot in listOf(false, true)) for (sc in listOf(2, 4)) {
            val (px, w, h) = render(code, sc, 40, rot, noise = sc == 4)
            assertEquals(code, Isbn.decode(px, w, h), "code=$code rot=$rot sc=$sc")
        }
    }
}
