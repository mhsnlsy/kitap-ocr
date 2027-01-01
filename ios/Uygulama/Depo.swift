import SwiftUI
import KitapCore

enum Durum: String, Codable { case bekliyor, okunuyor, tamam, hata }

struct Sayfa: Identifiable, Codable, Equatable {
    var id: Int64
    /// Özgün fotoğraf; hiçbir zaman değiştirilmez. Çift sayfanın iki yarısı aynı dosyayı gösterir.
    var ozgun: String
    /// Çift sayfadan ayrılan yarı; yoksa kaynak özgün fotoğraftır.
    var yari: String?
    /// Ekranda ve OCR'da kullanılan düzleştirilmiş görüntü.
    var gorsel: String?
    var es: Int64?
    var ceyrek = 0, elleDondu = false, ayirma = 0, duzlestirme = true
    var durum = Durum.bekliyor
    var metin = "", duzeltilmis: String?
    var en = 0, boy = 0, kelime = 0, dusuk = 0
    var tekrar: Int64?, tekrarDegil = false
    var uyari: String?, hata: String?
    /// Sayfanın okunduğu dil
    var dil: String?
    /// Belgenin köşeleri; nil: belgede kendiliğinden bulunur, kitapta kırpılmaz; "-": kırpma yok
    var kirpma: String?
    /// Kâğıtta basılı sayfa numarası; atlanan sayfaları bulmak için
    var basili: Int?
    var gecerliMetin: String { duzeltilmis ?? metin }
    var kaynak: String { yari ?? ozgun }
}

struct Kitap: Identifiable, Codable, Equatable {
    var id = UUID()
    var ad: String, yazar = "", yayinevi = "", yil = "", isbn = ""
    var tarih = Date()
    var dil: String?, dilSabit: Bool?
    /// "Tek sayfa tara" belgesi
    var belge: Bool?
    var belgeMi: Bool { belge ?? false }
    var sayfalar: [Sayfa] = []
    /// Kullanıcının "Eksik değil" dediği boşluklar
    var gecilen: [String]?
    /// Atlanmış görünen sayfalar; `sayfa` boşluktan sonraki sayfadır.
    var bosluklar: [(sayfa: Int64, bosluk: PageGap)] {
        if belgeMi { return [] }; let p = sayfalar.filter { $0.tekrar == nil }
        return IosCore.shared.gaps(numbers: p.map { KotlinInt(value: Int32($0.basili ?? 0)) }).map { (p[Int($0.index)].id, $0) }.filter { !(gecilen ?? []).contains($0.1.key) }
    }
    var tamam: Int { sayfalar.filter { $0.durum == .tamam }.count }
}

/// Kitaplar tek JSON dosyasında, görüntü ve kelime kutuları kitap klasöründe durur. Yalnız ana iş parçacığından kullanılır.
final class Depo: ObservableObject {
    static let ortak = Depo()
    @Published private(set) var kitaplar: [Kitap] = []
    private let kok = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("kitaplar", isDirectory: true)
    private var dizin: URL { kok.appendingPathComponent("dizin.json") }
    private var yazKuyruk = DispatchQueue(label: "depo.yaz")

    init() {
        try? FileManager.default.createDirectory(at: kok, withIntermediateDirectories: true)
        if let d = try? Data(contentsOf: dizin) {
            if let k = try? JSONDecoder().decode([Kitap].self, from: d) { kitaplar = k }
            else { try? d.write(to: kok.appendingPathComponent("dizin-okunamadi-\(Int(Date().timeIntervalSince1970)).json")) } // veri kaybolmasın
        }
        for i in kitaplar.indices { for j in kitaplar[i].sayfalar.indices where kitaplar[i].sayfalar[j].durum == .okunuyor { kitaplar[i].sayfalar[j].durum = .bekliyor } }
    }
    private func kaydet() { guard let d = try? JSONEncoder().encode(kitaplar) else { return }; let u = dizin; yazKuyruk.async { try? d.write(to: u, options: .atomic) } }

