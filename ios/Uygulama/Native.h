#import <Foundation/Foundation.h>
NS_ASSUME_NONNULL_BEGIN
/// ONNX Runtime (PP-OCRv6 tespit + tanıma).
@interface OrtNet : NSObject
- (nullable instancetype)initWithDet:(NSString *)det rec:(NSString *)rec threads:(int)threads;
@property(readonly) NSString *characters;
@property(readonly) int classes;
@property(readonly) int lastCount;
@property(readonly, nullable) NSString *lastError;
- (int64_t)runKind:(int)kind input:(int64_t)input w:(int)w h:(int)h;
@end
/// Tesseract 5 (LSTM, Türkçe).
@interface Tess : NSObject
- (nullable instancetype)initWithData:(NSString *)path;
- (nullable NSString *)recognize:(int64_t)rgb w:(int)w h:(int)h;
@end
NS_ASSUME_NONNULL_END
