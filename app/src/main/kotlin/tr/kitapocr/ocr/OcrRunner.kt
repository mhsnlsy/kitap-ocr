package tr.kitapocr.ocr

import tr.kitapocr.tx
import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tr.kitapocr.core.GrayImage
import tr.kitapocr.core.HybridMerge
import tr.kitapocr.core.ImageOps
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.PaddleOcr
import tr.kitapocr.core.RasterImage
import tr.kitapocr.core.WordBox
import tr.kitapocr.core.toPlainText
import tr.kitapocr.data.EngineChoice
import tr.kitapocr.data.PageEntity
import tr.kitapocr.data.PageStatus
import tr.kitapocr.data.Prefs
import tr.kitapocr.data.Repository
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin

val OcrJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Motor örneklerini tutar; bellek için iş bitince [release] çağrılır. */
class Engines(private val ctx: Context, private val store: ModelStore, private val prefs: Prefs) {
    private var paddle: PaddleOcr? = null
    private var paddleThreads = 0
    private var tess: TesseractEngine? = null
    private var tessBest = true

    @Synchronized fun paddle(): PaddleOcr {
        store.ensure()
        val t = prefs.threads()
        if (paddle == null || paddleThreads != t) {
            paddle?.close()
            paddle = PaddleOcr(store.paddleDet.path, store.paddleRec.path, threads = t)
            paddleThreads = t
        }
        return paddle!!
    }

    private var tessLang = ""

    /** [lang]: kitap dili ("tr"/"en"). Bellek için aynı anda tek dil yüklü tutulur. */
    @Synchronized fun tesseract(lang: String): TesseractEngine {
        store.ensure()
        if (tess == null || tessBest != prefs.tessBest || tessLang != lang) {
            tess?.close(); tess = null; tessBest = prefs.tessBest; tessLang = lang
            tess = TesseractEngine(store.tessDir(tessBest).path, tr.kitapocr.core.BookLang.tesseract(lang))
        }
        return tess!!
    }

    @Synchronized fun release() { paddle?.close(); paddle = null; tess?.close(); tess = null }
}

/** Satır izleme için tespit haritasının uzun kenarı. */
private const val MAP_SIDE = 1600

class OcrRunner(private val ctx: Context, private val repo: Repository, private val prefs: Prefs, val engines: Engines) {

    class Prepared(val rgb: RasterImage, val gray: GrayImage?, val skew: Float, val processedForPaddle: RasterImage)

    /** Orijinal görüntüyü DEĞİŞTİRMEDEN işlem için ayrı bir türev oluşturur. */
    fun prepare(page: PageEntity): Prepared {
        val bmp = BitmapIo.decodeSampled(page.imagePath, prefs.maxSide)
        var rgb = BitmapIo.toRaster(bmp); bmp.recycle()
        var skew = 0f
        if (prefs.preDeskew) {
            skew = ImageOps.estimateSkew(ImageOps.toGray(rgb))
            if (kotlin.math.abs(skew) > 0.15f) rgb = ImageOps.rotate(rgb, -skew) else skew = 0f
        }
        var gray: GrayImage? = null
        if (prefs.preGray || prefs.preContrast || prefs.preDenoise || prefs.preAdaptive) {
            var g = ImageOps.toGray(rgb)
            if (prefs.preContrast) g = ImageOps.stretchContrast(g)
            if (prefs.preDenoise) g = ImageOps.denoise(g)
            if (prefs.preAdaptive) g = ImageOps.adaptiveThreshold(g)
            gray = g
        }
        val forPaddle = if (gray != null && !prefs.preAdaptive) gray.toRgb() else rgb
        return Prepared(rgb, gray, skew, forPaddle)
    }

    /** Eğiklik düzeltildiyse kutuları orijinal görüntü koordinatlarına geri çevirir. */
    private fun mapBack(r: OcrPageResult, skew: Float): OcrPageResult {
        if (skew == 0f) return r
        val rad = Math.toRadians((-skew).toDouble()); val c = cos(rad); val s = sin(rad)
        val w = r.imageWidth.toFloat(); val h = r.imageHeight.toFloat()
        val words = r.words.map { b ->
            val cx = (b.x + b.w / 2) * w - w / 2; val cy = (b.y + b.h / 2) * h - h / 2
            val nx = (c * cx + s * cy + w / 2).toFloat(); val ny = (-s * cx + c * cy + h / 2).toFloat()
            b.copy(x = (nx / w - b.w / 2).coerceIn(0f, 1f), y = (ny / h - b.h / 2).coerceIn(0f, 1f))
        }
        return r.copy(words = words)
    }

