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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.OcrPageResult
import tr.kitapocr.core.TextMetrics
import tr.kitapocr.data.EngineChoice

private class Row3(val name: String, val res: OcrPageResult, val m: TextMetrics.Result?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(c: AppContainer, nav: NavController, pageId: Long) {
    val scope = rememberCoroutineScope()
    var reference by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<Row3>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var ranWithRef by remember { mutableStateOf(false) }

    fun run() = scope.launch {
        busy = true; err = null
        runCatching {
            withContext(Dispatchers.Default) {
                val page = c.repo.getPage(pageId)!!
                val prep = c.runner.prepare(page)
                val list = listOf(EngineChoice.PADDLE, EngineChoice.TESSERACT, EngineChoice.HYBRID).map { e ->
                    val t0 = System.nanoTime()
                    val r = c.runner.runEngines(prep, e)
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val res = r.copy(durationMs = ms)
                    Row3(e.label, res, reference.takeIf { it.isNotBlank() }?.let { TextMetrics.evaluate(it, res.text) })
                }
                c.runner.engines.release()
                list
            }
        }.onSuccess { rows = it; ranWithRef = reference.isNotBlank() }.onFailure { err = "Karşılaştırma hatası: ${it.message}" }
        busy = false
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Motor karşılaştırma") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("CER / WER ve Türkçe karakter hatası yalnızca doğru metni (referans) aşağıya yapıştırırsanız hesaplanır. Referans yoksa hiçbir doğruluk değeri uydurulmaz; yalnızca süre, kelime sayısı ve motorun kendi güveni gösterilir.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(reference, { reference = it }, Modifier.fillMaxWidth().height(160.dp), label = { Text("Referans (doğru) metin — isteğe bağlı") })
            Button({ run() }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Çalışıyor…" else "Üç yöntemi bu sayfada çalıştır") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            rows.forEach { r ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleSmall)
                    Text("Süre: ${r.res.durationMs} ms · kelime: ${r.res.words.size} · ort. güven: %${(r.res.meanConfidence * 100).toInt()} (motorun kendi tahmini)")
                    if (r.m != null) Text("CER %${"%.2f".format(r.m.cer * 100)} · WER %${"%.2f".format(r.m.wer * 100)} · Türkçe karakter hatası ${r.m.turkishCharErrors}/${r.m.turkishCharsInRef}",
                        color = MaterialTheme.colorScheme.primary)
                    else if (ranWithRef.not()) Text("CER/WER: referans verilmedi", style = MaterialTheme.typography.bodySmall)
                    Text(r.res.text.take(400) + if (r.res.text.length > 400) "…" else "", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (rows.isNotEmpty()) Text("Bu tek sayfalık ölçümdür; genel bir motor üstünlüğü göstermez. Kıyaslama sayfa türüne göre değişir.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
