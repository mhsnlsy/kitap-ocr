# Test raporu — Kitap OCR çekirdeği

> **ÖNEMLİ:** Aşağıdaki değerler 12 sayfalık **sentetik** Türkçe test setinde (bilgisayarda üretilmiş sayfalar, bilinen doğru metinle) **x86 JVM / host** üzerinde ölçülmüştür. Gerçek bir kitap taraması değildir ve **Galaxy S21 FE üzerinde ölçüm yapılmamıştır** (bu ortamda cihaz/emülatör yok). Cihaz süreleri, RAM, ısınma ve gerçek kitap doğruluğu **ölçülmemiştir** ve bu tablolardan çıkarılmamalıdır.

Test seti: normal metin, küçük punto, iki sütun, tablo, harita (etiketli), dipnot, başlıklar, eğik sayfa (≈2°), karışık dil — `scripts/gen_pages.py` ile üretilir, referans metinler birlikte oluşur.

| Yöntem | Toplam CER | Toplam WER | Türkçe karakter hatası | Not |
|---|---|---|---|---|
| PaddleOCR PP-OCRv6 (Kotlin hattı, JVM, 2 iş parçacığı) | 0,0091 | 0,0592 | 54 / 720 | baskın hata ı→i (38) |
| Tesseract 5.5.0 tur_best (RGB, PSM 3) | 0,0091 | 0,0272 | 5 / 720 | harita sayfası CER 0,449 |
| Karma (Tesseract + Paddle) | **0,0071** | **0,0272** | **4 / 720** | harita sayfası CER 0,056 |

Süre (x86, 2 çekirdek, yalnızca bilgi): Paddle ≈ 2–3,4 sn/sayfa, Tesseract ≈ 0,2–3,5 sn/sayfa.

## Doğrulananlar
- EPUB 3 sabit düzen ve yalnızca metin EPUB: **EPUBCheck 5.4.0 → 0 hata, 0 uyarı**.
- Aranabilir PDF: `pdfinfo` 12 sayfa A4, künye doğru; `pdftotext -raw` Türkçe sözcükleri doğru çıkarır. Bilinen kusur: `pdftotext -layout` bazı sözcükler arasında boşluk bırakmaz.
- Eğiklik tahmini: uygulanan −2,5° / 1,2° / 3,0° için tahmin −2,50 / 1,25 / 3,05.
- Birim testleri (CER/WER, hizalama, okuma sırası, eğiklik, karma birleştirme) geçer.
- Tesseract kaynak derlemesi (kendi CMake dosya listemiz), sistem Tesseract 5.3.4 ile aynı çıktıyı verdi.
- Release APK derlendi, imzalı (v2), yalnızca `arm64-v8a`, **INTERNET izni yok**, APK ≈ 62 MB (modeller dahil).

## Ölçülmeyenler (açıkça)
- Gerçek cihazda hız, bellek, ısınma, kararlılık; arka planda devam etme davranışı.
- Gerçek kitap taramalarında (fotoğraf, eski baskı, lekeli kâğıt) doğruluk.
- EPUB'ın gerçek okuyucularda (Apple Books, Kobo, Calibre vb.) metin seçimi ve arama davranışı.
