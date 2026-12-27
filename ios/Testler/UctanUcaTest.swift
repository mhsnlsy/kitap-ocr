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
        _ = try Motor.ortak.motor(); XCTAssertTrue(IosCore.shared.lexiconAvailable(), "sözlük")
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
        let b = try XCTUnwrap(Depo.ortak.kitap(k.id)); XCTAssertEqual(b.sayfalar.count, 6)
        let e = try Cikti.epub(b), p = Cikti.pdf(b), m = Cikti.metin(b); XCTAssertGreaterThan(m.count, 2000); XCTAssertEqual(p.prefix(4), Data("%PDF".utf8)); XCTAssertEqual(e.prefix(2), Data("PK".utf8))
        if let y = ProcessInfo.processInfo.environment["CIKTI"] { try e.write(to: URL(fileURLWithPath: y + "/ios.epub")); try p.write(to: URL(fileURLWithPath: y + "/ios.pdf")); try m.write(to: URL(fileURLWithPath: y + "/ios.txt")) }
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
