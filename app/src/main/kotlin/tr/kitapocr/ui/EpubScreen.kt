package tr.kitapocr.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.EpubBook
import tr.kitapocr.core.EpubChapter
import tr.kitapocr.core.EpubInfo
import tr.kitapocr.core.EpubKind
import tr.kitapocr.core.EpubLine
import tr.kitapocr.export.EpubTools
import tr.kitapocr.tx
import java.io.File

/** Dışarıdan gelen bir EPUB'u açıp düzenleme. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubScreen(c: AppContainer, nav: NavController) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val t = c.epub; val list = rememberLazyListState(); val lock = remember { Mutex() }
    var session by remember { mutableStateOf<EpubTools.Session?>(null) }; var book by remember { mutableStateOf<EpubBook?>(null) }; var undo by remember { mutableStateOf<List<EpubBook>>(emptyList()) }
    var pending by remember { mutableStateOf(t.pending()) }; var busy by remember { mutableStateOf<String?>(null) }; var info by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }; var outline by remember { mutableStateOf(false) }; var meta by remember { mutableStateOf(false) }; var reset by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf(false) }; var out by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<EpubLine?>(null) }; var searching by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }; var with by remember { mutableStateOf("") }; var case by remember { mutableStateOf(false) }; var whole by remember { mutableStateOf(false) }; var hit by remember { mutableIntStateOf(0) }

    fun start(f: () -> EpubTools.Session) = scope.launch { busy = tx("Kitap açılıyor…", "Opening the book…", "Abriendo el libro…"); info = null
        runCatching { withContext(Dispatchers.IO) { f().also { it.book.chapters } } }.onSuccess { s -> session?.close(); session = s; book = s.book; undo = emptyList() }.onFailure { info = it.message ?: "$it" }; busy = null; pending = t.pending() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) start { t.open(u) } }
    DisposableEffect(Unit) { onDispose { session?.close() } }
    fun save(b: EpubBook) { c.appScope.launch(Dispatchers.IO) { lock.withLock { if (b === book) runCatching { t.save(b) }.onFailure { info = tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}", "No se pudo guardar: ${it.message}") } } } }
    fun apply(n: EpubBook) { val o = book ?: return; if (n === o || n.state == o.state) return; undo = (undo + o).takeLast(60); book = n; save(n) }
    /** Yoğun işlem arka planda; bu sırada başka değişiklik yapılmadıysa uygulanır. */
    fun work(f: (EpubBook) -> EpubBook) { val o = book ?: return; scope.launch { val r = runCatching { withContext(Dispatchers.Default) { f(o) } }; if (book === o) r.onSuccess(::apply).onFailure { info = tx("Yapılamadı: ${it.message}", "That did not work: ${it.message}", "No se pudo hacer: ${it.message}") } } }

    val b = book; val lang = remember(session) { session?.book?.info?.language.orEmpty().ifEmpty { "tr" } }
    val rows by produceState(emptyList<EpubLine>(), b) { value = if (b == null) emptyList() else withContext(Dispatchers.Default) { b.lines() } }
    val hits by produceState(emptyList<String>(), b, find, case, whole, searching) { value = if (b == null || !searching || find.isBlank()) emptyList() else withContext(Dispatchers.Default) { b.find(find, lang, case, whole) } }
    val at = hit.coerceIn(0, maxOf(0, hits.lastIndex)); val current = hits.getOrNull(at); val nth = (0 until at).count { hits[it] == current }
    LaunchedEffect(current, nth, rows) { val i = if (current == null) -1 else rows.indexOfFirst { it.key == current }; if (i < 0) return@LaunchedEffect; list.scrollToItem(i, -120)
        val x = rows[i].text; val s = b?.spans(x, find, lang, case, whole)?.getOrNull(nth) ?: return@LaunchedEffect; val h = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.size ?: 0; list.scrollToItem(i, (h * s.toFloat() / maxOf(1, x.length)).toInt() - 160) }
    LaunchedEffect(find, case, whole) { hit = 0 }
    BackHandler(searching) { searching = false }

    var file by remember { mutableStateOf<File?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/epub+zip")) { u -> val f = file; if (u != null && f != null) scope.launch { val r = runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(u, "wt")!!.use { o -> f.inputStream().use { it.copyTo(o) } } } }
        Toast.makeText(ctx, r.fold({ tx("Kaydedildi", "Saved", "Guardado") }, { tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}", "No se pudo guardar: ${it.message}") }), Toast.LENGTH_LONG).show() } }
    fun export(name: String, share: Boolean) { val x = book ?: return; scope.launch { busy = tx("EPUB hazırlanıyor…", "Preparing the EPUB…", "Preparando el EPUB…"); val r = runCatching { withContext(Dispatchers.IO) { t.export(x, name) } }; busy = null
        r.onFailure { info = tx("EPUB oluşturulamadı: ${it.message}", "Could not create the EPUB: ${it.message}", "No se pudo crear el EPUB: ${it.message}") }.onSuccess { f -> file = f; if (share) shareFile(ctx, f, "application/epub+zip", name) else saver.launch(f.name) } } }

    Box(Modifier.fillMaxSize()) {
        Scaffold(topBar = { Column {
            TopAppBar(title = { Text(session?.takeIf { b != null }?.let { b!!.info.title.ifBlank { it.name } } ?: tx("EPUB düzenle", "Edit an EPUB", "Editar un EPUB"), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } },
                actions = { if (b != null) {
                    IconButton({ val u = undo.last(); undo = undo.dropLast(1); book = u; save(u) }, enabled = undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, tx("Geri al", "Undo", "Deshacer")) }
                    IconButton({ searching = !searching }) { Icon(Icons.Default.Search, tx("Bul ve değiştir", "Find and replace", "Buscar y reemplazar")) }
                    IconButton({ outline = true }) { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, tx("Bölümler", "Chapters", "Capítulos")) }
                    Box { IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tx("Diğer", "More", "Más")) }; DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(tx("Künye ve kapak", "Book details and cover", "Datos y cubierta")) }, { menu = false; meta = true })
                        DropdownMenuItem({ Text(tx("Başka EPUB aç", "Open another EPUB", "Abrir otro EPUB")) }, { menu = false; if (b.state.empty) picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) else drop = true })
                        DropdownMenuItem({ Text(tx("Özgün hâline dön", "Go back to the original", "Volver al original")) }, { menu = false; reset = true }, enabled = !b.state.empty) } }
                } })
            if (searching && b != null) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(find, { find = it }, Modifier.weight(1f), singleLine = true, label = { Text(tx("Bul", "Find", "Buscar")) })
                    IconButton({ hit = if (at > 0) at - 1 else hits.lastIndex }, enabled = hits.size > 1) { Icon(Icons.Default.KeyboardArrowUp, tx("Önceki", "Previous", "Anterior")) }
                    IconButton({ hit = if (at < hits.lastIndex) at + 1 else 0 }, enabled = hits.size > 1) { Icon(Icons.Default.KeyboardArrowDown, tx("Sonraki", "Next", "Siguiente")) }
                }
                OutlinedTextField(with, { with = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tx("Yerine yaz", "Replace with", "Reemplazar por")) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(whole, { whole = !whole }, label = { Text(tx("Tam sözcük", "Whole word", "Palabra completa")) }); FilterChip(case, { case = !case }, label = { Text(tx("Büyük/küçük harf", "Match case", "Mayúsculas")) })
                    Button({ val (x, y) = find to with; work { o -> val r = o.replaceAll(x, y, lang, case, whole); info = tx("${r.count} yer değiştirildi", "${r.count} replaced", "Reemplazos: ${r.count}"); r.book } }, enabled = hits.isNotEmpty() && find != with) { Text(tx("Tümünü değiştir", "Replace all", "Reemplazar todo")) }
                }
                if (find.isNotBlank()) Text(if (hits.isEmpty()) tx("Bulunamadı", "Not found", "Sin resultados") else "${at + 1} / ${hits.size}", style = MaterialTheme.typography.bodySmall)
            }
            busy?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            info?.let { i -> Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Text(i, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium); IconButton({ info = null }) { Icon(Icons.Default.Close, tx("Kapat", "Close", "Cerrar"), tint = MaterialTheme.colorScheme.onPrimaryContainer) } } }
        } }, bottomBar = { if (b != null && !searching) Surface(color = MaterialTheme.colorScheme.surfaceVariant) { Button({ out = true }, Modifier.navigationBarsPadding().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = busy == null) { Text(tx("EPUB'u al", "Get the EPUB", "Obtener el EPUB")) } } }) { pad ->
            if (b == null) { if (busy == null) Column(Modifier.padding(pad).fillMaxSize().padding(28.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                pending?.let { p -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(tx("Yarım kalan düzenleme", "Unfinished edit", "Edición sin terminar"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary); Text(p, style = MaterialTheme.typography.titleMedium); Button({ start { t.resume() } }) { Text(tx("Devam et", "Continue", "Continuar")) } } } }
                Text(tx("Elinizdeki bir EPUB kitabı açın: metni, başlıkları, bölümleri, içindekileri, künyeyi ve kapağı değiştirebilirsiniz.", "Open an EPUB book you have: you can change its text, headings, chapters, contents, details and cover.", "Abre un libro EPUB que tengas: puedes cambiar el texto, los títulos, los capítulos, el índice, los datos y la cubierta."), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                Button({ if (pending == null) picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) else drop = true }) { Text(tx("EPUB seç", "Choose an EPUB", "Elegir un EPUB")) }
                Text(tx("Özgün dosya değişmez; yeni bir EPUB alırsınız. Kopya korumalı kitaplar açılmaz.", "The original file does not change; you get a new EPUB. Copy-protected books cannot be opened.", "El archivo original no cambia; obtienes un EPUB nuevo. Los libros protegidos contra copia no se abren."), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
            }; return@Scaffold }
            LazyColumn(Modifier.padding(pad).fillMaxSize().imePadding(), list, contentPadding = PaddingValues(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                itemsIndexed(rows, key = { _, r -> r.key }) { i, r -> Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    val mark = MaterialTheme.colorScheme.primary; val onMark = MaterialTheme.colorScheme.onPrimary; val soft = MaterialTheme.colorScheme.primaryContainer
                    if (r.block < 0) { if (i > 0) HorizontalDivider(Modifier.padding(top = 20.dp)); Text(r.text, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge, color = mark) }
                    else if (r.kind == EpubKind.IMAGE) Text(tx("Resim", "Picture", "Imagen"), Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                    else { val k = r.kind; val big = k == EpubKind.TITLE || k == EpubKind.HEADING
                        val shown = remember(r, find, case, whole, searching, if (r.key == current) nth else -1) { buildAnnotatedString { append(r.text); if (searching && find.isNotBlank()) b.spans(r.text, find, lang, case, whole).forEachIndexed { n, s -> addStyle(if (r.key == current && n == nth) SpanStyle(background = mark, color = onMark) else SpanStyle(background = soft), s, s + find.length) } } }
                        Row(Modifier.fillMaxWidth().clickable { open = r }.padding(start = 20.dp, end = 20.dp, top = if (k == EpubKind.TITLE) 18.dp else if (big) 12.dp else 6.dp, bottom = if (k == EpubKind.TITLE) 12.dp else 6.dp)) { if (k == EpubKind.ITEM) Text("•  ", fontFamily = FontFamily.Serif)
                            Text(shown, Modifier.weight(1f), fontFamily = FontFamily.Serif, textAlign = if (big) TextAlign.Center else TextAlign.Start, fontWeight = if (big) FontWeight.Bold else null, style = if (k == EpubKind.TITLE) MaterialTheme.typography.headlineSmall else if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge) } }
                } }
            }
        }
        open?.let { r -> if (b != null) EpubBlockDialog(b, r, { open = null }) { f -> open = null; work(f) } }
        if (outline && b != null) EpubOutline(b, { outline = false }, { ch -> outline = false; val i = rows.indexOfFirst { it.key == b.lineOf(ch) }; if (i >= 0) scope.launch { list.scrollToItem(i) } }, ::work)
        if (meta && b != null) EpubMeta(c, b, { meta = false }) { f -> meta = false; work(f) }
    }
    if (out && b != null) { var n by remember { mutableStateOf(session?.name.orEmpty()) }; val clean = n.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(80).ifEmpty { "EPUB" }
        AlertDialog({ out = false }, title = { Text(tx("EPUB'u al", "Get the EPUB", "Obtener el EPUB")) }, text = { OutlinedTextField(n, { n = it }, singleLine = true, label = { Text(tx("Dosya adı", "File name", "Nombre del archivo")) }) },
            confirmButton = { TextButton({ out = false; export(clean, true) }) { Text(tx("Paylaş ya da aç", "Share or open", "Compartir o abrir")) } }, dismissButton = { TextButton({ out = false; export(clean, false) }) { Text(tx("Telefona kaydet", "Save to phone", "Guardar en el teléfono")) } }) }
    if (reset && b != null) AlertDialog({ reset = false }, title = { Text(tx("Özgün hâline dönülsün mü?", "Go back to the original?", "¿Volver al original?")) }, text = { Text(tx("Bu kitapta yaptığınız bütün değişiklikler kalkar. Ekrandan çıkmadan Geri al ile getirebilirsiniz.", "All the changes you made to this book are removed. You can bring them back with Undo until you leave.", "Se quitan todos los cambios hechos en este libro. Puedes recuperarlos con Deshacer hasta que salgas.")) },
        confirmButton = { TextButton({ reset = false; apply(b.fresh()) }) { Text(tx("Değişiklikleri sil", "Discard changes", "Descartar cambios")) } }, dismissButton = { TextButton({ reset = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
    if (drop) AlertDialog({ drop = false }, title = { Text(tx("Başka kitap açılsın mı?", "Open another book?", "¿Abrir otro libro?")) }, text = { Text(tx("Yarım kalan düzenleme silinir. Bitirdiyseniz önce “EPUB'u al” ile kaydedin.", "The unfinished edit is removed. If you are done with it, save it first with “Get the EPUB”.", "Se eliminará la edición sin terminar. Si ya está lista, guárdala antes con “Obtener el EPUB”.")) },
        confirmButton = { TextButton({ drop = false; picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) }) { Text(tx("Kitap seç", "Choose a book", "Elegir un libro")) } }, dismissButton = { TextButton({ drop = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
}

@Composable
private fun EpubBlockDialog(book: EpubBook, r: EpubLine, onClose: () -> Unit, onDone: ((EpubBook) -> EpubBook) -> Unit) {
    val x = remember { book.blocks(r.path).getOrNull(r.block) } ?: return; var text by remember { mutableStateOf(x.text) }; var kind by remember { mutableStateOf(x.kind) }; var ask by remember { mutableStateOf(false) }
    val done = { val (n, k) = text to kind; onDone { b -> val a = if (k != x.kind) b.setKind(r.path, r.block, k) else b; if (n == x.text) a else a.setText(r.path, r.block, n) } }
    if (ask) AlertDialog({ ask = false }, title = { Text(tx("Değişiklik kaydedilsin mi?", "Save your change?", "¿Guardar el cambio?")) }, confirmButton = { TextButton({ ask = false; done() }) { Text(tx("Kaydet", "Save", "Guardar")) } }, dismissButton = { TextButton({ ask = false; onClose() }) { Text(tx("Kaydetme", "Don't save", "No guardar")) } })
    Full(when (x.kind) { EpubKind.TITLE -> tx("Bölüm başlığı", "Chapter title", "Título de capítulo"); EpubKind.HEADING -> tx("Ara başlık", "Heading", "Subtítulo"); EpubKind.ITEM -> tx("Liste maddesi", "List item", "Elemento de lista"); else -> tx("Paragraf", "Paragraph", "Párrafo") },
        { if (text != x.text || kind != x.kind) ask = true else onClose() }, { TextButton({ done() }) { Text(tx("Kaydet", "Save", "Guardar")) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (x.canChange) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((k, n) in listOf(EpubKind.TITLE to tx("Bölüm başlığı", "Chapter title", "Título de capítulo"), EpubKind.HEADING to tx("Ara başlık", "Heading", "Subtítulo"), EpubKind.TEXT to tx("Paragraf", "Paragraph", "Párrafo"))) FilterChip(kind == k, { kind = k }, label = { Text(n) }) }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, lineHeight = 26.sp))
            Text(if (kind == EpubKind.TITLE) tx("Bölüm başlıkları içindekilere girer.", "Chapter titles are listed in the contents.", "Los títulos de capítulo aparecen en el índice.") else if (x.splits) tx("Satır başı yapınca paragraf ikiye bölünür. Değiştirmediğiniz sözcüklerin italik, kalın ve bağlantıları kalır.", "A line break splits the paragraph in two. Words you leave alone keep their italics, bold and links.", "Un salto de línea divide el párrafo en dos. Las palabras que no toques conservan cursivas, negritas y enlaces.") else tx("Değiştirmediğiniz sözcüklerin italik, kalın ve bağlantıları kalır.", "Words you leave alone keep their italics, bold and links.", "Las palabras que no toques conservan cursivas, negritas y enlaces."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (book.canMergeUp(r.path, r.block)) OutlinedButton({ val n = text; onDone { b -> (if (n == x.text) b else b.setText(r.path, r.block, n)).mergeUp(r.path, r.block) } }) { Text(tx("Öncekiyle birleştir", "Join with previous", "Unir con el anterior")) }
                OutlinedButton({ onDone { it.delete(r.path, r.block) } }) { Text(tx("Sil", "Delete", "Eliminar"), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun EpubOutline(book: EpubBook, onClose: () -> Unit, onOpen: (EpubChapter) -> Unit, work: ((EpubBook) -> EpubBook) -> Unit) {
    var menu by remember { mutableStateOf<Int?>(null) }; var name by remember { mutableStateOf<EpubChapter?>(null) }; var del by remember { mutableStateOf<EpubChapter?>(null) }
    Full(tx("Bölümler", "Chapters", "Capítulos"), onClose) { LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) { items(book.chapters, key = { it.index }) { s ->
        Row(Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(start = 20.dp + 18.dp * (s.level - 1).coerceIn(0, 4), end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.title.ifBlank { tx("Adsız bölüm", "Untitled chapter", "Capítulo sin título") }, Modifier.weight(1f).padding(vertical = 10.dp), style = if (s.level > 1) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
            Box { IconButton({ menu = s.index }) { Icon(Icons.Default.MoreVert, tx("Bölüm işlemleri", "Chapter actions", "Acciones del capítulo")) }; DropdownMenu(menu == s.index, { menu = null }) {
                DropdownMenuItem({ Text(tx("Yeniden adlandır", "Rename", "Cambiar el nombre")) }, { menu = null; name = s })
                if (book.canMove(s.index, -1)) DropdownMenuItem({ Text(tx("Yukarı taşı", "Move up", "Subir")) }, { menu = null; work { it.move(s.index, -1) } })
                if (book.canMove(s.index, 1)) DropdownMenuItem({ Text(tx("Aşağı taşı", "Move down", "Bajar")) }, { menu = null; work { it.move(s.index, 1) } })
                if (book.canDelete(s.index)) DropdownMenuItem({ Text(tx("Bölümü sil", "Delete chapter", "Eliminar capítulo"), color = MaterialTheme.colorScheme.error) }, { menu = null; del = s }) } }
        } } } }
    name?.let { s -> var x by remember(s.index) { mutableStateOf(s.title) }; AlertDialog({ name = null }, title = { Text(tx("Bölümün adı", "Chapter name", "Nombre del capítulo")) }, text = { OutlinedTextField(x, { x = it }, singleLine = true) }, confirmButton = { TextButton({ name = null; val v = x; work { it.rename(s.index, v) } }, enabled = x.isNotBlank()) { Text(tx("Kaydet", "Save", "Guardar")) } }, dismissButton = { TextButton({ name = null }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } }) }
    del?.let { s -> AlertDialog({ del = null }, title = { Text(tx("Bölüm silinsin mi?", "Delete this chapter?", "¿Eliminar este capítulo?")) }, text = { Text(tx("“${s.title}” ve alt bölümleri bütün metniyle kitaptan çıkar. Geri al ile getirebilirsiniz.", "“${s.title}” and its sections leave the book with all their text. You can bring it back with Undo.", "“${s.title}” y sus secciones se quitan del libro con todo su texto. Puedes recuperarlo con Deshacer.")) }, confirmButton = { TextButton({ del = null; work { it.deleteChapter(s.index) } }) { Text(tx("Sil", "Delete", "Eliminar")) } }, dismissButton = { TextButton({ del = null }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } }) }
}

@Composable
private fun EpubMeta(c: AppContainer, book: EpubBook, onClose: () -> Unit, onDone: ((EpubBook) -> EpubBook) -> Unit) {
    val scope = rememberCoroutineScope(); val o = remember { book.info }; var title by remember { mutableStateOf(o.title) }; var who by remember { mutableStateOf(o.authors) }; var pub by remember { mutableStateOf(o.publisher) }; var date by remember { mutableStateOf(o.date) }; var cover by remember { mutableStateOf(book.newCover) }; var bad by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) scope.launch { runCatching { withContext(Dispatchers.IO) { c.epub.addCover(u, book.coverFormat) } }.onSuccess { cover = it; bad = false }.onFailure { bad = true } } }
    val bmp by produceState<android.graphics.Bitmap?>(null, cover) { value = withContext(Dispatchers.IO) { runCatching { val n = cover; if (n != null) smallBitmap(c.epub.coverFile(n).readBytes()) else book.coverBytes()?.let(::smallBitmap) }.getOrNull() } }
    Full(tx("Künye ve kapak", "Book details and cover", "Datos y cubierta"), onClose, { TextButton({ val n = EpubInfo(title, who, pub, date, o.language); val k = cover; onDone { b -> b.setInfo(n).let { if (k != null && k != book.newCover) it.setCover(k) else it } } }) { Text(tx("Kaydet", "Save", "Guardar")) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(110.dp, 156.dp).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { bmp?.let { Image(it.asImageBitmap(), tx("Kapak", "Cover", "Cubierta"), Modifier.fillMaxSize()) } ?: Text(tx("Kapak yok", "No cover", "Sin cubierta"), style = MaterialTheme.typography.bodySmall) }
                Column { OutlinedButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(tx("Kapağı değiştir", "Change the cover", "Cambiar la cubierta")) }; if (bad) Text(tx("Bu resim açılamadı.", "This picture could not be opened.", "No se pudo abrir esta imagen."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(tx("Kitap adı", "Title", "Título")) }); OutlinedTextField(who, { who = it }, Modifier.fillMaxWidth(), label = { Text(tx("Yazar", "Author", "Autor")) }, supportingText = { Text(tx("Birden çok yazarı noktalı virgülle ayırın.", "Separate several authors with semicolons.", "Separa varios autores con punto y coma.")) })
            OutlinedTextField(pub, { pub = it }, Modifier.fillMaxWidth(), label = { Text(tx("Yayınevi", "Publisher", "Editorial")) }); OutlinedTextField(date, { date = it }, Modifier.fillMaxWidth(), label = { Text(tx("Yıl", "Year", "Año")) })
        }
    }
}
private fun smallBitmap(b: ByteArray): android.graphics.Bitmap? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o); var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > 900) s *= 2; return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s }) }
