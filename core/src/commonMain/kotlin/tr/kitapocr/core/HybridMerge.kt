package tr.kitapocr.core

/**
 * Karma mod: Tesseract sonucu temel alınır (Türkçe ı/i/İ ve düz metinde daha doğrudur);
 * Tesseract'ın hiç okumadığı ya da düşük güvenle (çöp) okuduğu bölgelerdeki (harita etiketi, fotoğraf içi yazı vb.)
 * PaddleOCR kelimeleri eklenir.
 */
object HybridMerge {
    private class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        fun contains(cx: Float, cy: Float) = cx in x0..x1 && cy in y0..y1
    }

    private fun lines(words: List<WordBox>): List<List<WordBox>> {
        val out = ArrayList<MutableList<WordBox>>(); var key: Pair<Int, Int>? = null
        for (w in words) { val k = Pair(w.block, w.line); if (k != key) { out.add(ArrayList()); key = k }; out.last().add(w) }
        return out
    }

    private fun box(ws: List<WordBox>) = Box(ws.minOf { it.x }, ws.minOf { it.y }, ws.maxOf { it.x + it.w }, ws.maxOf { it.y + it.h })

    /**
     * Cilt gölgesi, masa deseni ve sayfa kenarı Tesseract'ta "—", ":" ya da anlamsız hecelere dönüşür. Metin tespit modelinin
     * o yerde hiç yazı görmediği kelime, güveni yüksek gerçek bir sözcük değilse atılır. Satır başındaki konuşma çizgisi korunur.
     */
    private fun isShadow(w: WordBox, boxes: List<Box>, asp: Float): Boolean {
        val cx = w.x + w.w / 2; val cy = w.y + w.h / 2; val word = w.text.count { it.isLetterOrDigit() }
        val near = boxes.filter { b -> val h = b.y1 - b.y0; cy in b.y0 - h * 0.4f..b.y1 + h * 0.4f }
        if (near.any { b -> val m = (b.y1 - b.y0) / asp * 0.35f; cx in b.x0 - m..b.x1 + m }) return false
        if (word == 0) return !(w.conf >= 0.6f && w.text.any { it in "-–—•" } && near.any { b -> val g = (b.x0 - (w.x + w.w)) * asp / (b.y1 - b.y0); g in 0f..1.6f })
        return w.conf < 0.8f || word < 3 && w.conf < 0.92f
    }

    /**
     * Dipnot çizgisi ya da arkadan geçen yazı, altındaki satırın tespit kutusuna değdiğinde [isShadow] elemez ("ZE TE SARE NE SEA A").
     * Düşük güvenli satırın hiçbir sözcüğünü Paddle aynı yerde görmemişse satır atılır; orada gerçek yazı varsa Paddle'ınki kalır.
     */
    private fun isPhantom(l: List<WordBox>, paddle: List<WordBox>): Boolean {
        val mean = l.map { it.conf }.average(); if (mean >= 0.85) return false
        fun key(t: String) = BookCompiler.fold(t).replace(" ", "")
        var off = true
        for (w in l) for (p in paddle) {
            if (minOf(w.x + w.w, p.x + p.w) <= maxOf(w.x, p.x)) continue
            val dy = kotlin.math.abs(w.y + w.h / 2 - p.y - p.h / 2); if (dy > p.h) continue
            if (dy < p.h * 0.3f) off = false
            val a = key(w.text); val b = key(p.text); val n = maxOf(a.length, b.length)
            if (a.isNotEmpty() && (a == b || a.length >= 3 && a in b || n >= 4 && TextMetrics.levenshtein(a.toList(), b.toList()) <= n / 3)) return false
        }
        return off || mean < 0.6
    }

    /** Tesseract'ın çöpü ("helin") ya da sözcüğün yalnız bir parçası ("lah"), Paddle'ın güvenle okuduğu sözcüğün (rağmen, İnşallah) önünü kapatmasın. */
    private fun hides(w: WordBox, tess: List<WordBox>, paddle: List<WordBox>): Boolean {
        fun ox(a: WordBox, b: WordBox) = minOf(a.x + a.w, b.x + b.w) - maxOf(a.x, b.x)
        fun oy(a: WordBox, b: WordBox) = minOf(a.y + a.h, b.y + b.h) - maxOf(a.y, b.y)
        val over = paddle.filter { p -> p.conf >= 0.8f && p.text.any { it.isLetter() } && ox(w, p) >= 0.35f * minOf(w.w, p.w) && oy(w, p) >= 0.3f * minOf(w.h, p.h) }
        if (over.isEmpty()) return false
        val k = Consensus.split(w.text).core
        if (w.conf < 0.4f) return over.none { Consensus.split(it.text).core == k }
        val p = over.singleOrNull() ?: return false; val c = Consensus.split(p.text).core
        return k.isNotEmpty() && k.length < c.length && (c.endsWith(k) || c.startsWith(k)) && w.w < p.w * 0.65f && Lexicon.contains(c) &&
            tess.none { it !== w && ox(it, p) > 0.2f * it.w && oy(it, p) >= 0.3f * minOf(it.h, p.h) } // kalanını da okuduysa boşluk farkıdır
    }

    /** Paddle'ın gördüğü sözcüklerin ne kadarını Tesseract aynı yerde aynı biçimde okumuş (0..1). */
    fun agreement(tess: OcrPageResult, paddle: OcrPageResult): Float {
        fun core(t: String) = BookCompiler.fold(Consensus.split(t).core)
        val ps = paddle.words.filter { w -> w.text.count { it.isLetterOrDigit() } >= 2 }; if (ps.isEmpty()) return 1f
        return ps.count { p -> val cx = p.x + p.w / 2; val cy = p.y + p.h / 2; val k = core(p.text)
            tess.words.any { t -> cx in t.x - t.w * .3f..t.x + t.w * 1.3f && kotlin.math.abs(t.y + t.h / 2 - cy) < maxOf(t.h, p.h) * .7f && core(t.text) == k } }.toFloat() / ps.size
    }

    /** Bu oranın altında iki motor aynı sayfayı okumuyor demektir (temiz sayfada ≈0,98). */
    const val ENOUGH = 0.93f

    /**
     * Özgün görüntüyle okunan sonuç iki motorda tutarlıysa onu kullanır; değilse Tesseract'ı temizlenmiş kopyayla ([again], bkz. [ImageOps.readable])
     * bir kez daha çalıştırır ve Paddle'la daha çok anlaşan okumayı seçer. Temizleme her sayfada açık olsaydı tablo gibi sayfaları bozardı.
     */
    fun mergeBest(tess: OcrPageResult, paddle: OcrPageResult, again: () -> OcrPageResult): OcrPageResult {
        val a = agreement(tess, paddle); if (a >= ENOUGH) return merge(tess, paddle)
        val t = try { again() } catch (_: Throwable) { return merge(tess, paddle) } // bellek yetmezse eldeki okuma geçerlidir
        val spent = tess.durationMs + t.durationMs + paddle.durationMs
        return merge(if (agreement(t, paddle) > a) t else tess, paddle, spent)
    }

    /** Sözcüklerin bu kadarı şüpheliyse fotoğraf titrek ya da çok bulanıktır; sayfa yeniden çekilmelidir. */
    const val SHAKY = 0.15f
    fun shaky(words: List<WordBox>, low: Float = Consensus.DOUBT + .01f): Boolean = words.size >= 30 && words.count { it.conf <= low } > words.size * SHAKY

    fun merge(tess: OcrPageResult, paddle: OcrPageResult, durationMs: Long = tess.durationMs + paddle.durationMs): OcrPageResult {
        val paddleLines = lines(paddle.words)
        val paddleBoxes = paddleLines.map { box(it) }
        val paddleConf = paddleLines.map { l -> l.map { it.conf }.average().toFloat() }

        // 1) Tesseract'ın düşük güvenli kelimesi, daha güvenli bir Paddle satırının içindeyse Tesseract kelimesini at
        val asp = tess.imageWidth.toFloat() / tess.imageHeight
        val enough = paddle.words.size >= 15
        val tessSeen = tess.words.filter { w ->
            if (enough && isShadow(w, paddleBoxes, asp)) return@filter false
            if (w.conf >= 0.6f) return@filter true
            val cx = w.x + w.w / 2; val cy = w.y + w.h / 2
            val idx = paddleBoxes.indexOfFirst { it.contains(cx, cy) }
            !(idx >= 0 && paddleConf[idx] > w.conf + 0.25f)
        }
        val rule = if (enough) lines(tessSeen).filter { isPhantom(it, paddle.words) }.flatten().toSet() else emptySet()
        val keptTess = tessSeen.filterNot { it in rule || enough && hides(it, tessSeen, paddle.words) }
        val tessLines = lines(keptTess)

        // 2) Paddle kelimesi ancak bir Tesseract KELİMESİYLE örtüşüyorsa "kapsanmış" sayılır. (Satır kutusuna bakmak, Tesseract'ın
        //    atladığı ya da elenen satır içi sözcüklerin tümüyle kaybolmasına yol açıyordu.)
        fun covered(w: WordBox): Boolean = keptTess.any { t ->
            val ox = minOf(w.x + w.w, t.x + t.w) - maxOf(w.x, t.x)
            val oy = minOf(w.y + w.h, t.y + t.h) - maxOf(w.y, t.y)
            ox >= 0.35f * minOf(w.w, t.w) && oy >= 0.3f * minOf(w.h, t.h)
        }
        val extras = paddleLines.map { l -> l.filter { !covered(it) }.map { Consensus.doubt(it) } }.filter { it.isNotEmpty() }

        // 3) Eksik kelime var olan bir Tesseract satırının hizasındaysa o satırın içine, soldan sağa yerine konur; yeni paragraf açmaz.
        val rows = tessLines.map { it.toMutableList() }
        val loose = ArrayList<List<WordBox>>()
        for (e in extras) {
            val rest = ArrayList<WordBox>()
            for (w in e) {
                var best = -1; var bestOv = 0.4f
                for ((i, r) in rows.withIndex()) {
                    // eğri/eğik sayfa: satırın tamamı yerine en yakın sözcüğüyle karşılaştır
                    val near = r.minBy { t -> maxOf(t.x - (w.x + w.w), w.x - (t.x + t.w), 0f) }
                    val gap = maxOf(near.x - (w.x + w.w), w.x - (near.x + near.w), 0f)
                    if (gap * tess.imageWidth > 2.5f * maxOf(near.h, w.h) * tess.imageHeight) continue // başka sütun
                    val ov = (minOf(w.y + w.h, near.y + near.h) - maxOf(w.y, near.y)) / minOf(w.h, near.h).coerceAtLeast(1e-5f)
                    if (ov > bestOv) { bestOv = ov; best = i }
                }
                if (best < 0) rest += w
                else { val r = rows[best]; val at = r.indexOfFirst { it.x + it.w / 2 > w.x + w.w / 2 }.let { if (it < 0) r.size else it }
                    r.add(at, w.copy(block = r.first().block, line = r.first().line)) }
            }
            if (rest.isNotEmpty()) loose += rest
        }

        fun cy(ws: List<WordBox>) = ws.map { it.y + it.h / 2 }.average().toFloat()
        val ordered = ArrayList<Pair<List<WordBox>, Boolean>>() // (satır, tesseract mı)
        for (l in rows) ordered += Pair<List<WordBox>, Boolean>(l, true)
        for (e in loose.sortedBy { cy(it) }) {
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
        // 4) İki motorun aynı konumdaki farklı okumaları (ı/i, u/ü, g/ğ, c/ç, o/ö, s/ş ve noktalama) sözlük + güvenle çözülür
        val final = Consensus.reconcile(out, paddle.words)
        return OcrPageResult("Karma (Tesseract + PaddleOCR)", BookLang.tesseract(BookLang.current), tess.imageWidth, tess.imageHeight, final, durationMs)
    }
}
