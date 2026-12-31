import SwiftUI
import AVFoundation
import KitapCore

/// Kamera: önizleme, fotoğraf, sayfa çevrilme algılama ve barkod.
final class Kamera: NSObject, ObservableObject, AVCapturePhotoCaptureDelegate, AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureMetadataOutputObjectsDelegate {
    let oturum = AVCaptureSession()
    @Published var sorun: String?
    @Published var isikVar = false
    /// Ekranın yönü (telefonda hep dik; iPad yan tutulabilir). Önizleme ana iş parçacığında günceller.
    static var yon: AVCaptureVideoOrientation = .portrait
    /// Yatay gelen kareyi ekrana göre dikleştiren saat yönü çeyrek sayısı
    private static var ceyrek: Int32 { switch yon { case .landscapeRight: return 0; case .landscapeLeft: return 2; case .portraitUpsideDown: return 3; default: return 1 } }
    var hazir: (() -> Void)?        // sayfa yeni ve sabit (ana iş parçacığı)
    var barkod: ((String) -> Void)?
    /// Belge kipi: çerçeve için köşeler (0..1, dik önizlemeye göre) ve önizleme oranı
    var belge = false
    @Published var kose: [CGPoint]?
    @Published var oran: CGFloat = 0.75
    private let sabit = SteadyQuad(needMs: 700, tol: 0.014)
    private let foto = AVCapturePhotoOutput(), kuyruk = DispatchQueue(label: "kamera"), kare = DispatchQueue(label: "kamera.kare")
    private let algila = PageTurnDetector(stableNeeded: 4)
    private var aygit: AVCaptureDevice?, son: KotlinFloatArray?, sonZaman = 0.0, izle = false
    private var cekildi: ((Data?) -> Void)?

