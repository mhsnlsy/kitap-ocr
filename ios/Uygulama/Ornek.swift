import Foundation
import UIKit

/// Ekran görüntüsü ve deneme için örnek kitap (yalnız "-ornek" ile açılınca).
enum Ornek {
    /// Doğrudan açılacak ekran ("-ekran sayfa" gibi).
    static var ekran: String? { UserDefaults.standard.string(forKey: "ekran") }
    /// Kamerasız ortamda (simülatör) çekilmiş sayılacak fotoğraf.
    static var sahteFoto: Data? { ekran == "tara" || UserDefaults.standard.bool(forKey: "sahte") ? ProcessInfo.processInfo.environment["ORNEK_FOTO"].flatMap { FileManager.default.contents(atPath: $0) } : nil }
    /// "-yan 1" (sağa) ya da "-yan 2" (sola): iPad ekranını yan çevirir (yalnız örnek kipinde).
    static func cevir() {
        let y = UserDefaults.standard.integer(forKey: "yan"); guard y > 0, #available(iOS 16, *) else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { for case let s as UIWindowScene in UIApplication.shared.connectedScenes { s.requestGeometryUpdate(.iOS(interfaceOrientations: y == 1 ? .landscapeRight : .landscapeLeft)) { NSLog("YAN hata %@", $0.localizedDescription) } } }
        DispatchQueue.main.asyncAfter(deadline: .now() + 6) { try? "\(Kamera.yon.rawValue)".write(to: FileManager.default.temporaryDirectory.appendingPathComponent("yon.txt"), atomically: true, encoding: .utf8) }
    }
    static func kur() {
        cevir()
        guard Depo.ortak.kitaplar.isEmpty, let y = ProcessInfo.processInfo.environment["ORNEK_KLASOR"] else { return }
        var k = Kitap(ad: tx("İşgal Yıllarında İstanbul", "The Harbour Under Watch")); k.yazar = tx("Örnek Yazar", "Sample Author"); k.yayinevi = tx("Örnek Yayınları", "Sample Press"); k.yil = "2026"; Depo.ortak.ekle(k)
        for f in ((try? FileManager.default.contentsOfDirectory(atPath: y)) ?? []).sorted() where f.hasSuffix(".jpg") { if let d = FileManager.default.contents(atPath: y + "/" + f) { Depo.ortak.sayfaEkle(k.id, d) } }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { if ekran != "tara" { Motor.ortak.baslat(k.id) } }
    }
}
