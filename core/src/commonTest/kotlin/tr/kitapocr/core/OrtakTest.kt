package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** JVM'de ve iPhone'da aynı çalışması gereken davranışlar (düzenli ifadeler, yazım biçimi, ZIP, Türkçe harfler). */
class OrtakTest {
    @Test fun bicim() {
        assertEquals("page0007.xhtml 7", "page%04d.xhtml %d".fmt(7, 7)); assertEquals("<0A> <011F>", "<%02X> <%04X>".fmt(10, 'ğ'.code))
        assertEquals("12.35", fixed2(12.345)); assertEquals("-0.50", fixed2(-0.5)); assertEquals("0.00", fixed2(-0.001)); assertEquals(0xCBF43926.toInt(), ZipOut.crc32("123456789".encodeToByteArray()))
    }
    @Test fun turkce() {
        assertEquals("ığdır iğne", Lexicon.lower("IĞDIR İĞNE")); assertEquals("şimdi", TurkishText.fix("s\u0327imdi")); assertEquals("9789750719387", Isbn.normalize("ISBN-13: 978-975-07-1938-7"))
    }
    @Test fun tire() {
        assertEquals("yanlış sunulduğunu belirtecek", Dehyphenate.apply("yanlış sunul-\nduğunu belirtecek").replace('\n', ' '))
        assertEquals(listOf("Metin sunulduğunu,", "gösterir."), Dehyphenate.joinAcrossPages(listOf("Metin sunul-", "duğunu, gösterir.")).map { it.trim() })
    }
    @Test fun epub() {
        fun sayfa(vararg s: String): SourcePage { val w = ArrayList<WordBox>()
            s.forEachIndexed { i, l -> l.split(' ').let { k -> k.forEachIndexed { j, t -> w += WordBox(t, .1f + .8f * j / k.size, .1f + .03f * i, .8f / k.size * .9f, .02f, .95f, i, 0) } } }; return SourcePage(w, w.toPlainText(), 1000, 1500) }
        val g = "Bu sayfada anlatılan olaylar İstanbul tarihinin önemli dönemlerinden birine aittir ve kentin"
        val b = BookCompiler.compile(BookMeta("Deneme", identifier = "urn:x"), listOf(sayfa("BİRİNCİ BÖLÜM", g, g, g), sayfa(g, g, "sokaklarında geçer."), sayfa(g, g, g)))
        assertTrue(b.sections.isNotEmpty()); val o = ByteBuf(); EpubWriter.writeText(o, b); val d = o.toByteArray()
        assertEquals("PK", d.decodeToString(0, 2)); assertTrue(d.decodeToString(30, 58).contains("mimetype")); assertTrue(d.size > 2000)
    }

