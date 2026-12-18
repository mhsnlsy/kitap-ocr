package tr.kitapocr.ocr

/** Tesseract 5.5 (LSTM) JNI köprüsü; libkitapocr_tess.so içinde derlenir. */
object TessNative {
    init { System.loadLibrary("kitapocr_tess") }
    @JvmStatic external fun create(dataPath: String, lang: String): Long
    @JvmStatic external fun destroy(handle: Long)
    /** [pixels]: 1 (gri) veya 3 (RGB) kanallı, satır satır ham baytlar. */
    @JvmStatic external fun recognize(handle: Long, pixels: ByteArray, w: Int, h: Int, channels: Int, psm: Int, dpi: Int): String
}
