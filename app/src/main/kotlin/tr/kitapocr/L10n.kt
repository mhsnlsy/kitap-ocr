package tr.kitapocr

import java.util.Locale

/** Arayüz dili telefonun (ya da Android 13+ uygulama başına dil ayarının) dilini izler: Türkçe, İspanyolca ya da İngilizce. */
val uiTurkish: Boolean get() = Locale.getDefault().language == "tr"
val uiSpanish: Boolean get() = Locale.getDefault().language == "es"

fun tx(tr: String, en: String, es: String): String = if (uiTurkish) tr else if (uiSpanish) es else en

/** Yeni kitabın başlangıç dili; sayfalar okundukça metne göre kendiliğinden düzelir. */
val phoneBookLanguage: String get() = tx("tr", "en", "es")
