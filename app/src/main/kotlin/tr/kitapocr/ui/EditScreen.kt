package tr.kitapocr.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.Doubt
import tr.kitapocr.core.EditBlock
import tr.kitapocr.core.EditBook
import tr.kitapocr.core.EditKind
import tr.kitapocr.core.EditNote
import tr.kitapocr.core.EditSection
import tr.kitapocr.core.SectionKind
import tr.kitapocr.export.Exporter
import tr.kitapocr.tx

/** Listede bir satır: bölüm adı, öğe ya da dipnot. */
private class EditRow(val key: String, val section: EditSection, val block: EditBlock? = null, val note: EditNote? = null)

private fun rows(b: EditBook): List<EditRow> = b.sections.flatMap { s ->
    val own = s.kind == SectionKind.BODY && s.blocks.firstOrNull()?.kind == EditKind.CHAPTER; val live = s.blocks.filter { !it.blank }
    (if (own) emptyList() else listOf(EditRow("s${s.id}", s))) + live.map { EditRow("b${it.id}", s, it) } + live.flatMap { b.notesOf(it) }.distinctBy { it.id }.map { EditRow("n${it.id}", s, note = it) }
}

/** Kitabın metni bölümleriyle bir arada düzenlenir. Her değişiklik hemen saklanır; taranan sayfalar değişmez. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(c: AppContainer, nav: NavController, bookId: Long) {
    val scope = rememberCoroutineScope(); val list = rememberLazyListState(); val lock = remember { Mutex() }
    var session by remember { mutableStateOf<Exporter.Opened?>(null) }
    var book by remember { mutableStateOf<EditBook?>(null) }
    var lang by remember { mutableStateOf("tr") }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var undo by remember { mutableStateOf<List<EditBook>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var outline by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<EditRow?>(null) }
    var review by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }; var with by remember { mutableStateOf("") }
    var case by remember { mutableStateOf(false) }; var whole by remember { mutableStateOf(false) }; var hit by remember { mutableIntStateOf(0) }
    val low = c.prefs.lowConf

    suspend fun load() {
        runCatching { withContext(Dispatchers.Default) { val b = c.repo.getBook(bookId)!!; lang = b.language; c.exporter.openEdit(b) } }
            .onSuccess { s -> session = s; book = s.session.edit; if (s.session.redone > 0) info = tx("Yeniden okunan ya da yeri değişen ${s.session.redone} sayfanın metni taramadan yenilendi; öteki düzenlemeleriniz duruyor.", "The text of ${s.session.redone} page(s) read again or moved was taken from the scan again; your other edits are kept.", "El texto de las páginas leídas de nuevo o movidas (${s.session.redone}) se ha tomado otra vez del escaneo; tus otros cambios se conservan.") }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message ?: "$it" }
    }
    LaunchedEffect(bookId) { load() }
    fun save(b: EditBook) { c.appScope.launch(Dispatchers.IO) { lock.withLock { if (b === book) runCatching { c.repo.writeEdit(bookId, b) }.onFailure { info = tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}", "No se pudo guardar: ${it.message}") } } } }
    fun apply(n: EditBook) { val o = book ?: return; if (n === o || n == o) return; undo = (undo + o).takeLast(60); book = n; save(n) }

    val b = book; val rows = remember(b) { b?.let(::rows).orEmpty() }
    val doubts by produceState(emptyList<Doubt>(), b, session) { val s = session; value = if (b == null || s == null) emptyList() else withContext(Dispatchers.Default) { b.doubts(s.session.sources, low) } }
    val hits by produceState(emptyList<Int>(), b, find, case, whole, searching) { value = if (b == null || !searching || find.isBlank()) emptyList() else withContext(Dispatchers.Default) { b.find(find, lang, case, whole) } }
    val at = hit.coerceIn(0, maxOf(0, hits.lastIndex)); val current = hits.getOrNull(at); val nth = (0 until at).count { hits[it] == current }
    fun jump(row: Int) { if (row >= 0) scope.launch { list.scrollToItem(row, -120) } }
    LaunchedEffect(current, nth, rows) {
        val i = if (current == null) -1 else rows.indexOfFirst { it.block?.id == current }; if (i < 0) return@LaunchedEffect
        list.scrollToItem(i, -120); val t = b!!.display(rows[i].block!!); val s = b.spans(t, find, lang, case, whole).getOrNull(nth) ?: return@LaunchedEffect
        // uzun paragrafta sözcüğün olduğu satıra kadar
        val h = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.size ?: 0; list.scrollToItem(i, (h * s.toFloat() / maxOf(1, t.length)).toInt() - 160)
    }
    LaunchedEffect(find, case, whole) { hit = 0 }
    BackHandler(searching) { searching = false }

    Box(Modifier.fillMaxSize()) {
    Scaffold(topBar = {
        Column {
            TopAppBar(title = { Text(tx("Kitabı düzenle", "Edit the book", "Editar el libro"), maxLines = 1) },
                navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } },
                actions = {
                    IconButton({ val u = undo.last(); undo = undo.dropLast(1); book = u; save(u) }, enabled = undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, tx("Geri al", "Undo", "Deshacer")) }
                    IconButton({ searching = !searching }, enabled = b != null) { Icon(Icons.Default.Search, tx("Bul ve değiştir", "Find and replace", "Buscar y reemplazar")) }
                    IconButton({ outline = true }, enabled = b != null) { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, tx("Bölümler", "Chapters", "Capítulos")) }
                    Box { IconButton({ menu = true }, enabled = b != null) { Icon(Icons.Default.MoreVert, tx("Diğer", "More", "Más")) }
                        DropdownMenu(menu, { menu = false }) { if (doubts.isNotEmpty()) DropdownMenuItem({ Text(tx("Emin olunmayan sözcükler (${doubts.size})", "Uncertain words (${doubts.size})", "Palabras dudosas (${doubts.size})")) }, { menu = false; review = true })
                            DropdownMenuItem({ Text(tx("Taramadaki hâline dön", "Go back to the scanned text", "Volver al texto escaneado")) }, { menu = false; reset = true }) } }
                })
            if (searching && b != null) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(find, { find = it }, Modifier.weight(1f), singleLine = true, label = { Text(tx("Bul", "Find", "Buscar")) })
                    IconButton({ hit = if (hit > 0) hit - 1 else hits.lastIndex }, enabled = hits.size > 1) { Icon(Icons.Default.KeyboardArrowUp, tx("Önceki", "Previous", "Anterior")) }
                    IconButton({ hit = if (hit < hits.lastIndex) hit + 1 else 0 }, enabled = hits.size > 1) { Icon(Icons.Default.KeyboardArrowDown, tx("Sonraki", "Next", "Siguiente")) }
                }
                OutlinedTextField(with, { with = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tx("Yerine yaz", "Replace with", "Reemplazar por")) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(whole, { whole = !whole }, label = { Text(tx("Tam sözcük", "Whole word", "Palabra completa")) })
                    FilterChip(case, { case = !case }, label = { Text(tx("Büyük/küçük harf", "Match case", "Mayúsculas")) })
                    Button({ val r = b.replaceAll(find, with, lang, case, whole); apply(r.book); info = tx("${r.count} yer değiştirildi", "${r.count} replaced", "Reemplazos: ${r.count}") }, enabled = hits.isNotEmpty() && find != with) { Text(tx("Tümünü değiştir", "Replace all", "Reemplazar todo")) }
                }
                if (find.isNotBlank()) Text(if (hits.isEmpty()) tx("Bulunamadı", "Not found", "Sin resultados") else "${hit.coerceIn(0, hits.lastIndex) + 1} / ${hits.size}", style = MaterialTheme.typography.bodySmall)
            }
            info?.let { i -> Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(i, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                IconButton({ info = null }) { Icon(Icons.Default.Close, tx("Kapat", "Close", "Cerrar"), tint = MaterialTheme.colorScheme.onPrimaryContainer) } } }
        }
    }) { pad ->
        if (b == null) { Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { if (error == null) CircularProgressIndicator() else Text(error!!, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error) }; return@Scaffold }
        LazyColumn(Modifier.padding(pad).fillMaxSize().imePadding(), list, contentPadding = PaddingValues(bottom = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // başlık satırı her zaman durur ki liste konumu sıra numarasıyla tutsun
            itemsIndexed(rows, key = { _, r -> r.key }) { i, r -> Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                if (i == 0) Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (doubts.isNotEmpty()) FilledTonalButton({ review = true }, Modifier.fillMaxWidth()) { Text(tx("Emin olunmayan ${doubts.size} sözcüğe bak", "Check ${doubts.size} uncertain ${if (doubts.size == 1) "word" else "words"}", if (doubts.size == 1) "Revisar 1 palabra dudosa" else "Revisar ${doubts.size} palabras dudosas")) }
                    Text(tx("Düzeltmek için bir paragrafa ya da başlığa dokunun.", "Tap a paragraph or a heading to change it.", "Toca un párrafo o un título para cambiarlo."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
                val text = when { r.note != null -> r.note.text; r.block != null -> b.display(r.block); else -> "" }
                val mark = MaterialTheme.colorScheme.primary; val onMark = MaterialTheme.colorScheme.onPrimary; val soft = MaterialTheme.colorScheme.primaryContainer
                val shown: AnnotatedString = remember(text, find, case, whole, searching, if (r.block?.id == current) nth else -1) { buildAnnotatedString { append(text); if (searching && find.isNotBlank()) b.spans(text, find, lang, case, whole).forEachIndexed { k, s -> addStyle(if (r.block != null && r.block.id == current && k == nth) SpanStyle(background = mark, color = onMark) else SpanStyle(background = soft), s, s + find.length) } } }
                when {
                    r.note != null -> Row(Modifier.fillMaxWidth().clickable { open = r }.padding(horizontal = 20.dp, vertical = 5.dp)) { Text(r.note.label + ".  ", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold); Text(shown, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Serif) }
                    r.block == null -> { if (i > 0) HorizontalDivider(Modifier.padding(top = 20.dp)); Text(r.section.title, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                    else -> { val k = r.block.kind; if (k == EditKind.CHAPTER && i > 0) HorizontalDivider(Modifier.padding(top = 20.dp))
                        Text(if (k == EditKind.TOC && r.block.printed.isNotEmpty()) shown + AnnotatedString("  –  ${r.block.printed}") else shown,
                            Modifier.fillMaxWidth().clickable { open = r }                                .padding(start = if (k == EditKind.TOC && r.block.level > 1) 40.dp else 20.dp, end = 20.dp, top = if (k == EditKind.CHAPTER) 22.dp else if (k == EditKind.HEADING) 14.dp else 6.dp, bottom = if (k == EditKind.CHAPTER) 14.dp else 6.dp),
                            fontFamily = FontFamily.Serif, textAlign = if (k == EditKind.CHAPTER || k == EditKind.HEADING || r.section.kind == SectionKind.TITLE) TextAlign.Center else TextAlign.Start,
                            style = when (k) { EditKind.CHAPTER -> MaterialTheme.typography.headlineSmall; EditKind.HEADING -> MaterialTheme.typography.titleMedium; else -> MaterialTheme.typography.bodyLarge }, fontWeight = if (k == EditKind.CHAPTER || k == EditKind.HEADING) FontWeight.Bold else null) }
                }
            } }
        }
    }

    open?.let { r -> if (b != null) BlockDialog(b, r, r.block?.page ?: r.note!!.page, session, { open = null }) { n -> open = null; apply(n) } }
    if (review && b != null) DoubtDialog(b, doubts, session, { review = false }) { apply(it) }
    if (outline && b != null) OutlineDialog(b, { outline = false }, { s -> outline = false; jump(rows.indexOfFirst { it.section.id == s }) }) { apply(it) }
    }
    if (reset) AlertDialog({ reset = false }, title = { Text(tx("Düzenleme silinsin mi?", "Discard your edits?", "¿Descartar tus cambios?")) },
        text = { Text(tx("Bu ekranda yaptığınız bütün değişiklikler silinir ve kitap taranan sayfalardan yeniden kurulur. Sayfalarda yaptığınız düzeltmeler kalır.", "All the changes you made on this screen are removed and the book is built from the scanned pages again. Corrections made on the pages stay.", "Se eliminan todos los cambios hechos en esta pantalla y el libro se vuelve a formar con las páginas escaneadas. Las correcciones hechas en las páginas se conservan.")) },
        confirmButton = { TextButton({ reset = false; undo = emptyList(); book = null; session = null; scope.launch { withContext(Dispatchers.IO) { lock.withLock { c.repo.writeEdit(bookId, null) } }; load() } }) { Text(tx("Düzenlemeyi sil", "Discard", "Descartar")) } },
        dismissButton = { TextButton({ reset = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
}

@Composable
internal fun Full(title: String, onClose: () -> Unit, action: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    run {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Default.Close, tx("Kapat", "Close", "Cerrar")) }; Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1); action() }
            content()
        } }
    }
}

/** Tek öğenin metni ve türü. */
@Composable
private fun BlockDialog(book: EditBook, r: EditRow, page: Int, session: Exporter.Opened?, onClose: () -> Unit, onDone: (EditBook) -> Unit) {
    val start = remember { if (r.note != null) r.note.text else book.display(r.block!!) }
    var text by remember { mutableStateOf(start) }; var photo by remember { mutableStateOf(false) }
    val was = r.block?.kind; var kind by remember { mutableStateOf(was) }; var note by remember { mutableStateOf(r.note != null) }
    fun result(): EditBook {
        if (r.note != null) { val x = book.setNote(r.note.id, text); return if (text.isBlank()) book.deleteNote(r.note.id) else if (note) x else x.noteToText(r.note.id) }
        val id = r.block!!.id; val x = if (text == start) book else book.setText(id, text)
        return if (note) x.toNote(id) else if (kind != null && kind != was) x.setKind(id, kind!!) else x
    }
    var ask by remember { mutableStateOf(false) }; val changed = text != start || kind != was || note != (r.note != null); val close = { if (changed) ask = true else onClose() }
    if (ask) AlertDialog({ ask = false }, title = { Text(tx("Değişiklik kaydedilsin mi?", "Save your change?", "¿Guardar el cambio?")) },
        confirmButton = { TextButton({ ask = false; onDone(result()) }) { Text(tx("Kaydet", "Save", "Guardar")) } }, dismissButton = { TextButton({ ask = false; onClose() }) { Text(tx("Kaydetme", "Don't save", "No guardar")) } })
    Full(when { r.note != null -> tx("Dipnot ${r.note.label}", "Footnote ${r.note.label}", "Nota al pie ${r.note.label}"); was == EditKind.CHAPTER -> tx("Bölüm başlığı", "Chapter title", "Título de capítulo"); was == EditKind.HEADING -> tx("Ara başlık", "Heading", "Subtítulo"); was == EditKind.TOC -> tx("İçindekiler satırı", "Contents entry", "Entrada del índice"); was == EditKind.LINES -> r.section.title; else -> tx("Paragraf", "Paragraph", "Párrafo") },
        close, { TextButton({ onDone(result()) }) { Text(tx("Kaydet", "Save", "Guardar")) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (r.section.kind == SectionKind.BODY) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.note == null) { FilterChip(!note && kind == EditKind.CHAPTER, { kind = EditKind.CHAPTER; note = false }, label = { Text(tx("Bölüm başlığı", "Chapter title", "Título de capítulo")) })
                    FilterChip(!note && kind == EditKind.HEADING, { kind = EditKind.HEADING; note = false }, label = { Text(tx("Ara başlık", "Heading", "Subtítulo")) }) }
                FilterChip(!note && (kind == EditKind.TEXT || r.note != null), { kind = EditKind.TEXT; note = false }, label = { Text(tx("Paragraf", "Paragraph", "Párrafo")) })
                if (r.note != null || was == EditKind.TEXT) FilterChip(note, { note = true }, label = { Text(tx("Dipnot", "Footnote", "Nota al pie")) })
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, lineHeight = 26.sp))
            if (r.note == null && was == EditKind.TEXT) Text(tx("Satır başı yapınca paragraf ikiye bölünür. Üst simge numaralar dipnotlara bağlıdır.", "A line break splits the paragraph in two. Raised numbers are linked to the footnotes.", "Un salto de línea divide el párrafo en dos. Los números volados están enlazados a las notas."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.block != null && book.canMergeUp(r.block.id)) OutlinedButton({ onDone((if (text == start) book else book.setText(r.block.id, text)).mergeUp(r.block.id)) }) { Text(tx("Öncekiyle birleştir", "Join with previous", "Unir con el anterior")) }
                OutlinedButton({ onDone(if (r.note != null) book.deleteNote(r.note.id) else book.delete(r.block!!.id)) }) { Text(tx("Sil", "Delete", "Eliminar"), color = MaterialTheme.colorScheme.error) }
            }
            val p = session?.pages?.getOrNull(page - 1)
            if (p != null) { TextButton({ photo = !photo }) { Text(if (photo) tx("Fotoğrafı gizle", "Hide the photo", "Ocultar la foto") else tx("Sayfanın fotoğrafını göster", "Show the photo of the page", "Mostrar la foto de la página")) }
                if (photo) { val bmp by rememberBitmap(p.imagePath, 2000); ZoomableImage(bmp, emptyList(), false, 0f, Modifier.fillMaxWidth().height(420.dp).padding(bottom = 16.dp)) } }
        }
    }
}

