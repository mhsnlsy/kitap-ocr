import UIKit
import KitapCore

enum Cikti {
    static func sayfalar(_ b: Kitap) -> [Sayfa] { let t = b.sayfalar.filter { $0.tekrar == nil && $0.durum == .tamam }; return t }
    static func dosyaAdi(_ b: Kitap) -> String {
        let a = String(b.ad.unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) || " ._-".unicodeScalars.contains($0) }.map(Character.init)).trimmingCharacters(in: .whitespaces)
        return a.isEmpty ? tx("kitap", "book", "libro") : a
    }
    private static func json(_ b: Kitap, _ s: Sayfa) -> String? { try? String(contentsOf: Depo.ortak.kelimeDosyasi(b.id, s.id), encoding: .utf8) }

    /// Kitabı düzenlemesiyle birlikte açar; sayfalar değiştiyse düzenleme onlara uydurulup saklanır.
    static func duzenlemeAc(_ b: Kitap) throws -> EditSession {
        let s = b.sayfalar.filter { $0.tekrar == nil }
        let k: [Any] = s.map { p in p.durum == .tamam ? IosCore.shared.source(lang: b.kitapDili, json: json(b, p), text: p.gecerliMetin, corrected: p.duzeltilmis != nil, w: Int32(p.en), h: Int32(p.boy)) : NSNull() }
        let o = try IosCore.shared.openEdit(lang: b.kitapDili, title: b.ad, author: b.yazar, publisher: b.yayinevi, year: b.yil, isbn: b.isbn, keys: s.map { String($0.id) }, pages: k, texts: s.map { $0.gecerliMetin }, old: Duzenlemeler.oku(b.id))
        if o.renewed { Duzenlemeler.yaz(b.id, o.edit) }
        return o
    }
    private static func duzenleme(_ b: Kitap) throws -> EditSession? { b.belgeMi || !Duzenlemeler.var_(b.id) ? nil : try duzenlemeAc(b) }

    static func epub(_ b: Kitap) throws -> Data {
        if let o = try duzenleme(b) { return try IosCore.shared.epubOf(lang: b.kitapDili, title: b.ad, author: b.yazar, publisher: b.yayinevi, year: b.yil, isbn: b.isbn, book: o.edit) }
        let k = sayfalar(b).map { IosCore.shared.source(lang: b.kitapDili, json: json(b, $0), text: $0.gecerliMetin, corrected: $0.duzeltilmis != nil, w: Int32($0.en), h: Int32($0.boy)) }
        return try IosCore.shared.epub(lang: b.kitapDili, title: b.ad, author: b.yazar, publisher: b.yayinevi, year: b.yil, isbn: b.isbn, pages: k)
    }
    /// Sayfa düzeninde, fotoğrafsız, seçilebilir metin.
    static func pdf(_ b: Kitap) -> Data {
        let duzen = try? duzenleme(b)
        let uzun: CGFloat = 842; let yazi = UIFont(name: "TimesNewRomanPSMT", size: 100) ?? .systemFont(ofSize: 100)
        let olc: (String) -> KotlinDouble = { KotlinDouble(value: Double(($0 as NSString).size(withAttributes: [.font: yazi]).width / 100)) }
        let bicim = UIGraphicsPDFRendererFormat(); bicim.documentInfo = [kCGPDFContextTitle as String: b.ad, kCGPDFContextAuthor as String: b.yazar]
        return UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: uzun), format: bicim).pdfData { c in
            for s in sayfalar(b) {
                let o = CGFloat(max(s.boy, 1)) / CGFloat(max(s.en, 1)); let w = o >= 1 ? uzun / o : uzun, h = o >= 1 ? uzun : uzun * o
                c.beginPage(withBounds: CGRect(x: 0, y: 0, width: w, height: h), pageInfo: [:])
                if let d0 = s.duzeltilmis { let d = duzen?.text(key: String(s.id), t: d0) ?? d0 // elle düzeltilmiş sayfa: kutular artık metne uymaz, akan metin olarak yazılır
                    let p = NSMutableParagraphStyle(); p.lineSpacing = 3
                    var pt: CGFloat = 13; let alan = CGRect(x: w * 0.1, y: h * 0.07, width: w * 0.8, height: h * 0.86); var m = NSAttributedString()
                    repeat { m = NSAttributedString(string: d, attributes: [.font: yazi.withSize(pt), .paragraphStyle: p]); pt -= 0.5 } while pt > 5 && m.boundingRect(with: CGSize(width: alan.width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin], context: nil).height > alan.height
                    m.draw(in: alan); continue
                }
                guard let j = json(b, s), let r = IosCore.shared.decode(s: j) else { continue }
                for t in IosCore.shared.pdfWords(words: duzen?.words(key: String(s.id), w: r.words) ?? r.words, w: Double(w), h: Double(h), measure: olc) {
                    let f = yazi.withSize(CGFloat(t.size)), g = c.cgContext
                    g.saveGState(); g.translateBy(x: CGFloat(t.x), y: CGFloat(t.baseline) - f.ascender); g.scaleBy(x: CGFloat(t.scaleX), y: 1)
                    (t.text as NSString).draw(at: .zero, withAttributes: [.font: f]); g.restoreGState()
                }
            }
        }
    }
    /// Sayfa görüntüsü ve altında aranabilir metin (belge taraması için).
    static func gorselPdf(_ b: Kitap) throws -> Data {
        let s = sayfalar(b); let g = try s.map { p -> Data in guard let d = jpeg(b, p) else { throw Motor.Hata.goruntu }; return d }
        return try IosCore.shared.imagePdf(lang: b.kitapDili, title: b.ad, author: b.yazar, images: g, jsons: s.map { json(b, $0) ?? "" }, ws: s.map { KotlinInt(int: Int32($0.en)) }, hs: s.map { KotlinInt(int: Int32($0.boy)) })
    }
    static func jpeg(_ b: Kitap, _ s: Sayfa) -> Data? { guard let c = Goruntu.oku(Depo.ortak.dosya(b.id, s.gorsel ?? s.kaynak), kenar: 5000) else { return nil }; return UIImage(cgImage: c).jpegData(compressionQuality: 0.9) }
    static func metin(_ b: Kitap) -> Data { if let o = try? duzenleme(b) { return Data(o.edit.plain().utf8) }; let s = sayfalar(b); return Data(IosCore.shared.plainText(lang: b.kitapDili, texts: s.map { $0.gecerliMetin }, automatic: s.map { KotlinBoolean(value: $0.duzeltilmis == nil) }).utf8) }

    static func dosyaYaz(_ b: Kitap, _ uz: String, _ d: Data) throws -> URL {
        let k = FileManager.default.temporaryDirectory.appendingPathComponent("cikti", isDirectory: true); try? FileManager.default.removeItem(at: k)
        try FileManager.default.createDirectory(at: k, withIntermediateDirectories: true); let u = k.appendingPathComponent(dosyaAdi(b) + "." + uz); try d.write(to: u); return u
    }
}

