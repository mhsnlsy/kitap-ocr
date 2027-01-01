import SwiftUI
import PhotosUI
import Photos
import PDFKit
import UniformTypeIdentifiers
import KitapCore

enum IosKopru { static func isbn(_ s: String) -> String? { IosCore.shared.isbn(raw: s) } }

struct Paylas: Identifiable { let id = UUID(); let urls: [URL]; var ac = false }
struct PaylasPenceresi: UIViewControllerRepresentable {
    let urls: [URL]; var ac = false
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let v = UIActivityViewController(activityItems: urls, applicationActivities: nil)
        // "Papyrio'da aç": yalnız dosyayı açabilecek uygulamalar öne çıksın
        if ac { v.excludedActivityTypes = [.airDrop, .mail, .message, .print, .copyToPasteboard, .assignToContact, .addToReadingList, .saveToCameraRoll, .markupAsPDF] }
        return v
    }
    func updateUIViewController(_ v: UIActivityViewController, context: Context) {}
}

/// Atlanan sayfa uyarısı
func boslukYazisi(_ g: PageGap) -> String {
    let a = Int(g.after), b = Int(g.before), n = Int(g.missing)
    if g.mixed { return tx("\(a). sayfadan sonra \(b). sayfa geliyor; sıra karışmış olabilir.", "Page \(b) comes after page \(a); the order may be mixed up.", "La página \(b) va después de la página \(a); puede que el orden esté mezclado.") }
    if b - a - 1 == n { return n == 1 ? tx("\(a + 1). sayfa eksik görünüyor (boş sayfa da olabilir).", "Page \(a + 1) seems to be missing (it may be a blank page).", "Parece que falta la página \(a + 1) (puede ser una página en blanco).") : tx("\(a + 1)–\(b - 1). sayfalar eksik görünüyor.", "Pages \(a + 1)–\(b - 1) seem to be missing.", "Parece que faltan las páginas \(a + 1)–\(b - 1).") }
    return tx("\(a) ile \(b). sayfalar arasında \(n) sayfa eksik görünüyor.", "\(n) page(s) seem to be missing between pages \(a) and \(b).", "Parece que faltan páginas (\(n)) entre la \(a) y la \(b).")
}

