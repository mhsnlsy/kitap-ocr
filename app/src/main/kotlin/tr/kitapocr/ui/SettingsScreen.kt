package tr.kitapocr.ui

import tr.kitapocr.tx
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import tr.kitapocr.data.EngineChoice

@Composable
private fun Toggle(label: String, hint: String, v: Boolean, set: (Boolean) -> Unit) {
    var s by remember { mutableStateOf(v) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label); Text(hint, style = MaterialTheme.typography.bodySmall) }
        Switch(s, { s = it; set(it) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer, nav: NavController, onTheme: (Int) -> Unit) {
    val p = c.prefs
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var engine by remember { mutableStateOf(p.engine) }
    var best by remember { mutableStateOf(p.tessBest) }
    var perf by remember { mutableIntStateOf(p.performance) }
    var theme by remember { mutableIntStateOf(p.dark) }
    var lowConf by remember { mutableFloatStateOf(p.lowConf) }
    var maxSide by remember { mutableFloatStateOf(p.maxSide.toFloat()) }
    var models by remember { mutableStateOf(c.store.report()) }
    var msg by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = { Text(tx("Ayarlar", "Settings", "Ajustes")) }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tx("OCR motoru", "OCR engine", "Motor de OCR"), style = MaterialTheme.typography.titleMedium)
            EngineChoice.entries.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(engine == e, { engine = e; p.engine = e }, label = { Text(e.label) })
                }
            }
            Text(tx("Karma, Tesseract'ı temel alıp Paddle ile düşük güvenli ve eksik satırları tamamlar. Varsayılan seçim, sentetik test setindeki ölçüme dayanır; gerçek kitaplarda sonuç değişebilir — sayfa bazında karşılaştırma ekranı ile kendi sayfalarınızda deneyin.", "Hybrid starts from Tesseract and uses Paddle for uncertain and missing lines. The default is based on measurements with synthetic test pages; real books may differ. You can try your own pages on the comparison screen.", "El modo híbrido parte de Tesseract y usa Paddle para las líneas dudosas y las que faltan. El valor predeterminado se basa en mediciones con páginas de prueba sintéticas; los libros reales pueden dar otro resultado. Puedes probar tus propias páginas en la pantalla de comparación."),
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text(tx("Dil", "Language", "Idioma"), style = MaterialTheme.typography.titleMedium)
            Text(tx("Türkçe, İngilizce ve İspanyolca. Her sayfanın dili metninden anlaşılır; kitabın dilini Künye'den elle de seçebilirsiniz.", "Turkish, English and Spanish. The language of each page is detected from its text; you can also fix a book's language in Book details.", "Turco, inglés y español. El idioma de cada página se detecta a partir del texto; también puedes fijar el idioma de un libro en los datos del libro."), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(best, { best = true; p.tessBest = true }, label = { Text(tx("Tesseract: best (daha doğru)", "Tesseract: best (more accurate)", "Tesseract: mejor (más preciso)")) })
                FilterChip(!best, { best = false; p.tessBest = false }, label = { Text(tx("fast (daha hızlı)", "fast (quicker)", "rápido")) })
            }
            HorizontalDivider()
            Text(tx("Görüntü ön işleme (yalnızca türev kopya; orijinal korunur)", "Image preparation (works on a copy; the original is kept)", "Preparación de la imagen (trabaja con una copia; se conserva el original)"), style = MaterialTheme.typography.titleMedium)
            Toggle(tx("Otomatik sayfa yönü", "Automatic page rotation", "Giro automático de la página"), tx("Yan/ters çekilmiş sayfayı OCR ile algılayıp döndürür (orijinal korunur)", "Detects and turns sideways or upside-down pages (original kept)", "Detecta y gira las páginas de lado o al revés (se conserva el original)"), p.autoOrient) { p.autoOrient = it }
            Toggle(tx("Kıvrık sayfayı düzleştir", "Flatten curved pages", "Aplanar páginas curvas"), tx("Ciltte bükülen satırları düz hâle getirir", "Straightens lines that bend near the spine", "Endereza las líneas que se curvan cerca del lomo"), p.flatten) { p.flatten = it }
            Toggle(tx("Çift sayfayı ayır", "Split into two pages", "Dividir en dos páginas"), tx("Yan yana iki sayfayı sol ve sağ olarak böler", "Divides a two-page photo into left and right", "Divide en izquierda y derecha la foto de una doble página"), p.splitSpread) { p.splitSpread = it }
            Toggle(tx("Yandaki sayfayı yok say", "Ignore the facing page", "Ignorar la página de al lado"), tx("Kenardan görünen komşu sayfanın kelimelerini metne almaz", "Leaves out words from the facing page that show at the edge of the photo", "No incluye en el texto las palabras de la página de al lado que asoman en el borde de la foto"), p.dropNeighbour) { p.dropNeighbour = it }
            Toggle(tx("Parmağı sil", "Remove fingers", "Quitar los dedos"), tx("Kenardan giren parmağı kâğıt rengiyle kapatır; altındaki yazı geri gelmez", "Covers a finger at the edge with paper colour; text under it cannot be recovered", "Cubre con el color del papel un dedo que asoma en el borde; el texto que hay debajo no se puede recuperar"), p.removeFinger) { p.removeFinger = it }
            Toggle(tx("Sayfa numaralarını yok say", "Ignore page numbers", "Ignorar los números de página"), tx("Sayfanın üst/alt şeridindeki tek başına sayıları metne almaz", "Leaves standalone numbers at the top or bottom out of the text", "Deja fuera del texto los números sueltos de arriba o abajo"), p.stripPageNumbers) { p.stripPageNumbers = it }
            Toggle(tx("Eğiklik düzeltme", "Deskew", "Corregir la inclinación"), tx("Sayfa açısını tahmin edip düzeltir", "Estimates and corrects the page angle", "Calcula y corrige el ángulo de la página"), p.preDeskew) { p.preDeskew = it }
            Toggle(tx("Gri tonlama", "Greyscale", "Escala de grises"), "", p.preGray) { p.preGray = it }
            Toggle(tx("Kontrast germe", "Stretch contrast", "Ampliar el contraste"), tx("Soluk baskılarda yardımcı olabilir", "May help with faded print", "Puede ayudar con impresiones descoloridas"), p.preContrast) { p.preContrast = it }
            Toggle(tx("Gürültü azaltma", "Reduce noise", "Reducir el ruido"), tx("Hafif bulanıklaştırır; küçük puntoda zarar verebilir", "Blurs slightly; may hurt small print", "Difumina un poco; puede perjudicar la letra pequeña"), p.preDenoise) { p.preDenoise = it }
            Toggle(tx("Uyarlamalı eşikleme", "Adaptive threshold", "Umbral adaptativo"), tx("Siyah-beyaza çevirir; fotoğraf/renkli zeminlerde risklidir", "Turns the page black and white; risky with photos or coloured backgrounds", "Convierte la página a blanco y negro; arriesgado con fotos o fondos de color"), p.preAdaptive) { p.preAdaptive = it }
            Text(tx("Ön işleme her zaman fayda sağlamaz. Varsayılan hepsi kapalı; kendi sayfalarınızda karşılaştırarak seçin.", "These steps do not always help. They are off by default; compare on your own pages before choosing.", "Estos pasos no siempre ayudan. Vienen desactivados; compara con tus propias páginas antes de elegir."), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text(tx("Performans", "Performance", "Rendimiento"), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tx("Sakin (2 iş parçacığı)", "Calm (2 threads)", "Suave (2 hilos)"), tx("Dengeli", "Balanced", "Equilibrado"), tx("Hızlı", "Fast", "Rápida")).forEachIndexed { i, l -> FilterChip(perf == i, { perf = i; p.performance = i }, label = { Text(l) }) }
            }
            Text(tx("Çalışan iş parçacığı: ${p.threads()} (tespit edilen çekirdek: ${Runtime.getRuntime().availableProcessors()})", "Threads in use: ${p.threads()} (cores found: ${Runtime.getRuntime().availableProcessors()})", "Hilos en uso: ${p.threads()} (núcleos encontrados: ${Runtime.getRuntime().availableProcessors()})"), style = MaterialTheme.typography.bodySmall)
            Text(tx("İşlenecek en uzun kenar: ${maxSide.toInt()} px", "Longest side to process: ${maxSide.toInt()} px", "Lado más largo que se procesa: ${maxSide.toInt()} px"))
            Slider(maxSide, { maxSide = it }, valueRange = 1600f..4000f, steps = 11, onValueChangeFinished = { p.maxSide = maxSide.toInt() })
            Text(tx("Sayfalar sırayla işlenir; cihaz ciddi ısınırsa iş soğuyana kadar bekler. Yüksek çözünürlük küçük puntoda doğruluğu artırır, süreyi ve belleği de artırır.", "Pages are read one at a time; if the device gets very hot, work waits until it cools. Higher resolution helps small print but takes more time and memory.", "Las páginas se leen de una en una; si el dispositivo se calienta mucho, el trabajo espera a que se enfríe. Una resolución mayor ayuda con la letra pequeña, pero usa más tiempo y memoria."), style = MaterialTheme.typography.bodySmall)
            Text(tx("Düşük güven eşiği: %${(lowConf * 100).toInt()}", "Low-confidence threshold: ${(lowConf * 100).toInt()}%", "Límite de poca confianza: ${(lowConf * 100).toInt()} %"))
            Slider(lowConf, { lowConf = it }, valueRange = 0.5f..0.98f, onValueChangeFinished = { p.lowConf = lowConf })
            HorizontalDivider()
            Text(tx("Tema", "Theme", "Tema"), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tx("Sistem", "System", "Sistema"), tx("Açık", "Light", "Claro"), tx("Koyu (AMOLED)", "Dark (AMOLED)", "Oscuro (AMOLED)")).forEachIndexed { i, l -> FilterChip(theme == i, { theme = i; onTheme(i) }, label = { Text(l) }) }
            }
            HorizontalDivider()
            Text(tx("Modeller", "Models", "Modelos"), style = MaterialTheme.typography.titleMedium)
            models.forEach { (n, s) -> Text("$n: ${if (s > 0) formatBytes(s) else tx("henüz açılmadı", "not unpacked yet", "aún sin desempaquetar")}", style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ scope.launch { msg = tx("Modeller hazırlanıyor…", "Preparing models…", "Preparando los modelos…"); withContext(Dispatchers.IO) { c.store.ensure() }; models = c.store.report(); msg = tx("Modeller hazır", "Models are ready", "Los modelos están listos") } }) { Text(tx("Modelleri doğrula/aç", "Check/unpack models", "Comprobar/desempaquetar los modelos")) }
                OutlinedButton({ scope.launch { msg = tx("Yeniden kuruluyor…", "Reinstalling…", "Reinstalando…"); c.runner.withEngines { c.runner.engines.release(); c.store.reset() }; models = c.store.report(); msg = tx("Modeller yeniden kuruldu", "Models reinstalled", "Modelos reinstalados") } }) { Text(tx("Yeniden kur", "Reinstall", "Reinstalar")) }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Text(tx("Modeller APK içindedir; OCR çevrimdışı çalışır. İnternet yalnızca ISBN'den kitap bilgisi (ad, yazar, yayınevi) getirmek için kullanılır ve yalnızca ISBN numarası gönderilir; sayfa görüntüleri ve metinler cihazdan çıkmaz.", "The models come with the app and work offline. The internet is only used to look up a book (title, author, publisher) and only the ISBN is sent; page photos and text never leave your device.", "Los modelos vienen con la app y funcionan sin conexión. Internet solo se usa para buscar un libro (título, autor, editorial) y solo se envía el ISBN; las fotos y el texto de las páginas nunca salen de tu dispositivo."), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text(tx("Önbellek", "Cache", "Caché"), style = MaterialTheme.typography.titleMedium)
            var cacheSize by remember { mutableStateOf(tr.kitapocr.data.CacheGuard.size(ctx)) }
            Text(tx("Geçici dosyalar: ${formatBytes(cacheSize)} (uygulama bunu en fazla ~${tr.kitapocr.data.CacheGuard.LIMIT shr 20} MB'ta tutar). Kitaplarınız ve sayfalarınız önbellekte değildir.", "Temporary files: ${formatBytes(cacheSize)} (kept under ~${tr.kitapocr.data.CacheGuard.LIMIT shr 20} MB). Your books and pages are not in the cache.", "Archivos temporales: ${formatBytes(cacheSize)} (se mantienen por debajo de ~${tr.kitapocr.data.CacheGuard.LIMIT shr 20} MB). Tus libros y páginas no están en la caché."), style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ tr.kitapocr.data.CacheGuard.clear(ctx); cacheSize = tr.kitapocr.data.CacheGuard.size(ctx) }) { Text(tx("Önbelleği temizle", "Clear cache", "Vaciar la caché")) }
            HorizontalDivider()
            Text(tx("Cihaz", "Device", "Dispositivo"), style = MaterialTheme.typography.titleMedium)
            val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
            Text("${Build.MANUFACTURER} ${Build.MODEL} · SoC: $soc · ABI: ${Build.SUPPORTED_ABIS.firstOrNull()} · Android ${Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodySmall)
            val rt = Runtime.getRuntime()
            Text(tx("Uygulama bellek sınırı: ${rt.maxMemory() shr 20} MB", "App memory limit: ${rt.maxMemory() shr 20} MB", "Límite de memoria de la app: ${rt.maxMemory() shr 20} MB"), style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ nav.navigate("licenses") }, Modifier.fillMaxWidth()) { Text(tx("Açık kaynak lisansları", "Open-source licences", "Licencias de código abierto")) }
        }
    }
}
