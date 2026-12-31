package tr.kitapocr.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import tr.kitapocr.core.PdfMark
import tr.kitapocr.core.PdfSheet
import tr.kitapocr.tx
import java.io.Closeable
import java.io.File

/** Açılmış bir PDF. [turns]: sayfaların dosyadaki dönüşü (çeyrek), [aspects]: ekrandaki en/boy oranı. */
class PdfSource(val file: File, val name: String, val turns: List<Int>, val signed: Boolean) : Closeable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val pdf = PdfRenderer(fd)
    val aspects: List<Float> = List(pdf.pageCount) { i -> pdf.openPage(i).use { it.width.toFloat() / maxOf(1, it.height) } }
    @Synchronized fun render(page: Int, max: Int): Bitmap = pdf.openPage(page).use { p ->
        val k = max.toFloat() / maxOf(p.width, p.height); val b = Bitmap.createBitmap((p.width * k).toInt().coerceAtLeast(1), (p.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); b
    }
    @Synchronized override fun close() { runCatching { pdf.close() }; runCatching { fd.close() } }
}

/** PDF birleştirme, bölme, sıralama ve imza. Metin ve görseller yeniden sıkıştırılmaz; sayfalar olduğu gibi taşınır. */
class PdfTools(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "pdf"); private val signs = File(ctx.filesDir, "imza")
    private val cache = object : LruCache<String, Bitmap>(40 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private val markCache = HashMap<String, Bitmap>()

    /** Önceki oturumdan kalan dosyaları temizler. */
    fun fresh() { dir.deleteRecursively(); dir.mkdirs(); cache.evictAll(); val s = signature(); signs.listFiles()?.filter { it != s }?.forEach { it.delete() }; markCache.clear() }

    fun nameOf(u: Uri): String = (runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment ?: "PDF").removeSuffix(".pdf").removeSuffix(".PDF")

    fun open(u: Uri): PdfSource { dir.mkdirs(); val f = File(dir, "${System.nanoTime()}.pdf"); ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }; return open(f, nameOf(u)) }
    fun open(f: File, name: String): PdfSource = try { load(f).use { d ->
        val a = d.currentAccessPermission
        if (d.isEncrypted && !(a.canAssembleDocument() && a.canModify() && a.canExtractContent() && a.canPrint())) error(tx("“$name” değiştirmeye karşı korunuyor.", "“$name” is protected against changes.", "“$name” está protegido contra cambios."))
        PdfSource(f, name, List(d.numberOfPages) { (d.getPage(it).rotation / 90).mod(4) }, d.signatureDictionaries.isNotEmpty())
    } } catch (e: InvalidPasswordException) { throw IllegalStateException(tx("“$name” parolalı; önce parolasını kaldırın.", "“$name” has a password; remove it first.", "“$name” tiene contraseña; quítala primero."))
    } catch (e: java.io.IOException) { throw IllegalStateException(tx("“$name” açılamadı; dosya bozuk olabilir.", "“$name” could not be opened; the file may be damaged.", "No se pudo abrir “$name”; puede que el archivo esté dañado.")) }

    private fun load(f: File): PDDocument { PDFBoxResourceLoader.init(ctx); return PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly().setTempDir(dir.apply { mkdirs() })) }

    // ------------------------------------------------------------------ imza resmi
    fun signature(): File? = signs.listFiles()?.filter { it.extension == "png" }?.maxByOrNull { it.name }
    fun saveSignature(b: Bitmap): File { signs.mkdirs(); return File(signs, "imza_%015d.png".format(System.currentTimeMillis())).also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    fun deleteSignature() { signs.deleteRecursively(); synchronized(markCache) { markCache.clear() } }
    fun markBitmap(name: String): Bitmap? = synchronized(markCache) { markCache[name] ?: BitmapFactory.decodeFile(File(signs, name).path)?.also { markCache[name] = it } }

    /** Sayfanın son hâli: döndürülmüş, imzaları konmuş. */
    fun preview(srcs: List<PdfSource>, s: PdfSheet, max: Int, marks: List<PdfMark> = s.marks): Bitmap {
        val src = srcs[s.file]; val key = "${src.file.name}/${s.page}@$max"
        val base = cache.get(key) ?: src.render(s.page, max).also { cache.put(key, it) }
        if (s.turn == 0 && marks.isEmpty()) return base
        val out = Bitmap.createBitmap(base, 0, 0, base.width, base.height, Matrix().apply { postRotate(90f * s.turn) }, true).let { if (it === base || !it.isMutable) it.copy(Bitmap.Config.ARGB_8888, true) else it }
        val c = Canvas(out); val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        for (m in marks) { val b = markBitmap(m.image) ?: continue; val q = m.shown(src.turns[s.page] + s.turn).mapIndexed { i, v -> (v * if (i % 2 == 0) out.width else out.height).toFloat() }.toFloatArray()
            val w = b.width.toFloat(); val h = b.height.toFloat(); val mx = Matrix(); mx.setPolyToPoly(floatArrayOf(0f, h, w, h, 0f, 0f), 0, q, 0, 3); c.drawBitmap(b, mx, p) }
        return out
    }

    // ------------------------------------------------------------------ yazma
    private fun COSBase?.plain(): COSBase? = if (this is COSObject) this.`object` else this

    /** [parts] içindeki her parça bir dosya olur; adlar [name], birden çoksa "[name] 1", "[name] 2"… */
    fun write(srcs: List<PdfSource>, parts: List<List<PdfSheet>>, name: String): List<File> {
        val out = File(ctx.cacheDir, "exports/pdf_${System.currentTimeMillis()}").apply { File(ctx.cacheDir, "exports").listFiles { f -> f.isDirectory && f.name.startsWith("pdf_") }?.forEach { it.deleteRecursively() }; mkdirs() }
        val digits = parts.size.toString().length
        return parts.mapIndexed { i, p -> File(out, (if (parts.size == 1) name else name + " " + (i + 1).toString().padStart(digits, '0')) + ".pdf").also { writeOne(srcs, p, it) } }
    }

    private fun writeOne(srcs: List<PdfSource>, sheets: List<PdfSheet>, out: File) {
        require(sheets.isNotEmpty()); val used = sheets.map { it.file }.distinct(); val docs = HashMap<Int, PDDocument>()
        try {
            for (f in used) docs[f] = load(srcs[f].file)
            // hiçbir sayfa çıkarılmadıysa belge bütün hâlinde kalır: yer imleri, bağlantılar, formlar korunur
            val whole = used.all { f -> sheets.filter { it.file == f }.map { it.page }.sorted() == docs[f]!!.let { (0 until it.numberOfPages).toList() } }
            val (doc, pages) = if (whole) whole(docs, used, sheets) else picked(docs, sheets)
            doc.use { d ->
                val images = HashMap<String, PDImageXObject>()
                for ((s, p) in sheets.zip(pages)) {
                    if (s.turn != 0) p.rotation = (p.rotation + 90 * s.turn).mod(360)
                    if (s.marks.isNotEmpty()) PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        val b = p.cropBox
                        for (m in s.marks) { val im = images.getOrPut(m.image) { LosslessFactory.createFromImage(d, markBitmap(m.image) ?: error(tx("İmza bulunamadı", "Signature not found", "No se encontró la firma"))) }
                            val v = m.matrix(b.lowerLeftX.toDouble(), b.lowerLeftY.toDouble(), b.width.toDouble(), b.height.toDouble()).map { it.toFloat() }; cs.drawImage(im, com.tom_roush.pdfbox.util.Matrix(v[0], v[1], v[2], v[3], v[4], v[5])) }
                    }
                }
                d.isAllSecurityToBeRemoved = true
                val tmp = File(out.path + ".tmp"); try { d.save(tmp); check(tmp.renameTo(out)) } finally { tmp.delete() }
            }
        } finally { docs.values.forEach { runCatching { it.close() } } }
    }

    private fun whole(docs: Map<Int, PDDocument>, used: List<Int>, sheets: List<PdfSheet>): Pair<PDDocument, List<PDPage>> {
        val base = docs[used[0]]!!; val from = HashMap<Int, Int>(); from[used[0]] = 0; val merger = PDFMergerUtility()
        for (f in used.drop(1)) { from[f] = base.numberOfPages; merger.appendDocument(base, docs[f]!!) }
        val all = List(base.numberOfPages) { base.getPage(it) }; val want = sheets.map { all[from[it.file]!! + it.page] }
        if (want.indices.any { want[it].cosObject !== all[it].cosObject }) {
            val kids = COSArray(); val root = COSDictionary()
            for (p in want) { bake(p); p.cosObject.setItem(COSName.PARENT, root); kids.add(p.cosObject) } // sayfa ağacı düzleşir; üstten alınan özellikler sayfaya yazılır
            root.setItem(COSName.TYPE, COSName.PAGES); root.setItem(COSName.KIDS, kids); root.setInt(COSName.COUNT, want.size); base.documentCatalog.cosObject.setItem(COSName.PAGES, root)
        }
        return base to want
    }
    private fun bake(p: PDPage) { p.resources?.let { p.resources = it }; val c = p.cropBox; p.mediaBox = p.mediaBox; p.cropBox = c; p.rotation = p.rotation }

    /** Yalnız seçilen sayfalar yeni belgeye geçer. Çıkarılan sayfalara giden bağlantılar kopar ki onların içeriği dosyada kalmasın. */
    private fun picked(docs: Map<Int, PDDocument>, sheets: List<PdfSheet>): Pair<PDDocument, List<PDPage>> {
        val d = PDDocument(); docs.values.first().documentInformation?.let { o -> d.documentInformation = com.tom_roush.pdfbox.pdmodel.PDDocumentInformation().apply { title = o.title; author = o.author; subject = o.subject } }
        val pages = sheets.map { s ->
            val o = docs[s.file]!!.getPage(s.page); val p = d.importPage(o); o.resources?.let { p.resources = it }; p.mediaBox = o.mediaBox; p.cropBox = o.cropBox; p.rotation = o.rotation
            val c = p.cosObject; for (k in listOf("B", "StructParents", "AA", "Tabs")) c.removeItem(COSName.getPDFName(k))
            (c.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.let { old ->
                val keep = COSArray()
                for (i in 0 until old.size()) { val a = COSDictionary(old.getObject(i) as? COSDictionary ?: continue); val kind = a.getNameAsString(COSName.SUBTYPE)
                    if (kind == "Popup") continue
                    if (kind == "Link") { val act = a.getItem(COSName.A).plain() as? COSDictionary; if (act?.getNameAsString(COSName.S) != "URI") continue } else a.removeItem(COSName.A)
                    for (k in listOf("P", "Parent", "Popup", "IRT", "AA", "Dest", "StructParent")) a.removeItem(COSName.getPDFName(k))
                    keep.add(a) }
                c.setItem(COSName.ANNOTS, keep)
            }
            p
        }
        return d to pages
    }
}
