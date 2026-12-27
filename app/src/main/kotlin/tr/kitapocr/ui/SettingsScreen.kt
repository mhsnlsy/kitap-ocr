package tr.kitapocr.ui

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
        TopAppBar(title = { Text("Ayarlar") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("OCR motoru", style = MaterialTheme.typography.titleMedium)
            EngineChoice.entries.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(engine == e, { engine = e; p.engine = e }, label = { Text(e.label) })
                }
            }
            Text("Karma, Tesseract'ı temel alıp Paddle ile düşük güvenli ve eksik satırları tamamlar. Varsayılan seçim, sentetik test setindeki ölçüme dayanır; gerçek kitaplarda sonuç değişebilir — sayfa bazında karşılaştırma ekranı ile kendi sayfalarınızda deneyin.",
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("Dil", style = MaterialTheme.typography.titleMedium)
            Text("Türkçe (tur). Paddle çok dilli modeldir; Tesseract tur.traineddata kullanır. Latin harfli yabancı kelimeler de büyük oranda okunur.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(best, { best = true; p.tessBest = true }, label = { Text("Tesseract: best (daha doğru)") })
                FilterChip(!best, { best = false; p.tessBest = false }, label = { Text("fast (daha hızlı)") })
            }
            HorizontalDivider()
            Text("Görüntü ön işleme (yalnızca türev kopya; orijinal korunur)", style = MaterialTheme.typography.titleMedium)
            Toggle("Otomatik sayfa yönü", "Yan/ters çekilmiş sayfayı OCR ile algılayıp döndürür (orijinal korunur)", p.autoOrient) { p.autoOrient = it }
            Toggle("Kıvrık sayfayı düzleştir", "Ciltte bükülen satırları düz hâle getirir", p.flatten) { p.flatten = it }
            Toggle("Çift sayfayı ayır", "Yan yana iki sayfayı sol ve sağ olarak böler", p.splitSpread) { p.splitSpread = it }
            Toggle("Parmağı sil", "Kenardan giren parmağı kâğıt rengiyle kapatır; altındaki yazı geri gelmez", p.removeFinger) { p.removeFinger = it }
            Toggle("Sayfa numaralarını yok say", "Sayfanın üst/alt şeridindeki tek başına sayıları metne almaz", p.stripPageNumbers) { p.stripPageNumbers = it }
            Toggle("Eğiklik düzeltme", "Sayfa açısını tahmin edip düzeltir", p.preDeskew) { p.preDeskew = it }
            Toggle("Gri tonlama", "", p.preGray) { p.preGray = it }
            Toggle("Kontrast germe", "Soluk baskılarda yardımcı olabilir", p.preContrast) { p.preContrast = it }
            Toggle("Gürültü azaltma", "Hafif bulanıklaştırır; küçük puntoda zarar verebilir", p.preDenoise) { p.preDenoise = it }
            Toggle("Uyarlamalı eşikleme", "Siyah-beyaza çevirir; fotoğraf/renkli zeminlerde risklidir", p.preAdaptive) { p.preAdaptive = it }
            Text("Ön işleme her zaman fayda sağlamaz. Varsayılan hepsi kapalı; kendi sayfalarınızda karşılaştırarak seçin.", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("Performans", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Sakin (2 iş parçacığı)", "Dengeli", "Hızlı").forEachIndexed { i, l -> FilterChip(perf == i, { perf = i; p.performance = i }, label = { Text(l) }) }
            }
            Text("Çalışan iş parçacığı: ${p.threads()} (tespit edilen çekirdek: ${Runtime.getRuntime().availableProcessors()})", style = MaterialTheme.typography.bodySmall)
            Text("İşlenecek en uzun kenar: ${maxSide.toInt()} px")
            Slider(maxSide, { maxSide = it }, valueRange = 1600f..4000f, steps = 11, onValueChangeFinished = { p.maxSide = maxSide.toInt() })
            Text("Sayfalar sırayla işlenir; cihaz ciddi ısınırsa iş soğuyana kadar bekler. Yüksek çözünürlük küçük puntoda doğruluğu artırır, süreyi ve belleği de artırır.", style = MaterialTheme.typography.bodySmall)
            Text("Düşük güven eşiği: %${(lowConf * 100).toInt()}")
            Slider(lowConf, { lowConf = it }, valueRange = 0.5f..0.98f, onValueChangeFinished = { p.lowConf = lowConf })
            HorizontalDivider()
            Text("Tema", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Sistem", "Açık", "Koyu (AMOLED)").forEachIndexed { i, l -> FilterChip(theme == i, { theme = i; onTheme(i) }, label = { Text(l) }) }
            }
            HorizontalDivider()
            Text("Modeller", style = MaterialTheme.typography.titleMedium)
            models.forEach { (n, s) -> Text("$n: ${if (s > 0) formatBytes(s) else "henüz açılmadı"}", style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ scope.launch { msg = "Modeller hazırlanıyor…"; withContext(Dispatchers.IO) { c.store.ensure() }; models = c.store.report(); msg = "Modeller hazır" } }) { Text("Modelleri doğrula/aç") }
                OutlinedButton({ scope.launch { msg = "Yeniden kuruluyor…"; c.runner.withEngines { c.runner.engines.release(); c.store.reset() }; models = c.store.report(); msg = "Modeller yeniden kuruldu" } }) { Text("Yeniden kur") }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Text("Modeller APK içindedir; OCR çevrimdışı çalışır. İnternet yalnızca ISBN'den kitap bilgisi (ad, yazar, yayınevi) getirmek için kullanılır ve yalnızca ISBN numarası gönderilir; sayfa görüntüleri ve metinler cihazdan çıkmaz.", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("Önbellek", style = MaterialTheme.typography.titleMedium)
            var cacheSize by remember { mutableStateOf(tr.kitapocr.data.CacheGuard.size(ctx)) }
            Text("Geçici dosyalar: ${formatBytes(cacheSize)} (uygulama bunu en fazla ~${tr.kitapocr.data.CacheGuard.LIMIT shr 20} MB'ta tutar). Kitaplarınız ve sayfalarınız önbellekte değildir.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ tr.kitapocr.data.CacheGuard.clear(ctx); cacheSize = tr.kitapocr.data.CacheGuard.size(ctx) }) { Text("Önbelleği temizle") }
            HorizontalDivider()
            Text("Cihaz", style = MaterialTheme.typography.titleMedium)
            val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
            Text("${Build.MANUFACTURER} ${Build.MODEL} · SoC: $soc · ABI: ${Build.SUPPORTED_ABIS.firstOrNull()} · Android ${Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodySmall)
            val rt = Runtime.getRuntime()
            Text("Uygulama bellek sınırı: ${rt.maxMemory() shr 20} MB", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ nav.navigate("licenses") }, Modifier.fillMaxWidth()) { Text("Açık kaynak lisansları") }
        }
    }
}
