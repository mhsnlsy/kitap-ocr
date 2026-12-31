import SwiftUI
import PDFKit
import KitapCore

/// Açılmış bir PDF. `donus`: sayfaların dosyadaki dönüşü (çeyrek).
struct PdfKaynak { let url: URL; let ad: String; let belge: PDFDocument; let donus: [Int]; let imzali: Bool }

/// İmza resmini sayfaya çizen not; kaydedilince görünümü dosyaya yazılır.
private final class ImzaNotu: PDFAnnotation {
    private var resim: CGImage?, yer = CGAffineTransform.identity
    convenience init(_ g: CGImage, _ t: CGAffineTransform) { self.init(bounds: CGRect(x: 0, y: 0, width: 1, height: 1).applying(t), forType: .stamp, withProperties: nil); resim = g; yer = t }
    override func draw(with box: PDFDisplayBox, in c: CGContext) { guard let g = resim else { return super.draw(with: box, in: c) }; c.saveGState(); c.concatenate(yer); c.interpolationQuality = .high; c.draw(g, in: CGRect(x: 0, y: 0, width: 1, height: 1)); c.restoreGState() }
}

/// PDF birleştirme, bölme, sıralama ve imza. Metin ve görseller yeniden sıkıştırılmaz.
enum PdfIs {
    struct Hata: LocalizedError { let m: String; var errorDescription: String? { m } }
    private static let kok = FileManager.default.temporaryDirectory.appendingPathComponent("pdf", isDirectory: true)
    private static let imzalar = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("imza", isDirectory: true)
    private static let bellek: NSCache<NSString, UIImage> = { let c = NSCache<NSString, UIImage>(); c.countLimit = 120; return c }()
    static let kuyruk = DispatchQueue(label: "pdf", qos: .userInitiated)

    static func temizle() { try? FileManager.default.removeItem(at: kok); let s = imza(); for f in dosyalar() where f != s { try? FileManager.default.removeItem(at: imzalar.appendingPathComponent(f)) } }

    static func ac(_ u: URL, ad: String? = nil) throws -> PdfKaynak {
        let izin = u.startAccessingSecurityScopedResource(); defer { if izin { u.stopAccessingSecurityScopedResource() } }
        let ad = ad ?? u.deletingPathExtension().lastPathComponent; let y = kok.appendingPathComponent(UUID().uuidString + ".pdf")
        try FileManager.default.createDirectory(at: kok, withIntermediateDirectories: true); try FileManager.default.copyItem(at: u, to: y)
        guard let d = PDFDocument(url: y) else { throw Hata(m: tx("“\(ad)” açılamadı; dosya bozuk olabilir.", "“\(ad)” could not be opened; the file may be damaged.", "No se pudo abrir “\(ad)”; puede que el archivo esté dañado.")) }
        if d.isLocked { throw Hata(m: tx("“\(ad)” parolalı; önce parolasını kaldırın.", "“\(ad)” has a password; remove it first.", "“\(ad)” tiene contraseña; quítala primero.")) }
        if d.isEncrypted && !(d.allowsDocumentAssembly && d.allowsDocumentChanges && d.allowsCopying && d.allowsPrinting) { throw Hata(m: tx("“\(ad)” değiştirmeye karşı korunuyor.", "“\(ad)” is protected against changes.", "“\(ad)” está protegido contra cambios.")) }
        var form: CGPDFDictionaryRef?, bayrak: CGPDFInteger = 0
        if let c = d.documentRef?.catalog, CGPDFDictionaryGetDictionary(c, "AcroForm", &form), let f = form { CGPDFDictionaryGetInteger(f, "SigFlags", &bayrak) }
        return PdfKaynak(url: y, ad: ad, belge: d, donus: (0..<d.pageCount).map { ((d.page(at: $0)?.rotation ?? 0) / 90 % 4 + 4) % 4 }, imzali: bayrak & 1 == 1)
    }

    // MARK: imza resmi
    private static func dosyalar() -> [String] { ((try? FileManager.default.contentsOfDirectory(atPath: imzalar.path)) ?? []).filter { $0.hasSuffix(".png") }.sorted() }
    static func imza() -> String? { dosyalar().last }
    static func imzaYaz(_ r: UIImage) throws -> String { try FileManager.default.createDirectory(at: imzalar, withIntermediateDirectories: true); let ad = String(format: "imza_%015.0f.png", Date().timeIntervalSince1970 * 1000); try (r.pngData() ?? Data()).write(to: imzalar.appendingPathComponent(ad), options: [.atomic, .completeFileProtectionUnlessOpen]); return ad }
    static func imzaSil() { try? FileManager.default.removeItem(at: imzalar) }
    static func imzaResmi(_ ad: String) -> UIImage? { if let r = bellek.object(forKey: ad as NSString) { return r }; guard let r = UIImage(contentsOfFile: imzalar.appendingPathComponent(ad).path) else { return nil }; bellek.setObject(r, forKey: ad as NSString); return r }

