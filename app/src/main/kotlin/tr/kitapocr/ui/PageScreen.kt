package tr.kitapocr.ui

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
    val scope = rememberCoroutineScope()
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
        TopAppBar(title = { Text("Sayfa ${(p?.position ?: 0) + 1}") },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } })
    }) { pad ->
        if (p == null) return@Scaffold
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZoomableImage(bmp, words, showBoxes, low, Modifier.fillMaxWidth().height(380.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(showBoxes, { showBoxes = it }); Text("OCR kutuları (kırmızı: güven < %${(low * 100).toInt()})")
            }
            Text("Durum: ${statusLabel(p.status)} · motor: ${p.engine ?: "—"} · ${p.wordCount} kelime · ort. güven %${(p.meanConf * 100).toInt()} · ${p.durationMs} ms · düşük güvenli kelime: $lowCount",
                style = MaterialTheme.typography.bodySmall)
            p.error?.let { Text("Hata: $it", color = MaterialTheme.colorScheme.error) }
            progress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth()) }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Text("Bu sayfayı yeniden tanıma motoru", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EngineChoice.entries.forEach { e -> FilterChip(engine == e, { engine = e }, label = { Text(e.name.lowercase().replaceFirstChar { it.uppercase() }) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    scope.launch {
                        progress = 0f; err = null
                        val r = withContext(Dispatchers.Default) { c.runner.process(p.id, engine, { progress = it }) }
                        progress = null
                        c.runner.engines.release()
                        r.exceptionOrNull()?.let { err = "OCR hatası: ${it.message}" }
                    }
                }, Modifier.weight(1f), enabled = progress == null) { Text("Bu sayfayı yeniden OCR") }
                OutlinedButton({ nav.navigate("compare/${p.id}") }, Modifier.weight(1f)) { Text("Motorları karşılaştır") }
            }

            Text("OCR metni (düzenlenebilir)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(260.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch { c.repo.updatePage(p.copy(correctedText = text.takeIf { it != p.ocrText })) } },
                    Modifier.weight(1f), enabled = text != p.effectiveText) { Text("Düzeltmeyi kaydet") }
                OutlinedButton({ text = p.ocrText.orEmpty(); scope.launch { c.repo.updatePage(p.copy(correctedText = null)) } },
                    Modifier.weight(1f), enabled = p.correctedText != null) { Text("Düzeltmeyi geri al") }
            }
            Text("Elle düzeltmeler yeniden OCR sonrasında da korunur; dışa aktarmada kutular düzeltilmiş metne hizalanır. Orijinal görüntü hiçbir zaman değiştirilmez.",
                style = MaterialTheme.typography.bodySmall)
            if (lowCount > 0) {
                Text("Düşük güvenli kelimeler", style = MaterialTheme.typography.titleSmall)
                Text(words.filter { it.conf < low }.take(80).joinToString("  ") { "${it.text} (%${(it.conf * 100).toInt()})" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
