import SwiftUI

@main struct KitapOCRUygulamasi: App {
    init() { Ayarlar.kur(); UITableView.appearance().backgroundColor = .clear; if ProcessInfo.processInfo.arguments.contains("-ornek") { Ornek.kur() } }
    var body: some Scene { WindowGroup { KokGorunum().environmentObject(Depo.ortak).environmentObject(Motor.ortak).tint(Renk.vurgu) } }
}

/// Papyrio eReader ile ortak renkler.
enum Renk {
    static let vurgu = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.867, green: 0.733, blue: 0.502, alpha: 1) : UIColor(red: 0.522, green: 0.396, blue: 0.184, alpha: 1) })
    /// Vurgu renkli düğmenin üstündeki yazı
    static let vurguUstu = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.169, green: 0.122, blue: 0.031, alpha: 1) : .white })
    /// Belge çerçevesi (fotoğraf üstünde, her iki görünümde)
    static let kenar = Color(red: 0.867, green: 0.733, blue: 0.502)
    static let zemin = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.075, green: 0.067, blue: 0.063, alpha: 1) : UIColor(red: 0.980, green: 0.969, blue: 0.945, alpha: 1) })
    static let kart = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.129, green: 0.118, blue: 0.106, alpha: 1) : UIColor(red: 0.945, green: 0.925, blue: 0.886, alpha: 1) })
}

let tablet = UIDevice.current.userInterfaceIdiom == .pad
extension View {
    /// Tablette içerik okunur genişlikte ortalanır.
    func sutun(_ en: CGFloat = 760) -> some View { frame(maxWidth: tablet ? en : .infinity).frame(maxWidth: .infinity) }
}

