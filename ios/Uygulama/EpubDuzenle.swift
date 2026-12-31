import SwiftUI
import UniformTypeIdentifiers
import KitapCore

/// Dışarıdan gelen tek EPUB'un düzenlenmesi. Kopya ve taslak uygulamanın kendi alanında durur; özgün dosyaya dokunulmaz.
enum EpubIs {
    struct Hata: LocalizedError { let m: String; var errorDescription: String? { m } }
    static let kok = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("epub", isDirectory: true)
    private static let kuyruk = DispatchQueue(label: "epub.yaz")
    private static var kopya: URL { kok.appendingPathComponent("kitap.epub") }
    private static var taslak: URL { kok.appendingPathComponent("taslak.json") }
    private static var adDosyasi: URL { kok.appendingPathComponent("ad.txt") }
    static func temizle() { kuyruk.sync { try? FileManager.default.removeItem(at: kok) } }
    /// Yarım kalan düzenlemenin adı
    static func yarim() -> String? { kuyruk.sync { let f = FileManager.default; return f.fileExists(atPath: taslak.path) && f.fileExists(atPath: kopya.path) ? ad() : nil } }
    static func ad() -> String { (try? String(contentsOf: adDosyasi, encoding: .utf8)) ?? "EPUB" }

    private static func baslat(_ u: URL, _ t: String?) throws -> EpubBook {
        do { return try IosCore.shared.openEpub(path: u.path, state: t) } catch {
            switch ((error as NSError).userInfo["KotlinException"] as? EpubError)?.kind {
            case "korumali": throw Hata(m: tx("Bu kitap kopya korumalı; düzenlenemez.", "This book is copy-protected and cannot be edited.", "Este libro está protegido contra copia y no se puede editar."))
            case "epub-degil": throw Hata(m: tx("Bu dosya bir EPUB kitabı değil.", "This file is not an EPUB book.", "Este archivo no es un libro EPUB."))
            default: throw Hata(m: tx("Kitap açılamadı; dosya bozuk olabilir.", "The book could not be opened; the file may be damaged.", "No se pudo abrir el libro; puede que el archivo esté dañado."))
            }
        }
    }
    static func ac(_ u: URL) throws -> EpubBook {
        let izin = u.startAccessingSecurityScopedResource(); defer { if izin { u.stopAccessingSecurityScopedResource() } }
        let g = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".epub"); defer { try? FileManager.default.removeItem(at: g) }
        try FileManager.default.copyItem(at: u, to: g); _ = try baslat(g, nil)
        temizle(); try FileManager.default.createDirectory(at: kok, withIntermediateDirectories: true); try FileManager.default.moveItem(at: g, to: kopya); try Data(u.deletingPathExtension().lastPathComponent.utf8).write(to: adDosyasi); return try baslat(kopya, nil)
    }
    static func surdur() throws -> EpubBook { try baslat(kopya, kuyruk.sync { try? String(contentsOf: taslak, encoding: .utf8) }) }
    static func yaz(_ b: EpubBook) { kuyruk.async { if b.state.empty { try? FileManager.default.removeItem(at: taslak) } else { try? Data(b.state.encode().utf8).write(to: taslak, options: .atomic) } } }
    static func kapakYaz(_ r: UIImage, _ bicim: String) throws -> String {
        let o = min(1, 2200 / max(r.size.width * r.scale, r.size.height * r.scale, 1)), b = CGSize(width: max(1, r.size.width * r.scale * o), height: max(1, r.size.height * r.scale * o)); let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true
        let k = UIGraphicsImageRenderer(size: b, format: f).image { _ in r.draw(in: CGRect(origin: .zero, size: b)) }; guard let d = bicim == "png" ? k.pngData() : k.jpegData(compressionQuality: 0.9) else { throw Hata(m: "") }
        let ad = "kapak_\(Int(Date().timeIntervalSince1970 * 1000)).\(bicim)"; try d.write(to: kok.appendingPathComponent(ad)); return ad
    }
    static func kapak(_ b: EpubBook, _ yeni: String?) -> UIImage? { if let y = yeni { return UIImage(contentsOfFile: kok.appendingPathComponent(y).path) }; return IosCore.shared.epubCover(b: b).flatMap { UIImage(data: $0) } }
    static func cikar(_ b: EpubBook, _ ad: String) throws -> URL {
        let k = FileManager.default.temporaryDirectory.appendingPathComponent("epub-cikti", isDirectory: true); try? FileManager.default.removeItem(at: k); try FileManager.default.createDirectory(at: k, withIntermediateDirectories: true)
        let u = k.appendingPathComponent(ad + ".epub"); try IosCore.shared.writeEpub(book: b, path: u.path, images: kok.path); return u
    }
}

