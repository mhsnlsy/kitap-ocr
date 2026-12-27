// Tesseract için düz C arayüzü (iPhone).
#include "tess_c.h"
#include "tess_runner.h"
#include <cstring>
extern "C" {
void* kt_create(const char* data, const char* lang) { return tess_create(data, lang); }
void kt_destroy(void* h) { auto* a = static_cast<tesseract::TessBaseAPI*>(h); if (a) { a->End(); delete a; } }
char* kt_recognize(void* h, const unsigned char* rgb, int w, int hgt) {
  return strdup(tess_run(static_cast<tesseract::TessBaseAPI*>(h), rgb, w, hgt, 3, 3, 0).c_str());
}
}
