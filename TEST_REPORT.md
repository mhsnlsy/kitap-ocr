# Test raporu — Kitap OCR çekirdeği

> **ÖNEMLİ:** Aşağıdaki değerler 12 sayfalık **sentetik** Türkçe test setinde (bilgisayarda üretilmiş sayfalar, bilinen doğru metinle) **x86 JVM / host** üzerinde ölçülmüştür. Gerçek bir kitap taraması değildir ve **Galaxy S21 FE üzerinde ölçüm yapılmamıştır** (bu ortamda cihaz/emülatör yok). Cihaz süreleri, RAM, ısınma ve gerçek kitap doğruluğu **ölçülmemiştir** ve bu tablolardan çıkarılmamalıdır.

Test seti: normal metin, küçük punto, iki sütun, tablo, harita (etiketli), dipnot, başlıklar, eğik sayfa (≈2°), karışık dil — `scripts/gen_pages.py` ile üretilir, referans metinler birlikte oluşur.

| Yöntem | Toplam CER | Toplam WER | Türkçe karakter hatası | Not |
|---|---|---|---|---|
| PaddleOCR PP-OCRv6 (Kotlin hattı, JVM, 2 iş parçacığı) | 0,0079 | 0,0583 | 54 / 720 | baskın hata ı→i |
| Tesseract 5.5.0 tur_best (RGB, PSM 3) | 0,0091 | 0,0272 | 5 / 720 | harita sayfası CER 0,449 |
| Karma (Tesseract + Paddle) | **0,0037** | **0,0214** | 6 / 720 | harita sayfası CER 0,056 |

Süre (x86, 2 çekirdek, yalnızca bilgi): Paddle ≈ 2–3,4 sn/sayfa, Tesseract ≈ 0,2–3,5 sn/sayfa.

## Doğrulananlar
- EPUB 3 sabit düzen ve yalnızca metin EPUB: **EPUBCheck 5.4.0 → 0 hata, 0 uyarı**.
- Aranabilir PDF: `pdfinfo` 12 sayfa A4, künye doğru; `pdftotext -raw` Türkçe sözcükleri doğru çıkarır. Sözcük aralıkları korunur.
- Eğiklik tahmini: uygulanan −2,5° / 1,2° / 3,0° için tahmin −2,50 / 1,25 / 3,05.
- Birim testleri (CER/WER, hizalama, okuma sırası, eğiklik, karma birleştirme) geçer.
- Tesseract kaynak derlemesi (kendi CMake dosya listemiz), sistem Tesseract 5.3.4 ile aynı çıktıyı verdi.
- Release APK derlendi, imzalı (v2), yalnızca `arm64-v8a`, APK ≈ 64 MB (modeller dahil).

## 1.4.0 ölçümleri (JVM)
- Doğru yazılmış referans metinde sözlük onarımının değiştirdiği sözcük: 0 / 1042 (1.3.5'te 58 / 1042 bozuluyordu).
- Hece bölmesi birleştirme: 62.076 denemede 7 hata (sözlük sözcükleri; bağımsız metin değildir).
- Sayfa yönü: 12 sayfa × 4 yön = 48/48.

- `scripts/gen_book.py` ile üretilen 10 sayfalık kitapta (iç kapak, künye, içindekiler, önsöz, bölümler) üç motor modunda bölümler doğru ayrıldı; EPUBCheck 0 hata.
- `RepositoryTest` (Android/Room, Robolectric; gerçek cihaz değil): GitHub Actions "Testler" işinde çalışır.

## 1.9.1: loş, bulanık ve titrek çekim (JVM, Tesseract 5.3.4)
Bağımsız Türkçe metinden (UD_Turkish-BOUN) üretilmiş **sentetik** sayfalar; koşul başına 4 sayfa, 1.070 sözcük. Yanlış sözcük oranı:

| Çekim | 1.9.0 | 1.9.1 |
|---|---|---|
| Net | %0,2 | %0,2 |
| Loş | %2,1 | %0,4 |
| Hafif bulanık | %3,9 | %1,0 |
| Çok bulanık | %32,3 | %11,2 |
| Titrek | %50,8 | %43,9 (4 sayfanın 4'ünde yeniden çekme uyarısı) |

- 12 sayfalık eski sette (tablo, harita, dipnot…) sayfa sayfa sonuç değişmedi.
- Düşük güven işareti gerçek hataların %50–81'ini gösterir (net sayfadaki 2 hatayı göstermez); 1.9.0 sayfalarında bu oran %0–2 idi. Net sayfada sözcüklerin %0,2'si işaretlenir.
- Temizleme her sayfada açık olsaydı tablo sayfasında hata %2,9'dan %26,5'e çıkıyordu; bu yüzden yalnızca iki motor anlaşamayınca denenir.

## 1.10.0: atlanan sayfa (16 sentetik sayfa, koşul başına 9 ayrı yaprak atlatıldı)
Net, loş ve hafif bulanık çekimde tarama bitince 27/27, atlar atlamaz 23/27 yakalandı; eksiksiz kitapta boş alarm yok. Titrek ve çok bulanık sayfada numaralar okunamadığından güvenilmez.

## 1.11.1: yazıya vuran parmak ışığı, kalkık köşe, ı/i ve v/y (JVM, Tesseract 5.3.4)
`scripts/gen_curl.py` ile üretilen 8 **sentetik** sayfa, 1.388 sözcük: yanlış sözcük 59 → 7. Kalan 7'si aynı sözcükte büyük/küçük harf (ışığı → Işığı).
- Neden: `FingerRemover`, objektife yakın parmağın kâğıda vuran ışığını parmak sanıp altındaki okunur yazıyı siliyordu. Artık tespit modelinin yazı gördüğü yer silinmez; gerçekten örtülen yazıda uyarı sürer (`parmakyazi`).
- Türkçe çözümleyicinin geçerli saydığı 212.699 biçimde sözcük onarımının bozduğu: 0 (korunacak biçimler aynı listeden çıkarıldı; bağımsız ölçüm değildir).
- Gerçek fotoğrafın aslı elde yoktu; ekran görüntüsünden kesilen parçada silinme ve düzelme gözle doğrulandı.

## Ölçülmeyenler (açıkça)
- Gerçek cihazda hız, bellek, ısınma, kararlılık; arka planda devam etme davranışı.
- Gerçek kitap taramalarında (fotoğraf, eski baskı, lekeli kâğıt) doğruluk.
- EPUB'ın gerçek okuyucularda (Apple Books, Kobo, Calibre vb.) metin seçimi ve arama davranışı.