    func klasor(_ k: UUID) -> URL { let u = kok.appendingPathComponent(k.uuidString, isDirectory: true); try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true); return u }
    func dosya(_ k: UUID, _ ad: String) -> URL { klasor(k).appendingPathComponent(ad) }
    func kelimeDosyasi(_ k: UUID, _ s: Int64) -> URL { dosya(k, "ocr_\(s).json") }
    func kitap(_ id: UUID) -> Kitap? { kitaplar.first { $0.id == id } }
    func sayfa(_ k: UUID, _ s: Int64) -> Sayfa? { kitap(k)?.sayfalar.first { $0.id == s } }

    func ekle(_ k: Kitap) { kitaplar.insert(k, at: 0); kaydet() }
    func degistir(_ id: UUID, _ f: (inout Kitap) -> Void) { guard let i = kitaplar.firstIndex(where: { $0.id == id }) else { return }; f(&kitaplar[i]); kaydet() }
    func degistir(_ id: UUID, _ s: Int64, _ f: (inout Sayfa) -> Void) { degistir(id) { k in if let j = k.sayfalar.firstIndex(where: { $0.id == s }) { f(&k.sayfalar[j]) } } }
    func sil(_ id: UUID) { kitaplar.removeAll { $0.id == id }; kaydet(); try? FileManager.default.removeItem(at: kok.appendingPathComponent(id.uuidString)) }

    private var sonKimlik: Int64 = 0
    private func yeniKimlik() -> Int64 { sonKimlik = max(sonKimlik + 1, Int64(Date().timeIntervalSince1970 * 1000)); return sonKimlik }

    /// Fotoğrafı bayt bayt saklar.
    @discardableResult func sayfaEkle(_ k: UUID, _ veri: Data, yerine: Int64? = nil) -> Int64? {
        guard kitap(k) != nil, Goruntu.boyut(veri) != nil else { return nil }
        let id = yeniKimlik(); let ad = "ozgun_\(id).jpg"
        do { try veri.write(to: dosya(k, ad), options: .atomic) } catch { return nil }
        var eski: [Int64] = []
        degistir(k) { b in
            var s = Sayfa(id: id, ozgun: ad)
            if let y = yerine, let i = b.sayfalar.firstIndex(where: { $0.id == y }) { s.tekrarDegil = b.sayfalar[i].tekrarDegil; eski = [y] + [b.sayfalar[i].es].compactMap { $0 }; b.sayfalar.insert(s, at: i) }
            else { b.sayfalar.append(s) }
        }
        eski.forEach { sayfaSil(k, $0) }
        return id
    }
    func sayfaSil(_ k: UUID, _ s: Int64) {
        guard let p = sayfa(k, s) else { return }
        degistir(k) { b in
            b.sayfalar.removeAll { $0.id == s }
            if let ilk = b.sayfalar.firstIndex(where: { $0.tekrar == s }) { let v = b.sayfalar[ilk].id; b.sayfalar[ilk].tekrar = nil; for i in b.sayfalar.indices where b.sayfalar[i].tekrar == s { b.sayfalar[i].tekrar = v } }
            for i in b.sayfalar.indices where b.sayfalar[i].es == s { b.sayfalar[i].es = nil }
        }
        let ortak = kitap(k)?.sayfalar.contains { $0.ozgun == p.ozgun } ?? false
        for f in [p.gorsel, p.yari, ortak ? nil : p.ozgun].compactMap({ $0 }) { try? FileManager.default.removeItem(at: dosya(k, f)) }
        try? FileManager.default.removeItem(at: kelimeDosyasi(k, s))
    }
    func tasi(_ k: UUID, _ s: Int64, _ d: Int) { degistir(k) { b in guard let i = b.sayfalar.firstIndex(where: { $0.id == s }), b.sayfalar.indices.contains(i + d) else { return }; b.sayfalar.swapAt(i, i + d) } }
    func dondur(_ k: UUID, _ s: Int64, _ c: Int) { degistir(k, s) { $0.kirpma = IosCore.shared.rotateCrop(crop: $0.kirpma, quarters: Int32(c)); $0.ceyrek = ($0.ceyrek + c + 4) % 4; $0.elleDondu = true; $0.durum = .bekliyor } }

    /// Çift sayfanın yarılarını tek sayfaya geri birleştirir.
    func birlestir(_ k: UUID, _ s: Int64) {
        guard let p = sayfa(k, s), p.yari != nil else { return }
        var tut = p
        if let e = p.es, let b = kitap(k), let q = sayfa(k, e) {
            let once = b.sayfalar.firstIndex { $0.id == e }! < b.sayfalar.firstIndex { $0.id == s }!
            tut = once ? q : p; sayfaSil(k, once ? p.id : e)
        }
        let y = tut.yari
        degistir(k, tut.id) { $0.yari = nil; $0.es = nil; $0.ayirma = 1; $0.ceyrek = 0; $0.elleDondu = false; $0.durum = .bekliyor }
        if let y = y { try? FileManager.default.removeItem(at: dosya(k, y)) }
    }
}

struct Ayarlar {
    private static let d = UserDefaults.standard
    static func kur() { d.register(defaults: ["yon": true, "duz": true, "ayir": true, "parmak": true, "komsu": true, "numara": true, "motor": ProcessInfo.processInfo.physicalMemory < 2_800_000_000 ? 1 : 0, /* 2 GB'lık eski telefonlarda hızlı */ "tekrarUyar": true]) }
    static var yon: Bool { d.bool(forKey: "yon") }
    static var duz: Bool { d.bool(forKey: "duz") }
    static var ayir: Bool { d.bool(forKey: "ayir") }
    static var komsu: Bool { d.bool(forKey: "komsu") }
    static var parmak: Bool { d.bool(forKey: "parmak") }
    static var numara: Bool { d.bool(forKey: "numara") }
    static var motor: Int { d.integer(forKey: "motor") }
    static let dusukGuven: Float = 0.6
}
