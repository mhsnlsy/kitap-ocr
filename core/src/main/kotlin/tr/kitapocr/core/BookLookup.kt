package tr.kitapocr.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** ISBN ile çevrimiçi bulunan kitap bilgisi. */
data class BookInfo(val title: String, val author: String, val publisher: String, val year: String, val language: String = "")

/** Google Books ve Open Library yanıtlarını ayrıştırır (ağ erişimi uygulama katmanındadır). */
object BookLookup {
    fun googleUrl(isbn: String) = "https://www.googleapis.com/books/v1/volumes?q=isbn:$isbn&maxResults=1"
    fun openLibraryUrl(isbn: String) = "https://openlibrary.org/api/books?bibkeys=ISBN:$isbn&format=json&jscmd=data"

    private fun JsonElement?.str(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
    private fun year(s: String) = Regex("(1[0-9]{3}|20[0-9]{2})").find(s)?.value.orEmpty()
    private fun join(title: String, sub: String) = if (sub.isBlank() || title.contains(sub, true)) title else "$title: $sub"

    /** [isbn] verilirse ve yanıt ISBN listesi içeriyorsa eşleşmeyen kitap reddedilir (Google bazen ilgisiz sonuç döndürür). */
    fun parseGoogle(json: String, isbn: String? = null): BookInfo? = runCatching {
        val v = Json.parseToJsonElement(json).obj()?.get("items").arr()?.firstOrNull().obj()?.get("volumeInfo").obj() ?: return null
        val title = v["title"].str()
        if (title.isBlank()) return null
        val ids = v["industryIdentifiers"].arr()?.mapNotNull { Isbn.normalize(it.obj()?.get("identifier").str()) }.orEmpty()
        if (isbn != null && ids.isNotEmpty() && Isbn.normalize(isbn) !in ids) return null
        BookInfo(join(title, v["subtitle"].str()), v["authors"].arr()?.map { it.str() }?.filter { it.isNotBlank() }?.joinToString(", ").orEmpty(),
            v["publisher"].str(), year(v["publishedDate"].str()), v["language"].str())
    }.getOrNull()

    fun parseOpenLibrary(json: String): BookInfo? = runCatching {
        val v = Json.parseToJsonElement(json).obj()?.values?.firstOrNull().obj() ?: return null
        val title = v["title"].str()
        if (title.isBlank()) return null
        BookInfo(join(title, v["subtitle"].str()), v["authors"].arr()?.map { it.obj()?.get("name").str() }?.filter { it.isNotBlank() }?.joinToString(", ").orEmpty(),
            v["publishers"].arr()?.firstOrNull().obj()?.get("name").str(), year(v["publish_date"].str()))
    }.getOrNull()
}
