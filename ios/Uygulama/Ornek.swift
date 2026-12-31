import Foundation

/// Ekran görüntüsü ve deneme için örnek kitap (yalnız "-ornek" ile açılınca).
enum Ornek {
    /// Doğrudan açılacak ekran ("-ekran sayfa" gibi).
    static var ekran: String? { UserDefaults.standard.string(forKey: "ekran") }
    /// Kamerasız ortamda (simülatör) çekilmiş sayılacak fotoğraf.
    static var sahteFoto: Data? { ekran == "tara" || UserDefaults.standard.bool(forKey: "sahte") ? ProcessInfo.processInfo.environment["ORNEK_FOTO"].flatMap { FileManager.default.contents(atPath: $0) } : nil }
    static func kur() {
        guard Depo.ortak.kitaplar.isEmpty, let y = ProcessInfo.processInfo.environment["ORNEK_KLASOR"] else { return }
        var k = Kitap(ad: tx("İşgal Yıllarında İstanbul", "The Harbour Under Watch", "El puerto vigilado")); k.yazar = tx("Örnek Yazar", "Sample Author", "Autor de ejemplo"); k.yayinevi = tx("Örnek Yayınları", "Sample Press", "Editorial de ejemplo"); k.yil = "2026"; Depo.ortak.ekle(k)
        for f in ((try? FileManager.default.contentsOfDirectory(atPath: y)) ?? []).sorted() where f.hasSuffix(".jpg") { if let d = FileManager.default.contents(atPath: y + "/" + f) { Depo.ortak.sayfaEkle(k.id, d) } }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { if ekran != "tara" { Motor.ortak.baslat(k.id) } }
    }
}
