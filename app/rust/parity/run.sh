#!/usr/bin/env bash
# Uji enjin Rust (app/rust) memberi keputusan yang sama dengan kod Java asal (asal/, tidak lagi dalam ROM), di JVM hos.
# Guna: app/rust/parity/run.sh <android.jar> [senarai penapis sebenar...]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; APP="$HERE/../.."
JAR="$1"; shift
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
(cd "$HERE/.." && cargo test --release --locked -q && cargo build --release --locked -q)
LIB="${CARGO_TARGET_DIR:-$HERE/../target}/release"

browser() {
mkdir -p "$W/b" "$W/ba"; P="$HERE/browser/my/cusrom/browser/Parity.java"
javac -nowarn -d "$W/b" "$APP"/Browser/src/my/cusrom/browser/{Rs,Filters}.java "$P"
javac -nowarn -d "$W/ba" "$APP/Browser/src/my/cusrom/browser/Rs.java" "$HERE/asal/my/cusrom/browser/Filters.java" "$P"
java -cp "$W/ba" my.cusrom.browser.Parity "$@" 2>&1 > "$W/b.java" | grep -v '^rawak'
java -Djava.library.path="$LIB" -cp "$W/b" my.cusrom.browser.Parity "$@" 2> "$W/err.b" > "$W/b.rust"
grep -v '^rawak' "$W/err.b"; grep -q 'enjin: rust' "$W/err.b"
cmp "$W/b.java" "$W/b.rust" && echo "Browser: $(wc -l < "$W/b.java") baris sama"
}

kamera() {
mkdir -p "$W/c" "$W/r/my/cusrom/camera"
# R.java minimum: hanya pengecam, nilainya tidak penting
SRC=("$APP"/Camera/src/my/cusrom/camera/{Rs,HdrPlus,Night,Looks,Saver}.java)
{ echo 'package my.cusrom.camera; final class R {'
  for t in string drawable; do
    echo "static final class $t {"
    { grep -oh "R\.$t\.[a-z0-9_]*" "${SRC[@]}" || true; } | sort -u | sed 's/.*\./static final int /; s/$/ = 0;/'
    echo '}'
  done; echo '}'; } > "$W/r/my/cusrom/camera/R.java"
mkdir -p "$W/s"; javac -nowarn -cp "$JAR" -d "$W/s" $(find "$HERE/stubs" -name '*.java')
# app dikompil atas android.jar sebenar; stub yang berfungsi hanya untuk Parity dan masa jalan
javac -nowarn -d "$W/c" -cp "$JAR" -sourcepath "$W/r:$APP/Camera/src" "${SRC[@]}"
javac -nowarn -d "$W/c" -cp "$W/c:$W/s:$JAR" "$HERE"/camera/my/cusrom/camera/Parity.java
CP="$W/c:$W/s:$JAR"
mkdir -p "$W/ca"
javac -nowarn -d "$W/ca" -cp "$W/s:$JAR" "$APP"/Camera/src/my/cusrom/camera/{Rs,Looks}.java "$W/r/my/cusrom/camera/R.java" \
  "$HERE"/asal/my/cusrom/camera/*.java "$HERE"/camera/my/cusrom/camera/Parity.java
java -cp "$W/ca:$W/s:$JAR" my.cusrom.camera.Parity tulis "$W/c.java"
java -Djava.library.path="$LIB" -cp "$CP" my.cusrom.camera.Parity tulis "$W/c.rust" 2>&1 | tee "$W/err.c"
grep -q 'enjin: rust' "$W/err.c"
java -cp "$CP" my.cusrom.camera.Parity banding "$W/c.java" "$W/c.rust"
}

muka() {
mkdir -p "$W/f"
javac -nowarn -d "$W/f" "$APP"/Assistant/src/my/cusrom/assistant/face/{Rs,FacePixels}.java \
  "$HERE"/assistant/my/cusrom/assistant/face/Parity.java
java -cp "$W/f" my.cusrom.assistant.face.Parity > "$W/f.java"
java -Djava.library.path="$LIB" -cp "$W/f" my.cusrom.assistant.face.Parity > "$W/f.rust" 2> "$W/err.f"
cat "$W/err.f"; grep -q 'enjin: rust' "$W/err.f"
cmp "$W/f.java" "$W/f.rust" && echo "Muka: $(wc -l < "$W/f.java") baris sama"
}

# tiga bahagian yang tidak bergantung sesama sendiri; setiap satu dalam subshell dengan failnya sendiri
( set -e; browser "$@" ) & P1=$!; ( set -e; kamera ) & P2=$!; ( set -e; muka ) & P3=$!
R=0; for p in $P1 $P2 $P3; do wait $p || R=1; done
exit $R
