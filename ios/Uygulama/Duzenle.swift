import SwiftUI
import KitapCore

/// Düzenlenen kitabın durumu. Yoğun işler arka planda yapılır, sonuç ana iş parçacığında yayımlanır.
final class DuzenlemeModeli: ObservableObject {
    @Published private(set) var kitap: EditBook?
    @Published private(set) var satirlar: [EditLine] = []
    @Published private(set) var supheli: [Doubt] = []
    @Published private(set) var bulunan: [Int32] = []
    @Published private(set) var geri: [EditBook] = []
    @Published var hata: String?
    @Published var bilgi: String?
    let kimlik: UUID; private(set) var dil = "tr"
    private var oturum: EditSession?; private var surum = 0, aramaSurumu = 0
    init(_ k: UUID) { kimlik = k }

    func ac() {
        guard let b = Depo.ortak.kitap(kimlik) else { return }; dil = b.kitapDili; surum += 1; let s = surum
        DispatchQueue.global(qos: .userInitiated).async {
            let r = Result { try Cikti.duzenlemeAc(b) }
            DispatchQueue.main.async { guard s == self.surum else { return }
                switch r {
                case .failure(let e): self.hata = e.localizedDescription
                case .success(let o):
                    self.oturum = o; self.goster(o.edit)
                    if o.redone > 0 { self.bilgi = tx("Yeniden okunan ya da yeri değişen \(o.redone) sayfanın metni taramadan yenilendi; öteki düzenlemeleriniz duruyor.", "The text of \(o.redone) page(s) read again or moved was taken from the scan again; your other edits are kept.", "El texto de las páginas leídas de nuevo o movidas (\(o.redone)) se ha tomado otra vez del escaneo; tus otros cambios se conservan.") }
                }
            }
        }
    }
    private func goster(_ b: EditBook) {
        surum += 1; let s = surum; let kaynak = oturum?.sources ?? []
        DispatchQueue.global(qos: .userInitiated).async {
            let r = IosCore.shared.rows(b: b); DispatchQueue.main.async { if s == self.surum { self.kitap = b; self.satirlar = r } }
            let d = b.doubts(sources: kaynak, threshold: Ayarlar.dusukGuven); DispatchQueue.main.async { if s == self.surum { self.supheli = d } }
        }
    }
    func uygula(_ y: EditBook) { guard let e = kitap, !e.isEqual(y) else { return }; geri = Array((geri + [e]).suffix(60)); kitap = y; Duzenlemeler.yaz(kimlik, y); goster(y) }
    func geriAl() { guard let e = geri.popLast() else { return }; kitap = e; Duzenlemeler.yaz(kimlik, e); goster(e) }
    func sifirla() { surum += 1; geri = []; kitap = nil; satirlar = []; supheli = []; Duzenlemeler.sil(kimlik); ac() }
    func ara(_ t: String, _ harf: Bool, _ tam: Bool) {
        aramaSurumu += 1; let s = aramaSurumu, d = dil; guard let b = kitap, !t.trimmingCharacters(in: .whitespaces).isEmpty else { bulunan = []; return }
        DispatchQueue.global(qos: .userInitiated).async { let r = b.find(find: t, lang: d, case: harf, whole: tam).map { $0.int32Value }; DispatchQueue.main.async { if s == self.aramaSurumu { self.bulunan = r } } }
    }
    /// Düzenlenen kitabın `n`. sayfasının görüntüsü
    func gorsel(_ n: Int32) -> URL? {
        guard let p = kitap?.pages, n > 0, Int(n) <= p.count, let s = Int64(p[Int(n) - 1].key), let y = Depo.ortak.sayfa(kimlik, s) else { return nil }
        return Depo.ortak.dosya(kimlik, y.gorsel ?? y.kaynak)
    }
}

private enum Pencere: Identifiable { case oge(EditLine), supheli, bolumler; var id: String { switch self { case .oge(let l): return l.key; case .supheli: return "supheli"; case .bolumler: return "bolumler" } } }

