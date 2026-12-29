package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Loş/bulanık fotoğraf: temizlenmiş kopyayla ikinci okuma, şüpheli sözcük işareti ve titrek çekim uyarısı. */
class BulanikTest {
    private val dogru = "şehrin gündelik yaşamını köklü biçimde değiştirdi limana giren her geminin yükü ayrıntılı olarak kayda geçiriliyordu".split(' ')
    private fun sonuc(ws: List<String?>, conf: Float = .9f) = OcrPageResult("", "tur", 1000, 1400, ws.mapIndexedNotNull { i, t -> t?.let { WordBox(it, .1f + (i % 5) * .15f, .1f + (i / 5) * .04f, .12f, .02f, conf, i / 5, 0) } }, 1)

    @Test fun goodPageIsNotReadTwice() {
        var n = 0; val r = HybridMerge.mergeBest(sonuc(dogru), sonuc(dogru)) { n++; sonuc(emptyList()) }
        assertEquals(0, n); assertEquals(dogru, r.words.map { it.text }); assertTrue(r.words.all { it.conf > .6f })
    }
    @Test fun emptyReadingIsReplacedByCleanedCopy() {
        val paddle = dogru.map { it.replace('ı', 'i') } // Paddle'ın olağan hatası
        val r = HybridMerge.mergeBest(sonuc(emptyList()), sonuc(paddle)) { sonuc(dogru) }
        assertEquals(dogru, r.words.map { it.text })
    }
    @Test fun worseOrFailedSecondReadingIsIgnored() {
        val yarim = dogru.mapIndexed { i, w -> if (i % 4 == 0) null else w }
        val a = HybridMerge.merge(sonuc(yarim), sonuc(dogru)).words
        assertEquals(a, HybridMerge.mergeBest(sonuc(yarim), sonuc(dogru)) { sonuc(emptyList()) }.words)
        assertEquals(a, HybridMerge.mergeBest(sonuc(yarim), sonuc(dogru)) { error("bellek") }.words)
    }
    @Test fun disputedUnknownWordIsMarked() {
        val t = dogru.toMutableList().also { it[2] = "yaşarnınj" }; val p = dogru.toMutableList().also { it[2] = "yaşamnıl" }
        val r = HybridMerge.merge(sonuc(t), sonuc(p)).words
        assertTrue(r[2].conf < .6f); assertEquals(1, r.count { it.conf < .6f })
    }
    @Test fun shakyPhotoIsReported() {
        fun ws(n: Int, bad: Int) = List(n) { WordBox("a", 0f, 0f, .1f, .1f, if (it < bad) Consensus.DOUBT else .9f) }
        assertTrue(HybridMerge.shaky(ws(100, 30))); assertFalse(HybridMerge.shaky(ws(100, 8))); assertFalse(HybridMerge.shaky(ws(12, 6)))
    }
    @Test fun foreignLettersBecomeTurkishOnlyWhenTheWordIsKnown() {
        if (!Lexicon.available) return
        assertEquals("bugünkü", Consensus.repairWord("bugūnkū")); assertEquals("yükümlü.", Consensus.repairWord("yükümlū."))
        assertEquals("dīvān", Consensus.repairWord("dīvān")); assertEquals("Sūfī", Consensus.repairWord("Sūfī"))
    }
    @Test fun readableKeepsSizeAndEvensLight() {
        val w = 320; val h = 240; val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) { val v = if (y % 24 in 8..11 && x % 6 < 3) 14 else 40 + x * 50 / w; for (c in 0..2) rgb[(y * w + x) * 3 + c] = v.toByte() }
        val g = ImageOps.readable(RasterImage(w, h, rgb)); assertEquals(w * h, g.data.size)
        fun at(x: Int, y: Int) = g.data[y * w + x].toInt() and 255
        assertTrue(at(12, 20) > 200 && at(305, 20) > 200, "${at(12, 20)} ${at(305, 20)}"); assertTrue(at(151, 9) < 110, "${at(151, 9)}")
    }
}
