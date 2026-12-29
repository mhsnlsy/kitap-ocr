package tr.kitapocr.ui

import tr.kitapocr.tx
import androidx.compose.foundation.verticalScroll
import android.content.Intent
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
import tr.kitapocr.data.gaps
import tr.kitapocr.export.ExportKind

private const val PAPYRIO = "app.papyrio.reader"

/** Sayfa görüntülerini galeriye kaydeder; eski Android'de paylaşım penceresi açar. */
suspend fun saveImages(ctx: android.content.Context, c: AppContainer, pages: List<tr.kitapocr.data.PageEntity>, name: String) {
    val r = runCatching { withContext(Dispatchers.IO) { c.exporter.saveToGallery(pages, fileBase(name)) } }
    if (r.isSuccess && r.getOrNull() == null && pages.isNotEmpty()) { val f = withContext(Dispatchers.IO) { c.exporter.shareableImage(pages[0], fileBase(name)) }; shareFile(ctx, f, "image/*", name); return }
    Toast.makeText(ctx, r.fold({ tx("Galeriye kaydedildi: Papyrio Scan klasörü", "Saved to the gallery: Papyrio Scan folder") }, { tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}") }), Toast.LENGTH_LONG).show()
}

fun shareFile(ctx: android.content.Context, f: java.io.File, mime: String, title: String) {
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newUri(ctx.contentResolver, f.name, uri) }, title))
}