/// Kitabın metni bölümleriyle bir arada düzenlenir. Her değişiklik hemen saklanır; taranan sayfalar değişmez.
struct Duzenle: View {
    let kitap: UUID; var ilk = ""
    @StateObject private var m: DuzenlemeModeli
    @State private var pencere: Pencere?
    @State private var sifirla = false
    @State private var arama = false
    @State private var bul = ""
    @State private var yerine = ""
    @State private var harf = false
    @State private var tam = false
    @State private var sira = 0
    @State private var git: String?
    init(kitap: UUID, ilk: String = "") { self.kitap = kitap; self.ilk = ilk; _m = StateObject(wrappedValue: DuzenlemeModeli(kitap)) }

    var body: some View {
        ZStack {
            Renk.zemin.ignoresSafeArea()
            if m.kitap == nil { if let h = m.hata { Text(h).padding(24) } else { ProgressView() } }
            else { VStack(spacing: 0) { if arama { aramaKutusu }; if let b = m.bilgi { bilgiSatiri(b) }; liste } }
        }
        .navigationTitle(tx("Kitabı düzenle", "Edit the book", "Editar el libro")).navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItemGroup(placement: .navigationBarTrailing) {
            Button { m.geriAl() } label: { Image(systemName: "arrow.uturn.backward") }.disabled(m.geri.isEmpty).accessibilityLabel(tx("Geri al", "Undo", "Deshacer"))
            Button { arama.toggle() } label: { Image(systemName: "magnifyingglass") }.disabled(m.kitap == nil).accessibilityLabel(tx("Bul ve değiştir", "Find and replace", "Buscar y reemplazar"))
            Menu {
                Button { pencere = .bolumler } label: { Label(tx("Bölümler", "Chapters", "Capítulos"), systemImage: "list.bullet") }
                if !m.supheli.isEmpty { Button { pencere = .supheli } label: { Label(tx("Emin olunmayan sözcükler (\(m.supheli.count))", "Uncertain words (\(m.supheli.count))", "Palabras dudosas (\(m.supheli.count))"), systemImage: "questionmark.circle") } }
                Button(role: .destructive) { sifirla = true } label: { Label(tx("Taramadaki hâline dön", "Go back to the scanned text", "Volver al texto escaneado"), systemImage: "arrow.counterclockwise") }
            } label: { Image(systemName: "ellipsis.circle") }.disabled(m.kitap == nil).accessibilityLabel(tx("Diğer", "More", "Más"))
        } }
        .sheet(item: $pencere) { p in
            switch p {
            case .oge(let l): OgeDuzenle(m: m, l: l)
            case .supheli: SupheliGorunumu(m: m)
            case .bolumler: BolumGorunumu(m: m) { b in pencere = nil; git = m.satirlar.first { $0.section == b }?.key }
            }
        }
        .alert(tx("Düzenleme silinsin mi?", "Discard your edits?", "¿Descartar tus cambios?"), isPresented: $sifirla) {
            Button(tx("Düzenlemeyi sil", "Discard", "Descartar"), role: .destructive) { m.sifirla() }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {}
        } message: { Text(tx("Bu ekranda yaptığınız bütün değişiklikler silinir ve kitap taranan sayfalardan yeniden kurulur. Sayfalarda yaptığınız düzeltmeler kalır.", "All the changes you made on this screen are removed and the book is built from the scanned pages again. Corrections made on the pages stay.", "Se eliminan todos los cambios hechos en esta pantalla y el libro se vuelve a formar con las páginas escaneadas. Las correcciones hechas en las páginas se conservan.")) }
        .onAppear { if m.kitap == nil { m.ac() } }
        .onChange(of: bul) { _ in sira = 0; ara() }.onChange(of: harf) { _ in sira = 0; ara() }.onChange(of: tam) { _ in sira = 0; ara() }.onChange(of: arama) { _ in ara() }
        .onChange(of: m.satirlar.count) { _ in ornekAc() }
        .onReceive(m.$satirlar) { _ in DispatchQueue.main.async { ara() } }
        .onReceive(m.$bulunan) { b in if let i = b.first, sira == 0 { git = "b\(i)" } }
    }
    private func ara() { m.ara(arama ? bul : "", harf, tam) }
    /// Ekran görüntüsü denemeleri (-ekran duzenle-…)
    private func ornekAc() {
        guard !ilk.isEmpty, pencere == nil, !m.satirlar.isEmpty else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
            switch ilk { case "duzenle-oge": pencere = m.satirlar.first { $0.kind == .text }.map { .oge($0) }; case "duzenle-supheli": if !m.supheli.isEmpty { pencere = .supheli }; case "duzenle-bolum": pencere = .bolumler; case "duzenle-bul": arama = true; bul = tx("bir", "the", "el"); tam = true; default: break }
        }
    }

    private var aramaKutusu: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 14) {
                TextField(tx("Bul", "Find", "Buscar"), text: $bul).textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                Button { gec(-1) } label: { Image(systemName: "chevron.up") }.disabled(m.bulunan.count < 2).accessibilityLabel(tx("Önceki", "Previous", "Anterior"))
                Button { gec(1) } label: { Image(systemName: "chevron.down") }.disabled(m.bulunan.count < 2).accessibilityLabel(tx("Sonraki", "Next", "Siguiente"))
            }
            TextField(tx("Yerine yaz", "Replace with", "Reemplazar por"), text: $yerine).textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
            ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 8) { Secim(ad: tx("Tam sözcük", "Whole word", "Palabra completa"), acik: tam) { tam.toggle() }; Secim(ad: tx("Büyük/küçük harf", "Match case", "Mayúsculas"), acik: harf) { harf.toggle() } } }
            HStack {
                if !bul.isEmpty { Text(m.bulunan.isEmpty ? tx("Bulunamadı", "Not found", "Sin resultados") : "\(min(sira, m.bulunan.count - 1) + 1) / \(m.bulunan.count)").font(.footnote).foregroundColor(.secondary) }
                Spacer()
                Button(tx("Tümünü değiştir", "Replace all", "Reemplazar todo")) {
                    guard let k = m.kitap else { return }; let r = k.replaceAll(find: bul, with: yerine, lang: m.dil, case: harf, whole: tam)
                    m.uygula(r.book); m.bilgi = tx("\(r.count) yer değiştirildi", "\(r.count) replaced", "Reemplazos: \(r.count)")
                }.font(.subheadline.weight(.semibold)).disabled(m.bulunan.isEmpty || bul == yerine)
            }
        }.padding(12).background(Renk.kart)
    }
    private func gec(_ d: Int) { let n = m.bulunan.count; guard n > 0 else { return }; sira = (min(sira, n - 1) + d + n) % n; git = "b\(m.bulunan[sira])" }
    private func bilgiSatiri(_ b: String) -> some View {
        HStack { Text(b).font(.subheadline); Spacer(); Button { m.bilgi = nil } label: { Image(systemName: "xmark") }.accessibilityLabel(tx("Kapat", "Close", "Cerrar")) }.padding(12).background(Renk.vurgu.opacity(0.18))
    }
    private var liste: some View {
        ScrollViewReader { y in
            List {
                Group {
                    VStack(alignment: .leading, spacing: 10) {
                        if !m.supheli.isEmpty { Button { pencere = .supheli } label: { Label(tx("Emin olunmayan \(m.supheli.count) sözcüğe bak", m.supheli.count == 1 ? "Check 1 uncertain word" : "Check \(m.supheli.count) uncertain words", m.supheli.count == 1 ? "Revisar 1 palabra dudosa" : "Revisar \(m.supheli.count) palabras dudosas"), systemImage: "questionmark.circle").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered) }
                        Text(tx("Düzeltmek için bir paragrafa ya da başlığa dokunun.", "Tap a paragraph or a heading to change it.", "Toca un párrafo o un título para cambiarlo.")).font(.footnote).foregroundColor(.secondary)
                    }
                    ForEach(m.satirlar, id: \.key) { l in Button { if l.block != 0 || l.note != 0 { pencere = .oge(l) } } label: { satir(l) }.buttonStyle(.plain).id(l.key) }
                }.listRowSeparator(.hidden).listRowBackground(Color.clear).listRowInsets(EdgeInsets(top: 5, leading: 20, bottom: 5, trailing: 20))
            }.listStyle(.plain).saydam().sutun(720)
            .onChange(of: git) { g in if let g = g { y.scrollTo(g, anchor: .center); DispatchQueue.main.async { git = nil } } }
        }
    }
    private func isaretli(_ t: String) -> AttributedString {
        var a = AttributedString(t); guard arama, !bul.isEmpty, let k = m.kitap else { return a }
        for s in IosCore.shared.spans(b: k, text: t, find: bul, lang: m.dil, case: harf, whole: tam) {
            if let r = Range(NSRange(location: s.intValue, length: (bul as NSString).length), in: t), let u = AttributedString.Index(r.lowerBound, within: a), let v = AttributedString.Index(r.upperBound, within: a) { a[u..<v].backgroundColor = Renk.vurgu; a[u..<v].foregroundColor = Renk.vurguUstu }
        }
        return a
    }
    @ViewBuilder private func satir(_ l: EditLine) -> some View {
        let secili = arama && !m.bulunan.isEmpty && m.bulunan[min(sira, m.bulunan.count - 1)] == l.block
        Group {
            if l.note != 0 { (Text(l.label + (Int(l.label) == nil ? "  " : ".  ")).bold() + Text(isaretli(l.text))).font(.system(.footnote, design: .serif)).frame(maxWidth: .infinity, alignment: .leading) }
            else if l.block == 0 { Text(l.text).font(.subheadline.weight(.semibold)).foregroundColor(Renk.vurgu).padding(.top, 18).frame(maxWidth: .infinity, alignment: .leading) }
            else if l.kind == .chapter { Text(isaretli(l.text)).font(.system(.title2, design: .serif).bold()).multilineTextAlignment(.center).padding(.top, 24).padding(.bottom, 8).frame(maxWidth: .infinity) }
            else if l.kind == .heading { Text(isaretli(l.text)).font(.system(.headline, design: .serif)).multilineTextAlignment(.center).padding(.top, 10).frame(maxWidth: .infinity) }
            else if l.kind == .toc { (Text(isaretli(l.text)) + Text(l.printed.isEmpty ? "" : "  –  " + l.printed)).font(.system(.body, design: .serif)).padding(.leading, l.level > 1 ? 20 : 0).frame(maxWidth: .infinity, alignment: .leading) }
            else if l.sectionKind == .title { Text(isaretli(l.text)).font(.system(.body, design: .serif)).multilineTextAlignment(.center).frame(maxWidth: .infinity) }
            else { Text(isaretli(l.text)).font(.system(.body, design: .serif)).lineSpacing(3).frame(maxWidth: .infinity, alignment: .leading) }
        }.padding(.vertical, 2).background(secili ? Renk.vurgu.opacity(0.18) : Color.clear).contentShape(Rectangle())
    }
}

