import XCTest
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
