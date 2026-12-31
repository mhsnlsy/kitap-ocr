import SwiftUI
import KitapCore

/// Arayüz dili: telefonun ya da Ayarlar'daki uygulama dilinin seçimi (Türkçe / İspanyolca / İngilizce; başka dillerde İngilizce).
enum Dil {
    static let turkce = Bundle.main.preferredLocalizations.first?.hasPrefix("tr") ?? false
    static let ispanyolca = Bundle.main.preferredLocalizations.first?.hasPrefix("es") ?? false
    /// Yeni kitabın başlangıç dili; sayfalar okundukça metne göre düzelir.
    static var telefon: String { tx("tr", "en", "es") }
}
func tx(_ tr: String, _ en: String, _ es: String) -> String { Dil.turkce ? tr : Dil.ispanyolca ? es : en }

extension Kitap {
    /// "tr", "en" ya da "es".
    var kitapDili: String { dil ?? Dil.telefon }
    var dilOtomatik: Bool { !(dilSabit ?? false) }
    /// Otomatik dilde: okunan sayfaların çoğunluğu; sayfa yoksa ISBN'in yayın grubu.
    mutating func diliYenile() {
        guard dilOtomatik else { return }
        let s = sayfalar.filter { $0.durum == .tamam && $0.kelime > 0 && $0.dil != nil }
        if s.isEmpty { dil = IosCore.shared.language(isbn: isbn) ?? kitapDili }
        else { dil = IosCore.shared.majority(current: kitapDili, langs: s.map { $0.dil! }, words: s.map { KotlinInt(int: Int32($0.kelime)) }) }
    }
}
