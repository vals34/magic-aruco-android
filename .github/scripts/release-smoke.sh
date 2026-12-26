#!/usr/bin/env bash
# Essai de l'APK release x86_64 sur l'émulateur API 29 (signature debug de la CI, aucun secret).
# Accorde les autorisations, installe l'APK, ouvre « Galerie » puis « ctl », ATTEND la ligne
# « Displayed » de chaque activité (jusqu'à 45 s), puis vérifie le logcat
# (check-release-logcat.sh) : les DEUX activités affichées, processus vivant, aucun plantage.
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

wait_displayed() {
  local act="$1" max="${2:-45}"
  for _ in $(seq 1 "$max"); do
    if adb logcat -d -s ActivityTaskManager 2>/dev/null | grep -Eq "Displayed com\.vals34\.magic/\.ui\.${act}(:| |$)"; then
      echo "Affichée : com.vals34.magic/.ui.${act}"
      return 0
    fi
    if ! adb shell pidof com.vals34.magic >/dev/null 2>&1; then
      echo "ÉCHEC : le processus com.vals34.magic n'existe plus en attendant l'affichage de ${act}" >&2
      return 1
    fi
    sleep 1
  done
  echo "ÉCHEC : ${act} ne s'est pas affichée (aucune ligne Displayed en ${max} s)" >&2
  return 1
}

diag() {
  adb logcat -d > release-smoke-logcat.txt 2>/dev/null || true
  {
    echo "== ACTIVITIES"
    adb shell dumpsys activity activities 2>&1 | grep -E "mResumedActivity|topResumedActivity|ActivityRecord|state=|visible=|TaskRecord" | head -80 || true
    echo "== WINDOWS"
    adb shell dumpsys window windows 2>&1 | grep -E "mCurrentFocus|mFocusedApp|Window #|isVisible|mHasSurface" | head -80 || true
    echo "== TOP"
    adb shell dumpsys activity top 2>&1 | head -60 || true
    echo "== THREADS"
    adb shell pidof com.vals34.magic 2>&1 || true
    adb shell top -b -n 1 -o PID,TID,CPU%,RES,NAME 2>/dev/null | head -25 || true
  } > release-smoke-diag.txt
}

adb logcat -c
adb shell am start -n com.vals34.magic/.ui.GalleryActivity
if ! wait_displayed GalleryActivity 45; then diag; exit 1; fi
adb shell am start -n com.vals34.magic/.ui.MainActivity
if ! wait_displayed MainActivity 45; then diag; exit 1; fi
if ! adb shell pidof com.vals34.magic >/dev/null 2>&1; then
  echo "ÉCHEC : le processus com.vals34.magic n'existe plus à la fin de l'essai" >&2
  adb logcat -d > release-smoke-logcat.txt || true
  exit 1
fi
adb logcat -d > release-smoke-logcat.txt
bash .github/scripts/check-release-logcat.sh release-smoke-logcat.txt
echo "OK : Galerie et ctl affichées, aucun plantage dans le logcat (API 29, APK release)."
