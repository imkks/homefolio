#!/bin/bash
# Downloads OFL fonts into app/src/main/res/font (binary fonts are not in git).
# Upstream: google/fonts. See docs/fonts.md for licences and subset details.
set -e
cd "$(dirname "$0")/app/src/main/res/font"
mkdir -p .
dl() { [ -f "$1" ] || curl -sL -o "$1" "$2"; }
dl source_serif_4_regular.ttf "https://github.com/google/fonts/raw/main/ofl/sourceserif4/SourceSerif4%5Bopsz%2Cwght%5D.ttf"
cp -n source_serif_4_regular.ttf source_serif_4_semibold.ttf || true
dl inter_regular.ttf "https://github.com/google/fonts/raw/main/ofl/inter/Inter%5Bopsz%2Cwght%5D.ttf"
cp -n inter_regular.ttf inter_medium.ttf || true
cp -n inter_regular.ttf inter_semibold.ttf || true
dl ibm_plex_mono_regular.ttf "https://github.com/google/fonts/raw/main/ofl/ibmplexmono/IBMPlexMono-Regular.ttf"
dl ibm_plex_mono_medium.ttf "https://github.com/google/fonts/raw/main/ofl/ibmplexmono/IBMPlexMono-Medium.ttf"
echo "Fonts ready in app/src/main/res/font"
