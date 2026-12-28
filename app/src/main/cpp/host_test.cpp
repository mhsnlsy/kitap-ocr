// Ana makine doğrulaması: aynı kaynak listesiyle derlenen Tesseract'ı PGM gri görüntüde çalıştırır.
#include "tess_runner.h"
#include <cstdlib>
#include <fstream>
#include <vector>
#include <iostream>
#include <chrono>

int main(int argc, char** argv) {
  if (argc < 3) { std::cerr << "kullanım: host_test <tessdata> <gri.pgm>\n"; return 2; }
  std::ifstream f(argv[2], std::ios::binary);
  std::string magic; int w, h, maxv; f >> magic >> w >> h >> maxv; f.get();
  int ch = (magic == "P6") ? 3 : 1;
  std::vector<unsigned char> px(w * h * ch); f.read(reinterpret_cast<char*>(px.data()), px.size());
  auto* api = tess_create(argv[1], getenv("TESS_LANG") ? getenv("TESS_LANG") : "tur");
  if (!api) { std::cerr << "Init başarısız\n"; return 1; }
  auto t0 = std::chrono::steady_clock::now();
  int dpi = argc > 3 ? atoi(argv[3]) : 300; int psm = argc > 4 ? atoi(argv[4]) : 3; std::string out = tess_run(api, px.data(), w, h, ch, psm, dpi);
  auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
  std::cout << out; std::cerr << "süre_ms=" << ms << "\n";
  api->End(); delete api; return 0;
}
