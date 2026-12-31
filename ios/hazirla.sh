#!/bin/bash
# iPhone derlemesinin parçalarını hazırlar (Mac'te): modeller, ONNX Runtime, Tesseract ve ortak Kotlin çekirdeği.
# Kullanım: ios/hazirla.sh simulator|device
set -euo pipefail
KIND=${1:-simulator}; ROOT=$(cd "$(dirname "$0")/.." && pwd); D=$ROOT/ios/parcalar; mkdir -p "$D/indir" "$D/Modeller/tessdata"
get() { # url dosya sha256
  [ -f "$2" ] && [ "$(shasum -a 256 "$2" | cut -d' ' -f1)" = "$3" ] && return
  curl -fsSL --retry 4 "$1" -o "$2"; [ "$(shasum -a 256 "$2" | cut -d' ' -f1)" = "$3" ] || { echo "SHA-256 uyuşmuyor: $1"; exit 1; }
}
get https://files.pythonhosted.org/packages/95/6b/9867b4316ef83931a631470c9a79145a4f1206866085363b012b7bf58c75/rapidocr-3.10.1-py3-none-any.whl "$D/indir/rapidocr.whl" 2ee479ab844a802aaffb22b8dd3ae05b5a5f73094578cfdd533c16bf8431a31d
unzip -p "$D/indir/rapidocr.whl" rapidocr/models/PP-OCRv6_det_small.onnx > "$D/Modeller/paddle_det.onnx"
unzip -p "$D/indir/rapidocr.whl" rapidocr/models/PP-OCRv6_rec_small.onnx > "$D/Modeller/paddle_rec.onnx"
get https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/tur.traineddata "$D/Modeller/tessdata/tur.traineddata" e0c3338dc17503dc7d335a507c9ae01b2b46cfd07561171e1e1ac55d85e8e438
get https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/eng.traineddata "$D/Modeller/tessdata/eng.traineddata" 8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba
get https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/spa.traineddata "$D/Modeller/tessdata/spa.traineddata" e2c1ffdad8b30f26c45d4017a9183d3a7f9aa69e59918be4f88b126fac99ab2c
for l in tr en es; do gunzip -c "$ROOT/core/src/jvmMain/resources/${l}_words.txt.gz" > "$D/Modeller/${l}_words.txt"; done
N="$D/native"; if [ ! -d "$N/tesseract-5.5.0" ]; then mkdir -p "$N"
  get http://archive.ubuntu.com/ubuntu/pool/universe/t/tesseract/tesseract_5.5.0.orig.tar.gz "$D/indir/tess.tgz" f2fb34ca035b6d087a42875a35a7a5c4155fa9979c6132365b1e5a28ebc3fc11
  get http://archive.ubuntu.com/ubuntu/pool/universe/l/leptonlib/leptonlib_1.84.1.orig.tar.gz "$D/indir/lept.tgz" 2b3e1254b1cca381e77c819b59ca99774ff43530209b9aeb511e1d46588a64f6
  tar xzf "$D/indir/tess.tgz" -C "$N"; tar xzf "$D/indir/lept.tgz" -C "$N"; fi
# Microsoft'un resmî NuGet paketindeki iOS kütüphanesi
if [ ! -d "$D/onnxruntime.xcframework" ]; then
  curl -fsSL --retry 4 https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/1.20.0/microsoft.ml.onnxruntime.1.20.0.nupkg -o "$D/indir/ort.nupkg"; shasum -a 256 "$D/indir/ort.nupkg"
  unzip -qo "$D/indir/ort.nupkg" 'runtimes/ios/*' 'build/native/include/*' -d "$D/ort"; unzip -qo "$D/ort/runtimes/ios/native/onnxruntime.xcframework.zip" -d "$D"
  find "$D/onnxruntime.xcframework" | head -40; rm "$D/indir/ort.nupkg"
fi
if [ "$KIND" = device ]; then SDK=iphoneos; T=IosArm64; F=iosArm64; elif [ "${SIM_ARCH:-$(uname -m)}" = x86_64 ]; then SDK=iphonesimulator; T=IosX64; F=iosX64; else SDK=iphonesimulator; T=IosSimulatorArm64; F=iosSimulatorArm64; fi
A=arm64; [ "$F" = iosX64 ] && A=x86_64
cmake -S "$ROOT/app/src/main/cpp" -B "$D/tess-$SDK" -G Ninja -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=$SDK -DCMAKE_OSX_ARCHITECTURES=$A -DCMAKE_OSX_DEPLOYMENT_TARGET=15.0 -DCMAKE_BUILD_TYPE=Release -DNATIVE_SRC="$N" > /dev/null
cmake --build "$D/tess-$SDK"
mkdir -p "$D/lib/$SDK"; cp "$D/tess-$SDK/libkitapocr_tess.a" "$D/lib/$SDK/"
cd "$ROOT"; chmod +x gradlew; KITAPOCR_IOS=1 ./gradlew :core:linkReleaseFramework$T
rm -rf "$D/lib/$SDK/KitapCore.framework"; cp -R "core/build/bin/$F/releaseFramework/KitapCore.framework" "$D/lib/$SDK/"
