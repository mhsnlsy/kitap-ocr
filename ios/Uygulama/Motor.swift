import UIKit
import KitapCore

private final class AgKoprusu: NSObject, NativeNet {
    let o: OrtNet; init(_ o: OrtNet) { self.o = o }
    func characters() -> String { o.characters }
    func classes() -> Int32 { o.classes }
    func run(kind: Int32, input: Int64, w: Int32, h: Int32) -> Int64 { o.runKind(kind, input: input, w: w, h: h) }
    func lastCount() -> Int32 { o.lastCount }
}
private final class TessKoprusu: NSObject, NativeTess {
    // Bellek için aynı anda tek dil yüklü tutulur
    let yol: String; private var t: Tess?, dil = ""
    init(_ yol: String) { self.yol = yol }
    func hazirla(_ d: String) -> Bool { if dil != d || t == nil { t = nil; t = Tess(data: yol, lang: d); dil = d }; return t != nil }
    func recognize(lang: String, rgb: Int64, w: Int32, h: Int32) -> String? { hazirla(lang) ? t?.recognize(rgb, w: w, h: h) : nil }
}

struct Kutu: Equatable { var r: CGRect; var guven: Float }

/// OCR hattı. Bütün işler tek kuyrukta sırayla yapılır; sonuçlar ana iş parçacığında depoya yazılır.
final class Motor: ObservableObject {
    static let ortak = Motor()
    @Published private(set) var calisan: UUID?
    private let kuyruk = DispatchQueue(label: "motor", qos: .userInitiated)
    private var cekirdek: IosEngine?
    private var dur = false
    private var arka = UIBackgroundTaskIdentifier.invalid

    enum Hata: LocalizedError { case model, goruntu, silindi
        var errorDescription: String? { switch self { case .model: return tx("OCR modelleri açılamadı", "Could not open the OCR models", "No se pudieron abrir los modelos de OCR"); case .goruntu: return tx("Fotoğraf okunamadı", "Could not read the photo", "No se pudo leer la foto"); case .silindi: return tx("Sayfa silinmiş", "The page was deleted", "Se eliminó la página") } } }

    func motor() throws -> IosEngine {
        if let c = cekirdek { return c }
        let k = Bundle.main.bundleURL.appendingPathComponent("Modeller")
        IosCore.shared.lexiconDir = k.path
        guard let o = OrtNet(det: k.appendingPathComponent("paddle_det.onnx").path, rec: k.appendingPathComponent("paddle_rec.onnx").path, threads: Int32(max(2, min(4, ProcessInfo.processInfo.activeProcessorCount / 2)))) else { throw Hata.model }
        let t = TessKoprusu(k.appendingPathComponent("tessdata").path); guard t.hazirla(tx("tur", "eng", "spa")) else { throw Hata.model }
        let c = IosEngine(net: AgKoprusu(o), tess: t); cekirdek = c; return c
    }

    /// Bekleyen sayfaları sırayla okur.
    func baslat(_ k: UUID) {
        guard calisan == nil else { return }
        calisan = k; dur = false; UIApplication.shared.isIdleTimerDisabled = true
        arka = UIApplication.shared.beginBackgroundTask { [weak self] in self?.dur = true; self?.arkaBitir() }
        sonraki(k)
    }
    func durdur() { dur = true }
    private func arkaBitir() { if arka != .invalid { UIApplication.shared.endBackgroundTask(arka); arka = .invalid } }
    private func sonraki(_ k: UUID) {
        guard !dur, let s = Depo.ortak.kitap(k)?.sayfalar.first(where: { $0.durum == .bekliyor }) else { calisan = nil; UIApplication.shared.isIdleTimerDisabled = false; arkaBitir(); return }
        // telefon çok ısındıysa soğumasını bekle
        if ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue { DispatchQueue.main.asyncAfter(deadline: .now() + 15) { self.sonraki(k) }; return }
        oku(k, s.id) { _ in self.sonraki(k) }
    }

