#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for face in Erode-Semibold Recia-Regular; do
    family=${face%-*}
    curl -fsSL --retry 3 "https://api.fontshare.com/v2/fonts/download/${family,,}" -o "$work/fonts.zip"
    unzip -p "$work/fonts.zip" "${family}_Complete/Fonts/WEB/fonts/$face.ttf" > "$work/$face.ttf"
    unzip -p "$work/fonts.zip" "${family}_Complete/License/FFL.txt" > "$work/FFL.txt"
done

(cd "$work" && sha256sum --check <<'HASHES'
10a3d32636b66a1ead4a4588c753912ccc5c18d5df853a84977a5f0aead072e3  Erode-Semibold.ttf
145e7fe2429a3336ba215c070ef722000e01348a3e1baaa127e871bb5012f554  FFL.txt
6a7630dd0c35397d6caa105299ec1560289681fd4eb6df9233f51446060285f5  Recia-Regular.ttf
HASHES
)
for destination in fonts ../server/admin/fonts; do
    mkdir -p "$destination"
    cp "$work"/*.ttf "$work/FFL.txt" "$destination/"
done
