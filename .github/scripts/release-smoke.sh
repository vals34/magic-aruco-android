#!/usr/bin/env bash
# Essai de l'APK release x86_64 sur l'émulateur API 29 (signature debug de la CI, aucun secret).
# Accorde les autorisations, installe l'APK, ouvre « Galerie » puis « ctl », puis vérifie le
# logcat (check-release-logcat.sh) : les DEUX activités doivent être affichées, le processus
# doit vivre, et aucun FATAL EXCEPTION / Fatal signal / ANR de l'appli ne doit apparaître.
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
# Autorisations accordées avant l'ouverture (plus de demande qui masque l'écran).
for perm in READ_EXTERNAL_STORAGE READ_MEDIA_VIDEO CAMERA RECORD_AUDIO POST_NOTIFICATIONS; do
  adb shell pm grant com.vals34.magic "android.permission.$perm" 2>/dev/null || true
done
adb logcat -c
adb shell am start -W -n com.vals34.magic/.ui.GalleryActivity
sleep 8
if ! adb shell pidof com.vals34.magic >/dev/null; then
  echo "ÉCHEC : le processus com.vals34.magic n'existe plus après l'ouverture de Galerie" >&2
  exit 1
fi
adb shell am start -W -n com.vals34.magic/.ui.MainActivity
sleep 8
if ! adb shell pidof com.vals34.magic >/dev/null; then
  echo "ÉCHEC : le processus com.vals34.magic n'existe plus après l'ouverture de ctl" >&2
  adb logcat -d > release-smoke-logcat.txt || true
  exit 1
fi
adb logcat -d > release-smoke-logcat.txt
bash .github/scripts/check-release-logcat.sh release-smoke-logcat.txt
echo "OK : Galerie et ctl affichées, aucun plantage dans le logcat (API 29, APK release)."
