package tr.kitapocr.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.LastPage
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.kitapocr.AppContainer
import tr.kitapocr.core.PdfMark
import tr.kitapocr.core.PdfPlan
import tr.kitapocr.core.PdfSheet
import tr.kitapocr.export.PdfSource
import tr.kitapocr.tx
import java.io.File

private fun pages(n: Int) = tx("$n sayfa", if (n == 1) "1 page" else "$n pages", if (n == 1) "1 página" else "$n páginas")

/** PDF birleştirme, bölme, sayfa sıralama ve imza. [first]: açılışta yüklenecek dosya (taranan belge). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfScreen(c: AppContainer, nav: NavController, first: String?, firstName: String?) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val t = c.pdf
    val srcs = remember { mutableStateListOf<PdfSource>() }
    var plan by remember { mutableStateOf(PdfPlan()) }; var undo by remember { mutableStateOf<List<PdfPlan>>(emptyList()) }
    var sel by remember { mutableStateOf(emptySet<Int>()) }
    var busy by remember { mutableStateOf<String?>(null) }; var info by remember { mutableStateOf<String?>(null) }
    var sign by remember { mutableStateOf<PdfSheet?>(null) }; var split by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf<List<List<PdfSheet>>?>(null) }; var leave by remember { mutableStateOf(false) }; var saved by remember { mutableStateOf(true) }
    fun apply(n: PdfPlan) { if (n == plan) return; undo = (undo + plan).takeLast(60); plan = n; saved = false; sel = sel.filter { i -> n.sheets.any { it.id == i } }.toSet() }

    suspend fun add(what: List<suspend () -> PdfSource>) {
        busy = tx("PDF açılıyor…", "Opening the PDF…", "Abriendo el PDF…"); val bad = ArrayList<String>(); var signed = false
        for (w in what) runCatching { withContext(Dispatchers.IO) { w() } }.onSuccess { s -> srcs += s; plan = plan.add(srcs.lastIndex, s.turns.size); signed = signed || s.signed; if (srcs.size > 1) saved = false }.onFailure { bad += it.message ?: "$it" }
        undo = emptyList(); busy = null
        info = (bad + listOfNotNull(if (signed) tx("Bu PDF'te elektronik imza var; dosya değişince o imza geçersiz olur.", "This PDF has a digital signature; it becomes invalid once the file changes.", "Este PDF tiene una firma digital; dejará de ser válida al cambiar el archivo.") else null)).joinToString("\n").ifEmpty { null }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { us -> if (us.isNotEmpty()) scope.launch { add(us.map { u -> suspend { t.open(u) } }) } }
    LaunchedEffect(Unit) { if (srcs.isEmpty()) { withContext(Dispatchers.IO) { val f = first?.let { File(it) }?.takeIf { it.exists() }; val keep = f?.readBytes(); t.fresh(); if (keep != null) File(ctx.filesDir, "pdf/ilk.pdf").writeBytes(keep) }
        if (first != null) add(listOf(suspend { t.open(File(ctx.filesDir, "pdf/ilk.pdf"), firstName ?: "PDF") })) } }
    DisposableEffect(Unit) { onDispose { srcs.forEach { it.close() } } }
    val back = { if (sel.isNotEmpty()) sel = emptySet() else if (!saved) leave = true else nav.popBackStack() }
    BackHandler(onBack = { back() })

    // ------------------------------------------------ kaydetme ve paylaşma
    var toSave by remember { mutableStateOf<List<File>>(emptyList()) }
    fun done(r: Result<Unit>) { if (r.isSuccess) saved = true; Toast.makeText(ctx, r.fold({ tx("Kaydedildi", "Saved", "Guardado") }, { tx("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}", "No se pudo guardar: ${it.message}") }), Toast.LENGTH_LONG).show() }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u -> if (u != null) scope.launch { done(runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(u, "wt")!!.use { o -> toSave[0].inputStream().use { it.copyTo(o) } } }; Unit }) } }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) scope.launch { done(runCatching { withContext(Dispatchers.IO) {
        val d = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
        for (f in toSave) { val u = android.provider.DocumentsContract.createDocument(ctx.contentResolver, d, "application/pdf", f.name) ?: error(tx("Dosya oluşturulamadı", "Could not create the file", "No se pudo crear el archivo")); ctx.contentResolver.openOutputStream(u, "wt")!!.use { o -> f.inputStream().use { it.copyTo(o) } } } } }) } }
    fun make(parts: List<List<PdfSheet>>, name: String, share: Boolean) = scope.launch {
        busy = tx("PDF hazırlanıyor…", "Preparing the PDF…", "Preparando el PDF…"); val l = srcs.toList()
        val r = runCatching { withContext(Dispatchers.IO) { t.write(l, parts, name) } }; busy = null
        r.onFailure { info = tx("PDF oluşturulamadı: ${it.message}", "Could not create the PDF: ${it.message}", "No se pudo crear el PDF: ${it.message}") }.onSuccess { fs -> if (share) { shareFiles(ctx, fs, "application/pdf", name); saved = true } else { toSave = fs; if (fs.size == 1) one.launch(fs[0].name) else many.launch(null) } }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(topBar = { TopAppBar(title = { Text(if (sel.isEmpty()) tx("PDF araçları", "PDF tools", "Herramientas PDF") else tx("${sel.size} seçildi", "${sel.size} selected", "Seleccionadas: ${sel.size}"), maxLines = 1) },
            navigationIcon = { IconButton({ back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } },
            actions = { if (plan.sheets.isNotEmpty()) {
                IconButton({ plan = undo.last(); undo = undo.dropLast(1); sel = emptySet() }, enabled = undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, tx("Geri al", "Undo", "Deshacer")) }
                IconButton({ sel = if (sel.size == plan.sheets.size) emptySet() else plan.sheets.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, tx("Tümünü seç", "Select all", "Seleccionar todo")) }
                IconButton({ picker.launch(arrayOf("application/pdf")) }, enabled = busy == null) { Icon(Icons.Default.Add, tx("PDF ekle", "Add a PDF", "Añadir un PDF")) } } }) },
            bottomBar = { if (plan.sheets.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceVariant) { Column(Modifier.navigationBarsPadding().padding(vertical = 8.dp)) {
                if (sel.isEmpty()) Text(tx("Sıralamak, döndürmek, silmek ya da imzalamak için sayfalara dokunun.", "Tap pages to reorder, rotate, delete or sign them.", "Toca las páginas para ordenarlas, girarlas, eliminarlas o firmarlas."), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    Tool(Icons.AutoMirrored.Filled.ArrowBack, tx("Öne", "Earlier", "Antes"), plan.canMove(sel, -1)) { apply(plan.move(sel, -1)) }
                    Tool(Icons.AutoMirrored.Filled.ArrowForward, tx("Arkaya", "Later", "Después"), plan.canMove(sel, 1)) { apply(plan.move(sel, 1)) }
                    Tool(Icons.AutoMirrored.Filled.RotateRight, tx("Döndür", "Rotate", "Girar")) { apply(plan.turn(sel, 1)) }
                    if (sel.size == 1) Tool(Icons.Default.Draw, tx("İmzala", "Sign", "Firmar")) { sign = plan.only(sel).firstOrNull() }
                    Tool(Icons.Default.ContentCut, tx("Ayrı PDF", "Extract", "Extraer")) { out = listOf(plan.only(sel)) }
                    Tool(Icons.Default.Delete, tx("Sil", "Delete", "Eliminar"), sel.size < plan.sheets.size) { apply(plan.remove(sel)) }
                    Tool(Icons.Default.FirstPage, tx("En başa", "To start", "Al inicio"), plan.canMove(sel, -1)) { apply(plan.moveToEnd(sel, true)) }
                    Tool(Icons.Default.LastPage, tx("En sona", "To end", "Al final"), plan.canMove(sel, 1)) { apply(plan.moveToEnd(sel, false)) }
                }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ split = true }, Modifier.weight(1f), enabled = busy == null && plan.sheets.size > 1) { Text(tx("Böl", "Split", "Dividir")) }
                    Button({ out = listOf(plan.sheets) }, Modifier.weight(1.6f), enabled = busy == null) { Text(tx("PDF'i al", "Get the PDF", "Obtener el PDF")) }
                }
            } } }) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                busy?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                info?.let { Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Text(it, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium); TextButton({ info = null }) { Text(tx("Tamam", "OK", "Aceptar")) } } }
                if (plan.sheets.isEmpty()) { if (busy == null) Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Text(tx("Bir ya da birkaç PDF seçin. Sayfaları sıralayıp birleştirebilir, bölebilir, silebilir, döndürebilir ve imzalayabilirsiniz.", "Choose one or more PDFs. You can reorder and merge pages, split, delete, rotate and sign them.", "Elige uno o varios PDF. Puedes ordenar y unir páginas, dividir, eliminar, girar y firmar."), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                    Button({ picker.launch(arrayOf("application/pdf")) }) { Text(tx("PDF seç", "Choose PDFs", "Elegir PDF")) }
                    Text(tx("Dosyalar telefonunuzda işlenir, hiçbir yere gönderilmez. Özgün PDF değişmez.", "Files are handled on your phone and never sent anywhere. The original PDF does not change.", "Los archivos se procesan en tu teléfono y no se envían a ningún sitio. El PDF original no cambia."), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                } } else {
                    if (srcs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { srcs.forEachIndexed { i, s -> val ids = plan.sheets.filter { it.file == i }.map { it.id }.toSet()
                        if (ids.isNotEmpty()) FilterChip(sel == ids, { sel = if (sel == ids) emptySet() else ids }, label = { Text("${i + 1}. ${s.name} · ${pages(ids.size)}", Modifier.widthIn(max = 220.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }) } }
                    LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(plan.sheets, key = { it.id }) { s -> val on = s.id in sel; val n = plan.sheets.indexOf(s) + 1
                            val bmp by produceState<Bitmap?>(null, s) { value = withContext(Dispatchers.IO) { runCatching { t.preview(srcs, s, 420) }.getOrNull() } }
                            Column(Modifier.animateItem().clip(RoundedCornerShape(8.dp)).clickable { sel = if (on) sel - s.id else sel + s.id }.background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth().height(134.dp), contentAlignment = Alignment.Center) {
                                    bmp?.let { Image(it.asImageBitmap(), tx("Sayfa $n", "Page $n", "Página $n"), Modifier.border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) }
                                    if (on) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd).background(MaterialTheme.colorScheme.background, CircleShape), tint = MaterialTheme.colorScheme.primary)
                                }
                                Text(if (srcs.size > 1) "$n  (${s.file + 1})" else "$n", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
        sign?.let { s -> SignScreen(c, srcs, s, { sign = null }) { m -> sign = null; apply(plan.mark(s.id, m)) } }
    }

    if (split) { var n by remember { mutableIntStateOf(1) }; var bySel by remember { mutableStateOf(sel.isNotEmpty()) }; val parts = if (bySel) plan.before(sel) else plan.every(n)
        AlertDialog({ split = false }, title = { Text(tx("PDF'i böl", "Split the PDF", "Dividir el PDF")) }, text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { bySel = false }, verticalAlignment = Alignment.CenterVertically) { RadioButton(!bySel, { bySel = false }); Text(tx("Eşit parçalara", "Into equal parts", "En partes iguales")) }
            if (!bySel) Row(Modifier.padding(start = 48.dp), verticalAlignment = Alignment.CenterVertically) { IconButton({ n-- }, enabled = n > 1) { Icon(Icons.Default.Remove, tx("Azalt", "Fewer", "Menos")) }; Text(tx("Her parçada ${pages(n)}", "${pages(n)} per part", "${pages(n)} por parte")); IconButton({ n++ }, enabled = n < plan.sheets.size - 1) { Icon(Icons.Default.Add, tx("Artır", "More", "Más")) } }
            Row(Modifier.fillMaxWidth().clickable(sel.isNotEmpty()) { bySel = true }, verticalAlignment = Alignment.CenterVertically) { RadioButton(bySel, { bySel = true }, enabled = sel.isNotEmpty()); Text(if (sel.isEmpty()) tx("Seçtiğim sayfalardan (önce sayfa seçin)", "At the pages I select (select pages first)", "En las páginas que seleccione (selecciónalas antes)") else tx("Seçtiğim her sayfada yeni parça başlasın", "Start a new part at each selected page", "Empezar una parte nueva en cada página seleccionada")) }
            Text(tx("${parts.size} PDF çıkacak.", "This makes ${parts.size} PDFs.", "Se crearán ${parts.size} PDF."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        } }, confirmButton = { TextButton({ split = false; out = parts }, enabled = parts.size > 1) { Text(tx("Devam", "Continue", "Continuar")) } }, dismissButton = { TextButton({ split = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } }) }
    out?.let { parts -> var name by remember { mutableStateOf(srcs.getOrNull(parts[0][0].file)?.name.orEmpty()) }; val clean = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(80).ifEmpty { "PDF" }
        AlertDialog({ out = null }, title = { Text(if (parts.size == 1) pages(parts[0].size) else tx("${parts.size} ayrı PDF", "${parts.size} separate PDFs", "${parts.size} PDF separados")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(tx("Dosya adı", "File name", "Nombre del archivo")) }, singleLine = true) },
            confirmButton = { TextButton({ out = null; make(parts, clean, true) }) { Text(tx("Paylaş", "Share", "Compartir")) } },
            dismissButton = { TextButton({ out = null; make(parts, clean, false) }) { Text(tx("Telefona kaydet", "Save to phone", "Guardar en el teléfono")) } }) }
    if (leave) AlertDialog({ leave = false }, title = { Text(tx("Kaydetmeden çıkılsın mı?", "Leave without saving?", "¿Salir sin guardar?")) }, text = { Text(tx("Yaptığınız değişiklikler kaybolur. Özgün PDF'ler yerinde durur.", "Your changes will be lost. The original PDFs stay as they are.", "Se perderán los cambios. Los PDF originales no se tocan.")) },
        confirmButton = { TextButton({ leave = false; nav.popBackStack() }) { Text(tx("Çık", "Leave", "Salir")) } }, dismissButton = { TextButton({ leave = false }) { Text(tx("Vazgeç", "Cancel", "Cancelar")) } })
}

fun shareFiles(ctx: android.content.Context, fs: List<File>, mime: String, title: String) {
    if (fs.size == 1) return shareFile(ctx, fs[0], mime, title)
    val us = ArrayList(fs.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
    val clip = android.content.ClipData.newUri(ctx.contentResolver, title, us[0]).apply { us.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).setType(mime).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, us).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = clip }, title))
}

@Composable
private fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null); Text(label, style = MaterialTheme.typography.labelMedium) } }
}

/** İmzayı sayfada yerine koyma: sürükle, köşeden büyüt. */
@Composable
private fun SignScreen(c: AppContainer, srcs: List<PdfSource>, s: PdfSheet, onClose: () -> Unit, onDone: (List<PdfMark>) -> Unit) {
    val scope = rememberCoroutineScope(); var img by remember { mutableStateOf(c.pdf.signature()?.name) }; var pad by remember { mutableStateOf(img == null) }
    var old by remember { mutableStateOf(s.marks) }; var pos by remember { mutableStateOf(Offset(.55f, .78f)) }; var wide by remember { mutableFloatStateOf(.32f) }
    if (pad) { SignPad({ if (img == null) onClose() else pad = false }) { b -> scope.launch { img = withContext(Dispatchers.IO) { c.pdf.saveSignature(b).name }; pad = false } }; return }
    val sig = remember(img) { img?.let { c.pdf.markBitmap(it) } }
    val bmp by produceState<Bitmap?>(null, old) { value = withContext(Dispatchers.IO) { runCatching { c.pdf.preview(srcs, s, 1600, old) }.getOrNull() } }
    val page = bmp; val high = if (sig != null && page != null) wide * page.width / page.height * sig.height / sig.width else .1f
    FullPage(tx("İmzala", "Sign", "Firmar"), onClose, { TextButton({ onDone(old + PdfMark.place(pos.x.toDouble(), pos.y.toDouble(), wide.toDouble(), high.toDouble(), srcs[s.file].turns[s.page] + s.turn, img!!)) }, enabled = page != null && sig != null) { Text(tx("Koy", "Place", "Colocar")) } }) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            if (page == null) CircularProgressIndicator() else {
                val d = LocalDensity.current; val k = minOf(constraints.maxWidth.toFloat() / page.width, constraints.maxHeight.toFloat() / page.height); val w = page.width * k; val h = page.height * k
                Box(with(d) { Modifier.size(w.toDp(), h.toDp()) }.border(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Image(page.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    if (sig != null) {
                        fun clamp(o: Offset, hh: Float) = Offset(o.x.coerceIn(0f, (1 - wide).coerceAtLeast(0f)), o.y.coerceIn(0f, (1 - hh).coerceAtLeast(0f)))
                        val hNow by rememberUpdatedState(high)
                        Box(with(d) { Modifier.offset((pos.x * w).toDp(), (pos.y * h).toDp()).size((wide * w).toDp(), (high * h).toDp()) }.border(1.5.dp, MaterialTheme.colorScheme.primary).pointerInput(w, h) { detectDragGestures { ch, by -> ch.consume(); pos = clamp(pos + Offset(by.x / w, by.y / h), hNow) } }) {
                            Image(sig.asImageBitmap(), tx("İmza", "Signature", "Firma"), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        }
                        Box(with(d) { Modifier.offset((((pos.x + wide) * w).toDp() - 18.dp), (((pos.y + high) * h).toDp() - 18.dp)) }.size(36.dp).pointerInput(w, h) { detectDragGestures { ch, by -> ch.consume()
                            val r = hNow / wide; wide = (wide + by.x / w).coerceIn(.06f, minOf(1 - pos.x, (1 - pos.y) / r).coerceAtLeast(.06f)) } }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.OpenInFull, tx("Boyutu değiştir", "Resize", "Cambiar el tamaño"), Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(5.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tx("İmzayı sürükleyip yerine koyun, köşesinden boyutunu ayarlayın. Bu, resim olarak eklenen bir imzadır; e-imza yerine geçmez.", "Drag the signature into place and resize it from the corner. It is added as a picture; it is not a certified digital signature.", "Arrastra la firma a su sitio y ajusta el tamaño desde la esquina. Se añade como imagen; no es una firma digital certificada."), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            Row { TextButton({ pad = true }) { Text(tx("Yeni imza çiz", "Draw a new one", "Dibujar otra")) }; if (old.isNotEmpty()) TextButton({ old = emptyList() }) { Text(tx("Sayfadaki imzayı kaldır", "Remove from page", "Quitar de la página")) } else TextButton({ c.pdf.deleteSignature(); onClose() }, enabled = srcs.isNotEmpty() && s.marks.isEmpty()) { Text(tx("Kayıtlı imzayı sil", "Delete saved signature", "Eliminar la firma guardada")) } }
            if (old.isEmpty() && s.marks.isNotEmpty()) TextButton({ onDone(emptyList()) }) { Text(tx("İmzasız bırak", "Leave unsigned", "Dejar sin firma")) }
        }
    }
}

@Composable
private fun FullPage(title: String, onClose: () -> Unit, action: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) }; Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); action() }
        content()
    } }
}