    /// Sayfanın son hâli: döndürülmüş, imzaları konmuş.
    static func onizle(_ k: [PdfKaynak], _ s: PdfSheet, _ kenar: CGFloat, _ isaretler: [PdfMark]? = nil) -> UIImage? {
        let y = k[Int(s.file)]; let a = "\(y.url.lastPathComponent)/\(s.page)@\(Int(kenar))" as NSString; var t: UIImage
        if let r = bellek.object(forKey: a) { t = r } else { guard let p = y.belge.page(at: Int(s.page)) else { return nil }; let b = p.bounds(for: .cropBox), yan = p.rotation % 180 != 0, w = yan ? b.height : b.width, h = yan ? b.width : b.height, o = kenar / max(w, h, 1)
            t = p.thumbnail(of: CGSize(width: max(w * o, 1), height: max(h * o, 1)), for: .cropBox); bellek.setObject(t, forKey: a) }
        let m = isaretler ?? s.marks; if s.turn == 0 && m.isEmpty { return t }
        let don = Int(s.turn), boy = don % 2 == 0 ? t.size : CGSize(width: t.size.height, height: t.size.width); let f = UIGraphicsImageRendererFormat(); f.scale = t.scale; f.opaque = true
        return UIGraphicsImageRenderer(size: boy, format: f).image { x in let c = x.cgContext
            UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: boy)); c.saveGState(); c.translateBy(x: boy.width / 2, y: boy.height / 2); c.rotate(by: CGFloat(don) * .pi / 2); t.draw(in: CGRect(x: -t.size.width / 2, y: -t.size.height / 2, width: t.size.width, height: t.size.height)); c.restoreGState()
            for i in m { guard let g = imzaResmi(i.image)?.cgImage else { continue }; let q = i.shown(turn: Int32(y.donus[Int(s.page)]) + s.turn).map { CGFloat($0.doubleValue) }
                let p0 = CGPoint(x: q[0] * boy.width, y: q[1] * boy.height), p1 = CGPoint(x: q[2] * boy.width, y: q[3] * boy.height), p2 = CGPoint(x: q[4] * boy.width, y: q[5] * boy.height)
                c.saveGState(); c.concatenate(CGAffineTransform(a: p1.x - p0.x, b: p1.y - p0.y, c: p2.x - p0.x, d: p2.y - p0.y, tx: p0.x, ty: p0.y)); c.draw(g, in: CGRect(x: 0, y: 0, width: 1, height: 1)); c.restoreGState() }
        }
    }

    // MARK: yazma
    /// Her parça bir dosya olur; adlar `ad`, birden çoksa "ad 1", "ad 2"…
    static func yaz(_ k: [PdfKaynak], _ parcalar: [[PdfSheet]], _ ad: String) throws -> [URL] {
        let y = FileManager.default.temporaryDirectory.appendingPathComponent("pdf-cikti", isDirectory: true); try? FileManager.default.removeItem(at: y); try FileManager.default.createDirectory(at: y, withIntermediateDirectories: true)
        let hane = String(parcalar.count).count
        return try parcalar.enumerated().map { i, p in let no = String(i + 1); let u = y.appendingPathComponent((parcalar.count == 1 ? ad : ad + " " + String(repeating: "0", count: hane - no.count) + no) + ".pdf"); try autoreleasepool { try yazBir(k, p, u) }; return u }
    }
    private static func yazBir(_ k: [PdfKaynak], _ s: [PdfSheet], _ u: URL) throws {
        let bozuk = Hata(m: tx("Sayfa okunamadı", "A page could not be read", "No se pudo leer una página"))
        var kul: [Int] = []; for x in s where !kul.contains(Int(x.file)) { kul.append(Int(x.file)) }
        var belge: [Int: PDFDocument] = [:]; for f in kul { guard let d = PDFDocument(url: k[f].url) else { throw bozuk }; belge[f] = d }
        let butun = kul.allSatisfy { f in s.filter { Int($0.file) == f }.map { Int($0.page) }.sorted() == Array(0..<belge[f]!.pageCount) }
        let sayfalar: [PDFPage] = try s.map { guard let p = belge[Int($0.file)]?.page(at: Int($0.page)) else { throw bozuk }; return p }
        let hedef: PDFDocument, son: [PDFPage]
        if butun && kul.count == 1 && s.enumerated().allSatisfy({ $0.offset == Int($0.element.page) }) { hedef = belge[kul[0]]!; son = sayfalar } // yalnız döndürme ya da imza: belge bütün kalır
        else {
            hedef = PDFDocument(); hedef.documentAttributes = belge[kul[0]]!.documentAttributes
            son = try sayfalar.enumerated().map { i, p in guard let q = p.copy() as? PDFPage else { throw bozuk }
                // başka sayfaya giden bağlantılar yeni dosyada boşa düşer; çıkarılan sayfanın içeriği de dosyada kalmasın
                for a in q.annotations where a.type == "Link" && a.url == nil { q.removeAnnotation(a) }
                hedef.insert(q, at: i); return q }
        }
        for (x, p) in zip(s, son) {
            for m in x.marks { guard let g = imzaResmi(m.image)?.cgImage else { throw Hata(m: tx("İmza bulunamadı", "Signature not found", "No se encontró la firma")) }; let b = p.bounds(for: .cropBox)
                let v = m.matrix(x: b.minX, y: b.minY, w: b.width, h: b.height).map { CGFloat($0.doubleValue) }; p.addAnnotation(ImzaNotu(g, CGAffineTransform(a: v[0], b: v[1], c: v[2], d: v[3], tx: v[4], ty: v[5]))) }
            if x.turn != 0 { p.rotation = (p.rotation + 90 * Int(x.turn)) % 360 }
        }
        guard hedef.write(to: u), PDFDocument(url: u)?.pageCount == s.count else { throw Hata(m: tx("PDF yazılamadı", "The PDF could not be written", "No se pudo escribir el PDF")) }
    }
}

