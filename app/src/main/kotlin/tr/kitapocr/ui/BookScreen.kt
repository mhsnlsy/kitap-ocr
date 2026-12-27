package tr.kitapocr.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.data.PageLite
import tr.kitapocr.export.ExportKind

private fun fileBase(title: String) = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "kitap" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryBook(c: AppContainer, nav: NavController, bookId: Long) {
    val ctx = LocalContext.current
    val book by c.repo.book(bookId).collectAsState(null)
    val pages by c.repo.pages(bookId).collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var editMeta by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<ExportKind?>(null) }
    var exportProgress by remember { mutableFloatStateOf(-1f) }
    var pageMenu by remember { mutableStateOf<PageLite?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) scope.launch { busy = "Aktarılıyor…"; c.importUris(bookId, uris) { busy = it }; busy = null }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { busy = "Aktarılıyor…"; c.importUris(bookId, uris) { busy = it }; busy = null }
    }
    val total = pages.size; val done = pages.count { it.status == "DONE" }; val errors = pages.count { it.status == "ERROR" }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val kind = pendingExport; val b = book
        pendingExport = null
        if (uri != null && kind != null && b != null) scope.launch {
            exportProgress = 0f
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.buffered().use { c.exporter.write(b, kind, it) { p -> exportProgress = p } }
                }
            }
            exportProgress = -1f
            // yarım kalmış bozuk dosya bırakma
            if (r.isFailure) runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            tr.kitapocr.data.CacheGuard.trim(ctx)
            Toast.makeText(ctx, if (r.isSuccess) "Kaydedildi: ${kind.label}" + (if (done < total) " — ${total - done} sayfanın OCR'ı henüz yok" else "") else "Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
        }
    }

    val both = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val bk = book
        if (tree != null && bk != null) scope.launch {
            exportProgress = 0f
            val made = ArrayList<android.net.Uri>()
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val cr = ctx.contentResolver
                    val dir = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
                    fun create(k: ExportKind) = (android.provider.DocumentsContract.createDocument(cr, dir, k.mime, fileBase(bk.title) + "." + k.ext) ?: error("Dosya oluşturulamadı")).also { made += it }
                    val e = create(ExportKind.EPUB_TEXT); val p = create(ExportKind.PDF_LAYOUT)
                    cr.openOutputStream(e, "wt")!!.buffered().use { eo -> cr.openOutputStream(p, "wt")!!.buffered().use { po -> c.exporter.writeBoth(bk, eo, po) { exportProgress = it } } }
                }
            }
            exportProgress = -1f
            if (r.isFailure) made.forEach { u -> runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, u) } }
            Toast.makeText(ctx, if (r.isSuccess) "EPUB ve PDF kaydedildi" + (if (done < total) " — ${total - done} sayfanın OCR'ı henüz yok" else "") else "Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
        }
    }

    val b = book
    val running = c.isActive(bookId) && done + errors < total

    Scaffold(topBar = {
        TopAppBar(title = { Text(b?.title ?: "Kitap", maxLines = 1) },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Geri") } },
            actions = {
                IconButton({ editMeta = true }) { Icon(Icons.Default.Edit, "Künye bilgilerini düzenle") }
                Box {
                    IconButton({ exportMenu = true }, enabled = total > 0) { Icon(Icons.Default.Download, "Dışa aktar") }
                    DropdownMenu(exportMenu, { exportMenu = false }) {
                        DropdownMenuItem({ Text("EPUB + PDF birlikte") }, onClick = { exportMenu = false; both.launch(null) })
                        ExportKind.entries.forEach { k ->
                            DropdownMenuItem({ Text(k.label) }, onClick = {
                                exportMenu = false; pendingExport = k
                                saver.launch(fileBase(b?.title ?: "kitap") + "." + k.ext)
                            })
                        }
                    }
                }
                IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, "Kitabı sil") }
            })
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b != null) Text(listOf(b.author, b.publisher, b.year, b.isbn.takeIf { it.isNotBlank() }?.let { "ISBN $it" }).filter { !it.isNullOrBlank() }.joinToString(" · ").ifEmpty { "Künye bilgisi yok" }, style = MaterialTheme.typography.bodyMedium)
                    Text("$total sayfa · $done tamamlandı" + if (errors > 0) " · $errors hata" else "", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, Modifier.fillMaxWidth())
                    busy?.let { Text(it, color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (exportProgress >= 0f) { Text("Dışa aktarılıyor…", color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(progress = { exportProgress }, Modifier.fillMaxWidth()) }
                    Button({ nav.navigate("scan/$bookId") }, Modifier.fillMaxWidth()) { Text("Seri tarama (kamera, otomatik çekim)") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f)) { Text("Fotoğraf ekle") }
                        FilledTonalButton({ filePicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf")) }, Modifier.weight(1f)) { Text("Dosya / PDF ekle") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (running) OutlinedButton({ c.stopOcr(bookId) }, Modifier.weight(1f)) { Text("OCR'ı duraklat") }
                        else Button({
                            scope.launch { if (errors > 0) c.repo.requeueNotDone(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0 && done < total) { Text(if (done == 0) "OCR başlat" else "OCR'a devam et") }
                        OutlinedButton({
                            scope.launch { c.repo.requeueAll(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0) { Text("Tümünü yeniden OCR") }
                    }
                    if (done > 0) Button({ both.launch(null) }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text("EPUB + PDF oluştur") }
                    Text("Önizleme için bir sayfaya dokunun · uzun basınca sayfa işlemleri açılır. OCR arka planda sürer; uygulama kapansa da kaldığı yerden devam eder.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            itemsIndexed(pages, key = { _, p -> p.id }) { i, p ->
                Card(Modifier.fillMaxWidth().clickable { nav.navigate("page/${p.id}") }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column {
                        val bmp by rememberBitmap(p.imagePath, 360)
                        Box(Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                            bmp?.let { Image(it.asImageBitmap(), "Sayfa ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                                Text(if (p.dupOf != null) "Tekrar — dışa aktarılmaz" else if (p.note != null) "Uyarı var — açıp bakın" else statusLabel(p.status), style = MaterialTheme.typography.labelSmall)
                            }
                            Box {
                                TextButton({ pageMenu = p }, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { Text("⋮") }
                                DropdownMenu(pageMenu?.id == p.id, { pageMenu = null }) {
                                    DropdownMenuItem({ Text("Sola döndür") }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, -90) } })
                                    DropdownMenuItem({ Text("Sağa döndür") }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, 90) } })
                                    DropdownMenuItem({ Text("Öne taşı") }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, -1) } }, enabled = i > 0)
                                    DropdownMenuItem({ Text("Arkaya taşı") }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, 1) } }, enabled = i < pages.lastIndex)
                                    DropdownMenuItem({ Text("Yeniden OCR") }, { pageMenu = null; scope.launch { c.repo.requeuePage(p.id); c.startOcr(bookId) } })
                                    if (p.basePath != null) DropdownMenuItem({ Text("Çift sayfa değil, birleştir") }, { pageMenu = null; scope.launch { c.repo.mergeSpread(p.id); c.startOcr(bookId) } })
                                    else DropdownMenuItem({ Text("Çift sayfayı ayır") }, { pageMenu = null; scope.launch { c.repo.forceSpread(p.id); c.startOcr(bookId) } })
                                    DropdownMenuItem({ Text(if (p.cleanOff) "Düzleştirmeyi aç" else "Düzleştirmeyi kapat") }, { pageMenu = null; scope.launch { c.repo.setCleanOff(p.id, !p.cleanOff); c.startOcr(bookId) } })
                                    if (p.dupOf != null) DropdownMenuItem({ Text("Tekrar değil, dahil et") }, { pageMenu = null; scope.launch { c.repo.keepPage(p.id) } })
                                    DropdownMenuItem({ Text("Kapak yap") }, { pageMenu = null; b?.let { bk -> scope.launch { c.repo.updateBook(bk.copy(coverPageId = p.id)) } } })
                                    DropdownMenuItem({ Text("Sil") }, { pageMenu = null; scope.launch { c.repo.deletePage(p.id) } })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editMeta && b != null) {
        var t by remember { mutableStateOf(b.title) }; var a by remember { mutableStateOf(b.author) }
        var pu by remember { mutableStateOf(b.publisher) }; var y by remember { mutableStateOf(b.year) }
        var isb by remember { mutableStateOf(b.isbn) }
        AlertDialog({ editMeta = false }, title = { Text("Künye") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(t, { t = it }, label = { Text("Kitap adı") }, singleLine = true)
                OutlinedTextField(a, { a = it }, label = { Text("Yazar") }, singleLine = true)
                OutlinedTextField(pu, { pu = it }, label = { Text("Yayınevi") }, singleLine = true)
                OutlinedTextField(y, { y = it }, label = { Text("Basım yılı") }, singleLine = true)
                OutlinedTextField(isb, { isb = it }, label = { Text("ISBN") }, singleLine = true)
                FilledTonalButton({
                    val n = tr.kitapocr.core.Isbn.normalize(isb)
                    if (n == null) Toast.makeText(ctx, "Geçerli bir ISBN yazın.", Toast.LENGTH_SHORT).show()
                    else scope.launch {
                        val i = tr.kitapocr.ocr.Lookup.fetch(n)
                        if (i == null) Toast.makeText(ctx, "Kitap bulunamadı ya da internet yok.", Toast.LENGTH_LONG).show()
                        else { isb = n; if (t.isBlank()) t = i.title; if (a.isBlank()) a = i.author; if (pu.isBlank()) pu = i.publisher; if (y.isBlank()) y = i.year }
                    }
                }, Modifier.fillMaxWidth()) { Text("ISBN'den boş alanları doldur (internet)") }
            }
        }, confirmButton = { TextButton({ scope.launch { c.repo.updateBook(b.copy(title = t.ifBlank { b.title }, author = a, publisher = pu, year = y, isbn = tr.kitapocr.core.Isbn.normalize(isb) ?: isb.trim())) }; editMeta = false }) { Text("Kaydet") } },
            dismissButton = { TextButton({ editMeta = false }) { Text("Vazgeç") } })
    }
    if (confirmDelete && b != null) AlertDialog({ confirmDelete = false }, title = { Text("Kitap silinsin mi?") },
        text = { Text("\"${b.title}\" ve cihazdaki tüm sayfa dosyaları kalıcı olarak silinir. Bu işlem geri alınamaz.") },
        confirmButton = { TextButton({ confirmDelete = false; c.stopOcr(bookId); scope.launch { c.repo.deleteBook(b); nav.popBackStack() } }) { Text("Sil") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Vazgeç") } })
}
