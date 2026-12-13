#!/bin/sh
# Assembles the GitHub Pages site (the screenshot gallery) into the folder
# given, from files that already live elsewhere in the repository, so the
# screenshots and fonts are never kept twice. Run from the repository root:
#   sh docs/build-site.sh _site
set -eu
out=${1:?usage: sh docs/build-site.sh OUTPUT_DIR}
mkdir -p "$out/screenshots" "$out/fonts"
cp docs/index.html "$out/index.html"
cp fastlane/metadata/android/en-US/images/phoneScreenshots/*.png "$out/screenshots/"
cp .github/assets/badge_obtainium.png "$out/"
cp app/src/main/res/font/golos_text.ttf app/src/main/res/font/jetbrains_mono.ttf "$out/fonts/"
cp app/src/main/assets/licenses/OFL-GolosText.txt app/src/main/assets/licenses/OFL-JetBrainsMono.txt "$out/fonts/"
cp docs/fonts-index.html "$out/fonts/index.html"