/** Sözcüğün fotoğraftaki yeri; çevresindeki satırlarla. */
private fun around(b: Bitmap, d: Doubt): Bitmap {
    val h = (d.h * b.height).coerceAtLeast(8f); val y0 = (d.y * b.height - h * 1.3f).toInt().coerceIn(0, b.height - 2); val y1 = ((d.y + d.h) * b.height + h * 1.3f).toInt().coerceIn(y0 + 1, b.height)
    val w = maxOf(h * 14f, d.w * b.width * 1.6f).coerceAtMost(b.width.toFloat()); val x0 = ((d.x + d.w / 2) * b.width - w / 2).toInt().coerceIn(0, (b.width - w.toInt()).coerceAtLeast(0))
    val out = Bitmap.createBitmap(b, x0, y0, w.toInt().coerceIn(1, b.width - x0), y1 - y0).copy(Bitmap.Config.ARGB_8888, true)
    val pad = h * .12f; val r = android.graphics.RectF(d.x * b.width - x0 - pad, d.y * b.height - y0 - pad, (d.x + d.w) * b.width - x0 + pad, (d.y + d.h) * b.height - y0 + pad)
    android.graphics.Canvas(out).drawRoundRect(r, pad, pad, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = (h * .07f).coerceAtLeast(2f); color = 0xFFE07B00.toInt() })
    return out
}

