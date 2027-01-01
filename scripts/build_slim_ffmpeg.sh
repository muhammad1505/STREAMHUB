#!/usr/bin/env bash
# Build the minimal arm64-v8a FFmpeg payload used by STREAMHUB.
#
# The upstream youtubedl-android AAR bundles a full Termux FFmpeg build. This
# script compiles only the local post-processing components STREAMHUB uses and
# swaps the arm64-v8a payload. Other ABIs remain upstream.
#
# Inputs are pinned by SHA-256. The output is app/libs/ffmpeg-0.18.1-slim16k.aar.
set -euo pipefail

task_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
task_sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
# AGP memakai NDK 27.1.12297006; jangan ikut ANDROID_NDK_HOME yang bisa menunjuk
# versi lain pada runner GitHub.
task_ndk="$task_sdk/ndk/27.1.12297006"
if [[ ! -d "$task_ndk" ]]; then
  task_ndk="${ANDROID_NDK_HOME:-$task_ndk}"
fi
task_cmake="${CMAKE_BIN:-$task_sdk/cmake/3.22.1/bin/cmake}"
task_ninja="${NINJA_BIN:-$task_sdk/cmake/3.22.1/bin/ninja}"
task_toolchain="$task_ndk/toolchains/llvm/prebuilt/linux-x86_64"
task_api=24
task_work="${SLIM_FFMPEG_BUILD_DIR:-$task_root/build/slim-ffmpeg}"
task_src="$task_work/src"
task_prefix="$task_work/prefix"
task_build="$task_work/build"
task_aar="$task_root/app/libs/ffmpeg-0.18.1-slim16k.aar"
task_stamp="$task_work/.build-stamp"
task_jobs="${SLIM_FFMPEG_JOBS:-$(nproc)}"

test -x "$task_cmake"
test -x "$task_ninja"
test -x "$task_toolchain/bin/aarch64-linux-android${task_api}-clang"
test -x "$task_toolchain/bin/llvm-readelf"

task_expected="$(sha256sum "$0" "$task_root/scripts/package_slim_ffmpeg.py" | sha256sum | cut -d' ' -f1)"
if [[ -f "$task_stamp" && -f "$task_aar" && "$(cat "$task_stamp")" == "$task_expected" ]]; then
  echo "Slim FFmpeg payload is up to date: $task_aar"
  exit 0
fi

rm -rf "$task_work"
mkdir -p "$task_src" "$task_prefix" "$task_build"

export CC="$task_toolchain/bin/aarch64-linux-android${task_api}-clang"
export CXX="$task_toolchain/bin/aarch64-linux-android${task_api}-clang++"
export AR="$task_toolchain/bin/llvm-ar"
export RANLIB="$task_toolchain/bin/llvm-ranlib"
export STRIP="$task_toolchain/bin/llvm-strip"
export NM="$task_toolchain/bin/llvm-nm"
export CFLAGS="-O2 -fPIC -DANDROID -D__ANDROID_API__=$task_api -ffile-prefix-map=$task_src=."
export CXXFLAGS="$CFLAGS"
export CPPFLAGS="-I$task_prefix/include"
export LDFLAGS="-L$task_prefix/lib -Wl,-z,max-page-size=16384 -Wl,--as-needed"
export PKG_CONFIG_PATH="$task_prefix/lib/pkgconfig"
export PKG_CONFIG_LIBDIR="$task_prefix/lib/pkgconfig"

fetch() {
  local url="$1" checksum="$2" output="$3"
  if [[ ! -f "$output" ]]; then
    curl -fsSL --retry 3 --connect-timeout 30 --max-time 900 "$url" -o "$output"
  fi
  echo "$checksum  $output" | sha256sum -c -
}

fetch "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n7.1.1.tar.gz" \
  "f117507dc501f2a6c11f9241d8d0c3213846cfad91764361af37befd6b6c523d" "$task_src/ffmpeg-7.1.1.tar.gz"
fetch "https://ftp.osuosl.org/pub/blfs/conglomeration/lame/lame-3.100.tar.gz" \
  "ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e" "$task_src/lame-3.100.tar.gz"
fetch "https://downloads.xiph.org/releases/opus/opus-1.5.2.tar.gz" \
  "65c1d2f78b9f2fb20082c38cbe47c951ad5839345876e46941612ee87f9a7ce1" "$task_src/opus-1.5.2.tar.gz"
fetch "https://downloads.xiph.org/releases/ogg/libogg-1.3.5.tar.xz" \
  "c4d91be36fc8e54deae7575241e03f4211eb102afb3fc0775fbbc1b740016705" "$task_src/libogg-1.3.5.tar.xz"
fetch "https://downloads.xiph.org/releases/vorbis/libvorbis-1.3.7.tar.xz" \
  "b33cc4934322bcbf6efcbacf49e3ca01aadbea4114ec9589d1b1e9d20f72954b" "$task_src/libvorbis-1.3.7.tar.xz"
