package tr.kitapocr.export

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import tr.kitapocr.core.EpubBook
import tr.kitapocr.core.EpubError
import tr.kitapocr.core.EpubFile
import tr.kitapocr.core.EpubState
import tr.kitapocr.core.FileSource
import tr.kitapocr.ocr.BitmapIo
import tr.kitapocr.tx
import java.io.File

/** Dışarıdan gelen tek EPUB'un düzenlenmesi. Kitabın kopyası ve taslak uygulamanın kendi alanında durur; özgün dosyaya dokunulmaz. */
class EpubTools(private val ctx: Context) {
    class Session(val name: String, val book: EpubBook, private val src: FileSource) { fun close() = src.close() }
    private val dir = File(ctx.filesDir, "epub"); private val copy = File(dir, "kitap.epub"); private val draft = File(dir, "taslak.json"); private val title = File(dir, "ad.txt")

    private fun nameOf(u: Uri) = (runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment ?: "EPUB").replace(Regex("\\.epub$", RegexOption.IGNORE_CASE), "")
    /** Yarım kalan düzenlemenin adı; yoksa null. */
    fun pending(): String? = if (copy.exists() && draft.exists()) title.takeIf { it.exists() }?.readText() ?: "EPUB" else null

    fun open(u: Uri): Session {
        val t = File(ctx.filesDir, "epub_yeni"); try { ctx.contentResolver.openInputStream(u)!!.use { i -> t.outputStream().use { i.copyTo(it) } }; start(t, "").close(); clear(); dir.mkdirs(); check(t.renameTo(copy)) } finally { t.delete() }
        val n = nameOf(u); title.writeText(n); return start(copy, n)
    }
    fun resume(): Session = start(copy, pending() ?: "EPUB", EpubState.decode(draft.readText()) ?: EpubState())
    private fun start(f: File, name: String, s: EpubState = EpubState()): Session { val src = FileSource(f); return try { Session(name, EpubFile(src).book(s), src) } catch (e: Throwable) { src.close(); throw IllegalStateException(message(e)) } }
    private fun message(e: Throwable) = when ((e as? EpubError)?.kind) {
        "korumali" -> tx("Bu kitap kopya korumalı; düzenlenemez.", "This book is copy-protected and cannot be edited.", "Este libro está protegido contra copia y no se puede editar.")
        "epub-degil" -> tx("Bu dosya bir EPUB kitabı değil.", "This file is not an EPUB book.", "Este archivo no es un libro EPUB.")
        else -> tx("Kitap açılamadı; dosya bozuk olabilir.", "The book could not be opened; the file may be damaged.", "No se pudo abrir el libro; puede que el archivo esté dañado.") }
    fun save(b: EpubBook) { if (b.state.empty) { draft.delete(); return }; val t = File(dir, "taslak.tmp"); t.writeText(b.state.encode()); check(t.renameTo(draft)) }
    fun clear() { dir.deleteRecursively() }

    fun coverFile(name: String) = File(dir, name)
    /** Seçilen resmi kapak olarak hazırlar; dosya adı. */
    fun addCover(u: Uri, format: String): String { val t = File(dir, "secilen"); try { ctx.contentResolver.openInputStream(u)!!.use { i -> t.outputStream().use { i.copyTo(it) } }; val b = BitmapIo.decodeSampled(t.path, 2200)
        return "kapak_${System.currentTimeMillis()}.$format".also { n -> File(dir, n).outputStream().use { o -> check(b.compress(if (format == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, o)) } } } finally { t.delete() } }

    fun export(b: EpubBook, name: String): File {
        val d = File(ctx.cacheDir, "exports").apply { mkdirs() }; val out = File(d, "$name.epub"); val t = File(d, "$name.tmp")
        try { t.outputStream().buffered().use { o -> b.write(o) { File(dir, it).readBytes() } }; out.delete(); check(t.renameTo(out)) } finally { t.delete() }; return out
    }
}
