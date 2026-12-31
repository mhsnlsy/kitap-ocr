package tr.kitapocr.core

import kotlin.math.abs
import kotlin.test.*

class PdfPlanTest {
    private fun near(a: List<Double>, b: List<Double>) = assertTrue(a.size == b.size && a.indices.all { abs(a[it] - b[it]) < 1e-9 }, "$a $b")
    private fun PdfPlan.ids() = sheets.map { it.id }

    @Test fun imzaYeri() {
        // hangi yönde konursa konsun ekranda aynı dikdörtgende dik görünür
        for (q in 0..3) near(listOf(.2, .5, .5, .5, .2, .4), PdfMark.place(.2, .4, .3, .1, q, "i").shown(q))
        // düz sayfada: sol alttan başlayan dik resim
        near(listOf(180.0, 0.0, 0.0, 80.0, 130.0, 420.0), PdfMark.place(.2, .4, .3, .1, 0, "i").matrix(10.0, 20.0, 600.0, 800.0))
        // saat yönünde çeyrek dönük sayfada resim içerikte saat yönünün tersine yatar: x ekseni yukarı bakar
        val m = PdfMark.place(.2, .4, .3, .1, 1, "i").matrix(0.0, 0.0, 600.0, 800.0); near(listOf(0.0, 240.0, -60.0, 0.0, 300.0, 160.0), m)
        // sayfa bir daha dönerse imza da onunla döner
        near(listOf(.5, .2, .5, .5, .6, .2), PdfMark.place(.2, .4, .3, .1, 0, "i").shown(1))
    }

    @Test fun sira() {
        val p = PdfPlan().add(0, 3).add(1, 2); assertEquals(listOf(1, 2, 3, 4, 5), p.ids()); assertEquals(listOf(0 to 0, 0 to 1, 0 to 2, 1 to 0, 1 to 1), p.sheets.map { it.file to it.page })
        assertEquals(listOf(1, 2, 4, 5, 3), p.move(setOf(4, 5), -1).ids()); assertEquals(listOf(3, 1, 2, 4, 5), p.move(setOf(1, 2), 1).ids()); assertFalse(p.canMove(setOf(1, 2), -1)); assertTrue(p.canMove(setOf(1, 3), -1))
        assertEquals(listOf(4, 5, 1, 2, 3), p.moveToEnd(setOf(4, 5), true).ids()); assertEquals(listOf(2, 3, 4, 5, 1), p.moveToEnd(setOf(1), false).ids())
        assertEquals(listOf(3, 4, 5, 6), p.remove(setOf(1, 2)).add(2, 1).ids()); assertEquals(3, p.turn(setOf(2), -1).sheets[1].turn)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5)), p.every(2).map { l -> l.map { it.id } }); assertEquals(listOf(listOf(1, 2), listOf(3, 4, 5)), p.before(setOf(3)).map { l -> l.map { it.id } }); assertEquals(1, p.before(setOf(1)).size)
    }
}
