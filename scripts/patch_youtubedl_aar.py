#!/usr/bin/env python3
"""Patch the youtubedl-android library AAR before Gradle resolves it.

STREAMHUB always installs its own verified yt-dlp before YoutubeDL.init(), so
the library's bundled ``res/raw/ytdlp`` (3.1 MB) is never read. The bundled
Python ZIP also carries build-only artifacts (the static QuickJS archive, the
CPython test extension modules) and standard-library packages that neither
yt-dlp nor the engine imports (curses/readline REPL support, lib2to3, tutorial
and IDE packages). Removing them keeps every runtime module that yt-dlp uses.

The patched AAR is written to a local Maven repository so the original POM
continues to provide the library's transitive dependencies. Only the published
arm64-v8a payload is touched; other ABI payloads stay byte-identical.
"""
import argparse
import copy
import hashlib
import io
import shutil
import sys
import urllib.request
import zipfile
from pathlib import Path

GROUP = "io/github/junkfood02/youtubedl-android/library/0.18.1"
AAR_NAME = "library-0.18.1.aar"
POM_NAME = "library-0.18.1.pom"
AAR_URL = f"https://repo1.maven.org/maven2/{GROUP}/{AAR_NAME}"
POM_URL = f"https://repo1.maven.org/maven2/{GROUP}/{POM_NAME}"
AAR_SHA256 = "579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef"
POM_SHA256 = "98f5eb540b7ec22ddd73373a7e87149d0c490e0790cfeeb0343285a643d64690"
ENGINE_STUB = b'#!/usr/bin/env python3\nraise SystemExit("STREAMHUB engine is not installed")\n'
PYTHON_PAYLOAD = "jni/arm64-v8a/libpython.zip.so"
REMOVED_INNER = (
    "usr/lib/quickjs/libquickjs.a",
    # Modul ekstensi khusus test CPython.
    "usr/lib/python3.12/lib-dynload/_test",
    "usr/lib/python3.12/lib-dynload/_ctypes_test",
    # REPL interaktif: yt-dlp dan engine berjalan non-interaktif. site.py
    # mengimpor readline di dalam try/except ImportError.
    "usr/lib/python3.12/lib-dynload/_curses",
    "usr/lib/python3.12/lib-dynload/readline",
    "usr/lib/python3.12/curses/",
    "usr/lib/libreadline.so",
    "usr/lib/libncursesw.so",
    "usr/lib/libhistory.so",
    # Paket stdlib yang tidak diimpor yt-dlp: konversi kode 2to3, tutorial,
    # IDE, lingkungan virtual, dan server contoh.
    "usr/lib/python3.12/lib2to3/",
    "usr/lib/python3.12/turtledemo/",
    "usr/lib/python3.12/turtle.py",
    "usr/lib/python3.12/idlelib/",
    "usr/lib/python3.12/tkinter/",
    "usr/lib/python3.12/test/",
    "usr/lib/python3.12/venv/",
    "usr/lib/python3.12/ensurepip/",
    "usr/lib/python3.12/wsgiref/",
    "usr/lib/python3.12/xmlrpc/",
)
# Jangan pangkas multiprocessing atau unittest: concurrent.futures memakai
# multiprocessing, sedangkan doctest mengimpor unittest saat modul dimuat.


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def fetch(url, expected):
    with urllib.request.urlopen(url, timeout=120) as response:
        data = response.read()
    actual = sha256(data)
    if actual != expected:
        raise SystemExit(f"checksum mismatch for {url}: {actual}")
    return data


def copy_info(info, **changes):
    result = copy.copy(info)
    for key, value in changes.items():
        setattr(result, key, value)
    return result


def should_remove(name):
    return any(name == prefix or name.startswith(prefix) for prefix in REMOVED_INNER)


def patch_python_zip(data):
    """Drop build-only entries from libpython.zip.so and preserve symlinks."""
    with zipfile.ZipFile(io.BytesIO(data)) as source:
        entries = [(copy_info(info), source.read(info)) for info in source.infolist()]
        comment = source.comment
    output = io.BytesIO()
    removed = 0
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as target:
        target.comment = comment
        for info, payload in entries:
            if should_remove(info.filename):
                removed += len(payload)
                continue
            target.writestr(info, payload)
    return output.getvalue(), removed


def patch_aar(data):
    """Return the patched AAR bytes and the number of bytes removed."""
    with zipfile.ZipFile(io.BytesIO(data)) as source:
        entries = [(copy_info(info), source.read(info)) for info in source.infolist()]
        comment = source.comment
    output = io.BytesIO()
    removed = 0
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as target:
        target.comment = comment
        for info, payload in entries:
            if info.filename == "res/raw/ytdlp":
                removed += len(payload) - len(ENGINE_STUB)
                stub = copy_info(info, compress_type=zipfile.ZIP_DEFLATED)
                target.writestr(stub, ENGINE_STUB)
                continue
            if info.filename == PYTHON_PAYLOAD:
                payload, saved = patch_python_zip(payload)
                removed += saved
                info = copy_info(info, compress_type=zipfile.ZIP_DEFLATED)
            target.writestr(info, payload)
    return output.getvalue(), removed


def write_repository(output_dir, aar, pom):
    target = output_dir / GROUP
    target.mkdir(parents=True, exist_ok=True)
    (target / AAR_NAME).write_bytes(aar)
    (target / POM_NAME).write_bytes(pom)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", default="build/local-maven",
                        help="local Maven repository root (default: build/local-maven)")
    parser.add_argument("--cache-dir", default="build/youtubedl-aar",
                        help="directory for the verified upstream files")
    parser.add_argument("--skip-download", action="store_true",
                        help="reuse files already present in --cache-dir")
    args = parser.parse_args()

    cache = Path(args.cache_dir)
    cache.mkdir(parents=True, exist_ok=True)
    aar_path = cache / AAR_NAME
    pom_path = cache / POM_NAME
    if args.skip_download:
        aar = aar_path.read_bytes()
        pom = pom_path.read_bytes()
        if sha256(aar) != AAR_SHA256 or sha256(pom) != POM_SHA256:
            raise SystemExit("cached youtubedl-android files do not match the pinned checksums")
    else:
        aar = fetch(AAR_URL, AAR_SHA256)
        pom = fetch(POM_URL, POM_SHA256)
        aar_path.write_bytes(aar)
        pom_path.write_bytes(pom)

    patched, removed = patch_aar(aar)
    if len(patched) >= len(aar):
        raise SystemExit("patched AAR is not smaller than the upstream AAR")
    write_repository(Path(args.output_dir), patched, pom)
    print(f"Patched {AAR_NAME}: {len(aar)} -> {len(patched)} bytes "
          f"({removed} bytes of runtime payload removed)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