fetch "https://github.com/mirror/x264/archive/31e19f92f00c7003fa115047ce50978bc98c3a0d.tar.gz" \
  "d053c9d86988d6bc78237ca5205865c5ddf99c98ef4cd9927eec8f6d388f6dd9" "$task_src/x264.tar.gz"
fetch "https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android/ffmpeg/0.18.1/ffmpeg-0.18.1.aar" \
  "0a87ffa6cf912b0fe76c1a99b9107f543ee2f247935fae2c71f0822eb7bc5f49" "$task_work/ffmpeg-0.18.1.aar"

tar -xf "$task_src/ffmpeg-7.1.1.tar.gz" -C "$task_src"
tar -xf "$task_src/lame-3.100.tar.gz" -C "$task_src"
tar -xf "$task_src/opus-1.5.2.tar.gz" -C "$task_src"
tar -xf "$task_src/libogg-1.3.5.tar.xz" -C "$task_src"
tar -xf "$task_src/libvorbis-1.3.7.tar.xz" -C "$task_src"
tar -xf "$task_src/x264.tar.gz" -C "$task_src"

echo "== Building x264"
pushd "$task_src/x264-31e19f92f00c7003fa115047ce50978bc98c3a0d" >/dev/null
./configure --prefix="$task_prefix" --host=aarch64-linux-android \
  --cross-prefix="$task_toolchain/bin/llvm-" --sysroot="$task_toolchain/sysroot" \
  --enable-static --enable-pic --disable-cli --disable-opencl \
  --extra-cflags="$CFLAGS" --extra-ldflags="$LDFLAGS"
make -j"$task_jobs"
make install
popd >/dev/null

echo "== Building libmp3lame"
pushd "$task_src/lame-3.100" >/dev/null
./configure --prefix="$task_prefix" --host=aarch64-linux-android \
  --disable-shared --enable-static --disable-frontend --disable-decoder \
  CC="$CC" AR="$AR" RANLIB="$RANLIB" STRIP="$STRIP" \
  CFLAGS="$CFLAGS" LDFLAGS="$LDFLAGS"
make -j"$task_jobs"
make install
popd >/dev/null

echo "== Building libogg"
pushd "$task_src/libogg-1.3.5" >/dev/null
./configure --prefix="$task_prefix" --host=aarch64-linux-android \
  --disable-shared --enable-static --disable-dependency-tracking \
  CC="$CC" AR="$AR" RANLIB="$RANLIB" STRIP="$STRIP" \
  CFLAGS="$CFLAGS" LDFLAGS="$LDFLAGS"
make -j"$task_jobs"
make install
popd >/dev/null

echo "== Building libvorbis"
pushd "$task_src/libvorbis-1.3.7" >/dev/null
./configure --prefix="$task_prefix" --host=aarch64-linux-android \
  --disable-shared --enable-static --disable-oggtest --with-ogg="$task_prefix" \
  CC="$CC" AR="$AR" RANLIB="$RANLIB" STRIP="$STRIP" \
  CFLAGS="$CFLAGS" LDFLAGS="$LDFLAGS"
make -j"$task_jobs"
make install
popd >/dev/null

echo "== Building libopus"
"$task_cmake" -S "$task_src/opus-1.5.2" -B "$task_build/opus" -G Ninja \
  -DCMAKE_MAKE_PROGRAM="$task_ninja" \
  -DCMAKE_TOOLCHAIN_FILE="$task_ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM="android-$task_api" \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$task_prefix" \
  -DOPUS_BUILD_SHARED_LIBRARY=OFF -DOPUS_BUILD_PROGRAMS=OFF \
  -DOPUS_BUILD_TESTING=OFF -DBUILD_TESTING=OFF \
  -DCMAKE_C_FLAGS="$CFLAGS" -DCMAKE_EXE_LINKER_FLAGS="$LDFLAGS"
"$task_cmake" --build "$task_build/opus" --parallel "$task_jobs"
"$task_cmake" --install "$task_build/opus"

