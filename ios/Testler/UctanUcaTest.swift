import XCTest
import PDFKit
import KitapCore
@testable import KitapOCR

final class UctanUcaTest: XCTestCase {
    private func yol(_ a: String) -> URL { Bundle(for: Self.self).bundleURL.appendingPathComponent("ornek/" + a) }
    private func oku(_ k: UUID, _ s: Int64) throws -> [Int64] {
        let b = expectation(description: "ocr"); var r: Result<[Int64], Error>!; Motor.ortak.oku(k, s) { r = $0; b.fulfill() }; wait(for: [b], timeout: 300); return try r.get()
    }
    private func cer(_ a: String, _ b: String) -> Double { TextMetrics.shared.evaluate(reference: a, hypothesis: b).cer }

    /// Fotoğraf → düzleştirme/ayırma/parmak → OCR → EPUB ve PDF; Android'dekiyle aynı ölçüt.
    func testFotograftanKitaba() throws {
        Ayarlar.kur(); let k = Kitap(ad: "Deneme Kitabı"); Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }
        _ = try Motor.ortak.motor(); XCTAssertTrue(IosCore.shared.lexiconAvailable(lang: "tr") && IosCore.shared.lexiconAvailable(lang: "en"), "sözlük")
        for a in ["sayfa01", "sayfa02", "kivrik1", "cift1", "parmakyazi"] {
            let ref = try String(contentsOf: yol(a + ".txt"), encoding: .utf8).components(separatedBy: "\n=====\n")
            let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol(a + ".jpg")))); let t0 = Date()
            let ids = try oku(k.id, s); XCTAssertEqual(ids.count, ref.count, a + ": sayfa sayısı")
            for (i, id) in ids.enumerated() where i < ref.count {
                let p = try XCTUnwrap(Depo.ortak.sayfa(k.id, id)); let c = cer(ref[i], p.metin)
                print("SONUC \(a) \(i) CER=\(String(format: "%.4f", c)) kelime=\(p.kelime) süre=\(String(format: "%.1f", Date().timeIntervalSince(t0))) uyari=\(p.uyari ?? "-")")
                if a == "parmakyazi" { XCTAssertNotNil(p.uyari) } else { XCTAssertNil(p.uyari, a); XCTAssertLessThan(c, 0.012, a); if c > 0.002 { print("METIN", p.metin) } }
            }
        }
        let b = try XCTUnwrap(Depo.ortak.kitap(k.id)); XCTAssertEqual(b.sayfalar.count, 6); XCTAssertEqual(b.kitapDili, "tr")
        let e = try Cikti.epub(b), p = Cikti.pdf(b), m = Cikti.metin(b); XCTAssertGreaterThan(m.count, 2000); XCTAssertEqual(p.prefix(4), Data("%PDF".utf8)); XCTAssertEqual(e.prefix(2), Data("PK".utf8))
        if let y = ProcessInfo.processInfo.environment["CIKTI"] { try e.write(to: URL(fileURLWithPath: y + "/ios.epub")); try p.write(to: URL(fileURLWithPath: y + "/ios.pdf")); try m.write(to: URL(fileURLWithPath: y + "/ios.txt")) }
    }

    /// Kitabı düzenleme: saklanır, çıktılara yansır; sayfa sonradan eklenince korunur.
    func testDuzenleme() throws {
        Ayarlar.kur(); let k = Kitap(ad: "Düzenleme"); Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }
        let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol("sayfa01.jpg")))); _ = try oku(k.id, s)
        let b = try XCTUnwrap(Depo.ortak.kitap(k.id)), o = try Cikti.duzenlemeAc(b), satir = IosCore.shared.rows(b: o.edit); XCTAssertGreaterThan(satir.count, 1); XCTAssertEqual(Set(satir.map { $0.key }).count, satir.count)
        let p = try XCTUnwrap(satir.last { $0.kind == .text }); XCTAssertEqual(o.sources.count, 1); let d = o.edit.doubts(sources: o.sources, threshold: 0.99); print("SONUC düzenleme satır=\(satir.count) şüpheli=\(d.count)")
        if let x = d.first { XCTAssertTrue(o.edit.fix(d: x, word: "ZZTOP").plain().contains("ZZTOP")); XCTAssertFalse(o.edit.confirm(d: x).doubts(sources: o.sources, threshold: 0.99).contains { $0.key == x.key }) }
        Duzenlemeler.yaz(k.id, o.edit.setText(id: p.block, shownText: p.text + " Eklenen cümle.")); XCTAssertTrue(Duzenlemeler.var_(k.id)); XCTAssertTrue(String(decoding: Cikti.metin(b), as: UTF8.self).contains("Eklenen cümle."))
        XCTAssertGreaterThan(try Cikti.epub(b).count, 1000); XCTAssertEqual(Cikti.pdf(b).prefix(4), Data("%PDF".utf8))
        let t = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol("sayfa02.jpg")))); let bekleyen = try Cikti.duzenlemeAc(XCTUnwrap(Depo.ortak.kitap(k.id))); XCTAssertTrue(bekleyen.edit.plain().contains("Eklenen cümle."))
        _ = try oku(k.id, t); let y = try Cikti.duzenlemeAc(XCTUnwrap(Depo.ortak.kitap(k.id))); XCTAssertEqual(y.edit.pages.count, 2); XCTAssertEqual(y.redone, 0); XCTAssertTrue(y.edit.plain().contains("Eklenen cümle.")); XCTAssertGreaterThan(y.edit.plain().count, o.edit.plain().count + 300)
        Duzenlemeler.sil(k.id); XCTAssertFalse(String(decoding: Cikti.metin(b), as: UTF8.self).contains("Eklenen cümle."))
    }

    /// PDF: birleştirme, sıra, bölme, silme, imza. Metin kalır; çıkarılan sayfa dosyada kalmaz; imza konduğu yerde ve dik durur.
    func testPdf() throws {
        let k = FileManager.default.temporaryDirectory.appendingPathComponent("pdfdeneme", isDirectory: true); try? FileManager.default.removeItem(at: k); try FileManager.default.createDirectory(at: k, withIntermediateDirectories: true); PdfIs.temizle(); PdfIs.imzaSil()
        func yap(_ ad: String, _ n: Int, _ don: Int) throws -> PdfKaynak {
            let d = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 420, height: 595)).pdfData { c in for i in 1...n { c.beginPage(); ("\(ad)\(i)" as NSString).draw(at: CGPoint(x: 60, y: 60), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 40)]) } }
            let b = PDFDocument(data: d)!; for i in 0..<n { b.page(at: i)!.rotation = don }
            if ad == "Elma" { let a = PDFAnnotation(bounds: CGRect(x: 60, y: 480, width: 100, height: 40), forType: .link, withProperties: nil); a.destination = PDFDestination(page: b.page(at: n - 1)!, at: .zero); b.page(at: 0)!.addAnnotation(a) }
            let u = k.appendingPathComponent(ad + ".pdf"); XCTAssertTrue(b.write(to: u)); return try PdfIs.ac(u)
        }
        func yazi(_ u: URL) -> [String] { let d = PDFDocument(url: u)!; return (0..<d.pageCount).map { d.page(at: $0)!.string!.trimmingCharacters(in: .whitespacesAndNewlines) } }
        func sayfaSayisi(_ u: URL) throws -> Int { let s = String(decoding: try Data(contentsOf: u), as: UTF8.self); return try NSRegularExpression(pattern: "/Type\\s*/Page[^s]").numberOfMatches(in: s, range: NSRange(s.startIndex..., in: s)) }
        func ids(_ v: Int32...) -> Set<KotlinInt> { Set(v.map { KotlinInt(int: $0) }) }
        let s = [try yap("Elma", 4, 0), try yap("Armut", 2, 90)]; XCTAssertEqual(s[1].donus, [1, 1])
        let p = PdfPlan(sheets: [], next: 1).add(file: 0, pages: 4).add(file: 1, pages: 2).move(ids: ids(5, 6), by: -1).move(ids: ids(5, 6), by: -1)
        let m = try PdfIs.yaz(s, [p.sheets], "birlesik")[0]; XCTAssertEqual(yazi(m), ["Elma1", "Elma2", "Armut1", "Armut2", "Elma3", "Elma4"]); XCTAssertEqual(PDFDocument(url: m)!.page(at: 2)!.rotation, 90)
        let q = try PdfIs.yaz(s, p.every(n: 4), "parca"); XCTAssertEqual(q.map { $0.lastPathComponent }, ["parca 1.pdf", "parca 2.pdf"]); XCTAssertEqual(yazi(q[1]), ["Elma3", "Elma4"])
        let t = try PdfIs.yaz(s, [p.remove(ids: ids(2, 3, 4, 5, 6)).sheets], "tek")[0]; XCTAssertEqual(yazi(t), ["Elma1"]); let say = try sayfaSayisi(t); print("SONUC pdf sayfa nesnesi=\(say)"); XCTAssertLessThanOrEqual(say, 1)
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = false
        let ad = try PdfIs.imzaYaz(UIGraphicsImageRenderer(size: CGSize(width: 200, height: 100), format: f).image { c in UIColor.red.setFill(); c.fill(CGRect(x: 0, y: 0, width: 100, height: 100)); UIColor.blue.setFill(); c.fill(CGRect(x: 100, y: 0, width: 100, height: 100)) })
        func renk(_ r: UIImage, _ u: Double, _ v: Double) -> (Int, Int, Int) { var b = [UInt8](repeating: 0, count: 4); let g = r.cgImage!, c = CGContext(data: &b, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
            let W = Double(g.width), H = Double(g.height); c.draw(g, in: CGRect(x: -u * W, y: -(1 - v) * H, width: W, height: H)); return (Int(b[0]), Int(b[1]), Int(b[2])) }
        for (d, tur) in [(0, 0), (0, 1), (0, 2), (1, 0), (1, 2)] as [(Int, Int32)] {
            let x = PdfSheet(id: 1, file: Int32(d), page: 0, turn: tur, marks: [PdfMark.companion.place(u: 0.5, v: 0.6, w: 0.4, h: 0.1, turn: Int32(s[d].donus[0]) + tur, image: ad)])
            let u = try PdfIs.yaz(s, [[x]], "imza")[0], y = try PdfIs.ac(u); let dosya = PdfIs.onizle([y], PdfSheet(id: 1, file: 0, page: 0, turn: 0, marks: []), 1000)!, on = PdfIs.onizle(s, x, 1000)!
            for (a, r) in [("pdf", dosya), ("önizleme", on)] { let sol = renk(r, 0.55, 0.65), sag = renk(r, 0.85, 0.65), dis = renk(r, 0.55, 0.75); XCTAssertTrue(sol.0 > 180 && sol.2 < 90, "\(a) \(d) \(tur) sol \(sol)"); XCTAssertTrue(sag.2 > 180 && sag.0 < 90, "\(a) \(d) \(tur) sağ \(sag)"); XCTAssertTrue(dis.0 > 240 && dis.2 > 240, "\(a) \(d) \(tur) dış \(dis)") }
            XCTAssertEqual(yazi(u), [d == 0 ? "Elma1" : "Armut1"])
        }
        PdfIs.imzaSil()
    }

    /// Dışarıdan gelen EPUB: açma, metin, bölüm adı, bul-değiştir, künye, kapak, taslak ve yeni dosya.
    func testEpub() throws {
        EpubIs.temizle(); defer { EpubIs.temizle() }; let b = try EpubIs.ac(yol("test-epub3.epub")), l = b.lines(); print("SONUC epub satır=\(l.count) bölüm=\(b.chapters.count)"); XCTAssertGreaterThan(l.count, 50); XCTAssertEqual(Set(l.map { $0.key }).count, l.count)
        let p = try XCTUnwrap(l.first { $0.kind == .text && $0.text.count > 60 }), c = try XCTUnwrap(b.chapters.last { $0.movable }); let i = b.info
        let r = UIGraphicsImageRenderer(size: CGSize(width: 300, height: 450)).image { x in UIColor.red.setFill(); x.fill(CGRect(x: 0, y: 0, width: 300, height: 450)) }
        let y = b.setText(path: p.path, block: p.block, new: "Eklenen cümle. " + p.text).rename(chapter: c.index, title: "Yeni Bölüm Adı").setInfo(n: EpubInfo(title: "Yepyeni Kitap", authors: i.authors, publisher: "Yayın", date: i.date, language: i.language)).setCover(name: try EpubIs.kapakYaz(r, b.coverFormat))
        EpubIs.yaz(y); XCTAssertEqual(EpubIs.yarim(), "test-epub3"); let t = try EpubIs.surdur(); XCTAssertEqual(t.info.title, "Yepyeni Kitap"); let u = try EpubIs.cikar(t, "deneme"), n = try IosCore.shared.openEpub(path: u.path, state: nil)
        XCTAssertEqual(n.info.publisher, "Yayın"); XCTAssertTrue(n.chapters.contains { $0.title == "Yeni Bölüm Adı" }); XCTAssertTrue(n.lines().contains { $0.text.hasPrefix("Eklenen cümle. ") }); XCTAssertNotNil(IosCore.shared.epubCover(b: n).flatMap { UIImage(data: $0) })
        XCTAssertThrowsError(try EpubIs.ac(yol("sayfa01.jpg"))) { print("SONUC epub hata=\($0.localizedDescription)") }; XCTAssertEqual(EpubIs.yarim(), "test-epub3")
    }

    /// Dili "tr" başlayan kitapta İngilizce sayfalar kendiliğinden tanınır, İngilizce okunur ve EPUB İngilizce olur.
    func testIngilizceKendiliginden() throws {
        Ayarlar.kur(); var k = Kitap(ad: "The Harbour"); k.dil = "tr"; Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }
        for a in ["en1", "en2"] {
            let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol(a + ".jpg")))); _ = try oku(k.id, s); let p = try XCTUnwrap(Depo.ortak.sayfa(k.id, s)); XCTAssertEqual(p.dil, "en")
            func sozcuk(_ x: String) -> [String] { x.lowercased().components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty } }
            var kalan = sozcuk(p.metin); let eksik = sozcuk(try String(contentsOf: yol(a + ".txt"), encoding: .utf8)).filter { w in if let i = kalan.firstIndex(of: w) { kalan.remove(at: i); return false }; return true }
            print("SONUC ingilizce \(a) eksik=\(eksik)"); XCTAssertLessThanOrEqual(eksik.count, 1)
        }
        let b = try XCTUnwrap(Depo.ortak.kitap(k.id)); XCTAssertEqual(b.kitapDili, "en"); XCTAssertGreaterThan(try Cikti.epub(b).count, 1000)
    }

    /// Tek sayfa: eğik çekilmiş belgenin kenarları bulunur, düzleşir, okunur; PDF ve görsel çıkar, köşeler döndürmeyi izler.
    func testBelge() throws {
        Ayarlar.kur(); var k = Kitap(ad: "Belge"); k.belge = true; Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }
        let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol("belge.jpg")))); XCTAssertEqual(try oku(k.id, s).count, 1); let p = try XCTUnwrap(Depo.ortak.sayfa(k.id, s))
        let g = try String(contentsOf: yol("belge.kose"), encoding: .utf8).split(separator: " ").compactMap { Double($0) }, b = IosCore.shared.corners(crop: p.kirpma).map { $0.doubleValue }
        XCTAssertNotNil(p.kirpma); let fark = zip(g, b).map { abs($0 - $1) }.max()!; print("SONUC belge köşe farkı=\(fark) boy=\(p.en)x\(p.boy) kelime=\(p.kelime) uyarı=\(p.uyari ?? "-")"); XCTAssertLessThan(fark, 0.006)
        XCTAssertEqual(Double(p.boy) / Double(p.en), 1.414, accuracy: 0.03); XCTAssertNil(p.uyari); XCTAssertTrue(p.metin.contains("Sivas Kongresi"), p.metin)
        let kitap = try XCTUnwrap(Depo.ortak.kitap(k.id)); let d = try Cikti.gorselPdf(kitap); XCTAssertEqual(d.prefix(4), Data("%PDF".utf8)); XCTAssertGreaterThan(d.count, 50_000); XCTAssertNotNil(Cikti.jpeg(kitap, p))
        if let y = ProcessInfo.processInfo.environment["CIKTI"] { try d.write(to: URL(fileURLWithPath: y + "/belge.pdf")) }
        Depo.ortak.dondur(k.id, s, 1); Depo.ortak.dondur(k.id, s, -1); let c = IosCore.shared.corners(crop: Depo.ortak.sayfa(k.id, s)!.kirpma).map { $0.doubleValue }; XCTAssertLessThan(zip(b, c).map { abs($0 - $1) }.max()!, 0.001)
    }

    /// Kenardan görünen komşu sayfa metne karışmaz, sayfa ikiye de bölünmez; seçenek kapatılabilir.
    func testKomsuSayfa() throws {
        Ayarlar.kur(); defer { UserDefaults.standard.removeObject(forKey: "komsu") }
        let k = Kitap(ad: "Komşu"); Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }; let ref = try String(contentsOf: yol("komsu.txt"), encoding: .utf8)
        let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol("komsu.jpg")))); XCTAssertEqual(try oku(k.id, s).count, 1)
        let c = cer(ref, Depo.ortak.sayfa(k.id, s)!.metin); print("SONUC komşu CER=\(c)"); XCTAssertLessThan(c, 0.02)
        UserDefaults.standard.set(false, forKey: "komsu"); _ = try oku(k.id, s); let c2 = cer(ref, Depo.ortak.sayfa(k.id, s)!.metin); print("SONUC komşu kapalı CER=\(c2)"); XCTAssertGreaterThan(c2, 0.05)
    }

    /// "Hızlı" seçeneği: tek motor da kabul edilir doğrulukta olmalı.
    func testHizli() throws {
        Ayarlar.kur(); UserDefaults.standard.set(1, forKey: "motor"); defer { UserDefaults.standard.removeObject(forKey: "motor") }
        let k = Kitap(ad: "Hız"); Depo.ortak.ekle(k); defer { Depo.ortak.sil(k.id) }
        for a in ["sayfa01", "kivrik1"] { let s = try XCTUnwrap(Depo.ortak.sayfaEkle(k.id, Data(contentsOf: yol(a + ".jpg")))); _ = try oku(k.id, s)
            let c = cer(try String(contentsOf: yol(a + ".txt"), encoding: .utf8), Depo.ortak.sayfa(k.id, s)!.metin); print("SONUC hızlı \(a) CER=\(String(format: "%.4f", c))"); XCTAssertLessThan(c, 0.02) }
    }

    /// Çift sayfa birleştirme, silme ve yeniden açma sırasında dosyalar tutarlı kalır.
    func testDepo() throws {
        Ayarlar.kur(); let d = Depo.ortak, k = Kitap(ad: "Depo"); d.ekle(k); defer { d.sil(k.id) }
        let s = try XCTUnwrap(d.sayfaEkle(k.id, Data(contentsOf: yol("cift1.jpg")))); let ids = try oku(k.id, s); XCTAssertEqual(ids.count, 2)
        let p = try XCTUnwrap(d.sayfa(k.id, ids[1])); XCTAssertEqual(p.es, s); XCTAssertTrue(FileManager.default.fileExists(atPath: d.dosya(k.id, p.ozgun).path))
        d.birlestir(k.id, ids[1]); let t = try XCTUnwrap(d.kitap(k.id)); XCTAssertEqual(t.sayfalar.map { $0.id }, [s]); XCTAssertNil(t.sayfalar[0].yari)
        XCTAssertEqual(try oku(k.id, s).count, 1); XCTAssertNil(d.sayfaEkle(k.id, Data("bozuk".utf8)))
        let yeni = try XCTUnwrap(d.sayfaEkle(k.id, Data(contentsOf: yol("sayfa01.jpg")), yerine: s)); XCTAssertEqual(d.kitap(k.id)?.sayfalar.map { $0.id }, [yeni])
        _ = try oku(k.id, yeni); let i = try XCTUnwrap(d.sayfaEkle(k.id, Data(contentsOf: yol("sayfa01.jpg")))); _ = try oku(k.id, i); XCTAssertEqual(d.sayfa(k.id, i)?.tekrar, yeni)
        d.sayfaSil(k.id, yeni); XCTAssertNil(d.sayfa(k.id, i)?.tekrar)
        let okunan = try JSONDecoder().decode(Kitap.self, from: JSONEncoder().encode(XCTUnwrap(d.kitap(k.id)))); XCTAssertEqual(okunan.sayfalar.count, 1)
    }
}
