// JNI'dan bağımsız Tesseract çalıştırıcı (hem Android JNI köprüsü hem de ana makine testi kullanır).
#pragma once
#include <string>
#include <memory>
#include <cstdio>
#include <tesseract/baseapi.h>
#include <tesseract/resultiterator.h>
#include <tesseract/publictypes.h>

inline tesseract::TessBaseAPI* tess_create(const std::string& dataPath, const std::string& lang) {
  auto* api = new tesseract::TessBaseAPI();
  if (api->Init(dataPath.c_str(), lang.c_str(), tesseract::OEM_LSTM_ONLY) != 0) { delete api; return nullptr; }
  api->SetVariable("preserve_interword_spaces", "1");
  return api;
}

// Satır biçimi: blok\tsatır\tx\ty\tw\th\tguven(0..100)\tmetin
inline std::string tess_run(tesseract::TessBaseAPI* api, const unsigned char* px, int w, int h, int channels, int psm, int dpi) {
  std::string out;
  api->SetPageSegMode(static_cast<tesseract::PageSegMode>(psm));
  api->SetImage(px, w, h, channels, w * channels);
  if (dpi > 0) api->SetSourceResolution(dpi);
  if (api->Recognize(nullptr) == 0) {
    std::unique_ptr<tesseract::ResultIterator> it(api->GetIterator());
    int block = -1, line = -1;
    if (it) {
      do {
        if (it->Empty(tesseract::RIL_WORD)) continue;
        if (it->IsAtBeginningOf(tesseract::RIL_PARA)) block++;
        if (it->IsAtBeginningOf(tesseract::RIL_TEXTLINE)) line++;
        if (block < 0) block = 0;
        if (line < 0) line = 0;
        int x1, y1, x2, y2;
        it->BoundingBox(tesseract::RIL_WORD, &x1, &y1, &x2, &y2);
        float conf = it->Confidence(tesseract::RIL_WORD);
        std::unique_ptr<char[]> txt(it->GetUTF8Text(tesseract::RIL_WORD));
        if (!txt) continue;
        std::string t(txt.get());
        while (!t.empty() && (t.back() == '\n' || t.back() == ' ' || t.back() == '\t')) t.pop_back();
        if (t.empty()) continue;
        for (auto& c : t) if (c == '\t' || c == '\n') c = ' ';
        char buf[160];
        snprintf(buf, sizeof(buf), "%d\t%d\t%d\t%d\t%d\t%d\t%.1f\t", block, line, x1, y1, x2 - x1, y2 - y1, conf);
        out += buf; out += t; out += "\n";
      } while (it->Next(tesseract::RIL_WORD));
    }
  }
  api->Clear();
  return out;
}
