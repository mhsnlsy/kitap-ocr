import Foundation

/// Ekran görüntüsü ve deneme için örnek kitap (yalnız "-ornek" ile açılınca).
enum Ornek {
    static func kur() {
        guard Depo.ortak.kitaplar.isEmpty, let y = ProcessInfo.processInfo.environment["ORNEK_KLASOR"] else { return }
        var k = Kitap(ad: "İşgal Yıllarında İstanbul"); k.yazar = "Örnek Yazar"; k.yayinevi = "Örnek Yayınları"; k.yil = "2026"; Depo.ortak.ekle(k)
        for f in ((try? FileManager.default.contentsOfDirectory(atPath: y)) ?? []).sorted() where f.hasSuffix(".jpg") { if let d = FileManager.default.contents(atPath: y + "/" + f) { Depo.ortak.sayfaEkle(k.id, d) } }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { Motor.ortak.baslat(k.id) }
    }
}
