package tr.kitapocr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.DocBounds
import tr.kitapocr.core.Quad
import tr.kitapocr.ocr.BitmapIo
import tr.kitapocr.tx
import kotlin.math.hypot

/** Belgenin dört köşesi parmakla taşınır; uygulanınca sayfa özgün fotoğraftan yeniden kırpılıp okunur. */
@Composable
fun CropScreen(c: AppContainer, nav: NavController, pageId: Long) {
    val scope = rememberCoroutineScope()
    var bmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var pts by remember { mutableStateOf(Quad.FULL.p) }
    var held by remember { mutableIntStateOf(-1) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    fun auto(b: android.graphics.Bitmap) = scope.launch {
        val q = withContext(Dispatchers.Default) { DocBounds.detect(BitmapIo.toRaster(b)) }
        if (q == null) msg = tx("Kenarlar bulunamadı; köşeleri parmağınızla taşıyın.", "No edges found; drag the corners with your finger.", "No se encontraron los bordes; arrastra las esquinas con el dedo.") else { pts = q.p.copyOf(); msg = null }
    }
    LaunchedEffect(pageId) {
        val p = c.repo.getPage(pageId) ?: return@LaunchedEffect; val b = c.repo.sourceBitmap(p, 1800); bmp = b
        val q = Quad.decode(p.crop); if (q != null) pts = q.p.copyOf() else auto(b)
    }
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Text(msg ?: tx("Köşeleri belgenin köşelerine taşıyın.", "Drag the corners to the corners of the document.", "Arrastra las esquinas hasta las del documento."), Modifier.padding(16.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
            bmp?.let { b ->
                val img = remember(b) { b.asImageBitmap() }
                Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                Canvas(Modifier.fillMaxSize().pointerInput(b) {
                    fun k() = minOf(size.width.toFloat() / b.width, size.height.toFloat() / b.height)
                    fun at(i: Int): Offset { val k = k(); return Offset((size.width - b.width * k) / 2 + pts[i * 2] * b.width * k, (size.height - b.height * k) / 2 + pts[i * 2 + 1] * b.height * k) }
                    detectDragGestures(onDragStart = { o -> held = (0..3).minBy { val a = at(it); hypot(a.x - o.x, a.y - o.y) }.takeIf { val a = at(it); hypot(a.x - o.x, a.y - o.y) < 60.dp.toPx() } ?: -1 }, onDragEnd = { held = -1 }, onDragCancel = { held = -1 }) { ch, d ->
                        ch.consume(); val i = held; if (i < 0) return@detectDragGestures; val k = k(); val n = pts.copyOf()
                        n[i * 2] = (n[i * 2] + d.x / (b.width * k)).coerceIn(0f, 1f); n[i * 2 + 1] = (n[i * 2 + 1] + d.y / (b.height * k)).coerceIn(0f, 1f)
                        if (Quad(n).valid()) pts = n
                    }
                }) {
                    val k = minOf(size.width / b.width, size.height / b.height); val ox = (size.width - b.width * k) / 2; val oy = (size.height - b.height * k) / 2
                    val o = (0..3).map { Offset(ox + pts[it * 2] * b.width * k, oy + pts[it * 2 + 1] * b.height * k) }
                    val q = Path().apply { moveTo(o[0].x, o[0].y); for (i in 1..3) lineTo(o[i].x, o[i].y); close() }
                    drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(androidx.compose.ui.geometry.Rect(ox, oy, ox + b.width * k, oy + b.height * k)); addPath(q) }, Color.Black.copy(alpha = .5f))
                    drawPath(q, EDGE, style = Stroke(2.dp.toPx()))
                    for ((i, a) in o.withIndex()) { drawCircle(EDGE, (if (i == held) 16 else 11).dp.toPx(), a, alpha = .35f); drawCircle(EDGE, 5.dp.toPx(), a) }
                    if (held >= 0) { // parmak köşeyi örter: büyüteç karşı üst köşede
                        val r = 64.dp.toPx(); val c0 = Offset(if (o[held].x < size.width / 2) size.width - r else r, r); val sw = (b.width * .12f).toInt()
                        val sx = (pts[held * 2] * b.width - sw / 2).toInt(); val sy = (pts[held * 2 + 1] * b.height - sw / 2).toInt(); val cx = sx.coerceIn(0, b.width - sw); val cy = sy.coerceIn(0, (b.height - sw).coerceAtLeast(0))
                        drawRect(Color.Black, Offset(c0.x - r, c0.y - r), Size(2 * r, 2 * r)); drawImage(img, IntOffset(cx, cy), IntSize(sw, sw), IntOffset((c0.x - r).toInt(), (c0.y - r).toInt()), IntSize((2 * r).toInt(), (2 * r).toInt()))
                        val m = Offset(c0.x - r + (pts[held * 2] * b.width - cx) / sw * 2 * r, c0.y - r + (pts[held * 2 + 1] * b.height - cy) / sw * 2 * r)
                        drawLine(EDGE, m - Offset(14.dp.toPx(), 0f), m + Offset(14.dp.toPx(), 0f), 2.dp.toPx()); drawLine(EDGE, m - Offset(0f, 14.dp.toPx()), m + Offset(0f, 14.dp.toPx()), 2.dp.toPx())
                        drawRect(EDGE, Offset(c0.x - r, c0.y - r), Size(2 * r, 2 * r), style = Stroke(2.dp.toPx()))
                    }
                }
            }
        }
        progress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DarkOutlined({ bmp?.let { auto(it) } }, Modifier.weight(1f), enabled = progress == null && bmp != null) { Text(tx("Otomatik bul", "Find edges", "Buscar bordes")) }
                DarkOutlined({ pts = Quad.FULL.p }, Modifier.weight(1f), enabled = progress == null && bmp != null) { Text(tx("Tüm fotoğraf", "Whole photo", "Foto entera")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DarkOutlined({ nav.popBackStack() }, Modifier.weight(1f)) { Text(tx("Vazgeç", "Cancel", "Cancelar")) }
                Button({ scope.launch {
                    progress = 0f; msg = tx("Sayfa düzleştirilip okunuyor…", "Straightening and reading the page…", "Enderezando y leyendo la página…")
                    c.repo.setCrop(pageId, if (Quad(pts).distance(Quad.FULL) < .005f) "-" else Quad(pts).encode())
                    val r = c.runner.process(pageId, c.prefs.engine, { progress = it }); c.runner.releaseEngines(); progress = null
                    if (r.isSuccess) nav.popBackStack() else msg = tx("OCR hatası: ${r.exceptionOrNull()?.message}", "OCR error: ${r.exceptionOrNull()?.message}", "Error de OCR: ${r.exceptionOrNull()?.message}")
                } }, Modifier.weight(1f), enabled = progress == null && bmp != null) { Text(tx("Uygula", "Apply", "Aplicar")) }
            }
        }
    }
}

val EDGE = Color(0xFFDDBB80)

/** Siyah zeminde okunaklı çerçeveli düğme (temanın kahverengisi siyahta seçilmiyor). */
@Composable
internal fun DarkOutlined(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEADFC8), disabledContentColor = Color(0x80EADFC8)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF8C8272)), content = content)