    func ac(barkodlu: Bool = false) {
        if Ornek.sahteFoto != nil { return }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: kur(barkodlu)
        case .notDetermined: AVCaptureDevice.requestAccess(for: .video) { v in DispatchQueue.main.async { v ? self.kur(barkodlu) : self.izinYok() } }
        default: izinYok()
        }
    }
    private func izinYok() { sorun = tx("Kamera izni kapalı. Ayarlar > Papyrio Scan bölümünden açabilirsiniz.", "Camera access is off. You can turn it on in Settings > Papyrio Scan.", "El acceso a la cámara está desactivado. Puedes activarlo en Ajustes > Papyrio Scan.") }
    private func kur(_ barkodlu: Bool) { kuyruk.async { [self] in
        if !oturum.inputs.isEmpty { oturum.startRunning(); return }
        guard let a = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back), let g = try? AVCaptureDeviceInput(device: a) else { DispatchQueue.main.async { self.sorun = tx("Bu aygıtta kullanılabilir kamera yok.", "No camera is available on this device.", "Este dispositivo no tiene ninguna cámara disponible.") }; return }
        aygit = a; oturum.beginConfiguration(); oturum.sessionPreset = barkodlu ? .high : .photo
        if oturum.canAddInput(g) { oturum.addInput(g) }
        if barkodlu { let m = AVCaptureMetadataOutput(); if oturum.canAddOutput(m) { oturum.addOutput(m); m.setMetadataObjectsDelegate(self, queue: .main); if m.availableMetadataObjectTypes.contains(.ean13) { m.metadataObjectTypes = [.ean13] } } }
        else {
            if oturum.canAddOutput(foto) { oturum.addOutput(foto); foto.isHighResolutionCaptureEnabled = true; foto.maxPhotoQualityPrioritization = .quality }
            let v = AVCaptureVideoDataOutput(); v.alwaysDiscardsLateVideoFrames = true; v.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange]
            v.setSampleBufferDelegate(self, queue: kare); if oturum.canAddOutput(v) { oturum.addOutput(v) }
        }
        if (try? a.lockForConfiguration()) != nil { if a.isFocusModeSupported(.continuousAutoFocus) { a.focusMode = .continuousAutoFocus }; if a.isAutoFocusRangeRestrictionSupported { a.autoFocusRangeRestriction = .near }; a.unlockForConfiguration() }
        oturum.commitConfiguration(); oturum.startRunning(); let t = a.hasTorch; DispatchQueue.main.async { self.isikVar = t }
    } }
    func kapat() { kuyruk.async { if self.oturum.isRunning { self.oturum.stopRunning() } } }
    func isik(_ a: Bool) { kuyruk.async { guard let d = self.aygit, d.hasTorch, (try? d.lockForConfiguration()) != nil else { return }; d.torchMode = a ? .on : .off; d.unlockForConfiguration() } }

    /// Yeni sayfa beklemeye başlar; `ayni` doğruysa hareket aranmaz (ilk sayfa, yeniden tarama).
    func bekle(ayni: Bool) { kare.async { self.algila.reset(reference: ayni ? nil : self.cekilen); self.sabit.reset(); self.izle = true }; kose = nil }
    func birak() { kare.async { self.izle = false } }
    private var cekilen: KotlinFloatArray?

    func cek(_ f: @escaping (Data?) -> Void) {
        if let s = Ornek.sahteFoto { f(s); return }
        kare.async { self.izle = false; self.cekilen = self.son }
        kuyruk.async { guard self.oturum.isRunning else { DispatchQueue.main.async { f(nil) }; return }
            self.cekildi = f; let s = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg]); s.isHighResolutionPhotoEnabled = true; s.flashMode = .off
            if let c = self.foto.connection(with: .video), c.isVideoOrientationSupported { c.videoOrientation = Kamera.yon }
            self.foto.capturePhoto(with: s, delegate: self) }
    }
    func photoOutput(_ o: AVCapturePhotoOutput, didFinishProcessingPhoto p: AVCapturePhoto, error: Error?) { let d = error == nil ? p.fileDataRepresentation() : nil; DispatchQueue.main.async { let f = self.cekildi; self.cekildi = nil; f?(d) } }

    func captureOutput(_ o: AVCaptureOutput, didOutput b: CMSampleBuffer, from c: AVCaptureConnection) {
        let t = CACurrentMediaTime(); guard t - sonZaman > 0.12, let p = CMSampleBufferGetImageBuffer(b) else { return }; sonZaman = t
        CVPixelBufferLockBaseAddress(p, .readOnly); defer { CVPixelBufferUnlockBaseAddress(p, .readOnly) }
        guard let a = CVPixelBufferGetBaseAddressOfPlane(p, 0) else { return }
        let w = CVPixelBufferGetWidthOfPlane(p, 0), h = CVPixelBufferGetHeightOfPlane(p, 0), s = CVPixelBufferGetBytesPerRowOfPlane(p, 0)
        // 4'te bire seyrelt: küçük karşılaştırma görüntüsü için yeterli
        let kw = w / 4, kh = h / 4; var d = Data(count: kw * kh); let k = a.assumingMemoryBound(to: UInt8.self)
        d.withUnsafeMutableBytes { q in let o = q.bindMemory(to: UInt8.self); for y in 0..<kh { let r = k + y * 4 * s; for x in 0..<kw { o[y * kw + x] = r[x * 4] } } }
        let kucuk = IosCore.shared.thumb(luma: d, w: Int32(kw), h: Int32(kh)); son = kucuk
        if belge { guard izle else { return }; if belgeBak(p, k, w, h, s, t) { izle = false; DispatchQueue.main.async { self.hazir?() } }; return }
        guard izle, algila.feed(t: kucuk) else { return }
        izle = false; DispatchQueue.main.async { self.hazir?() }
    }
    private static func bayt(_ f: Float) -> UInt8 { f < 0 ? 0 : f > 255 ? 255 : UInt8(f) }
    /// Karede belge kenarlarını arar; sabit ve belirginse true. Kareler yatay gelir, köşeler dik görüntüye çevrilir.
    private func belgeBak(_ p: CVPixelBuffer, _ y: UnsafeMutablePointer<UInt8>, _ w: Int, _ h: Int, _ s: Int, _ t: Double) -> Bool {
        guard let c0 = CVPixelBufferGetBaseAddressOfPlane(p, 1) else { return false }
        let c = c0.assumingMemoryBound(to: UInt8.self), cs = CVPixelBufferGetBytesPerRowOfPlane(p, 1), a = max(1, max(w, h) / 520), kw = w / a, kh = h / a
        var d = Data(count: kw * kh * 3)
        d.withUnsafeMutableBytes { q in let o = q.bindMemory(to: UInt8.self)
            for j in 0..<kh {
                let v = j * a
                for i in 0..<kw {
                    let x = i * a, e = (v / 2) * cs + (x / 2) * 2, n = (j * kw + i) * 3
                    let l = Float(y[v * s + x]), u = Float(c[e]) - 128, r = Float(c[e + 1]) - 128
                    let kirmizi: Float = l + 1.402 * r
                    let yu: Float = 0.344 * u, yr: Float = 0.714 * r
                    let yesil: Float = l - yu - yr
                    let mavi: Float = l + 1.772 * u
                    o[n] = Kamera.bayt(kirmizi); o[n + 1] = Kamera.bayt(yesil); o[n + 2] = Kamera.bayt(mavi)
                }
            }
        }
        let q = IosCore.shared.edges(rgb: d, w: Int32(kw), h: Int32(kh), quarters: w > h ? Kamera.ceyrek : 0); let tamam = sabit.feed(q: q, now: Int64(t * 1000))
        var g: [CGPoint]?
        if let m = sabit.shown {
            var l: [CGPoint] = []
            for i in 0..<4 { let px = m.p.get(index: Int32(i * 2)), py = m.p.get(index: Int32(i * 2 + 1)); l.append(CGPoint(x: CGFloat(px), y: CGFloat(py))) }
            g = l
        }
        let yan = Kamera.ceyrek % 2 == 0, r: CGFloat = yan ? CGFloat(max(w, h)) / CGFloat(min(w, h)) : CGFloat(min(w, h)) / CGFloat(max(w, h))
        DispatchQueue.main.async { self.kose = g; self.oran = r }
        return tamam
    }
    func metadataOutput(_ o: AVCaptureMetadataOutput, didOutput m: [AVMetadataObject], from c: AVCaptureConnection) { for x in m { if let v = (x as? AVMetadataMachineReadableCodeObject)?.stringValue, let i = IosKopru.isbn(v) { barkod?(i); barkod = nil; return } } }
}

