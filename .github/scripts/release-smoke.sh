#!/usr/bin/env bash
# Essai de l'APK release x86_64 sur l'émulateur API 29 (signature debug de la CI, aucun secret).
# Installe l'APK, ouvre « Galerie » puis « ctl », et vérifie qu'aucun FATAL EXCEPTION de
# com.vals34.magic n'apparaît dans le logcat. Le logcat est joint en artefact par le workflow.
set -euo pipefail
APK="$(find app/build/outputs/apk/release -maxdepth 1 -name 'app-x86_64-release*.apk' | head -n 1)"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "APK release x86_64 introuvable" >&2
  find app/build/outputs -name '*.apk' || true
  exit 1
fi
echo "APK release testé : $APK"
adb wait-for-device
adb install -r "$APK"
adb logcat -c
adb shell am start -W -n com.vals34.magic/.ui.GalleryActivity
sleep 8
adb shell am start -W -n com.vals34.magic/.ui.MainActivity
sleep 8
if ! adb shell pidof com.vals34.magic >/dev/null; then
  echo "Le processus com.vals34.magic n'est pas actif après ouverture des deux activités" >&2
fi
adb logcat -d > release-smoke-logcat.txt
if grep -E "FATAL EXCEPTION" release-smoke-logcat.txt | grep -q .; then
  echo "FATAL EXCEPTION détectée dans le logcat :" >&2
  grep -B2 -A25 "FATAL EXCEPTION" release-smoke-logcat.txt >&2 || true
  exit 1
fi
echo "OK : aucun FATAL EXCEPTION dans le logcat (Galerie + ctl ouvertes sur API 29, APK release)."
