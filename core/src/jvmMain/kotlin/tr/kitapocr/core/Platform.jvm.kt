package tr.kitapocr.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.FloatBuffer
import java.util.zip.GZIPInputStream

actual typealias OutStream = java.io.OutputStream

internal actual fun nfc(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)
internal actual fun nanoTime(): Long = System.nanoTime()
internal actual fun utcNow(): String = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
internal actual fun randomUuid(): String = java.util.UUID.randomUUID().toString()
internal actual fun parallelFor(n: Int, body: (Int) -> Unit) = java.util.stream.IntStream.range(0, n).parallel().forEach { body(it) }
internal actual fun <T> locked(lock: Any, block: () -> T): T = synchronized(lock) { block() }
internal actual fun deflate(b: ByteArray): ByteArray {
    val d = java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true); d.setInput(b); d.finish()
    val o = java.io.ByteArrayOutputStream(); val t = ByteArray(1 shl 15); while (!d.finished()) o.write(t, 0, d.deflate(t)); d.end(); return o.toByteArray()
}
internal actual fun inflate(b: ByteArray, size: Int): ByteArray {
    val i = java.util.zip.Inflater(true); try { i.setInput(b); val o = ByteArray(size); var n = 0; while (n < size) { val k = i.inflate(o, n, size - n); if (k == 0) break; n += k }; if (n != size) throw EpubError("bozuk"); return o } catch (e: java.util.zip.DataFormatException) { throw EpubError("bozuk") } finally { i.end() }
}
class FileSource(private val f: java.io.RandomAccessFile) : ByteSource, AutoCloseable {
    constructor(f: java.io.File) : this(java.io.RandomAccessFile(f, "r"))
    override val size: Long get() = f.length()
    @Synchronized override fun read(at: Long, n: Int): ByteArray { if (at < 0 || n < 0 || at + n > f.length()) throw EpubError("bozuk"); val b = ByteArray(n); f.seek(at); f.readFully(b); return b }
    override fun close() = f.close()
}
private val slot = ThreadLocal<String?>()
internal actual fun langSlot(): String? = slot.get()
internal actual fun setLangSlot(v: String?) = slot.set(v)
internal actual fun forEachLexiconWord(lang: String, f: (String) -> Unit): Boolean {
    val st = Lexicon::class.java.getResourceAsStream("/${lang}_words.txt.gz") ?: return false
    GZIPInputStream(st).bufferedReader(Charsets.UTF_8).useLines { it.forEach(f) }; return true
}

private class OrtNet(detPath: String, recPath: String, threads: Int) : TextNet {
    private val env = OrtEnvironment.getEnvironment()
    private val det: OrtSession; private val rec: OrtSession
    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads); setInterOpNumThreads(1); setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(false); setCPUArenaAllocator(false)
        }
        det = env.createSession(detPath, opts); rec = env.createSession(recPath, opts)
    }
    override val characters: String = rec.metadata.customMetadata["character"] ?: error("rec modelinde karakter sözlüğü yok")
    override val classes: Int = (rec.outputInfo.values.first().info as TensorInfo).shape.last().toInt()

    private fun run(s: OrtSession, data: FloatArray, w: Int, h: Int): FloatArray =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            s.run(mapOf(s.inputNames.first() to t)).use { o -> val b = (o[0] as OnnxTensor).floatBuffer; FloatArray(b.remaining()).also { b.get(it) } }
        }
    override fun detect(data: FloatArray, w: Int, h: Int) = run(det, data, w, h)
    override fun recognize(data: FloatArray, w: Int, h: Int) = run(rec, data, w, h)
    override fun close() { det.close(); rec.close() }
}

fun PaddleOcr(detModelPath: String, recModelPath: String, threads: Int = 4): PaddleOcr = PaddleOcr(OrtNet(detModelPath, recModelPath, threads))