private fun fileBase(title: String) = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { tx("kitap", "book") }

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
        if (uris.isNotEmpty()) scope.launch { busy = tx("Aktarılıyor…", "Importing…"); c.importUris(bookId, uris) { busy = it }; busy = null }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { busy = tx("Aktarılıyor…", "Importing…"); c.importUris(bookId, uris) { busy = it }; busy = null }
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
            Toast.makeText(ctx, if (r.isSuccess) tx("Kaydedildi: ${kind.label}", "Saved: ${kind.label}") + (if (done < total) tx(" — ${total - done} sayfanın OCR'ı henüz yok", " — ${total - done} page(s) not read yet") else "") else tx("Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", "Export error: ${r.exceptionOrNull()?.message}"), Toast.LENGTH_LONG).show()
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
                    fun create(k: ExportKind) = (android.provider.DocumentsContract.createDocument(cr, dir, k.mime, fileBase(bk.title) + "." + k.ext) ?: error(tx("Dosya oluşturulamadı", "Could not create the file"))).also { made += it }
                    val e = create(ExportKind.EPUB_TEXT); val p = create(ExportKind.PDF_LAYOUT)
                    cr.openOutputStream(e, "wt")!!.buffered().use { eo -> cr.openOutputStream(p, "wt")!!.buffered().use { po -> c.exporter.writeBoth(bk, eo, po) { exportProgress = it } } }
                }
            }
            exportProgress = -1f
            if (r.isFailure) made.forEach { u -> runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, u) } }
            Toast.makeText(ctx, if (r.isSuccess) tx("EPUB ve PDF kaydedildi", "EPUB and PDF saved") + (if (done < total) tx(" — ${total - done} sayfanın OCR'ı henüz yok", " — ${total - done} page(s) not read yet") else "") else tx("Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", "Export error: ${r.exceptionOrNull()?.message}"), Toast.LENGTH_LONG).show()
        }
    }

    // Papyrio eReader kuruluysa kitap doğrudan orada açılır; değilse sistemin paylaşım penceresi çıkar
    val hasPapyrio = remember { ctx.packageManager.getLaunchIntentForPackage(PAPYRIO) != null }
    fun openEpub(bk: tr.kitapocr.data.BookEntity) { scope.launch {
        exportProgress = 0f
        val r = runCatching {
            val f = withContext(Dispatchers.IO) { c.exporter.shareable(bk, ExportKind.EPUB_TEXT, fileBase(bk.title)) }
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            fun grant(i: Intent) = i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newUri(ctx.contentResolver, f.name, uri) }
            val opened = hasPapyrio && try { ctx.startActivity(grant(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ExportKind.EPUB_TEXT.mime).setPackage(PAPYRIO))); true } catch (_: android.content.ActivityNotFoundException) { false }
            if (!opened) ctx.startActivity(Intent.createChooser(grant(Intent(Intent.ACTION_SEND).setType(ExportKind.EPUB_TEXT.mime).putExtra(Intent.EXTRA_STREAM, uri)), bk.title))
        }
        exportProgress = -1f
        r.exceptionOrNull()?.let { Toast.makeText(ctx, tx("Dışa aktarma hatası: ${it.message}", "Export error: ${it.message}"), Toast.LENGTH_LONG).show() }
    } }

    var gapTick by remember { mutableStateOf(0) }
    val gaps = remember(pages, gapTick) { pages.gaps().filter { !c.prefs.gapHidden(bookId, it.second.key) } }
    val b = book
    val running = c.isActive(bookId) && done + errors < total

    Scaffold(topBar = {
        TopAppBar(title = { Text(b?.title ?: tx("Kitap", "Book"), maxLines = 1) },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back")) } },
            actions = {
                IconButton({ editMeta = true }) { Icon(Icons.Default.Edit, tx("Künye bilgilerini düzenle", "Edit book details")) }
                Box {
                    IconButton({ exportMenu = true }, enabled = total > 0) { Icon(Icons.Default.Download, tx("Dışa aktar", "Export")) }
                    DropdownMenu(exportMenu, { exportMenu = false }) {
                        DropdownMenuItem({ Text(tx("EPUB + PDF birlikte", "EPUB + PDF together")) }, onClick = { exportMenu = false; both.launch(null) })
                        ExportKind.entries.forEach { k ->
                            DropdownMenuItem({ Text(k.label) }, onClick = {
                                exportMenu = false; pendingExport = k
                                saver.launch(fileBase(b?.title ?: tx("kitap", "book")) + "." + k.ext)
                            })
                        }
                    }
                }
                IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, tx("Kitabı sil", "Delete book")) }
            })
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b != null && !b.doc) Text(listOf(b.author, b.publisher, b.year, b.isbn.takeIf { it.isNotBlank() }?.let { "ISBN $it" }).filter { !it.isNullOrBlank() }.joinToString(" · ").ifEmpty { tx("Künye bilgisi yok", "No book details") }, style = MaterialTheme.typography.bodyMedium)
                    Text(tx("$total sayfa · $done tamamlandı", "$total ${if (total == 1) "page" else "pages"} · $done done") + if (errors > 0) tx(" · $errors hata", " · $errors failed") else "", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, Modifier.fillMaxWidth())
                    if (b != null && !b.doc) for ((pg, g) in gaps.take(5)) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                            Text(gapText(g), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                TextButton({ nav.navigate("page/${pg.id}") }) { Text(tx("${g.before}. sayfaya git", "Go to page ${g.before}")) }
                                TextButton({ c.prefs.hideGap(bookId, g.key); gapTick++ }) { Text(if (g.mixed) tx("Sıra doğru", "Order is right") else tx("Eksik değil", "Not missing")) }
                            }
                        }
                    }
                    if (b != null && !b.doc && gaps.size > 5) Text(tx("Atlanan başka sayfalar da var (${gaps.size - 5}).", "There are more skipped pages (${gaps.size - 5})."), style = MaterialTheme.typography.bodySmall)
                    busy?.let { Text(it, color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (exportProgress >= 0f) { Text(tx("Dışa aktarılıyor…", "Exporting…"), color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(progress = { exportProgress }, Modifier.fillMaxWidth()) }
                    if (b?.doc == true && done > 0) {
                        Button({ scope.launch {
                            exportProgress = 0f; val r = runCatching { shareFile(ctx, withContext(Dispatchers.IO) { c.exporter.shareable(b, ExportKind.PDF_SEARCHABLE, fileBase(b.title)) }, "application/pdf", b.title) }; exportProgress = -1f
                            r.exceptionOrNull()?.let { Toast.makeText(ctx, tx("Dışa aktarma hatası: ${it.message}", "Export error: ${it.message}"), Toast.LENGTH_LONG).show() }
                        } }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("PDF olarak paylaş", "Share as PDF")) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({ scope.launch { saveImages(ctx, c, c.repo.pageList(bookId), b.title) } }, Modifier.weight(1f)) { Text(tx("Görsel olarak kaydet", "Save as image")) }
                            FilledTonalButton({ scope.launch {
                                val t = c.repo.pageList(bookId).joinToString("\n\n") { it.effectiveText }.trim()
                                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(b.title, t))
                                Toast.makeText(ctx, if (t.isEmpty()) tx("Bu sayfada yazı bulunamadı.", "No text found on this page.") else tx("Metin kopyalandı", "Text copied"), Toast.LENGTH_SHORT).show()
                            } }, Modifier.weight(1f)) { Text(tx("Metni kopyala", "Copy text")) }
                        }
                    }
                    (if (b?.doc == true && done > 0) tx("Sayfa ekle (kamera)", "Add a page (camera)") else if (b?.doc == true) tx("Sayfayı tara", "Scan the page") else tx("Seri tarama (kamera, otomatik çekim)", "Scan pages (camera, automatic)")).let { t ->
                        if (b?.doc == true && done > 0) OutlinedButton({ nav.navigate("scan/$bookId") }, Modifier.fillMaxWidth()) { Text(t) } else Button({ nav.navigate("scan/$bookId") }, Modifier.fillMaxWidth()) { Text(t) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f)) { Text(tx("Fotoğraf ekle", "Add photos")) }
                        FilledTonalButton({ filePicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf")) }, Modifier.weight(1f)) { Text(tx("Dosya / PDF ekle", "Add files / PDF")) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (running) OutlinedButton({ c.stopOcr(bookId) }, Modifier.weight(1f)) { Text(tx("OCR'ı duraklat", "Pause reading")) }
                        else Button({
                            scope.launch { if (errors > 0) c.repo.requeueNotDone(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0 && done < total) { Text(if (done == 0) tx("OCR başlat", "Start reading") else tx("OCR'a devam et", "Continue reading")) }
                        OutlinedButton({
                            scope.launch { c.repo.requeueAll(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0) { Text(tx("Tümünü yeniden OCR", "Read all again")) }
                    }
                    if (done > 0 && b != null && !b.doc) Button({ openEpub(b) }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(if (hasPapyrio) tx("Papyrio'da aç", "Open in Papyrio") else tx("EPUB'u aç ya da paylaş", "Open or share EPUB")) }
                    if (done > 0 && b?.doc != true) OutlinedButton({ both.launch(null) }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("EPUB + PDF oluştur", "Create EPUB + PDF")) }
                    Text(tx("Önizleme için bir sayfaya dokunun · uzun basınca sayfa işlemleri açılır. OCR arka planda sürer; uygulama kapansa da kaldığı yerden devam eder.", "Tap a page to preview it, or hold it for page actions. Reading continues in the background and picks up where it left off if the app closes."),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            itemsIndexed(pages, key = { _, p -> p.id }) { i, p ->
                Card(Modifier.fillMaxWidth().clickable { nav.navigate("page/${p.id}") }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column {
                        val bmp by rememberBitmap(p.imagePath, 360)
                        Box(Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                            bmp?.let { Image(it.asImageBitmap(), tx("Sayfa ${i + 1}", "Page ${i + 1}"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                                Text(if (p.dupOf != null) tx("Tekrar — dışa aktarılmaz", "Duplicate — not exported") else if (p.note != null) tx("Uyarı var — açıp bakın", "Warning — open to see") else statusLabel(p.status), style = MaterialTheme.typography.labelSmall)
                            }
                            Box {
                                TextButton({ pageMenu = p }, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { Text("⋮") }
                                DropdownMenu(pageMenu?.id == p.id, { pageMenu = null }) {
                                    DropdownMenuItem({ Text(tx("Sola döndür", "Rotate left")) }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, -90) } })
                                    DropdownMenuItem({ Text(tx("Sağa döndür", "Rotate right")) }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, 90) } })
                                    DropdownMenuItem({ Text(tx("Öne taşı", "Move earlier")) }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, -1) } }, enabled = i > 0)
                                    DropdownMenuItem({ Text(tx("Arkaya taşı", "Move later")) }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, 1) } }, enabled = i < pages.lastIndex)
                                    DropdownMenuItem({ Text(tx("Kenarları düzelt", "Adjust edges")) }, { pageMenu = null; nav.navigate("crop/${p.id}") })
                                    DropdownMenuItem({ Text(tx("Yeniden OCR", "Read again")) }, { pageMenu = null; scope.launch { c.repo.requeuePage(p.id); c.startOcr(bookId) } })
                                    if (p.basePath != null) DropdownMenuItem({ Text(tx("Çift sayfa değil, birleştir", "Not a spread, join")) }, { pageMenu = null; scope.launch { c.repo.mergeSpread(p.id); c.startOcr(bookId) } })
                                    else DropdownMenuItem({ Text(tx("Çift sayfayı ayır", "Split into two pages")) }, { pageMenu = null; scope.launch { c.repo.forceSpread(p.id); c.startOcr(bookId) } })
                                    DropdownMenuItem({ Text(if (p.cleanOff) tx("Düzleştirmeyi aç", "Turn flattening on") else tx("Düzleştirmeyi kapat", "Turn flattening off")) }, { pageMenu = null; scope.launch { c.repo.setCleanOff(p.id, !p.cleanOff); c.startOcr(bookId) } })
                                    if (p.dupOf != null) DropdownMenuItem({ Text(tx("Tekrar değil, dahil et", "Not a duplicate, include")) }, { pageMenu = null; scope.launch { c.repo.keepPage(p.id) } })
                                    DropdownMenuItem({ Text(tx("Kapak yap", "Use as cover")) }, { pageMenu = null; b?.let { bk -> scope.launch { c.repo.updateBook(bk.copy(coverPageId = p.id)) } } })
                                    DropdownMenuItem({ Text(tx("Sil", "Delete")) }, { pageMenu = null; scope.launch { c.repo.deletePage(p.id) } })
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
        var isb by remember { mutableStateOf(b.isbn) }; var lang by remember { mutableStateOf(if (b.langAuto) null else b.language) }
        AlertDialog({ editMeta = false }, title = { Text(tx("Künye", "Book details")) }, text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(t, { t = it }, label = { Text(tx("Kitap adı", "Title")) }, singleLine = true)
                OutlinedTextField(a, { a = it }, label = { Text(tx("Yazar", "Author")) }, singleLine = true)
                OutlinedTextField(pu, { pu = it }, label = { Text(tx("Yayınevi", "Publisher")) }, singleLine = true)
                OutlinedTextField(y, { y = it }, label = { Text(tx("Basım yılı", "Year")) }, singleLine = true)
                OutlinedTextField(isb, { isb = it }, label = { Text("ISBN") }, singleLine = true)
                LangPicker(lang) { lang = it }
                FilledTonalButton({
                    val n = tr.kitapocr.core.Isbn.normalize(isb)
                    if (n == null) Toast.makeText(ctx, tx("Geçerli bir ISBN yazın.", "Enter a valid ISBN."), Toast.LENGTH_SHORT).show()
                    else scope.launch {
                        val i = tr.kitapocr.ocr.Lookup.fetch(n)
                        if (i == null) Toast.makeText(ctx, tx("Kitap bulunamadı ya da internet yok.", "Book not found, or no internet connection."), Toast.LENGTH_LONG).show()
                        else { isb = n; if (t.isBlank()) t = i.title; if (a.isBlank()) a = i.author; if (pu.isBlank()) pu = i.publisher; if (y.isBlank()) y = i.year }
                    }
                }, Modifier.fillMaxWidth()) { Text(tx("ISBN'den boş alanları doldur (internet)", "Fill empty fields from ISBN (internet)")) }
            }
        }, confirmButton = { TextButton({ scope.launch { c.repo.updateBook((c.repo.getBook(bookId) ?: b).copy(title = t.ifBlank { b.title }, author = a, publisher = pu, year = y, langAuto = lang == null, language = lang ?: b.language, isbn = tr.kitapocr.core.Isbn.normalize(isb) ?: isb.trim())) }; editMeta = false }) { Text(tx("Kaydet", "Save")) } },
            dismissButton = { TextButton({ editMeta = false }) { Text(tx("Vazgeç", "Cancel")) } })
    }
    if (confirmDelete && b != null) AlertDialog({ confirmDelete = false }, title = { Text(tx("Kitap silinsin mi?", "Delete this book?")) },
        text = { Text(tx("\"${b.title}\" ve cihazdaki tüm sayfa dosyaları kalıcı olarak silinir. Bu işlem geri alınamaz.", "\"${b.title}\" and all of its pages on this device will be permanently deleted. This cannot be undone.")) },
        confirmButton = { TextButton({ confirmDelete = false; c.stopOcr(bookId); scope.launch { c.repo.deleteBook(b); nav.popBackStack() } }) { Text(tx("Sil", "Delete")) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(tx("Vazgeç", "Cancel")) } })
}
