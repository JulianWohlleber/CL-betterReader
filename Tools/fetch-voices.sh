#!/usr/bin/env bash
# Fetches the Kokoro v1.0 int8 TTS model (English-only subset) into BetterReader/Resources/Voices/.
set -euo pipefail

URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/BetterReader/Resources/Voices"
FILES=(model.int8.onnx voices.bin tokens.txt lexicon-us-en.txt)

missing=0
for f in "${FILES[@]}"; do [[ -s "$DEST/$f" ]] || missing=1; done
if [[ $missing -eq 0 ]]; then
  echo "Voices already present in $DEST - nothing to do."
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "==> Downloading Kokoro v1.0 (~126 MB)..."
curl -fL --progress-bar -o "$TMP/kokoro.tar.bz2" "$URL" \
  || { echo "ERROR: download failed: $URL" >&2; exit 1; }

echo "==> Extracting..."
tar -xjf "$TMP/kokoro.tar.bz2" -C "$TMP" \
  || { echo "ERROR: extraction failed (corrupt download?)" >&2; exit 1; }

SRC="$TMP/kokoro-int8-multi-lang-v1_0"
mkdir -p "$DEST"
for f in "${FILES[@]}"; do
  [[ -f "$SRC/$f" ]] || { echo "ERROR: $f missing from archive" >&2; exit 1; }
  echo "==> Copying $f"
  cp "$SRC/$f" "$DEST/$f"
done

echo "==> Done. Files in $DEST:"
ls -lh "$DEST"

# --- German voices -----------------------------------------------------------
# Two Piper models, one per voice: thorsten (m) and dii (w), both 22 kHz "high".
# They are whole models rather than speakers inside one, so each is fetched
# separately and renamed to what the app asks the bundle for.
for pair in "de_DE-thorsten-high:vits-piper-de_DE-thorsten-high" \
            "de_DE-dii-high:vits-piper-de_DE-dii-high"; do
  name="${pair%%:*}"
  asset="${pair##*:}"
  [[ -s "$DEST/$name.onnx" ]] && { echo "==> $name already present"; continue; }
  echo "==> Downloading $name (~80 MB)..."
  tmp="$(mktemp -d)"
  curl -fL --progress-bar -o "$tmp/v.tar.bz2" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$asset.tar.bz2" \
    || { echo "ERROR: could not fetch $asset" >&2; rm -rf "$tmp"; exit 1; }
  tar -xjf "$tmp/v.tar.bz2" -C "$tmp"
  cp "$tmp/$asset/$name.onnx" "$DEST/$name.onnx"
  cp "$tmp/$asset/tokens.txt" "$DEST/$name.tokens.txt"
  rm -rf "$tmp"
done

echo "==> Voices in $DEST:"
ls -lh "$DEST"

# --- espeak-ng tables --------------------------------------------------------
# sherpa < 2.0 phonemises through espeak, which needs its own data directory.
# The full set is 18 MB of dictionaries for forty-odd languages; this app reads
# two, so only those are kept and the rest is dropped. Taken from the thorsten
# package, which carries a complete copy.
ESPEAK="$ROOT/BetterReader/Resources/espeak-ng-data"
if [[ ! -f "$ESPEAK/en_dict" ]]; then
  echo "==> Preparing espeak-ng data..."
  tmp="$(mktemp -d)"
  curl -fL --progress-bar -o "$tmp/e.tar.bz2" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-de_DE-thorsten-high.tar.bz2" \
    || { echo "ERROR: could not fetch espeak data" >&2; rm -rf "$tmp"; exit 1; }
  tar -xjf "$tmp/e.tar.bz2" -C "$tmp"
  src="$tmp/vits-piper-de_DE-thorsten-high/espeak-ng-data"
  mkdir -p "$ESPEAK"
  for f in phondata phonindex phontab intonations phondata-manifest; do
    [[ -e "$src/$f" ]] && cp "$src/$f" "$ESPEAK/"
  done
  cp -R "$src/lang" "$src/voices" "$ESPEAK/" 2>/dev/null
  cp "$src/en_dict" "$src/de_dict" "$ESPEAK/"
  rm -rf "$tmp"
  echo "==> espeak-ng data: $(du -sh "$ESPEAK" | cut -f1)"
fi
