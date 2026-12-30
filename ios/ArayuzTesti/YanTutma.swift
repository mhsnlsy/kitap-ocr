import XCTest

/// iPad'i döndürüp kameranın ekran yönünü izlediğini denetler. Simülatörde kamera yok; uygulama yönü YON_DOSYA'ya yazar.
final class YanTutma: XCTestCase {
    func testDondurme() throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad)
        continueAfterFailure = true
        let env = ProcessInfo.processInfo.environment, app = XCUIApplication(), dosya = NSTemporaryDirectory() + "yon.txt"
        for e in ["tara", "kitap", "sayfa"] {
            app.launchArguments = ["-ornek", "-ekran", e, "-AppleLanguages", "(tr)", "-AppleLocale", "tr_TR"]
            app.launchEnvironment = ["YON_DOSYA": dosya, "ORNEK_KLASOR": env["ORNEK_KLASOR"] ?? "", "ORNEK_FOTO": env["ORNEK_FOTO"] ?? ""]
            app.launch(); Thread.sleep(forTimeInterval: 25)
            // ekran yönü aygıt yönünün tersidir: aygıt sola yatınca arayüz sağa (3), sağa yatınca sola (4) döner
            for (y, ad, beklenen) in [(UIDeviceOrientation.landscapeLeft, "sol", "3"), (.landscapeRight, "sag", "4"), (.portraitUpsideDown, "ters", "2"), (.portrait, "dik", "1")] {
                XCUIDevice.shared.orientation = y; Thread.sleep(forTimeInterval: 3)
                if let k = env["CIKTI"] { try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(k)/tablet-yan-\(e)-\(ad).png")) }
                if e == "tara" { let v = try? String(contentsOfFile: dosya, encoding: .utf8); print("KAMERA-YON \(ad): \(v ?? "yok")"); XCTAssertEqual(v, beklenen, ad) }
            }
            app.terminate()
        }
    }
}
