package tr.kitapocr.core

/** Rastgele okunan dosya; büyük kitaplar belleğe tümüyle alınmaz. */
interface ByteSource { val size: Long; fun read(at: Long, n: Int): ByteArray }

internal class ZipEntry(val name: String, val method: Int, val crc: Int, val comp: Int, val raw: Int, val at: Long)

/** ZIP okuyucu: merkez dizinden; sıkıştırılmış veri olduğu gibi de alınabilir. */
internal class ZipIn(private val src: ByteSource) {
    val entries: List<ZipEntry>
    private fun ByteArray.u(i: Int, n: Int): Long { var v = 0L; for (k in n - 1 downTo 0) v = (v shl 8) or (this[i + k].toLong() and 255); return v }
    init {
        val n = minOf(src.size, 66_000L).toInt(); val t = src.read(src.size - n, n); var e = t.size - 22
        while (e >= 0 && t.u(e, 4) != 0x06054b50L) e--
        if (e < 0) throw EpubError("bozuk")
        val count = t.u(e + 10, 2).toInt(); val len = t.u(e + 12, 4); val off = t.u(e + 16, 4)
        if (len >= src.size || off + len > src.size || count == 0xFFFF) throw EpubError("bozuk")
        val d = src.read(off, len.toInt()); var p = 0; val out = ArrayList<ZipEntry>(count)
        repeat(count) {
            if (p + 46 > d.size || d.u(p, 4) != 0x02014b50L) throw EpubError("bozuk")
            val nl = d.u(p + 28, 2).toInt(); val name = d.decodeToString(p + 46, p + 46 + nl)
            if (d.u(p + 8, 2).toInt() and 1 != 0) throw EpubError("korumali")
            if (!name.endsWith("/")) out += ZipEntry(name, d.u(p + 10, 2).toInt(), d.u(p + 16, 4).toInt(), d.u(p + 20, 4).toInt(), d.u(p + 24, 4).toInt(), d.u(p + 42, 4))
            p += 46 + nl + d.u(p + 30, 2).toInt() + d.u(p + 32, 2).toInt()
        }
        entries = out
    }
    fun raw(e: ZipEntry): ByteArray { val h = src.read(e.at, 30); if (h.u(0, 4) != 0x04034b50L) throw EpubError("bozuk"); return src.read(e.at + 30 + h.u(26, 2) + h.u(28, 2), e.comp) }
    fun bytes(e: ZipEntry): ByteArray { val b = raw(e); val r = when (e.method) { 0 -> b; 8 -> inflate(b, e.raw); else -> throw EpubError("bozuk") }; if (ZipOut.crc32(r) != e.crc) throw EpubError("bozuk"); return r }
}
