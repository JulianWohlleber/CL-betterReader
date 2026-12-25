#!/usr/bin/env bash
# Fetches the prebuilt sherpa-onnx Android AAR into android/core/libs/.
#
# **1.13.8, not 2.x, and that is deliberate.** sherpa-onnx 2.0 removed the
# built-in espeak-ng frontend and converts text to tokens from a lexicon or not
# at all, so every piper VITS voice returns zero samples under it — which left
# the November build able to speak English and nothing else. 1.13.8 still has
# espeak-ng compiled into the JNI library, which is how the iOS target (pinned
# to the same version, for the same reason) speaks German.
#
# Checked rather than assumed, because a 1.x Android AAR being published at all
# was the open question this build turned on:
#
#   strings jni/arm64-v8a/libsherpa-onnx-jni.so | grep espeak
#     CallPhonemizeEspeak
#     Failed to initialize espeak-ng with data dir: %s
#
# and it carries arm64-v8a, armeabi-v7a, x86 and x86_64, so a 32-bit-only
# device is covered. Supertonic and Kokoro are both still in it: nothing the
# phone build used is given up.
#
# ~48 MB, which is why it is not in the repository.
set -euo pipefail

VERSION="1.13.8"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEST="$ROOT/android/core/libs"
FILE="sherpa-onnx-${VERSION}.aar"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/${FILE}"

if [[ -s "$DEST/$FILE" ]]; then
  echo "$FILE already present in $DEST - nothing to do."
  exit 0
fi

mkdir -p "$DEST"
echo "==> Downloading $FILE (~48 MB)..."
curl -fL --progress-bar -o "$DEST/$FILE.part" "$URL" \
  || { echo "ERROR: download failed: $URL" >&2; rm -f "$DEST/$FILE.part"; exit 1; }
mv "$DEST/$FILE.part" "$DEST/$FILE"

# The old 2.0.2 AAR, if a previous checkout left one behind, would otherwise be
# picked up alongside this one and the duplicate native libraries would fail the
# build with a message that says nothing about versions.
rm -f "$ROOT/android/app/libs/sherpa-onnx-2.0.2.aar"

echo "==> Done."
ls -lh "$DEST"
