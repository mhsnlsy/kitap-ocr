import SwiftUI
import KitapCore

/// Arayüz dili: telefonun ya da Ayarlar'daki uygulama dilinin seçimi (Türkçe / İngilizce; başka dillerde İngilizce).
enum Dil {
    static let turkce = Bundle.main.preferredLocalizations.first?.hasPrefix("tr") ?? false
    /// Yeni kitabın başlangıç dili; sayfalar okundukça metne göre düzelir.
    static var telefon: String { turkce ? "tr" : "en" }
}
func tx(_ tr: String, _ en: String) -> String { Dil.turkce ? tr : en }

extension Kitap {
    /// "tr" ya da "en".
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