    fun runEngines(p: Prepared, choice: EngineChoice, lang: String, onProgress: ((Float) -> Unit)? = null, onWords: ((List<WordBox>) -> Unit)? = null): OcrPageResult =
        tr.kitapocr.core.BookLang.with(lang) { read(p, choice, lang, onProgress, onWords) }

    private fun read(p: Prepared, choice: EngineChoice, lang: String, onProgress: ((Float) -> Unit)?, onWords: ((List<WordBox>) -> Unit)?): OcrPageResult {
        val raw = when (choice) {
            EngineChoice.TESSERACT -> mapBack(engines.tesseract(lang).recognize(p.rgb, p.gray), p.skew)
            EngineChoice.PADDLE -> mapBack(engines.paddle().recognize(p.processedForPaddle, onProgress, onWords), p.skew)
            EngineChoice.HYBRID -> {
                val t = mapBack(engines.tesseract(lang).recognize(p.rgb, p.gray), p.skew)
                onProgress?.invoke(0.3f)
                val d = mapBack(engines.paddle().recognize(p.processedForPaddle, { onProgress?.invoke(0.3f + 0.7f * it) }, onWords), p.skew)
                // kullanıcı Ayarlar'dan kendi ön işlemesini seçtiyse ona karışılmaz
                if (p.gray != null) HybridMerge.merge(t, d)
                else HybridMerge.mergeBest(t, d) { mapBack(engines.tesseract(lang).recognize(p.rgb, ImageOps.readable(p.rgb)), p.skew) }
            }
        }
        val repaired = tr.kitapocr.core.Consensus.repairAll(raw.words)
        val words = if (prefs.stripPageNumbers) tr.kitapocr.core.PageNumbers.strip(repaired) else repaired
        return raw.copy(words = words, text = tr.kitapocr.core.Dehyphenate.apply(words.toPlainText()), printed = tr.kitapocr.core.PageSequence.printed(repaired))
    }

    /**
     * Motorlar tek bir native örnek paylaşır ve aynı anda iki işten kullanılamaz; ortada kapatılmaları da uygulamayı çökertir.
     * Canlı tarama, arka plan işi, tek sayfa OCR ve karşılaştırma bu kilitle sıraya girer.
     */
    private val engineLock = Mutex()

    suspend fun <T> withEngines(block: suspend () -> T): T = engineLock.withLock { withContext(Dispatchers.Default) { block() } }

    /** Kullanan iş varsa bitmesini bekler, sonra belleği boşaltır. */
    suspend fun releaseEngines() = withContext(NonCancellable) { engineLock.withLock { engines.release() } }

    /** Sayfa yan/ters çekilmişse türev döndürme uygular (orijinal dosya korunur). Elle döndürülmüş sayfaya karışmaz. */
    private suspend fun autoOrient(page: PageEntity) {
        if (!prefs.autoOrient || page.orientFixed) return
        val bmp = BitmapIo.decodeSampled(page.imagePath, 1600)
        val img = BitmapIo.toRaster(bmp); bmp.recycle()
        val r = tr.kitapocr.core.Orientation.detect(engines.paddle(), img)
        if (r.quarters != 0) repo.rotatePage(page.id, r.quarters * 90, manual = false)
    }

