package tr.kitapocr

import java.util.Locale

/** Arayüz dili telefonun (ya da Android 13+ uygulama başına dil ayarının) dilini izler: Türkçe ya da İngilizce. */
val uiTurkish: Boolean get() = Locale.getDefault().language == "tr"

fun tx(tr: String, en: String): String = if (uiTurkish) tr else en

/** Yeni kitabın başlangıç dili; sayfalar okundukça metne göre kendiliğinden düzelir. */
val phoneBookLanguage: String get() = if (uiTurkish) "tr" else "en"
