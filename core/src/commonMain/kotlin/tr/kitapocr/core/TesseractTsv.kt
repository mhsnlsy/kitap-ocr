package tr.kitapocr.core

/** Tesseract JNI köprüsünün sekmeli çıktısını (blok, satır, x, y, w, h, güven 0..100, metin) [WordBox] listesine çevirir. */
object TesseractTsv {
    fun parse(tsv: String, imageW: Int, imageH: Int, engineName: String, durationMs: Long, language: String = BookLang.tesseract(BookLang.current)): OcrPageResult {
        val words = ArrayList<WordBox>()
        var lineNo = -1; var lastKey = Pair(-1, -1)
        for (ln in tsv.lineSequence()) {
            if (ln.isBlank()) continue
            val p = ln.split('\t', limit = 8)
            if (p.size < 8) continue
            val block = p[0].toIntOrNull() ?: continue; val line = p[1].toIntOrNull() ?: continue
            val x = p[2].toFloatOrNull() ?: continue; val y = p[3].toFloat(); val w = p[4].toFloat(); val h = p[5].toFloat()
            val conf = (p[6].toFloatOrNull() ?: 0f) / 100f
            val key = Pair(block, line)
            if (key != lastKey) { lineNo++; lastKey = key }
            words += WordBox(TurkishText.fix(p[7]), (x / imageW).coerceIn(0f, 1f), (y / imageH).coerceIn(0f, 1f),
                (w / imageW).coerceIn(0f, 1f), (h / imageH).coerceIn(0f, 1f), conf.coerceIn(0f, 1f), lineNo, block)
        }
        return OcrPageResult(engineName, language, imageW, imageH, words, durationMs)
    }
}
