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
            c.runner.withEngines {
                val page = c.repo.getPage(pageId)!!
                val prep = c.runner.prepare(page)
                val list = listOf(EngineChoice.PADDLE, EngineChoice.TESSERACT, EngineChoice.HYBRID).map { e ->
                    val t0 = System.nanoTime()
                    val r = c.runner.runEngines(prep, e, tr.kitapocr.core.BookLang.of(page.language))
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val res = r.copy(durationMs = ms)
                    Row3(e.label, res, reference.takeIf { it.isNotBlank() }?.let { TextMetrics.evaluate(it, res.text) })
                }
                list
            }
        }.onSuccess { rows = it; ranWithRef = reference.isNotBlank() }.onFailure { err = tx("Karşılaştırma hatası: ${it.message}", "Comparison error: ${it.message}", "Error al comparar: ${it.message}") }
        busy = false
        c.runner.releaseEngines()
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(tx("Motor karşılaştırma", "Engine comparison", "Comparación de motores")) }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tx("CER / WER ve Türkçe karakter hatası yalnızca doğru metni (referans) aşağıya yapıştırırsanız hesaplanır. Referans yoksa hiçbir doğruluk değeri uydurulmaz; yalnızca süre, kelime sayısı ve motorun kendi güveni gösterilir.", "CER / WER and Turkish-letter errors are calculated only if you paste the correct text (reference) below. Without it no accuracy value is shown; only time, word count and the engine's own confidence.", "El CER, el WER y los errores en letras turcas solo se calculan si pegas abajo el texto correcto (referencia). Sin él no se muestra la precisión; solo el tiempo, el número de palabras y la confianza del propio motor."),
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(reference, { reference = it }, Modifier.fillMaxWidth().height(160.dp), label = { Text(tx("Referans (doğru) metin — isteğe bağlı", "Reference (correct) text — optional", "Texto de referencia (correcto), opcional")) })
            Button({ run() }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) tx("Çalışıyor…", "Working…", "Trabajando…") else tx("Üç yöntemi bu sayfada çalıştır", "Run all three on this page", "Probar los tres en esta página")) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            rows.forEach { r ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleSmall)
                    Text(tx("Süre: ${r.res.durationMs} ms · kelime: ${r.res.words.size} · ort. güven: %${(r.res.meanConfidence * 100).toInt()} (motorun kendi tahmini)", "Time: ${r.res.durationMs} ms · words: ${r.res.words.size} · avg. confidence: ${(r.res.meanConfidence * 100).toInt()}% (the engine's own estimate)", "Tiempo: ${r.res.durationMs} ms · palabras: ${r.res.words.size} · confianza media: ${(r.res.meanConfidence * 100).toInt()} % (estimación del propio motor)"))
                    if (r.m != null) Text(tx("CER %${"%.2f".format(r.m.cer * 100)} · WER %${"%.2f".format(r.m.wer * 100)} · Türkçe karakter hatası ${r.m.turkishCharErrors}/${r.m.turkishCharsInRef}", "CER ${"%.2f".format(r.m.cer * 100)}% · WER ${"%.2f".format(r.m.wer * 100)}% · Turkish-letter errors ${r.m.turkishCharErrors}/${r.m.turkishCharsInRef}", "CER ${"%.2f".format(r.m.cer * 100)} % · WER ${"%.2f".format(r.m.wer * 100)} % · errores en letras turcas ${r.m.turkishCharErrors}/${r.m.turkishCharsInRef}"),
                        color = MaterialTheme.colorScheme.primary)
                    else if (ranWithRef.not()) Text(tx("CER/WER: referans verilmedi", "CER/WER: no reference given", "CER/WER: sin texto de referencia"), style = MaterialTheme.typography.bodySmall)
                    Text(r.res.text.take(400) + if (r.res.text.length > 400) "…" else "", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (rows.isNotEmpty()) Text(tx("Bu tek sayfalık ölçümdür; genel bir motor üstünlüğü göstermez. Kıyaslama sayfa türüne göre değişir.", "This is one page only and does not show which engine is better overall. Results vary with the type of page.", "Es una sola página y no demuestra qué motor es mejor en general. El resultado varía según el tipo de página."), style = MaterialTheme.typography.bodySmall)
        }
    }
}
