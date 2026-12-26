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
    echo "== WINDOW MAIN"
    adb shell dumpsys window windows 2>&1 | grep -A35 "com.vals34.magic/com.vals34.magic.ui.MainActivity" | head -50 || true
    echo "== ACTIVITIES"
    adb shell dumpsys activity activities 2>&1 | grep -E "mResumedActivity|topResumedActivity|ActivityRecord|state=|visible=|TaskRecord" | head -80 || true
    echo "== WINDOWS"
    adb shell dumpsys window windows 2>&1 | grep -E "mCurrentFocus|mFocusedApp|Window #|isVisible|mHasSurface" | head -80 || true
    echo "== PID"
    adb shell pidof com.vals34.magic 2>&1 || true
  } > release-smoke-diag.txt
  # Java stack de l'application (thread principal) si possible.
  pid="$(adb shell pidof com.vals34.magic 2>/dev/null | tr -d '\r')"
  if [ -n "$pid" ]; then
    adb root >/dev/null 2>&1 || true
    sleep 2
    adb shell "kill -3 $pid" >/dev/null 2>&1 || true
    sleep 3
    {
      echo "== ANR DIR"
      adb shell ls -l /data/anr 2>&1 || true
      echo "== TRACES"
      adb shell cat /data/anr/traces.txt 2>&1 || true
    } > release-smoke-traces.txt
  fi
  adb exec-out screencap -p > release-smoke-screen.png 2>/dev/null || true
}

adb logcat -c
adb shell am start -n com.vals34.magic/.ui.GalleryActivity
if ! wait_displayed GalleryActivity 45; then diag; exit 1; fi
# Retour à l'accueil avant d'ouvrir « ctl » : Android 10 n'émet pas la ligne Displayed
# quand on démarre une activité dans une autre tâche par-dessus une tâche de l'appli déjà
# affichée (la fenêtre est pourtant HAS_DRAWN et visible, cf. diag).
adb shell input keyevent KEYCODE_HOME
sleep 2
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