final class EpubModeli: ObservableObject {
    @Published private(set) var kitap: EpubBook?
    @Published private(set) var satirlar: [EpubLine] = []
    @Published private(set) var bolumler: [EpubChapter] = []
    @Published private(set) var bulunan: [String] = []
    @Published private(set) var geri: [EpubBook] = []
    @Published private(set) var mesgul: String?
    @Published var bilgi: String?
    @Published private(set) var yarim: String? = EpubIs.yarim()
    private(set) var dil = "tr", ad = "EPUB"
    private var surum = 0, arama = 0
    func ac(_ f: @escaping () throws -> EpubBook) {
        mesgul = tx("Kitap açılıyor…", "Opening the book…", "Abriendo el libro…"); bilgi = nil
        DispatchQueue.global(qos: .userInitiated).async { let r = Result { try f() }; DispatchQueue.main.async { self.mesgul = nil; self.yarim = EpubIs.yarim()
            switch r { case .success(let b): self.ad = EpubIs.ad(); self.geri = []; let l = b.info.language; self.dil = l.isEmpty ? "tr" : l; self.goster(b); case .failure(let e): self.bilgi = e.localizedDescription } } }
    }
    private func goster(_ b: EpubBook) { surum += 1; let s = surum; if kitap != nil { kitap = b }; DispatchQueue.global(qos: .userInitiated).async { let l = b.lines(), c = b.chapters; DispatchQueue.main.async { if s == self.surum { self.kitap = b; self.satirlar = l; self.bolumler = c } } } }
    /// Yoğun işlem arka planda; bu sırada başka değişiklik yapılmadıysa uygulanır.
    func uygula(_ f: @escaping (EpubBook) -> EpubBook) { guard let o = kitap else { return }; DispatchQueue.global(qos: .userInitiated).async { let y = f(o); DispatchQueue.main.async { guard self.kitap === o, y !== o, !y.state.isEqual(o.state) else { return }; self.geri = Array((self.geri + [o]).suffix(60)); EpubIs.yaz(y); self.goster(y) } } }
    func geriAl() { guard let o = geri.popLast() else { return }; EpubIs.yaz(o); goster(o) }
    func ara(_ t: String, _ harf: Bool, _ tam: Bool) { arama += 1; let s = arama, d = dil; guard let b = kitap, !t.trimmingCharacters(in: .whitespaces).isEmpty else { bulunan = []; return }; DispatchQueue.global(qos: .userInitiated).async { let r = b.find(find: t, lang: d, case: harf, whole: tam); DispatchQueue.main.async { if s == self.arama { self.bulunan = r } } } }
    func cikar(_ ad: String, _ bitti: @escaping (URL) -> Void) { guard let b = kitap else { return }; mesgul = tx("EPUB hazırlanıyor…", "Preparing the EPUB…", "Preparando el EPUB…"); DispatchQueue.global(qos: .userInitiated).async { let r = Result { try EpubIs.cikar(b, ad) }; DispatchQueue.main.async { self.mesgul = nil; switch r { case .success(let u): bitti(u); case .failure(let e): self.bilgi = tx("EPUB oluşturulamadı: \(e.localizedDescription)", "Could not create the EPUB: \(e.localizedDescription)", "No se pudo crear el EPUB: \(e.localizedDescription)") } } } }
}

private enum EpubPencere: Identifiable { case oge(EpubLine), bolumler, kunye, al; var id: String { switch self { case .oge(let l): return l.key; case .bolumler: return "bolumler"; case .kunye: return "kunye"; case .al: return "al" } } }

