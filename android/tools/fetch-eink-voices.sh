#!/usr/bin/env bash
# Fetches the voices the e-ink reader speaks with, into
# android/eink/src/main/assets/.
#
# Why piper and not the voices the other two builds use — measured, see
# android/BENCHMARK.md §8:
#
#   * **Kokoro-82M int8 is out.** RTF 3.8 on the Nokia G22, and the Mudita
#     Kompakt's four Cortex-A53s are weaker than that phone. No look-ahead
#     fixes RTF > 1.
#   * **Supertonic speaks English only**, and *Faust I* is in the library. On
#     identical hardware piper is as fast as Supertonic or faster — 1.02x its
#     RTF at the medium tier, 0.75x at the low tier, measured on two different
#     microarchitectures — so dropping Supertonic costs no speed and buys German.
#
# Two tiers of each language are fetched, because the target device cannot be
# measured from here:
#
#   * **medium**, 22.05 kHz, the default.
#   * **low**, 16 kHz, a measured 30 % faster. The reader offers it as "lighter
#     voice", so if the self-test on the device says the medium tier is
#     marginal, the remedy is a switch rather than another build.
#
# Every piper model is 63 MB whatever its tier, so the low tier costs size
# rather than saving it — it is here for speed only. The espeak-ng phoneme
# tables are *not* fetched per voice: each archive carries its own 18 MB copy,
# and the 1.8 MB trimmed set the iOS target already uses
# (`BetterReader/Resources/espeak-ng-data`, pulled by `Tools/fetch-voices.sh`)
# was checked against both languages and serves all four voices.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEST="$ROOT/android/eink/src/main/assets"

# asset folder : release name : model file stem
VOICES=(
  "PiperDe:vits-piper-de_DE-thorsten-medium:de_DE-thorsten-medium"
  "PiperEn:vits-piper-en_US-lessac-medium:en_US-lessac-medium"
  "PiperDeLight:vits-piper-de_DE-thorsten-low:de_DE-thorsten-low"
  "PiperEnLight:vits-piper-en_US-amy-low:en_US-amy-low"
)

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

for entry in "${VOICES[@]}"; do
  IFS=":" read -r folder release stem <<<"$entry"
  target="$DEST/$folder"
  if [[ -s "$target/model.onnx" && -s "$target/tokens.txt" ]]; then
    echo "$folder already present - nothing to do."
    continue
  fi
  echo "==> Downloading $release (~65 MB)..."
  curl -fL --progress-bar -o "$TMP/$release.tar.bz2" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/${release}.tar.bz2" \
    || { echo "ERROR: download failed: $release" >&2; exit 1; }
  tar -xjf "$TMP/$release.tar.bz2" -C "$TMP" \
    || { echo "ERROR: extraction failed (corrupt download?): $release" >&2; exit 1; }
  mkdir -p "$target"
  # Renamed to model.onnx/tokens.txt so one ModelSpec serves every voice and the
  # file names do not have to be carried in the code.
  cp "$TMP/$release/$stem.onnx" "$target/model.onnx"
  cp "$TMP/$release/tokens.txt" "$target/tokens.txt"
  rm -rf "$TMP/$release" "$TMP/$release.tar.bz2"
done

if [[ ! -s "$ROOT/BetterReader/Resources/espeak-ng-data/phontab" ]]; then
  echo "==> espeak-ng tables missing; running Tools/fetch-voices.sh for them."
  "$ROOT/Tools/fetch-voices.sh"
fi

echo "==> Done:"
du -sh "$DEST"/* 2>/dev/null || true
