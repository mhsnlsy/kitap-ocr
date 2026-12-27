#pragma once
#ifdef __cplusplus
extern "C" {
#endif
__attribute__((visibility("default"))) void* kt_create(const char* data, const char* lang);
__attribute__((visibility("default"))) void kt_destroy(void* handle);
/// Dönen metni free() ile bırakın.
__attribute__((visibility("default"))) char* kt_recognize(void* handle, const unsigned char* rgb, int w, int h);
#ifdef __cplusplus
}
#endif
