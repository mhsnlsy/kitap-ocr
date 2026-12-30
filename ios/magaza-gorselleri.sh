#!/bin/bash
# App Store ekran görüntüleri: 6,9 inç iPhone ve 13 inç iPad simülatöründe, iki dilde. Kullanım: magaza-gorselleri.sh UYGULAMA.app ÇIKTI
APP=$1; C=$2; B=app.papyrio.scan; O=$(cd "$(dirname "$0")" && pwd)/Testler/ornek; mkdir -p "$C"
RT=$(xcrun simctl list runtimes -j | python3 -c "import json,sys;print([r['identifier'] for r in json.load(sys.stdin)['runtimes'] if r['isAvailable'] and r['platform']=='iOS'][-1])")
for t in ${CIHAZLAR:-telefon:iPhone-17-Pro-Max telefon:iPhone-16-Pro-Max tablet:iPad-Pro-13-inch}; do
  ad=${t%%:*}; [ -e "$C/$ad.tamam" ] && continue
  T=$(xcrun simctl list devicetypes | grep -oE "com.apple.CoreSimulator.SimDeviceType.${t#*:}[A-Za-z0-9-]*" | tail -1); [ -z "$T" ] && continue
  D=$(xcrun simctl create "magaza-$ad" "$T" "$RT") || continue
  echo "$ad $T"; xcrun simctl bootstatus "$D" -b >/dev/null; sleep 15; touch "$C/$ad.tamam"
  xcrun simctl status_bar "$D" override --time 9:41 --batteryState discharging --batteryLevel 100 --wifiBars 3 --cellularMode active --cellularBars 4 --operatorName ""
  for dil in tr en; do
    if [ $dil = tr ]; then L="-AppleLanguages (tr) -AppleLocale tr_TR"; S="sayfa01 sayfa02 kivrik1"; F=sayfa01; else L="-AppleLanguages (en) -AppleLocale en_GB"; S="en1 en2"; F=en1; fi
    K=$(mktemp -d); for s in $S; do cp "$O/$s.jpg" "$K/"; done; Y=$(mktemp -d); cp "$O/${S##* }.jpg" "$Y/"
    cek() { xcrun simctl io "$D" screenshot --type=png "$C/$ad-$dil-$1.png" >/dev/null; xcrun simctl terminate "$D" $B; }
    export SIMCTL_CHILD_ORNEK_FOTO="$O/$F.jpg"
    export SIMCTL_CHILD_ORNEK_KLASOR=$Y; xcrun simctl uninstall "$D" $B 2>/dev/null; xcrun simctl install "$D" "$APP"
    xcrun simctl launch "$D" $B -ornek -ekran tara $L; sleep 45; cek 1
    export SIMCTL_CHILD_ORNEK_KLASOR=$K; xcrun simctl uninstall "$D" $B; xcrun simctl install "$D" "$APP"
    xcrun simctl launch "$D" $B -ornek -ekran kitap $L; sleep 75; cek 3
    xcrun simctl launch "$D" $B -ekran sayfa $L; sleep 7; cek 2
    xcrun simctl launch "$D" $B -ekran ayar $L; sleep 5; cek 4
    # yan tutulan iPad: kamera yönü (3 sağ, 4 sol) ve ekranlar
    if [ $ad = tablet ] && [ $dil = tr ]; then
      for y in 1 2; do for e in tara kitap sayfa; do
        xcrun simctl launch "$D" $B -ornek -ekran $e -yan $y $L; sleep 40
        [ $e = tara ] && echo "KAMERA-YON yan=$y: $(cat "$(xcrun simctl get_app_container "$D" $B data)/tmp/yon.txt" 2>&1)"; cek "yan$y-$e"
      done; done
    fi
  done
  xcrun simctl delete "$D"
done
rm -f "$C"/*.tamam