/// Dışarıdan gelen bir EPUB'u açıp düzenleme.
struct EpubGorunumu: View {
    var ilk: URL?; var deneme = ""
    @StateObject private var m = EpubModeli()
    @State private var pencere: EpubPencere?
    @State private var dosya = false
    @State private var birak = false
    @State private var sifirla = false
    @State private var arama = false
    @State private var bul = ""
    @State private var yerine = ""
    @State private var harf = false
    @State private var tam = false
    @State private var sira = 0
    @State private var git: String?
    @State private var paylas: Paylas?
    @State private var basladi = false

    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea()
            if m.kitap == nil || m.satirlar.isEmpty { bos } else { VStack(spacing: 0) {
                if arama { aramaKutusu }; if let x = m.mesgul { HStack(spacing: 10) { ProgressView(); Text(x).font(.subheadline) }.padding(8) }; if let b = m.bilgi { bilgiSatiri(b) }; liste
                if !arama { Button { pencere = .al } label: { Text(tx("EPUB'u al", "Get the EPUB", "Obtener el EPUB")).frame(maxWidth: .infinity, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent).disabled(m.mesgul != nil).sutun(520).padding(12).background(Renk.kart.ignoresSafeArea(edges: .bottom)) }
            } }
        }
        .navigationTitle(baslik).navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItemGroup(placement: .navigationBarTrailing) { if m.kitap != nil {
            Button { m.geriAl() } label: { Image(systemName: "arrow.uturn.backward") }.disabled(m.geri.isEmpty).accessibilityLabel(tx("Geri al", "Undo", "Deshacer"))
            Button { arama.toggle() } label: { Image(systemName: "magnifyingglass") }.accessibilityLabel(tx("Bul ve değiştir", "Find and replace", "Buscar y reemplazar"))
            Menu {
                Button { pencere = .bolumler } label: { Label(tx("Bölümler", "Chapters", "Capítulos"), systemImage: "list.bullet") }
                Button { pencere = .kunye } label: { Label(tx("Künye ve kapak", "Book details and cover", "Datos y cubierta"), systemImage: "book.closed") }
                Button { basla() } label: { Label(tx("Başka EPUB aç", "Open another EPUB", "Abrir otro EPUB"), systemImage: "folder") }
                Button(role: .destructive) { sifirla = true } label: { Label(tx("Özgün hâline dön", "Go back to the original", "Volver al original"), systemImage: "arrow.counterclockwise") }.disabled(m.kitap?.state.empty ?? true)
            } label: { Image(systemName: "ellipsis.circle") }.accessibilityLabel(tx("Diğer", "More", "Más"))
        } } }
        .fileImporter(isPresented: $dosya, allowedContentTypes: [.epub]) { if case .success(let u) = $0 { m.ac { try EpubIs.ac(u) } } }
        .sheet(item: $pencere) { p in switch p {
            case .oge(let l): EpubOge(m: m, l: l)
            case .bolumler: EpubBolumler(m: m) { c in pencere = nil; if let k = m.kitap { git = k.lineOf(c: c) } }
            case .kunye: EpubKunye(m: m)
            case .al: AdSor(ad: m.ad) { a in pencere = nil; m.cikar(a) { u in DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { paylas = Paylas(urls: [u]) } } }
        } }
        .background(EmptyView().sheet(item: $paylas) { PaylasPenceresi(urls: $0.urls) })
        .alert(tx("Başka kitap açılsın mı?", "Open another book?", "¿Abrir otro libro?"), isPresented: $birak) { Button(tx("Kitap seç", "Choose a book", "Elegir un libro"), role: .destructive) { dosya = true }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { Text(tx("Yarım kalan düzenleme silinir. Bitirdiyseniz önce “EPUB'u al” ile kaydedin.", "The unfinished edit is removed. If you are done with it, save it first with “Get the EPUB”.", "Se eliminará la edición sin terminar. Si ya está lista, guárdala antes con “Obtener el EPUB”.")) }
        .background(EmptyView().alert(tx("Özgün hâline dönülsün mü?", "Go back to the original?", "¿Volver al original?"), isPresented: $sifirla) { Button(tx("Değişiklikleri kaldır", "Discard changes", "Descartar cambios"), role: .destructive) { m.uygula { $0.fresh() } }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { Text(tx("Bu kitapta yaptığınız bütün değişiklikler kalkar. Ekrandan çıkmadan Geri al ile getirebilirsiniz.", "All the changes you made to this book are removed. You can bring them back with Undo until you leave.", "Se quitan todos los cambios hechos en este libro. Puedes recuperarlos con Deshacer hasta que salgas.")) })
        .onAppear { guard !basladi else { return }; basladi = true; if let u = ilk { m.ac { try EpubIs.ac(u) } } }
        .onChange(of: bul) { _ in sira = 0; ara() }.onChange(of: harf) { _ in sira = 0; ara() }.onChange(of: tam) { _ in sira = 0; ara() }.onChange(of: arama) { _ in ara() }
        .onReceive(m.$satirlar) { l in DispatchQueue.main.async { ara(); if !l.isEmpty { ornekAc() } } }
        .onReceive(m.$bulunan) { b in if let i = b.first, sira == 0 { git = i } }
    }
    private var baslik: String { guard let k = m.kitap else { return tx("EPUB düzenle", "Edit an EPUB", "Editar un EPUB") }; let t = k.info.title; return t.isEmpty ? m.ad : t }
    private func basla() { if m.kitap?.state.empty ?? (m.yarim == nil) { dosya = true } else { birak = true } }
    private func ara() { m.ara(arama ? bul : "", harf, tam) }
    /// Ekran görüntüsü denemeleri (-ekran epub-…)
    private func ornekAc() { guard deneme.contains("-"), pencere == nil, !arama else { return }; DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { switch deneme { case "epub-oge": pencere = m.satirlar.first { $0.kind == .text && $0.text.count > 60 }.map { .oge($0) }; case "epub-bolum": pencere = .bolumler; case "epub-kunye": pencere = .kunye; case "epub-bul": arama = true; bul = "bir"; tam = true; default: break } } }

    private var bos: some View {
        VStack(spacing: 16) {
            if let x = m.mesgul { ProgressView(); Text(x) } else if m.kitap != nil { ProgressView() } else {
                if let y = m.yarim { VStack(alignment: .leading, spacing: 8) { Text(tx("Yarım kalan düzenleme", "Unfinished edit", "Edición sin terminar")).font(.subheadline.weight(.semibold)).foregroundColor(Renk.vurgu); Text(y).font(.headline); Button { m.ac { try EpubIs.surdur() } } label: { Text(tx("Devam et", "Continue", "Continuar")).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent) }.frame(maxWidth: .infinity, alignment: .leading).padding(16).background(Renk.kart).cornerRadius(12) }
                Text(tx("Elinizdeki bir EPUB kitabı açın: metni, başlıkları, bölümleri, içindekileri, künyeyi ve kapağı değiştirebilirsiniz.", "Open an EPUB book you have: you can change its text, headings, chapters, contents, details and cover.", "Abre un libro EPUB que tengas: puedes cambiar el texto, los títulos, los capítulos, el índice, los datos y la cubierta.")).multilineTextAlignment(.center)
                Button { basla() } label: { Text(tx("EPUB seç", "Choose an EPUB", "Elegir un EPUB")).frame(minWidth: 160, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                Text(tx("Özgün dosya değişmez; yeni bir EPUB alırsınız. Kopya korumalı kitaplar açılmaz.", "The original file does not change; you get a new EPUB. Copy-protected books cannot be opened.", "El archivo original no cambia; obtienes un EPUB nuevo. Los libros protegidos contra copia no se abren.")).font(.footnote).foregroundColor(.secondary).multilineTextAlignment(.center)
                if let b = m.bilgi { Text(b).font(.subheadline).foregroundColor(.red).multilineTextAlignment(.center) }
            }
        }.padding(28).sutun(520)
    }
    private var aramaKutusu: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 14) { TextField(tx("Bul", "Find", "Buscar"), text: $bul).textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                Button { gec(-1) } label: { Image(systemName: "chevron.up") }.disabled(m.bulunan.count < 2).accessibilityLabel(tx("Önceki", "Previous", "Anterior")); Button { gec(1) } label: { Image(systemName: "chevron.down") }.disabled(m.bulunan.count < 2).accessibilityLabel(tx("Sonraki", "Next", "Siguiente")) }
            TextField(tx("Yerine yaz", "Replace with", "Reemplazar por"), text: $yerine).textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
            ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 8) { Secim(ad: tx("Tam sözcük", "Whole word", "Palabra completa"), acik: tam) { tam.toggle() }; Secim(ad: tx("Büyük/küçük harf", "Match case", "Mayúsculas"), acik: harf) { harf.toggle() } } }
            HStack { if !bul.isEmpty { Text(m.bulunan.isEmpty ? tx("Bulunamadı", "Not found", "Sin resultados") : "\(min(sira, m.bulunan.count - 1) + 1) / \(m.bulunan.count)").font(.footnote).foregroundColor(.secondary) }; Spacer()
                Button(tx("Tümünü değiştir", "Replace all", "Reemplazar todo")) { let a = bul, y = yerine, d = m.dil, h = harf, t = tam; m.uygula { o in let r = o.replaceAll(find: a, with: y, lang: d, case: h, whole: t); DispatchQueue.main.async { m.bilgi = tx("\(r.count) yer değiştirildi", "\(r.count) replaced", "Reemplazos: \(r.count)") }; return r.book } }.font(.subheadline.weight(.semibold)).disabled(m.bulunan.isEmpty || bul == yerine) }
        }.padding(12).background(Renk.kart)
    }
    private func gec(_ d: Int) { let n = m.bulunan.count; guard n > 0 else { return }; sira = (min(sira, n - 1) + d + n) % n; git = m.bulunan[sira] }
    private func bilgiSatiri(_ b: String) -> some View { HStack { Text(b).font(.subheadline); Spacer(); Button { m.bilgi = nil } label: { Image(systemName: "xmark") }.accessibilityLabel(tx("Kapat", "Close", "Cerrar")) }.padding(12).background(Renk.vurgu.opacity(0.18)) }
    private var liste: some View {
        ScrollViewReader { y in
            List { ForEach(m.satirlar, id: \.key) { l in Button { if l.block >= 0 && l.kind != .image { pencere = .oge(l) } } label: { satir(l) }.buttonStyle(.plain).id(l.key) }.listRowSeparator(.hidden).listRowBackground(Color.clear).listRowInsets(EdgeInsets(top: 5, leading: 20, bottom: 5, trailing: 20)) }.listStyle(.plain).saydam().sutun(720)
                .onChange(of: git) { g in if let g = g { y.scrollTo(g, anchor: g.hasPrefix("c") ? .top : .center); DispatchQueue.main.async { git = nil } } }
        }
    }
    private func isaretli(_ t: String) -> AttributedString {
        var a = AttributedString(t); guard arama, !bul.isEmpty, let k = m.kitap else { return a }
        for s in k.spans(text: t, find: bul, lang: m.dil, case: harf, whole: tam) { if let r = Range(NSRange(location: s.intValue, length: (bul as NSString).length), in: t), let u = AttributedString.Index(r.lowerBound, within: a), let v = AttributedString.Index(r.upperBound, within: a) { a[u..<v].backgroundColor = Renk.vurgu; a[u..<v].foregroundColor = Renk.vurguUstu } }
        return a
    }
    @ViewBuilder private func satir(_ l: EpubLine) -> some View {
        let secili = arama && !m.bulunan.isEmpty && m.bulunan[min(sira, m.bulunan.count - 1)] == l.key
        Group {
            if l.block < 0 { Text(l.text).font(.subheadline.weight(.semibold)).foregroundColor(Renk.vurgu).padding(.top, 18).frame(maxWidth: .infinity, alignment: .leading) }
            else if l.kind == .image { Text(tx("Resim", "Picture", "Imagen")).font(.footnote).foregroundColor(.secondary).frame(maxWidth: .infinity).padding(12).background(Renk.kart).cornerRadius(6) }
            else if l.kind == .title { Text(isaretli(l.text)).font(.system(.title2, design: .serif).bold()).multilineTextAlignment(.center).padding(.top, 16).padding(.bottom, 6).frame(maxWidth: .infinity) }
            else if l.kind == .heading { Text(isaretli(l.text)).font(.system(.headline, design: .serif)).multilineTextAlignment(.center).padding(.top, 8).frame(maxWidth: .infinity) }
            else { (Text(l.kind == .item ? "•  " : "") + Text(isaretli(l.text))).font(.system(.body, design: .serif)).lineSpacing(3).frame(maxWidth: .infinity, alignment: .leading) }
        }.padding(.vertical, 2).background(secili ? Renk.vurgu.opacity(0.18) : Color.clear).contentShape(Rectangle())
    }
}

