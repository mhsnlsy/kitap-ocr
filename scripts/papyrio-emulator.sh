#!/bin/bash
# .github/workflows/papyrio.yml içinden çalışır.
adb shell settings put secure immersive_mode_confirmations confirmed; adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
P=tr.kitapocr.app; adb shell pm grant $P android.permission.POST_NOTIFICATIONS; S=0
calis() { [ -n "$DENEMELER" ] && [[ " $DENEMELER " != *" $1 "* ]] && return; timeout 900 adb shell am instrument -w -e class "tr.kitapocr.PapyrioTest#$1" $P.test/androidx.test.runner.AndroidJUnitRunner | tee s.txt; grep -q "^OK (" s.txt || S=1; adb logcat -d -s System.out:I | grep SONUC; adb logcat -c; }
calis t1_realPhotosAreReadInEnglish
[ -n "$DENEMELER" ] || adb install -r ../okur/app/build/outputs/apk/debug/app-debug.apk; [ -n "$DENEMELER" ] || adb shell pm grant app.papyrio.reader android.permission.POST_NOTIFICATIONS
calis t2_opensInPapyrio
calis t3_singlePage
calis t5_missingPages
calis t6_editBook
calis t7_pdfTools
calis t8_editEpub
calis t9_facingPage
calis u1_selectPages
adb shell pm grant $P android.permission.CAMERA
calis t4_documentCamera
mkdir -p ekran; adb pull /sdcard/Android/data/$P/files/. ekran/; ls ekran; exit $S
