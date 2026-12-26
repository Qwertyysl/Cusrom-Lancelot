#!/usr/bin/env bash
# Uji enjin Rust (app/rust) memberi keputusan yang sama dengan kod Java asal, di JVM hos.
# Guna: app/rust/parity/run.sh <android.jar> [senarai penapis sebenar...]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; APP="$HERE/../.."
JAR="$1"; shift
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
(cd "$HERE/.." && cargo test --release --locked -q && cargo build --release --locked -q)
LIB="${CARGO_TARGET_DIR:-$HERE/../target}/release"

mkdir -p "$W/b" "$W/c" "$W/r/my/cusrom/camera"
javac -nowarn -d "$W/b" "$APP"/Browser/src/my/cusrom/browser/{Rs,Filters}.java "$HERE"/browser/my/cusrom/browser/Parity.java
java -cp "$W/b" my.cusrom.browser.Parity "$@" 2>&1 > "$W/b.java" | grep -v '^rawak'
java -Djava.library.path="$LIB" -cp "$W/b" my.cusrom.browser.Parity "$@" 2> "$W/err" > "$W/b.rust"
grep -v '^rawak' "$W/err"; grep -q 'enjin: rust' "$W/err"
cmp "$W/b.java" "$W/b.rust" && echo "Browser: $(wc -l < "$W/b.java") baris sama"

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
java -cp "$CP" my.cusrom.camera.Parity tulis "$W/c.java"
java -Djava.library.path="$LIB" -cp "$CP" my.cusrom.camera.Parity tulis "$W/c.rust" 2>&1 | tee "$W/err"
grep -q 'enjin: rust' "$W/err"
java -cp "$CP" my.cusrom.camera.Parity banding "$W/c.java" "$W/c.rust"

mkdir -p "$W/f"
javac -nowarn -d "$W/f" "$APP"/Assistant/src/my/cusrom/assistant/face/{Rs,FacePixels}.java \
  "$HERE"/assistant/my/cusrom/assistant/face/Parity.java
java -cp "$W/f" my.cusrom.assistant.face.Parity > "$W/f.java"
java -Djava.library.path="$LIB" -cp "$W/f" my.cusrom.assistant.face.Parity > "$W/f.rust" 2> "$W/err"
cat "$W/err"; grep -q 'enjin: rust' "$W/err"
cmp "$W/f.java" "$W/f.rust" && echo "Muka: $(wc -l < "$W/f.java") baris sama"
