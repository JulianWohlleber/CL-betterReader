#!/usr/bin/env bash
# Fetches the prebuilt sherpa-onnx Android AAR into android/app/libs/.
#
# Same version the iOS target uses (2.0.2), so both platforms run the identical
# engine and the same Kokoro API. ~50 MB, which is why it is not in the
# repository.
set -euo pipefail

VERSION="2.0.2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEST="$ROOT/android/app/libs"
FILE="sherpa-onnx-${VERSION}.aar"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/${FILE}"

if [[ -s "$DEST/$FILE" ]]; then
  echo "$FILE already present in $DEST - nothing to do."
  exit 0
fi

mkdir -p "$DEST"
echo "==> Downloading $FILE (~50 MB)..."
curl -fL --progress-bar -o "$DEST/$FILE.part" "$URL" \
  || { echo "ERROR: download failed: $URL" >&2; rm -f "$DEST/$FILE.part"; exit 1; }
mv "$DEST/$FILE.part" "$DEST/$FILE"

echo "==> Done."
ls -lh "$DEST"