extension View {
    /// Liste ve formun gri zeminini kaldırır (iOS 15'te görünüm vekili, sonrasında resmî yol).
    @ViewBuilder func saydam() -> some View { if #available(iOS 16, *) { scrollContentBackground(.hidden).background(Renk.zemin.ignoresSafeArea()) } else { background(Renk.zemin.ignoresSafeArea()) } }
}

extension View {
    /// Metin düzenleyicinin beyaz zeminini kaldırır.
    @ViewBuilder func seffafYazi() -> some View { if #available(iOS 16, *) { scrollContentBackground(.hidden) } else { self } }
}

struct KokGorunum: View {
    @EnvironmentObject var depo: Depo
    var body: some View {
        if let e = Ornek.ekran, let k = depo.kitaplar.first {
            switch e {
            case "sayfa": NavigationView { SayfaGorunumu(kitap: k.id, sayfa: k.sayfalar[0].id) }.navigationViewStyle(.stack)
            case "kirp": KirpmaGorunumu(kitap: k.id, sayfa: k.sayfalar[0].id)
            case "tara": TaramaGorunumu(kitap: k.id)
            case "ayar": AyarGorunumu()
            case "duzenle", "duzenle-oge", "duzenle-supheli", "duzenle-bolum", "duzenle-bul": NavigationView { Duzenle(kitap: k.id, ilk: e) }.navigationViewStyle(.stack)
            case "epub", "epub-oge", "epub-bolum", "epub-kunye", "epub-bul": NavigationView { EpubGorunumu(ilk: try? Cikti.dosyaYaz(k, "epub", Cikti.epub(k)), deneme: e) }.navigationViewStyle(.stack)
            case "pdf": NavigationView { PdfGorunumu() }.navigationViewStyle(.stack)
            case "pdf-secili", "pdf-bol", "pdf-imza", "pdf-imzali", "pdf-imza-ciz": NavigationView { PdfGorunumu(ilk: try? Cikti.dosyaYaz(k, "pdf", Cikti.pdf(k)), ilkAd: k.ad, deneme: e) }.navigationViewStyle(.stack)
            case "kunye": Kunye(kitap: k)
            default: NavigationView { KitapGorunumu(id: k.id) }.navigationViewStyle(.stack)
            }
        } else { NavigationView { Kitaplik() }.navigationViewStyle(.stack) }
    }
}

struct Resim: View {
    let url: URL; let kenar: Int
    @StateObject private var y = KucukResim()
    var body: some View {
        ZStack { if let r = y.resim { Image(uiImage: r).resizable() } else { Color.gray.opacity(0.15) } }
            .onAppear { y.yukle(url, kenar) }.onChange(of: url) { y.yukle($0, kenar) }
    }
}

struct Kitaplik: View {
    @EnvironmentObject var depo: Depo
    @State private var yeni = false
    @State private var ayar = false
    @State private var ac: UUID?
    @State private var belge: UUID?
    @State private var belgeTara = false
    var body: some View {
        ZStack {
            Renk.zemin.ignoresSafeArea()
            if depo.kitaplar.isEmpty {
                VStack(spacing: 14) {
                    Image(systemName: "book.closed").font(.system(size: 52, weight: .light)).foregroundColor(Renk.vurgu)
                    Text(tx("Kâğıt kitabını e-kitaba çevir", "Turn your paper book into an e-book", "Convierte tu libro de papel en un libro electrónico")).font(.title3.weight(.semibold))
                    Text(tx("Sayfaları tara, metin telefonunda okunsun, dipnotları bağlı bir EPUB olarak al.", "Scan the pages, let your phone read them, and get an EPUB with working footnotes.", "Escanea las páginas, deja que tu teléfono las lea y obtén un EPUB con notas al pie que funcionan.")).font(.subheadline).foregroundColor(.secondary).multilineTextAlignment(.center)
                    Button { belgeAc() } label: { Label(tx("Tek sayfa tara", "Scan a single page", "Escanear una sola página"), systemImage: "doc.viewfinder").frame(minWidth: 180, minHeight: 32) }.buttonStyle(.bordered)
                    NavigationLink { PdfGorunumu() } label: { pdfYazi.frame(minWidth: 180, minHeight: 32) }.buttonStyle(.bordered)
                    NavigationLink { EpubGorunumu() } label: { epubYazi.frame(minWidth: 180, minHeight: 32) }.buttonStyle(.bordered)
                    Button { yeni = true } label: { Text(tx("İlk kitabı ekle", "Add your first book", "Añade tu primer libro")).frame(minWidth: 180, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent).padding(.top, 6)
                }.padding(32).sutun(520)
            } else {
                List {
                    Section { Button { belgeAc() } label: { Label(tx("Tek sayfa tara", "Scan a single page", "Escanear una sola página"), systemImage: "doc.viewfinder").font(.body.weight(.medium)).foregroundColor(Renk.vurgu).frame(maxWidth: .infinity, minHeight: 34) }.listRowBackground(Renk.kart)
                        NavigationLink { PdfGorunumu() } label: { pdfYazi.font(.body.weight(.medium)).foregroundColor(Renk.vurgu).frame(maxWidth: .infinity, minHeight: 34) }.listRowBackground(Renk.kart)
                        NavigationLink { EpubGorunumu() } label: { epubYazi.font(.body.weight(.medium)).foregroundColor(Renk.vurgu).frame(maxWidth: .infinity, minHeight: 34) }.listRowBackground(Renk.kart) }
                    Section { ForEach(depo.kitaplar) { k in
                        NavigationLink(tag: k.id, selection: $ac) { KitapGorunumu(id: k.id) } label: { satir(k) }.listRowBackground(Renk.kart)
                    } }
                }.listStyle(.insetGrouped).saydam().sutun()
            }
        }
        .navigationTitle(tx("Kitaplarım", "My books", "Mis libros"))
        .toolbar {
            ToolbarItem(placement: .navigationBarLeading) { Button { ayar = true } label: { Image(systemName: "gearshape") }.accessibilityLabel(tx("Ayarlar", "Settings", "Ajustes")) }
            ToolbarItem(placement: .navigationBarTrailing) { Button { yeni = true } label: { Image(systemName: "plus") }.accessibilityLabel(tx("Kitap ekle", "Add book", "Añadir libro")) }
        }
        .sheet(isPresented: $yeni) { Kunye(kitap: nil) { ac = $0 } }
        .sheet(isPresented: $ayar) { AyarGorunumu() }
        .fullScreenCover(isPresented: $belgeTara, onDismiss: belgeBitti) { if let b = belge { TaramaGorunumu(kitap: b) } }
    }
    private var epubYazi: some View { Label(tx("EPUB düzenle", "Edit an EPUB", "Editar un EPUB"), systemImage: "text.badge.checkmark") }
    private var pdfYazi: some View { Label(tx("PDF birleştir, böl, imzala", "Merge, split, sign PDFs", "Unir, dividir y firmar PDF"), systemImage: "doc.on.doc") }
    /// Tarama bitince belge açılır; hiç sayfa çekilmediyse boş belge kalmaz.
    private func belgeBitti() {
        guard let b = belge else { return }; belge = nil
        if depo.kitap(b)?.sayfalar.isEmpty ?? true { depo.sil(b) } else { Motor.ortak.baslat(b); ac = b }
    }
    /// Yeni belge için kamerayı açar.
    private func belgeAc() {
        let f = DateFormatter(); f.dateStyle = .short; f.timeStyle = .short
        var k = Kitap(ad: tx("Belge", "Document", "Documento") + " " + f.string(from: Date())); k.belge = true; k.dil = Dil.telefon; depo.ekle(k)
        belge = k.id; belgeTara = true
    }
    private func satir(_ k: Kitap) -> some View {
        HStack(spacing: 14) {
            Group { if let s = k.sayfalar.first { Resim(url: depo.dosya(k.id, s.gorsel ?? s.kaynak), kenar: 200).aspectRatio(contentMode: .fill) } else { ZStack { Renk.vurgu.opacity(0.15); Image(systemName: "book").foregroundColor(Renk.vurgu) } } }
                .frame(width: 46, height: 66).clipped().cornerRadius(4)
            VStack(alignment: .leading, spacing: 3) {
                Text(k.ad).font(.headline).lineLimit(2)
                if !k.yazar.isEmpty { Text(k.yazar).font(.subheadline).foregroundColor(.secondary).lineLimit(1) }
                Text(k.sayfalar.isEmpty ? tx("Henüz sayfa yok", "No pages yet", "Todavía no hay páginas") : tx("\(k.sayfalar.count) sayfa, \(k.tamam) okundu", "\(k.sayfalar.count) pages, \(k.tamam) read", "\(k.sayfalar.count) páginas, \(k.tamam) leídas")).font(.caption).foregroundColor(.secondary)
            }
        }.padding(.vertical, 4)
    }
}

/// Kitap ekleme ve künye düzenleme.
struct Kunye: View {
    let kitap: Kitap?; var bitti: (UUID) -> Void = { _ in }
    @Environment(\.dismiss) private var kapat
    @State private var b = Kitap(ad: "")
    @State private var barkod = false
    @State private var mesaj: String?
    @State private var ariyor = false
    var body: some View {
        NavigationView {
            Form {
                Section {
                    HStack { TextField("ISBN", text: $b.isbn).keyboardType(.numbersAndPunctuation); Button { barkod = true } label: { Image(systemName: "barcode.viewfinder").font(.title3) }.accessibilityLabel(tx("Barkod okut", "Scan barcode", "Escanear código de barras")) }
                    Button { ara() } label: { HStack { Text(tx("Bilgileri ISBN'den getir", "Get details from ISBN", "Obtener datos con el ISBN")); if ariyor { Spacer(); ProgressView() } } }.disabled(b.isbn.isEmpty || ariyor)
                    if let m = mesaj { Text(m).font(.footnote).foregroundColor(.secondary) }
                } footer: { Text(tx("Yalnız ISBN numarası gönderilir. İnternet yoksa aşağıya elle yazın.", "Only the ISBN is sent. If you are offline, type the details below.", "Solo se envía el ISBN. Si no hay conexión, escribe los datos abajo.")) }
                Section { TextField(tx("Kitap adı", "Title", "Título"), text: $b.ad); TextField(tx("Yazar", "Author", "Autor"), text: $b.yazar); TextField(tx("Yayınevi", "Publisher", "Editorial"), text: $b.yayinevi); TextField(tx("Yıl", "Year", "Año"), text: $b.yil).keyboardType(.numberPad) }
                Section { Picker(tx("Kitabın dili", "Book language", "Idioma del libro"), selection: Binding(get: { b.dilSabit == true ? b.kitapDili : "" }, set: { b.dilSabit = !$0.isEmpty; if !$0.isEmpty { b.dil = $0 } })) { Text(tx("Otomatik", "Automatic", "Automático")).tag(""); Text("Türkçe").tag("tr"); Text("English").tag("en"); Text("Español").tag("es") }.pickerStyle(.segmented) }
                    header: { Text(tx("Kitabın dili", "Book language", "Idioma del libro")) } footer: { Text(tx("Otomatik: dil, okunan sayfalardan anlaşılır.", "Automatic: the language is detected from the pages.", "Automático: el idioma se detecta a partir de las páginas.")) }
            }
            .saydam().navigationTitle(kitap == nil ? tx("Yeni kitap", "New book", "Libro nuevo") : tx("Künye", "Book details", "Detalles del libro")).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }
                ToolbarItem(placement: .confirmationAction) { Button(tx("Kaydet", "Save", "Guardar")) {
                    if b.ad.trimmingCharacters(in: .whitespaces).isEmpty { b.ad = tx("Adsız kitap", "Untitled book", "Libro sin título") }
                    b.diliYenile(); if kitap == nil { Depo.ortak.ekle(b) } else { Depo.ortak.degistir(b.id) { $0.ad = b.ad; $0.yazar = b.yazar; $0.yayinevi = b.yayinevi; $0.yil = b.yil; $0.isbn = b.isbn; $0.dil = b.dil; $0.dilSabit = b.dilSabit; $0.diliYenile() } }
                    kapat(); if kitap == nil { bitti(b.id) }
                } }
            }
            .fullScreenCover(isPresented: $barkod) { BarkodGorunumu { b.isbn = $0; barkod = false; ara() } }
        }.navigationViewStyle(.stack).onAppear { if let k = kitap, b.ad.isEmpty { b = k } }
    }
    private func ara() {
        guard let i = IosKopru.isbn(b.isbn) else { mesaj = tx("Bu numara geçerli bir ISBN değil.", "This number is not a valid ISBN.", "Este número no es un ISBN válido."); return }
        b.isbn = i; ariyor = true; mesaj = nil
        KitapBilgisi.getir(i) { r in ariyor = false
            guard let r = r else { mesaj = tx("Kitap bulunamadı ya da internet yok. Bilgileri elle yazabilirsiniz.", "Book not found, or no internet connection. You can type the details yourself.", "No se encontró el libro o no hay conexión a internet. Puedes escribir los datos tú mismo."); return }
            if b.ad.isEmpty { b.ad = r.title }; if b.yazar.isEmpty { b.yazar = r.author }; if b.yayinevi.isEmpty { b.yayinevi = r.publisher }; if b.yil.isEmpty { b.yil = r.year }
        }
    }
}

struct AyarGorunumu: View {
    @Environment(\.dismiss) private var kapat
    @AppStorage("yon") private var yon = true
    @AppStorage("duz") private var duz = true
    @AppStorage("ayir") private var ayir = true
    @AppStorage("komsu") private var komsu = true
    @AppStorage("parmak") private var parmak = true
    @AppStorage("numara") private var numara = true
    @AppStorage("motor") private var motor = 0
    var body: some View {
        NavigationView {
            Form {
                Section { Toggle(tx("Kıvrık sayfayı düzleştir", "Flatten curved pages", "Aplanar páginas curvas"), isOn: $duz); Toggle(tx("Çift sayfayı ayır", "Split into two pages", "Dividir en dos páginas"), isOn: $ayir); Toggle(tx("Yandaki sayfayı yok say", "Ignore the facing page", "Ignorar la página de al lado"), isOn: $komsu); Toggle(tx("Parmağı sil", "Remove fingers", "Quitar los dedos"), isOn: $parmak); Toggle(tx("Yan çekilen sayfayı çevir", "Turn sideways pages", "Girar las páginas de lado"), isOn: $yon); Toggle(tx("Sayfa numaralarını metne alma", "Leave page numbers out of the text", "Dejar los números de página fuera del texto"), isOn: $numara) }
                    header: { Text(tx("Sayfa", "Page", "Página")) } footer: { Text(tx("Özgün fotoğraf değişmez. Parmağın altında kalan yazı geri gelmez.", "The original photo is never changed. Text under a finger cannot be recovered.", "La foto original nunca se modifica. El texto que hay bajo un dedo no se puede recuperar.")) }
                Section { Picker(tx("Okuma", "Reading", "Leyendo"), selection: $motor) { Text(tx("En doğru", "Most accurate", "El más preciso")).tag(0); Text(tx("Hızlı", "Fast", "Rápida")).tag(1) }.pickerStyle(.segmented) }
                    footer: { Text(tx("En doğru: iki motor birlikte okur, Türkçe harfler sözlükle denetlenir. Hızlı: tek motor; eski telefonlarda süreyi kısaltır.", "Most accurate: two engines read together and words are checked against a dictionary. Fast: one engine; quicker on older phones.", "El más preciso: dos motores leen juntos y las palabras se comprueban con un diccionario. Rápido: un solo motor; más ágil en teléfonos antiguos.")) }
                Section { NavigationLink(tx("Açık kaynak lisansları", "Open-source licences", "Licencias de código abierto")) { Lisanslar() } } footer: { Text(tx("Okuma telefonunuzda yapılır; sayfalarınız hiçbir yere gönderilmez.", "Reading happens on your phone; your pages are not sent anywhere.", "La lectura se hace en tu teléfono; tus páginas no se envían a ningún sitio.")) }
            }.saydam().navigationTitle(tx("Ayarlar", "Settings", "Ajustes")).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button(tx("Bitti", "Done", "Listo")) { kapat() } } }
        }.navigationViewStyle(.stack)
    }
}
struct Lisanslar: View {
    var body: some View {
        ScrollView { Text((Bundle.main.url(forResource: "THIRD_PARTY_LICENSES", withExtension: "md").flatMap { try? String(contentsOf: $0, encoding: .utf8) }) ?? "").font(.footnote).padding() }.navigationTitle(tx("Lisanslar", "Licences", "Licencias")).navigationBarTitleDisplayMode(.inline)
    }
}
