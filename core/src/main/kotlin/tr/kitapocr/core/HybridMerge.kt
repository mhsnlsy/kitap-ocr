package tr.kitapocr.core

/**
 * Karma mod: Tesseract sonucu temel alınır (Türkçe ı/i/İ ve düz metinde daha doğrudur);
 * Tesseract'ın hiç okumadığı ya da düşük güvenle (çöp) okuduğu bölgelerdeki (harita etiketi, fotoğraf içi yazı vb.)
 * PaddleOCR kelimeleri eklenir.
 */
object HybridMerge {
    private class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        fun contains(cx: Float, cy: Float, padY: Float) = cx >= x0 && cx <= x1 && cy >= y0 - padY && cy <= y1 + padY
    }

    private fun lines(words: List<WordBox>): List<List<WordBox>> {
        val out = ArrayList<MutableList<WordBox>>(); var key: Pair<Int, Int>? = null
        for (w in words) { val k = Pair(w.block, w.line); if (k != key) { out.add(ArrayList()); key = k }; out.last().add(w) }
        return out
    }

    private fun box(ws: List<WordBox>) = Box(ws.minOf { it.x }, ws.minOf { it.y }, ws.maxOf { it.x + it.w }, ws.maxOf { it.y + it.h })

    private fun wordBox(w: WordBox) = Box(w.x, w.y, w.x + w.w, w.y + w.h)

    fun merge(tess: OcrPageResult, paddle: OcrPageResult, durationMs: Long = tess.durationMs + paddle.durationMs): OcrPageResult {
        val paddleLines = lines(paddle.words)
        val paddleBoxes = paddleLines.map { box(it) }
        val paddleConf = paddleLines.map { l -> l.map { it.conf }.average().toFloat() }

        // 1) Tesseract'ın düşük güvenli kelimesi, daha güvenli bir Paddle satırının içindeyse Tesseract kelimesini at
        val keptTess = tess.words.filter { w ->
            if (w.conf >= 0.6f) return@filter true
            val cx = w.x + w.w / 2; val cy = w.y + w.h / 2
            val idx = paddleBoxes.indexOfFirst { it.contains(cx, cy, 0f) }
            !(idx >= 0 && paddleConf[idx] > w.conf + 0.25f)
        }
        val tessLines = lines(keptTess)
        val tessBoxes = tessLines.map { box(it) }

        // 2) Paddle kelimesi, Tesseract satır kutusunun (dikeyde biraz genişletilmiş) içine düşüyorsa "kapsanmış" sayılır
        fun covered(w: WordBox): Boolean {
            val cx = w.x + w.w / 2; val cy = w.y + w.h / 2
            return tessBoxes.any { it.contains(cx, cy, w.h * 0.3f) } || keptTess.any { wordBox(it).contains(cx, cy, 0f) }
        }
        val extras = paddleLines.map { l -> l.filter { !covered(it) } }.filter { it.isNotEmpty() }

        fun cy(ws: List<WordBox>) = ws.map { it.y + it.h / 2 }.average().toFloat()
        val ordered = ArrayList<Pair<List<WordBox>, Boolean>>() // (satır, tesseract mı)
        for (l in tessLines) ordered += Pair<List<WordBox>, Boolean>(l, true)
        for (e in extras.sortedBy { cy(it) }) {
            val ecy = cy(e)
            var idx = ordered.indexOfFirst { cy(it.first) > ecy }
            if (idx < 0) idx = ordered.size
            ordered.add(idx, Pair(e, false))
        }
        val out = ArrayList<WordBox>()
        var lineNo = 0; var blockNo = 0; var prevBlock = Int.MIN_VALUE; var prevTess = true
        for ((ws, isTess) in ordered) {
            val b = ws.first().block
            if (out.isNotEmpty() && (!isTess || !prevTess || b != prevBlock)) blockNo++
            for (w in ws) out += w.copy(line = lineNo, block = blockNo)
            lineNo++; prevBlock = b; prevTess = isTess
        }
        // 3) İki motorun aynı konumdaki farklı okumaları (ı/i, u/ü, g/ğ, c/ç, o/ö, s/ş ve noktalama) sözlük + güvenle çözülür
        val final = Consensus.reconcile(out, paddle.words)
        return OcrPageResult("Karma (Tesseract + PaddleOCR)", "tur", tess.imageWidth, tess.imageHeight, final, durationMs)
    }
}