    /** iPhone'un düzenli ifade motoru farklıdır: her kalıp orada da derlenmeli ve aynı eşleşmeli. */
    @Test fun kaliplar() {
        val bad = ArrayList<String>()
        fun k(p: String, vararg io: Pair<String, String?>) { try { val r = Regex(p); for ((i, o) in io) { val f = r.find(i)?.value; if (f != o) bad += "$p | $i -> $f" } } catch (e: Throwable) { bad += "$p DERLENMEDI ${e.message}" } }
        k("^(.*?)(?:[.\\u2026\\u00B7\\u2022_]{2,}\\s*|\\s+)([0-9]{1,4}|[ivxl]{1,7})[.,]?$", "Önsöz ..... 7" to "Önsöz ..... 7", "Giriş xi" to "Giriş xi", "Giriş" to null)
        k("[.\\u2026\\u00B7\\u2022_\\-\\u2013\\u2014,:;'\u2019~*]+", "a…–—b" to "…–—")
        k("(?<= )[.\u2026\u00B7\u2022_,]+(?=[0-9]{1,4}$)", "Giriş ..12" to "..")
        k("^(?:([0-9]{1,4})\\b\\W*(.*\\p{L}.*)|(.*\\p{L}.*?)\\W*\\b([0-9]{1,4}))$", "12 İşgal Yılları" to "12 İşgal Yılları", "Şehir ğ 45" to "Şehir ğ 45")
        k("(?<=\\p{L}[.,;:!?…\"”»)\\]'’]{0,3})2(?![0-9\\p{L}])", "kağıt.2 son" to "2", "a.25" to null)
        k("(?<=[12][0-9]{3}[.,;:)])3(?![0-9\\p{L}])", "1919.3" to "3")
        k("(?<=\\p{L}[.,;:]?)['’”\"/°*?](?=\\s|$)", "yıl.* son" to "*")
        k("(?<![\\p{L}\\p{M}])([\\p{L}\\p{M}]{2,})([-\u2010])[ \\t]*\\r?\\n([ \\t]*\\r?\\n)?[ \\t]*(\\p{L}[\\p{L}\\p{M}]*)", "yanlış sunul-\nduğunu gör" to "sunul-\nduğunu")
        k("\\p{L}{3,}|[0-9]{2,}", "ığü 12" to "ığü"); k("[0-9]+|\\b[IVXL]+\\b", "ŞII II" to "II", "İşgal XIV" to "XIV")
        k("^[0-9]{1,4}\\s*[\\u2022\\u00B7|\\u25A0\\u25AA\\u25CF*]\\s*\\p{L}.*$", "12 • İstanbul" to "12 • İstanbul")
        k("^(?:birinci|on(?: \\w+)?) (?:bolum|kisim)(?: .*)?$", "on ucuncu bolum giris" to "on ucuncu bolum giris")
        k("[-–— ]*[0-9]{1,4}[-–— ]*", "— 12 —" to "— 12 —"); k("([0-9])[-\\u2013][ \\t]*\\r?\\n[ \\t]*([0-9])", "12-\n15" to "2-\n1")
        for (f in listOf({ Footnotes.toString() }, { BookCompiler.toString() }, { Dehyphenate.toString() }, { PageNumbers.toString() }, { RunningHeaders.toString() }, { TextSimilarity.toString() }, { Consensus.toString() }))
            try { f() } catch (e: Throwable) { var c: Throwable? = e; while (c != null) { bad += "sınıf: $c"; c = c.cause } }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test fun dipnot() {
        fun sayfa(govde: List<String>, not: List<String>): SourcePage { val w = ArrayList<WordBox>()
            fun satir(l: String, y: Float, h: Float, no: Int, blok: Int) { val k = l.split(' '); var x = .1f; for (t in k) { val g = t.length * h * .62f; w += WordBox(t, x, y, g, h, .95f, no, blok); x += g + h * .3f } }
            govde.forEachIndexed { i, l -> satir(l, .1f + i * .035f, .02f, i, 0) }; not.forEachIndexed { i, l -> satir(l, .8f + i * .022f, .014f, 100 + i, 1) }
            return SourcePage(w, w.toPlainText(), 1000, 1500) }
        val g = "Bu sayfada anlatılan olaylar İstanbul tarihinin önemli dönemlerinden"
        val b = BookCompiler.compile(BookMeta("Deneme", identifier = "urn:x"), listOf(
            sayfa(listOf(g, "birine aittir.1 Kentin sokaklarında yaşayan insanların gündelik", g, g, "hayatını anlatır.2 Belgeler çoktur ve sonrası da böyledir.", g, g), listOf("1 Bkz. Criss, İşgal Altında İstanbul, s. 45.", "2 BOA, Dahiliye Nezareti, dosya 12.")),
            sayfa(listOf(g, "— Evet, dedi yaşlı adam ve sustu.", g, g, g), emptyList())))
        assertEquals(listOf("Bkz. Criss, İşgal Altında İstanbul, s. 45.", "BOA, Dahiliye Nezareti, dosya 12."), b.notes.map { it.text })
        val o = StringBuilder(); EpubWriter.writeText(object : OutStream() { override fun write(b: Int) {}
            override fun write(b: ByteArray) {}
            override fun write(b: ByteArray, off: Int, len: Int) {} }, b)
        for (s in b.sections) for (x in s.blocks) o.append(if (x is Block.Para) x.pieces.joinToString("") { it.text } else "").append('\n')
        assertTrue("— Evet, dedi" in o, o.toString()); assertEquals(2, o.count { Footnotes.isMark(it) }, o.toString())
    }

    @Test fun ingilizce() = BookLang.with("en") {
        if (!Lexicon.available) return@with // iPhone çekirdek testinde sözlük dosyası yok
        assertTrue(Lexicon.contains("Understanding")); assertTrue(Lexicon.contains("INDIVIDUAL")); assertTrue(!Lexicon.contains("yazılmış"))
        assertEquals("the understanding of a well-known man", Dehyphenate.apply("the under-\nstanding of a well-\nknown man"))
        assertEquals("for frying potatoes", Dehyphenate.apply("for fry.\ning potatoes")); assertEquals("the end.\nand then", Dehyphenate.apply("the end.\nand then"))
        assertEquals("twentieth-century", Dehyphenate.join("twentieth", '-', "century"))
        fun w(t: String) = WordBox(t, .1f, .1f, .1f, .02f, .9f)
        assertEquals("with It café Istanbul", Consensus.repairAll(listOf(w("wıth"), w("It"), w("café"), w("Istanbul"))).joinToString(" ") { it.text })
    }
    @Test fun ispanyolca() = BookLang.with("es") {
        assertEquals("Índice", SectionKind.TOC.label)
        if (!Lexicon.available) return@with // iPhone çekirdek testinde sözlük dosyası yok
        for (w in listOf("corazón", "Niños", "HABÍAMOS", "vergüenza", "pingüino", "leyéndolo")) assertTrue(Lexicon.contains(w), w)
        fun r(vararg t: String) = Consensus.repairAll(t.map { WordBox(it, .1f, .1f, .1f, .02f, .9f) }).joinToString(" ") { it.text }
        assertEquals("corazón señor vergüenza también está Estambul", r("corazon", "senor", "verguenza", "tambıén", "está", "Estambul"))
        assertEquals("esta esté ano año", r("esta", "esté", "ano", "año"))   // sözlükte olana dokunulmaz
        assertEquals("los habitantes del puerto teórico-práctico", Dehyphenate.apply("los habi-\ntantes del puerto teórico-\npráctico"))
    }
    @Test fun ispanyolcaKitap() {
        fun pg(vararg ls: String) = SourcePage(ls.flatMapIndexed { i, l -> l.split(' ').mapIndexed { j, w -> WordBox(w, .1f + j * .08f, if (i == 0) .06f else .12f + i * .03f, .07f, if (i == 0) .035f else .02f, .95f, line = i, block = if (i == 0) 0 else 1) } }, ls.joinToString("\n"), 1200, 1800)
        val b = BookCompiler.compile(BookMeta("El puerto", "Ana Ruiz", "", "", "es"), listOf(
            pg("ÍNDICE", "Prólogo 7", "Capítulo primero 9", "Capítulo segundo 21", "Bibliografía 40"),
            pg("PRÓLOGO", "El autor escribió estas páginas durante el invierno,", "cuando los barcos ya no salían del puerto."),
            pg("CAPÍTULO PRIMERO", "La ciudad despertó con la niebla y nadie abrió", "las ventanas hasta el mediodía.")))
        assertTrue(b.sections.any { it.kind == SectionKind.TOC }); val t = b.sections.map { it.title }
        assertTrue("Prólogo" in t, t.toString()); assertTrue(t.any { it.uppercase().startsWith("CAPÍTULO PRIMERO") }, t.toString())
    }
    @Test fun dilTanima() {
        assertEquals("es", BookLang.detect("En el invierno de 1919 la vida diaria del puerto cambió por completo y los pasajeros eran registrados sin explicación por los guardias, pero nadie protestaba."))
        assertEquals(null, BookLang.detect("No inverno de 1919 a vida diária do porto mudou por completo e os passageiros eram revistados sem explicação pelos guardas, mas ninguém protestava em voz alta."))
        assertEquals(null, BookLang.detect("Nell'inverno del 1919 la vita quotidiana del porto cambiò completamente e i passeggeri venivano perquisiti con una scusa qualunque dalle guardie, ma nessuno protestava."))
        assertEquals("es", BookLang.of("spa")); assertEquals("es", BookLang.of("es-MX")); assertEquals("spa", BookLang.tesseract("es")); assertEquals("es", Isbn.language("978-84-376-0494-7"))
        assertEquals("en", BookLang.detect("In the winter of 1919 the daily life of the port changed beyond recognition and passengers were searched without explanation by the guards."))
        assertEquals("tr", BookLang.detect("Limana giren her geminin yükü ayrıntılı olarak kayda geçiriliyordu ve bu kayıtlar daha sonra bir depoda saklandı; ancak çok azı bugüne kadar geldi, çünkü bir yangın çıktı."))
        assertEquals("en", BookLang.detect("Dusner phonology is allowing a word to phonologically consist of monosyllable, disyllable, and the polysyllable up to six syllables. /ki/ [ki] small /snontu/ [snon.tu] person /ripyor/ in law /yaprok/ [jap.rok] forget /embreva/ water /watako/ strong /riveu/ sorry /amrokep/ octopus /apai/ bow"))
        assertEquals(null, BookLang.detect("The end of it")); assertEquals("tr", BookLang.current)
        assertEquals("en", BookLang.majority("tr", listOf("tur" to 50, "eng" to 300))); assertEquals("tr", BookLang.majority("tr", emptyList())); assertEquals("tr", BookLang.majority("en", listOf("tur" to 50, "eng" to 9)))
        for ((k, v) in listOf("tur" to "tr", "tr-TR" to "tr", "eng" to "en", "en" to "en", "de" to "en", "" to "tr")) assertEquals(v, BookLang.of(k), k)
        assertEquals("en", Isbn.language("978-0-306-40615-7")); assertEquals("tr", Isbn.language("978-975-08-0294-2"))
    }
}