struct Onizleme: UIViewRepresentable {
    let oturum: AVCaptureSession; var doldur = false
    final class V: UIView { override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }; var k: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
        private var dinle: NSObjectProtocol?
        override func didMoveToWindow() {
            super.didMoveToWindow(); setNeedsLayout()
            if let d = dinle { NotificationCenter.default.removeObserver(d); dinle = nil }
            // baş aşağı çevrilince boyut değişmez, bu yüzden dönüş ayrıca dinlenir
            if window != nil { dinle = NotificationCenter.default.addObserver(forName: UIDevice.orientationDidChangeNotification, object: nil, queue: .main) { [weak self] _ in DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { self?.setNeedsLayout() } } }
        }
        override func layoutSubviews() {
            super.layoutSubviews()
            guard let y = window?.windowScene?.interfaceOrientation else { return }
            switch y { case .landscapeLeft: Kamera.yon = .landscapeLeft; case .landscapeRight: Kamera.yon = .landscapeRight; case .portraitUpsideDown: Kamera.yon = .portraitUpsideDown; default: Kamera.yon = .portrait }
            if let d = ProcessInfo.processInfo.environment["YON_DOSYA"] { try? "\(Kamera.yon.rawValue)".write(toFile: d, atomically: true, encoding: .utf8) }  // yalnız test
            if let c = k.connection, c.isVideoOrientationSupported, c.videoOrientation != Kamera.yon { c.videoOrientation = Kamera.yon }
        }
    }
    func makeUIView(context: Context) -> V { let v = V(); v.backgroundColor = .black; v.k.session = oturum; v.k.videoGravity = doldur ? .resizeAspectFill : .resizeAspect; return v }
    func updateUIView(_ v: V, context: Context) { v.setNeedsLayout() }
}

