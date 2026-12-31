package tr.kitapocr.core

/** PP-OCR ağlarını çalıştıran motor (Android/JVM: ONNX Runtime Java, iOS: ONNX Runtime C). Diziler kanal-önce (CHW) düzenindedir. */
interface TextNet : AutoCloseable {
    /** Tanıma modelinin sözlüğü (satır başına bir karakter) ve çıktı sınıfı sayısı. */
    val characters: String
    val classes: Int
    /** 1×3×h×w girdi → h·w olasılık. */
    fun detect(data: FloatArray, w: Int, h: Int): FloatArray
    /** 1×3×h×w girdi → adım·[classes] olasılık. */
    fun recognize(data: FloatArray, w: Int, h: Int): FloatArray
}

expect abstract class OutStream() {
    abstract fun write(b: Int)
    open fun write(b: ByteArray)
    open fun write(b: ByteArray, off: Int, len: Int)
    open fun flush()
}

internal expect fun nfc(s: String): String
internal expect fun nanoTime(): Long
internal expect fun utcNow(): String
internal expect fun randomUuid(): String
/** Sıkıştırılmış ham deflate verisi. */
internal expect fun deflate(b: ByteArray): ByteArray
internal expect fun inflate(b: ByteArray, size: Int): ByteArray
internal expect fun parallelFor(n: Int, body: (Int) -> Unit)
internal expect fun <T> locked(lock: Any, block: () -> T): T
/** Sözlüğün her sözcüğü için [f]; sözlük bulunamazsa false. */
internal expect fun forEachLexiconWord(lang: String, f: (String) -> Unit): Boolean

internal fun toRadians(d: Double) = d / 180.0 * kotlin.math.PI
internal fun String.latin1() = ByteArray(length) { this[it].code.let { c -> if (c < 256) c else 63 }.toByte() }

/** Yerelden bağımsız, iki ondalıklı yazım (yarımlar yukarı). */
internal fun fixed2(v: Double): String {
    val n = kotlin.math.floor(kotlin.math.abs(v) * 100 + 0.5 + 1e-9).toLong()
    return (if (v < 0 && n > 0) "-" else "") + (n / 100) + "." + (n % 100).toString().padStart(2, '0')
}

/** Kullanılan printf alt kümesi: %s, %d, %0Nd, %0NX. */
internal fun String.fmt(vararg a: Any): String {
    var k = 0
    return Regex("%(0(\\d+))?([sdX])").replace(this) { m ->
        val v = a[k++]; val w = m.groupValues[2].toIntOrNull() ?: 0
        when (m.groupValues[3]) { "X" -> (v as Number).toLong().toString(16).uppercase().padStart(w, '0'); "d" -> v.toString().padStart(w, '0'); else -> v.toString() }
    }
}

/** Bellekte büyüyen bayt dizisi. */
class ByteBuf : OutStream() {
    private var b = ByteArray(1024); var size = 0; private set
    private fun need(n: Int) { if (size + n > b.size) b = b.copyOf(maxOf(b.size * 2, size + n)) }
    override fun write(b: Int) { need(1); this.b[size++] = b.toByte() }
    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) { need(len); b.copyInto(this.b, size, off, off + len); size += len }
    fun toByteArray(): ByteArray = b.copyOf(size)
}

/** EPUB için küçük ZIP yazıcı (UTF-8 ad, STORED ve DEFLATE). */
internal class ZipOut(private val out: OutStream) {
    private class E(val name: ByteArray, val method: Int, val crc: Int, val comp: Int, val raw: Int, val off: Long)
    private val list = ArrayList<E>(); private var pos = 0L

    private fun put(v: ByteArray) { out.write(v); pos += v.size }
    private fun le(vararg p: Pair<Long, Int>): ByteArray { val r = ByteBuf(); for ((v, n) in p) for (i in 0 until n) r.write((v ushr (8 * i)).toInt() and 255); return r.toByteArray() }

    private fun entry(name: String, data: ByteArray, body: ByteArray, method: Int) = putRaw(name, method, crc32(data), data.size, body)
    /** Sıkıştırılmış veriyi olduğu gibi yazar. */
    fun putRaw(name: String, method: Int, crc: Int, raw: Int, body: ByteArray) {
        val e = E(name.encodeToByteArray(), method, crc, body.size, raw, pos)
        put(le(0x04034b50L to 4, 20L to 2, 0x800L to 2, method.toLong() to 2, 0L to 2, 0x5A21L to 2, (e.crc.toLong() and 0xFFFFFFFFL) to 4, body.size.toLong() to 4, raw.toLong() to 4, e.name.size.toLong() to 2, 0L to 2))
        put(e.name); put(body); list += e
    }
    fun putStored(name: String, data: ByteArray) = entry(name, data, data, 0)
    fun putDeflated(name: String, data: ByteArray) = entry(name, data, deflate(data), 8)

    fun finish() {
        val start = pos
        for (e in list) {
            put(le(0x02014b50L to 4, 20L to 2, 20L to 2, 0x800L to 2, e.method.toLong() to 2, 0L to 2, 0x5A21L to 2, (e.crc.toLong() and 0xFFFFFFFFL) to 4, e.comp.toLong() to 4, e.raw.toLong() to 4, e.name.size.toLong() to 2, 0L to 2, 0L to 2, 0L to 2, 0L to 2, 0L to 4, e.off to 4)); put(e.name)
        }
        put(le(0x06054b50L to 4, 0L to 2, 0L to 2, list.size.toLong() to 2, list.size.toLong() to 2, (pos - start) to 4, start to 4, 0L to 2)); out.flush()
    }

    companion object {
        private val T = IntArray(256) { var c = it; repeat(8) { _ -> c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }; c }
        fun crc32(b: ByteArray): Int { var c = -1; for (x in b) c = T[(c xor x.toInt()) and 255] xor (c ushr 8); return c.inv() }
    }
}
