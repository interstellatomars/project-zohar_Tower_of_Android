#!/bin/sh
# Builds the Android package: android/app/build/outputs/apk/release/app-release.apk.
#
# In turn: a zpack for this machine (it writes the project data packs), the movie decoding library, the program
# with SDL as shared libraries, and the package around them (android/).
#
# Needs: the Android SDK with an NDK (ANDROID_HOME, and ANDROID_NDK_HOME when it is not the only NDK below it),
# a JDK 17 or newer, Gradle 8.13 or newer, and what the other builds need (docs/guide/building.md).
# Usage: tools/build/build_android.sh [jobs]
# ZOHAR_ANDROID_ABI=x86_64 builds for an emulator on a PC instead of arm64-v8a.
# ZOHAR_ANDROID_MOVIES=0 leaves the movie decoding library out.
# ZOHAR_KEYSTORE, ZOHAR_KEYSTORE_PASSWORD, ZOHAR_KEY_ALIAS sign with a key of your own instead of the debug key.
set -eu

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
JOBS=${1:-$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)}
ABI=${ZOHAR_ANDROID_ABI:-arm64-v8a}
API=30
CACHE="${ZOHAR_DEP_CACHE:-$ROOT/third_party/_cache}"
GRADLE=${GRADLE:-gradle}
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    ANDROID_NDK_HOME=$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | tail -n 1)
fi
[ -d "$ANDROID_NDK_HOME" ] || { echo "error: no NDK below $ANDROID_HOME/ndk" >&2; exit 1; }
export ANDROID_HOME ANDROID_NDK_HOME

# SDL's Java side has to be of the very version of the library: both come from this one clone, at the commit
# that cmake/Dependencies.cmake pins.
SDL_COMMIT=$(sed -n '/libsdl-org\/SDL.git/{n;s/.*GIT_TAG \([0-9a-f]*\).*/\1/p;}' "$ROOT/cmake/Dependencies.cmake")
SDL="$CACHE/SDL-$SDL_COMMIT"
if [ ! -f "$SDL/CMakeLists.txt" ]; then
    rm -rf "$SDL"
    mkdir -p "$SDL"
    git -C "$SDL" init --quiet
    git -C "$SDL" fetch --quiet --depth 1 https://github.com/libsdl-org/SDL.git "$SDL_COMMIT"
    git -C "$SDL" checkout --quiet FETCH_HEAD
fi

echo "== zpack for this machine"
HOST="$ROOT/build/android-host"
cmake -S "$ROOT" -B "$HOST" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_C_COMPILER=clang -DCMAKE_CXX_COMPILER=clang++ \
    -DZOHAR_BUILD_TESTS=OFF -DZOHAR_SYSTEM_SDL=OFF -DZOHAR_DEP_CACHE="$CACHE" \
    -DSDL_UNIX_CONSOLE_BUILD=ON -DSDL_X11=OFF -DSDL_WAYLAND=OFF >/dev/null
cmake --build "$HOST" --target zpack -j "$JOBS"

if [ "${ZOHAR_ANDROID_MOVIES:-1}" = 1 ]; then
    ZOHAR_ANDROID_ABI=$ABI ZOHAR_ANDROID_API=$API ZOHAR_DEP_CACHE="$CACHE" sh "$ROOT/tools/build/build_ffmpeg.sh" "$JOBS"
fi

echo "== the program for $ABI"
BUILD="$ROOT/build/android-$ABI"
cmake -S "$ROOT" -B "$BUILD" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_static \
    -DZOHAR_BUILD_TESTS=OFF -DZOHAR_SYSTEM_SDL=OFF -DZOHAR_DEP_CACHE="$CACHE" \
    -DFETCHCONTENT_SOURCE_DIR_SDL3="$SDL" -DZOHAR_HOST_ZPACK="$HOST/tools/zpack"
cmake --build "$BUILD" --target zohar zohar_x1_project_pack zohar_x2_project_pack zohar_x3_project_pack -j "$JOBS"

echo "== the package"
MAIN="$ROOT/android/app/src/main"
rm -rf "$MAIN/jniLibs" "$MAIN/assets" "$BUILD/program"
mkdir -p "$MAIN/jniLibs/$ABI" "$MAIN/assets" "$BUILD/program"
# Without their debug information, which stays in the build folder (ndk-stack reads it there).
STRIP=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
for lib in "$BUILD/app/libzohar.so" "$(find "$BUILD/_deps" -name libSDL3.so | head -n 1)"; do
    "$STRIP" --strip-unneeded -o "$MAIN/jniLibs/$ABI/$(basename "$lib")" "$lib"
done
case "$ABI" in arm64-v8a) CPU=aarch64 ;; *) CPU=$ABI ;; esac
for lib in "$CACHE"/ffmpeg-*-android-"$CPU"/lib/*.so; do
    if [ "${ZOHAR_ANDROID_MOVIES:-1}" = 1 ] && [ -f "$lib" ]; then
        cp "$lib" "$MAIN/jniLibs/$ABI/"
    fi
done
cp "$BUILD"/app/*.project.zpk "$BUILD/program/"
cp -R "$ROOT/app/lang" "$ROOT/app/ui" "$ROOT/licenses" "$BUILD/program/"
cp "$ROOT/LICENSE" "$BUILD/program/LICENSE.txt"
(cd "$BUILD/program" && cmake -E tar cf "$MAIN/assets/program.zip" --format=zip .)

VERSION=$(sed -n 's/^project(zohar VERSION \([0-9.]*\).*/\1/p' "$ROOT/CMakeLists.txt")
CODE=$(echo "$VERSION" | awk -F. '{ print $1 * 10000 + $2 * 100 + $3 }')
(cd "$ROOT/android" && $GRADLE --console=plain assembleRelease -PzoharSdl="$SDL" -PzoharVersion="$VERSION" \
    -PzoharVersionCode="$CODE")
echo "done: $ROOT/android/app/build/outputs/apk/release/app-release.apk"
