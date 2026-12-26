#!/usr/bin/env bash
# Essai de l'APK release x86_64 sur l'émulateur API 29 (signature debug de la CI, aucun secret).
# Accorde les autorisations, installe l'APK, ouvre « Galerie » puis « ctl », ATTEND pour chaque
# écran que l'activité soit REPRISE (mResumedActivity) ET que sa fenêtre soit mDrawState=HAS_DRAWN
# (dumpsys ; Android 10 n'émet pas toujours la ligne « Displayed » pour une activité d'une autre
# tâche), puis vérifie le processus et le logcat (aucun FATAL EXCEPTION / Fatal signal / ANR).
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

screen_ready() {
  local act="$1" comp="com.vals34.magic/.ui.$act"
  adb shell dumpsys activity activities 2>/dev/null \
    | grep -Eq "mResumedActivity: .*com\.vals34\.magic/\.ui\.${act}( |$)" || return 1
  adb shell dumpsys window windows 2>/dev/null \
    | grep -A40 "com.vals34.magic/com.vals34.magic.ui.${act}}" \
    | grep -q "mDrawState=HAS_DRAWN" || return 1
  return 0
}

wait_screen() {
  local act="$1" max="${2:-45}"
  for _ in $(seq 1 "$max"); do
    if screen_ready "$act"; then
      echo "Affichée (reprise + fenêtre HAS_DRAWN) : com.vals34.magic/.ui.${act}"
      return 0
    fi
    if ! adb shell pidof com.vals34.magic >/dev/null 2>&1; then
      echo "ÉCHEC : le processus com.vals34.magic n'existe plus en attendant l'affichage de ${act}" >&2
      return 1
    fi
    sleep 1
  done
  echo "ÉCHEC : ${act} n'est pas reprise avec une fenêtre HAS_DRAWN en ${max} s" >&2
  return 1
}

diag() {
  adb logcat -d > release-smoke-logcat.txt 2>/dev/null || true
  {
    echo "== ACTIVITIES"
    adb shell dumpsys activity activities 2>&1 | grep -E "mResumedActivity|topResumedActivity|ActivityRecord|state=|visible=|TaskRecord" | head -80 || true
    echo "== WINDOWS"
    adb shell dumpsys window windows 2>&1 | grep -E "Window #|mDrawState|isVisible|mHasSurface|mCurrentFocus|mFocusedApp" | head -80 || true
    echo "== PID"
    adb shell pidof com.vals34.magic 2>&1 || true
  } > release-smoke-diag.txt
  adb exec-out screencap -p > release-smoke-screen.png 2>/dev/null || true
}

adb logcat -c
adb shell am start -n com.vals34.magic/.ui.GalleryActivity
if ! wait_screen GalleryActivity 45; then diag; exit 1; fi
adb shell am start -n com.vals34.magic/.ui.MainActivity
if ! wait_screen MainActivity 45; then diag; exit 1; fi
if ! adb shell pidof com.vals34.magic >/dev/null 2>&1; then
  echo "ÉCHEC : le processus com.vals34.magic n'existe plus à la fin de l'essai" >&2
  diag
  exit 1
fi
adb logcat -d > release-smoke-logcat.txt
bash .github/scripts/check-release-logcat.sh release-smoke-logcat.txt
echo "OK : Galerie et ctl affichées (reprises + HAS_DRAWN), aucun plantage dans le logcat (API 29, APK release)."