/** Parmakla imza çizme. Sonuç saydam zeminli, kenarları kırpılmış resimdir. */
@Composable
private fun SignPad(onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val lines = remember { mutableStateListOf<List<Offset>>() }; var now by remember { mutableStateOf<List<Offset>>(emptyList()) }; var size by remember { mutableStateOf(IntSize.Zero) }
    val inks = listOf(Color(0xFF111111), Color(0xFF1B3A8C)); var ink by remember { mutableStateOf(inks[0]) }; val thick = with(LocalDensity.current) { 3.2.dp.toPx() }
    fun path(p: List<Offset>) = Path().apply { if (p.isEmpty()) return@apply; moveTo(p[0].x, p[0].y); if (p.size == 1) lineTo(p[0].x + .1f, p[0].y); for (i in 1 until p.size) { val m = (p[i - 1] + p[i]) / 2f; quadraticTo(p[i - 1].x, p[i - 1].y, m.x, m.y) }; if (p.size > 1) lineTo(p.last().x, p.last().y) }
    fun picture(): Bitmap {
        val k = 2f; val all = lines.flatten(); val m = thick; val x0 = all.minOf { it.x } - m; val y0 = all.minOf { it.y } - m; val x1 = all.maxOf { it.x } + m; val y1 = all.maxOf { it.y } + m
        val b = Bitmap.createBitmap(((x1 - x0) * k).toInt().coerceAtLeast(8), ((y1 - y0) * k).toInt().coerceAtLeast(8), Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(b); cv.scale(k, k); cv.translate(-x0, -y0)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = thick; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; color = android.graphics.Color.rgb((ink.red * 255).toInt(), (ink.green * 255).toInt(), (ink.blue * 255).toInt()) }
        lines.forEach { cv.drawPath(path(it).asAndroidPath(), p) }; return b
    }
    FullPage(tx("İmzanızı çizin", "Draw your signature", "Dibuja tu firma"), onClose, { TextButton({ onDone(picture()) }, enabled = lines.isNotEmpty()) { Text(tx("Kullan", "Use", "Usar")) } }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).onSizeChanged { size = it }.pointerInput(Unit) { detectDragGestures(onDragStart = { now = listOf(it) }, onDragEnd = { if (now.isNotEmpty()) lines += now; now = emptyList() }, onDragCancel = { if (now.isNotEmpty()) lines += now; now = emptyList() }) { ch, _ -> ch.consume(); now = now + ch.position } }) {
                drawLine(Color(0xFFD5CBB8), Offset(24f, this.size.height * .75f), Offset(this.size.width - 24f, this.size.height * .75f), 2f)
                (lines + listOf(now)).forEach { drawPath(path(it), ink, style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                inks.forEachIndexed { i, q -> Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = if (i == 0) tx("Siyah", "Black", "Negro") else tx("Mavi", "Blue", "Azul")) { ink = q }.padding(5.dp).background(q, CircleShape).then(if (ink == q) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)) }
                Spacer(Modifier.weight(1f)); TextButton({ lines.clear() }, enabled = lines.isNotEmpty()) { Text(tx("Temizle", "Clear", "Borrar")) }
            }
            Text(tx("İmzanız yalnız bu telefonda saklanır; sonraki belgelerde yeniden çizmeniz gerekmez.", "Your signature is kept only on this phone, so you do not have to draw it again.", "Tu firma se guarda solo en este teléfono, así no tendrás que dibujarla otra vez."), style = MaterialTheme.typography.bodySmall)
        }
    }
}