/// Seçilebilir küçük düğme
struct Secim: View {
    let ad: String; let acik: Bool; let sec: () -> Void
    var body: some View {
        Button(action: sec) { Text(ad).font(.subheadline).padding(.horizontal, 12).padding(.vertical, 7).foregroundColor(acik ? Renk.vurguUstu : .primary).background(acik ? Renk.vurgu : Color.clear, in: Capsule()).overlay(Capsule().stroke(Renk.vurgu.opacity(acik ? 0 : 0.6))) }.buttonStyle(.plain).accessibilityAddTraits(acik ? .isSelected : [])
    }
}

/// Tek öğenin metni ve türü.
private struct OgeDuzenle: View {
    @ObservedObject var m: DuzenlemeModeli
    let l: EditLine
    @Environment(\.dismiss) private var kapat
    @State private var metin: String
    @State private var tur: EditKind?
    @State private var not: Bool
    @State private var foto = false
    init(m: DuzenlemeModeli, l: EditLine) { self.m = m; self.l = l; _metin = State(initialValue: l.text); _tur = State(initialValue: l.kind); _not = State(initialValue: l.note != 0) }

    private var baslik: String {
        if l.note != 0 { return tx("Dipnot \(l.label)", "Footnote \(l.label)", "Nota al pie \(l.label)") }
        if l.kind == .chapter { return tx("Bölüm başlığı", "Chapter title", "Título de capítulo") }
        if l.kind == .heading { return tx("Ara başlık", "Heading", "Subtítulo") }
        if l.kind == .toc { return tx("İçindekiler satırı", "Contents entry", "Entrada del índice") }
        return l.kind == .lines ? tx("Satırlar", "Lines", "Líneas") : tx("Paragraf", "Paragraph", "Párrafo")
    }
    private func yazili(_ k: EditBook) -> EditBook { metin == l.text ? k : l.note != 0 ? k.setNote(id: l.note, text: metin) : k.setText(id: l.block, shownText: metin) }
    private func kaydet() {
        guard let k = m.kitap else { return }; var y = yazili(k)
        if l.note != 0 { if metin.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { y = k.deleteNote(id: l.note) } else if !not { y = y.noteToText(id: l.note) } }
        else if not { y = y.toNote(id: l.block) } else if let t = tur, t != l.kind { y = y.setKind(id: l.block, kind: t) }
        bitir(y)
    }
    private func bitir(_ y: EditBook) { kapat(); m.uygula(y) }
    var body: some View {
        NavigationView {
            ScrollView { VStack(alignment: .leading, spacing: 14) {
                if l.sectionKind == .body { ScrollView(.horizontal, showsIndicators: false) { turler } }
                TextEditor(text: $metin).font(.system(.body, design: .serif)).lineSpacing(4).frame(minHeight: 220).seffafYazi().padding(8).background(Renk.kart).cornerRadius(8).accessibilityLabel(baslik)
                if l.kind == .text { Text(tx("Satır başı yapınca paragraf ikiye bölünür. Üst simge numaralar dipnotlara bağlıdır.", "A line break splits the paragraph in two. Raised numbers are linked to the footnotes.", "Un salto de línea divide el párrafo en dos. Los números volados están enlazados a las notas.")).font(.footnote).foregroundColor(.secondary) }
                HStack(spacing: 10) {
                    if l.block != 0, let k = m.kitap, k.canMergeUp(id: l.block) { Button(tx("Öncekiyle birleştir", "Join with previous", "Unir con el anterior")) { bitir(yazili(k).mergeUp(id: l.block)) }.buttonStyle(.bordered) }
                    Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { if let k = m.kitap { bitir(l.note != 0 ? k.deleteNote(id: l.note) : k.delete(id: l.block)) } }.buttonStyle(.bordered)
                }
                if let u = m.gorsel(l.page) {
                    Button(foto ? tx("Fotoğrafı gizle", "Hide the photo", "Ocultar la foto") : tx("Sayfanın fotoğrafını göster", "Show the photo of the page", "Mostrar la foto de la página")) { foto.toggle() }.font(.subheadline)
                    if foto { Resim(url: u, kenar: 1600).aspectRatio(contentMode: .fit).cornerRadius(6) }
                }
            }.padding(16).sutun() }
            .background(Renk.zemin.ignoresSafeArea()).navigationTitle(baslik).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }
                ToolbarItem(placement: .confirmationAction) { Button(tx("Kaydet", "Save", "Guardar")) { kaydet() } }
            }
        }.navigationViewStyle(.stack).interactiveDismissDisabled(metin != l.text)
    }
    private var turler: some View {
        HStack(spacing: 8) {
            if l.note == 0 {
                Secim(ad: tx("Bölüm başlığı", "Chapter title", "Título de capítulo"), acik: !not && tur == .chapter) { tur = .chapter; not = false }
                Secim(ad: tx("Ara başlık", "Heading", "Subtítulo"), acik: !not && tur == .heading) { tur = .heading; not = false }
            }
            Secim(ad: tx("Paragraf", "Paragraph", "Párrafo"), acik: !not && (tur == .text || l.note != 0)) { tur = .text; not = false }
            if l.note != 0 || l.kind == .text { Secim(ad: tx("Dipnot", "Footnote", "Nota al pie"), acik: not) { not = true } }
        }.padding(1)
    }
}