private func sayfaYazi(_ n: Int) -> String { tx("\(n) sayfa", n == 1 ? "1 page" : "\(n) pages", n == 1 ? "1 página" : "\(n) páginas") }
private struct Cikacak: Identifiable { let id = UUID(); let parcalar: [[PdfSheet]] }
private struct Imzalanacak: Identifiable { let sayfa: PdfSheet; var id: Int32 { sayfa.id } }

/// PDF birleştirme, bölme, sayfa sıralama ve imza. `ilk`: açılışta yüklenecek dosya (taranan belge).
struct PdfGorunumu: View {
    var ilk: URL?; var ilkAd: String?; var deneme = ""
    @Environment(\.dismiss) private var geri
    @State private var kaynak: [PdfKaynak] = []
    @State private var plan = PdfPlan(sheets: [], next: 1)
    @State private var once: [PdfPlan] = []
    @State private var secili: Set<Int32> = []
    @State private var mesgul: String?
    @State private var bilgi: String?
    @State private var dosya = false
    @State private var bol = false
    @State private var cikan: Cikacak?
    @State private var imza: Imzalanacak?
    @State private var paylas: Paylas?
    @State private var cik = false
    @State private var kayitli = true
    @State private var basladi = false

    private func kume(_ s: Set<Int32>) -> Set<KotlinInt> { Set(s.map { KotlinInt(int: $0) }) }
    private func uygula(_ y: PdfPlan) { if y.isEqual(plan) { return }; once = Array((once + [plan]).suffix(60)); plan = y; kayitli = false; let v = Set(y.sheets.map { $0.id }); secili = secili.intersection(v) }