struct BarkodGorunumu: View {
    let bulundu: (String) -> Void
    @StateObject private var kamera = Kamera()
    @Environment(\.dismiss) private var kapat
    var body: some View {
        ZStack { Color.black.ignoresSafeArea(); Onizleme(oturum: kamera.oturum, doldur: true).ignoresSafeArea()
            RoundedRectangle(cornerRadius: 12).stroke(.white, lineWidth: 2).frame(width: 280, height: 130)
            VStack { HStack { Button(tx("Kapat", "Close", "Cerrar")) { kapat() }.buttonStyle(.bordered).tint(.white); Spacer() }; Spacer(); Text(kamera.sorun ?? tx("Arka kapaktaki barkodu çerçeveye getirin", "Frame the barcode on the back cover", "Encuadra el código de barras de la contraportada")).foregroundColor(.white).multilineTextAlignment(.center) }.padding(20)
        }.onAppear { kamera.barkod = { UINotificationFeedbackGenerator().notificationOccurred(.success); bulundu($0) }; kamera.ac(barkodlu: true) }.onDisappear { kamera.kapat() }
    }
}

struct KoseCizgisi: View {
    let kose: [CGPoint]
    private func cizgi(_ b: CGSize) -> Path {
        var p = Path()
        for (i, k) in kose.enumerated() { let n = CGPoint(x: k.x * b.width, y: k.y * b.height); if i == 0 { p.move(to: n) } else { p.addLine(to: n) } }
        p.closeSubpath(); return p
    }
    var body: some View { GeometryReader { g in
        let y = cizgi(g.size)
        ZStack { y.fill(Renk.kenar.opacity(0.22)); y.stroke(Renk.kenar, style: StrokeStyle(lineWidth: 3, lineJoin: .round)) } } }
}

/// Canlı tarama: sayfa sabitlenince çeker, okur, sonucu kullanıcı onaylayana kadar gösterir.
struct TaramaGorunumu: View {
    let kitap: UUID
    enum Asama { case bekliyor, cekiyor, okuyor, sonuc }
    @StateObject private var kamera = Kamera()
    @EnvironmentObject var depo: Depo
    @Environment(\.dismiss) private var kapat
    @Environment(\.scenePhase) private var evre
    @State private var asama = Asama.bekliyor
    @State private var resimler: [UIImage] = []
    @State private var kutular: [Int: [Kutu]] = [:]
    @State private var ilerleme: Float = 0
    @State private var kimlikler: [Int64] = []
    @State private var yenile: Int64?
    @State private var hata: String?
    @State private var isik = false
    @State private var sayi = 0