private struct EpubOge: View {
    @ObservedObject var m: EpubModeli
    let l: EpubLine
    @Environment(\.dismiss) private var kapat
    @State private var metin: String
    @State private var tur: EpubKind?
    init(m: EpubModeli, l: EpubLine) { self.m = m; self.l = l; _metin = State(initialValue: l.text); _tur = State(initialValue: l.kind) }
    private func bitir(_ f: @escaping (EpubBook) -> EpubBook) { kapat(); m.uygula(f) }
    private func kaydet() { let x = l, n = metin, t = tur; bitir { b in var y = b; if let t = t, t != x.kind { y = y.setKind(path: x.path, block: x.block, kind: t) }; return n == x.text ? y : y.setText(path: x.path, block: x.block, new: n) } }
    private var baslik: String { l.kind == .title ? tx("Bölüm başlığı", "Chapter title", "Título de capítulo") : l.kind == .heading ? tx("Ara başlık", "Heading", "Subtítulo") : l.kind == .item ? tx("Liste maddesi", "List item", "Elemento de lista") : tx("Paragraf", "Paragraph", "Párrafo") }
    var body: some View {
        let b = m.kitap?.blocks(path: l.path), x = b.flatMap { Int(l.block) < $0.count ? $0[Int(l.block)] : nil }
        NavigationView {
            ScrollView { VStack(alignment: .leading, spacing: 14) {
                if x?.canChange == true { ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 8) {
                    Secim(ad: tx("Bölüm başlığı", "Chapter title", "Título de capítulo"), acik: tur == .title) { tur = .title }; Secim(ad: tx("Ara başlık", "Heading", "Subtítulo"), acik: tur == .heading) { tur = .heading }; Secim(ad: tx("Paragraf", "Paragraph", "Párrafo"), acik: tur == .text) { tur = .text } }.padding(1) } }
                TextEditor(text: $metin).font(.system(.body, design: .serif)).lineSpacing(4).frame(minHeight: 220).seffafYazi().padding(8).background(Renk.kart).cornerRadius(8).accessibilityLabel(baslik)
                Text(tur == .title ? tx("Bölüm başlıkları içindekilere girer.", "Chapter titles are listed in the contents.", "Los títulos de capítulo aparecen en el índice.") : x?.splits == true ? tx("Satır başı yapınca paragraf ikiye bölünür. Değiştirmediğiniz sözcüklerin italik, kalın ve bağlantıları kalır.", "A line break splits the paragraph in two. Words you leave alone keep their italics, bold and links.", "Un salto de línea divide el párrafo en dos. Las palabras que no toques conservan cursivas, negritas y enlaces.") : tx("Değiştirmediğiniz sözcüklerin italik, kalın ve bağlantıları kalır.", "Words you leave alone keep their italics, bold and links.", "Las palabras que no toques conservan cursivas, negritas y enlaces.")).font(.footnote).foregroundColor(.secondary)
                HStack(spacing: 10) {
                    if m.kitap?.canMergeUp(path: l.path, block: l.block) == true { Button(tx("Öncekiyle birleştir", "Join with previous", "Unir con el anterior")) { let y = l, n = metin; bitir { b in (n == y.text ? b : b.setText(path: y.path, block: y.block, new: n)).mergeUp(path: y.path, block: y.block) } }.buttonStyle(.bordered) }
                    Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { let y = l; bitir { $0.delete(path: y.path, block: y.block) } }.buttonStyle(.bordered)
                }
            }.padding(16).sutun() }.background(Renk.zemin.ignoresSafeArea()).navigationTitle(baslik).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Kaydet", "Save", "Guardar")) { kaydet() } } }
        }.navigationViewStyle(.stack).interactiveDismissDisabled(metin != l.text)
    }
}

