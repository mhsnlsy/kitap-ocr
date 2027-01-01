package tr.kitapocr.ui

import tr.kitapocr.tx
import androidx.compose.foundation.verticalScroll
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
    Toast.makeText(ctx, r.fold({ tx("Galeriye kaydedildi: Papyrio Scan klasörü", "Saved to the gallery: Papyrio Scan folder", "Guardado en la galería: carpeta Papyrio Scan") }, { tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}", "No se pudo guardar: ${it.message}") }), Toast.LENGTH_LONG).show()
}

fun shareFile(ctx: android.content.Context, f: java.io.File, mime: String, title: String) {
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newUri(ctx.contentResolver, f.name, uri) }, title))
}

private fun fileBase(title: String) = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { tx("kitap", "book", "libro") }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    // Çoklu seçim: null iken kapalı; arada silinen ya da ayrılan sayfa seçimden düşer
    var picked by remember { mutableStateOf<Set<Long>?>(null) }
    var confirmPages by remember { mutableStateOf(false) }
    val chosen = picked?.let { s -> pages.map { it.id }.filter { it in s } }
    fun toggle(id: Long) { val s = picked.orEmpty(); picked = if (id in s) s - id else s + id }
    BackHandler(picked != null) { picked = null }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) scope.launch { busy = tx("Aktarılıyor…", "Importing…", "Importando…"); c.importUris(bookId, uris) { busy = it }; busy = null }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { busy = tx("Aktarılıyor…", "Importing…", "Importando…"); c.importUris(bookId, uris) { busy = it }; busy = null }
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
            Toast.makeText(ctx, if (r.isSuccess) tx("Kaydedildi: ${kind.label}", "Saved: ${kind.label}", "Guardado: ${kind.label}") + (if (done < total) tx(" — ${total - done} sayfanın OCR'ı henüz yok", " — ${total - done} page(s) not read yet", " — páginas aún sin leer: ${total - done}") else "") else tx("Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", "Export error: ${r.exceptionOrNull()?.message}", "Error al exportar: ${r.exceptionOrNull()?.message}"), Toast.LENGTH_LONG).show()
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
                    fun create(k: ExportKind) = (android.provider.DocumentsContract.createDocument(cr, dir, k.mime, fileBase(bk.title) + "." + k.ext) ?: error(tx("Dosya oluşturulamadı", "Could not create the file", "No se pudo crear el archivo"))).also { made += it }
                    val e = create(ExportKind.EPUB_TEXT); val p = create(ExportKind.PDF_LAYOUT)
                    cr.openOutputStream(e, "wt")!!.buffered().use { eo -> cr.openOutputStream(p, "wt")!!.buffered().use { po -> c.exporter.writeBoth(bk, eo, po) { exportProgress = it } } }
                }
            }
            exportProgress = -1f
            if (r.isFailure) made.forEach { u -> runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, u) } }
            Toast.makeText(ctx, if (r.isSuccess) tx("EPUB ve PDF kaydedildi", "EPUB and PDF saved", "EPUB y PDF guardados") + (if (done < total) tx(" — ${total - done} sayfanın OCR'ı henüz yok", " — ${total - done} page(s) not read yet", " — páginas aún sin leer: ${total - done}") else "") else tx("Dışa aktarma hatası: ${r.exceptionOrNull()?.message}", "Export error: ${r.exceptionOrNull()?.message}", "Error al exportar: ${r.exceptionOrNull()?.message}"), Toast.LENGTH_LONG).show()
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
        r.exceptionOrNull()?.let { Toast.makeText(ctx, tx("Dışa aktarma hatası: ${it.message}", "Export error: ${it.message}", "Error al exportar: ${it.message}"), Toast.LENGTH_LONG).show() }
    } }

    var gapTick by remember { mutableStateOf(0) }
    val gaps = remember(pages, gapTick) { pages.gaps().filter { !c.prefs.gapHidden(bookId, it.second.key) } }
    val b = book
    val running = c.isActive(bookId) && done + errors < total

    Scaffold(topBar = {
        if (chosen != null) TopAppBar(title = { Text(tx("${chosen.size} seçili", "${chosen.size} selected", "Seleccionadas: ${chosen.size}"), maxLines = 1) },
            navigationIcon = { IconButton({ picked = null }) { Icon(Icons.Default.Close, tx("Seçimi kapat", "Close selection", "Cerrar la selección")) } },
            actions = {
                val all = chosen.size == pages.size
                IconButton({ picked = if (all) emptySet() else pages.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, if (all) tx("Seçimi temizle", "Clear selection", "Borrar la selección") else tx("Tümünü seç", "Select all", "Seleccionar todo")) }
                IconButton({ picked = null; scope.launch { chosen.forEach { c.repo.requeuePage(it) }; c.startOcr(bookId) } }, enabled = chosen.isNotEmpty()) { Icon(Icons.Default.Refresh, tx("Seçilenleri yeniden oku", "Read selected again", "Leer de nuevo las seleccionadas")) }
                IconButton({ confirmPages = true }, enabled = chosen.isNotEmpty()) { Icon(Icons.Default.Delete, tx("Seçilenleri sil", "Delete selected", "Eliminar las seleccionadas")) }
            })
        else TopAppBar(title = { Text(b?.title ?: tx("Kitap", "Book", "Libro"), maxLines = 1) },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } },
            actions = {
                IconButton({ editMeta = true }) { Icon(Icons.Default.Edit, tx("Künye bilgilerini düzenle", "Edit book details", "Editar los datos del libro")) }
                Box {
                    IconButton({ exportMenu = true }, enabled = total > 0) { Icon(Icons.Default.Download, tx("Dışa aktar", "Export", "Exportar")) }
                    DropdownMenu(exportMenu, { exportMenu = false }) {
                        DropdownMenuItem({ Text(tx("EPUB + PDF birlikte", "EPUB + PDF together", "EPUB + PDF juntos")) }, onClick = { exportMenu = false; both.launch(null) })
                        ExportKind.entries.forEach { k ->
                            DropdownMenuItem({ Text(k.label) }, onClick = {
                                exportMenu = false; pendingExport = k
                                saver.launch(fileBase(b?.title ?: tx("kitap", "book", "libro")) + "." + k.ext)
                            })
                        }
                    }
                }
                IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, tx("Kitabı sil", "Delete book", "Eliminar libro")) }
            })
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b != null && !b.doc) Text(listOf(b.author, b.publisher, b.year, b.isbn.takeIf { it.isNotBlank() }?.let { "ISBN $it" }).filter { !it.isNullOrBlank() }.joinToString(" · ").ifEmpty { tx("Künye bilgisi yok", "No book details", "Sin datos del libro") }, style = MaterialTheme.typography.bodyMedium)
                    Text(tx("$total sayfa · $done tamamlandı", "$total ${if (total == 1) "page" else "pages"} · $done done", "$total ${if (total == 1) "página" else "páginas"} · listas: $done") + if (errors > 0) tx(" · $errors hata", " · $errors failed", " · con error: $errors") else "", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, Modifier.fillMaxWidth())
                    if (b != null && !b.doc) for ((pg, g) in gaps.take(5)) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                            Text(gapText(g), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                TextButton({ nav.navigate("page/${pg.id}") }) { Text(tx("${g.before}. sayfaya git", "Go to page ${g.before}", "Ir a la página ${g.before}")) }
                                TextButton({ c.prefs.hideGap(bookId, g.key); gapTick++ }) { Text(if (g.mixed) tx("Sıra doğru", "Order is right", "El orden es correcto") else tx("Eksik değil", "Not missing", "No falta")) }
                            }
                        }
                    }
                    if (b != null && !b.doc && gaps.size > 5) Text(tx("Atlanan başka sayfalar da var (${gaps.size - 5}).", "There are more skipped pages (${gaps.size - 5}).", "Hay más páginas saltadas (${gaps.size - 5})."), style = MaterialTheme.typography.bodySmall)
                    busy?.let { Text(it, color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (exportProgress >= 0f) { Text(tx("Dışa aktarılıyor…", "Exporting…", "Exportando…"), color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(progress = { exportProgress }, Modifier.fillMaxWidth()) }
                    if (b?.doc == true && done > 0) {
                        Button({ scope.launch {
                            exportProgress = 0f; val r = runCatching { shareFile(ctx, withContext(Dispatchers.IO) { c.exporter.shareable(b, ExportKind.PDF_SEARCHABLE, fileBase(b.title)) }, "application/pdf", b.title) }; exportProgress = -1f
                            r.exceptionOrNull()?.let { Toast.makeText(ctx, tx("Dışa aktarma hatası: ${it.message}", "Export error: ${it.message}", "Error al exportar: ${it.message}"), Toast.LENGTH_LONG).show() }
                        } }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("PDF olarak paylaş", "Share as PDF", "Compartir como PDF")) }
                        OutlinedButton({ scope.launch {
                            exportProgress = 0f; val r = runCatching { withContext(Dispatchers.IO) { c.exporter.shareable(b, ExportKind.PDF_SEARCHABLE, fileBase(b.title)) } }; exportProgress = -1f
                            r.onSuccess { nav.navigate("pdf?path=${android.net.Uri.encode(it.path)}&name=${android.net.Uri.encode(fileBase(b.title))}") }.onFailure { Toast.makeText(ctx, tx("Dışa aktarma hatası: ${it.message}", "Export error: ${it.message}", "Error al exportar: ${it.message}"), Toast.LENGTH_LONG).show() }
                        } }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("İmzala ya da başka PDF'le birleştir", "Sign or merge with another PDF", "Firmar o unir con otro PDF")) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({ scope.launch { saveImages(ctx, c, c.repo.pageList(bookId), b.title) } }, Modifier.weight(1f)) { Text(tx("Görsel olarak kaydet", "Save as image", "Guardar como imagen")) }
                            FilledTonalButton({ scope.launch {
                                val t = c.repo.pageList(bookId).joinToString("\n\n") { it.effectiveText }.trim()
                                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(b.title, t))
                                Toast.makeText(ctx, if (t.isEmpty()) tx("Bu sayfada yazı bulunamadı.", "No text found on this page.", "No se encontró texto en esta página.") else tx("Metin kopyalandı", "Text copied", "Texto copiado"), Toast.LENGTH_SHORT).show()
                            } }, Modifier.weight(1f)) { Text(tx("Metni kopyala", "Copy text", "Copiar texto")) }
                        }
                    }
                    (if (b?.doc == true && done > 0) tx("Sayfa ekle (kamera)", "Add a page (camera)", "Añadir una página (cámara)") else if (b?.doc == true) tx("Sayfayı tara", "Scan the page", "Escanear la página") else tx("Seri tarama (kamera, otomatik çekim)", "Scan pages (camera, automatic)", "Escanear páginas (cámara, automático)")).let { t ->
                        if (b?.doc == true && done > 0) OutlinedButton({ nav.navigate("scan/$bookId") }, Modifier.fillMaxWidth()) { Text(t) } else Button({ nav.navigate("scan/$bookId") }, Modifier.fillMaxWidth()) { Text(t) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f)) { Text(tx("Fotoğraf ekle", "Add photos", "Añadir fotos")) }
                        FilledTonalButton({ filePicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf")) }, Modifier.weight(1f)) { Text(tx("Dosya / PDF ekle", "Add files / PDF", "Añadir archivos / PDF")) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (running) OutlinedButton({ c.stopOcr(bookId) }, Modifier.weight(1f)) { Text(tx("OCR'ı duraklat", "Pause reading", "Pausar la lectura")) }
                        else Button({
                            scope.launch { if (errors > 0) c.repo.requeueNotDone(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0 && done < total) { Text(if (done == 0) tx("OCR başlat", "Start reading", "Empezar a leer") else tx("OCR'a devam et", "Continue reading", "Seguir leyendo")) }
                        OutlinedButton({
                            scope.launch { c.repo.requeueAll(bookId); c.startOcr(bookId) }
                        }, Modifier.weight(1f), enabled = total > 0) { Text(tx("Tümünü yeniden OCR", "Read all again", "Leer todo de nuevo")) }
                    }
                    if (done > 0 && b != null && !b.doc) Button({ openEpub(b) }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(if (hasPapyrio) tx("Papyrio'da aç", "Open in Papyrio", "Abrir en Papyrio") else tx("EPUB'u aç ya da paylaş", "Open or share EPUB", "Abrir o compartir EPUB")) }
                    if (done > 0 && b?.doc != true) OutlinedButton({ nav.navigate("edit/$bookId") }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("Kitabı düzenle", "Edit the book", "Editar el libro")) }
                    if (done > 0 && b?.doc != true) OutlinedButton({ both.launch(null) }, Modifier.fillMaxWidth(), enabled = exportProgress < 0f) { Text(tx("EPUB + PDF oluştur", "Create EPUB + PDF", "Crear EPUB + PDF")) }
                    Text(tx("Önizleme için bir sayfaya dokunun · birden çok sayfa seçmek için uzun basın. OCR arka planda sürer; uygulama kapansa da kaldığı yerden devam eder.", "Tap a page to preview it, or hold it to select several pages. Reading continues in the background and picks up where it left off if the app closes.", "Toca una página para verla o mantenla pulsada para seleccionar varias. La lectura sigue en segundo plano y continúa donde se quedó si la app se cierra."),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            itemsIndexed(pages, key = { _, p -> p.id }) { i, p ->
                val on = chosen?.contains(p.id)
                Card(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = tx("Seç", "Select", "Seleccionar"), onLongClick = { toggle(p.id) }) { if (on != null) toggle(p.id) else nav.navigate("page/${p.id}") }.semantics { if (on != null) { selected = on; contentDescription = tx("Sayfa ${i + 1}", "Page ${i + 1}", "Página ${i + 1}") } },
                    border = if (on == true) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column {
                        val bmp by rememberBitmap(p.imagePath, 360)
                        Box(Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                            bmp?.let { Image(it.asImageBitmap(), if (on != null) null else tx("Sayfa ${i + 1}", "Page ${i + 1}", "Página ${i + 1}"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            if (on != null) Icon(if (on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.align(Alignment.TopEnd).padding(6.dp).background(MaterialTheme.colorScheme.surface, CircleShape), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                                Text(if (p.dupOf != null) tx("Tekrar — dışa aktarılmaz", "Duplicate — not exported", "Duplicada: no se exporta") else if (p.note != null) tx("Uyarı var — açıp bakın", "Warning — open to see", "Aviso: ábrela para verlo") else statusLabel(p.status), style = MaterialTheme.typography.labelSmall)
                            }
                            if (on == null) Box {
                                TextButton({ pageMenu = p }, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { Text("⋮") }
                                DropdownMenu(pageMenu?.id == p.id, { pageMenu = null }) {
                                    DropdownMenuItem({ Text(tx("Birden çok seç", "Select several", "Seleccionar varias")) }, { pageMenu = null; toggle(p.id) })
                                    DropdownMenuItem({ Text(tx("Sola döndür", "Rotate left", "Girar a la izquierda")) }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, -90) } })
                                    DropdownMenuItem({ Text(tx("Sağa döndür", "Rotate right", "Girar a la derecha")) }, { pageMenu = null; scope.launch { c.repo.rotatePage(p.id, 90) } })
                                    DropdownMenuItem({ Text(tx("Öne taşı", "Move earlier", "Mover hacia delante")) }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, -1) } }, enabled = i > 0)
                                    DropdownMenuItem({ Text(tx("Arkaya taşı", "Move later", "Mover hacia atrás")) }, { pageMenu = null; scope.launch { c.repo.movePage(p.id, 1) } }, enabled = i < pages.lastIndex)
                                    DropdownMenuItem({ Text(tx("Kenarları düzelt", "Adjust edges", "Ajustar bordes")) }, { pageMenu = null; nav.navigate("crop/${p.id}") })
                                    DropdownMenuItem({ Text(tx("Yeniden OCR", "Read again", "Leer de nuevo")) }, { pageMenu = null; scope.launch { c.repo.requeuePage(p.id); c.startOcr(bookId) } })
                                    if (p.basePath != null) DropdownMenuItem({ Text(tx("Çift sayfa değil, birleştir", "Not a spread, join", "No es una doble página, unir")) }, { pageMenu = null; scope.launch { c.repo.mergeSpread(p.id); c.startOcr(bookId) } })
                                    else DropdownMenuItem({ Text(tx("Çift sayfayı ayır", "Split into two pages", "Dividir en dos páginas")) }, { pageMenu = null; scope.launch { c.repo.forceSpread(p.id); c.startOcr(bookId) } })
                                    DropdownMenuItem({ Text(if (p.cleanOff) tx("Düzleştirmeyi aç", "Turn flattening on", "Activar el aplanado") else tx("Düzleştirmeyi kapat", "Turn flattening off", "Desactivar el aplanado")) }, { pageMenu = null; scope.launch { c.repo.setCleanOff(p.id, !p.cleanOff); c.startOcr(bookId) } })
                                    if (p.dupOf != null) DropdownMenuItem({ Text(tx("Tekrar değil, dahil et", "Not a duplicate, include", "No es un duplicado, incluir")) }, { pageMenu = null; scope.launch { c.repo.keepPage(p.id) } })
                                    DropdownMenuItem({ Text(tx("Kapak yap", "Use as cover", "Usar como portada")) }, { pageMenu = null; b?.let { bk -> scope.launch { c.repo.updateBook(bk.copy(coverPageId = p.id)) } } })
                                    DropdownMenuItem({ Text(tx("Sil", "Delete", "Eliminar")) }, { pageMenu = null; scope.launch { c.repo.deletePage(p.id) } })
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
        AlertDialog({ editMeta = false }, title = { Text(tx("Künye", "Book details", "Detalles del libro")) }, text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(t, { t = it }, label = { Text(tx("Kitap adı", "Title", "Título")) }, singleLine = true)
                OutlinedTextField(a, { a = it }, label = { Text(tx("Yazar", "Author", "Autor")) }, singleLine = true)
                OutlinedTextField(pu, { pu = it }, label = { Text(tx("Yayınevi", "Publisher", "Editorial")) }, singleLine = true)
                OutlinedTextField(y, { y = it }, label = { Text(tx("Basım yılı", "Year", "Año")) }, singleLine = true)
                OutlinedTextField(isb, { isb = it }, label = { Text("ISBN") }, singleLine = true)
                LangPicker(lang) { lang = it }
                FilledTonalButton({
                    val n = tr.kitapocr.core.Isbn.normalize(isb)
                    if (n == null) Toast.makeText(ctx, tx("Geçerli bir ISBN yazın.", "Enter a valid ISBN.", "Escribe un ISBN válido."), Toast.LENGTH_SHORT).show()
                    else scope.launch {
                        val i = tr.kitapocr.ocr.Lookup.fetch(n)
                        if (i == null) Toast.makeText(ctx, tx("Kitap bulunamadı ya da internet yok.", "Book not found, or no internet connection.", "No se encontró el libro o no hay conexión a internet."), Toast.LENGTH_LONG).show()
                        else { isb = n; if (t.isBlank()) t = i.title; if (a.isBlank()) a = i.author; if (pu.isBlank()) pu = i.publisher; if (y.isBlank()) y = i.year }
                    }
                }, Modifier.fillMaxWidth()) { Text(tx("ISBN'den boş alanları doldur (internet)", "Fill empty fields from ISBN (internet)", "Rellenar los campos vacíos con el ISBN (internet)")) }
            }
        }, confirmButton = { TextButton({ scope.launch { c.repo.updateBook((c.repo.getBook(bookId) ?: b).copy(title = t.ifBlank { b.title }, author = a, publisher = pu, year = y, langAuto = lang == null, language = lang ?: b.language, isbn = tr.kitapocr.core.Isbn.normalize(isb) ?: isb.trim())) }; editMeta = false }) { Text(tx("Kaydet", "Save", "Guardar")) } },
            dismissButton = { TextButton({ editMeta = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
    }
    if (confirmPages && chosen != null) { val n = chosen.size
        AlertDialog({ confirmPages = false }, title = { Text(if (n == 1) tx("Sayfa silinsin mi?", "Delete this page?", "¿Eliminar esta página?") else tx("$n sayfa silinsin mi?", "Delete $n pages?", "¿Eliminar $n páginas?")) },
            text = { Text(tx("Seçilen sayfaların fotoğrafları ve okunan metni silinir, kitap kalır. Bu işlem geri alınamaz.", "The photos and text of the selected pages will be deleted; the book stays. This cannot be undone.", "Se eliminarán las fotos y el texto de las páginas seleccionadas; el libro se conserva. Esto no se puede deshacer.")) },
            confirmButton = { TextButton({ confirmPages = false; picked = null; scope.launch { busy = tx("Siliniyor…", "Deleting…", "Eliminando…"); c.repo.deletePages(chosen); busy = null } }) { Text(tx("Sil", "Delete", "Eliminar")) } },
            dismissButton = { TextButton({ confirmPages = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
    }
    if (confirmDelete && b != null) AlertDialog({ confirmDelete = false }, title = { Text(tx("Kitap silinsin mi?", "Delete this book?", "¿Eliminar este libro?")) },
        text = { Text(tx("\"${b.title}\" ve cihazdaki tüm sayfa dosyaları kalıcı olarak silinir. Bu işlem geri alınamaz.", "\"${b.title}\" and all of its pages on this device will be permanently deleted. This cannot be undone.", "“${b.title}” y todas sus páginas se eliminarán de este dispositivo para siempre. Esto no se puede deshacer.")) },
        confirmButton = { TextButton({ confirmDelete = false; c.stopOcr(bookId); scope.launch { c.repo.deleteBook(b); nav.popBackStack() } }) { Text(tx("Sil", "Delete", "Eliminar")) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
}
