package tr.kitapocr.ui

import tr.kitapocr.tx
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tr.kitapocr.core.WordBox
import tr.kitapocr.ocr.BitmapIo
import java.text.DateFormat
import java.util.Date

object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    suspend fun load(path: String, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        val key = "$path@$maxSide@${java.io.File(path).lastModified()}"
        cache.get(key) ?: runCatching { BitmapIo.decodeSampled(path, maxSide) }.getOrNull()?.also { cache.put(key, it) }
    }
}

@Composable
fun rememberBitmap(path: String?, maxSide: Int): State<Bitmap?> =
    produceState<Bitmap?>(null, path, maxSide) { value = if (path == null) null else Thumbs.load(path, maxSide) }

fun formatDate(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

fun formatBytes(b: Long): String = when {
    b >= 1 shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1 shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

/** Yakınlaştırma/kaydırma yapılabilen sayfa görüntüsü; üzerine OCR kutuları (normalize koordinatlarla) çizilir. */
@Composable
fun ZoomableImage(
    bitmap: Bitmap?, words: List<WordBox>, showBoxes: Boolean, lowConf: Float,
    modifier: Modifier = Modifier,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        modifier = modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) { Text(tx("Yükleniyor…", "Loading…", "Cargando…")); return@BoxWithConstraints }
        val density = LocalDensity.current
        val vw = with(density) { maxWidth.toPx() }; val vh = with(density) { maxHeight.toPx() }
        val k = minOf(vw / bitmap.width, vh / bitmap.height)
        val fw = with(density) { (bitmap.width * k).toDp() }; val fh = with(density) { (bitmap.height * k).toDp() }
        Box(Modifier.size(fw, fh).graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) {
            Image(bitmap.asImageBitmap(), contentDescription = tx("Sayfa", "Page", "Página"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            if (showBoxes) Canvas(Modifier.fillMaxSize()) {
                for (w in words) {
                    val low = w.conf < lowConf
                    val c = if (low) Color(0xFFE53935) else Color(0xFF2E7D32)
                    drawRect(c.copy(alpha = if (low) 0.28f else 0.12f), Offset(w.x * size.width, w.y * size.height), Size(w.w * size.width, w.h * size.height))
                    drawRect(c, Offset(w.x * size.width, w.y * size.height), Size(w.w * size.width, w.h * size.height), style = Stroke(width = 1.5f))
                }
            }
        }
    }
}

/** Motor adı veritabanında Türkçe saklanır; arayüz dilinde gösterilir. */
fun engineLabel(e: String?): String = e?.replace("Karma", tx("Karma", "Hybrid", "Híbrido")) ?: "—"

/** Atlanan sayfa uyarısı. */
fun gapText(g: tr.kitapocr.core.PageGap): String = when {
    g.mixed -> tx("${g.after}. sayfadan sonra ${g.before}. sayfa geliyor; sıra karışmış olabilir.", "Page ${g.before} comes after page ${g.after}; the order may be mixed up.", "La página ${g.before} va después de la página ${g.after}; puede que el orden esté mezclado.")
    g.before - g.after - 1 == g.missing && g.missing == 1 -> tx("${g.after + 1}. sayfa eksik görünüyor (boş sayfa da olabilir).", "Page ${g.after + 1} seems to be missing (it may be a blank page).", "Parece que falta la página ${g.after + 1} (puede ser una página en blanco).")
    g.before - g.after - 1 == g.missing -> tx("${g.after + 1}–${g.before - 1}. sayfalar eksik görünüyor.", "Pages ${g.after + 1}–${g.before - 1} seem to be missing.", "Parece que faltan las páginas ${g.after + 1}–${g.before - 1}.")
    else -> tx("${g.after} ile ${g.before}. sayfalar arasında ${g.missing} sayfa eksik görünüyor.", "${g.missing} page(s) seem to be missing between pages ${g.after} and ${g.before}.", "Parece que faltan páginas (${g.missing}) entre la ${g.after} y la ${g.before}.")
}
