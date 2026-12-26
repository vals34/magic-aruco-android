#!/usr/bin/env bash
# Point 8 : sur émulateur, même code + vraies vidéos du dépôt, AAR OpenCV officiel vs AAR réduit.
# 1) dump des détections (bits exacts) avec l'officiel puis avec le réduit -> comparaison octet par octet ;
# 2) tests instrumentés complets avec l'AAR réduit.
set -euo pipefail
mkdir -p parity-out

run_dump() {
  local variant="$1" aar_prop="$2" clip="$3" name="$4"
  local args=()
  if [ -n "$aar_prop" ]; then args+=("-PmagicOpencvAar=$aar_prop"); fi
  ./gradlew --max-workers=3 "${args[@]}" :app:assembleDebug :app:assembleDebugAndroidTest >/dev/null
  adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
  adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
  adb shell am instrument -w \
    -e class com.vals34.magic.OpencvParityDumpTest \
    -e clipPath "/sdcard/Download/$name" \
    -e dumpName "$variant-$name.txt" \
    com.vals34.magic.test/androidx.test.runner.AndroidJUnitRunner
  adb pull "/sdcard/Android/data/com.vals34.magic/files/$variant-$name.txt" "parity-out/$variant-$name.txt" >/dev/null
  echo "$variant $name : $(wc -l < "parity-out/$variant-$name.txt") lignes, sha256 $(sha256sum "parity-out/$variant-$name.txt" | cut -d' ' -f1)"
}

for clip in testkit/clips/6x6_nishant2_handheld_fast.mp4 testkit/clips/6x6_nishant3_static_then_move.mp4; do
  name="$(basename "$clip")"
  adb push "$clip" "/sdcard/Download/$name" >/dev/null
  run_dump official "" "$clip" "$name"
  run_dump minimal "$PWD/opencv-minimal-4.14.0.aar" "$clip" "$name"
  if cmp -s "parity-out/official-$name.txt" "parity-out/minimal-$name.txt"; then
    echo "IDENTIQUE: $name"
  else
    echo "ÉCART DE DÉTECTION: $name" >&2
    diff -u "parity-out/official-$name.txt" "parity-out/minimal-$name.txt" | head -120 >&2 || true
    exit 1
  fi
done

echo "Tests instrumentés complets avec l'AAR réduit…"
./gradlew --max-workers=3 -PmagicOpencvAar="$PWD/opencv-minimal-4.14.0.aar" connectedDebugAndroidTest
echo "OK: parité des détections et tests instrumentés verts avec l'AAR OpenCV réduit."
