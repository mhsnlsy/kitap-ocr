package tr.kitapocr.core

class OrderItem(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val payload: Any)
class OrderGroup(val column: Int, val items: List<OrderItem>)

/** Özyinelemeli XY-kesme ile çok sütunlu sayfalarda okuma sırasını belirler. */
object ReadingOrder {
    fun order(items: List<OrderItem>): List<OrderGroup> {
        val groups = ArrayList<OrderGroup>()
        if (items.isEmpty()) return groups
        val heights = items.map { it.y1 - it.y0 }.sorted()
        val mh = heights[heights.size / 2].coerceAtLeast(4f)
        cut(items, mh, groups, 0)
        return groups
    }

    private fun cut(items: List<OrderItem>, mh: Float, out: MutableList<OrderGroup>, depth: Int) {
        if (items.size <= 1 || depth > 12) { emit(items, out); return }
        // 1) dikey boşluk (sütun) ara
        val byX = items.sortedBy { it.x0 }
        var maxX = byX[0].x1
        for (i in 1 until byX.size) {
            val it = byX[i]
            if (it.x0 - maxX >= mh * 1.0f && i >= 2 && byX.size - i >= 2 && wideEnough(byX, i)) {
                cut(byX.subList(0, i), mh, out, depth + 1)
                cut(byX.subList(i, byX.size), mh, out, depth + 1)
                return
            }
            if (it.x1 > maxX) maxX = it.x1
        }
        // 2) yatay boşluk ara
        val byY = items.sortedBy { it.y0 }
        var maxY = byY[0].y1
        for (i in 1 until byY.size) {
            val it = byY[i]
            if (it.y0 - maxY >= mh * 1.2f) {
                cut(byY.subList(0, i), mh, out, depth + 1)
                cut(byY.subList(i, byY.size), mh, out, depth + 1)
                return
            }
            if (it.y1 > maxY) maxY = it.y1
        }
        emit(items, out)
    }

    /** Sütun kesmesi yalnızca iki tarafta da uzun satırlar varsa yapılır; kısa hücreli tablolar satır satır okunur. */
    private fun wideEnough(byX: List<OrderItem>, i: Int): Boolean {
        val x0 = byX.minOf { it.x0 }; val x1 = byX.maxOf { it.x1 }
        val total = (x1 - x0).coerceAtLeast(1f)
        val left = byX.subList(0, i); val right = byX.subList(i, byX.size)
        fun meanW(l: List<OrderItem>) = l.map { it.x1 - it.x0 }.average().toFloat()
        return meanW(left) >= 0.2f * total && meanW(right) >= 0.2f * total
    }

    private fun emit(items: List<OrderItem>, out: MutableList<OrderGroup>) {
        if (items.isEmpty()) return
        out += OrderGroup(out.size, rowsLeftToRight(items))
    }

    /** İki kutunun dikey örtüşmesi, küçük kutunun yüksekliğinin oranı olarak. */
    fun vOverlap(a: OrderItem, b: OrderItem): Float {
        val ov = minOf(a.y1, b.y1) - maxOf(a.y0, b.y0)
        return ov / minOf(a.y1 - a.y0, b.y1 - b.y0).coerceAtLeast(1f)
    }

    /** İki kutunun yatay örtüşmesi, dar kutunun genişliğinin oranı olarak. */
    fun xOverlap(a: OrderItem, b: OrderItem): Float = (minOf(a.x1, b.x1) - maxOf(a.x0, b.x0)) / minOf(a.x1 - a.x0, b.x1 - b.x0).coerceAtLeast(1f)

    /**
     * Kutuları satırlara kümeler (dikey örtüşme ≥ %35, yatayda ayrık; eğri sayfada satır sonundaki ayrı tespit kutusu da aynı satıra girer),
     * satırları yukarıdan aşağı, satır içini soldan sağa sıralar.
     */
    fun rowsLeftToRight(items: List<OrderItem>): List<OrderItem> = rows(items).flatMap { r -> r.sortedBy { it.x0 } }

    fun rows(items: List<OrderItem>): List<List<OrderItem>> {
        val rows = ArrayList<MutableList<OrderItem>>()
        for (it in items.sortedBy { (it.y0 + it.y1) / 2 }) {
            var best = -1; var bestOv = 0.35f
            for ((i, r) in rows.withIndex()) {
                if (r.any { m -> xOverlap(m, it) > 0.3f }) continue // üst üste binen iki kutu aynı satırın parçaları olamaz (eğik sayfa)
                val ov = r.maxOf { m -> vOverlap(m, it) }
                if (ov >= bestOv) { bestOv = ov; best = i }
            }
            if (best >= 0) rows[best].add(it) else rows.add(mutableListOf(it))
        }
        rows.sortBy { r -> r.map { (it.y0 + it.y1) / 2 }.average() }
        return rows
    }
}
