package tr.kitapocr.ui

import tr.kitapocr.phoneBookLanguage
import tr.kitapocr.tx
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import tr.kitapocr.AppContainer
import tr.kitapocr.data.BookEntity
import tr.kitapocr.data.BookStats

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(c: AppContainer, nav: NavController) {
    val books by c.repo.books.collectAsState(emptyList())
    val stats by c.repo.stats.collectAsState(emptyList())
    val recent by c.repo.recent(8).collectAsState(emptyList())
    val statMap = stats.associateBy { it.bookId }
    val scope = rememberCoroutineScope()
    var newBook by remember { mutableStateOf(false) }
    var importUris by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris = it }

    Scaffold(
        topBar = { TopAppBar(title = { Text(tx("Kitaplarım", "My books", "Mis libros")) }, actions = {
            IconButton({ nav.navigate("settings") }) { Icon(Icons.Default.Settings, tx("OCR ve uygulama ayarları", "Reading and app settings", "Ajustes de lectura y de la app")) } }) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { newBook = true }, icon = { Icon(Icons.Default.Add, null) }, text = { Text(tx("Yeni kitap oluştur", "Create a new book", "Crear un libro nuevo")) }) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button({ newBook = true }, Modifier.weight(1f).height(56.dp)) { Icon(Icons.Default.MenuBook, null); Spacer(Modifier.width(8.dp)); Text(tx("Yeni kitap", "New book", "Libro nuevo")) }
                    FilledTonalButton({ picker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf")) }, Modifier.weight(1f).height(56.dp)) {
                        Icon(Icons.Default.FileUpload, null); Spacer(Modifier.width(8.dp)); Text(tx("Dosya aktar", "Import files", "Importar archivos")) }
                }
                FilledTonalButton({ scope.launch { nav.navigate("scan/" + c.repo.createBook(tx("Belge", "Document", "Documento") + " " + formatDate(System.currentTimeMillis()), "", "", "", phoneBookLanguage, doc = true)) } }, Modifier.fillMaxWidth().padding(top = 10.dp).height(56.dp)) {
                    Icon(Icons.Default.DocumentScanner, null); Spacer(Modifier.width(8.dp)); Text(tx("Tek sayfa tara", "Scan a single page", "Escanear una sola página")) }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.OutlinedButton({ nav.navigate("pdf") }, Modifier.weight(1f).height(56.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Icon(Icons.Default.PictureAsPdf, null); Spacer(Modifier.width(8.dp)); Text(tx("PDF araçları", "PDF tools", "Herramientas PDF"), maxLines = 1) }
                    androidx.compose.material3.OutlinedButton({ nav.navigate("epub") }, Modifier.weight(1f).height(56.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Icon(Icons.Default.EditNote, null); Spacer(Modifier.width(8.dp)); Text(tx("EPUB düzenle", "Edit an EPUB", "Editar un EPUB"), maxLines = 1) }
                }
            }
            busy?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) ; LinearProgressIndicator(Modifier.fillMaxWidth()) } }
            if (books.isEmpty()) item {
                Text(tx("Henüz kitap yok. \"Yeni kitap oluştur\" ile başlayın, ardından fotoğraf, PNG/WEBP veya PDF ekleyin.", "No books yet. Start with \"Create a new book\", then add photos, PNG/WEBP or PDF files.", "Todavía no hay libros. Empieza con “Crear un libro nuevo” y añade fotos, archivos PNG/WEBP o PDF."),
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 24.dp))
            }
            items(books, key = { it.id }) { b -> BookCard(c, b, statMap[b.id]) { nav.navigate("book/${b.id}") } }
            if (recent.isNotEmpty()) {
                item { Text(tx("Son işlemler", "Recent", "Recientes"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                items(recent, key = { "r${it.id}" }) { p ->
                    val title = books.firstOrNull { it.id == p.bookId }?.title ?: tx("Kitap", "Book", "Libro")
                    Card(Modifier.fillMaxWidth().clickable { nav.navigate("page/${p.id}") }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            val bmp by rememberBitmap(p.imagePath, 160)
                            bmp?.let { Image(it.asImageBitmap(), null, Modifier.size(48.dp, 64.dp), contentScale = ContentScale.Crop) }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(tx("$title · Sayfa ${p.position + 1}", "$title · Page ${p.position + 1}", "$title · Página ${p.position + 1}"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${statusLabel(p.status)} · ${engineLabel(p.engine)} · ${formatDate(p.updatedAt)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (newBook) NewBookDialog({ newBook = false }) { t, a, p, y, isbn, lang, scan ->
        scope.launch {
            val id = c.repo.createBook(t, a, p, y, lang ?: phoneBookLanguage, isbn, langAuto = lang == null)
            newBook = false; nav.navigate(if (scan) "scan/$id" else "book/$id")
        }
    }
    if (importUris.isNotEmpty()) {
        // Hedef kitabı seç (ya da yeni oluştur)
        AlertDialog(onDismissRequest = { importUris = emptyList() }, title = { Text(tx("Hangi kitaba eklensin?", "Add to which book?", "¿A qué libro añadirla?")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                books.forEach { b -> TextButton({
                    val uris = importUris; importUris = emptyList()
                    scope.launch { busy = tx("Aktarılıyor…", "Importing…", "Importando…"); c.importUris(b.id, uris) { busy = it }; busy = null; nav.navigate("book/${b.id}") }
                }) { Text(b.title) } }
                TextButton({
                    val uris = importUris; importUris = emptyList()
                    scope.launch { busy = tx("Aktarılıyor…", "Importing…", "Importando…"); val id = c.repo.createBook(tx("Yeni kitap", "New book", "Libro nuevo"), "", "", "", phoneBookLanguage); c.importUris(id, uris) { busy = it }; busy = null; nav.navigate("book/$id") }
                }) { Text(tx("+ Yeni kitap oluştur", "+ Create a new book", "+ Crear un libro nuevo")) }
            }
        }, confirmButton = {}, dismissButton = { TextButton({ importUris = emptyList() }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
    }
}

fun statusLabel(s: String) = when (s) { "DONE" -> tx("OCR tamam", "Read", "Leídos"); "RUNNING" -> tx("İşleniyor", "Reading", "Leyendo"); "ERROR" -> tx("Hata", "Error", "Error"); else -> tx("Bekliyor", "Waiting", "En espera") }

@Composable
fun BookCard(c: AppContainer, b: BookEntity, st: BookStats?, onClick: () -> Unit) {
    var coverPath by remember(b.id, b.coverPageId, st?.total) { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(b.id, b.coverPageId, st?.total) {
        val pages = c.repo.pageLites(b.id)
        coverPath = (pages.firstOrNull { it.id == b.coverPageId } ?: pages.firstOrNull())?.imagePath
    }
    val bmp by rememberBitmap(coverPath, 300)
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(12.dp)) {
            Box(Modifier.size(84.dp, 112.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(6.dp))) {
                bmp?.let { Image(it.asImageBitmap(), tx("Kapak", "Cover", "Portada"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (b.author.isNotBlank()) Text(b.author, style = MaterialTheme.typography.bodyMedium)
                val sub = listOf(b.publisher, b.year, b.isbn.takeIf { it.isNotBlank() }?.let { "ISBN $it" }, b.language.uppercase()).filter { !it.isNullOrBlank() }.joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                val total = st?.total ?: 0; val done = st?.done ?: 0
                Text(tx("$total sayfa · OCR %${if (total == 0) 0 else done * 100 / total}", "$total ${if (total == 1) "page" else "pages"} · ${if (total == 0) 0 else done * 100 / total}% read", "$total ${if (total == 1) "página" else "páginas"} · ${if (total == 0) 0 else done * 100 / total} % leído"), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, Modifier.fillMaxWidth().padding(top = 4.dp))
                Text(tx("Son işlem: ${formatDate(maxOf(b.updatedAt, st?.lastAt ?: 0))}", "Last change: ${formatDate(maxOf(b.updatedAt, st?.lastAt ?: 0))}", "Último cambio: ${formatDate(maxOf(b.updatedAt, st?.lastAt ?: 0))}"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
fun NewBookDialog(onDismiss: () -> Unit, onCreate: (String, String, String, String, String, String?, Boolean) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var t by remember { mutableStateOf("") }; var a by remember { mutableStateOf("") }
    var p by remember { mutableStateOf("") }; var y by remember { mutableStateOf("") }
    var isbn by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tx("Yeni kitap", "New book", "Libro nuevo")) }, text = {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tx("Barkodu kamerayla okutmak için \"Oluştur ve tara\"ya basın: tarama ekranı barkodu otomatik okur ve kitap bilgisini internetten getirir.", "To use the barcode, tap \"Create and scan\": the scan screen reads it and looks up the book details online.", "Para usar el código de barras, toca “Crear y escanear”: la pantalla de escaneo lo lee y busca en internet los datos del libro."), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(isbn, { isbn = it }, label = { Text(tx("ISBN (isteğe bağlı)", "ISBN (optional)", "ISBN (opcional)")) }, singleLine = true)
            FilledTonalButton({
                val n = tr.kitapocr.core.Isbn.normalize(isbn)
                if (n == null) android.widget.Toast.makeText(ctx, tx("Geçerli bir ISBN yazın.", "Enter a valid ISBN.", "Escribe un ISBN válido."), android.widget.Toast.LENGTH_SHORT).show()
                else scope.launch {
                    looking = true
                    val i = tr.kitapocr.ocr.Lookup.fetch(n); looking = false
                    if (i == null) android.widget.Toast.makeText(ctx, tx("Kitap bulunamadı ya da internet yok.", "Book not found, or no internet connection.", "No se encontró el libro o no hay conexión a internet."), android.widget.Toast.LENGTH_LONG).show()
                    else { isbn = n; if (t.isBlank()) t = i.title; if (a.isBlank()) a = i.author; if (p.isBlank()) p = i.publisher; if (y.isBlank()) y = i.year }
                }
            }, Modifier.fillMaxWidth(), enabled = !looking) { Text(if (looking) tx("Aranıyor…", "Searching…", "Buscando…") else tx("ISBN'den bilgileri getir (internet)", "Get details from ISBN (internet)", "Obtener datos con el ISBN (internet)")) }
            OutlinedTextField(t, { t = it }, label = { Text(tx("Kitap adı", "Title", "Título")) }, singleLine = true)
            OutlinedTextField(a, { a = it }, label = { Text(tx("Yazar", "Author", "Autor")) }, singleLine = true)
            OutlinedTextField(p, { p = it }, label = { Text(tx("Yayınevi", "Publisher", "Editorial")) }, singleLine = true)
            OutlinedTextField(y, { y = it }, label = { Text(tx("Basım yılı", "Year", "Año")) }, singleLine = true)
            LangPicker(lang) { lang = it }
        }
    }, confirmButton = {
        Row {
            TextButton({ onCreate(t, a, p, y, tr.kitapocr.core.Isbn.normalize(isbn) ?: isbn.trim(), lang, false) }) { Text(tx("Yalnız oluştur", "Create only", "Solo crear")) }
            TextButton({ onCreate(t, a, p, y, tr.kitapocr.core.Isbn.normalize(isbn) ?: isbn.trim(), lang, true) }) { Text(tx("Oluştur ve tara", "Create and scan", "Crear y escanear")) }
        }
    }, dismissButton = { TextButton(onDismiss) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
}
