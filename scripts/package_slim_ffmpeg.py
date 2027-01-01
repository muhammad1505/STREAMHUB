#!/usr/bin/env python3
"""Package a minimal arm64-v8a FFmpeg build into the youtubedl-android AAR.

The upstream AAR ships a full Termux FFmpeg build: every codec, every filter,
GnuTLS, SSH, ZMQ, and dozens of unused shared libraries. STREAMHUB only needs a
small, fixed set of local post-processing operations, so the build script
compiles FFmpeg with those components and this script swaps only the
arm64-v8a payload. Other ABIs stay byte-identical to upstream.

The generated payload keeps the layout expected by com.yausername.ffmpeg:
  jni/arm64-v8a/libffmpeg.so       PIE ffmpeg executable
  jni/arm64-v8a/libffprobe.so      PIE ffprobe executable
  jni/arm64-v8a/libffmpeg.zip.so   usr/lib shared libraries and soname links
"""
import argparse
import io
import os
import struct
import sys
import zipfile
from pathlib import Path

ABI = "arm64-v8a"
FFMPEG_ENTRY = f"jni/{ABI}/libffmpeg.so"
FFPROBE_ENTRY = f"jni/{ABI}/libffprobe.so"
PAYLOAD_ENTRY = f"jni/{ABI}/libffmpeg.zip.so"
PAYLOAD_PREFIX = "usr/lib/"
FFMPEG_LIB_PREFIXES = ("libav", "libsw", "libx264", "libmp3lame", "libopus", "libvorbis", "libogg")
SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so",
    "libstdc++.so", "libunwind.so", "libOpenSLES.so", "libmediandk.so",
    "libnativewindow.so", "libjnigraphics.so", "libc++_shared.so",
}
FORBIDDEN_LIBS = {"libavdevice.so.61", "libpostproc.so.58"}