/// Emin olunmadan okunan sözcükler, fotoğrafıyla birer birer.
private struct SupheliGorunumu: View {
    @ObservedObject var m: DuzenlemeModeli
    @Environment(\.dismiss) private var kapat
    @State private var gecilen: Set<String> = []
    @State private var toplam = 0
    @State private var sozcuk = ""
    @State private var anahtar = ""
    @State private var kesit: UIImage?
    private var kalan: [Doubt] { let b = Set(m.kitap?.checked ?? []); return m.supheli.filter { !gecilen.contains($0.key) && !b.contains($0.key) } }
    var body: some View {
        let k = kalan
        NavigationView {
            ScrollView { if let d = k.first { icerik(d).padding(16).sutun() } }
                .background(Renk.zemin.ignoresSafeArea()).navigationTitle(toplam == 0 ? "" : "\(min(max(toplam - k.count + 1, 1), toplam)) / \(toplam)").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tx("Bitti", "Done", "Listo")) { kapat() } } }
        }.navigationViewStyle(.stack)
        .onAppear { toplam = k.count; hazirla(k.first) }.onChange(of: k.first?.key) { _ in let d = kalan.first; if d == nil { kapat() } else { hazirla(d) } }
    }
    private func icerik(_ d: Doubt) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            ZStack { Renk.kart; if let r = kesit { Image(uiImage: r).resizable().aspectRatio(contentMode: .fit) } else { ProgressView() } }.frame(minHeight: 110).cornerRadius(8).accessibilityLabel(tx("Sayfa \(d.page)", "Page \(d.page)", "Página \(d.page)"))
            (Text("… " + d.before) + Text(d.word).bold().foregroundColor(Renk.vurgu) + Text(d.after + " …")).font(.system(.body, design: .serif))
            TextField(tx("Okunan sözcük", "The word as read", "Palabra leída"), text: $sozcuk).font(.system(.title3, design: .serif)).textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
            HStack(spacing: 10) {
                Button { guard let b = m.kitap else { return }; let y = sozcuk.trimmingCharacters(in: .whitespaces); m.uygula(y == d.word ? b.confirm(d: d) : b.fix(d: d, word: sozcuk)) } label: { Text(sozcuk.trimmingCharacters(in: .whitespaces) == d.word ? tx("Doğru", "Correct", "Correcta") : tx("Düzelt", "Change it", "Corregir")).frame(maxWidth: .infinity, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                Button { gecilen.insert(d.key) } label: { Text(tx("Atla", "Skip", "Omitir")).frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
            }
        }
    }
    private func hazirla(_ d: Doubt?) {
        guard let d = d, d.key != anahtar else { return }; anahtar = d.key; sozcuk = d.word; kesit = nil; guard let u = m.gorsel(d.page) else { return }
        DispatchQueue.global(qos: .userInitiated).async { let r = Self.cevre(u, d); DispatchQueue.main.async { if anahtar == d.key { kesit = r } } }
    }
    /// Sözcüğün fotoğraftaki yeri, çevresindeki satırlarla.
    private static func cevre(_ u: URL, _ d: Doubt) -> UIImage? {
        guard let g = Goruntu.oku(u, kenar: 2600) else { return nil }
        let W = CGFloat(g.width), H = CGFloat(g.height), h = max(CGFloat(d.h) * H, 8), kutu = CGRect(x: CGFloat(d.x) * W, y: CGFloat(d.y) * H, width: CGFloat(d.w) * W, height: CGFloat(d.h) * H)
        let en = min(max(h * 14, kutu.width * 1.6), W), sol = min(max(kutu.midX - en / 2, 0), W - en)
        let r = CGRect(x: sol, y: kutu.minY - h * 1.3, width: en, height: kutu.height + h * 2.6).intersection(CGRect(x: 0, y: 0, width: W, height: H)).integral
        guard let c = g.cropping(to: r) else { return nil }; let f = UIGraphicsImageRendererFormat(); f.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: c.width, height: c.height), format: f).image { _ in
            UIImage(cgImage: c).draw(at: .zero); let p = UIBezierPath(roundedRect: kutu.offsetBy(dx: -r.minX, dy: -r.minY).insetBy(dx: -h * 0.12, dy: -h * 0.12), cornerRadius: h * 0.12); UIColor.systemOrange.setStroke(); p.lineWidth = max(h * 0.07, 2); p.stroke()
        }
    }
}