private struct EpubBolumler: View {
    @ObservedObject var m: EpubModeli
    let ac: (EpubChapter) -> Void
    @Environment(\.dismiss) private var kapat
    @State private var ad: EpubChapter?
    @State private var silinen: EpubChapter?
    var body: some View {
        NavigationView {
            List { ForEach(m.bolumler, id: \.index) { s in HStack {
                Button { ac(s) } label: { Text(s.title.isEmpty ? tx("Adsız bölüm", "Untitled chapter", "Capítulo sin título") : s.title).font(.system(s.level > 1 ? .subheadline : .body, design: .serif)).foregroundColor(.primary).padding(.leading, CGFloat(min(max(s.level - 1, 0), 4)) * 16).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle()) }.buttonStyle(.plain)
                Menu { if let k = m.kitap { islemler(k, s) } } label: { Image(systemName: "ellipsis.circle").font(.title3).frame(width: 40, height: 40) }.accessibilityLabel(tx("Bölüm işlemleri", "Chapter actions", "Acciones del capítulo"))
            }.listRowBackground(Renk.kart) } }.listStyle(.insetGrouped).saydam()
                .navigationTitle(tx("Bölümler", "Chapters", "Capítulos")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(tx("Bitti", "Done", "Listo")) { kapat() } } }
                .alert(tx("Bölüm silinsin mi?", "Delete this chapter?", "¿Eliminar este capítulo?"), isPresented: Binding(get: { silinen != nil }, set: { if !$0 { silinen = nil } }), presenting: silinen) { s in Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { m.uygula { $0.deleteChapter(chapter: s.index) } }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { s in Text(tx("“\(s.title)” ve alt bölümleri bütün metniyle kitaptan çıkar. Geri al ile getirebilirsiniz.", "“\(s.title)” and its sections leave the book with all their text. You can bring it back with Undo.", "“\(s.title)” y sus secciones se quitan del libro con todo su texto. Puedes recuperarlo con Deshacer.")) }
                .sheet(isPresented: Binding(get: { ad != nil }, set: { if !$0 { ad = nil } })) { if let s = ad { BolumAdi(ad: s.title) { y in m.uygula { $0.rename(chapter: s.index, title: y) } } } }
        }.navigationViewStyle(.stack)
    }
    @ViewBuilder private func islemler(_ k: EpubBook, _ s: EpubChapter) -> some View {
        Button { ad = s } label: { Label(tx("Yeniden adlandır", "Rename", "Cambiar el nombre"), systemImage: "pencil") }
        if k.canMove(chapter: s.index, by: -1) { Button { m.uygula { $0.move(chapter: s.index, by: -1) } } label: { Label(tx("Yukarı taşı", "Move up", "Subir"), systemImage: "arrow.up") } }
        if k.canMove(chapter: s.index, by: 1) { Button { m.uygula { $0.move(chapter: s.index, by: 1) } } label: { Label(tx("Aşağı taşı", "Move down", "Bajar"), systemImage: "arrow.down") } }
        if k.canDelete(chapter: s.index) { Button(role: .destructive) { silinen = s } label: { Label(tx("Bölümü sil", "Delete chapter", "Eliminar capítulo"), systemImage: "trash") } }
    }
}

