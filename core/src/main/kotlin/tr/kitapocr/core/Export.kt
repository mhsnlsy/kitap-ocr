package tr.kitapocr.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class BookMeta(
    val title: String,
    val author: String = "",
    val publisher: String = "",
    val year: String = "",
    val language: String = "tr",
    val identifier: String = "urn:uuid:" + java.util.UUID.randomUUID(),
    val description: String = "",
)

/**
 * Dışa aktarılacak tek sayfa. [image] orijinal sayfa görüntüsünü (JPEG veya PNG baytları) HİÇ DEĞİŞTİRMEDEN verir;
 * [words] OCR (varsa elle düzeltilmiş) kelime kutularıdır.
 */
class ExportPage(
    val index: Int,
    val widthPx: Int,
    val heightPx: Int,
    val imageExt: String,
    val words: List<WordBox>,
    val text: String,
    val image: () -> ByteArray,
)

internal fun xmlEscape(s: String): String {
    val sb = StringBuilder(s.length + 8)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '&' -> sb.append("&amp;"); c == '<' -> sb.append("&lt;"); c == '>' -> sb.append("&gt;"); c == '"' -> sb.append("&quot;")
            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> { sb.append(c).append(s[i + 1]); i++ }
            c.isSurrogate() || c == '\uFFFE' || c == '\uFFFF' -> Unit // XML'de geçersiz
            c.code >= 32 || c == '\n' || c == '\t' -> sb.append(c)
        }
        i++
    }
    return sb.toString()
}

/** dc:date yalnızca geçerli bir yıl ya da tarihse yazılır (EPUBCheck uyarısını önler). */
internal fun validDate(y: String): String? = Regex("^[0-9]{4}(-[0-9]{2}(-[0-9]{2})?)?$").find(y.trim())?.value

internal fun ZipOutputStream.putStored(name: String, data: ByteArray) {
    val e = ZipEntry(name)
    e.method = ZipEntry.STORED
    e.size = data.size.toLong(); e.compressedSize = data.size.toLong()
    val crc = CRC32(); crc.update(data); e.crc = crc.value
    putNextEntry(e); write(data); closeEntry()
}

internal fun ZipOutputStream.putDeflated(name: String, data: ByteArray) {
    putNextEntry(ZipEntry(name)); write(data); closeEntry()
}

object TextExporters {
    fun txt(pages: List<ExportPage>): String = buildString {
        for (p in pages) {
            append("=== Sayfa ").append(p.index + 1).append(" ===\n\n")
            append(p.text.trim()).append("\n\n")
        }
    }

    fun html(meta: BookMeta, pages: List<ExportPage>): String = buildString {
        append("<!DOCTYPE html>\n<html lang=\"").append(xmlEscape(meta.language)).append("\"><head><meta charset=\"utf-8\"/>")
        append("<title>").append(xmlEscape(meta.title)).append("</title>")
        append("<style>body{font-family:Georgia,serif;max-width:42em;margin:2em auto;line-height:1.6}h2{font-size:1em;color:#777;border-top:1px solid #ddd;padding-top:1em}</style></head><body>")
        append("<h1>").append(xmlEscape(meta.title)).append("</h1>")
        if (meta.author.isNotBlank()) append("<p><em>").append(xmlEscape(meta.author)).append("</em></p>")
        for (p in pages) {
            append("<section id=\"s").append(p.index + 1).append("\"><h2>Sayfa ").append(p.index + 1).append("</h2>")
            for (para in p.text.trim().split(Regex("\n{2,}")).filter { it.isNotBlank() })
                append("<p>").append(xmlEscape(para.trim()).replace("\n", "<br/>")).append("</p>")
            append("</section>")
        }
        append("</body></html>")
    }
}

@Serializable
data class JsonPage(
    val sayfa: Int, val goruntuGenislik: Int, val goruntuYukseklik: Int,
    val motor: String, val dil: String, val metin: String, val duzeltilmisMetin: String?,
    val islemSuresiMs: Long, val kelimeler: List<WordBox>,
)

@Serializable
data class JsonBook(val baslik: String, val yazar: String, val yayinevi: String, val yil: String, val dil: String, val sayfalar: List<JsonPage>)

object JsonExporter {
    private val json = Json { prettyPrint = true; encodeDefaults = true }
    fun encode(book: JsonBook): String = json.encodeToString(book)
}

internal fun String.fmt(vararg a: Any): String = String.format(java.util.Locale.ROOT, this, *a)