struct KitapGorunumu: View {
    let id: UUID
    @EnvironmentObject var depo: Depo
    @EnvironmentObject var motor: Motor
    @Environment(\.dismiss) private var geri
    @State private var tara = false
    @State private var foto = false
    @State private var dosya = false
    @State private var kunye = false
    @State private var silSor = false
    @State private var paylas: Paylas?
    @State private var mesgul: String?
    @State private var hata: String?
    @State private var bilgi: String?
    @State private var kirp: Sayfa?
    @State private var pdfYol: URL?
    /// Çoklu seçim; nil iken kapalı
    @State private var secim: Set<Int64>?
    @State private var secilenSil = false
    private let izgara = [GridItem(.adaptive(minimum: tablet ? 150 : 100), spacing: tablet ? 18 : 12)]

    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea(); if let k = depo.kitap(id) { icerik(k) } }
            .navigationTitle(depo.kitap(id)?.ad ?? "").navigationBarTitleDisplayMode(.inline)
            .navigationBarBackButtonHidden(secim != nil)
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { if secim != nil { Button(tx("Bitti", "Done", "Listo")) { secim = nil } } else { Menu {
                if !(depo.kitap(id)?.sayfalar.isEmpty ?? true) { Button { secim = [] } label: { Label(tx("Sayfa seç", "Select pages", "Seleccionar páginas"), systemImage: "checkmark.circle") } }
                Button { kunye = true } label: { Label(tx("Künyeyi düzenle", "Edit book details", "Editar los datos del libro"), systemImage: "pencil") }
                Button { foto = true } label: { Label(tx("Fotoğraflardan ekle", "Add from Photos", "Añadir desde Fotos"), systemImage: "photo.on.rectangle") }
                Button { dosya = true } label: { Label(tx("Dosya ya da PDF ekle", "Add file or PDF", "Añadir archivo o PDF"), systemImage: "doc.badge.plus") }
                Button { depo.degistir(id) { for i in $0.sayfalar.indices { $0.sayfalar[i].durum = .bekliyor } }; motor.baslat(id) } label: { Label(tx("Tümünü yeniden oku", "Read all again", "Leer todo de nuevo"), systemImage: "arrow.clockwise") }
                Button(role: .destructive) { silSor = true } label: { Label(tx("Kitabı sil", "Delete book", "Eliminar libro"), systemImage: "trash") }
            } label: { Image(systemName: "ellipsis.circle") }.accessibilityLabel(tx("Kitap işlemleri", "Book actions", "Acciones del libro")) } } }
            .safeAreaInset(edge: .bottom) { if let s = secim, let k = depo.kitap(id) { secimCubugu(k, secilen(k, s)) } }
            .alert(silBasligi, isPresented: $secilenSil) { Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { if let s = secim, let k = depo.kitap(id) { secilen(k, s).forEach { depo.sayfaSil(id, $0) } }; secim = nil }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { Text(tx("Seçilen sayfaların fotoğrafları ve okunan metni silinir, kitap kalır. Geri alınamaz.", "The photos and text of the selected pages will be deleted; the book stays. This cannot be undone.", "Se eliminarán las fotos y el texto de las páginas seleccionadas; el libro se conserva. Esto no se puede deshacer.")) }
            .onAppear { if Ornek.ekran == "secim", secim == nil { secim = Set(depo.kitap(id)?.sayfalar.prefix(2).map { $0.id } ?? []) } }
            .fullScreenCover(isPresented: $tara, onDismiss: { motor.baslat(id) }) { TaramaGorunumu(kitap: id) }
            .fullScreenCover(item: $kirp) { KirpmaGorunumu(kitap: id, sayfa: $0.id) }
            .sheet(isPresented: $kunye) { Kunye(kitap: depo.kitap(id)) }
            .sheet(isPresented: $foto) { FotoSecici { ekle($0) } }
            .sheet(item: $paylas) { PaylasPenceresi(urls: $0.urls, ac: $0.ac) }
            .fileImporter(isPresented: $dosya, allowedContentTypes: [.image, .pdf], allowsMultipleSelection: true) { if case .success(let u) = $0 { dosyaEkle(u) } }
            .alert(tx("Kitap silinsin mi?", "Delete this book?", "¿Eliminar este libro?"), isPresented: $silSor) { Button(tx("Sil", "Delete", "Eliminar"), role: .destructive) { geri(); depo.sil(id) }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { Text(tx("Sayfa fotoğrafları ve okunan metin de silinir. Geri alınamaz.", "The page photos and text will be deleted too. This cannot be undone.", "También se eliminarán las fotos y el texto de las páginas. Esto no se puede deshacer.")) }
            .alert(tx("Olmadı", "Something went wrong", "Algo salió mal"), isPresented: Binding(get: { hata != nil }, set: { if !$0 { hata = nil } })) { Button(tx("Tamam", "OK", "Aceptar")) {} } message: { Text(hata ?? "") }
    }

    @ViewBuilder private func icerik(_ k: Kitap) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                let kunyeYazi = [k.yazar, k.yayinevi, k.yil].filter { !$0.isEmpty }.joined(separator: ", ")
                if !kunyeYazi.isEmpty { Text(kunyeYazi).font(.subheadline).foregroundColor(.secondary) }
                let bosluk = k.bosluklar
                ForEach(bosluk.prefix(5), id: \.bosluk.key) { b in
                    VStack(alignment: .leading, spacing: 6) {
                        Label(boslukYazisi(b.bosluk), systemImage: "exclamationmark.triangle.fill").font(.subheadline).foregroundColor(.orange)
                        Button(b.bosluk.mixed ? tx("Sıra doğru", "Order is right", "El orden es correcto") : tx("Eksik değil", "Not missing", "No falta")) { depo.degistir(id) { $0.gecilen = ($0.gecilen ?? []) + [b.bosluk.key] } }.font(.subheadline)
                    }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(Color.orange.opacity(0.12)).cornerRadius(10)
                }
                if bosluk.count > 5 { Text(tx("Atlanan başka sayfalar da var (\(bosluk.count - 5)).", "There are more skipped pages (\(bosluk.count - 5)).", "Hay más páginas saltadas (\(bosluk.count - 5)).")).font(.footnote).foregroundColor(.secondary) }
                if !(k.belgeMi && k.tamam > 0) { Button { tara = true } label: { Label(tx("Sayfa tara", "Scan pages", "Escanear páginas"), systemImage: "camera.viewfinder").font(.headline).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent) }
                if k.belgeMi && k.tamam > 0 {
                    Button { uret(k, ac: false) { [try Cikti.dosyaYaz($0, "pdf", Cikti.gorselPdf($0))] } } label: { Label(tx("PDF olarak paylaş", "Share as PDF", "Compartir como PDF"), systemImage: "square.and.arrow.up").font(.headline).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent).disabled(mesgul != nil)
                    Button { pdfAc(k) } label: { Label(tx("İmzala ya da başka PDF'le birleştir", "Sign or merge with another PDF", "Firmar o unir con otro PDF"), systemImage: "signature").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered).disabled(mesgul != nil)
                        .background(NavigationLink(isActive: Binding(get: { pdfYol != nil }, set: { if !$0 { pdfYol = nil } })) { PdfGorunumu(ilk: pdfYol, ilkAd: Cikti.dosyaAdi(k)) } label: { EmptyView() }.hidden())
                    HStack(spacing: 10) {
                        Button { gorselKaydet(k, Cikti.sayfalar(k)) } label: { Label(tx("Görsel kaydet", "Save image", "Guardar imagen"), systemImage: "photo").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
                        Button { UIPasteboard.general.string = Cikti.sayfalar(k).map { $0.gecerliMetin }.joined(separator: "\n\n"); bilgi = tx("Metin kopyalandı", "Text copied", "Texto copiado") } label: { Label(tx("Metni kopyala", "Copy text", "Copiar texto"), systemImage: "doc.on.doc").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
                    }
                    Button { tara = true } label: { Label(tx("Sayfa ekle", "Add a page", "Añadir una página"), systemImage: "camera.viewfinder").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
                    if let b = bilgi { Text(b).font(.footnote).foregroundColor(.secondary) }
                }
                if k.tamam > 0 && !k.belgeMi {
                    Button { uret(k, ac: true) { [try Cikti.dosyaYaz($0, "epub", Cikti.epub($0))] } } label: { Label(tx("Papyrio'da aç", "Open in Papyrio", "Abrir en Papyrio"), systemImage: "book.fill").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered).disabled(mesgul != nil)
                    NavigationLink { Duzenle(kitap: id) } label: { Label(tx("Kitabı düzenle", "Edit the book", "Editar el libro"), systemImage: "text.badge.checkmark").frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered).disabled(mesgul != nil)
                    HStack(spacing: 10) {
                        cikti(tx("EPUB al", "Get EPUB", "Obtener EPUB"), "book", k) { [try Cikti.dosyaYaz($0, "epub", Cikti.epub($0))] }
                        cikti(tx("PDF al", "Get PDF", "Obtener PDF"), "doc.richtext", k) { [try Cikti.dosyaYaz($0, "pdf", Cikti.pdf($0))] }
                        cikti(tx("Metin", "Text", "Texto"), "text.alignleft", k) { [try Cikti.dosyaYaz($0, "txt", Cikti.metin($0))] }
                    }
                }
                if let m = mesgul { HStack(spacing: 10) { ProgressView(); Text(m).font(.subheadline) } }
                let bek = k.sayfalar.filter { $0.durum == .bekliyor || $0.durum == .okunuyor }.count
                if motor.calisan == id && bek > 0 {
                    VStack(alignment: .leading, spacing: 6) {
                        ProgressView(value: Double(k.sayfalar.count - bek), total: Double(max(k.sayfalar.count, 1)))
                        HStack { Text(tx("\(bek) sayfa okunuyor", "Reading, \(bek) left", "Leyendo, quedan \(bek)")).font(.footnote).foregroundColor(.secondary); Spacer(); Button(tx("Duraklat", "Pause", "Pausar")) { motor.durdur() }.font(.footnote) }
                    }
                } else if bek > 0 { Button { motor.baslat(id) } label: { Label(tx("Bekleyen \(bek) sayfayı oku", "Read \(bek) waiting page(s)", "Leer las páginas en espera (\(bek))"), systemImage: "play") } }
                LazyVGrid(columns: izgara, spacing: 14) { ForEach(Array(k.sayfalar.enumerated()), id: \.element.id) { i, s in kutu(k, i, s) } }
            }.padding(16).sutun()
        }
    }

    private func pdfAc(_ k: Kitap) {
        mesgul = tx("Hazırlanıyor", "Preparing", "Preparando")
        DispatchQueue.global(qos: .userInitiated).async { let r = Result { try Cikti.dosyaYaz(k, "pdf", Cikti.gorselPdf(k)) }; DispatchQueue.main.async { mesgul = nil; switch r { case .success(let u): pdfYol = u; case .failure(let e): hata = e.localizedDescription } } }
    }
    private func gorselKaydet(_ k: Kitap, _ s: [Sayfa]) { FotoKaydi.kaydet(s.compactMap { Cikti.jpeg(k, $0) }) { h in bilgi = h == nil ? tx("Fotoğraflara kaydedildi", "Saved to Photos", "Guardado en Fotos") : nil; hata = h } }
    private func cikti(_ ad: String, _ simge: String, _ k: Kitap, _ f: @escaping (Kitap) throws -> [URL]) -> some View {
        Button { uret(k, ac: false, f) } label: { VStack(spacing: 4) { Image(systemName: simge); Text(ad).font(.footnote.weight(.medium)) }.frame(maxWidth: .infinity, minHeight: 44) }.buttonStyle(.bordered).disabled(mesgul != nil)
    }
    private func uret(_ k: Kitap, ac: Bool, _ f: @escaping (Kitap) throws -> [URL]) {
            mesgul = tx("Hazırlanıyor", "Preparing", "Preparando")
            DispatchQueue.global(qos: .userInitiated).async { let r = Result { try f(k) }; DispatchQueue.main.async { mesgul = nil; switch r { case .success(let u): paylas = Paylas(urls: u, ac: ac); case .failure(let e): hata = tx("Dosya oluşturulamadı: \(e.localizedDescription)", "Could not create the file: \(e.localizedDescription)", "No se pudo crear el archivo: \(e.localizedDescription)") } } }
    }

    /// Arada silinen ya da ayrılan sayfa seçimden düşer
    private func secilen(_ k: Kitap, _ s: Set<Int64>) -> [Int64] { k.sayfalar.map { $0.id }.filter { s.contains($0) } }
    private var silBasligi: String { let n = depo.kitap(id).map { secilen($0, secim ?? []).count } ?? 0; return n == 1 ? tx("Sayfa silinsin mi?", "Delete this page?", "¿Eliminar esta página?") : tx("\(n) sayfa silinsin mi?", "Delete \(n) pages?", "¿Eliminar \(n) páginas?") }
    private func secimCubugu(_ k: Kitap, _ v: [Int64]) -> some View {
        let hepsi = v.count == k.sayfalar.count
        return HStack {
            Button(hepsi ? tx("Temizle", "Clear", "Borrar") : tx("Tümünü seç", "Select all", "Seleccionar todo")) { secim = hepsi ? [] : Set(k.sayfalar.map { $0.id }) }
            Spacer(); Text(tx("\(v.count) seçili", "\(v.count) selected", "Seleccionadas: \(v.count)")).font(.subheadline).foregroundColor(.secondary); Spacer()
            Button { depo.degistir(id) { b in for i in b.sayfalar.indices where v.contains(b.sayfalar[i].id) { b.sayfalar[i].durum = .bekliyor } }; secim = nil; motor.baslat(id) } label: { Image(systemName: "arrow.clockwise").frame(width: 44, height: 44) }.disabled(v.isEmpty).accessibilityLabel(tx("Seçilenleri yeniden oku", "Read selected again", "Leer de nuevo las seleccionadas"))
            Button(role: .destructive) { secilenSil = true } label: { Image(systemName: "trash").frame(width: 44, height: 44) }.disabled(v.isEmpty).accessibilityLabel(tx("Seçilenleri sil", "Delete selected", "Eliminar las seleccionadas"))
        }.padding(.horizontal, 16).padding(.vertical, 4).background(.regularMaterial)
    }

    @ViewBuilder private func kutu(_ k: Kitap, _ i: Int, _ s: Sayfa) -> some View {
        if let v = secim {
            let acik = v.contains(s.id)
            Button { if acik { secim?.remove(s.id) } else { secim?.insert(s.id) } } label: {
                kutuIci(i, s).overlay(alignment: .topTrailing) { Image(systemName: acik ? "checkmark.circle.fill" : "circle").font(.title2).foregroundColor(acik ? Renk.vurgu : .primary).background(.regularMaterial, in: Circle()).padding(6) }
                    .overlay { if acik { RoundedRectangle(cornerRadius: 6).stroke(Renk.vurgu, lineWidth: 3) } }
            }.buttonStyle(.plain).accessibilityAddTraits(acik ? .isSelected : [])
        } else { NavigationLink { SayfaGorunumu(kitap: id, sayfa: s.id) } label: { kutuIci(i, s) }.contextMenu { Button { secim = [s.id] } label: { Label(tx("Birden çok seç", "Select several", "Seleccionar varias"), systemImage: "checkmark.circle") }; islemler(k, i, s) } }
    }
    private func kutuIci(_ i: Int, _ s: Sayfa) -> some View {
            VStack(alignment: .leading, spacing: 5) {
                Resim(url: depo.dosya(id, s.gorsel ?? s.kaynak), kenar: 360).aspectRatio(0.72, contentMode: .fill).frame(minWidth: 0, maxWidth: .infinity).clipped().cornerRadius(6)
                    .overlay(alignment: .center) { if s.durum == .okunuyor { ProgressView().padding(10).background(.regularMaterial, in: Circle()) } }
                HStack(spacing: 4) { Text("\(i + 1)").font(.caption.weight(.semibold)).foregroundColor(.primary); Text(etiket(s)).font(.caption2).foregroundColor(s.uyari != nil || s.durum == .hata || s.tekrar != nil ? Renk.vurgu : .secondary).lineLimit(1) }
            }
    }
    private func etiket(_ s: Sayfa) -> String { if s.tekrar != nil { return tx("Tekrar", "Duplicate", "Duplicada") }; if s.uyari != nil { return tx("Parmak var", "Finger", "Dedo") }
        switch s.durum { case .bekliyor: return tx("Bekliyor", "Waiting", "En espera"); case .okunuyor: return tx("Okunuyor", "Reading", "Leyendo"); case .tamam: return tx("\(s.kelime) kelime", "\(s.kelime) words", "\(s.kelime) palabras"); case .hata: return tx("Hata", "Error", "Error") } }

    @ViewBuilder private func islemler(_ k: Kitap, _ i: Int, _ s: Sayfa) -> some View {
        Button { depo.degistir(id, s.id) { $0.durum = .bekliyor }; motor.baslat(id) } label: { Label(tx("Yeniden oku", "Read again", "Leer de nuevo"), systemImage: "arrow.clockwise") }
        Button { kirp = s } label: { Label(tx("Kenarları düzelt", "Adjust edges", "Ajustar bordes"), systemImage: "crop") }
        Button { depo.dondur(id, s.id, 1); motor.baslat(id) } label: { Label(tx("Sağa döndür", "Rotate right", "Girar a la derecha"), systemImage: "rotate.right") }
        Button { depo.dondur(id, s.id, -1); motor.baslat(id) } label: { Label(tx("Sola döndür", "Rotate left", "Girar a la izquierda"), systemImage: "rotate.left") }
        if s.yari != nil { Button { depo.birlestir(id, s.id); motor.baslat(id) } label: { Label(tx("Çift sayfa değil, birleştir", "Not a spread, join", "No es una doble página, unir"), systemImage: "rectangle") } }
        else if s.duzeltilmis == nil { Button { depo.degistir(id, s.id) { $0.ayirma = 2; $0.durum = .bekliyor }; motor.baslat(id) } label: { Label(tx("Çift sayfayı ayır", "Split into two pages", "Dividir en dos páginas"), systemImage: "rectangle.split.2x1") } }
        Button { depo.degistir(id, s.id) { $0.duzlestirme.toggle(); $0.durum = .bekliyor }; motor.baslat(id) } label: { Label(s.duzlestirme ? tx("Düzleştirmeyi kapat", "Turn flattening off", "Desactivar el aplanado") : tx("Düzleştirmeyi aç", "Turn flattening on", "Activar el aplanado"), systemImage: "perspective") }
        if s.tekrar != nil { Button { depo.degistir(id, s.id) { $0.tekrar = nil; $0.tekrarDegil = true } } label: { Label(tx("Tekrar değil, dahil et", "Not a duplicate, include", "No es un duplicado, incluir"), systemImage: "checkmark") } }
        if i > 0 { Button { depo.tasi(id, s.id, -1) } label: { Label(tx("Öne taşı", "Move earlier", "Mover hacia delante"), systemImage: "arrow.left") } }
        if i < k.sayfalar.count - 1 { Button { depo.tasi(id, s.id, 1) } label: { Label(tx("Arkaya taşı", "Move later", "Mover hacia atrás"), systemImage: "arrow.right") } }
        Button(role: .destructive) { depo.sayfaSil(id, s.id) } label: { Label(tx("Sayfayı sil", "Delete page", "Eliminar página"), systemImage: "trash") }
    }

    private func ekle(_ v: [NSItemProvider]) {
        guard !v.isEmpty else { return }
        mesgul = tx("Fotoğraflar ekleniyor", "Adding photos", "Añadiendo fotos"); var olmayan = 0
        func git(_ i: Int) {
            guard i < v.count else { mesgul = nil; if olmayan > 0 { hata = tx("\(olmayan) fotoğraf eklenemedi.", "\(olmayan) photo(s) could not be added.", "Fotos que no se pudieron añadir: \(olmayan).") }; motor.baslat(id); return }
            v[i].loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { d, _ in DispatchQueue.main.async { if d.flatMap({ depo.sayfaEkle(id, $0) }) == nil { olmayan += 1 }; git(i + 1) } }
        }
        git(0)
    }
    private func dosyaEkle(_ us: [URL]) {
        mesgul = tx("Dosyalar ekleniyor", "Adding files", "Añadiendo archivos")
        DispatchQueue.global(qos: .userInitiated).async {
            var olmayan = 0
            for u in us {
                let izin = u.startAccessingSecurityScopedResource(); defer { if izin { u.stopAccessingSecurityScopedResource() } }
                if u.pathExtension.lowercased() == "pdf", let p = PDFDocument(url: u) {
                    for i in 0..<p.pageCount { autoreleasepool {
                        guard let s = p.page(at: i) else { return }; let r = s.bounds(for: .cropBox), o = min(200.0 / 72, 3600 / max(r.width, r.height, 1))
                        let don = s.rotation % 180 != 0; let b = don ? CGSize(width: r.height * o, height: r.width * o) : CGSize(width: r.width * o, height: r.height * o)
                        guard let d = s.thumbnail(of: b, for: .cropBox).jpegData(compressionQuality: 0.95) else { olmayan += 1; return }
                        DispatchQueue.main.sync { mesgul = tx("PDF sayfası \(i + 1)/\(p.pageCount)", "PDF page \(i + 1)/\(p.pageCount)", "Página PDF \(i + 1)/\(p.pageCount)"); if depo.sayfaEkle(id, d) == nil { olmayan += 1 } }
                    } }
                } else if let d = try? Data(contentsOf: u) { DispatchQueue.main.sync { if depo.sayfaEkle(id, d) == nil { olmayan += 1 } } } else { olmayan += 1 }
            }
            let n = olmayan; DispatchQueue.main.async { mesgul = nil; if n > 0 { hata = tx("\(n) dosya ya da sayfa eklenemedi.", "\(n) file(s) or page(s) could not be added.", "Archivos o páginas que no se pudieron añadir: \(n).") }; motor.baslat(id) }
        }
    }
}

