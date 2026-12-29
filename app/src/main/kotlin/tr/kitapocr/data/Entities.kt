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
    /** Dil sayfaların metninden kendiliğinden belirlenir; kullanıcı elle seçerse kapanır. */
    @androidx.room.ColumnInfo(defaultValue = "1") val langAuto: Boolean = true,
    val coverPageId: Long? = null,
    /** "Tek sayfa tara" belgesi: kenarları kendiliğinden bulunup kırpılır, çift sayfa sayılmaz. */
    @androidx.room.ColumnInfo(defaultValue = "0") val doc: Boolean = false,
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
    /** Çift sayfadan ayrılan yarının kaynağı; null ise kaynak [originalPath]'tir. Özgün fotoğraf iki yarıda da aynıdır. */
    val basePath: String? = null,
    /** Aynı fotoğraftaki öteki sayfa. */
    val pairId: Long? = null,
    /** Ayrılmadan önceki dönme açısı; birleştirince geri konur. */
    @androidx.room.ColumnInfo(defaultValue = "0") val splitRotation: Int = 0,
    /** Çift sayfa: 0 otomatik, 1 hiç ayırma, 2 kullanıcı ayrılmasını istedi. */
    @androidx.room.ColumnInfo(defaultValue = "0") val spreadMode: Int = 0,
    /** Bu sayfada kıvrık düzeltme ve parmak silme kapalı. */
    @androidx.room.ColumnInfo(defaultValue = "0") val cleanOff: Boolean = false,
    /** Kullanıcıya uyarı (ör. parmak yazıyı kapatıyor). */
    val note: String? = null,
    /** Belgenin köşeleri ([tr.kitapocr.core.Quad.encode], döndürülmüş kaynağa göre). null: belgede kendiliğinden bulunur, kitapta kırpılmaz; "-": hiç kırpma. */
    val crop: String? = null,
    /** Kâğıtta basılı sayfa numarası; atlanan sayfaları bulmak için. */
    val printed: Int? = null,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val statusEnum: PageStatus get() = runCatching { PageStatus.valueOf(status) }.getOrDefault(PageStatus.PENDING)
    val effectiveText: String get() = correctedText ?: ocrText.orEmpty()
}

/** Liste ekranları için hafif görünüm: OCR JSON'u her veritabanı değişiminde yeniden okunmasın (uzun kitapta ekranı yavaşlatıyordu). */
data class PageLite(
    val id: Long, val bookId: Long, val position: Int, val imagePath: String, val status: String,
    val engine: String?, val dupOf: Long?, val updatedAt: Long,
    val basePath: String?, val spreadMode: Int, val cleanOff: Boolean, val note: String?, val printed: Int?,
)

/** Atlanmış görünen sayfalar; [PageLite] boşluktan sonraki sayfadır. Dışa aktarılmayan tekrarlar sayılmaz. */
fun List<PageLite>.gaps(): List<Pair<PageLite, tr.kitapocr.core.PageGap>> {
    val ps = filter { it.dupOf == null }
    return tr.kitapocr.core.PageSequence.gaps(ps.map { it.printed }).map { ps[it.index] to it }
}

data class PageText(val id: Long, val position: Int, val dupOf: Long?, val dupKeep: Boolean, val status: String, val text: String)