def parse_elf(data):
    """Return the fields needed to audit an arm64 ELF shared object/executable."""
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise ValueError("expected a little-endian 64-bit ELF")
    e_type = struct.unpack_from("<H", data, 16)[0]
    phoff = struct.unpack_from("<Q", data, 32)[0]
    phentsize, phnum = struct.unpack_from("<HH", data, 54)
    loads = []
    dynamic = None
    has_interp = False
    for index in range(phnum):
        start = phoff + index * phentsize
        kind = struct.unpack_from("<I", data, start)[0]
        if kind == 1:
            offset = struct.unpack_from("<Q", data, start + 8)[0]
            address = struct.unpack_from("<Q", data, start + 16)[0]
            filesz = struct.unpack_from("<Q", data, start + 32)[0]
            align = struct.unpack_from("<Q", data, start + 48)[0]
            loads.append((offset, address, filesz, align))
        elif kind == 2:
            dynamic = (struct.unpack_from("<Q", data, start + 8)[0],
                       struct.unpack_from("<Q", data, start + 32)[0])
        elif kind == 3:
            has_interp = True
    needed = []
    soname = None
    if dynamic is not None:
        entries = []
        for index in range(dynamic[1] // 16):
            start = dynamic[0] + index * 16
            entries.append(struct.unpack_from("<qQ", data, start))
        strtab = next((value for tag, value in entries if tag == 5), None)
        if strtab is not None:
            strtab_offset = None
            for offset, address, filesz, _ in loads:
                if address <= strtab < address + filesz:
                    strtab_offset = offset + (strtab - address)
                    break
            if strtab_offset is None:
                raise ValueError("dynamic string table is outside PT_LOAD")
            for tag, value in entries:
                if tag not in (1, 14):
                    continue
                end = data.index(b"\0", strtab_offset + value)
                text = data[strtab_offset + value:end].decode("ascii")
                if tag == 1:
                    needed.append(text)
                else:
                    soname = text
    return {
        "type": e_type,
        "loads": loads,
        "has_interp": has_interp,
        "needed": needed,
        "soname": soname,
    }


def aligned_16k(info):
    return all(align >= 16384 and (offset - address) % 16384 == 0
               for offset, address, _, align in info["loads"])


def payload_zip(prefix):
    """Build the nested usr/lib ZIP from an installed FFmpeg prefix."""
    libdir = Path(prefix) / "lib"
    libraries = sorted(path for path in libdir.iterdir()
                       if path.name.startswith(("libav", "libsw")))
    if not libraries:
        raise SystemExit(f"no FFmpeg shared libraries found in {libdir}")
    forbidden = [path.name for path in libraries
                 if path.name.startswith(("libavdevice", "libpostproc"))]
    if forbidden:
        raise SystemExit(f"unexpected FFmpeg libraries: {forbidden}")
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        directory = zipfile.ZipInfo(PAYLOAD_PREFIX, date_time=(1980, 2, 1, 0, 0, 0))
        directory.create_system = 3
        directory.external_attr = (0o40700 << 16) | 0x10
        archive.writestr(directory, b"")
        for path in libraries:
            name = PAYLOAD_PREFIX + path.name
            info = zipfile.ZipInfo(name, date_time=(1980, 2, 1, 0, 0, 0))
            info.create_system = 3
            if path.is_symlink():
                info.external_attr = 0o120777 << 16
                info.compress_type = zipfile.ZIP_STORED
                archive.writestr(info, os.readlink(path))
            else:
                info.external_attr = 0o100700 << 16
                info.compress_type = zipfile.ZIP_DEFLATED
                archive.writestr(info, path.read_bytes())
    return output.getvalue(), [path.name for path in libraries]


def audit_payload(data, ffmpeg, ffprobe):
    """Fail on missing dependencies, non-PIE executables, or non-16 KB segments."""
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        names = set(archive.namelist())
        infos = {}
        for name in names:
            if not (name.endswith(".so") or ".so." in name):
                continue
            entry = archive.read(name)
            if entry[:4] == b"\x7fELF":
                infos[name] = parse_elf(entry)
    for name, info in infos.items():
        if not aligned_16k(info):
            raise SystemExit(f"{name}: PT_LOAD is not 16 KB aligned")
    sonames = {info["soname"] for info in infos.values() if info["soname"]}
    for name, info in infos.items():
        for needed in info["needed"]:
            if needed in FORBIDDEN_LIBS:
                raise SystemExit(f"{name}: forbidden dependency {needed}")
            if needed.startswith(FFMPEG_LIB_PREFIXES) and needed not in sonames:
                raise SystemExit(f"{name}: missing payload dependency {needed}")
            if needed not in SYSTEM_LIBS and not needed.startswith(FFMPEG_LIB_PREFIXES):
                raise SystemExit(f"{name}: unexpected dependency {needed}")
    for label, executable in (("ffmpeg", ffmpeg), ("ffprobe", ffprobe)):
        info = parse_elf(executable)
        if info["type"] != 3 or not info["has_interp"]:
            raise SystemExit(f"{label}: executable is not position independent")
        if not aligned_16k(info):
            raise SystemExit(f"{label}: executable is not 16 KB aligned")
        for needed in info["needed"]:
            if needed in FORBIDDEN_LIBS:
                raise SystemExit(f"{label}: forbidden dependency {needed}")
            if needed.startswith(FFMPEG_LIB_PREFIXES) and needed not in sonames:
                raise SystemExit(f"{label}: missing payload dependency {needed}")
            if needed not in SYSTEM_LIBS and not needed.startswith(FFMPEG_LIB_PREFIXES):
                raise SystemExit(f"{label}: unexpected dependency {needed}")
    return sorted(sonames)


def patch_aar(upstream, payload, ffmpeg, ffprobe):
    """Replace only the arm64-v8a FFmpeg entries, preserving everything else."""
    replacements = {
        PAYLOAD_ENTRY: (payload, zipfile.ZIP_DEFLATED),
        FFMPEG_ENTRY: (ffmpeg, zipfile.ZIP_DEFLATED),
        FFPROBE_ENTRY: (ffprobe, zipfile.ZIP_DEFLATED),
    }
    output = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(upstream)) as source:
        entries = [(source.getinfo(name), source.read(name)) for name in source.namelist()]
        comment = source.comment
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as target:
        target.comment = comment
        for info, data in entries:
            if info.filename in replacements:
                replacement, compression = replacements[info.filename]
                info = zipfile.ZipInfo(info.filename, date_time=info.date_time)
                info.create_system = 3
                info.external_attr = 0o100700 << 16
                info.compress_type = compression
                data = replacement
            target.writestr(info, data)
    return output.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True,
                        help="upstream ffmpeg-0.18.1.aar")
    parser.add_argument("--prefix", type=Path, required=True,
                        help="installed minimal FFmpeg prefix")
    parser.add_argument("--output", type=Path, required=True,
                        help="patched AAR output")
    args = parser.parse_args()

    ffmpeg = (args.prefix / "bin" / "ffmpeg").read_bytes()
    ffprobe = (args.prefix / "bin" / "ffprobe").read_bytes()
    payload, libraries = payload_zip(args.prefix)
    sonames = audit_payload(payload, ffmpeg, ffprobe)

    upstream = args.upstream.read_bytes()
    patched = patch_aar(upstream, payload, ffmpeg, ffprobe)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(patched)
    print(f"FFmpeg payload: {len(payload)} bytes, {len(libraries)} entries, "
          f"{len(sonames)} sonames")
    print(f"Executables: ffmpeg {len(ffmpeg)} bytes, ffprobe {len(ffprobe)} bytes")
    print(f"AAR: {len(upstream)} -> {len(patched)} bytes -> {args.output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
