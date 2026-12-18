package tr.kitapocr.ocr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tr.kitapocr.core.GrayImage
import tr.kitapocr.core.HybridMerge
import tr.kitapocr.core.ImageOps
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.PaddleOcr
import tr.kitapocr.core.RasterImage
import tr.kitapocr.core.WordBox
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

    @Synchronized fun tesseract(): TesseractEngine {
        store.ensure()
        if (tess == null || tessBest != prefs.tessBest) {
            tess?.close(); tessBest = prefs.tessBest
            tess = TesseractEngine(store.tessDir(tessBest).path)
        }
        return tess!!
    }

    @Synchronized fun release() { paddle?.close(); paddle = null; tess?.close(); tess = null }
}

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

    fun runEngines(p: Prepared, choice: EngineChoice, onProgress: ((Float) -> Unit)? = null): OcrPageResult {
        return when (choice) {
            EngineChoice.TESSERACT -> mapBack(engines.tesseract().recognize(p.rgb, p.gray), p.skew)
            EngineChoice.PADDLE -> mapBack(engines.paddle().recognize(p.processedForPaddle, onProgress), p.skew)
            EngineChoice.HYBRID -> {
                val t = mapBack(engines.tesseract().recognize(p.rgb, p.gray), p.skew)
                onProgress?.invoke(0.3f)
                val d = mapBack(engines.paddle().recognize(p.processedForPaddle) { onProgress?.invoke(0.3f + 0.7f * it) }, p.skew)
                HybridMerge.merge(t, d)
            }
        }
    }

    /** Verilen OCR sonucunu sayfaya yazar (elle düzeltmeye dokunmaz). */
    suspend fun applyResult(pageId: Long, res: OcrPageResult) {
        val page = repo.getPage(pageId) ?: return
        repo.updatePage(page.copy(
            status = PageStatus.DONE.name, engine = res.engine, language = "tur",
            ocrJson = OcrJson.encodeToString(res), ocrText = res.text, durationMs = res.durationMs,
            meanConf = res.meanConfidence, wordCount = res.words.size, error = null,
            correctedText = page.correctedText?.takeIf { it != res.text },
        ))
    }

    /** Sayfayı işler ve sonucu veritabanına yazar. Elle düzeltilmiş metne DOKUNMAZ. */
    suspend fun process(pageId: Long, choice: EngineChoice, onProgress: ((Float) -> Unit)? = null): Result<PageEntity> = runCatching {
        val page = repo.getPage(pageId) ?: error("Sayfa bulunamadı")
        repo.updatePage(page.copy(status = PageStatus.RUNNING.name, error = null))
        try {
            val prepared = prepare(page)
            var processedPath: String? = null
            if (prefs.anyPreprocessing() || prepared.skew != 0f) {
                val f = repo.derivedFile(page.bookId, "proc_${page.id}.jpg")
                val bmp = BitmapIo.toBitmap(prepared.gray?.toRgb() ?: prepared.rgb)
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }; bmp.recycle()
                processedPath = f.path
            }
            val res = runEngines(prepared, choice, onProgress)
            val updated = page.copy(
                status = PageStatus.DONE.name, engine = res.engine, language = "tur",
                ocrJson = OcrJson.encodeToString(res), ocrText = res.text,
                durationMs = res.durationMs, meanConf = res.meanConfidence, wordCount = res.words.size,
                processedPath = processedPath, error = null,
                // elle düzeltme korunur; OCR metniyle aynıysa gereksiz kopya tutulmaz
                correctedText = page.correctedText?.takeIf { it != res.text },
            )
            repo.updatePage(updated)
            updated
        } catch (t: Throwable) {
            repo.getPage(pageId)?.let { repo.updatePage(it.copy(status = PageStatus.ERROR.name, error = t.message ?: t.javaClass.simpleName)) }
            throw t
        }
    }
}
