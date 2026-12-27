package tr.kitapocr.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.widget.Toast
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
import androidx.compose.foundation.verticalScroll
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
import tr.kitapocr.core.Isbn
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

/** Canlı ekranda turuncu işaret eşiği; motor güveni doğruluk değildir, doğru okunan kelimeler de 0.6–0.85 alabilir. */
private const val LIVE_LOW = 0.6f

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
    val book by c.repo.book(bookId).collectAsState(null)
    val pages by c.repo.pages(bookId).collectAsState(emptyList())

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
    var livePid by remember { mutableStateOf<Long?>(null) }
    val liveAction = remember { Channel<Int>(Channel.CONFLATED) } // 1 = devam, 2 = tekrar tara
    val curThumb = remember { arrayOfNulls<FloatArray>(1) }
    val stableCount = remember { intArrayOf(0) }
    val wantThumb = rememberUpdatedState(running && live)

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; keepScreenOn = true } }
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
                        val prev = curThumb[0]
                        if (prev != null && FrameDiff.meanAbsDiff(prev, t) < 2.5f) stableCount[0]++ else stableCount[0] = 0
                        curThumb[0] = t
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

    suspend fun shoot(asCover: Boolean): Boolean {
        val ic = imageCapture ?: return false
        val f = File(File(ctx.cacheDir, "scan").apply { mkdirs() }, "s_" + System.nanoTime() + ".jpg")
        val ok = suspendCancellableCoroutine<Boolean> { cont ->
            ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) { cont.resume(true) }
                override fun onError(exception: ImageCaptureException) { status = "Çekim hatası: ${exception.message}"; cont.resume(false) }
            })
        }
        if (!ok) { f.delete(); return false }
        beep()
        val dup = withContext(Dispatchers.IO) {
            try {
                var isDup = false
                if (!asCover) {
                    val bmp = runCatching { BitmapIo.decodeSampled(f.path, 160) }.getOrNull()
                    if (bmp != null) {
                        val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val th = FrameDiff.thumb(px, bmp.width, bmp.height); bmp.recycle()
                        val prev = lastThumb[0]
                        if (skipDup && prev != null && FrameDiff.ncc(prev, th) >= FrameDiff.SAME_PAGE) isDup = true else lastThumb[0] = th
                    }
                }
                if (!isDup) {
                    if (asCover) c.repo.importCover(bookId, android.net.Uri.fromFile(f)) else c.repo.importImage(bookId, android.net.Uri.fromFile(f))
                }
                isDup
            } finally { f.delete() }
        }
        tr.kitapocr.data.CacheGuard.trim(ctx)
        if (!dup && autoOcr) c.startOcr(bookId)
        if (dup) { skipped++; status = "Aynı sayfa, atlandı." } else if (!asCover) { shots++; status = "Sayfa $shots çekildi — sayfayı çevirin." } else status = "Kapak eklendi."
        return true
    }

    LaunchedEffect(running, live) {
        if (!running || !live) { if (!live) { liveBmp = null }; return@LaunchedEffect }
        c.stopOcr(bookId) // canlı modda motor yalnız bu ekrana ayrılır
        var ref: FloatArray? = null
        stableCount[0] = 0; curThumb[0] = null
        while (isActive) {
            status = if (ref == null) "Sayfayı kameraya hizalayıp sabit tutun — otomatik taranacak." else "Sayfayı çevirin; sabitlenince taranacak."
            // sayfa değişip kamera sabitlenene kadar bekle
            while (isActive) {
                delay(150)
                val t = curThumb[0] ?: continue
                val r = ref
                if (r != null && FrameDiff.ncc(r, t) >= FrameDiff.SAME_PAGE) continue   // hâlâ aynı sayfa
                if (stableCount[0] >= 4 && FrameDiff.contrast(t) > 12f) break
            }
            if (!isActive) break
            val ic = imageCapture ?: continue
            val atShot = curThumb[0]
            status = "Çekiliyor…"
            val f = File(File(ctx.cacheDir, "scan").apply { mkdirs() }, "s_" + System.nanoTime() + ".jpg")
            val ok = suspendCancellableCoroutine<Boolean> { cont ->
                ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) { cont.resume(true) }
                    override fun onError(exception: ImageCaptureException) { status = "Çekim hatası: ${exception.message}"; cont.resume(false) }
                })
            }
            if (!ok) { f.delete(); delay(500); continue }
            val pid = withContext(Dispatchers.IO) { try { c.repo.importImage(bookId, android.net.Uri.fromFile(f)) } finally { f.delete() } }
            if (pid == null) { status = "Sayfa eklenemedi."; delay(500); continue }
            ref = atShot
            liveWords = emptyList(); liveDone = false; liveProgress = 0f
            status = "Sayfa yönü denetleniyor…"
            val result = withContext(Dispatchers.Default) {
                if (c.prefs.autoOrient) runCatching { c.runner.autoOrient(pid) }
                val pg = c.repo.getPage(pid)
                if (pg != null) liveBmp = runCatching { BitmapIo.decodeSampled(pg.imagePath, 1400) }.getOrNull()
                status = "Taranıyor… (her sayfa bir kez)"
                c.runner.process(pid, c.prefs.engine, { liveProgress = it }, { w -> liveWords = w }, skipOrient = true)
            }
            tr.kitapocr.data.CacheGuard.trim(ctx)
            val done = result.getOrNull()
            if (done == null) { status = "OCR hatası: ${result.exceptionOrNull()?.message}"; liveBmp = null; delay(800); continue }
            // son kelimelerle birlikte yeşil/uyarı renkleri için nihai kutular
            liveWords = runCatching { tr.kitapocr.ocr.OcrJson.decodeFromString<tr.kitapocr.core.OcrPageResult>(done.ocrJson ?: "").words }.getOrDefault(liveWords)
            liveDone = true; shots++; livePid = pid
            liveLowCount = liveWords.count { it.conf < LIVE_LOW }
            liveNeedsRetry = liveLowCount >= 3 || liveWords.size < 5
            beep(); delay(180); beep()
            val tail = (done.ocrText ?: "").trimEnd()
            val hy = tail.isNotEmpty() && tail.last() in "-\u2010\u2011\u2013\u00AD"
            val dupNote = c.repo.getPage(pid)?.dupOf != null
            status = (if (dupNote) "Aynı sayfa görünüyor (tekrar sayıldı, dışa aktarılmaz). " else "Tarama bitti: ${done.wordCount} kelime. ") +
                (if (liveNeedsRetry) "Turuncu ($liveLowCount) kelime düşük güvenli; çoğu zaman doğrudur, şüphe varsa tekrar tarayın. " else "Tüm kelimeler tam okundu. ") +
                (if (hy) "Sayfa sonu tire ile bitiyor, sonraki sayfayla birleştirilecek." else "")
            // sonucu kullanıcı onaylayana kadar ekranda tut
            liveAction.tryReceive()
            val act = liveAction.receive()
            liveBmp = null; liveWords = emptyList(); liveDone = false
            if (act == 2) {
                c.repo.getPage(pid)?.let { c.repo.deletePage(it) }
                ref = null; stableCount[0] = 0; delay(1200)   // aynı sayfayı yeniden çek
            } else {
                stableCount[0] = 0
            }
        }
    }

    LaunchedEffect(running, live) {
        if (!running || live) return@LaunchedEffect
        while (isActive) {
            for (s in interval downTo 1) { countdown = s; delay(1000) }
            countdown = 0
            if (!shoot(false)) delay(500)
        }
    }

    fun finish() {
        running = false
        if (pages.isNotEmpty()) c.startOcr(bookId)
        nav.popBackStack()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        if (!granted) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Seri tarama için kamera izni gerekiyor.", color = Color.White)
            Button({ perm.launch(Manifest.permission.CAMERA) }, Modifier.padding(top = 12.dp)) { Text("Kamera izni ver") }
        }
        Row(Modifier.statusBarsPadding().padding(8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ finish() }) { Text("Bitir") }
            FilledTonalButton({ torch = !torch }) { Text(if (torch) "Işık: açık" else "Işık: kapalı") }
            FilledTonalButton({ rotIdx = ((rotIdx ?: ROTATIONS.indexOf(previewView.display?.rotation ?: Surface.ROTATION_0).coerceAtLeast(0)) + 1) % 4 }) { Text("Yönü çevir") }
        }
        liveBmp?.let { bmp ->
            val img = remember(bmp) { bmp.asImageBitmap() }
            Box(Modifier.fillMaxSize().background(Color(0xE6000000))) {
                Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                val low = LIVE_LOW
                Canvas(Modifier.fillMaxSize()) {
                    val k = minOf(size.width / bmp.width, size.height / bmp.height)
                    val ox = (size.width - bmp.width * k) / 2; val oy = (size.height - bmp.height * k) / 2
                    for (w in liveWords) {
                        val col = when {
                            !liveDone -> Color(0xFFFFC107)
                            w.conf < low -> Color(0xFFFF7043)
                            else -> Color(0xFF00E676)
                        }
                        val tl = Offset(ox + w.x * bmp.width * k, oy + w.y * bmp.height * k)
                        val sz = GSize(w.w * bmp.width * k, w.h * bmp.height * k)
                        drawRect(col.copy(alpha = 0.28f), tl, sz)
                        drawRect(col, tl, sz, style = Stroke(1.5f))
                    }
                }
                Text(if (liveDone) (if (liveNeedsRetry) "Tarama bitti — turuncu kelimeler düşük güvenli" else "✓ Tüm kelimeler okundu")  else "Taranıyor… ${(liveProgress * 100).toInt()}% · ${liveWords.size} kelime",
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp).background(Color(0xCC000000)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = if (liveDone) Color(0xFF00E676) else Color(0xFFFFC107), fontWeight = FontWeight.Bold)
            }
        }
        if (countdown > 0) Text("$countdown", Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.85f), fontSize = 120.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().background(Color(0xCC000000)).padding(12.dp)
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(book?.title ?: "", color = Color.White, style = MaterialTheme.typography.titleSmall)
            Text(status, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            Text("Bu oturumda: $shots sayfa · atlanan: $skipped · kitapta: ${pages.size} sayfa · OCR tamam: ${pages.count { it.status == "DONE" }}", color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!live) Text("Aralık:", color = Color.White)
                if (!live) listOf(3, 4, 5, 6, 8, 10).forEach { s -> FilterChip(interval == s, { interval = s }, label = { Text("$s sn") }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(live, { live = it; if (it) autoOcr = false }); Text("  Canlı OCR (sayfa başına bir kez, yeşil olunca çevir)", color = Color.White)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(skipDup, { skipDup = it }); Text("  Aynı sayfayı atla", color = Color.White)
                Switch(autoOcr, { autoOcr = it }, Modifier.padding(start = 16.dp)); Text("  Arka planda OCR", color = Color.White)
            }
            if (liveBmp != null && liveDone) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ liveAction.trySend(2) }, Modifier.weight(1f)) { Text("Tekrar tara") }
                Button({ liveAction.trySend(1) }, Modifier.weight(1f)) { Text("Devam — sonraki sayfa") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ running = !running; if (running) barcodeMode = false }, Modifier.weight(1f), enabled = granted && imageCapture != null) {
                    Text(if (running) "Duraklat" else if (live) "Canlı taramayı başlat" else "Seri çekimi başlat")
                }
                FilledTonalButton({ if (!busy) scope.launch { busy = true; shoot(false); busy = false } }, enabled = granted && imageCapture != null && !busy) { Text("Şimdi çek") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ if (!busy) scope.launch { busy = true; shoot(true); busy = false } }, Modifier.weight(1f), enabled = granted && imageCapture != null && !busy && !running) { Text("Kapak çek") }
                FilledTonalButton({ lastIsbn[0] = null; barcodeMode = true; running = false; status = "Barkodu kameraya gösterin…" }, Modifier.weight(1f), enabled = granted) { Text("Barkod oku") }
            }
        }
    }
}