    var body: some View {
        ZStack { Renk.zemin.ignoresSafeArea(); if plan.sheets.isEmpty { bos } else { dolu } }
            .navigationTitle(secili.isEmpty ? tx("PDF araçları", "PDF tools", "Herramientas PDF") : tx("\(secili.count) seçildi", "\(secili.count) selected", "Seleccionadas: \(secili.count)")).navigationBarTitleDisplayMode(.inline).navigationBarBackButtonHidden(!kayitli)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) { if !kayitli { Button { cik = true } label: { Image(systemName: "chevron.left") }.accessibilityLabel(tx("Geri", "Back", "Atrás")) } }
                ToolbarItemGroup(placement: .navigationBarTrailing) { if !plan.sheets.isEmpty {
                    Button { if let o = once.popLast() { plan = o; secili = [] } } label: { Image(systemName: "arrow.uturn.backward") }.disabled(once.isEmpty).accessibilityLabel(tx("Geri al", "Undo", "Deshacer"))
                    Button { secili = secili.count == plan.sheets.count ? [] : Set(plan.sheets.map { $0.id }) } label: { Image(systemName: "checkmark.circle") }.accessibilityLabel(tx("Tümünü seç", "Select all", "Seleccionar todo"))
                    Button { dosya = true } label: { Image(systemName: "plus") }.disabled(mesgul != nil).accessibilityLabel(tx("PDF ekle", "Add a PDF", "Añadir un PDF"))
                } }
            }
            .fileImporter(isPresented: $dosya, allowedContentTypes: [.pdf], allowsMultipleSelection: true) { if case .success(let u) = $0 { ekle(u.map { ($0, nil) }) } }
            .sheet(isPresented: $bol) { BolGorunumu(plan: plan, secili: kume(secili)) { p in bol = false; DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { cikan = Cikacak(parcalar: p) } } }
            .sheet(item: $cikan) { c in CikarGorunumu(parca: c.parcalar.count, sayfa: c.parcalar[0].count, ad: kaynak[Int(c.parcalar[0][0].file)].ad) { ad in cikan = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { uret(c.parcalar, ad) } } }
            .sheet(item: $paylas) { PaylasPenceresi(urls: $0.urls) }
            .fullScreenCover(item: $imza) { i in ImzaYeri(kaynak: kaynak, s: i.sayfa) { m in uygula(plan.mark(id: i.sayfa.id, marks: m)) } }
            .alert(tx("Kaydetmeden çıkılsın mı?", "Leave without saving?", "¿Salir sin guardar?"), isPresented: $cik) { Button(tx("Çık", "Leave", "Salir"), role: .destructive) { geri() }; Button(tx("Vazgeç", "Cancel", "Cancelar"), role: .cancel) {} } message: { Text(tx("Yaptığınız değişiklikler kaybolur. Özgün PDF'ler yerinde durur.", "Your changes will be lost. The original PDFs stay as they are.", "Se perderán los cambios. Los PDF originales no se tocan.")) }
            .onAppear { guard !basladi else { return }; basladi = true; if let u = ilk { ekle([(u, ilkAd)], temiz: true) } else { PdfIs.kuyruk.async { PdfIs.temizle() } } }
    }
    private var bos: some View {
        VStack(spacing: 16) {
            if let m = mesgul { ProgressView(); Text(m) } else {
                Image(systemName: "doc.on.doc").font(.system(size: 48, weight: .light)).foregroundColor(Renk.vurgu)
                Text(tx("Bir ya da birkaç PDF seçin. Sayfaları sıralayıp birleştirebilir, bölebilir, silebilir, döndürebilir ve imzalayabilirsiniz.", "Choose one or more PDFs. You can reorder and merge pages, split, delete, rotate and sign them.", "Elige uno o varios PDF. Puedes ordenar y unir páginas, dividir, eliminar, girar y firmar.")).multilineTextAlignment(.center)
                Button { dosya = true } label: { Text(tx("PDF seç", "Choose PDFs", "Elegir PDF")).frame(minWidth: 160, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                Text(tx("Dosyalar telefonunuzda işlenir, hiçbir yere gönderilmez. Özgün PDF değişmez.", "Files are handled on your phone and never sent anywhere. The original PDF does not change.", "Los archivos se procesan en tu teléfono y no se envían a ningún sitio. El PDF original no cambia.")).font(.footnote).foregroundColor(.secondary).multilineTextAlignment(.center)
                if let b = bilgi { Text(b).font(.subheadline).foregroundColor(.red).multilineTextAlignment(.center) }
            }
        }.padding(28).sutun(520)
    }
    private var dolu: some View {
        VStack(spacing: 0) {
            if let m = mesgul { HStack(spacing: 10) { ProgressView(); Text(m).font(.subheadline) }.padding(8) }
            if let b = bilgi { HStack { Text(b).font(.subheadline); Spacer(); Button { bilgi = nil } label: { Image(systemName: "xmark") }.accessibilityLabel(tx("Kapat", "Close", "Cerrar")) }.padding(12).background(Renk.vurgu.opacity(0.18)) }
            if kaynak.count > 1 { ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 8) { ForEach(kaynak.indices, id: \.self) { i in dosyaDugmesi(i) } }.padding(.horizontal, 14).padding(.vertical, 8) } }
            ScrollView { LazyVGrid(columns: [GridItem(.adaptive(minimum: tablet ? 140 : 100), spacing: 10)], spacing: 10) { ForEach(Array(plan.sheets.enumerated()), id: \.element.id) { n, s in kutu(n + 1, s) } }.padding(12).sutun(900) }
            altBar
        }
    }
    private func dosyaDugmesi(_ i: Int) -> some View {
        let v = Set(plan.sheets.filter { Int($0.file) == i }.map { $0.id }), acik = !v.isEmpty && secili == v
        return Button { secili = acik ? [] : v } label: { Text("\(i + 1). \(kaynak[i].ad) · \(sayfaYazi(v.count))").font(.footnote.weight(.medium)).lineLimit(1).padding(.horizontal, 12).padding(.vertical, 7).foregroundColor(acik ? Renk.vurguUstu : .primary).background(acik ? Renk.vurgu : Renk.kart, in: Capsule()) }.buttonStyle(.plain).disabled(v.isEmpty)
    }
    private func kutu(_ n: Int, _ s: PdfSheet) -> some View {
        let acik = secili.contains(s.id)
        return Button { if acik { secili.remove(s.id) } else { secili.insert(s.id) } } label: {
            VStack(spacing: 4) {
                PdfKucuk(kaynak: kaynak, s: s).frame(height: 134).overlay(alignment: .topTrailing) { if acik { Image(systemName: "checkmark.circle.fill").font(.title3).foregroundColor(Renk.vurgu).background(Renk.zemin, in: Circle()) } }
                Text(kaynak.count > 1 ? "\(n)  (\(s.file + 1))" : "\(n)").font(.caption.weight(.medium)).foregroundColor(.primary)
            }.frame(maxWidth: .infinity).padding(6).background(acik ? Renk.vurgu.opacity(0.25) : Color.clear).cornerRadius(8).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(tx("Sayfa \(n)", "Page \(n)", "Página \(n)")).accessibilityAddTraits(acik ? .isSelected : [])
    }
    private var altBar: some View {
        let k = kume(secili)
        return VStack(spacing: 8) {
            if secili.isEmpty { Text(tx("Sıralamak, döndürmek, silmek ya da imzalamak için sayfalara dokunun.", "Tap pages to reorder, rotate, delete or sign them.", "Toca las páginas para ordenarlas, girarlas, eliminarlas o firmarlas.")).font(.footnote).foregroundColor(.secondary).multilineTextAlignment(.center) }
            else { ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 4) {
                arac("arrow.left", tx("Öne", "Earlier", "Antes"), plan.canMove(ids: k, by: -1)) { uygula(plan.move(ids: k, by: -1)) }
                arac("arrow.right", tx("Arkaya", "Later", "Después"), plan.canMove(ids: k, by: 1)) { uygula(plan.move(ids: k, by: 1)) }
                arac("rotate.right", tx("Döndür", "Rotate", "Girar")) { uygula(plan.turn(ids: k, by: 1)) }
                if secili.count == 1 { arac("signature", tx("İmzala", "Sign", "Firmar")) { imza = plan.only(ids: k).first.map { Imzalanacak(sayfa: $0) } } }
                arac("scissors", tx("Ayrı PDF", "Extract", "Extraer")) { cikan = Cikacak(parcalar: [plan.only(ids: k)]) }
                arac("trash", tx("Sil", "Delete", "Eliminar"), secili.count < plan.sheets.count) { uygula(plan.remove(ids: k)) }
                arac("arrow.left.to.line", tx("En başa", "To start", "Al inicio"), plan.canMove(ids: k, by: -1)) { uygula(plan.moveToEnd(ids: k, start: true)) }
                arac("arrow.right.to.line", tx("En sona", "To end", "Al final"), plan.canMove(ids: k, by: 1)) { uygula(plan.moveToEnd(ids: k, start: false)) }
            } } }
            HStack(spacing: 10) {
                Button { bol = true } label: { Text(tx("Böl", "Split", "Dividir")).frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered).disabled(mesgul != nil || plan.sheets.count < 2)
                Button { cikan = Cikacak(parcalar: [plan.sheets]) } label: { Text(tx("PDF'i al", "Get the PDF", "Obtener el PDF")).frame(maxWidth: .infinity, minHeight: 32).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent).disabled(mesgul != nil)
            }
        }.padding(12).background(Renk.kart.ignoresSafeArea(edges: .bottom))
    }
    private func arac(_ simge: String, _ ad: String, _ acik: Bool = true, _ f: @escaping () -> Void) -> some View { Button(action: f) { VStack(spacing: 4) { Image(systemName: simge).font(.body).frame(height: 22); Text(ad).font(.caption2) }.frame(minWidth: 56, minHeight: 44) }.disabled(!acik) }

    private func ekle(_ us: [(URL, String?)], temiz: Bool = false) {
        guard !us.isEmpty else { return }; mesgul = tx("PDF açılıyor…", "Opening the PDF…", "Abriendo el PDF…")
        PdfIs.kuyruk.async { if temiz { PdfIs.temizle() }; let r = us.map { u in Result { try PdfIs.ac(u.0, ad: u.1) } }
            DispatchQueue.main.async { var b: [String] = []; mesgul = nil
                for x in r { switch x { case .failure(let e): b.append(e.localizedDescription); case .success(let k): kaynak.append(k); plan = plan.add(file: Int32(kaynak.count - 1), pages: Int32(k.donus.count)); if kaynak.count > 1 { kayitli = false }
                    if k.imzali { b.append(tx("Bu PDF'te elektronik imza var; dosya değişince o imza geçersiz olur.", "This PDF has a digital signature; it becomes invalid once the file changes.", "Este PDF tiene una firma digital; dejará de ser válida al cambiar el archivo.")) } } }
                once = []; bilgi = b.isEmpty ? nil : b.joined(separator: "\n"); denemeAc() } }
    }
    /// Ekran görüntüsü denemeleri (-ekran pdf-…)
    private func denemeAc() { guard let s = plan.sheets.first else { return }
        switch deneme { case "pdf-secili": secili = [s.id]; case "pdf-bol": bol = true
        case "pdf-imza": if PdfIs.imza() == nil { let r = UIGraphicsImageRenderer(size: CGSize(width: 400, height: 160), format: { let f = UIGraphicsImageRendererFormat(); f.opaque = false; return f }()).image { _ in let p = UIBezierPath(); p.move(to: CGPoint(x: 20, y: 120)); p.addCurve(to: CGPoint(x: 200, y: 90), controlPoint1: CGPoint(x: 90, y: -60), controlPoint2: CGPoint(x: 120, y: 220)); p.addCurve(to: CGPoint(x: 380, y: 70), controlPoint1: CGPoint(x: 260, y: 0), controlPoint2: CGPoint(x: 300, y: 160)); p.lineWidth = 7; p.lineCapStyle = .round; UIColor(red: 0.1, green: 0.2, blue: 0.5, alpha: 1).setStroke(); p.stroke() }; _ = try? PdfIs.imzaYaz(r) }; imza = Imzalanacak(sayfa: s)
        case "pdf-imzali": if let i = PdfIs.imza() { plan = plan.mark(id: s.id, marks: [PdfMark.companion.place(u: 0.55, v: 0.8, w: 0.35, h: 0.1, turn: 0, image: i)]); secili = [s.id] }
        default: break } }
    private func uret(_ p: [[PdfSheet]], _ ad: String) {
        mesgul = tx("PDF hazırlanıyor…", "Preparing the PDF…", "Preparando el PDF…"); let k = kaynak
        PdfIs.kuyruk.async { let r = Result { try PdfIs.yaz(k, p, ad) }; DispatchQueue.main.async { mesgul = nil
            switch r { case .success(let u): kayitli = true; paylas = Paylas(urls: u); case .failure(let e): bilgi = tx("PDF oluşturulamadı: \(e.localizedDescription)", "Could not create the PDF: \(e.localizedDescription)", "No se pudo crear el PDF: \(e.localizedDescription)") } } }
    }
}

