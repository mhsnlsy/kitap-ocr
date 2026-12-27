package tr.kitapocr.ui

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
import androidx.compose.material3.OutlinedButton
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
    var status by remember { mutableStateOf("Kitabı kameranın altına yerleştirin. İsterseniz önce arka kapaktaki barkodu gösterin.") }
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
            status = "ISBN okundu: $code — kitap bilgisi aranıyor…"
            var b = c.repo.getBook(bookId) ?: return@launch
            b = b.copy(isbn = code); c.repo.updateBook(b)
            val info = Lookup.fetch(code)
            if (info != null) {
                c.repo.updateBook((c.repo.getBook(bookId) ?: b).fillFrom(info))
                status = "ISBN $code — \"${info.title}\" bilgisi getirildi."
            } else status = "ISBN $code kaydedildi. Kitap bilgisi bulunamadı (internet yok olabilir); Künye'den elle girebilirsiniz."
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
                    if (wantThumb.value && now - lastThumbAt >= 220) {
                        lastThumbAt = now
                        val p = img.planes[0]; val w = img.width; val h = img.height; val rs = p.rowStride; val buf = p.buffer
                        val y = ByteArray(w * h)
                        for (r in 0 until h) { buf.position(r * rs); buf.get(y, r * w, w) }
                        val t = FrameDiff.thumbLuma(y, w, h)
                        curThumb[0] = t
                        ready.set(detector.feed(t))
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
            status = "Kamera açılamadı: ${e.message}"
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
                    override fun onError(exception: ImageCaptureException) { status = "Çekim hatası: ${exception.message}"; if (cont.isActive) cont.resume(false) }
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
            failed -> { status = "Fotoğraf kaydedilemedi (depolama dolu olabilir)."; return false }
            dup -> { skipped++; status = "Aynı sayfa, atlandı." }
            asCover -> status = "Kapak eklendi."
            else -> { shots++; status = "Sayfa $shots çekildi — sayfayı çevirin." }
        }
        if (!dup && autoOcr && !live) c.startOcr(bookId)
        return true
    }

    LaunchedEffect(running, live) {
        if (!running || !live) return@LaunchedEffect
        c.stopOcr(bookId) // canlı modda motor yalnız bu ekrana ayrılır
        var retake: Long? = null // "Tekrar tara": eski sonuç, yenisi gelene kadar silinmez
        fun arm(ref: FloatArray?) { detector.reset(ref); ready.set(false); forceShot.set(false) }
        arm(null)
        var first = true
        try {
            while (isActive) {
                status = when { retake != null -> "Aynı sayfa yeniden taranacak; sabit tutun."; first -> "Sayfayı kameraya hizalayıp sabit tutun — otomatik taranacak."; else -> "Sayfayı çevirin; sabitlenince taranacak. Algılamazsa \"Şimdi çek\"e basın." }
                while (isActive && !(imageCapture != null && (ready.get() || forceShot.get()))) delay(100)
                val atShot = curThumb[0]
                status = "Çekiliyor…"
                val f = capture()
                if (f == null) { delay(700); arm(null); continue }
                val pid = try { withContext(Dispatchers.IO) { c.repo.importImage(bookId, android.net.Uri.fromFile(f)) } } finally { CacheGuard.done(ctx, f) }
                if (pid == null) { status = "Fotoğraf kaydedilemedi (depolama dolu olabilir)."; delay(1500); arm(null); continue }
                retake?.let { c.repo.replacePage(it, pid) }; retake = null; first = false
                liveWords = emptyList(); liveDone = false; liveProgress = 0f
                status = "Taranıyor… (her sayfa bir kez)"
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
                    ids += pair.id; status = "Sağ sayfa taranıyor…"; liveProgress = 0f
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
                val tail = done?.ocrText.orEmpty().trimEnd()
                status = when {
                    done == null -> "OCR hatası: ${result.exceptionOrNull()?.message}. Tekrar tarayın ya da devam edin; sayfanın fotoğrafı saklandı."
                    warn != null -> warn
                    pairFailed -> "Sağ sayfa okunamadı; tekrar tarayın ya da devam edin."
                    liveDup -> "Bu sayfa daha önce taranmış görünüyor; dışa aktarılmayacak."
                    liveWords.isEmpty() -> "Bu sayfada yazı bulunamadı."
                    liveLowCount > 0 -> (if (pair != null) "Çift sayfa: " else "") + "${liveWords.size} kelime okundu, $liveLowCount tanesi (turuncu) düşük güvenli."
                    else -> (if (pair != null) "Çift sayfa: " else "") + "${liveWords.size} kelime okundu, düşük güvenli kelime yok."
                } + if (tail.isNotEmpty() && tail.last() in "-\u2010\u2011\u2013\u00AD") " Son sözcük bölünmüş; sonraki sayfayla birleştirilecek." else ""
                liveAction.tryReceive()
                liveDone = true
                beep(); delay(180); beep()
                // sonuç, kullanıcı karar verene kadar ekranda kalır
                val act = liveAction.receive()
                liveBmp = null; liveWords = emptyList(); liveDone = false
                when (act) {
                    2 -> { retake = pid; if (done != null) shots -= ids.size; delay(900); arm(null) }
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

    fun finish() {
        running = false
        // motor kilidi sayesinde canlı sayfa bitmeden arka plan işi başlamaz
        if ((stat?.total ?: 0) > 0) c.startOcr(bookId)
        nav.popBackStack()
    }
    BackHandler { finish() }

    fun oneShot(cover: Boolean) { if (!busy) scope.launch { busy = true; try { shoot(cover) } finally { busy = false } } }

    // Önizleme ile düğmeler ayrı alanlarda: sayfanın hiçbir yeri panelin altında kalmaz
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ finish() }) { Text("Bitir") }
            FilledTonalButton({ torch = !torch }) { Text(if (torch) "Işık: açık" else "Işık: kapalı") }
            FilledTonalButton({ options = !options }) { Text(if (options) "Gizle" else "Seçenekler") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            AndroidView({ previewView }, Modifier.fillMaxSize())
            if (!granted) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Tarama için kamera izni gerekiyor.", color = Color.White)
                Button({ perm.launch(Manifest.permission.CAMERA) }, Modifier.padding(top = 12.dp)) { Text("Kamera izni ver") }
            }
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
            Text("${book?.title.orEmpty()} · bu oturumda $shots · kitapta ${stat?.total ?: 0} · OCR tamam ${stat?.done ?: 0}" + if (skipped > 0) " · atlanan $skipped" else "",
                color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            if (options) {
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(live, { live = it }); Text("  Canlı OCR (kapalıysa süreli çekim)", color = Color.White) }
                if (!live) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(3, 4, 5, 6, 8, 10).forEach { n -> FilterChip(interval == n, { interval = n }, label = { Text("$n sn") }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(skipDup, { skipDup = it }); Text("  Aynı kareyi atla", color = Color.White)
                        Switch(autoOcr, { autoOcr = it }, Modifier.padding(start = 16.dp)); Text("  Arkada OCR", color = Color.White)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ oneShot(true) }, Modifier.weight(1f), enabled = granted && imageCapture != null && !busy && !running) { Text("Kapak çek") }
                    FilledTonalButton({ lastIsbn[0] = null; barcodeMode = true; running = false; status = "Barkodu kameraya gösterin…" }, Modifier.weight(1f), enabled = granted) { Text("Barkod") }
                    FilledTonalButton({ rotIdx = ((rotIdx ?: ROTATIONS.indexOf(previewView.display?.rotation ?: Surface.ROTATION_0).coerceAtLeast(0)) + 1) % 4 }, Modifier.weight(1f), enabled = !running) { Text("Yön") }
                }
            }
            if (liveDone) {
                if (liveDup) OutlinedButton({ liveAction.trySend(3) }, Modifier.fillMaxWidth()) { Text("Tekrar değil, dahil et") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ liveAction.trySend(2) }, Modifier.weight(1f)) { Text("Tekrar tara") }
                    Button({ liveAction.trySend(1) }, Modifier.weight(1f)) { Text("Devam et") }
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ running = !running; if (running) barcodeMode = false }, Modifier.weight(1f), enabled = granted && imageCapture != null) {
                    Text(if (running) "Duraklat" else if (live) "Taramayı başlat" else "Süreli çekimi başlat")
                }
                if (running || !live) FilledTonalButton({ if (live) forceShot.set(true) else oneShot(false) }, enabled = granted && imageCapture != null && !busy && liveBmp == null) { Text("Şimdi çek") }
            }
        }
    }
}