/// Sayfa görüntüsünü Fotoğraflar'a ekler (yalnız ekleme izni ister).
enum FotoKaydi {
    static func kaydet(_ d: [Data], _ bitti: @escaping (String?) -> Void) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { i in
            guard i == .authorized || i == .limited else { DispatchQueue.main.async { bitti(tx("Fotoğraflara ekleme izni kapalı. Ayarlar > Papyrio Scan bölümünden açabilirsiniz.", "Permission to add photos is off. You can turn it on in Settings > Papyrio Scan.", "No hay permiso para añadir fotos. Puedes activarlo en Ajustes > Papyrio Scan.")) }; return }
            PHPhotoLibrary.shared().performChanges({ for x in d { PHAssetCreationRequest.forAsset().addResource(with: .photo, data: x, options: nil) } }) { ok, e in DispatchQueue.main.async { bitti(ok ? nil : (e?.localizedDescription ?? tx("Kaydedilemedi", "Could not save", "No se pudo guardar"))) } }
        }
    }
}

struct FotoSecici: UIViewControllerRepresentable {
    let secildi: ([NSItemProvider]) -> Void
    @Environment(\.dismiss) private var kapat
    func makeCoordinator() -> K { K(self) }
    func makeUIViewController(context: Context) -> PHPickerViewController {
        var c = PHPickerConfiguration(); c.filter = .images; c.selectionLimit = 0; if #available(iOS 15, *) { c.selection = .ordered }
        let v = PHPickerViewController(configuration: c); v.delegate = context.coordinator; return v
    }
    func updateUIViewController(_ v: PHPickerViewController, context: Context) {}
    final class K: NSObject, PHPickerViewControllerDelegate { let p: FotoSecici; init(_ p: FotoSecici) { self.p = p }
        func picker(_ v: PHPickerViewController, didFinishPicking r: [PHPickerResult]) { p.kapat(); p.secildi(r.map { $0.itemProvider }) } }
}

