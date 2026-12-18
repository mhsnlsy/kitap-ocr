package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnitTests {
    @Test fun cerWerBasics() {
        val r = TextMetrics.evaluate("Işık ağaç şu", "Isık agaç su")
        assertEquals(12, r.refChars)
        assertEquals(3, r.charEdits)
        assertEquals(3, r.turkishCharErrors)
    }

    @Test fun cerIdentical() {
        val r = TextMetrics.evaluate("Çanakkale Boğazı", "Çanakkale  Boğazı\n")
        assertEquals(0.0, r.cer); assertEquals(0.0, r.wer); assertEquals(0, r.turkishCharErrors)
    }

    @Test fun werCountsWords() {
        val r = TextMetrics.evaluate("bir iki üç dört", "bir iki uc dört")
        assertEquals(0.25, r.wer)
        assertEquals(2, r.turkishCharErrors)
    }

    @Test fun alignerKeepsBoxes() {
        val orig = listOf(
            WordBox("Çanakkale", 0.1f, 0.1f, 0.2f, 0.02f, 0.9f, 0), WordBox("Boğazı", 0.31f, 0.1f, 0.1f, 0.02f, 0.4f, 0),
            WordBox("1915", 0.42f, 0.1f, 0.05f, 0.02f, 0.9f, 0))
        val a = WordAligner.align(orig, "Çanakkale Boğazı'ndaki 1915")
        assertEquals(3, a.size); assertEquals("Boğazı'ndaki", a[1].text); assertEquals(orig[1].x, a[1].x)
        val b = WordAligner.align(orig, "Çanakkale Boğazı yeni 1915")
        assertEquals(4, b.size); assertTrue(b.map { it.text } == listOf("Çanakkale", "Boğazı", "yeni", "1915"))
    }

    @Test fun readingOrderTwoColumns() {
        fun item(x: Float, y: Float, id: String) = OrderItem(x, y, x + 300f, y + 20f, id)
        val items = listOf(item(10f, 10f, "L1"), item(10f, 40f, "L2"), item(10f, 70f, "L3"),
            item(400f, 10f, "R1"), item(400f, 40f, "R2"), item(400f, 70f, "R3"))
        val g = ReadingOrder.order(items)
        assertEquals(listOf("L1", "L2", "L3", "R1", "R2", "R3"), g.flatMap { it.items.map { i -> i.payload as String } })
    }
}