    /// Tek sayfayı hazırlar ve okur. Çift sayfaysa sağ yarı yeni sayfa olarak hemen arkaya girer ve o da okunur.
    /// `hazir`: düzleştirilmiş görüntü(ler); `kelime`: (yarı sırası, kutular). Bütün geri çağrılar ana iş parçacığındadır.
    func oku(_ k: UUID, _ sid: Int64, hazir: (([UIImage]) -> Void)? = nil, ilerleme: ((Float) -> Void)? = nil, kelime: ((Int, [Kutu]) -> Void)? = nil, bitti: @escaping (Result<[Int64], Error>) -> Void) {
        let depo = Depo.ortak
        guard let s = depo.sayfa(k, sid), let kitap = depo.kitap(k) else { bitti(.failure(Hata.silindi)); return }
        depo.degistir(k, sid) { $0.durum = .okunuyor; $0.hata = nil }
        let kaynak = depo.dosya(k, s.kaynak)
        // elle düzeltilmiş metin iki sayfayı birden kapsar; o sayfa bölünmez
        let ayir: Int32 = s.yari != nil || s.duzeltilmis != nil ? 1 : (s.ayirma != 0 ? Int32(s.ayirma) : (Ayarlar.ayir ? 0 : 1))
        let duz = Ayarlar.duz && s.duzlestirme, parmak = Ayarlar.parmak && s.duzlestirme, yon = Ayarlar.yon && !s.elleDondu && s.yari == nil
        let komsu = Ayarlar.komsu && s.duzlestirme && s.yari == nil
        let numara = Ayarlar.numara, mod = Int32(Ayarlar.motor)
        let belge = kitap.belgeMi; let otomatik = kitap.dilOtomatik; var dil = kitap.kitapDili
        kuyruk.async {
            var kimlikler = [sid]
            do {
                try autoreleasepool {
                    let m = try self.motor(); let t0 = CACurrentMediaTime()
                    let eski = ProcessInfo.processInfo.physicalMemory < 2_800_000_000
                    let yatay = (Goruntu.oku(kaynak, kenar: 64)).map { $0.width > $0.height } ?? false
                    guard let g = Goruntu.oku(kaynak, kenar: ayir != 1 && yatay || belge || s.kirpma != nil ? (eski ? 3000 : 3800) : (eski ? 2200 : 2800)), var ham = Goruntu.ham(g, m) else { throw Hata.goruntu }
                    if s.ceyrek != 0 { ham = IosCore.shared.rotated(img: ham, quarters: Int32(s.ceyrek)) }
                    let h = try m.prepare(src: ham, orient: yon, spread: ayir, flatten: duz, finger: parmak, doc: belge, crop: s.kirpma, alone: komsu)
                    let resimler = h.images.compactMap { Goruntu.resim($0) }
                    guard resimler.count == h.images.count else { throw Hata.goruntu }
                    let veriler = resimler.map { $0.jpegData(compressionQuality: 0.9) ?? Data() }
                    let yarilar = h.halves.map { Goruntu.resim($0)?.jpegData(compressionQuality: 0.92) ?? Data() }
                    var silindi = false
                    DispatchQueue.main.sync {
                        guard depo.sayfa(k, sid) != nil else { silindi = true; return }
                        for (i, v) in veriler.enumerated() {
                            let r = h.images[i]
                            if i == 1 {
                                var y = Sayfa(id: sid + 500_000_000_000_000, ozgun: s.ozgun); while depo.sayfa(k, y.id) != nil { y.id += 1 }
                                y.es = sid; y.elleDondu = true; y.durum = .okunuyor; y.tekrarDegil = s.tekrarDegil; kimlikler.append(y.id)
                                depo.degistir(k) { b in if let j = b.sayfalar.firstIndex(where: { $0.id == sid }) { b.sayfalar.insert(y, at: j + 1); b.sayfalar[j].es = y.id } }
                            }
                            let id = kimlikler[i], ad = "sayfa_\(id)_\(Int(Date().timeIntervalSince1970 * 1000)).jpg"
                            try? v.write(to: depo.dosya(k, ad), options: .atomic)
                            let eski = depo.sayfa(k, id)?.gorsel
                            depo.degistir(k, id) {
                                $0.gorsel = ad; $0.en = Int(r.width); $0.boy = Int(r.height); $0.uyari = h.notes[i].isEmpty ? nil : h.notes[i] == "kenar" ? tx("Belgenin kenarları bulunamadı, fotoğrafın tamamı kullanıldı. Köşeleri \"Kenarları düzelt\" ile ayarlayabilirsiniz.", "The edges of the document were not found, so the whole photo was used. You can set the corners with \"Adjust edges\".", "No se encontraron los bordes del documento, así que se usó la foto entera. Puedes fijar las esquinas con “Ajustar bordes”.") : tx("Parmak yazının bir kısmını kapatıyor; o kısım okunamaz. Sayfayı yeniden çekin.", "A finger covers part of the text, which cannot be read. Capture this page again.", "Un dedo tapa parte del texto, que no se puede leer. Vuelve a capturar esta página.")
                                if veriler.count == 2 { let y = "yari_\(id).jpg"; try? yarilar[i].write(to: depo.dosya(k, y), options: .atomic); $0.yari = y; $0.ceyrek = 0; $0.elleDondu = true }
                                else { if let c = h.crop { $0.kirpma = c }; $0.ceyrek = (s.ceyrek + Int(h.quarters)) % 4; if h.quarters != 0 { $0.elleDondu = true } }
                            }
                            if let e = eski { try? FileManager.default.removeItem(at: depo.dosya(k, e)) }
                        }
                        hazir?(resimler)
                    }
                    if silindi { throw Hata.silindi }
                    let t1 = CACurrentMediaTime(); defer { print("SURE hazırlık=\(String(format: "%.1f", t1 - t0)) okuma=\(String(format: "%.1f", CACurrentMediaTime() - t1)) sayfa=\(h.images.count) motor=\(mod)") }
                    for (i, r) in h.images.enumerated() {
                        let id = kimlikler[i], n = Float(h.images.count)
                        func okuDil(_ d: String) throws -> OcrPageResult { try m.recognize(img: r, lang: d, mode: mod, stripNumbers: numara, onProgress: { p in DispatchQueue.main.async { ilerleme?((Float(i) + p.floatValue) / n) } },
                                                onWords: { w in guard kelime != nil else { return }; let q = Self.kutular(w); DispatchQueue.main.async { kelime?(i, q) } }) }
                        var c = try okuDil(dil)
                        // Sayfa öteki dildeymiş: o dilin modeli ve sözlüğüyle bir kez daha okunur
                        if otomatik, let g = IosCore.shared.detectLanguage(text: c.text), g != dil { dil = g; c = try okuDil(g) }
                        let sonuc = c, okunan = dil
                        let js = IosCore.shared.encode(r: sonuc), q = Self.kutular(sonuc.words)
                        DispatchQueue.main.sync {
                            guard depo.sayfa(k, id) != nil else { return }
                            try? js.data(using: .utf8)?.write(to: depo.kelimeDosyasi(k, id), options: .atomic)
                            depo.degistir(k, id) { $0.durum = .tamam; $0.metin = sonuc.text; $0.dil = okunan; $0.basili = { $0 > 0 ? $0 : nil }(Int(IosCore.shared.printed(r: sonuc))); $0.kelime = q.count; $0.dusuk = q.filter { $0.guven < Ayarlar.dusukGuven }.count
                                if $0.uyari == nil, IosCore.shared.shaky(r: sonuc) { $0.uyari = tx("Fotoğraf titrek ya da çok bulanık; birçok sözcük yanlış okunmuş olabilir. Sayfayı yeniden çekin.", "The photo is shaky or too blurry; many words may be wrong. Capture this page again.", "La foto está movida o demasiado borrosa; muchas palabras pueden estar mal. Vuelve a capturar esta página.") } }
                            depo.degistir(k) { $0.diliYenile() }
                            self.tekrarBak(k, id); kelime?(i, q)
                        }
                    }
                }
                IosCore.shared.collect()
                let ids = kimlikler; DispatchQueue.main.async { bitti(.success(ids)) }
            } catch {
                let ids = kimlikler
                DispatchQueue.main.async { for id in ids { depo.degistir(k, id) { if $0.durum != .tamam { $0.durum = .hata; $0.hata = error.localizedDescription } } }; bitti(.failure(error)) }
            }
        }
    }

    static func kutular(_ w: [WordBox]) -> [Kutu] { w.map { Kutu(r: CGRect(x: CGFloat($0.x), y: CGFloat($0.y), width: CGFloat($0.w), height: CGFloat($0.h)), guven: $0.conf) } }

    /// Aynı sayfa iki kez çekildiyse işaretler; işaretli sayfa dışa aktarılmaz.
    func tekrarBak(_ k: UUID, _ s: Int64) {
        guard let b = Depo.ortak.kitap(k) else { return }
        let hep = b.sayfalar.enumerated().map { i, p in DupLinks.Page(id: p.id, position: Int32(i), dupOf: p.tekrar.map { KotlinLong(value: $0) }, keep: p.tekrarDegil, done: p.durum == .tamam, text: p.gecerliMetin) }
        guard let h = hep.first(where: { $0.id == s }) else { return }
        let d = IosCore.shared.duplicateOf(target: h, all: hep); Depo.ortak.degistir(k, s) { $0.tekrar = d < 0 ? nil : d }
    }
}