/// Kitap düzenlemesi, sayfalardan ayrı bir dosyada durur. Yazmalar sıraya girer; okuyan son hâli görür.
enum Duzenlemeler {
    private static let kuyruk = DispatchQueue(label: "duzenleme")
    private static func dosya(_ k: UUID) -> URL { Depo.ortak.dosya(k, "duzenleme.json") }
    static func var_(_ k: UUID) -> Bool { kuyruk.sync { FileManager.default.fileExists(atPath: dosya(k).path) } }
    static func oku(_ k: UUID) -> String? { kuyruk.sync { try? String(contentsOf: dosya(k), encoding: .utf8) } }
    static func yaz(_ k: UUID, _ b: EditBook) { kuyruk.async { try? Data(b.encode().utf8).write(to: dosya(k), options: .atomic) } }
    static func sil(_ k: UUID) { kuyruk.sync { try? FileManager.default.removeItem(at: dosya(k)) } }
}

/// ISBN'den kitap bilgisi; yalnız ISBN numarası gönderilir.
enum KitapBilgisi {
    static func getir(_ isbn: String, _ bitti: @escaping (BookInfo?) -> Void) {
        func iste(_ u: String, _ coz: @escaping (String) -> BookInfo?, _ yoksa: @escaping () -> Void) {
            var r = URLRequest(url: URL(string: u)!); r.timeoutInterval = 10
            URLSession.shared.dataTask(with: r) { d, _, _ in let b = d.flatMap { String(data: $0, encoding: .utf8) }.flatMap(coz); DispatchQueue.main.async { b != nil ? bitti(b) : yoksa() } }.resume()
        }
        let l = BookLookup.shared
        iste(l.googleUrl(isbn: isbn), { l.parseGoogle(json: $0, isbn: isbn) }) { iste(l.openLibraryUrl(isbn: isbn), { l.parseOpenLibrary(json: $0) }) { bitti(nil) } }
    }
}
