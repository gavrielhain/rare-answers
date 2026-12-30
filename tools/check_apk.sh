#!/usr/bin/env bash
# Stops the build when the APK could not update an installed app or has no answers in it.
set -euo pipefail
APK=$1
CERT=41ad7ec33183ccf60796dc52607fcb27343114c63c2d45c37abad39908b502a6 # signing/release.keystore

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
SIGNER=$(ls "$SDK"/build-tools/*/apksigner | sort -V | tail -1)
FOUND=$("$SIGNER" verify --print-certs "$APK" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
[ "$FOUND" = "$CERT" ] || { echo "Signed with another key: $FOUND"; exit 1; }
echo "Signing key: the fixed one"

DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT
unzip -l "$APK" | grep "lib/arm64-v8a/libonnxruntime.so" >/dev/null || { echo "The sentence model cannot run: library missing"; exit 1; }
unzip -q "$APK" assets/model/examples.bin assets/model/questions.onnx assets/answers.db assets/answers.db.version assets/tessdata/heb.traineddata -d "$DIR"
python3 - "$DIR/assets/answers.db" <<'PY'
import sqlite3, sys
db = sqlite3.connect(sys.argv[1])
assert db.execute("PRAGMA quick_check").fetchone()[0] == "ok", "broken database"
cats = db.execute("SELECT COUNT(*) FROM category WHERE size > 0").fetchone()[0]
items = db.execute("SELECT COUNT(*) FROM item").fetchone()[0]
print(f"Database inside the APK: {cats} categories, {items} answers")
import os, struct
model = os.path.join(os.path.dirname(sys.argv[1]), "model")
with open(os.path.join(model, "examples.bin"), "rb") as f:
    count, size = struct.unpack("<ii", f.read(8))
    ids = set(struct.unpack(f"<{count}h", f.read(2 * count))) - {0}
known = {r[0] for r in db.execute("SELECT id FROM category")}
print(f"Sentence model: {count} examples of {len(ids)} categories")
assert ids == known, "the examples of the model do not fit the database: run tools/model/embed.py"
assert cats >= 50 and items >= 50_000, "the database is empty or too small"
PY
