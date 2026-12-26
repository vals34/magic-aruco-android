#!/usr/bin/env bash
# Point 8 : sur émulateur, même code + vraies vidéos du dépôt, AAR OpenCV officiel vs AAR réduit.
# - vidéos dans le dossier externe propre à l'app (/sdcard/Android/data/com.vals34.magic/files) ;
# - témoin : l'officiel est passé DEUX fois ; s'il diffère de lui-même, arrêt avec écart max en px ;
# - exige "OK (1 test)" dans la sortie de am instrument et des relevés non vides (images + marqueurs) ;
# - puis tests instrumentés complets avec l'AAR réduit.
set -euo pipefail
mkdir -p parity-out
MIN_AAR="${MIN_AAR:-$PWD/opencv-minimal-4.14.0-runtime.aar}"
test -f "$MIN_AAR"

# Met la vidéo dans le dossier INTERNE de l'app (run-as, app debug) : lisible sur API 29 et 30.
install_clip() {
  local clip="$1" name="$2"
  adb push "$clip" "/data/local/tmp/$name" >/dev/null
  adb exec-out cat "/data/local/tmp/$name" | adb shell "run-as com.vals34.magic sh -c 'mkdir -p files && cat > files/$name'"
  adb shell rm -f "/data/local/tmp/$name"
  adb shell run-as com.vals34.magic ls -l "files/$name"
}

run_dump() {
  local variant="$1" aar_prop="$2" name="$3" out="$4"
  local args=()
  if [ -n "$aar_prop" ]; then args+=("-PmagicOpencvAar=$aar_prop"); fi
  ./gradlew --max-workers=3 "${args[@]}" :app:assembleDebug :app:assembleDebugAndroidTest >/dev/null
  local debug_apk=app/build/outputs/apk/debug/app-x86_64-debug.apk
  test -f "$debug_apk"
  test -f app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb install -r "$debug_apk" >/dev/null
  adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
  local libhash
  libhash="$(unzip -p "$debug_apk" lib/x86_64/libopencv_java4.so | sha256sum | cut -d' ' -f1)"
  echo "$libhash" > "parity-out/$out.libsha"
  echo "$variant $name : libopencv dans l'APK = $libhash"
  adb shell run-as com.vals34.magic rm -f "files/$out"
  rm -f "parity-out/$out"
  local instr
  instr="$(adb shell am instrument -w \
    -e class com.vals34.magic.OpencvParityDumpTest \
    -e clipPath "$name" \
    -e dumpName "$out" \
    com.vals34.magic.test/androidx.test.runner.AndroidJUnitRunner 2>&1 || true)"
  printf '%s\n' "$instr"
  if ! printf '%s\n' "$instr" | grep -q "OK (1 test)"; then
    echo "ÉCHEC : am instrument n'a pas rendu 'OK (1 test)' ($variant $name)" >&2
    exit 1
  fi
  adb exec-out run-as com.vals34.magic cat "files/$out" > "parity-out/$out"
  test -s "parity-out/$out"
  local header; header="$(head -1 "parity-out/$out")"
  local frames markers
  frames="$(printf '%s\n' "$header" | sed -nE 's/.*frames=([0-9]+).*/\1/p')"
  markers="$(printf '%s\n' "$header" | sed -nE 's/.* markers=([0-9]+).*/\1/p')"
  echo "$variant $name : $header"
  if [ -z "$frames" ] || [ "$frames" -lt 10 ] || [ -z "$markers" ] || [ "$markers" -lt 5 ]; then
    echo "ÉCHEC : relevé vide ou trop pauvre (frames=$frames markers=$markers) pour $variant $name" >&2
    exit 1
  fi
  echo "$variant $name : $(wc -l < "parity-out/$out") lignes, sha256 $(sha256sum "parity-out/$out" | cut -d' ' -f1)"
}

