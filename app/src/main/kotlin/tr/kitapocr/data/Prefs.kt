package tr.kitapocr.data

import tr.kitapocr.tx
import android.content.Context
import androidx.core.content.edit

enum class EngineChoice(private val tr: String, private val en: String = tr, private val es: String = en) {
    PADDLE("PaddleOCR (PP-OCRv6)"),
    TESSERACT("Tesseract 5"),
    HYBRID("Karma (Tesseract + PaddleOCR)", "Hybrid (Tesseract + PaddleOCR)", "Híbrido (Tesseract + PaddleOCR)");
    val label: String get() = tx(tr, en, es)
}

/** Kullanıcı ayarları (yalnızca cihazda saklanır). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("kitapocr", Context.MODE_PRIVATE)

    var engine: EngineChoice
        get() = runCatching { EngineChoice.valueOf(sp.getString("engine", null)!!) }.getOrDefault(EngineChoice.HYBRID)
        set(v) = sp.edit { putString("engine", v.name) }
    var tessBest: Boolean
        get() = sp.getBoolean("tessBest", true); set(v) = sp.edit { putBoolean("tessBest", v) }
    var preGray: Boolean get() = sp.getBoolean("preGray", false); set(v) = sp.edit { putBoolean("preGray", v) }
    var preContrast: Boolean get() = sp.getBoolean("preContrast", false); set(v) = sp.edit { putBoolean("preContrast", v) }
    var preDenoise: Boolean get() = sp.getBoolean("preDenoise", false); set(v) = sp.edit { putBoolean("preDenoise", v) }
    var preDeskew: Boolean get() = sp.getBoolean("preDeskew", false); set(v) = sp.edit { putBoolean("preDeskew", v) }
    var preAdaptive: Boolean get() = sp.getBoolean("preAdaptive", false); set(v) = sp.edit { putBoolean("preAdaptive", v) }
    /** 0 = serin (2 iş parçacığı), 1 = dengeli, 2 = hızlı (tüm çekirdekler) */
    var performance: Int get() = sp.getInt("performance", 1); set(v) = sp.edit { putInt("performance", v) }
    var maxSide: Int get() = sp.getInt("maxSide", 2800); set(v) = sp.edit { putInt("maxSide", v) }
    /** Düşük güven işareti. Motor güveni doğruluk değildir; doğru okunan sözcükler de 0,6–0,85 alabilir. */
    var lowConf: Float get() = sp.getFloat("lowConf", 0.6f); set(v) = sp.edit { putFloat("lowConf", v) }
    var autoOrient: Boolean get() = sp.getBoolean("autoOrient", true); set(v) = sp.edit { putBoolean("autoOrient", v) }
    var splitSpread: Boolean get() = sp.getBoolean("splitSpread", true); set(v) = sp.edit { putBoolean("splitSpread", v) }
    var flatten: Boolean get() = sp.getBoolean("flatten", true); set(v) = sp.edit { putBoolean("flatten", v) }
    /** Kenardan görünen komşu sayfanın yazısını atar. */
    var dropNeighbour: Boolean get() = sp.getBoolean("dropNeighbour", true); set(v) = sp.edit { putBoolean("dropNeighbour", v) }
    var removeFinger: Boolean get() = sp.getBoolean("removeFinger", true); set(v) = sp.edit { putBoolean("removeFinger", v) }
    var stripPageNumbers: Boolean get() = sp.getBoolean("stripPageNumbers", true); set(v) = sp.edit { putBoolean("stripPageNumbers", v) }
    var dark: Int get() = sp.getInt("dark", 0); set(v) = sp.edit { putInt("dark", v) } // 0 sistem, 1 açık, 2 koyu (AMOLED)

    /** Kullanıcının "Eksik değil" dediği boşluklar. */
    fun gapHidden(book: Long, key: String) = sp.getStringSet("gaps_$book", null)?.contains(key) == true
    fun hideGap(book: Long, key: String) = sp.edit { putStringSet("gaps_$book", sp.getStringSet("gaps_$book", null).orEmpty() + key) }

    fun anyPreprocessing() = preGray || preContrast || preDenoise || preDeskew || preAdaptive

    fun threads(): Int {
        val n = Runtime.getRuntime().availableProcessors()
        return when (performance) { 0 -> 2; 2 -> n.coerceAtLeast(2); else -> (n / 2).coerceIn(2, 4) }
    }
}