    private var belge: Bool { depo.kitap(kitap)?.belgeMi ?? false }
    private var sayfalar: [Sayfa] { kimlikler.compactMap { depo.sayfa(kitap, $0) } }
    private var tekrar: Bool { asama == .sonuc && sayfalar.contains { $0.tekrar != nil } }
    /// Yaprak atlandıysa kitap henüz açıkken söylenir
    private var atlanan: PageGap? { depo.kitap(kitap)?.bosluklar.last { kimlikler.contains($0.sayfa) }?.bosluk }
    private var sorunlu: Bool { hata != nil || tekrar || atlanan != nil || sayfalar.contains { $0.uyari != nil || $0.dusuk >= 3 || $0.kelime < 5 } }
    private var durum: String {
        if let s = kamera.sorun { return s }
        switch asama {
        case .bekliyor: if belge { return tx("Belgeyi çerçeveye alıp sabit tutun, kenarları bulunca kendisi çeker", "Put the document in view and hold still; it captures once the edges are found", "Encuadra el documento y no muevas el teléfono; se captura al encontrar los bordes") }; return yenile != nil ? tx("Aynı sayfayı sabit tutun", "Hold the same page still", "Mantén quieta la misma página") : sayi == 0 ? tx("Sayfayı hizalayıp sabit tutun, kendisi çeker", "Line up the page and hold still; it captures itself", "Encuadra la página y no muevas el teléfono; se captura sola") : tx("Sayfayı çevirin", "Turn the page", "Pasa la página")
        case .cekiyor: return tx("Çekiliyor, kıpırdatmayın", "Capturing, hold still", "Capturando, no te muevas")
        case .okuyor: return tx("Okunuyor", "Reading", "Leyendo")
        case .sonuc:
            if let h = hata { return h }
            if let u = sayfalar.compactMap({ $0.uyari }).first { return u }
            if tekrar { return tx("Bu sayfa daha önce taranmış görünüyor; kitaba eklenmeyecek.", "This page seems to be scanned already; it will be left out of the book.", "Parece que esta página ya está escaneada; no se incluirá en el libro.") }
            let n = sayfalar.reduce(0) { $0 + $1.kelime }, d = sayfalar.reduce(0) { $0 + $1.dusuk }
            if n == 0 { return tx("Bu sayfada yazı bulunamadı.", "No text found on this page.", "No se encontró texto en esta página.") }
            return (sayfalar.count > 1 ? tx("Çift sayfa: ", "Two pages: ", "Dos páginas: ") : "") + tx("\(n) kelime okundu", "\(n) words read", "\(n) palabras leídas") + (d > 0 ? tx(", \(d) tanesi şüpheli", ", \(d) uncertain", ", \(d) dudosas") : "") + (atlanan.map { "\n" + boslukYazisi($0) } ?? "")
        }
    }
    var body: some View {
        VStack(spacing: 0) {
            HStack { Button(tx("Bitir", "Finish", "Terminar")) { kapat() }; Spacer(); if sayi > 0 { Text(tx("\(sayi) sayfa", "\(sayi) page\(sayi == 1 ? "" : "s")", "\(sayi) página\(sayi == 1 ? "" : "s")")).font(.subheadline.monospacedDigit()) }; Spacer()
                Button { isik.toggle(); kamera.isik(isik) } label: { Image(systemName: isik ? "bolt.fill" : "bolt.slash") }.disabled(!kamera.isikVar).accessibilityLabel(isik ? tx("Işığı kapat", "Turn light off", "Apagar la luz") : tx("Işığı aç", "Turn light on", "Encender la luz")) }.padding(.horizontal, 18).frame(height: 48)
            ZStack {
                Onizleme(oturum: kamera.oturum)
                if let k = kamera.kose, resimler.isEmpty { KoseCizgisi(kose: k).aspectRatio(kamera.oran, contentMode: .fit).allowsHitTesting(false) }
                if !resimler.isEmpty { Color.black; HStack(spacing: 4) { ForEach(resimler.indices, id: \.self) { i in Image(uiImage: resimler[i]).resizable().aspectRatio(contentMode: .fit).overlay { KutuKatmani(kutular: kutular[i] ?? [], bitti: asama == .sonuc) } } } }
            }.clipped()
            VStack(spacing: 12) {
                if asama == .okuyor { ProgressView(value: ilerleme) }
                Text(durum).font(.subheadline).multilineTextAlignment(.center).foregroundColor(asama == .sonuc ? (sorunlu ? .orange : .green) : .white).frame(minHeight: 40)
                if asama == .sonuc {
                    if tekrar { Button { kimlikler.forEach { k in depo.degistir(kitap, k) { $0.tekrar = nil; $0.tekrarDegil = true } }; devam() } label: { Text(tx("Tekrar değil, ekle", "Not a duplicate, add", "No es un duplicado, añadir")).frame(maxWidth: .infinity, minHeight: 30) }.buttonStyle(.bordered) }
                    HStack(spacing: 12) {
                        Button { yenile = kimlikler.first; sayi -= kimlikler.count; siradaki(ayni: true) } label: { Text(tx("Tekrar tara", "Scan again", "Escanear de nuevo")).frame(maxWidth: .infinity, minHeight: 36) }.buttonStyle(.bordered)
                        Button { if belge { kapat() } else { devam() } } label: { Text(belge ? tx("Bitti", "Done", "Listo") : tx("Devam et", "Continue", "Continuar")).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                    }
                } else if kamera.sorun != nil { Button { if AVCaptureDevice.authorizationStatus(for: .video) == .denied, let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } else { kapat() } } label: { Text(AVCaptureDevice.authorizationStatus(for: .video) == .denied ? tx("Ayarları aç", "Open Settings", "Abrir Ajustes") : tx("Kapat", "Close", "Cerrar")).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(Renk.vurguUstu) }.buttonStyle(.borderedProminent)
                } else { Button { cek() } label: { Text(tx("Şimdi çek", "Capture now", "Capturar ahora")).frame(maxWidth: .infinity, minHeight: 36).foregroundColor(asama == .bekliyor ? Renk.vurguUstu : .white.opacity(0.6)) }.buttonStyle(.borderedProminent).disabled(asama != .bekliyor || kamera.sorun != nil) }
            }.padding(16).sutun(560)
        }.background(Color.black.ignoresSafeArea()).foregroundColor(.white).environment(\.colorScheme, .dark).tint(Renk.vurgu)
        .onAppear { kamera.belge = belge; Motor.ortak.durdur(); UIApplication.shared.isIdleTimerDisabled = true; kamera.hazir = { if asama == .bekliyor { cek() } }; kamera.ac(); kamera.bekle(ayni: true); if Ornek.sahteFoto != nil { DispatchQueue.main.asyncAfter(deadline: .now() + 1) { cek() } } }
        .onDisappear { kamera.isik(false); kamera.kapat(); UIApplication.shared.isIdleTimerDisabled = false }
        .onChange(of: evre) { if $0 == .active { kamera.ac() } }
    }
    private func devam() { siradaki(ayni: false) }
    private func siradaki(ayni: Bool) { resimler = []; kutular = [:]; hata = nil; kimlikler = []; asama = .bekliyor
        // elle basılan düğme telefonu oynatır; önce dursun
        DispatchQueue.main.asyncAfter(deadline: .now() + (ayni ? 0.9 : 0)) { if asama == .bekliyor { kamera.bekle(ayni: ayni) } } }
    private func cek() {
        guard asama == .bekliyor else { return }; asama = .cekiyor
        kamera.cek { d in
            guard let d = d, let s = depo.sayfaEkle(kitap, d, yerine: yenile) else { hata = tx("Fotoğraf kaydedilemedi. Depolama dolu olabilir.", "Could not save the photo. Storage may be full.", "No se pudo guardar la foto. Puede que no quede espacio."); kimlikler = []; asama = .sonuc; return }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred(); yenile = nil; asama = .okuyor; ilerleme = 0; kimlikler = [s]
            Motor.ortak.oku(kitap, s, hazir: { resimler = $0 }, ilerleme: { ilerleme = $0 }, kelime: { kutular[$0] = $1 }) { r in
                switch r { case .success(let k): kimlikler = k; sayi += k.count; case .failure(let e): sayi += 1; hata = tx("Okunamadı: \(e.localizedDescription). Fotoğraf saklandı.", "Could not be read: \(e.localizedDescription). The photo was kept.", "No se pudo leer: \(e.localizedDescription). La foto se conservó.") }
                asama = .sonuc; UINotificationFeedbackGenerator().notificationOccurred(sorunlu ? .warning : .success)
            }
        }
    }
}
