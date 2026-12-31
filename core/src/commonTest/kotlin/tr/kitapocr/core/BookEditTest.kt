package tr.kitapocr.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookEditTest {
    private fun b(id: Int, k: EditKind, vararg p: Pair<Int, String>) = EditBlock(id, k, p.map { EditPiece(it.first, it.second) })
    private val m0 = Footnotes.mark(0)
    private val book = EditBook(listOf(
        EditSection(1, SectionKind.TITLE, "İç kapak", "titlepage", listOf(b(2, EditKind.LINES, 1 to "Nermin Alaca\nKARATAŞ FENERİ").copy(big = listOf(1)))),
        EditSection(3, SectionKind.TOC, "İçindekiler", "toc", listOf(b(4, EditKind.TOC, 2 to "Son Vapur").copy(printed = "3", target = 3), b(5, EditKind.TOC, 2 to "On Bir Ses").copy(printed = "5", target = 5))),
        EditSection(6, SectionKind.BODY, "Son Vapur", "chapter", listOf(b(7, EditKind.CHAPTER, 3 to "Son Vapur"), b(8, EditKind.TEXT, 3 to "Tekne beni beklemedi.$m0 Olduğu yerde", 4 to "döndü ve gitti."), b(9, EditKind.TEXT, 4 to "Ara başlık"), b(10, EditKind.TEXT, 4 to "Kule elma kokuyordu."))),
        EditSection(11, SectionKind.BODY, "On Bir Ses", "chapter", listOf(b(12, EditKind.CHAPTER, 5 to "On Bir Ses"), b(13, EditKind.TEXT, 5 to "Sabah uğultu kesilmişti.2"), b(14, EditKind.TEXT, 5 to "2 Bekçinin defterinden.")))),
        listOf(EditNote(0, "1", 3, "Liman kaydı.")), (1..5).map { EditPage("p$it", it) }, next = 20)
    private fun EditBook.texts() = sections.map { s -> s.blocks.map { display(it) } }

    @Test fun saklama() { assertEquals(book, EditBook.decode(book.encode())); assertNull(EditBook.decode("bozuk")) }

    @Test fun metin() {
        assertEquals("Tekne beni beklemedi.¹ Olduğu yerde döndü ve gitti.", book.display(book.block(8)!!))
        val x = book.setText(8, "Tekne beni hiç beklemedi.¹ Olduğu yerde döndü ve gitti."); assertEquals(listOf(EditPiece(3, "Tekne beni hiç beklemedi.$m0 Olduğu yerde"), EditPiece(4, "döndü ve gitti.")), x.block(8)!!.pieces)
        // satır sonu paragrafı böler; gönderme kendi yerinde kalır
        val y = book.setText(8, "Tekne beni beklemedi.¹\nOlduğu yerde döndü ve gitti."); assertEquals(listOf("Son Vapur", "Tekne beni beklemedi.¹", "Olduğu yerde döndü ve gitti.", "Ara başlık", "Kule elma kokuyordu."), y.texts()[2])
        assertEquals(listOf(3, 4), y.sections[2].blocks[2].pieces.map { it.page })
        assertEquals(book.texts(), y.mergeUp(y.sections[2].blocks[2].id).texts())
        // numarası silinen dipnot kitaptan çıkar
        assertTrue(book.setText(8, "Tekne beklemedi.").let { it.notesOf(it.block(8)!!).isEmpty() && "Liman" !in it.plain() })
        assertNull(book.setText(9, " ").block(9)); assertEquals("KARATAŞ FENERİ", book.setText(2, "Nermin A.\nKARATAŞ FENERİ").let { r -> r.block(2)!!.let { it.text.lines()[it.big.single()] } })
    }

    @Test fun tur() {
        val a = book.setKind(9, EditKind.HEADING); assertEquals(EditKind.HEADING, a.block(9)!!.kind)
        val c = book.setKind(9, EditKind.CHAPTER); assertEquals(listOf("İç kapak", "İçindekiler", "Son Vapur", "Ara başlık", "On Bir Ses"), c.sections.map { it.title }); assertEquals(listOf("Ara başlık", "Kule elma kokuyordu."), c.texts()[3])
        assertEquals(book.texts(), c.setKind(9, EditKind.TEXT).texts())
        // dipnota çevirme: numara metindeki yerine bağlanır
        val n = book.toNote(14); assertEquals("Sabah uğultu kesilmişti.²", n.display(n.block(13)!!)); assertEquals("Bekçinin defterinden.", n.notesOf(n.block(13)!!).single().text)
        assertEquals("2. Bekçinin defterinden.", n.noteToText(1).let { it.display(it.sections[3].blocks[2]) }); assertEquals("Sabah uğultu kesilmişti.", n.deleteNote(1).let { it.display(it.block(13)!!) })
        // numarasız paragraf önceki paragrafın sonuna
        assertEquals("Ara başlık²", book.toNote(10).let { it.display(it.block(9)!!) })
        assertEquals(book, book.setKind(2, EditKind.CHAPTER)); assertEquals(EditKind.TEXT, book.toBody(3).block(4)!!.kind)
    }

    @Test fun bolumler() {
        val r = book.rename(6, "Son Tekne"); assertEquals("Son Tekne", r.section(6)!!.title); assertEquals("Son Tekne", r.block(4)!!.text) // basılı içindekiler de
        assertEquals(listOf(1, 3, 11, 6), book.move(11, -1).sections.map { it.id }); assertTrue(!book.canJoin(6) && book.canJoin(11))
        val j = book.join(11); assertEquals(3, j.sections.size); assertEquals(EditKind.HEADING, j.block(12)!!.kind); assertEquals(3, book.deleteSection(11).sections.size)
        assertEquals(listOf("Kule elma kokuyordu.", "Sabah uğultu kesilmişti.2", "2 Bekçinin defterinden."), book.delete(12).texts()[2].takeLast(3))
        // iki bölüm birleşince aynı numaralı dipnotlar yeniden sıralanır
        val two = book.toNote(14).let { it.copy(notes = it.notes.map { n -> n.copy(label = "1") }) }.join(11); assertEquals(listOf("1", "2"), two.sections[2].blocks.flatMap { two.notesOf(it) }.map { it.label })
    }

    @Test fun bulDegistir() {
        assertEquals(listOf(8, 8), book.copy(notes = listOf(book.notes[0].copy(text = "Tekne kaydı."))).find("TEKNE", "tr", false, true)); assertEquals(0, book.find("tek", "tr", false, true).size)
        val r = book.replaceAll("son vapur", "İlk Vapur", "tr", false, false); assertEquals(2, r.count); assertEquals("İlk Vapur", r.book.section(6)!!.title)
        assertEquals(0, book.replaceAll("SON", "x", "tr", true, false).count); assertEquals(1, EditBook(listOf(EditSection(1, SectionKind.BODY, "", "chapter", listOf(b(2, EditKind.TEXT, 1 to "ISPARTA ıspanak")))), emptyList(), emptyList()).find("ısparta", "tr", false, true).size)
    }

    private fun words(vararg t: String, low: Set<Int> = emptySet()) = t.mapIndexed { i, s -> WordBox(s, .1f + i % 8 * .1f, .1f + i / 8 * .05f, .08f, .02f, if (i in low) .4f else .95f, line = i / 8) }
    @Test fun supheli() {
        val src = listOf(null, null, SourcePage(words("14", "Tekne", "beni", "beklemedi.¹", "Olduğu", "yerde", low = setOf(0, 2, 5)), "", 100, 100), SourcePage(words("döndü", "ve", "gitti.", "Ara", "başlık", "Kule", "elma", "kokuyordu.", low = setOf(7)), "", 100, 100), null)
        val d = book.doubts(src, .6f); assertEquals(listOf("beni", "yerde", "kokuyordu"), d.map { it.word }); assertEquals("Tekne ", d[0].before); assertTrue(d[0].after.startsWith(" beklemedi.¹")); assertEquals(3, d[0].page)
        val f = book.fix(d[0], "seni"); assertEquals("Tekne seni beklemedi.¹ Olduğu yerde döndü ve gitti.", f.display(f.block(8)!!)); assertEquals(listOf("yerde", "kokuyordu"), f.doubts(src, .6f).map { it.word })
        assertEquals(listOf("kokuyordu"), f.confirm(d[1]).doubts(src, .6f).map { it.word })
    }

    @Test fun pdfSozcukleri() {
        val w = words("Tekne", "beni", "beklemedi.¹", "Olduğu", "yerde", "1", "Liman", "kaydı.")
        val e = book.setText(8, "Tekne sizi hiç beklemedi.¹ Olduğu döndü ve gitti.").setNote(0, "Liman defteri.")
        assertEquals("Tekne|sizi hiç|beklemedi.¹|Olduğu|1|Liman|defteri.", e.words(3, book, 3, w).joinToString("|") { it.text }); assertEquals(w, book.words(3, book, 3, w))
        assertEquals("Tekne sizi hiç\nbeklemedi. ", e.text(3, book, 3, "Tekne beni\nbeklemedi. "))
    }

    @Test fun epub() {
        val c = book.toNote(14).compiled(BookMeta("Karataş Feneri")); val o = ArrayList<Byte>()
        EpubWriter.writeText(object : OutStream() { override fun write(b: Int) { o += b.toByte() }; override fun write(b: ByteArray) { o += b.toList() }; override fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) o += b[i] } }, c)
        assertTrue(o.size > 2000); assertEquals(listOf(3, 0, 4), (c.sections[2].blocks[0] as Block.Heading).page.let { listOf(it) } + (c.sections[2].blocks[1] as Block.Para).pieces.map { it.page })
        assertTrue("² Bekçinin defterinden." in book.toNote(14).plain()); assertTrue("<sup><a id=\"r0\"" in book.html(BookMeta("K")))
    }

    // ------------------------------------------------------------------ sayfa eklenince
    private fun page(vararg ls: String, head: Boolean = false) = SourcePage(ls.flatMapIndexed { i, l -> val h = head && i == 0; val t = l.split(' '); t.mapIndexed { j, w -> WordBox(w, .1f + j * .8f / t.size, if (h) .06f else .14f + i * .03f, .8f / t.size - .01f, if (h) .035f else .02f, .95f, line = i, block = if (h) 0 else 1) } }, ls.joinToString("\n"), 1200, 1800)
    private val p1 = page("Birinci Bölüm", "Beni burnun ucuna getiren tekne basamakları çıkmamı hiç", "beklemedi ve palamarları çözüp gürültüyle geri çekildikten", "sonra hemen karşı kıyıya doğru yola çıkarak kalabalık olan", head = true)
    private val p2 = page("öteki teknelerin arasına karışıp gözden kayboldu diyebilirim.", "Yirmi altı yaşındaydım ve bir ışığı beklemek için buradaydım.")
    private val p3 = page("İkinci Bölüm", "Sabah uğultu kesilmişti ve listemi elimde kalemle yeniden", "gözden geçirdim ama hiçbir şeyin üstünü çizmedim ve masanın", "başına oturup defterin ilk sayfasını yavaşça açtım o gün.", head = true)
    private val p4 = page("Martıların kahvaltı hakkında çok kesin fikirleri vardı orada.", "Onlara ekmek kabuklarını verdim onlar da bana tüy verdiler.")
    private fun fresh(ps: List<Pair<String, SourcePage>>) = EditBook.of(BookCompiler.compile(BookMeta("Fener"), ps.map { it.second }), ps.map { EditPage(it.first, EditBook.hash(it.second.text)) })
    private fun pagesOf(ps: List<Pair<String, SourcePage>>) = fresh(ps).pages
    private fun EditBook.body() = sections.filter { it.kind == SectionKind.BODY }.map { s -> s.blocks.filter { !it.blank }.map { display(it) } }

    @Test fun sayfaEklenince() {
        val all = listOf("a" to p1, "b" to p2, "c" to p3, "d" to p4); val whole = fresh(all)
        assertEquals(listOf("Birinci Bölüm", "İkinci Bölüm"), whole.sections.filter { it.kind == SectionKind.BODY }.map { it.title }, whole.texts().toString())
        // değişiklik yoksa aynı nesne
        assertTrue(EditBook.refresh(whole, pagesOf(all), whole).book === whole)
        // her sayfa sonradan eklenmiş olsa da sonuç baştan derlenenle aynıdır
        for (miss in all) { val part = all - miss; val r = EditBook.refresh(fresh(part), pagesOf(all), whole); assertEquals(whole.body(), r.book.body(), "eksik ${miss.first}"); assertEquals(1, r.added); assertEquals(0, r.redone); assertEquals(whole.sections.flatMap { s -> s.blocks.flatMap { b -> b.pieces.map { it.page } } }, r.book.sections.flatMap { s -> s.blocks.flatMap { b -> b.pieces.map { it.page } } }) }
        // öteki sayfaların düzenlemesi korunur
        val part = fresh(all.take(2)); val first = part.sections.first { it.kind == SectionKind.BODY }; val ed = part.rename(first.id, "Son Vapur").let { it.setText(first.blocks.last().id, "Yirmi yedi yaşındaydım.") }
        val r = EditBook.refresh(ed, pagesOf(all), whole).book; assertEquals("Son Vapur", r.body()[0][0]); assertEquals("Yirmi yedi yaşındaydım.", r.body()[0].last()); assertEquals("İkinci Bölüm", r.body()[1][0]); assertEquals(2, r.body().size)
    }

    @Test fun sayfaDegisince() {
        val all = listOf("a" to p1, "b" to p2, "c" to p3, "d" to p4); val whole = fresh(all); val sec = whole.sections.filter { it.kind == SectionKind.BODY }
        val ed = whole.rename(sec[0].id, "Son Vapur").setText(sec[1].blocks.last().id, "Onlara ekmek verdim.")
        // d yeniden okundu: yalnız o sayfanın metni yenilenir
        val again = all.dropLast(1) + ("d" to page("Martıların kahvaltı hakkında kesin fikirleri vardı orada.", "Onlara ekmek kabuklarını verdim onlar da bana tüy verdiler."))
        val r = EditBook.refresh(ed, pagesOf(again), fresh(again)); assertEquals(1, r.redone); assertEquals("Son Vapur", r.book.body()[0][0]); assertTrue("hakkında kesin" in r.book.body()[1].joinToString(" ")); assertTrue("Onlara ekmek verdim." !in r.book.body()[1])
        // okunmayı bekleyen sayfa eski düzenlemesiyle kalır
        val wait = pagesOf(all).map { if (it.key == "d") it.copy(hash = EditPage.WAITING) else it }; assertEquals(ed.body(), EditBook.refresh(ed, wait, fresh(all.dropLast(1))).book.body())
        // silinen sayfa çıkar; yer değiştiren sayfa yeni yerine gider
        val del = all.filter { it.first != "b" }; val x = EditBook.refresh(ed, pagesOf(del), fresh(del)).book; assertTrue(x.body().flatten().none { "Yirmi altı" in it }); assertEquals("Son Vapur", x.body()[0][0])
        val sw = listOf(all[0], all[1], all[3], all[2]); assertEquals(fresh(sw).body().map { it.drop(1) }, EditBook.refresh(whole, pagesOf(sw), fresh(sw)).book.body().map { it.drop(1) })
        assertNotNull(EditBook.refresh(ed, emptyList(), fresh(all).copy(pages = emptyList(), sections = emptyList())).book)
    }
}