/** Emin olunmadan okunan sözcükler, fotoğrafıyla birer birer. */
@Composable
private fun DoubtDialog(book: EditBook, all: List<Doubt>, session: Exporter.Opened?, onClose: () -> Unit, onDone: (EditBook) -> Unit) {
    // liste düzeltmeden sonra yeniden kurulur; yer, atlananların sayısıdır
    var skipped by remember { mutableStateOf(emptySet<String>()) }; val total = remember { all.size }
    val left = all.filter { it.key !in skipped }; val d = left.firstOrNull { it.key !in book.checked }
    LaunchedEffect(d == null) { if (d == null) onClose() }
    if (d == null) return
    var word by remember(d.key) { mutableStateOf(d.word) }
    Full("${(total - left.size + 1).coerceIn(1, total)} / $total", onClose) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val bmp by rememberBitmap(session?.pages?.getOrNull(d.page - 1)?.imagePath, 2600)
            val crop by produceState<Bitmap?>(null, bmp, d.key) { val x = bmp; value = if (x == null) null else withContext(Dispatchers.Default) { runCatching { around(x, d) }.getOrNull() } }
            Box(Modifier.fillMaxWidth().heightIn(min = 110.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                crop?.let { Image(it.asImageBitmap(), tx("Sayfa ${d.page}", "Page ${d.page}", "Página ${d.page}"), Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) } ?: CircularProgressIndicator() }
            Text(buildAnnotatedString { append("… " + d.before); withStyle(SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)) { append(d.word) }; append(d.after + " …") }, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
            OutlinedTextField(word, { word = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tx("Okunan sözcük", "The word as read", "Palabra leída")) }, textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (word.trim() == d.word) Button({ onDone(book.confirm(d)) }, Modifier.weight(1f)) { Text(tx("Doğru", "Correct", "Correcta")) }
                else Button({ onDone(book.fix(d, word)) }, Modifier.weight(1f)) { Text(tx("Düzelt", "Change it", "Corregir")) }
                OutlinedButton({ skipped = skipped + d.key }, Modifier.weight(1f)) { Text(tx("Atla", "Skip", "Omitir")) }
            }
        }
    }
}

