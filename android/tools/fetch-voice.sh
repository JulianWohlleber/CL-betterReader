#!/usr/bin/env bash
# Fetches the voice the Android reader speaks with, into
# android/app/src/main/assets/Supertonic/.
#
# Why a second model at all, when the repository already carries Kokoro-82M for
# iOS: measured on the target phone (Nokia G22, Unisoc T606), Kokoro int8
# synthesises at about 3.8x real time — a 15-word sentence takes some sixteen
# seconds to make and four and a half to say — so no look-ahead can ever catch
# up. This model runs at about 0.48x on the same phone, which means synthesis
# outruns its own speech and the reading streams. See android/BENCHMARK.md.
#
# It also needs no phonemiser: sherpa-onnx 2.0 dropped its built-in espeak-ng
# frontend and converts text from a lexicon or not at all, which rules out every
# piper and icefall VITS voice. Supertonic indexes unicode directly, so it has
# no lexicon to fall out of either.
set -euo pipefail

NAME="sherpa-onnx-supertonic-tts-int8-2026-03-06"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/${NAME}.tar.bz2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEST="$ROOT/android/app/src/main/assets/Supertonic"
FILES=(duration_predictor.int8.onnx text_encoder.int8.onnx vector_estimator.int8.onnx
       vocoder.int8.onnx tts.json unicode_indexer.bin voice.bin)

missing=0
for f in "${FILES[@]}"; do [[ -s "$DEST/$f" ]] || missing=1; done
if [[ $missing -eq 0 ]]; then
  echo "Voice already present in $DEST - nothing to do."
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "==> Downloading $NAME (~92 MB)..."
curl -fL --progress-bar -o "$TMP/voice.tar.bz2" "$URL" \
  || { echo "ERROR: download failed: $URL" >&2; exit 1; }

echo "==> Extracting..."
tar -xjf "$TMP/voice.tar.bz2" -C "$TMP" \
  || { echo "ERROR: extraction failed (corrupt download?)" >&2; exit 1; }

SRC="$TMP/$NAME"
mkdir -p "$DEST"
for f in "${FILES[@]}"; do
  [[ -f "$SRC/$f" ]] || { echo "ERROR: $f missing from archive" >&2; exit 1; }
  cp "$SRC/$f" "$DEST/$f"
done

echo "==> Done. Files in $DEST:"
du -sh "$DEST"
