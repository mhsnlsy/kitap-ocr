package tr.kitapocr.ui

import tr.kitapocr.tx
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.WordBox
import tr.kitapocr.data.EngineChoice
import tr.kitapocr.ocr.OcrJson

fun parseWords(json: String?): List<WordBox> =
    json?.let { runCatching { OcrJson.decodeFromString<OcrPageResult>(it).words }.getOrNull() }.orEmpty()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScreen(c: AppContainer, nav: NavController, pageId: Long) {
    val page by c.repo.page(pageId).collectAsState(null)
    val scope = rememberCoroutineScope(); val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = page
    var showBoxes by remember { mutableStateOf(true) }
    var engine by remember { mutableStateOf(c.prefs.engine) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var text by remember(p?.id, p?.ocrText, p?.correctedText) { mutableStateOf(p?.effectiveText.orEmpty()) }
    val bmp by rememberBitmap(p?.imagePath, 2000)
    val words = remember(p?.ocrJson) { parseWords(p?.ocrJson) }
    val low = c.prefs.lowConf
    val lowCount = words.count { it.conf < low }

    Scaffold(topBar = {
        TopAppBar(title = { Text(tx("Sayfa ${(p?.position ?: 0) + 1}", "Page ${(p?.position ?: 0) + 1}", "Página ${(p?.position ?: 0) + 1}")) },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } })
    }) { pad ->
        if (p == null) return@Scaffold
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZoomableImage(bmp, words, showBoxes, low, Modifier.fillMaxWidth().height(380.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(showBoxes, { showBoxes = it }); Text(tx("OCR kutuları (kırmızı: güven < %${(low * 100).toInt()})", "OCR boxes (red: confidence < ${(low * 100).toInt()}%)", "Recuadros de OCR (rojo: confianza < ${(low * 100).toInt()} %)"))
            }
            Text(tx("Durum: ${statusLabel(p.status)} · motor: ${engineLabel(p.engine)} · ${p.wordCount} kelime · ort. güven %${(p.meanConf * 100).toInt()} · ${p.durationMs} ms · düşük güvenli kelime: $lowCount", "Status: ${statusLabel(p.status)} · engine: ${engineLabel(p.engine)} · ${p.wordCount} words · avg. confidence ${(p.meanConf * 100).toInt()}% · ${p.durationMs} ms · low-confidence words: $lowCount", "Estado: ${statusLabel(p.status)} · motor: ${engineLabel(p.engine)} · ${p.wordCount} palabras · confianza media ${(p.meanConf * 100).toInt()} % · ${p.durationMs} ms · palabras con poca confianza: $lowCount"),
                style = MaterialTheme.typography.bodySmall)
            p.error?.let { Text(tx("Hata: $it", "Error: $it", "Error: $it"), color = MaterialTheme.colorScheme.error) }
            p.note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            progress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth()) }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ nav.navigate("crop/${p.id}") }, Modifier.weight(1f), enabled = progress == null) { Text(tx("Kenarları düzelt", "Adjust edges", "Ajustar bordes")) }
                OutlinedButton({ scope.launch { saveImages(ctx, c, listOf(p), tx("Sayfa ${p.position + 1}", "Page ${p.position + 1}", "Página ${p.position + 1}")) } }, Modifier.weight(1f)) { Text(tx("Görsel olarak kaydet", "Save as image", "Guardar como imagen")) }
            }
            Text(tx("Bu sayfayı yeniden tanıma motoru", "Engine for reading this page again", "Motor para volver a leer esta página"), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EngineChoice.entries.forEach { e -> FilterChip(engine == e, { engine = e }, label = { Text(e.name.lowercase().replaceFirstChar { it.uppercase() }) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    scope.launch {
                        progress = 0f; err = null
                        val r = c.runner.process(p.id, engine, { progress = it })
                        progress = null
                        c.runner.releaseEngines()
                        r.exceptionOrNull()?.let { err = tx("OCR hatası: ${it.message}", "OCR error: ${it.message}", "Error de OCR: ${it.message}") }
                    }
                }, Modifier.weight(1f), enabled = progress == null) { Text(tx("Bu sayfayı yeniden OCR", "Read this page again", "Leer esta página de nuevo")) }
                OutlinedButton({ nav.navigate("compare/${p.id}") }, Modifier.weight(1f)) { Text(tx("Motorları karşılaştır", "Compare engines", "Comparar motores")) }
            }

            Text(tx("OCR metni (düzenlenebilir)", "Page text (editable)", "Texto de la página (editable)"), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(260.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch { c.repo.setCorrected(p.id, text) } },
                    Modifier.weight(1f), enabled = text != p.effectiveText) { Text(tx("Düzeltmeyi kaydet", "Save correction", "Guardar corrección")) }
                OutlinedButton({ text = p.ocrText.orEmpty(); scope.launch { c.repo.setCorrected(p.id, null) } },
                    Modifier.weight(1f), enabled = p.correctedText != null) { Text(tx("Düzeltmeyi geri al", "Undo correction", "Deshacer corrección")) }
            }
            Text(tx("Elle düzeltmeler yeniden OCR sonrasında da korunur; dışa aktarmada kutular düzeltilmiş metne hizalanır. Orijinal görüntü hiçbir zaman değiştirilmez.", "Your corrections are kept even if the page is read again, and are used in exports. The original photo is never changed.", "Tus correcciones se conservan aunque la página se lea de nuevo y se usan al exportar. La foto original nunca se modifica."),
                style = MaterialTheme.typography.bodySmall)
            if (lowCount > 0) {
                Text(tx("Düşük güvenli kelimeler", "Low-confidence words", "Palabras con poca confianza"), style = MaterialTheme.typography.titleSmall)
                Text(words.filter { it.conf < low }.take(80).joinToString("  ") { "${it.text} (%${(it.conf * 100).toInt()})" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