# Écart maximal en pixels entre deux relevés (structure identique supposée) ; sortie 2 si structure diffère.
MAXDIFF_PY=$(cat <<'PY'
import struct, sys
def parse(p):
    with open(p) as f:
        head = f.readline().strip()
        frames = []
        for line in f:
            line = line.strip()
            if not line: continue
            fi, rest = line.split(':', 1)
            marks = {}
            for part in rest.split('|')[1:]:
                a = part.split(',')
                mid = a[0]
                bits = [int(x) for x in a[2:]]
                marks[mid] = bits
            frames.append((fi, marks))
    return head, frames
h1, f1 = parse(sys.argv[1]); h2, f2 = parse(sys.argv[2])
def fl(b): return struct.unpack('f', struct.pack('I', b))[0]
if len(f1) != len(f2):
    print("STRUCT_DIFF frames", len(f1), len(f2)); sys.exit(2)
mx = 0.0
for (i1, m1), (i2, m2) in zip(f1, f2):
    if i1 != i2 or set(m1) != set(m2):
        print("STRUCT_DIFF frame", i1, i2, sorted(m1), sorted(m2)); sys.exit(2)
    for k in m1:
        b1, b2 = m1[k], m2[k]
        if len(b1) != len(b2):
            print("STRUCT_DIFF marker", k); sys.exit(2)
        # les 2 premiers nombres sont opacité et lumaGain ; les suivants sont les coins (x,y)
        for x, y in zip(b1[2:], b2[2:]):
            if x != y:
                mx = max(mx, abs(fl(x) - fl(y)))
print("MAXDIFF_PX %.6f" % mx)
sys.exit(0)
PY
)
maxdiff() { python3 -c "$MAXDIFF_PY" "$1" "$2"; }

for clip in testkit/clips/6x6_nishant2_handheld_fast.mp4 testkit/clips/6x6_nishant3_static_then_move.mp4; do
  name="$(basename "$clip")"

  # Installation de l'officiel + dossier interne de l'app, puis copie de la vidéo.
  ./gradlew --max-workers=3 :app:assembleDebug :app:assembleDebugAndroidTest >/dev/null
  test -f app/build/outputs/apk/debug/app-x86_64-debug.apk
  test -f app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb install -r app/build/outputs/apk/debug/app-x86_64-debug.apk >/dev/null
  adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
  install_clip "$clip" "$name"

  # Témoin : officiel deux fois.
  run_dump official "" "$name" "official1-$name.txt"
  run_dump official "" "$name" "official2-$name.txt"
  if cmp -s "parity-out/official1-$name.txt" "parity-out/official2-$name.txt"; then
    echo "TÉMOIN IDENTIQUE: $name (officiel vs officiel)"
  else
    echo "TÉMOIN NON DÉTERMINISTE: $name" >&2
    if ! maxdiff "parity-out/official1-$name.txt" "parity-out/official2-$name.txt"; then
      echo "STRUCTURE DIFFÉRENTE ENTRE DEUX PASSAGES OFFICIELS: $name" >&2
    fi
    exit 1
  fi

  run_dump minimal "$MIN_AAR" "$name" "minimal-$name.txt"
  if [ "$(cat "parity-out/official1-$name.txt.libsha")" = "$(cat "parity-out/minimal-$name.txt.libsha")" ]; then
    echo "ÉCHEC : même libopencv_java4.so dans les APK officiel et réduit ($name)" >&2
    exit 1
  fi
  if cmp -s "parity-out/official1-$name.txt" "parity-out/minimal-$name.txt"; then
    echo "IDENTIQUE (bit à bit): $name (officiel vs réduit)"
  else
    echo "ÉCART DE DÉTECTION: $name" >&2
    maxdiff "parity-out/official1-$name.txt" "parity-out/minimal-$name.txt" >&2 || true
    diff -u "parity-out/official1-$name.txt" "parity-out/minimal-$name.txt" | head -120 >&2 || true
    exit 1
  fi
done

echo "Tests instrumentés complets avec l'AAR réduit…"
./gradlew --max-workers=3 -PmagicOpencvAar="$MIN_AAR" connectedDebugAndroidTest
echo "OK: témoin déterministe, parité des détections bit à bit et tests instrumentés verts avec l'AAR OpenCV réduit."
