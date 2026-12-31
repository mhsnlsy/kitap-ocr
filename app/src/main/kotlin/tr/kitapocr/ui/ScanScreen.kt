package tr.kitapocr.ui

import tr.kitapocr.tx
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import tr.kitapocr.core.WordBox
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clipToBounds
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.FrameDiff
import tr.kitapocr.core.PageTurnDetector
import tr.kitapocr.data.CacheGuard
import tr.kitapocr.data.gaps
import tr.kitapocr.core.Isbn
import tr.kitapocr.core.decodeLuma
import tr.kitapocr.ocr.BitmapIo
import tr.kitapocr.ocr.Lookup
import tr.kitapocr.ocr.fillFrom
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private suspend fun awaitProvider(ctx: Context): ProcessCameraProvider = suspendCoroutine { cont ->
    val f = ProcessCameraProvider.getInstance(ctx)
    f.addListener({ try { cont.resume(f.get()) } catch (e: Exception) { cont.resumeWithException(e) } }, ContextCompat.getMainExecutor(ctx))
}

/** Analiz karesinden küçük renkli görüntü (kenar bulmak için); kare döndürülmez. */
private fun smallRgb(img: androidx.camera.core.ImageProxy): tr.kitapocr.core.RasterImage {
    val st = maxOf(1, maxOf(img.width, img.height) / 560); val w = img.width / st; val h = img.height / st; val out = ByteArray(w * h * 3)
    val (py, pu, pv) = img.planes.let { Triple(it[0], it[1], it[2]) }; val by = py.buffer; val bu = pu.buffer; val bv = pv.buffer
    for (y in 0 until h) for (x in 0 until w) {
        val sx = x * st; val sy = y * st; var l = 0; var n = 0
        for (dy in 0 until minOf(st, 2)) for (dx in 0 until minOf(st, 2)) { l += by.get((sy + dy) * py.rowStride + (sx + dx) * py.pixelStride).toInt() and 255; n++ }
        val c = (sy / 2) * pu.rowStride + (sx / 2) * pu.pixelStride; val u = (bu.get(c).toInt() and 255) - 128; val v = (bv.get((sy / 2) * pv.rowStride + (sx / 2) * pv.pixelStride).toInt() and 255) - 128; val yy = l / n; val o = (y * w + x) * 3
        out[o] = (yy + 1.402f * v).toInt().coerceIn(0, 255).toByte(); out[o + 1] = (yy - .344f * u - .714f * v).toInt().coerceIn(0, 255).toByte(); out[o + 2] = (yy + 1.772f * u).toInt().coerceIn(0, 255).toByte()
    }
    return tr.kitapocr.core.RasterImage(w, h, out)
}

private val ROTATIONS = intArrayOf(Surface.ROTATION_0, Surface.ROTATION_90, Surface.ROTATION_180, Surface.ROTATION_270)

/**
 * Seri tarama: kamera açıkken her N saniyede bir sayfa fotoğrafı çeker (sesli bip), kullanıcı aradaki sürede sayfayı çevirir.
 * Başlamadan önce ön/arka kapak barkodu canlı okunur; ISBN bulunursa kitap bilgisi internetten getirilir.
 */
