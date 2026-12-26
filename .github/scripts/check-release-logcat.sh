#!/usr/bin/env bash
# Contrôle du logcat de l'essai release : échoue si l'appli a planté (FATAL EXCEPTION, Fatal
# signal) ou si elle a fait un ANR. L'affichage des deux écrans est vérifié séparément dans
# release-smoke.sh par dumpsys (activité reprise + fenêtre mDrawState=HAS_DRAWN) : Android 10
# n'émet pas toujours la ligne « Displayed » pour une activité d'une autre tâche.
# Usage : check-release-logcat.sh [fichier logcat]
set -euo pipefail
LOG="${1:-release-smoke-logcat.txt}"
if [ ! -f "$LOG" ]; then
  echo "ÉCHEC : logcat introuvable : $LOG" >&2
  exit 1
fi
fail=0
if grep -Eq "FATAL EXCEPTION" "$LOG"; then
  echo "ÉCHEC : FATAL EXCEPTION dans le logcat" >&2
  grep -E "FATAL EXCEPTION" "$LOG" | head -20 >&2
  fail=1
fi
if grep -Eq "Fatal signal" "$LOG"; then
  echo "ÉCHEC : Fatal signal dans le logcat" >&2
  grep -E "Fatal signal" "$LOG" | head -20 >&2
  fail=1
fi
if grep -Eq "ANR in com\.vals34\.magic" "$LOG"; then
  echo "ÉCHEC : ANR de com.vals34.magic dans le logcat" >&2
  grep -E "ANR in com\.vals34\.magic" "$LOG" | head -20 >&2
  fail=1
fi
exit $fail