/** Bölümlerin sırası ve adları. */
@Composable
private fun OutlineDialog(book: EditBook, onClose: () -> Unit, onOpen: (Int) -> Unit, onDone: (EditBook) -> Unit) {
    var menu by remember { mutableStateOf<Int?>(null) }; var name by remember { mutableStateOf<EditSection?>(null) }; var del by remember { mutableStateOf<EditSection?>(null) }
    Full(tx("Bölümler", "Chapters", "Capítulos"), onClose) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            items(book.sections, key = { it.id }) { s ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(s.id) }.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        Text(s.title.ifBlank { tx("Adsız bölüm", "Untitled chapter", "Capítulo sin título") }, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
                        val n = s.blocks.flatMap { it.pieces }.map { it.page }.filter { it > 0 }
                        if (n.isNotEmpty()) Text(if (n.min() == n.max()) tx("Sayfa ${n.min()}", "Page ${n.min()}", "Página ${n.min()}") else tx("Sayfa ${n.min()}–${n.max()}", "Pages ${n.min()}–${n.max()}", "Páginas ${n.min()}–${n.max()}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    Box { IconButton({ menu = s.id }) { Icon(Icons.Default.MoreVert, tx("Bölüm işlemleri", "Chapter actions", "Acciones del capítulo")) }
                        DropdownMenu(menu == s.id, { menu = null }) {
                            fun act(f: () -> Unit) { menu = null; f() }
                            DropdownMenuItem({ Text(tx("Yeniden adlandır", "Rename", "Cambiar el nombre")) }, { act { name = s } })
                            if (book.canMove(s.id, -1)) DropdownMenuItem({ Text(tx("Yukarı taşı", "Move up", "Subir")) }, { act { onDone(book.move(s.id, -1)) } })
                            if (book.canMove(s.id, 1)) DropdownMenuItem({ Text(tx("Aşağı taşı", "Move down", "Bajar")) }, { act { onDone(book.move(s.id, 1)) } })
                            if (book.canJoin(s.id)) DropdownMenuItem({ Text(tx("Önceki bölümle birleştir", "Join with previous chapter", "Unir con el capítulo anterior")) }, { act { onDone(book.join(s.id)) } })
                            if (s.kind != SectionKind.BODY) DropdownMenuItem({ Text(tx("Düz metin yap", "Turn into plain text", "Convertir en texto normal")) }, { act { onDone(book.toBody(s.id)) } })
                            if (book.sections.size > 1) DropdownMenuItem({ Text(tx("Bölümü sil", "Delete chapter", "Eliminar capítulo"), color = MaterialTheme.colorScheme.error) }, { act { del = s } })
                        } }
                }
            }
        }
    }
    name?.let { s -> var t by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog({ name = null }, title = { Text(tx("Bölümün adı", "Chapter name", "Nombre del capítulo")) }, text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ name = null; onDone(book.rename(s.id, t)) }, enabled = t.isNotBlank()) { Text(tx("Kaydet", "Save", "Guardar")) } }, dismissButton = { TextButton({ name = null }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } }) }
    del?.let { s -> AlertDialog({ del = null }, title = { Text(tx("Bölüm silinsin mi?", "Delete this chapter?", "¿Eliminar este capítulo?")) }, text = { Text(tx("“${s.title}” bütün metniyle kitaptan çıkar. Taranan sayfalar durur; Geri al ile getirebilirsiniz.", "“${s.title}” and all of its text leave the book. The scanned pages stay; you can bring it back with Undo.", "“${s.title}” y todo su texto se quitan del libro. Las páginas escaneadas se conservan; puedes recuperarlo con Deshacer.")) },
        confirmButton = { TextButton({ del = null; onDone(book.deleteSection(s.id)) }) { Text(tx("Sil", "Delete", "Eliminar")) } }, dismissButton = { TextButton({ del = null }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } }) }
}
