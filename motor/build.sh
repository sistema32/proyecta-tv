#!/usr/bin/env bash
# Builds Proyecta Motor (Sunshine trimmed for Proyecta TV) in MSYS2 UCRT64 and stages it in
# motor/dist: sunshine.exe, zlib1.dll, tools/sunshinesvc.exe and assets/.
#   motor/build.sh            (from the repository root, in an MSYS2 UCRT64 shell)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
# shellcheck disable=SC1091
. <(grep -E '^(repo|tag|commit)=' "$here/UPSTREAM")
src="$here/src"
dist="$here/dist"

if [ ! -d "$src/.git" ]; then
  git clone --quiet --depth 1 --branch "$tag" "$repo" "$src"
fi
cd "$src"
[ "$(git rev-parse HEAD)" = "$commit" ] || { echo "$tag is not $commit any more: check UPSTREAM"; exit 1; }
git submodule update --init --recursive --depth 1 --quiet
for p in "$here"/patches/*.patch; do git apply --whitespace=nowarn "$p"; done

cmake -B build -G Ninja -S . \
  -DCMAKE_BUILD_TYPE=Release \
  -DPROYECTA_MOTOR=ON \
  -DSUNSHINE_ENABLE_TRAY=OFF \
  -DBUILD_DOCS=OFF \
  -DBUILD_TESTS=OFF \
  -DBUILD_WERROR=OFF \
  -DSUNSHINE_ASSETS_DIR=assets \
  -DSUNSHINE_PUBLISHER_NAME="Proyecta TV" \
  -DSUNSHINE_PUBLISHER_WEBSITE="https://github.com/LizardByte/Sunshine" \
  -DSUNSHINE_PUBLISHER_ISSUE_URL="https://github.com/LizardByte/Sunshine"
ninja -C build sunshine sunshinesvc

rm -rf "$dist"
mkdir -p "$dist/tools" "$dist/assets" "$dist/config"
cp build/sunshine.exe "$dist/"
cp build/tools/sunshinesvc.exe "$dist/tools/"
# Debug symbols are not shipped
strip --strip-unneeded "$dist/sunshine.exe" "$dist/tools/sunshinesvc.exe"
cp "$MINGW_PREFIX/bin/zlib1.dll" "$dist/"
cp -r src_assets/windows/assets/. "$dist/assets/"
cp src_assets/common/assets/desktop.png "$dist/assets/"
cp LICENSE "$dist/LICENSE.txt"
{
  echo "Proyecta Motor: Sunshine $tag ($commit) with Proyecta's patches:"
  ls "$here/patches"
  echo "Source: $repo and motor/ in Proyecta's repository."
} > "$dist/MOTOR.txt"
# Only zlib1.dll may come from MSYS2; everything else is static or part of Windows
for bin in "$dist/sunshine.exe" "$dist/tools/sunshinesvc.exe"; do
  if ldd "$bin" | grep -E '/(ucrt64|mingw64|clang64)/bin/' | grep -vi zlib1.dll; then
    echo "$bin needs MSYS2 DLLs"; exit 1
  fi
done
ls -la "$dist" "$dist/tools"
