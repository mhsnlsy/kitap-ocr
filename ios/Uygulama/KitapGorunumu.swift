import SwiftUI
import PhotosUI
import PDFKit
import UniformTypeIdentifiers
import KitapCore

enum IosKopru { static func isbn(_ s: String) -> String? { IosCore.shared.isbn(raw: s) } }

struct Paylas: Identifiable { let id = UUID(); let urls: [URL] }
struct PaylasPenceresi: UIViewControllerRepresentable {
    let urls: [URL]
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: urls, applicationActivities: nil) }
    func updateUIViewController(_ v: UIActivityViewController, context: Context) {}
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
    private let izgara = [GridItem(.adaptive(minimum: 100), spacing: 12)]

    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea(); if let k = depo.kitap(id) { icerik(k) } }
            .navigationTitle(depo.kitap(id)?.ad ?? "").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { Menu {
                Button { kunye = true } label: { Label("Künyeyi düzenle", systemImage: "pencil") }
                Button { foto = true } label: { Label("Fotoğraflardan ekle", systemImage: "photo.on.rectangle") }
                Button { dosya = true } label: { Label("Dosya ya da PDF ekle", systemImage: "doc.badge.plus") }
                Button { depo.degistir(id) { for i in $0.sayfalar.indices { $0.sayfalar[i].durum = .bekliyor } }; motor.baslat(id) } label: { Label("Tümünü yeniden oku", systemImage: "arrow.clockwise") }
                Button(role: .destructive) { silSor = true } label: { Label("Kitabı sil", systemImage: "trash") }
            } label: { Image(systemName: "ellipsis.circle") }.accessibilityLabel("Kitap işlemleri") } }
            .fullScreenCover(isPresented: $tara, onDismiss: { motor.baslat(id) }) { TaramaGorunumu(kitap: id) }
            .sheet(isPresented: $kunye) { Kunye(kitap: depo.kitap(id)) }
            .sheet(isPresented: $foto) { FotoSecici { ekle($0) } }
            .sheet(item: $paylas) { PaylasPenceresi(urls: $0.urls) }
            .fileImporter(isPresented: $dosya, allowedContentTypes: [.image, .pdf], allowsMultipleSelection: true) { if case .success(let u) = $0 { dosyaEkle(u) } }
            .alert("Kitap silinsin mi?", isPresented: $silSor) { Button("Sil", role: .destructive) { geri(); depo.sil(id) }; Button("Vazgeç", role: .cancel) {} } message: { Text("Sayfa fotoğrafları ve okunan metin de silinir. Geri alınamaz.") }
            .alert("Olmadı", isPresented: Binding(get: { hata != nil }, set: { if !$0 { hata = nil } })) { Button("Tamam") {} } message: { Text(hata ?? "") }
    }

    @ViewBuilder private func icerik(_ k: Kitap) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                let kunyeYazi = [k.yazar, k.yayinevi, k.yil].filter { !$0.isEmpty }.joined(separator: ", ")
                if !kunyeYazi.isEmpty { Text(kunyeYazi).font(.subheadline).foregroundColor(.secondary) }
                Button { tara = true } label: { Label("Sayfa tara", systemImage: "camera.viewfinder").font(.headline).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                if k.tamam > 0 {
                    HStack(spacing: 10) {
                        cikti("EPUB al", "book", k) { [try Cikti.dosyaYaz($0, "epub", Cikti.epub($0))] }
                        cikti("PDF al", "doc.richtext", k) { [try Cikti.dosyaYaz($0, "pdf", Cikti.pdf($0))] }
                        cikti("Metin", "text.alignleft", k) { [try Cikti.dosyaYaz($0, "txt", Cikti.metin($0))] }
                    }
                }
                if let m = mesgul { HStack(spacing: 10) { ProgressView(); Text(m).font(.subheadline) } }
                let bek = k.sayfalar.filter { $0.durum == .bekliyor || $0.durum == .okunuyor }.count
                if motor.calisan == id && bek > 0 {
                    VStack(alignment: .leading, spacing: 6) {
                        ProgressView(value: Double(k.sayfalar.count - bek), total: Double(max(k.sayfalar.count, 1)))
                        HStack { Text("\(bek) sayfa okunuyor").font(.footnote).foregroundColor(.secondary); Spacer(); Button("Duraklat") { motor.durdur() }.font(.footnote) }
                    }
                } else if bek > 0 { Button { motor.baslat(id) } label: { Label("Bekleyen \(bek) sayfayı oku", systemImage: "play") } }
                LazyVGrid(columns: izgara, spacing: 14) { ForEach(Array(k.sayfalar.enumerated()), id: \.element.id) { i, s in kutu(k, i, s) } }
            }.padding(16)
        }
    }

    private func cikti(_ ad: String, _ simge: String, _ k: Kitap, _ f: @escaping (Kitap) throws -> [URL]) -> some View {
        Button {
            mesgul = "Hazırlanıyor"
            DispatchQueue.global(qos: .userInitiated).async { let r = Result { try f(k) }; DispatchQueue.main.async { mesgul = nil; switch r { case .success(let u): paylas = Paylas(urls: u); case .failure(let e): hata = "Dosya oluşturulamadı: \(e.localizedDescription)" } } }
        } label: { VStack(spacing: 4) { Image(systemName: simge); Text(ad).font(.footnote.weight(.medium)) }.frame(maxWidth: .infinity, minHeight: 44) }.buttonStyle(.bordered).disabled(mesgul != nil)
    }

    private func kutu(_ k: Kitap, _ i: Int, _ s: Sayfa) -> some View {
        NavigationLink { SayfaGorunumu(kitap: id, sayfa: s.id) } label: {
            VStack(alignment: .leading, spacing: 5) {
                Resim(url: depo.dosya(id, s.gorsel ?? s.kaynak), kenar: 360).aspectRatio(0.72, contentMode: .fill).frame(minWidth: 0, maxWidth: .infinity).clipped().cornerRadius(6)
                    .overlay(alignment: .center) { if s.durum == .okunuyor { ProgressView().padding(10).background(.regularMaterial, in: Circle()) } }
                HStack(spacing: 4) { Text("\(i + 1)").font(.caption.weight(.semibold)).foregroundColor(.primary); Text(etiket(s)).font(.caption2).foregroundColor(s.uyari != nil || s.durum == .hata || s.tekrar != nil ? Renk.vurgu : .secondary).lineLimit(1) }
            }
        }.contextMenu { islemler(k, i, s) }
    }
    private func etiket(_ s: Sayfa) -> String { if s.tekrar != nil { return "Tekrar" }; if s.uyari != nil { return "Parmak var" }
        switch s.durum { case .bekliyor: return "Bekliyor"; case .okunuyor: return "Okunuyor"; case .tamam: return "\(s.kelime) kelime"; case .hata: return "Hata" } }

    @ViewBuilder private func islemler(_ k: Kitap, _ i: Int, _ s: Sayfa) -> some View {
        Button { depo.degistir(id, s.id) { $0.durum = .bekliyor }; motor.baslat(id) } label: { Label("Yeniden oku", systemImage: "arrow.clockwise") }
        Button { depo.dondur(id, s.id, 1); motor.baslat(id) } label: { Label("Sağa döndür", systemImage: "rotate.right") }
        Button { depo.dondur(id, s.id, -1); motor.baslat(id) } label: { Label("Sola döndür", systemImage: "rotate.left") }
        if s.yari != nil { Button { depo.birlestir(id, s.id); motor.baslat(id) } label: { Label("Çift sayfa değil, birleştir", systemImage: "rectangle") } }
        else if s.duzeltilmis == nil { Button { depo.degistir(id, s.id) { $0.ayirma = 2; $0.durum = .bekliyor }; motor.baslat(id) } label: { Label("Çift sayfayı ayır", systemImage: "rectangle.split.2x1") } }
        Button { depo.degistir(id, s.id) { $0.duzlestirme.toggle(); $0.durum = .bekliyor }; motor.baslat(id) } label: { Label(s.duzlestirme ? "Düzleştirmeyi kapat" : "Düzleştirmeyi aç", systemImage: "perspective") }
        if s.tekrar != nil { Button { depo.degistir(id, s.id) { $0.tekrar = nil; $0.tekrarDegil = true } } label: { Label("Tekrar değil, dahil et", systemImage: "checkmark") } }
        if i > 0 { Button { depo.tasi(id, s.id, -1) } label: { Label("Öne taşı", systemImage: "arrow.left") } }
        if i < k.sayfalar.count - 1 { Button { depo.tasi(id, s.id, 1) } label: { Label("Arkaya taşı", systemImage: "arrow.right") } }
        Button(role: .destructive) { depo.sayfaSil(id, s.id) } label: { Label("Sayfayı sil", systemImage: "trash") }
    }

    private func ekle(_ v: [NSItemProvider]) {
        guard !v.isEmpty else { return }
        mesgul = "Fotoğraflar ekleniyor"; var olmayan = 0
        func git(_ i: Int) {
            guard i < v.count else { mesgul = nil; if olmayan > 0 { hata = "\(olmayan) fotoğraf eklenemedi." }; motor.baslat(id); return }
            v[i].loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { d, _ in DispatchQueue.main.async { if d.flatMap({ depo.sayfaEkle(id, $0) }) == nil { olmayan += 1 }; git(i + 1) } }
        }
        git(0)
    }
    private func dosyaEkle(_ us: [URL]) {
        mesgul = "Dosyalar ekleniyor"
        DispatchQueue.global(qos: .userInitiated).async {
            var olmayan = 0
            for u in us {
                let izin = u.startAccessingSecurityScopedResource(); defer { if izin { u.stopAccessingSecurityScopedResource() } }
                if u.pathExtension.lowercased() == "pdf", let p = PDFDocument(url: u) {
                    for i in 0..<p.pageCount { autoreleasepool {
                        guard let s = p.page(at: i) else { return }; let r = s.bounds(for: .cropBox), o = min(200.0 / 72, 3600 / max(r.width, r.height, 1))
                        let don = s.rotation % 180 != 0; let b = don ? CGSize(width: r.height * o, height: r.width * o) : CGSize(width: r.width * o, height: r.height * o)
                        guard let d = s.thumbnail(of: b, for: .cropBox).jpegData(compressionQuality: 0.95) else { olmayan += 1; return }
                        DispatchQueue.main.sync { mesgul = "PDF sayfası \(i + 1)/\(p.pageCount)"; if depo.sayfaEkle(id, d) == nil { olmayan += 1 } }
                    } }
                } else if let d = try? Data(contentsOf: u) { DispatchQueue.main.sync { if depo.sayfaEkle(id, d) == nil { olmayan += 1 } } } else { olmayan += 1 }
            }
            let n = olmayan; DispatchQueue.main.async { mesgul = nil; if n > 0 { hata = "\(n) dosya ya da sayfa eklenemedi." }; motor.baslat(id) }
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
    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea()
            if let s = depo.sayfa(kitap, sayfa) {
                ScrollView { VStack(alignment: .leading, spacing: 14) {
                    Resim(url: depo.dosya(kitap, s.gorsel ?? s.kaynak), kenar: 1600).aspectRatio(s.en > 0 ? CGFloat(s.en) / CGFloat(s.boy) : 0.7, contentMode: .fit).overlay { if goster && s.durum == .tamam { KutuKatmani(kutular: kutular) } }.cornerRadius(6)
                    Toggle("Okunan kelimeleri göster", isOn: $goster).font(.subheadline)
                    if let u = s.uyari { Label(u, systemImage: "hand.raised").font(.subheadline).foregroundColor(Renk.vurgu) }
                    if let h = s.hata { Label(h, systemImage: "exclamationmark.triangle").font(.subheadline).foregroundColor(.red) }
                    if s.dusuk > 0 { Text("Turuncu işaretli \(s.dusuk) kelime emin olunmadan okundu; metinde kontrol edin.").font(.footnote).foregroundColor(.secondary) }
                    TextEditor(text: $metin).focused($yaziyor).font(.system(.body, design: .serif)).frame(minHeight: 340).padding(8).background(Renk.kart).cornerRadius(8).accessibilityLabel("Sayfa metni")
                    HStack { Button("Düzeltmeyi kaydet") { depo.degistir(kitap, sayfa) { $0.duzeltilmis = metin == $0.metin ? nil : metin }; motor.tekrarBak(kitap, sayfa); yaziyor = false }.buttonStyle(.borderedProminent).disabled(metin == s.gecerliMetin)
                        if s.duzeltilmis != nil { Button("Geri al") { depo.degistir(kitap, sayfa) { $0.duzeltilmis = nil }; metin = s.metin }.buttonStyle(.bordered) } }
                }.padding(16) }
                .onAppear { yukle(s) }.onChange(of: s.metin) { _ in yukle(depo.sayfa(kitap, sayfa) ?? s) }
            }
        }.navigationTitle("Sayfa \((depo.kitap(kitap)?.sayfalar.firstIndex { $0.id == sayfa } ?? 0) + 1)").navigationBarTitleDisplayMode(.inline)
    }
    private func yukle(_ s: Sayfa) { metin = s.gecerliMetin; kutular = (try? String(contentsOf: depo.kelimeDosyasi(kitap, sayfa), encoding: .utf8)).flatMap { IosCore.shared.decode(s: $0) }.map { Motor.kutular($0.words) } ?? [] }
}