/// Bölümlerin sırası ve adları.
private struct BolumGorunumu: View {
    @ObservedObject var m: DuzenlemeModeli
    let ac: (Int32) -> Void
    @Environment(\.dismiss) private var kapat
    @State private var ad: EditSection?
    @State private var silinen: EditSection?
    var body: some View {
        NavigationView {
            List { ForEach(m.kitap?.sections ?? [], id: \.id) { s in satir(s).listRowBackground(Renk.kart) } }.listStyle(.insetGrouped).saydam()
                .navigationTitle(tx("Bölümler", "Chapters", "Capítulos")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(tx("Bitti", "Done", "Listo")) { kapat() } } }
                .alert(tx("Bölüm silinsin mi?", "Delete this chapter?", "¿Eliminar este capítulo?"), isPresented: Binding(get: { silinen != nil }, set: { if !$0 { silinen = nil } }), presenting: silinen) { s in
                    Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { if let k = m.kitap { m.uygula(k.deleteSection(section: s.id)) } }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {}
                } message: { s in Text(tx("“\(s.title)” bütün metniyle kitaptan çıkar. Taranan sayfalar durur; Geri al ile getirebilirsiniz.", "“\(s.title)” and all of its text leave the book. The scanned pages stay; you can bring it back with Undo.", "“\(s.title)” y todo su texto se quitan del libro. Las páginas escaneadas se conservan; puedes recuperarlo con Deshacer.")) }
                .sheet(isPresented: Binding(get: { ad != nil }, set: { if !$0 { ad = nil } })) { if let s = ad { BolumAdi(ad: s.title) { y in if let k = m.kitap { m.uygula(k.rename(section: s.id, title: y)) } } } }
        }.navigationViewStyle(.stack)
    }
    private func sayfa(_ s: EditSection) -> String {
        let n = IosCore.shared.pagesOf(s: s).map { $0.intValue }; guard n.count == 2 else { return "" }
        return n[0] == n[1] ? tx("Sayfa \(n[0])", "Page \(n[0])", "Página \(n[0])") : tx("Sayfa \(n[0])–\(n[1])", "Pages \(n[0])–\(n[1])", "Páginas \(n[0])–\(n[1])")
    }
    private func satir(_ s: EditSection) -> some View {
        HStack {
            Button { ac(s.id) } label: { VStack(alignment: .leading, spacing: 3) {
                Text(s.title.isEmpty ? tx("Adsız bölüm", "Untitled chapter", "Capítulo sin título") : s.title).font(.system(.body, design: .serif)).foregroundColor(.primary)
                let n = sayfa(s); if !n.isEmpty { Text(n).font(.footnote).foregroundColor(.secondary) }
            }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle()) }.buttonStyle(.plain)
            Menu { if let k = m.kitap { islemler(k, s) } } label: { Image(systemName: "ellipsis.circle").font(.title3).frame(width: 40, height: 40) }.accessibilityLabel(tx("Bölüm işlemleri", "Chapter actions", "Acciones del capítulo"))
        }
    }
    @ViewBuilder private func islemler(_ k: EditBook, _ s: EditSection) -> some View {
        Button { ad = s } label: { Label(tx("Yeniden adlandır", "Rename", "Cambiar el nombre"), systemImage: "pencil") }
        if k.canMove(section: s.id, by: -1) { Button { m.uygula(k.move(section: s.id, by: -1)) } label: { Label(tx("Yukarı taşı", "Move up", "Subir"), systemImage: "arrow.up") } }
        if k.canMove(section: s.id, by: 1) { Button { m.uygula(k.move(section: s.id, by: 1)) } label: { Label(tx("Aşağı taşı", "Move down", "Bajar"), systemImage: "arrow.down") } }
        if k.canJoin(section: s.id) { Button { m.uygula(k.join(section: s.id)) } label: { Label(tx("Önceki bölümle birleştir", "Join with previous chapter", "Unir con el capítulo anterior"), systemImage: "arrow.triangle.merge") } }
        if s.kind != .body { Button { m.uygula(k.toBody(section: s.id)) } label: { Label(tx("Düz metin yap", "Turn into plain text", "Convertir en texto normal"), systemImage: "text.alignleft") } }
        if k.sections.count > 1 { Button(role: .destructive) { silinen = s } label: { Label(tx("Bölümü sil", "Delete chapter", "Eliminar capítulo"), systemImage: "trash") } }
    }
}
struct BolumAdi: View {
    @State var ad: String; let bitti: (String) -> Void
    @Environment(\.dismiss) private var kapat
    var body: some View {
        NavigationView {
            Form { TextField(tx("Bölümün adı", "Chapter name", "Nombre del capítulo"), text: $ad) }.saydam().navigationTitle(tx("Bölümün adı", "Chapter name", "Nombre del capítulo")).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }
                    ToolbarItem(placement: .confirmationAction) { Button(tx("Kaydet", "Save", "Guardar")) { kapat(); bitti(ad) }.disabled(ad.trimmingCharacters(in: .whitespaces).isEmpty) }
                }
        }.navigationViewStyle(.stack)
    }
}
