package tr.kitapocr.core

/** Sayfa numarası satırlarını (sayfanın en üst/alt şeridinde, tek başına duran sayılar) OCR sonucundan çıkarır. */
object PageNumbers {
    private val numberLine = Regex("^[\\-\\u2013\\u2014.\\u2022\\u00B7\\s]*([0-9]{1,4}|[ivxlcdmIVXLCDM]{1,7})[\\-\\u2013\\u2014.\\u2022\\u00B7\\s]*$")

    fun strip(words: List<WordBox>, edge: Float = 0.12f): List<WordBox> {
        if (words.isEmpty()) return words
        val remove = HashSet<Pair<Int, Int>>()
        for ((key, ws) in words.groupBy { it.block to it.line }) {
            if (ws.size > 4) continue
            val cy = ws.map { it.y + it.h / 2 }.average()
            if (cy > edge && cy < 1 - edge) continue
            val text = ws.joinToString(" ") { it.text }
            val m = numberLine.matchEntire(text) ?: continue
            // roma rakamı olarak yalnızca büyük/küçük harfin tamamı roma rakamıysa ve satırda başka kelime yoksa
            if (m.groupValues[1].any { it.isLetter() } && ws.count { it.text.any { c -> c.isLetter() } } != 1) continue
            remove += key
        }
        return if (remove.isEmpty()) words else words.filter { (it.block to it.line) !in remove }
    }
}
