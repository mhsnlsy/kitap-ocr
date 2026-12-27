import UIKit
import ImageIO
import KitapCore

enum Goruntu {
    static func boyut(_ d: Data) -> CGSize? {
        guard let s = CGImageSourceCreateWithData(d as CFData, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any],
              let w = p[kCGImagePropertyPixelWidth] as? Int, let h = p[kCGImagePropertyPixelHeight] as? Int else { return nil }
        return CGSize(width: w, height: h)
    }
    /// EXIF yönü uygulanmış, uzun kenarı en çok `kenar` olan görüntü.
    static func oku(_ u: URL, kenar: Int) -> CGImage? {
        guard let s = CGImageSourceCreateWithURL(u as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(s, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: kenar, kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
    }
    static func ham(_ g: CGImage, _ e: IosEngine) -> RasterImage? {
        let w = g.width, h = g.height
        guard let d = NSMutableData(length: w * h * 4), let c = CGContext(data: d.mutableBytes, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        c.setFillColor(UIColor.white.cgColor); c.fill(CGRect(x: 0, y: 0, width: w, height: h)); c.draw(g, in: CGRect(x: 0, y: 0, width: w, height: h))
        return e.raster(data: d as Data, w: Int32(w), h: Int32(h))
    }
    static func resim(_ r: RasterImage) -> UIImage? {
        let w = Int(r.width), h = Int(r.height); let d = IosCore.shared.rgba(img: r)
        guard let p = CGDataProvider(data: d as CFData), let g = CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: w * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue), provider: p, decode: nil, shouldInterpolate: true, intent: .defaultIntent) else { return nil }
        return UIImage(cgImage: g)
    }
}

/// Listedeki küçük resimler için bellek önbelleği.
final class KucukResim: ObservableObject {
    @Published var resim: UIImage?
    private static let bellek: NSCache<NSString, UIImage> = { let c = NSCache<NSString, UIImage>(); c.countLimit = 80; return c }()
    func yukle(_ u: URL, _ kenar: Int) {
        let a = "\(u.path)#\(kenar)" as NSString
        if let r = Self.bellek.object(forKey: a) { resim = r; return }
        resim = nil
        DispatchQueue.global(qos: .userInitiated).async { guard let g = Goruntu.oku(u, kenar: kenar) else { return }; let r = UIImage(cgImage: g); Self.bellek.setObject(r, forKey: a); DispatchQueue.main.async { self.resim = r } }
    }
}
