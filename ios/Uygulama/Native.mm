#import "Native.h"
#include "tess_c.h"
#include <onnxruntime/onnxruntime_cxx_api.h>
#include <memory>
#include <array>

@implementation OrtNet {
  std::unique_ptr<Ort::Env> _env; std::unique_ptr<Ort::Session> _s[2]; std::string _in[2], _out[2]; std::vector<Ort::Value> _last;
}
- (nullable instancetype)initWithDet:(NSString *)det rec:(NSString *)rec threads:(int)threads {
  if (!(self = [super init])) return nil;
  try {
    _env = std::make_unique<Ort::Env>(ORT_LOGGING_LEVEL_ERROR, "kitapocr");
    Ort::SessionOptions o; o.SetIntraOpNumThreads(threads); o.SetInterOpNumThreads(1); o.SetGraphOptimizationLevel(ORT_ENABLE_ALL); o.DisableMemPattern(); o.DisableCpuMemArena();
    Ort::AllocatorWithDefaultOptions a; NSString *p[2] = {det, rec};
    for (int i = 0; i < 2; i++) { _s[i] = std::make_unique<Ort::Session>(*_env, p[i].UTF8String, o); _in[i] = _s[i]->GetInputNameAllocated(0, a).get(); _out[i] = _s[i]->GetOutputNameAllocated(0, a).get(); }
    auto m = _s[1]->GetModelMetadata(); auto c = m.LookupCustomMetadataMapAllocated("character", a); if (!c) return nil;
    _characters = [NSString stringWithUTF8String:c.get()] ?: @"";
    _classes = (int)_s[1]->GetOutputTypeInfo(0).GetTensorTypeAndShapeInfo().GetShape().back();
  } catch (const std::exception &e) { NSLog(@"ORT: %s", e.what()); return nil; }
  return self;
}
- (int64_t)runKind:(int)k input:(int64_t)input w:(int)w h:(int)h {
  try {
    std::array<int64_t, 4> sh{1, 3, h, w}; auto mem = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    auto t = Ort::Value::CreateTensor<float>(mem, reinterpret_cast<float *>(input), (size_t)3 * w * h, sh.data(), 4);
    const char *in[] = {_in[k].c_str()}, *out[] = {_out[k].c_str()}; _last.clear();
    _last = _s[k]->Run(Ort::RunOptions{nullptr}, in, &t, 1, out, 1);
    _lastCount = (int)_last[0].GetTensorTypeAndShapeInfo().GetElementCount();
    return reinterpret_cast<int64_t>(_last[0].GetTensorData<float>());
  } catch (const std::exception &e) { _lastError = @(e.what()); NSLog(@"ORT: %s", e.what()); return 0; }
}
@end

@implementation Tess { void *_h; }
- (nullable instancetype)initWithData:(NSString *)path lang:(NSString *)lang { if (!(self = [super init])) return nil; _h = kt_create(path.UTF8String, lang.UTF8String); return _h ? self : nil; }
- (nullable NSString *)recognize:(int64_t)rgb w:(int)w h:(int)h {
  char *r = kt_recognize(_h, reinterpret_cast<const unsigned char *>(rgb), w, h); if (!r) return nil;
  NSString *s = [NSString stringWithUTF8String:r]; free(r); return s;
}
- (void)dealloc { kt_destroy(_h); }
@end