    /** Çift sayfayı ayırır, parmağı siler, kıvrık sayfayı düzleştirir. Hep özgün fotoğraftan (ya da ayrılmış yarısından) başlar. */
    private suspend fun cleanPage(id: Long) {
        val p = repo.getPage(id) ?: return
        val book = repo.getBook(p.bookId); val isCover = book?.coverPageId == id; val doc = book?.doc == true
        val crop = p.crop != "-" && (doc || p.crop != null)
        // elle düzeltilmiş metin iki sayfayı birden kapsar; bölünürse sağ sayfa iki kez çıkardı
        val maySplit = !doc && !crop && p.basePath == null && p.spreadMode != 1 && p.correctedText == null && !isCover && (prefs.splitSpread || p.spreadMode == 2)
        val flat = prefs.flatten && !p.cleanOff; val finger = prefs.removeFinger && !p.cleanOff
        // "İkiye ayır" denmişse ya da sayfa zaten ayrılmışsa komşu aranmaz
        val alone = prefs.dropNeighbour && !p.cleanOff && !doc && !crop && p.basePath == null && p.spreadMode != 2 && !isCover
        if (!maySplit && !flat && !finger && !crop && !alone) { repo.setCleaned(id, null, null); return }
        val turned = p.rotation % 180 != 0
        // yatay fotoğraf çift sayfa olabilir: yarılar yeterli çözünürlükte kalsın
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(p.basePath ?: p.originalPath, o)
        val wide = (if (turned) o.outHeight else o.outWidth) > (if (turned) o.outWidth else o.outHeight) * 0.95f
        val bmp = repo.sourceBitmap(p, if (maySplit && wide || crop) maxOf(prefs.maxSide, 4000) else prefs.maxSide)
        var img = BitmapIo.toRaster(bmp); bmp.recycle()
        var map = engines.paddle().textMap(img, MAP_SIDE)
        var cut = false; var lost = false
        if (crop) {
            val q = tr.kitapocr.core.Quad.decode(p.crop) ?: tr.kitapocr.core.DocBounds.detect(img, tr.kitapocr.core.LineTracer.trace(map, img.width, img.height))
            if (q != null) {
                img = tr.kitapocr.core.DocBounds.rectify(img, q, maxOf(prefs.maxSide, 3200)); map = engines.paddle().textMap(img, MAP_SIDE); cut = true
                if (p.crop == null) repo.mutatePage(id) { cur -> if (cur.rotation == p.rotation && cur.crop == null) cur.copy(crop = q.encode()) else cur }
            } else lost = true
        }
        if (alone) {
            val one = tr.kitapocr.core.PagePrep.dropNeighbours(img, map)
            if (one !== img) { img = one; map = engines.paddle().textMap(img, MAP_SIDE); cut = true }
        }
        if (maySplit && !(alone && cut)) {
            val s = tr.kitapocr.core.PagePrep.findSplit(img, map) ?: if (p.spreadMode == 2) tr.kitapocr.core.PagePrep.middle(img) else null
            if (s != null) {
                val l = tr.kitapocr.core.PagePrep.half(img, s, right = false); val r = tr.kitapocr.core.PagePrep.half(img, s, right = true)
                img = l
                val lb = BitmapIo.toBitmap(l); val rb = BitmapIo.toBitmap(r)
                val made = try { repo.splitPage(id, lb, rb) } finally { lb.recycle(); rb.recycle() }
                if (made == null) return
                map = engines.paddle().textMap(img, MAP_SIDE)
            }
        }
        currentCoroutineContext().ensureActive()
        val res = tr.kitapocr.core.PagePrep.clean(img, map, flat, finger) { engines.paddle().textMap(it, MAP_SIDE) }
        val note = if (res.fingerOnText) tx("Parmak yazının bir kısmını kapatıyor; o kısım okunamaz. Sayfayı yeniden çekin.", "A finger covers part of the text, which cannot be read. Capture this page again.", "Un dedo tapa parte del texto, que no se puede leer. Vuelve a capturar esta página.")
            else if (p.spreadMode == 2 && p.basePath == null && p.correctedText != null) tx("Elle düzeltilmiş sayfa ayrılmaz; önce düzeltmeyi geri alın.", "A page you corrected by hand is not split; undo the correction first.", "Una página que corregiste a mano no se divide; deshaz primero la corrección.") else if (lost) tx("Belgenin kenarları bulunamadı, fotoğrafın tamamı kullanıldı. Köşeleri \"Kenarları düzelt\" ile ayarlayabilirsiniz.", "The edges of the document were not found, so the whole photo was used. You can set the corners with \"Adjust edges\".", "No se encontraron los bordes del documento, así que se usó la foto entera. Puedes fijar las esquinas con “Ajustar bordes”.") else null
        if (res.image === img && !cut) repo.setCleaned(id, null, note)
        else { val out = BitmapIo.toBitmap(res.image); try { repo.setCleaned(id, out, note) } finally { out.recycle() } }
    }

