#!/usr/bin/env python3
"""Collect the staged Starling engine's other libraries into the APK's jniLibs.

Replicates rust_dylibs() from upstream's packaging/android/build_apk.py: with
-C prefer-dynamic (the arm64 release shape), the entry library
(libsunrise_android.so) keeps the game and the mod API in libraries of their
own, somewhere under target/<triple>/ (Cargo's deps folder, the emutls
folder, ...; exact layout varies by cargo/cargo-ndk version). Walk the
DT_NEEDED closure from the entry library, find each library by filename or
by ELF SONAME anywhere in that tree, copy it stripped (--strip-unneeded, .rustc removed)
into the output directory, and fail if a needed non-system library is
nowhere to be found.

Usage: collect_engine_dylibs.py <built .so> <out dir> <NDK bin dir>
"""
import os
import re
import subprocess
import sys

SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
    "libaaudio.so", "libmediandk.so", "libOpenSLES.so", "libz.so",
    "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so",
    "libvulkan.so", "libjnigraphics.so", "libnativewindow.so",
    "libc++_shared.so", "libsync.so", "libamidi.so",
}


def needed_of(readelf, path):
    out = subprocess.check_output([readelf, "-d", path], text=True)
    return re.findall(r"\(NEEDED\)\s+Shared library: \[(.+?)\]", out)


def soname_of(readelf, path):
    try:
        out = subprocess.check_output([readelf, "-d", path], text=True, stderr=subprocess.DEVNULL)
    except subprocess.CalledProcessError:
        return None
    match = re.search(r"\(SONAME\)\s+Library soname: \[(.+?)\]", out)
    return match.group(1) if match else None


def strip_copy(strip, objcopy, src, dst):
    """Strips a shipped copy of a dylib, including the .rustc metadata section.

    llvm-strip --strip-unneeded keeps .rustc; llvm-objcopy removes it from the
    output copy only (the cached target/ build artifacts stay untouched).
    """
    subprocess.run([strip, "--strip-unneeded", "-o", dst, src], check=True)
    subprocess.run([objcopy, "--remove-section=.rustc", dst], check=True)


def main() -> int:
    built, out, ndkbin = sys.argv[1:4]
    readelf = os.path.join(ndkbin, "llvm-readelf")
    strip = os.path.join(ndkbin, "llvm-strip")
    objcopy = os.path.join(ndkbin, "llvm-objcopy")
    # <target>/<triple> is two levels above the built library (…/<triple>/fast/lib….so).
    triple_dir = os.path.dirname(os.path.dirname(os.path.abspath(built)))
    by_name, by_soname = {}, {}
    for root, _dirs, files in os.walk(triple_dir):
        for name in files:
            if name.endswith(".so"):
                path = os.path.join(root, name)
                by_name.setdefault(name, path)
                soname = soname_of(readelf, path)
                if soname:
                    by_soname.setdefault(soname, path)
    found, missing, pending = {}, set(), [built]
    while pending:
        for name in needed_of(readelf, pending.pop()):
            if name in found or name in SYSTEM_LIBS:
                continue
            src = by_name.get(name) or by_soname.get(name)
            if src is None:
                missing.add(name)
                continue
            strip_copy(strip, objcopy, src, os.path.join(out, name))
            found[name] = src
            pending.append(src)
    print("engine dylibs:", ", ".join(sorted(found)))
    if missing:
        print(f"error: needed libraries not found under {triple_dir}: {', '.join(sorted(missing))}", file=sys.stderr)
        return 1
    if not found:
        print("error: no engine libraries collected (prefer-dynamic build?)", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
