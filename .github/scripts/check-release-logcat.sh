#!/usr/bin/env bash
# Contrôle du logcat de l'essai release : échoue si l'une des deux activités n'affiche pas de
# ligne « Displayed com.vals34.magic/.ui.<Activité> », ou si l'appli a planté / ANR.
# Usage : check-release-logcat.sh [fichier logcat]
set -euo pipefail
LOG="${1:-release-smoke-logcat.txt}"
if [ ! -f "$LOG" ]; then
  echo "ÉCHEC : logcat introuvable : $LOG" >&2
  exit 1
fi
fail=0
for act in GalleryActivity MainActivity; do
  if ! grep -Eq "Displayed com\.vals34\.magic/\.ui\.${act}(:| |\$)" "$LOG"; then
    echo "ÉCHEC : aucune ligne 'Displayed com.vals34.magic/.ui.${act}' dans $LOG" >&2
    fail=1
  fi
done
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