struct KutuKatmani: View {
    let kutular: [Kutu]; var bitti = true
    var body: some View {
        Canvas { c, b in for k in kutular {
            let r = CGRect(x: k.r.minX * b.width, y: k.r.minY * b.height, width: k.r.width * b.width, height: k.r.height * b.height)
            let renk: Color = !bitti ? .yellow : k.guven < Ayarlar.dusukGuven ? .orange : .green
            c.fill(Path(r), with: .color(renk.opacity(0.25))); c.stroke(Path(r), with: .color(renk), lineWidth: 1)
        } }.allowsHitTesting(false).accessibilityHidden(true)
    }
}

struct SayfaGorunumu: View {
    let kitap: UUID; let sayfa: Int64
    @EnvironmentObject var depo: Depo
    @EnvironmentObject var motor: Motor
    @State private var metin = ""
    @State private var kutular: [Kutu] = []
    @State private var goster = true
    @FocusState private var yaziyor: Bool
    @State private var kirp = false
    @State private var bilgi: String?
    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea()
            if let s = depo.sayfa(kitap, sayfa) {
                ScrollView { VStack(alignment: .leading, spacing: 14) {
                    Resim(url: depo.dosya(kitap, s.gorsel ?? s.kaynak), kenar: 1600).aspectRatio(s.en > 0 ? CGFloat(s.en) / CGFloat(s.boy) : 0.7, contentMode: .fit).overlay { if goster && s.durum == .tamam { KutuKatmani(kutular: kutular) } }.cornerRadius(6)
                    HStack(spacing: 10) {
                        Button { kirp = true } label: { Label(tx("Kenarları düzelt", "Adjust edges", "Ajustar bordes"), systemImage: "crop").frame(maxWidth: .infinity) }.buttonStyle(.bordered)
                        Button { if let k = depo.kitap(kitap), let d = Cikti.jpeg(k, s) { FotoKaydi.kaydet([d]) { bilgi = $0 ?? tx("Fotoğraflara kaydedildi", "Saved to Photos", "Guardado en Fotos") } } } label: { Label(tx("Görsel kaydet", "Save image", "Guardar imagen"), systemImage: "photo").frame(maxWidth: .infinity) }.buttonStyle(.bordered)
                    }
                    if let b = bilgi { Text(b).font(.footnote).foregroundColor(.secondary) }
                    Toggle(tx("Okunan kelimeleri göster", "Show the words that were read", "Mostrar las palabras leídas"), isOn: $goster).font(.subheadline)
                    if let u = s.uyari { Label(u, systemImage: "hand.raised").font(.subheadline).foregroundColor(Renk.vurgu) }
                    if let h = s.hata { Label(h, systemImage: "exclamationmark.triangle").font(.subheadline).foregroundColor(.red) }
                    if s.dusuk > 0 { Text(tx("Turuncu işaretli \(s.dusuk) kelime emin olunmadan okundu; metinde kontrol edin.", "\(s.dusuk) word(s) marked orange are uncertain; check them in the text.", "Las palabras marcadas en naranja (\(s.dusuk)) son dudosas; revísalas en el texto.")).font(.footnote).foregroundColor(.secondary) }
                    TextEditor(text: $metin).focused($yaziyor).font(.system(.body, design: .serif)).frame(minHeight: 340).seffafYazi().padding(8).background(Renk.kart).cornerRadius(8).accessibilityLabel(tx("Sayfa metni", "Page text", "Texto de la página"))
                    HStack { Button(tx("Düzeltmeyi kaydet", "Save correction", "Guardar corrección")) { depo.degistir(kitap, sayfa) { $0.duzeltilmis = metin == $0.metin ? nil : metin }; motor.tekrarBak(kitap, sayfa); yaziyor = false }.buttonStyle(.borderedProminent).disabled(metin == s.gecerliMetin)
                        if s.duzeltilmis != nil { Button(tx("Geri al", "Undo", "Deshacer")) { depo.degistir(kitap, sayfa) { $0.duzeltilmis = nil }; metin = s.metin }.buttonStyle(.bordered) } }
                }.padding(16).sutun() }
                .fullScreenCover(isPresented: $kirp) { KirpmaGorunumu(kitap: kitap, sayfa: sayfa) }
                .onAppear { yukle(s) }.onChange(of: s.metin) { _ in yukle(depo.sayfa(kitap, sayfa) ?? s) }
            }
        }.navigationTitle(tx("Sayfa \((depo.kitap(kitap)?.sayfalar.firstIndex { $0.id == sayfa } ?? 0) + 1)", "Page \((depo.kitap(kitap)?.sayfalar.firstIndex { $0.id == sayfa } ?? 0) + 1)", "Página \((depo.kitap(kitap)?.sayfalar.firstIndex { $0.id == sayfa } ?? 0) + 1)")).navigationBarTitleDisplayMode(.inline)
    }
    private func yukle(_ s: Sayfa) { metin = s.gecerliMetin; kutular = (try? String(contentsOf: depo.kelimeDosyasi(kitap, sayfa), encoding: .utf8)).flatMap { IosCore.shared.decode(s: $0) }.map { Motor.kutular($0.words) } ?? [] }
}
