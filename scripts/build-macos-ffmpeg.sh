#!/usr/bin/env bash
# Build the pinned static FFmpeg libraries for macOS YCore (arm64 or x86_64) with zero Homebrew dylib dependencies.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ARCH="${YCORE_MAC_ARCH:-$(uname -m)}"
export MACOSX_DEPLOYMENT_TARGET=13.0

if [[ "$ARCH" == "arm64" || "$ARCH" == "aarch64" ]]; then
  ARCH="arm64"
  FFMPEG_ARCH="arm64"
else
  ARCH="x86_64"
  FFMPEG_ARCH="x86_64"
fi

FFMPEG_URL="$(python3 -c "import json; d=json.load(open('$ROOT_DIR/scripts/ycore-dependencies.json')); print(d['repositories']['ffmpeg']['url'])")"
FFMPEG_COMMIT="$(python3 -c "import json; d=json.load(open('$ROOT_DIR/scripts/ycore-dependencies.json')); print(d['repositories']['ffmpeg']['commit'])")"

BUILD_ROOT="$ROOT_DIR/build/ycore-ffmpeg-macos-$ARCH"
SRC_DIR="$BUILD_ROOT/src"
OBJ_DIR="$BUILD_ROOT/obj"
INSTALL_DIR="$BUILD_ROOT/install"
STAMP_FILE="$INSTALL_DIR/.ycore-ffmpeg-stamp"
EXPECTED_STAMP="ffmpeg=$FFMPEG_COMMIT;arch=$ARCH;minos=13.0;v=1"

write_notices() {
  local target="$INSTALL_DIR/share/yfuse"
  mkdir -p "$target"
  cp "$SRC_DIR/COPYING.LGPLv2.1" "$target/FFmpeg-LGPL-2.1.txt"
  {
    echo "FFmpeg $FFMPEG_COMMIT"
    echo "Source: $FFMPEG_URL"
    echo "Build: scripts/build-macos-ffmpeg.sh"
    sed -n 's/^#define FFMPEG_LICENSE "\(.*\)"/License: \1/p' "$OBJ_DIR/config.h"
  } > "$target/NATIVE-SOURCES.txt"
  grep -q '^License: LGPL' "$target/NATIVE-SOURCES.txt"
}

if [[ -f "$STAMP_FILE" && "$(cat "$STAMP_FILE")" == "$EXPECTED_STAMP" && -f "$INSTALL_DIR/lib/libavformat.a" &&
      -s "$INSTALL_DIR/share/yfuse/FFmpeg-LGPL-2.1.txt" && -s "$INSTALL_DIR/share/yfuse/NATIVE-SOURCES.txt" ]]; then
  echo "==> Reusing cached static FFmpeg ($ARCH) at $INSTALL_DIR"
  exit 0
fi

echo "==> Building pinned static FFmpeg $FFMPEG_COMMIT for macOS $ARCH"
rm -rf "$OBJ_DIR" "$INSTALL_DIR"
mkdir -p "$SRC_DIR" "$OBJ_DIR" "$INSTALL_DIR"

if [[ ! -d "$SRC_DIR/.git" ]]; then
  git init "$SRC_DIR"
  git -C "$SRC_DIR" remote add origin "$FFMPEG_URL"
fi
if [[ "$(git -C "$SRC_DIR" rev-parse HEAD 2>/dev/null || true)" != "$FFMPEG_COMMIT" ]]; then
  git -C "$SRC_DIR" fetch --depth 1 origin "$FFMPEG_COMMIT"
  git -C "$SRC_DIR" checkout --force FETCH_HEAD
fi

EXTRA_ASM_FLAGS=()
if [[ "$ARCH" == "x86_64" ]]; then
  if ! command -v nasm >/dev/null 2>&1 && ! command -v yasm >/dev/null 2>&1; then
    EXTRA_ASM_FLAGS+=(--disable-x86asm)
  fi
fi

CFLAGS="-arch $ARCH -mmacosx-version-min=13.0 -O2 -fPIC"
LDFLAGS="-arch $ARCH -mmacosx-version-min=13.0"

cd "$OBJ_DIR"
"$SRC_DIR/configure" \
  --prefix="$INSTALL_DIR" \
  --target-os=darwin \
  --arch="$FFMPEG_ARCH" \
  --cc="clang" \
  --cxx="clang++" \
  --extra-cflags="$CFLAGS" \
  --extra-ldflags="$LDFLAGS" \
  --enable-static \
  --disable-shared \
  --disable-programs \
  --disable-doc \
  --disable-debug \
  --disable-autodetect \
  --disable-everything \
  --enable-pic \
  --enable-pthreads \
  --enable-network \
  --enable-zlib \
  --enable-bzlib \
  --enable-iconv \
  --enable-securetransport \
  --enable-videotoolbox \
  --enable-protocol=file,http,https,tls,tcp,hls,crypto,concat,data,async \
  --enable-demuxer=matroska,mov,mpegts,mpegps,flv,avi,hls,ogg,asf,flac,mp3,wav,aac,ac3,eac3,dts,truehd,srt,ass,webvtt,sup \
  --enable-decoder=h264,hevc,vp8,vp9,av1,mpeg2video,mpeg4,vc1,wmv3,prores,mjpeg,png,aac,aac_latm,ac3,eac3,dca,truehd,mlp,flac,opus,vorbis,mp3,mp2,alac,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_f32le,wmav2,subrip,srt,ass,ssa,webvtt,movtext,text,pgssub,dvdsub \
  --enable-parser=h264,hevc,vp8,vp9,av1,mpeg4video,mpegvideo,vc1,aac,aac_latm,ac3,dca,mlp,flac,opus,vorbis,mpegaudio \
  --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,extract_extradata,dovi_rpu \
  --enable-hwaccel=h264_videotoolbox,hevc_videotoolbox,vp9_videotoolbox,av1_videotoolbox,mpeg2_videotoolbox,mpeg4_videotoolbox,prores_videotoolbox \
  ${EXTRA_ASM_FLAGS[@]+"${EXTRA_ASM_FLAGS[@]}"}

JOBS="$(sysctl -n hw.ncpu 2>/dev/null || echo 4)"
make -j"$JOBS"
make install
write_notices

printf '%s\n' "$EXPECTED_STAMP" > "$STAMP_FILE"
ls -lh "$INSTALL_DIR/lib/"libav*.a "$INSTALL_DIR/lib/"libsw*.a
