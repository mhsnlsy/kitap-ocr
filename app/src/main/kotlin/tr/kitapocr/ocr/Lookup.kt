package tr.kitapocr.ocr

import tr.kitapocr.tx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tr.kitapocr.core.BookInfo
import tr.kitapocr.core.BookLookup
import tr.kitapocr.data.BookEntity
import java.net.HttpURLConnection
import java.net.URL

/** ISBN ile çevrimiçi kitap bilgisi getirir (yalnızca ISBN gönderilir). İnternet yoksa null döner. */
object Lookup {
    suspend fun fetch(isbn: String): BookInfo? = withContext(Dispatchers.IO) {
        get(BookLookup.googleUrl(isbn))?.let { BookLookup.parseGoogle(it, isbn) }
            ?: get(BookLookup.openLibraryUrl(isbn))?.let { BookLookup.parseOpenLibrary(it) }
    }

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "KitapOCR/1.4")
        try { if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null } finally { c.disconnect() }
    } catch (_: Exception) { null }
}

/** Yalnızca boş (ya da varsayılan) alanları doldurur; kullanıcının yazdıklarını ezmez. */
fun BookEntity.fillFrom(i: BookInfo) = copy(
    title = if (title.isBlank() || title in setOf(tx("Adsız kitap", "Untitled book", "Libro sin título"), tx("Yeni kitap", "New book", "Libro nuevo"))) i.title else title,
    author = author.ifBlank { i.author },
    publisher = publisher.ifBlank { i.publisher },
    year = year.ifBlank { i.year },
)
