#!/usr/bin/env python3
"""Collect the staged Starling engine's other libraries into the APK's jniLibs.

Replicates rust_dylibs() from upstream's packaging/android/build_apk.py: with
-C prefer-dynamic (the arm64 release shape), the entry library
(libsunrise_android.so) keeps the game and the mod API in libraries of their
own, sitting in Cargo's deps folder (plus libemutls.so in the emutls folder).
Walk the DT_NEEDED closure from the entry library and copy each library
found, stripped (--strip-unneeded), into the output directory.

Usage: collect_engine_dylibs.py <built .so> <out dir> <NDK bin dir>
"""
import os
import re
import subprocess
import sys


def main() -> int:
    built, out, ndkbin = sys.argv[1:4]
    readelf = os.path.join(ndkbin, "llvm-readelf")
    strip = os.path.join(ndkbin, "llvm-strip")
    base = os.path.dirname(os.path.dirname(os.path.abspath(built)))
    folders = [os.path.join(base, "fast", "deps"), os.path.join(base, "emutls")]
    found, pending = {}, [built]
    while pending:
        needs = subprocess.check_output([readelf, "-d", pending.pop()], text=True)
        for name in re.findall(r"\(NEEDED\)\s+Shared library: \[(.+?)\]", needs):
            if name in found:
                continue
            src = next(
                (os.path.join(f, name) for f in folders if os.path.isfile(os.path.join(f, name))),
                None,
            )
            if src is None:
                continue
            subprocess.run([strip, "--strip-unneeded", "-o", os.path.join(out, name), src], check=True)
            found[name] = src
            pending.append(src)
    print("engine dylibs:", ", ".join(sorted(found)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