echo "== Building FFmpeg"
pushd "$task_src/FFmpeg-n7.1.1" >/dev/null
./configure \
  --prefix="$task_prefix" \
  --target-os=android --arch=aarch64 --cpu=armv8-a \
  --enable-cross-compile \
  --cross-prefix="$task_toolchain/bin/llvm-" \
  --sysroot="$task_toolchain/sysroot" \
  --cc="$CC" --cxx="$CXX" --ar="$AR" --ranlib="$RANLIB" \
  --strip="$STRIP" --nm="$NM" \
  --pkg-config=pkg-config --pkg-config-flags=--static \
  --enable-shared --disable-static \
  --enable-gpl --enable-pic --enable-small \
  --disable-doc --disable-debug --disable-programs \
  --disable-autodetect --disable-everything \
  --enable-ffmpeg --enable-ffprobe --disable-ffplay \
  --disable-avdevice --disable-postproc --disable-network \
  --enable-zlib \
  --enable-libx264 --enable-libmp3lame --enable-libopus --enable-libvorbis \
  --enable-protocol=file,pipe,concat \
  --enable-demuxer=mov,matroska,mp3,aac,ogg,flac,wav,image2,image2pipe,concat,ffmetadata,image_webp_pipe,image_png_pipe,image_jpeg_pipe,gif,h264,hevc,mpegts,avi,flv,pcm_f32le,ass,srt,webvtt \
  --enable-muxer=mp4,ipod,mov,matroska,webm,avi,mp3,adts,ogg,opus,flac,wav,image2,mjpeg,null,pcm_f32le,pcm_s16le,pcm_s24le,srt,webvtt,ass \
  --enable-decoder=h264,hevc,mpeg4,vp8,vp9,av1,aac,mp3,opus,vorbis,flac,alac,pcm_s16le,pcm_s24le,pcm_f32le,pcm_s16be,mjpeg,png,webp,bmp,gif,movtext,subrip,webvtt,ass,ssa \
  --enable-encoder=libx264,aac,libmp3lame,libopus,libvorbis,flac,alac,pcm_s16le,pcm_s24le,pcm_f32le,mjpeg,png,movtext,subrip,webvtt,ass,ssa \
  --enable-parser=h264,hevc,mpeg4video,vp8,vp9,av1,aac,mpegaudio,opus,vorbis,flac,png,mjpeg,bmp,webp \
  --enable-bsf=aac_adtstoasc,h264_mp4toannexb,hevc_mp4toannexb,mov2textsub,text2movsub,vp9_superframe,extract_extradata,setts,null \
  --enable-filter=scale,format,crop,transpose,setsar,setdar,fps,pad,null,anull,aresample,atrim,trim,setpts,asetpts,volume,channelmap,pan,concat,select,aformat \
  --extra-cflags="-I$task_prefix/include $CFLAGS" \
  --extra-ldflags="-L$task_prefix/lib $LDFLAGS" \
  --extra-libs="-lm"

# Configure hanya memberi peringatan bila nama komponen salah ketik. Pastikan
# semua komponen yang dipakai yt-dlp, klip status, dan karaoke benar-benar aktif.
assert_components() {
  local missing=0 component
  for component in "$@"; do
    if ! grep -q "^#define CONFIG_${component} 1$" config.h config_components.h; then
      echo "Komponen FFmpeg tidak aktif: $component" >&2
      missing=1
    fi
  done
  return "$missing"
}
assert_components \
  FFMPEG FFPROBE \
  LIBX264_ENCODER LIBMP3LAME_ENCODER LIBOPUS_ENCODER LIBVORBIS_ENCODER \
  AAC_ENCODER AAC_DECODER FLAC_ENCODER FLAC_DECODER ALAC_ENCODER ALAC_DECODER \
  MOVTEXT_ENCODER MOVTEXT_DECODER SUBRIP_ENCODER SUBRIP_DECODER \
  WEBVTT_ENCODER WEBVTT_DECODER \
  H264_DECODER HEVC_DECODER MPEG4_DECODER VP8_DECODER VP9_DECODER AV1_DECODER \
  MP3_DECODER OPUS_DECODER VORBIS_DECODER MJPEG_ENCODER MJPEG_DECODER \
  PNG_ENCODER PNG_DECODER WEBP_DECODER GIF_DECODER \
  PCM_F32LE_MUXER PCM_F32LE_DEMUXER PCM_S16LE_MUXER PCM_S24LE_MUXER \
  MOV_MUXER MP4_MUXER IPOD_MUXER MATROSKA_MUXER WEBM_MUXER AVI_MUXER MP3_MUXER \
  ADTS_MUXER OGG_MUXER OPUS_MUXER FLAC_MUXER WAV_MUXER IMAGE2_MUXER \
  MOV_DEMUXER MATROSKA_DEMUXER MP3_DEMUXER AAC_DEMUXER OGG_DEMUXER \
  FLAC_DEMUXER WAV_DEMUXER IMAGE2_DEMUXER FFMETADATA_DEMUXER CONCAT_DEMUXER GIF_DEMUXER \
  SCALE_FILTER ARESAMPLE_FILTER FORMAT_FILTER CONCAT_FILTER SETPTS_FILTER \
  AAC_ADTSTOASC_BSF H264_MP4TOANNEXB_BSF HEVC_MP4TOANNEXB_BSF \
  FILE_PROTOCOL PIPE_PROTOCOL CONCAT_PROTOCOL

make -j"$task_jobs"
make install
popd >/dev/null

echo "== Stripping and packaging"
find "$task_prefix/lib" -maxdepth 1 -type f -name 'libav*.so.*' -exec "$STRIP" --strip-unneeded {} +
find "$task_prefix/lib" -maxdepth 1 -type f -name 'libsw*.so.*' -exec "$STRIP" --strip-unneeded {} +
"$STRIP" --strip-unneeded "$task_prefix/bin/ffmpeg" "$task_prefix/bin/ffprobe"
python3 "$task_root/scripts/package_slim_ffmpeg.py" \
  --upstream "$task_work/ffmpeg-0.18.1.aar" \
  --prefix "$task_prefix" \
  --output "$task_aar"
test -s "$task_aar"
echo "$task_expected" > "$task_stamp"
sha256sum "$task_aar"
stat -c '%s %n' "$task_aar"
