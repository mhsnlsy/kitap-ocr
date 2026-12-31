@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package tr.kitapocr.core

import kotlinx.cinterop.*
import platform.Foundation.*
import platform.darwin.*
import platform.posix.QOS_CLASS_USER_INITIATED
import platform.posix.memcpy
import platform.zlib.*

actual abstract class OutStream actual constructor() {
    actual abstract fun write(b: Int)
    actual open fun write(b: ByteArray) = write(b, 0, b.size)
    actual open fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) write(b[i].toInt()) }
    actual open fun flush() {}
}

@Suppress("CAST_NEVER_SUCCEEDS")
internal actual fun nfc(s: String): String = (s as NSString).precomposedStringWithCanonicalMapping
internal actual fun nanoTime(): Long = (NSProcessInfo.processInfo.systemUptime * 1e9).toLong()
internal actual fun utcNow(): String = NSISO8601DateFormatter().stringFromDate(NSDate())
internal actual fun randomUuid(): String = NSUUID().UUIDString.lowercase()
internal actual fun <T> locked(lock: Any, block: () -> T): T = block() // kamera karesi tek kuyrukta işlenir
internal actual fun parallelFor(n: Int, body: (Int) -> Unit) {
    val parts = 16; val step = (n + parts - 1) / parts
    dispatch_apply(parts.convert(), dispatch_get_global_queue(QOS_CLASS_USER_INITIATED.convert(), 0u)) { p ->
        val a = p.toInt() * step; for (i in a until minOf(n, a + step)) body(i)
    }
}
internal actual fun deflate(b: ByteArray): ByteArray = memScoped {
    val z = alloc<z_stream>(); z.zalloc = null; z.zfree = null; z.opaque = null
    check(deflateInit2_(z.ptr, Z_DEFAULT_COMPRESSION, Z_DEFLATED, -15, 8, Z_DEFAULT_STRATEGY, zlibVersion()?.toKString(), sizeOf<z_stream>().toInt()) == Z_OK)
    val out = ByteArray(deflateBound(z.ptr, b.size.convert()).toInt() + 16)
    val src = if (b.isEmpty()) ByteArray(1) else b
    val n = src.usePinned { i -> out.usePinned { o ->
        z.next_in = i.addressOf(0).reinterpret(); z.avail_in = b.size.convert(); z.next_out = o.addressOf(0).reinterpret(); z.avail_out = out.size.convert()
        check(deflate(z.ptr, Z_FINISH) == Z_STREAM_END); z.total_out.toInt()
    } }
    deflateEnd(z.ptr); out.copyOf(n)
}
internal actual fun inflate(b: ByteArray, size: Int): ByteArray = memScoped {
    val z = alloc<z_stream>(); z.zalloc = null; z.zfree = null; z.opaque = null; if (size == 0) return@memScoped ByteArray(0); if (b.isEmpty()) throw EpubError("bozuk")
    check(inflateInit2_(z.ptr, -15, zlibVersion()?.toKString(), sizeOf<z_stream>().toInt()) == Z_OK)
    val out = ByteArray(size); val n = b.usePinned { i -> out.usePinned { o ->
        z.next_in = i.addressOf(0).reinterpret(); z.avail_in = b.size.convert(); z.next_out = o.addressOf(0).reinterpret(); z.avail_out = size.convert(); inflate(z.ptr, Z_FINISH); z.total_out.toInt() } }
    inflateEnd(z.ptr); if (n != size) throw EpubError("bozuk"); out
}
class FileSource(path: String) : ByteSource {
    private val f = platform.posix.fopen(path, "rb") ?: throw EpubError("bozuk")
    override val size: Long
    init { platform.posix.fseek(f, 0, platform.posix.SEEK_END); size = platform.posix.ftell(f) }
    override fun read(at: Long, n: Int): ByteArray { if (at < 0 || n < 0 || at + n > size) throw EpubError("bozuk"); val b = ByteArray(n); if (n == 0) return b; platform.posix.fseek(f, at, platform.posix.SEEK_SET); val k = b.usePinned { platform.posix.fread(it.addressOf(0), 1u, n.convert(), f) }; if (k.toInt() != n) throw EpubError("bozuk"); return b }
    fun close() { platform.posix.fclose(f) }
}
@kotlin.native.concurrent.ThreadLocal
private object Slot { var v: String? = null }
internal actual fun langSlot(): String? = Slot.v
internal actual fun setLangSlot(v: String?) { Slot.v = v }
internal actual fun forEachLexiconWord(lang: String, f: (String) -> Unit): Boolean {
    val path = NSBundle.mainBundle.pathForResource("${lang}_words", "txt") ?: IosCore.lexiconDir?.let { "$it/${lang}_words.txt" } ?: return false
    val d = NSData.dataWithContentsOfFile(path)?.toBytes() ?: return false
    var a = 0; for (i in d.indices) if (d[i] == 10.toByte()) { f(d.decodeToString(a, i).trimEnd('\r')); a = i + 1 }
    if (a < d.size) f(d.decodeToString(a, d.size)); return true
}

fun NSData.toBytes(): ByteArray { val n = length.toInt(); val r = ByteArray(n); if (n > 0) r.usePinned { memcpy(it.addressOf(0), bytes, length) }; return r }
fun ByteArray.toData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }
