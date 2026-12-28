#!/bin/bash
# Derlenmiş parçalarla iPhone projesini zip yapıp yayınlar (.github/workflows/ios-paket.yml).
set -e
P=Papyrio-Scan-iPhone; rm -rf $P $P.zip; mkdir -p $P/app/src/main $P/ios/parcalar; cp THIRD_PARTY_LICENSES.md $P/; cp -R app/src/main/cpp $P/app/src/main/
cp -R ios/KitapOCR.xcodeproj ios/Uygulama ios/Testler ios/project.yml $P/ios/; cp -R ios/parcalar/lib ios/parcalar/Modeller ios/parcalar/onnxruntime.xcframework $P/ios/parcalar/
zip -qry $P.zip $P; ls -la $P.zip; shasum -a 256 $P.zip
gh release delete iphone-paket --yes --cleanup-tag 2>/dev/null || true
gh release create iphone-paket $P.zip --prerelease --title "iPhone projesi (Xcode ile açılır)" --notes "Derlenmiş parçalarıyla Xcode projesi. Sürüm: $GITHUB_SHA"