private struct EpubKunye: View {
    @ObservedObject var m: EpubModeli
    @Environment(\.dismiss) private var kapat
    @State private var ad: String
    @State private var yazar: String
    @State private var yayin: String
    @State private var yil: String
    @State private var kapak: String?
    @State private var resim: UIImage?
    @State private var foto = false
    @State private var hata = false
    private let once: EpubInfo?
    init(m: EpubModeli) { self.m = m; let i = m.kitap?.info; once = i; _ad = State(initialValue: i?.title ?? ""); _yazar = State(initialValue: i?.authors ?? ""); _yayin = State(initialValue: i?.publisher ?? ""); _yil = State(initialValue: i?.date ?? ""); _kapak = State(initialValue: m.kitap?.newCover) }
    var body: some View {
        NavigationView {
            Form {
                Section { HStack(spacing: 16) { ZStack { Color.gray.opacity(0.12); if let r = resim { Image(uiImage: r).resizable().aspectRatio(contentMode: .fit) } else { Text(tx("Kapak yok", "No cover", "Sin cubierta")).font(.footnote).foregroundColor(.secondary) } }.frame(width: 90, height: 128).accessibilityLabel(tx("Kapak", "Cover", "Cubierta"))
                    VStack(alignment: .leading) { Button(tx("Kapağı değiştir", "Change the cover", "Cambiar la cubierta")) { foto = true }; if hata { Text(tx("Bu resim açılamadı.", "This picture could not be opened.", "No se pudo abrir esta imagen.")).font(.footnote).foregroundColor(.red) } } } }
                Section { TextField(tx("Kitap adı", "Title", "Título"), text: $ad); TextField(tx("Yazar", "Author", "Autor"), text: $yazar); TextField(tx("Yayınevi", "Publisher", "Editorial"), text: $yayin); TextField(tx("Yıl", "Year", "Año"), text: $yil) } footer: { Text(tx("Birden çok yazarı noktalı virgülle ayırın.", "Separate several authors with semicolons.", "Separa varios autores con punto y coma.")) }
            }.saydam().navigationTitle(tx("Künye ve kapak", "Book details and cover", "Datos y cubierta")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }
                ToolbarItem(placement: .confirmationAction) { Button(tx("Kaydet", "Save", "Guardar")) { let n = EpubInfo(title: ad, authors: yazar, publisher: yayin, date: yil, language: once?.language ?? ""), k = kapak; kapat(); m.uygula { b in let y = b.setInfo(n: n); if let k = k, k != b.newCover { return y.setCover(name: k) }; return y } } } }
            .sheet(isPresented: $foto) { FotoSecici { v in guard let i = v.first, let b = m.kitap else { return }; i.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { d, _ in let r = d.flatMap { UIImage(data: $0) }, a = r.flatMap { try? EpubIs.kapakYaz($0, b.coverFormat) }; DispatchQueue.main.async { if let a = a { kapak = a; resim = r; hata = false } else { hata = true } } } } }
        }.navigationViewStyle(.stack).onAppear { if resim == nil, let b = m.kitap { let k = kapak; DispatchQueue.global(qos: .userInitiated).async { let r = EpubIs.kapak(b, k); DispatchQueue.main.async { resim = r } } } }
    }
}
private struct AdSor: View {
    @State var ad: String; let bitti: (String) -> Void
    @Environment(\.dismiss) private var kapat
    var body: some View {
        NavigationView { Form { Section { TextField(tx("Dosya adı", "File name", "Nombre del archivo"), text: $ad) } header: { Text(tx("Dosya adı", "File name", "Nombre del archivo")) } footer: { Text(tx("Sonraki pencerede paylaşabilir, Papyrio'da açabilir ya da Dosyalar'a kaydedebilirsiniz.", "Next you can share it, open it in Papyrio or save it to Files.", "Después podrás compartirlo, abrirlo en Papyrio o guardarlo en Archivos.")) } }.saydam()
            .navigationTitle(tx("EPUB'u al", "Get the EPUB", "Obtener el EPUB")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Devam", "Continue", "Continuar")) { bitti(ad.trimmingCharacters(in: .whitespaces).isEmpty ? "EPUB" : Cikti.dosyaAdi(Kitap(ad: String(ad.prefix(80))))) } } }
        }.navigationViewStyle(.stack)
    }
}
