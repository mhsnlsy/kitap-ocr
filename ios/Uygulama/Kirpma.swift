import SwiftUI
import KitapCore

/// Belgenin dört köşesi parmakla taşınır; uygulanınca sayfa özgün fotoğraftan yeniden kırpılıp okunur.
struct KirpmaGorunumu: View {
    let kitap: UUID; let sayfa: Int64
    @EnvironmentObject var depo: Depo
    @Environment(\.dismiss) private var kapat
    @State private var resim: UIImage?
    @State private var k: [CGFloat] = [0, 0, 1, 0, 1, 1, 0, 1]
    @State private var tutulan: Int?
    @State private var bas: [CGFloat] = []
    @State private var ilerleme: Float?
    @State private var mesaj: String?

    var body: some View {
        VStack(spacing: 12) {
            Text(mesaj ?? tx("Köşeleri belgenin köşelerine taşıyın.", "Drag the corners to the corners of the document.", "Arrastra las esquinas hasta las del documento.")).font(.subheadline).multilineTextAlignment(.center).padding(.top, 14).padding(.horizontal, 16)
            ZStack { if let r = resim { Image(uiImage: r).resizable().aspectRatio(contentMode: .fit).overlay { GeometryReader { g in tutamac(r, g.size) } } } else { ProgressView() } }.padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
            if let i = ilerleme { ProgressView(value: i).padding(.horizontal, 16) }
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    Button { bul() } label: { Text(tx("Otomatik bul", "Find edges", "Buscar bordes")).frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
                    Button { k = [0, 0, 1, 0, 1, 1, 0, 1] } label: { Text(tx("Tüm fotoğraf", "Whole photo", "Foto entera")).frame(maxWidth: .infinity, minHeight: 32) }.buttonStyle(.bordered)
                }
                HStack(spacing: 10) {
                    Button { kapat() } label: { Text(tx("Vazgeç", "Cancel", "Cancelar")).frame(maxWidth: .infinity, minHeight: 36) }.buttonStyle(.bordered)
                    Button { uygula() } label: { Text(tx("Uygula", "Apply", "Aplicar")).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                }
            }.padding(16).sutun(560).disabled(ilerleme != nil || resim == nil)
        }.background(Color.black.ignoresSafeArea()).foregroundColor(.white).environment(\.colorScheme, .dark).tint(Renk.vurgu).onAppear(perform: yukle)
    }

