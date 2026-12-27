# Üçüncü taraf bileşenler ve lisanslar

| Bileşen | Sürüm | Lisans | Kaynak |
|---|---|---|---|
| Tesseract OCR | 5.5.0 (kaynaktan derlenir) | Apache-2.0 | https://github.com/tesseract-ocr/tesseract |
| Leptonica | 1.84.1 (kaynaktan derlenir) | BSD-2-Clause | http://www.leptonica.org |
| tessdata_best / tessdata_fast `tur` | — | Apache-2.0 | https://github.com/tesseract-ocr/tessdata_best |
| PaddleOCR PP-OCRv6 (ONNX, RapidOCR paketi) | rapidocr 3.10.1 | Apache-2.0 | https://github.com/PaddlePaddle/PaddleOCR , https://github.com/RapidAI/RapidOCR |
| ZXing core (ISBN barkod okuma) | 3.5.3 | Apache-2.0 | https://github.com/zxing/zxing |
| ONNX Runtime (Android) | 1.20.0 | MIT | https://github.com/microsoft/onnxruntime |
| AndroidX Compose, Room, WorkManager, Navigation, ExifInterface | bkz. `app/build.gradle.kts` | Apache-2.0 | https://developer.android.com/jetpack |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | 2.0.21 | Apache-2.0 | https://kotlinlang.org |
| Android NDK / libc++ (statik) | r27 | Apache-2.0 (LLVM exception) | https://developer.android.com/ndk |
| tr_words.txt.gz (Türkçe sözcük listesi; tessdata_best/tur.traineddata içinden çıkarıldı) | — | Apache-2.0 | https://github.com/tesseract-ocr/tessdata_best |

Apache-2.0 tam metni: https://www.apache.org/licenses/LICENSE-2.0 — MIT: https://opensource.org/license/mit — BSD-2-Clause: https://opensource.org/license/bsd-2-clause

Not: İstenen PP-OCRv5 yerine PP-OCRv6 kullanılmıştır (bkz. README, "Dürüst sınırlamalar").
