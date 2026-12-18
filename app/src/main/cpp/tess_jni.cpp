// Kitap OCR — Tesseract 5 (LSTM) JNI köprüsü. Girdi: 8 bit gri görüntü. Çıktı: sekmeyle ayrılmış kelime satırları.
#include <jni.h>
#include "tess_runner.h"

static std::string jstr(JNIEnv* env, jstring s) {
  const char* c = env->GetStringUTFChars(s, nullptr);
  std::string r(c ? c : "");
  if (c) env->ReleaseStringUTFChars(s, c);
  return r;
}

extern "C" {

JNIEXPORT jlong JNICALL Java_tr_kitapocr_ocr_TessNative_create(JNIEnv* env, jclass, jstring dataPath, jstring lang) {
  return reinterpret_cast<jlong>(tess_create(jstr(env, dataPath), jstr(env, lang)));
}

JNIEXPORT void JNICALL Java_tr_kitapocr_ocr_TessNative_destroy(JNIEnv*, jclass, jlong h) {
  auto* api = reinterpret_cast<tesseract::TessBaseAPI*>(h);
  if (api) { api->End(); delete api; }
}

JNIEXPORT jstring JNICALL Java_tr_kitapocr_ocr_TessNative_recognize(JNIEnv* env, jclass, jlong h, jbyteArray pixels, jint w, jint hgt, jint channels, jint psm, jint dpi) {
  auto* api = reinterpret_cast<tesseract::TessBaseAPI*>(h);
  if (!api || env->GetArrayLength(pixels) < w * hgt * channels) return env->NewStringUTF("");
  jbyte* px = env->GetByteArrayElements(pixels, nullptr);
  std::string out = tess_run(api, reinterpret_cast<const unsigned char*>(px), w, hgt, channels, psm, dpi);
  env->ReleaseByteArrayElements(pixels, px, JNI_ABORT);
  return env->NewStringUTF(out.c_str());
}

}