    private func nokta(_ i: Int, _ b: CGSize) -> CGPoint { CGPoint(x: k[i * 2] * b.width, y: k[i * 2 + 1] * b.height) }
    private func tutamac(_ r: UIImage, _ b: CGSize) -> some View {
        let q = cerceve(b); var dis = Path(CGRect(origin: .zero, size: b)); dis.addPath(q); let disi = dis
        return ZStack(alignment: .topLeading) {
            disi.fill(Color.black.opacity(0.5), style: FillStyle(eoFill: true)); q.stroke(Renk.kenar, lineWidth: 2)
            ForEach(0..<4, id: \.self) { i in kulp.position(nokta(i, b)) }
            if let t = tutulan { buyutec(r, t, b) }
        }.contentShape(Rectangle().inset(by: -30)).gesture(DragGesture(minimumDistance: 0).onChanged { d in surukle(d, b) }.onEnded { _ in tutulan = nil })
    }
    private var kulp: some View { ZStack { Circle().fill(Renk.kenar.opacity(0.35)).frame(width: 26, height: 26); Circle().fill(Renk.kenar).frame(width: 10, height: 10) } }
    private func cerceve(_ b: CGSize) -> Path { var p = Path(); p.move(to: nokta(0, b)); for i in 1..<4 { p.addLine(to: nokta(i, b)) }; p.closeSubpath(); return p }
    private func surukle(_ d: DragGesture.Value, _ b: CGSize) {
            if tutulan == nil {
                var yakin = 0, uz: CGFloat = .infinity
                for i in 0..<4 { let n = nokta(i, b); let m: CGFloat = hypot(n.x - d.startLocation.x, n.y - d.startLocation.y); if m < uz { uz = m; yakin = i } }
                guard uz < 70 else { return }; tutulan = yakin; bas = k
            }
            guard let t = tutulan else { return }; var n = k
            let yx: CGFloat = bas[t * 2] + d.translation.width / b.width, yy: CGFloat = bas[t * 2 + 1] + d.translation.height / b.height
            n[t * 2] = min(1, max(0, yx)); n[t * 2 + 1] = min(1, max(0, yy))
            if IosCore.shared.cropOf(p: n.map { KotlinDouble(value: Double($0)) }) != nil { k = n }
    }
    /// Parmak köşeyi örter: köşenin büyütülmüş hâli karşı üst köşede görünür.
    private func buyutec(_ r: UIImage, _ t: Int, _ b: CGSize) -> some View {
        let c: CGFloat = 110, z: CGFloat = 3, n = nokta(t, b)
        let kx: CGFloat = c / 2 - n.x * z, ky: CGFloat = c / 2 - n.y * z, yer: CGFloat = n.x < b.width / 2 ? b.width - c / 2 : c / 2
        return Image(uiImage: r).resizable().frame(width: b.width * z, height: b.height * z).offset(x: kx, y: ky).frame(width: c, height: c, alignment: .topLeading).background(Color.black).clipShape(Circle())
            .overlay { ZStack { Circle().stroke(Renk.kenar, lineWidth: 2); Rectangle().fill(Renk.kenar).frame(width: 22, height: 1.5); Rectangle().fill(Renk.kenar).frame(width: 1.5, height: 22) } }
            .position(x: yer, y: c / 2).allowsHitTesting(false)
    }

    private func yukle() {
        guard let s = depo.sayfa(kitap, sayfa) else { return }; let u = depo.dosya(kitap, s.kaynak)
        DispatchQueue.global(qos: .userInitiated).async {
            guard let g = Goruntu.oku(u, kenar: 1600) else { return }; let y: [UIImage.Orientation] = [.up, .right, .down, .left]
            let d = UIImage(cgImage: g, scale: 1, orientation: y[s.ceyrek % 4]); let f = UIGraphicsImageRendererFormat(); f.scale = 1; let r = UIGraphicsImageRenderer(size: d.size, format: f).image { _ in d.draw(at: .zero) }
            DispatchQueue.main.async { resim = r; if let c = s.kirpma, c != "-" { k = IosCore.shared.corners(crop: c).map { CGFloat($0.doubleValue) } } else { bul() } }
        }
    }
    private func bul() {
        guard let g = resim?.cgImage else { return }
        DispatchQueue.global(qos: .userInitiated).async {
            let c = (try? Motor.ortak.motor()).flatMap { Goruntu.ham(g, $0) }.flatMap { IosCore.shared.edgesOf(img: $0) }
            DispatchQueue.main.async { if let c = c { k = IosCore.shared.corners(crop: c).map { CGFloat($0.doubleValue) }; mesaj = nil } else { mesaj = tx("Kenarlar bulunamadı; köşeleri parmağınızla taşıyın.", "No edges found; drag the corners with your finger.", "No se encontraron los bordes; arrastra las esquinas con el dedo.") } }
        }
    }
    private func uygula() {
        guard let c = IosCore.shared.cropOf(p: k.map { KotlinDouble(value: Double($0)) }) else { return }
        depo.degistir(kitap, sayfa) { $0.kirpma = c }; ilerleme = 0; mesaj = tx("Sayfa düzleştirilip okunuyor…", "Straightening and reading the page…", "Enderezando y leyendo la página…")
        Motor.ortak.oku(kitap, sayfa, ilerleme: { ilerleme = $0 }) { r in ilerleme = nil; switch r { case .success: kapat(); case .failure(let e): mesaj = e.localizedDescription } }
    }
}