@Composable
fun ScanScreen(c: AppContainer, nav: NavController, bookId: Long) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val book by remember(bookId) { c.repo.book(bookId) }.collectAsState(null)

    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) perm.launch(Manifest.permission.CAMERA) }

    var running by remember { mutableStateOf(false) }
    var interval by remember { mutableIntStateOf(5) }
    var skipDup by remember { mutableStateOf(true) }
    var autoOcr by remember { mutableStateOf(true) }
    var torch by remember { mutableStateOf(false) }
    var rotIdx by remember { mutableStateOf<Int?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    var shots by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf(tx("Kitabı kameranın altına yerleştirin. İsterseniz önce arka kapaktaki barkodu gösterin.", "Place the book under the camera. You can show the barcode on the back cover first.", "Pon el libro bajo la cámara. Puedes mostrar primero el código de barras de la contraportada.")) }
    var barcodeMode by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(true) }
    var liveBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var liveWords by remember { mutableStateOf<List<WordBox>>(emptyList()) }
    var liveDone by remember { mutableStateOf(false) }
    var liveProgress by remember { mutableStateOf(0f) }
    var liveNeedsRetry by remember { mutableStateOf(false) }
    var liveLowCount by remember { mutableIntStateOf(0) }
    var liveDup by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    val stats by remember(bookId) { c.repo.stats }.collectAsState(emptyList())
    val stat = stats.firstOrNull { it.bookId == bookId }
    val liveAction = remember { Channel<Int>(Channel.CONFLATED) } // 1 = devam, 2 = tekrar tara, 3 = tekrar değil, dahil et
    val curThumb = remember { arrayOfNulls<FloatArray>(1) }
    val detector = remember { PageTurnDetector() }
    val doc = book?.doc == true
    var edges by remember { mutableStateOf<tr.kitapocr.core.Quad?>(null) }; var edgeAspect by remember { mutableStateOf(9f / 16f) }
    val steady = remember { tr.kitapocr.core.SteadyQuad() }; val hunting = remember { java.util.concurrent.atomic.AtomicBoolean(true) } // çekildikten sonra çerçeve aranmaz
    val wantEdges = rememberUpdatedState(doc && running)
    val ready = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val forceShot = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val low = c.prefs.lowConf
    val wantThumb = rememberUpdatedState(running && live)

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; keepScreenOn = true } }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val analysisExec = remember { Executors.newSingleThreadExecutor() }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    val lastThumb = remember { arrayOfNulls<FloatArray>(1) }
    val lastIsbn = remember { arrayOfNulls<String>(1) }
    val wantBarcode = rememberUpdatedState(barcodeMode && !running)

    DisposableEffect(Unit) {
        onDispose {
            analysisExec.shutdown(); tone?.release()
            runCatching { ProcessCameraProvider.getInstance(ctx).get().unbindAll() }
        }
    }

    fun beep() { runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150) } }

    fun onIsbn(code: String) {
        if (lastIsbn[0] == code) return
        lastIsbn[0] = code
        scope.launch {
            beep()
            barcodeMode = false
            status = tx("ISBN okundu: $code — kitap bilgisi aranıyor…", "ISBN read: $code — looking up the book…", "ISBN leído: $code; buscando el libro…")
            var b = c.repo.getBook(bookId) ?: return@launch
            b = b.copy(isbn = code); c.repo.updateBook(b)
            val info = Lookup.fetch(code)
            if (info != null) {
                c.repo.updateBook((c.repo.getBook(bookId) ?: b).fillFrom(info))
                status = tx("ISBN $code — \"${info.title}\" bilgisi getirildi.", "ISBN $code — found \"${info.title}\".", "ISBN $code: se encontró “${info.title}”.")
            } else status = tx("ISBN $code kaydedildi. Kitap bilgisi bulunamadı (internet yok olabilir); Künye'den elle girebilirsiniz.", "ISBN $code saved. No details found (you may be offline); you can type them in Book details.", "ISBN $code guardado. No se encontraron datos (puede que no haya conexión); puedes escribirlos en los datos del libro.")
        }
    }

    LaunchedEffect(granted, rotIdx) {
        if (!granted) return@LaunchedEffect
        try {
            val provider = awaitProvider(ctx)
            val rot = rotIdx?.let { ROTATIONS[it] } ?: (previewView.display?.rotation ?: Surface.ROTATION_0)
            val sel169 = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO)).build()
            val preview = Preview.Builder().setResolutionSelector(sel169).setTargetRotation(rot).build().also { it.surfaceProvider = previewView.surfaceProvider }
            val capSel = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                .setResolutionStrategy(ResolutionStrategy(Size(3840, 2160), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()
            val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(92)
                .setResolutionSelector(capSel).setTargetRotation(rot).build()
            val anSel = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).setResolutionSelector(anSel).setTargetRotation(rot).build()
            var lastTry = 0L
            var lastThumbAt = 0L
            analysis.setAnalyzer(analysisExec) { img ->
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (wantEdges.value && hunting.get()) {
                        val rgb = smallRgb(img); val turn = img.imageInfo.rotationDegrees / 90; val q = tr.kitapocr.core.DocBounds.detect(rgb)?.rotated(turn)
                        val asp = if (turn % 2 == 0) img.width.toFloat() / img.height else img.height.toFloat() / img.width
                        val ok = steady.feed(q, now); previewView.post { if (hunting.get()) { edges = steady.shown; edgeAspect = asp } }
                        if (ok) ready.set(true)
                    }
                    if (wantThumb.value && now - lastThumbAt >= 220) {
                        lastThumbAt = now
                        val p = img.planes[0]; val w = img.width; val h = img.height; val rs = p.rowStride; val buf = p.buffer
                        val y = ByteArray(w * h)
                        for (r in 0 until h) { buf.position(r * rs); buf.get(y, r * w, w) }
                        val t = FrameDiff.thumbLuma(y, w, h)
                        curThumb[0] = t
                        if (!wantEdges.value) ready.set(detector.feed(t))
                    }
                    if (wantBarcode.value && now - lastTry >= 700) {
                        lastTry = now
                        val p = img.planes[0]; val w = img.width; val h = img.height; val rs = p.rowStride; val buf = p.buffer
                        val y = ByteArray(w * h)
                        for (r in 0 until h) { buf.position(r * rs); buf.get(y, r * w, w) }
                        Isbn.decodeLuma(y, w, h, img.imageInfo.rotationDegrees)?.let { code -> previewView.post { onIsbn(code) } }
                    }
                } catch (_: Throwable) {
                } finally { img.close() }
            }
            provider.unbindAll()
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
            imageCapture = capture
        } catch (e: Throwable) {
            status = tx("Kamera açılamadı: ${e.message}", "Could not open the camera: ${e.message}", "No se pudo abrir la cámara: ${e.message}")
        }
    }

    LaunchedEffect(torch, camera) { runCatching { camera?.cameraControl?.enableTorch(torch) } }

    /** Fotoğrafı önbellekteki geçici dosyaya çeker (galeriye düşmez). Dönen dosyayı [CacheGuard.done] ile bırakmak çağıranın işidir. */
    suspend fun capture(): File? {
        val ic = imageCapture ?: return null
        val f = CacheGuard.scanFile(ctx)
        val ok = try {
            suspendCancellableCoroutine<Boolean> { cont ->
                ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) { if (cont.isActive) cont.resume(true) else CacheGuard.done(ctx, f) }
                    override fun onError(exception: ImageCaptureException) { status = tx("Çekim hatası: ${exception.message}", "Capture error: ${exception.message}", "Error al capturar: ${exception.message}"); if (cont.isActive) cont.resume(false) }
                })
            }
        } catch (e: kotlinx.coroutines.CancellationException) { CacheGuard.done(ctx, f); throw e }
        if (!ok) { CacheGuard.done(ctx, f); return null }
        return f
    }

    suspend fun shoot(asCover: Boolean): Boolean {
        val f = capture() ?: return false
        beep()
        var failed = false
        val dup = try {
            withContext(Dispatchers.IO) {
                var isDup = false
                if (!asCover && skipDup) {
                    val bmp = runCatching { BitmapIo.decodeSampled(f.path, 320) }.getOrNull()
                    if (bmp != null) {
                        val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val th = FrameDiff.thumb(px, bmp.width, bmp.height); bmp.recycle()
                        val prev = lastThumb[0]
                        // Emin olunmayan tekrar atılmaz; OCR sonrası metinden işaretlenir ve kullanıcı geri alabilir
                        if (prev != null && FrameDiff.ncc(prev, th) >= FrameDiff.SAME_SHOT) isDup = true else lastThumb[0] = th
                    }
                }
                if (!isDup) failed = (if (asCover) c.repo.importCover(bookId, android.net.Uri.fromFile(f)) else c.repo.importImage(bookId, android.net.Uri.fromFile(f))) == null
                isDup
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed = true; false } finally { CacheGuard.done(ctx, f) }
        withContext(Dispatchers.IO) { CacheGuard.trim(ctx) }
        when {
            failed -> { status = tx("Fotoğraf kaydedilemedi (depolama dolu olabilir).", "Could not save the photo (storage may be full).", "No se pudo guardar la foto (puede que no quede espacio)."); return false }
            dup -> { skipped++; status = tx("Aynı sayfa, atlandı.", "Same page, skipped.", "Misma página, se omite.") }
            asCover -> status = tx("Kapak eklendi.", "Cover added.", "Portada añadida.")
            else -> { shots++; status = tx("Sayfa $shots çekildi — sayfayı çevirin.", "Page $shots captured — turn the page.", "Página $shots capturada: pasa la página.") }
        }
        if (!dup && autoOcr && !live) c.startOcr(bookId)
        return true
    }

    LaunchedEffect(running, live) {
        if (!running || !live) return@LaunchedEffect
        c.stopOcr(bookId) // canlı modda motor yalnız bu ekrana ayrılır
        var retake: Long? = null // "Tekrar tara": eski sonuç, yenisi gelene kadar silinmez
        fun arm(ref: FloatArray?) { detector.reset(ref); steady.reset(); edges = null; ready.set(false); forceShot.set(false); hunting.set(true) }
        arm(null)
        var first = true
        try {
            while (isActive) {
                status = when { doc -> tx("Belgeyi çerçeveye alıp sabit tutun — kenarları bulunca kendisi çeker.", "Put the document in view and hold still — it captures once the edges are found.", "Encuadra el documento y no muevas el teléfono: se captura al encontrar los bordes."); retake != null -> tx("Aynı sayfa yeniden taranacak; sabit tutun.", "This page will be scanned again; hold still.", "Esta página se escaneará de nuevo; no muevas el teléfono."); first -> tx("Sayfayı kameraya hizalayıp sabit tutun — otomatik taranacak.", "Line up the page and hold still — it scans automatically.", "Encuadra la página y no muevas el teléfono: se escanea sola."); else -> tx("Sayfayı çevirin; sabitlenince taranacak. Algılamazsa \"Şimdi çek\"e basın.", "Turn the page; it scans once still. If nothing happens, tap \"Capture now\".", "Pasa la página; se escanea al quedar quieta. Si no ocurre nada, toca “Capturar ahora”.") }
                while (isActive && !(imageCapture != null && (ready.get() || forceShot.get()))) delay(100)
                val atShot = curThumb[0]; hunting.set(false); edges = null
                status = tx("Çekiliyor…", "Capturing…", "Capturando…")
                val f = capture()
                if (f == null) { delay(700); arm(null); continue }
                val pid = try { withContext(Dispatchers.IO) { c.repo.importImage(bookId, android.net.Uri.fromFile(f)) } } finally { CacheGuard.done(ctx, f) }
                if (pid == null) { status = tx("Fotoğraf kaydedilemedi (depolama dolu olabilir).", "Could not save the photo (storage may be full).", "No se pudo guardar la foto (puede que no quede espacio)."); delay(1500); arm(null); continue }
                retake?.let { c.repo.replacePage(it, pid) }; retake = null; first = false
                liveWords = emptyList(); liveDone = false; liveProgress = 0f
                status = tx("Taranıyor… (her sayfa bir kez)", "Scanning… (each page once)", "Escaneando… (cada página una vez)")
                val result = c.runner.process(pid, c.prefs.engine, { liveProgress = it }, { w -> liveWords = w },
                    onReady = { pg -> liveBmp = runCatching { BitmapIo.decodeSampled(pg.imagePath, 1400) }.getOrNull() })
                var done = result.getOrNull()
                val note = done?.note
                val ids = arrayListOf(pid)
                // Çift sayfa: sağ sayfa da hemen okunur, ikisi yan yana gösterilir
                val pair = done?.pairId?.let { c.repo.getPage(it) }
                var pairNote: String? = null; var pairFailed = false
                if (done != null) liveWords = parseWords(done.ocrJson)
                val leftDone = done
                if (pair != null) {
                    ids += pair.id; status = tx("Sağ sayfa taranıyor…", "Scanning the right page…", "Escaneando la página derecha…"); liveProgress = 0f
                    val lb = liveBmp; val lw = liveWords; var k = 1f
                    fun rightWords(w: List<tr.kitapocr.core.WordBox>) = w.map { it.copy(x = k + it.x * (1 - k), w = it.w * (1 - k)) }
                    fun leftWords() = lw.map { it.copy(x = it.x * k, w = it.w * k) }
                    val rr = c.runner.process(pair.id, c.prefs.engine, { liveProgress = it }, { w -> liveWords = leftWords() + rightWords(w) }, onReady = { pg ->
                        val rb = runCatching { BitmapIo.decodeSampled(pg.imagePath, 1400) }.getOrNull()
                        if (lb != null && rb != null) {
                            val rw = (rb.width * lb.height.toFloat() / rb.height).toInt().coerceAtLeast(1)
                            val both = android.graphics.Bitmap.createBitmap(lb.width + rw, lb.height, android.graphics.Bitmap.Config.ARGB_8888)
                            android.graphics.Canvas(both).apply { drawBitmap(lb, 0f, 0f, null); drawBitmap(rb, null, android.graphics.Rect(lb.width, 0, lb.width + rw, lb.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
                            k = lb.width.toFloat() / both.width; liveWords = leftWords(); liveBmp = both
                        }
                    }).getOrNull()
                    if (rr != null) { liveWords = leftWords() + rightWords(parseWords(rr.ocrJson)); pairNote = rr.note; done = rr } else { liveWords = leftWords(); pairFailed = true }
                }
                withContext(Dispatchers.IO) { CacheGuard.trim(ctx) }
                val warn = note ?: pairNote
                if (done != null) {
                    shots += ids.size; liveDup = leftDone?.dupOf != null || done.dupOf != null
                    liveLowCount = liveWords.count { it.conf < low }
                    liveNeedsRetry = liveLowCount >= 3 || liveWords.size < 5 || warn != null || pairFailed
                } else { liveWords = emptyList(); liveDup = false; liveLowCount = 0; liveNeedsRetry = true }
                // yaprak atlandıysa kitap henüz açıkken söyle
                val gap = if (done == null || doc) null else c.repo.pageLites(bookId).gaps().lastOrNull { it.first.id in ids && !c.prefs.gapHidden(bookId, it.second.key) }?.second
                if (gap != null) liveNeedsRetry = true
                val tail = done?.ocrText.orEmpty().trimEnd()
                status = when {
                    done == null -> tx("OCR hatası: ${result.exceptionOrNull()?.message}. Tekrar tarayın ya da devam edin; sayfanın fotoğrafı saklandı.", "OCR error: ${result.exceptionOrNull()?.message}. Scan again or continue; the photo was kept.", "Error de OCR: ${result.exceptionOrNull()?.message}. Escanea de nuevo o continúa; la foto se conservó.")
                    warn != null -> warn
                    pairFailed -> tx("Sağ sayfa okunamadı; tekrar tarayın ya da devam edin.", "The right page could not be read; scan again or continue.", "No se pudo leer la página derecha; escanea de nuevo o continúa.")
                    liveDup -> tx("Bu sayfa daha önce taranmış görünüyor; dışa aktarılmayacak.", "This page seems to be scanned already; it will not be exported.", "Parece que esta página ya está escaneada; no se exportará.")
                    liveWords.isEmpty() -> tx("Bu sayfada yazı bulunamadı.", "No text found on this page.", "No se encontró texto en esta página.")
                    liveLowCount > 0 -> (if (pair != null) tx("Çift sayfa: ", "Two pages: ", "Dos páginas: ") else "") + tx("${liveWords.size} kelime okundu, $liveLowCount tanesi (turuncu) düşük güvenli.", "${liveWords.size} words read, $liveLowCount (orange) low confidence.", "${liveWords.size} palabras leídas, $liveLowCount (naranja) con poca confianza.")
                    else -> (if (pair != null) tx("Çift sayfa: ", "Two pages: ", "Dos páginas: ") else "") + tx("${liveWords.size} kelime okundu, düşük güvenli kelime yok.", "${liveWords.size} words read, none with low confidence.", "${liveWords.size} palabras leídas, ninguna con poca confianza.")
                } + (gap?.let { "\n⚠ " + gapText(it) } ?: "") + if (tail.isNotEmpty() && tail.last() in "-\u2010\u2011\u2013\u00AD") tx(" Son sözcük bölünmüş; sonraki sayfayla birleştirilecek.", " The last word is split; it will be joined with the next page.", " La última palabra está cortada; se unirá con la página siguiente.") else ""
                liveAction.tryReceive()
                liveDone = true
                beep(); delay(180); beep()
                // sonuç, kullanıcı karar verene kadar ekranda kalır
                val act = liveAction.receive()
                liveBmp = null; liveWords = emptyList(); liveDone = false
                when (act) {
                    2 -> { retake = pid; if (done != null) shots -= ids.size; delay(900); arm(null) }
                    1 -> if (doc) { running = false; nav.navigate("book/$bookId") { popUpTo("library") } } else arm(atShot)
                    3 -> { ids.forEach { q -> if (c.repo.getPage(q)?.dupOf != null) c.repo.keepPage(q) }; arm(atShot) }
                    else -> arm(atShot)
                }
            }
        } finally { liveBmp = null; liveWords = emptyList(); liveDone = false }
    }

    LaunchedEffect(running, live) {
        if (!running || live) return@LaunchedEffect
        while (isActive) {
            try { for (s in interval downTo 1) { countdown = s; delay(1000) } } finally { countdown = 0 }
            busy = true
            try { if (!shoot(false)) delay(1000) } finally { busy = false }
        }
    }

    // Belge kipi: barkod ve seçenekler yok, kamera açılınca hemen aramaya başlar
    LaunchedEffect(doc, imageCapture) { if (doc && imageCapture != null) { barcodeMode = false; live = true; running = true } }

    fun finish() {
        running = false
        if (doc && (stat?.total ?: 0) == 0) { val b = book; if (b != null) c.appScope.launch { if (c.repo.pageLites(bookId).isEmpty()) c.repo.deleteBook(b) }; nav.popBackStack(); return }
        // motor kilidi sayesinde canlı sayfa bitmeden arka plan işi başlamaz
        if ((stat?.total ?: 0) > 0) c.startOcr(bookId)
        nav.popBackStack()
    }
    BackHandler { finish() }

    fun oneShot(cover: Boolean) { if (!busy) scope.launch { busy = true; try { shoot(cover) } finally { busy = false } } }

    // Önizleme ile düğmeler ayrı alanlarda: sayfanın hiçbir yeri panelin altında kalmaz
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DarkOutlined({ finish() }) { Text(tx("Bitir", "Finish", "Terminar")) }
            FilledTonalButton({ torch = !torch }) { Text(if (torch) tx("Işık: açık", "Light: on", "Luz: sí") else tx("Işık: kapalı", "Light: off", "Luz: no")) }
            if (!doc) FilledTonalButton({ options = !options }) { Text(if (options) tx("Gizle", "Hide", "Ocultar") else tx("Seçenekler", "Options", "Opciones")) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            AndroidView({ previewView }, Modifier.fillMaxSize())
            if (!granted) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tx("Tarama için kamera izni gerekiyor.", "Camera permission is needed for scanning.", "Para escanear hace falta permiso para usar la cámara."), color = Color.White)
                Button({ perm.launch(Manifest.permission.CAMERA) }, Modifier.padding(top = 12.dp)) { Text(tx("Kamera izni ver", "Allow camera", "Permitir la cámara")) }
            }
            if (doc && liveBmp == null) edges?.let { q -> Canvas(Modifier.fillMaxSize()) {
                val h = minOf(size.height, size.width / edgeAspect); val w = h * edgeAspect; val ox = (size.width - w) / 2; val oy = (size.height - h) / 2
                val path = androidx.compose.ui.graphics.Path().apply { for (i in 0..3) { val x = ox + q.p[i * 2] * w; val y = oy + q.p[i * 2 + 1] * h; if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
                drawPath(path, EDGE.copy(alpha = .22f)); drawPath(path, EDGE, style = Stroke(8f))
            } }
            liveBmp?.let { bmp ->
                val img = remember(bmp) { bmp.asImageBitmap() }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    Canvas(Modifier.fillMaxSize()) {
                        val k = minOf(size.width / bmp.width, size.height / bmp.height)
                        val ox = (size.width - bmp.width * k) / 2; val oy = (size.height - bmp.height * k) / 2
                        for (w in liveWords) {
                            val col = when { !liveDone -> Color(0xFFFFC107); w.conf < low -> Color(0xFFFF7043); else -> Color(0xFF00E676) }
                            val tl = Offset(ox + w.x * bmp.width * k, oy + w.y * bmp.height * k)
                            val sz = GSize(w.w * bmp.width * k, w.h * bmp.height * k)
                            drawRect(col.copy(alpha = 0.28f), tl, sz)
                            drawRect(col, tl, sz, style = Stroke(1.5f))
                        }
                    }
                }
            }
            if (countdown > 0) Text("$countdown", Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.85f), fontSize = 120.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (liveBmp != null && !liveDone) LinearProgressIndicator(progress = { liveProgress }, Modifier.fillMaxWidth())
            Text(status, color = when { !liveDone -> Color.White; liveNeedsRetry || liveDup -> Color(0xFFFF7043); else -> Color(0xFF00E676) }, style = MaterialTheme.typography.bodyMedium)
            Text(tx("${book?.title.orEmpty()} · bu oturumda $shots · kitapta ${stat?.total ?: 0} · OCR tamam ${stat?.done ?: 0}", "${book?.title.orEmpty()} · this session $shots · in book ${stat?.total ?: 0} · read ${stat?.done ?: 0}", "${book?.title.orEmpty()} · esta sesión: $shots · en el libro: ${stat?.total ?: 0} · leídas: ${stat?.done ?: 0}") + if (skipped > 0) tx(" · atlanan $skipped", " · skipped $skipped", " · omitidas: $skipped") else "",
                color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            if (options) {
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(live, { live = it }); Text(tx("  Canlı OCR (kapalıysa süreli çekim)", "  Live reading (off: timed capture)", "  Lectura en vivo (no: captura por tiempo)"), color = Color.White) }
                if (!live) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(3, 4, 5, 6, 8, 10).forEach { n -> FilterChip(interval == n, { interval = n }, label = { Text(tx("$n sn", "$n s", "$n s")) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(skipDup, { skipDup = it }); Text(tx("  Aynı kareyi atla", "  Skip identical frames", "  Omitir imágenes idénticas"), color = Color.White)
                        Switch(autoOcr, { autoOcr = it }, Modifier.padding(start = 16.dp)); Text(tx("  Arkada OCR", "  Read in background", "  Leer en segundo plano"), color = Color.White)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ oneShot(true) }, Modifier.weight(1f), enabled = granted && imageCapture != null && !busy && !running) { Text(tx("Kapak çek", "Capture cover", "Capturar portada")) }
                    FilledTonalButton({ lastIsbn[0] = null; barcodeMode = true; running = false; status = tx("Barkodu kameraya gösterin…", "Show the barcode to the camera…", "Muestra el código de barras a la cámara…") }, Modifier.weight(1f), enabled = granted) { Text(tx("Barkod", "Barcode", "Código de barras")) }
                    FilledTonalButton({ rotIdx = ((rotIdx ?: ROTATIONS.indexOf(previewView.display?.rotation ?: Surface.ROTATION_0).coerceAtLeast(0)) + 1) % 4 }, Modifier.weight(1f), enabled = !running) { Text(tx("Yön", "Rotate", "Girar")) }
                }
            }
            if (liveDone) {
                if (liveDup) DarkOutlined({ liveAction.trySend(3) }, Modifier.fillMaxWidth()) { Text(tx("Tekrar değil, dahil et", "Not a duplicate, include", "No es un duplicado, incluir")) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DarkOutlined({ liveAction.trySend(2) }, Modifier.weight(1f)) { Text(tx("Tekrar tara", "Scan again", "Escanear de nuevo")) }
                    Button({ liveAction.trySend(1) }, Modifier.weight(1f)) { Text(if (doc) tx("Bitti", "Done", "Listo") else tx("Devam et", "Continue", "Continuar")) }
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!doc) Button({ running = !running; if (running) barcodeMode = false }, Modifier.weight(1f), enabled = granted && imageCapture != null) {
                    Text(if (running) tx("Duraklat", "Pause", "Pausar") else if (live) tx("Taramayı başlat", "Start scanning", "Empezar a escanear") else tx("Süreli çekimi başlat", "Start timed capture", "Empezar la captura por tiempo"))
                }
                if (running || !live) FilledTonalButton({ if (live) forceShot.set(true) else oneShot(false) }, if (doc) Modifier.weight(1f) else Modifier, enabled = granted && imageCapture != null && !busy && liveBmp == null) { Text(tx("Şimdi çek", "Capture now", "Capturar ahora")) }
            }
        }
    }
}
