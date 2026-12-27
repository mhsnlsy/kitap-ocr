package tr.kitapocr.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String = "",
    val publisher: String = "",
    val year: String = "",
    val isbn: String = "",
    val language: String = "tr",
    val coverPageId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class PageStatus { PENDING, RUNNING, DONE, ERROR }

/**
 * Bir kitap sayfası.
 * - [originalPath]: içe aktarılan orijinal dosya; ASLA değiştirilmez.
 * - [imagePath]: sayfanın güncel görüntüsü. Döndürme gerekmiyorsa orijinalle aynıdır; aksi hâlde ayrı bir türev dosyadır.
 * - [processedPath]: OCR için üretilen ön işlenmiş türev (isteğe bağlı).
 * - [ocrJson]: OCR sonucu (kelime kutuları normalize koordinatlarla), görüntüden bağımsız veri katmanı.
 * - [correctedText]: elle düzeltilmiş metin; yeniden OCR bunu silmez.
 */
@Entity(tableName = "pages")
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val position: Int,
    val originalPath: String,
    val imagePath: String,
    val processedPath: String? = null,
    val width: Int,
    val height: Int,
    val rotation: Int = 0,
    val status: String = PageStatus.PENDING.name,
    val engine: String? = null,
    val language: String = "tur",
    val ocrJson: String? = null,
    val ocrText: String? = null,
    val correctedText: String? = null,
    val durationMs: Long = 0,
    val meanConf: Float = 0f,
    val wordCount: Int = 0,
    val error: String? = null,
    /** Önceki bir sayfanın tekrarıysa o sayfanın kimliği; tekrarlar dışa aktarılmaz. */
    val dupOf: Long? = null,
    /** Kullanıcı "Tekrar değil, dahil et" dedi: yeniden OCR, düzeltme ya da taşıma bu kararı değiştirmez. */
    @androidx.room.ColumnInfo(defaultValue = "0") val dupKeep: Boolean = false,
    /** Kullanıcı sayfayı elle döndürdü: otomatik yön denetimi artık karışmaz. */
    @androidx.room.ColumnInfo(defaultValue = "0") val orientFixed: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val statusEnum: PageStatus get() = runCatching { PageStatus.valueOf(status) }.getOrDefault(PageStatus.PENDING)
    val effectiveText: String get() = correctedText ?: ocrText.orEmpty()
}

/** Liste ekranları için hafif görünüm: OCR JSON'u her veritabanı değişiminde yeniden okunmasın (uzun kitapta ekranı yavaşlatıyordu). */
data class PageLite(
    val id: Long, val bookId: Long, val position: Int, val imagePath: String, val status: String,
    val engine: String?, val dupOf: Long?, val updatedAt: Long,
)

data class PageText(val id: Long, val position: Int, val dupOf: Long?, val dupKeep: Boolean, val status: String, val text: String)
