# Papyrio Scan

Papyrio ailesinin kitap tarayıcısı (eski adı: Kitap OCR): kâğıt kitabı dipnotları bağlı EPUB'a çevirir, Papyrio eReader ile okunur.

Android için tamamen çevrimdışı kitap sayısallaştırma uygulaması (Kotlin, Jetpack Compose, Material 3, Türkçe arayüz, AMOLED koyu ve açık tema). Hedef cihaz: Samsung Galaxy S21 FE (arm64).

- OCR tamamen cihazda çalışır. İnternet izni **yalnızca ISBN ile kitap bilgisi** getirmek içindir; yalnızca ISBN gönderilir.
- Orijinal sayfa görüntüleri asla değiştirilmez; OCR metni ayrı veri katmanıdır. Ön işleme yalnızca türev kopya üretir.
- İki motor + karşılaştırma: **PaddleOCR (PP-OCRv6 ONNX)**, **Tesseract 5.5** (tur, best/fast) ve ikisini birleştiren **Karma** mod.
- İçe aktarma: JPG/PNG/WEBP/PDF (Fotoğraf Seçici ve SAF; geniş dosya izni yok). PDF sayfaları görüntüye çevrilir.
- Room + WorkManager: OCR durumu kalıcıdır; uygulama kapansa da kaldığı yerden sürer.
- Sayfa yönetimi: küçük resimler, taşı, döndür, sil, ekle, yeniden OCR. İnceleme ekranı: yakınlaştır/kaydır, kelime kutuları, düşük güven vurgusu, düzenlenebilir metin (düzeltmeler yeniden OCR'da korunur).
- Canlı tarama (CameraX): sayfa sabitlenince çekilir ve okunur; sonuç kullanıcı "Devam et" ya da "Tekrar tara" diyene kadar ekranda kalır. Fotoğraflar galeriye düşmez. Süreli çekim, ISBN barkodu ve kapak çekimi de vardır.
- Satır/sayfa sonu tireleri sözlükle birleştirilir ("sosyo-ekonomik" gibi gerçek tireler korunur); sayfa numaraları ve yinelenen üst başlıklar akan metne alınmaz; tekrar taranan sayfa işaretlenir, "Tekrar değil, dahil et" kararı kalıcıdır.
- Dipnotlar sayfa altından tanınır, sonraki sayfaya taşanlar birleştirilir ve EPUB'ın sonundaki "Dipnotlar" bölümüne taşınır; metindeki numara nota, nottaki numara metne bağlıdır.
- Çıktılar: salt metin EPUB 3 (kesintisiz akış), sayfa düzeninde fotoğrafsız PDF, TXT, HTML, JSON; arşiv için fotoğraflı PDF/EPUB ve görüntü ZIP.

## Yapı
- `core/` — saf Kotlin (JVM'de test edilebilir): Paddle hattı, okuma sırası, Tesseract TSV ayrıştırma, karma birleştirme, ön işleme, CER/WER, EPUB/PDF/TXT/HTML/JSON yazıcıları.
- `core/.../BookCompiler.kt` — tek OCR'dan kitap: iç kapak, künye, içindekiler (bağlantılı), önsöz, bölümler, dipnotlar. "EPUB + PDF" aynı sonuçtan üretilir.
- `app/` — Android uygulaması: Room, WorkManager, Compose arayüzü, JNI (`app/src/main/cpp`).
- `scripts/` — sentetik test seti üretimi ve değerlendirme.
- `samples/` — örnek metin EPUB, TXT ve HTML (tam sabit düzen EPUB ve aranabilir PDF örnekleri teslimatla ayrıca verilir; boyut nedeniyle depoda yok).
- `TEST_REPORT.md`, `THIRD_PARTY_LICENSES.md`.

## Derleme
Gereksinimler: JDK 17+, Android SDK 35, NDK 27.2.12479018, CMake 3.22.1, internet (yalnızca derleme sırasında).

```
export ANDROID_HOME=/yol/android-sdk
./gradlew :app:assembleDebug        # hata ayıklama APK'sı
# imzalı sürüm için ortam değişkenleri:
export KITAPOCR_KEYSTORE=... KITAPOCR_KEYSTORE_PASSWORD=... KITAPOCR_KEY_ALIAS=... KITAPOCR_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

Derleme sırasında `fetchModels` ve `fetchNativeSources` görevleri modelleri ve Tesseract/Leptonica kaynaklarını indirir ve **SHA-256 ile doğrular**; depoda büyük ikili dosya yoktur. Anahtar deposu (`*.jks`) asla depoya konmaz.

Android testleri (Room/SQLite, Robolectric): `./gradlew :app:testDebugUnitTest`

Çekirdek testleri: `KITAPOCR_MODELS=<modeller> KITAPOCR_PAGES=<sayfalar> KITAPOCR_OUT=<çıktı> ./gradlew :core:jvmTest`

## Dürüst sınırlamalar
- **PP-OCRv5 yerine PP-OCRv6** kullanıldı (RapidOCR 3.10.1 paketindeki çok dilli, Türkçe dahil ONNX modeller); PP-OCRv5 modelleri bu ortamdan indirilemedi.
- Paddle hattında perspektif düzeltme ve metin bölgesi tespiti yok; kutular PCA ile döndürülmüş dikdörtgenlerdir (OpenCV minAreaRect değil).
- Tesseract4Android (JitPack) erişilemediği için Tesseract/Leptonica kaynaktan, kendi CMake dosyamızla derlenir; arm64 çalışma zamanı **gerçek cihazda test edilmedi**.
- Sözlük (`tr_words.txt.gz`, Tesseract tur verisinden) gürültülüdür: iki motorun da aynı yanlışı yaptığı ve yanlışın sözlükte bulunduğu durum düzeltilemez.
- Doğruluk ölçümleri yalnızca **sentetik** sette yapıldı (bkz. `TEST_REPORT.md`). Gerçek kitap, cihaz hızı, RAM ve ısınma ölçülmedi.
- PDF içe aktarma sayfaları görüntüye çevirir; PDF içindeki mevcut metin çıkarılmaz.
- EPUB'lar EPUBCheck'ten geçer; gerçek okuyucularda metin seçimi/arama davranışı denenmedi.
- Aranabilir PDF'de `pdftotext -layout` bazı sözcükler arasında boşluk bırakabilir.

## 1.14.0: yandaki sayfa

Tek sayfa çekilirken kenardan görünen komşu sayfanın satır uçları okunmaz (`PagePrep.findNeighbours`). Kırıntılar fotoğrafın kenarında kesiliyorsa, asıl metinden boş bir şeritle ayrılıyorsa ve satırları belirgin kısaysa o taraf düzleştirmeden önce atılır; kenar notu, madde numarası, tablo ve çift sayfa korunur. Ayarlar'dan kapatılabilir; "Düzleştirmeyi kapat" tek sayfada da kapatır. Deneme: `scripts/gen_spread.py` + `scripts/gen_neighbour.py`, sonra `KITAPOCR_YAN` ile `PagePrepTest.neighbours`.

## 1.6.0: kıvrık sayfa, çift sayfa, parmak

- `core/PagePrep.kt`: metin tespit haritasından satır izleme (`LineTracer`), silindirik sayfa modeliyle düzleştirme (`Dewarp`), çift sayfa ayırma (`PagePrep.findSplit`), kenardan giren parmağı kapatma (`FingerRemover`). Hepsi türev kopyada çalışır; özgün fotoğraf değişmez.
- Parmağın altında kalan yazı geri getirilemez; uygulama bunu sayfada uyarı olarak gösterir.
- Sentetik ölçüm: `python3 scripts/gen_spread.py KLASÖR`, sonra `KITAPOCR_SPREAD=KLASÖR KITAPOCR_MODELS=... ./gradlew :core:jvmTest --tests '*PagePrepTest*'`.

## Atlanan sayfa uyarısı (1.10.0)

`core/PageSequence.kt` basılı sayfa numaralarını saklar; numaralar atlıyorsa kitap ekranında ve canlı taramada uyarır ("44–45. sayfalar eksik görünüyor"). Tek başına yanlış okunmuş numara uyarı doğurmaz. "Eksik değil" kalıcıdır. 1.10.0'dan önce okunmuş sayfalarda numara yoktur; yeniden okunmaları gerekir.

## iPhone sürümü

- `core/` Kotlin Multiplatform'dur: Android ve iPhone aynı metin/görüntü işleme kodunu kullanır. `ios/` SwiftUI uygulamasıdır (iOS 15+).
- Mac'te: `ios/hazirla.sh simulator|device`, ardından `cd ios && xcodegen generate`. Modeller, ONNX Runtime ve Tesseract betikle indirilir ve derlenir.
- GitHub Actions "iPhone" iş akışı simülatörde uçtan uca test eder, ekran görüntüsü alır ve aygıt derlemesini dener.

## Dipnot kuralı (1.6.1)

EPUB'da her dipnot gönderildiği bölümün dosyasında, `aside epub:type="footnote"` olarak ve iki yönlü bağlı durur. Kindle, Apple Books ve Papyrio notu ancak bu düzende okunan sayfada pencere olarak açar. Kitap sonunda ayrı not dosyası üretilmez; `FootnoteTest.assertPopups` bunu denetler.

Yıldızlı (`*`, `**`, `†`) notlar punto farkı aranmadan, aynı işaret üstteki metinde bir sözcüğe bitişikse bağlanır ve işaretini korur (1.13.1). Dipnot çizgisinin Tesseract'ta harfe dönüşmesini `HybridMerge.isPhantom`, yarım okunmuş sözcüğün doğrusunu örtmesini `HybridMerge.hides` önler. 1.13.1'den önce okunmuş sayfada çizgi harfleri kalmışsa sayfa yeniden okunmalıdır.