    /**
     * Sayfayı işler ve sonucu veritabanına yazar. Elle düzeltilmiş metne ve "tekrar değil" kararına DOKUNMAZ.
     * [onReady] sayfa yönü kesinleşip okuma başlamadan hemen önce çağrılır.
     */
    suspend fun process(pageId: Long, choice: EngineChoice, onProgress: ((Float) -> Unit)? = null,
                        onWords: ((List<WordBox>) -> Unit)? = null, onReady: ((PageEntity) -> Unit)? = null): Result<PageEntity> {
        val before = repo.getPage(pageId) ?: return Result.failure(IllegalStateException(tx("Sayfa bulunamadı", "Page not found", "No se encontró la página")))
        return try {
            withEngines {
                repo.mutatePage(pageId) { it.copy(status = PageStatus.RUNNING.name, error = null) }
                try { autoOrient(before) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                // Temizlik başarısız olursa (ör. bellek) sayfa eldeki görüntüyle yine okunur
                try { cleanPage(pageId) } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
                val page = repo.mutatePage(pageId) { it.copy(status = PageStatus.RUNNING.name, error = null) } ?: error(tx("Sayfa silinmiş", "The page was deleted", "Se eliminó la página"))
                onReady?.invoke(page)
                val prepared = prepare(page)
                var processedPath: String? = null
                if (prefs.anyPreprocessing() || prepared.skew != 0f) {
                    val f = repo.derivedFile(page.bookId, "proc_${page.id}.jpg")
                    val bmp = BitmapIo.toBitmap(prepared.gray?.toRgb() ?: prepared.rgb)
                    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }; bmp.recycle()
                    processedPath = f.path
                }
                val book = repo.getBook(page.bookId)
                var lang = tr.kitapocr.core.BookLang.of(book?.language)
                var res = runEngines(prepared, choice, lang, onProgress, onWords)
                if (book?.langAuto == true) tr.kitapocr.core.BookLang.detect(res.text)?.takeIf { it != lang }?.let {
                    // Sayfa öteki dildeymiş: o dilin modeli ve sözlüğüyle bir kez daha okunur
                    currentCoroutineContext().ensureActive(); lang = it; res = runEngines(prepared, choice, lang, onProgress, onWords)
                }
                currentCoroutineContext().ensureActive()
                val saved = repo.mutatePage(pageId) { cur ->
                    // OCR sürerken sayfa döndürüldüyse kutular artık bu görüntüye uymaz: yeniden sıraya al
                    if (cur.imagePath != page.imagePath) cur.copy(status = PageStatus.PENDING.name)
                    else cur.copy(
                        status = PageStatus.DONE.name, engine = res.engine, language = tr.kitapocr.core.BookLang.tesseract(lang),
                        ocrJson = OcrJson.encodeToString(res), ocrText = res.text,
                        durationMs = res.durationMs, meanConf = res.meanConfidence, wordCount = res.words.size,
                        processedPath = processedPath, error = null, printed = res.printed,
                        note = cur.note ?: if (HybridMerge.shaky(res.words)) tx("Fotoğraf titrek ya da çok bulanık; birçok sözcük yanlış okunmuş olabilir. Sayfayı yeniden çekin.", "The photo is shaky or too blurry; many words may be wrong. Capture this page again.", "La foto está movida o demasiado borrosa; muchas palabras pueden estar mal. Vuelve a capturar esta página.") else null,
                        correctedText = cur.correctedText?.takeIf { it != res.text },
                    )
                } ?: error(tx("Sayfa silinmiş", "The page was deleted", "Se eliminó la página"))
                repo.refreshDuplicates(pageId)
                repo.refreshLanguage(page.bookId)
                Result.success(repo.getPage(pageId) ?: saved)
            }
        } catch (e: CancellationException) {
            // yarıda kesilen sayfa "İşleniyor"da takılı kalmasın
            withContext(NonCancellable) {
                repo.mutatePage(pageId) { if (it.status != PageStatus.RUNNING.name) it
                    else it.copy(status = if (before.status == PageStatus.DONE.name && it.ocrJson != null) before.status else PageStatus.PENDING.name) }
            }
            throw e
        } catch (t: Throwable) { // OutOfMemoryError dahil
            repo.mutatePage(pageId) { it.copy(status = PageStatus.ERROR.name, error = t.message ?: t.javaClass.simpleName) }
            Result.failure(t)
        }
    }
}