private struct PdfKucuk: View {
    let kaynak: [PdfKaynak]; let s: PdfSheet
    @State private var resim: UIImage?
    var body: some View {
        ZStack { if let r = resim { Image(uiImage: r).resizable().aspectRatio(contentMode: .fit).overlay(Rectangle().stroke(Color.gray.opacity(0.4), lineWidth: 1)) } else { Color.gray.opacity(0.12) } }.onAppear(perform: ciz).onChange(of: s) { _ in ciz() }
    }
    private func ciz() { let k = kaynak, x = s; PdfIs.kuyruk.async { let r = PdfIs.onizle(k, x, 420); DispatchQueue.main.async { if x.isEqual(s) { resim = r } } } }
}

private struct BolGorunumu: View {
    let plan: PdfPlan; let secili: Set<KotlinInt>; let bitti: ([[PdfSheet]]) -> Void
    @Environment(\.dismiss) private var kapat
    @State private var n = 1
    @State private var secimle: Bool
    init(plan: PdfPlan, secili: Set<KotlinInt>, bitti: @escaping ([[PdfSheet]]) -> Void) { self.plan = plan; self.secili = secili; self.bitti = bitti; _secimle = State(initialValue: !secili.isEmpty) }
    var body: some View {
        let p = secimle ? plan.before(ids: secili) : plan.every(n: Int32(n))
        NavigationView {
            Form {
                Section { Picker("", selection: $secimle) { Text(tx("Eşit parçalara", "Equal parts", "Partes iguales")).tag(false); Text(tx("Seçtiğim sayfalardan", "At selected pages", "En las seleccionadas")).tag(true) }.pickerStyle(.segmented).labelsHidden().disabled(secili.isEmpty)
                    if !secimle { Stepper(tx("Her parçada \(sayfaYazi(n))", "\(sayfaYazi(n)) per part", "\(sayfaYazi(n)) por parte"), value: $n, in: 1...max(1, plan.sheets.count - 1)) }
                } footer: { Text(secili.isEmpty ? tx("Belirli sayfalardan bölmek için önce o sayfaları seçin.", "To split at certain pages, select them first.", "Para dividir en páginas concretas, selecciónalas antes.") : tx("Seçtiğiniz her sayfada yeni bir PDF başlar.", "A new PDF starts at each page you selected.", "En cada página seleccionada empieza un PDF nuevo.")) }
                Section { Text(tx("\(p.count) PDF çıkacak.", "This makes \(p.count) PDFs.", "Se crearán \(p.count) PDF.")) }
            }.saydam().navigationTitle(tx("PDF'i böl", "Split the PDF", "Dividir el PDF")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Devam", "Continue", "Continuar")) { bitti(p) }.disabled(p.count < 2) } }
        }.navigationViewStyle(.stack)
    }
}
private struct CikarGorunumu: View {
    let parca: Int; let sayfa: Int; @State var ad: String; let bitti: (String) -> Void
    @Environment(\.dismiss) private var kapat
    var body: some View {
        NavigationView {
            Form { Section { TextField(tx("Dosya adı", "File name", "Nombre del archivo"), text: $ad) } header: { Text(tx("Dosya adı", "File name", "Nombre del archivo")) } footer: { Text(tx("Sonraki pencerede paylaşabilir ya da Dosyalar'a kaydedebilirsiniz.", "Next you can share it or save it to Files.", "Después podrás compartirlo o guardarlo en Archivos.")) } }.saydam()
                .navigationTitle(parca == 1 ? sayfaYazi(sayfa) : tx("\(parca) ayrı PDF", "\(parca) separate PDFs", "\(parca) PDF separados")).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Devam", "Continue", "Continuar")) { var k = Kitap(ad: ad); k.ad = String(ad.prefix(80)); let t = Cikti.dosyaAdi(k); bitti(ad.trimmingCharacters(in: .whitespaces).isEmpty ? "PDF" : t) } } }
        }.navigationViewStyle(.stack)
    }
}

/// İmzayı sayfada yerine koyma: sürükle, köşeden büyüt.
private struct ImzaYeri: View {
    let kaynak: [PdfKaynak]; let s: PdfSheet; let bitti: ([PdfMark]) -> Void
    @Environment(\.dismiss) private var kapat
    @State private var ad: String? = PdfIs.imza()
    @State private var ciz = false
    @State private var eski: [PdfMark]
    @State private var sayfa: UIImage?
    @State private var yer = CGPoint(x: 0.55, y: 0.78)
    @State private var en: CGFloat = 0.32
    @State private var tut: (CGPoint, CGFloat)?
    init(kaynak: [PdfKaynak], s: PdfSheet, bitti: @escaping ([PdfMark]) -> Void) { self.kaynak = kaynak; self.s = s; self.bitti = bitti; _eski = State(initialValue: s.marks) }
    private var resim: UIImage? { ad.flatMap { PdfIs.imzaResmi($0) } }
    private var boy: CGFloat { guard let r = resim, let p = sayfa else { return 0.1 }; return en * p.size.width / p.size.height * r.size.height / max(r.size.width, 1) }
    var body: some View {
        if ad == nil || ciz { ImzaCiz(vazgec: { if ad == nil { kapat() } else { ciz = false } }) { r in ad = try? PdfIs.imzaYaz(r); ciz = false } }
        else { NavigationView { VStack(spacing: 10) {
            GeometryReader { g in if let p = sayfa { let o = min(g.size.width / p.size.width, g.size.height / p.size.height), w = p.size.width * o, h = p.size.height * o
                ZStack(alignment: .topLeading) { Image(uiImage: p).resizable().frame(width: w, height: h).border(Color.gray.opacity(0.4)); if let r = resim { imzaKutusu(r, w, h) } }.frame(width: w, height: h).coordinateSpace(name: "sayfa").position(x: g.size.width / 2, y: g.size.height / 2)
            } else { ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity) } }.padding(12)
            Text(tx("İmzayı sürükleyip yerine koyun, köşesinden boyutunu ayarlayın. Bu, resim olarak eklenen bir imzadır; e-imza yerine geçmez.", "Drag the signature into place and resize it from the corner. It is added as a picture; it is not a certified digital signature.", "Arrastra la firma a su sitio y ajusta el tamaño desde la esquina. Se añade como imagen; no es una firma digital certificada.")).font(.footnote).foregroundColor(.secondary).multilineTextAlignment(.center).padding(.horizontal)
            HStack(spacing: 18) {
                Button(tx("Yeni imza çiz", "Draw a new one", "Dibujar otra")) { ciz = true }
                if !eski.isEmpty { Button(tx("Sayfadaki imzayı kaldır", "Remove from page", "Quitar de la página")) { eski = []; yukle() } } else if !s.marks.isEmpty { Button(tx("İmzasız bırak", "Leave unsigned", "Dejar sin firma")) { bitti([]); kapat() } } else { Button(tx("Kayıtlı imzayı sil", "Delete saved signature", "Eliminar la firma guardada")) { PdfIs.imzaSil(); kapat() } }
            }.font(.subheadline).padding(.bottom, 10)
        }.background(Renk.zemin.ignoresSafeArea()).navigationTitle(tx("İmzala", "Sign", "Firmar")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { kapat() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Koy", "Place", "Colocar")) { koy() }.disabled(sayfa == nil) } }
        }.navigationViewStyle(.stack).onAppear(perform: yukle) }
    }
    private func imzaKutusu(_ r: UIImage, _ w: CGFloat, _ h: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            Image(uiImage: r).resizable().frame(width: en * w, height: boy * h).overlay(Rectangle().stroke(Renk.vurgu, lineWidth: 1.5)).contentShape(Rectangle()).offset(x: yer.x * w, y: yer.y * h).accessibilityLabel(tx("İmza", "Signature", "Firma"))
                .gesture(DragGesture(coordinateSpace: .named("sayfa")).onChanged { d in let b = tut ?? (yer, en); tut = b; yer = CGPoint(x: min(max(b.0.x + d.translation.width / w, 0), max(1 - en, 0)), y: min(max(b.0.y + d.translation.height / h, 0), max(1 - boy, 0))) }.onEnded { _ in tut = nil })
            Image(systemName: "arrow.up.left.and.arrow.down.right").font(.caption.bold()).foregroundColor(Renk.vurguUstu).frame(width: 26, height: 26).background(Renk.vurgu, in: Circle()).padding(9).contentShape(Rectangle()).offset(x: (yer.x + en) * w - 22, y: (yer.y + boy) * h - 22).accessibilityLabel(tx("Boyutu değiştir", "Resize", "Cambiar el tamaño"))
                .gesture(DragGesture(coordinateSpace: .named("sayfa")).onChanged { d in let b = tut ?? (yer, en); tut = b; let o = boy / en; en = min(max(b.1 + d.translation.width / w, 0.06), max(min(1 - yer.x, (1 - yer.y) / o), 0.06)) }.onEnded { _ in tut = nil })
        }
    }
    private func yukle() { let k = kaynak, x = s, m = eski; PdfIs.kuyruk.async { let r = PdfIs.onizle(k, x, 1400, m); DispatchQueue.main.async { sayfa = r } } }
    private func koy() { guard let a = ad else { return }; bitti(eski + [PdfMark.companion.place(u: Double(yer.x), v: Double(yer.y), w: Double(en), h: Double(boy), turn: Int32(kaynak[Int(s.file)].donus[Int(s.page)]) + s.turn, image: a)]); kapat() }
}

/// Parmakla imza çizme. Sonuç saydam zeminli, kenarları kırpılmış resimdir.
private struct ImzaCiz: View {
    let vazgec: () -> Void; let bitti: (UIImage) -> Void
    @State private var cizgiler: [[CGPoint]] = []
    @State private var simdi: [CGPoint] = []
    @State private var mavi = false
    private var renk: UIColor { mavi ? UIColor(red: 0.106, green: 0.227, blue: 0.549, alpha: 1) : UIColor(white: 0.07, alpha: 1) }
    private static func yol(_ p: [CGPoint]) -> UIBezierPath { let y = UIBezierPath(); guard let i = p.first else { return y }; y.move(to: i); if p.count == 1 { y.addLine(to: CGPoint(x: i.x + 0.1, y: i.y)) }
        for k in p.indices.dropFirst() { y.addQuadCurve(to: CGPoint(x: (p[k - 1].x + p[k].x) / 2, y: (p[k - 1].y + p[k].y) / 2), controlPoint: p[k - 1]) }; if p.count > 1 { y.addLine(to: p[p.count - 1]) }; y.lineWidth = 3.2; y.lineCapStyle = .round; y.lineJoinStyle = .round; return y }
    private func resim() -> UIImage {
        let h = cizgiler.flatMap { $0 }, k = CGRect(x: h.map { $0.x }.min()!, y: h.map { $0.y }.min()!, width: h.map { $0.x }.max()! - h.map { $0.x }.min()!, height: h.map { $0.y }.max()! - h.map { $0.y }.min()!).insetBy(dx: -4, dy: -4)
        let f = UIGraphicsImageRendererFormat(); f.scale = 4; f.opaque = false; return UIGraphicsImageRenderer(size: k.size, format: f).image { x in x.cgContext.translateBy(x: -k.minX, y: -k.minY); renk.setStroke(); cizgiler.forEach { Self.yol($0).stroke() } }
    }
    var body: some View {
        NavigationView { VStack(alignment: .leading, spacing: 14) {
            Canvas { c, b in var t = Path(); t.move(to: CGPoint(x: 16, y: b.height * 0.75)); t.addLine(to: CGPoint(x: b.width - 16, y: b.height * 0.75)); c.stroke(t, with: .color(.gray.opacity(0.4)), lineWidth: 1)
                for l in cizgiler + [simdi] { c.stroke(Path(Self.yol(l).cgPath), with: .color(Color(renk)), style: StrokeStyle(lineWidth: 3.2, lineCap: .round, lineJoin: .round)) }
            }.frame(height: 230).background(Color.white).cornerRadius(10).overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.gray.opacity(0.4))).gesture(DragGesture(minimumDistance: 0).onChanged { simdi.append($0.location) }.onEnded { _ in if !simdi.isEmpty { cizgiler.append(simdi) }; simdi = [] }).accessibilityLabel(tx("İmza alanı", "Signature area", "Área de firma"))
            HStack(spacing: 14) {
                ForEach([false, true], id: \.self) { m in Button { mavi = m } label: { Circle().fill(m ? Color(red: 0.106, green: 0.227, blue: 0.549) : Color(white: 0.07)).frame(width: 30, height: 30).overlay(Circle().stroke(Renk.vurgu, lineWidth: mavi == m ? 3 : 0)) }.accessibilityLabel(m ? tx("Mavi", "Blue", "Azul") : tx("Siyah", "Black", "Negro")) }
                Spacer(); Button(tx("Temizle", "Clear", "Borrar")) { cizgiler = [] }.disabled(cizgiler.isEmpty)
            }
            Text(tx("İmzanız yalnız bu telefonda saklanır; sonraki belgelerde yeniden çizmeniz gerekmez.", "Your signature is kept only on this phone, so you do not have to draw it again.", "Tu firma se guarda solo en este teléfono, así no tendrás que dibujarla otra vez.")).font(.footnote).foregroundColor(.secondary)
            Spacer()
        }.padding(16).sutun(640).background(Renk.zemin.ignoresSafeArea()).navigationTitle(tx("İmzanızı çizin", "Draw your signature", "Dibuja tu firma")).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tx("Vazgeç", "Cancel", "Cancelar")) { vazgec() } }; ToolbarItem(placement: .confirmationAction) { Button(tx("Kullan", "Use", "Usar")) { bitti(resim()) }.disabled(cizgiler.isEmpty) } }
        }.navigationViewStyle(.stack)
    }
}
