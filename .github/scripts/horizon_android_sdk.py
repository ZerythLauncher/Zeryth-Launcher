#!/usr/bin/env python3
"""Horizon native mods on Android, as Rust libraries of their own (Zeryth).

    python3 horizon_android_sdk.py stage <root> <commit>
    python3 horizon_android_sdk.py prepare <root>
    python3 horizon_android_sdk.py build <root> <out> [--profile fast] [--abi arm64-v8a]
    python3 horizon_android_sdk.py mods <root> <out> MOD.hmod... [--profile fast] [--abi arm64-v8a] [--check]

`stage` runs Horizon's own staging pass (crates/horizon-stage: `#[point]` replacement slots on the game's
functions, internals public, build data points.json/internals.json/loops.json/functions.json with the commit
in their header) over a disposable checkout already carrying the Zeryth Android patch, keeping the
unstaged copy in `<root>/.unstaged` (what a mixin build copies game functions out of). It also keeps the host
tools a mixin build needs in `<root>/target/horizon-tools/` (horizon-stage, horizon-android-patch,
horizon-mixins).

`prepare` rewrites the staged workspace for the multi-library build the way tools/prebuilt_game.py rewrites
its staged copy for the desktop SDK: the mod API closure, a few engine crates (DYLIB_EXTRAS) and one small
anchor dylib (`native-mods-build/_anchor`) become `rlib` and `dylib`, and `dylib_order` chains them so each
dylib links every earlier one: only the anchor statically carries std (build-std builds std as an rlib) and no
two dylibs of a link share a statically included crate. The entry cdylib (horizon-game) links every dylib of
the chain. `native-mods-build/*` joins the workspace members and an empty placeholder keeps the glob matching
a package.

`build` compiles the Android engine for one ABI (cargo ndk, `-Zbuild-std=std,panic_unwind`,
`-C prefer-dynamic`, `-Z has-thread-local=yes`, the shared `libhz_emutls.so`) and collects the entry library
(`libhorizon.so`) and its whole non-system DT_NEEDED closure, stripped, into OUT.

`mods` builds native `.hmod` packages beside that engine in the same Cargo build, with the same flags,
features and std, so the game's libraries are the ones the APK ships and only the mods compile. OUT gets
`native-mods.json`, each `lib<id>.so`, and each mod's package in `horizon-native-mods/<id>/` (the layout the
Android engine loads from `--game-dir`: horizon_game::main -> horizon_mod_host::main_with_folder +
HORIZON_NATIVE_ROOT). Mods with `[native]` mixin/module/bridge/loop rows are refused until the patch path
is ported (E_MIXIN_UNSUPPORTED).
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tomllib
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Android targets this script builds. arm64-v8a is the only ABI Horizon runs on.
TARGETS = {"arm64-v8a": "aarch64-linux-android"}
NDK_PIN = "28.2.13676358"
MIN_SDK = 26
ABI = "arm64-v8a"
PROFILES = ("fast", "release")

# Mod packages join the workspace here (a glob, kept matching by a placeholder package).
MODS_DIR = "native-mods-build"

# The mod API closure's roots (`tools/prebuilt_game.py` API_ROOTS).
API_ROOTS = ("horizon-mod-api", "horizon-mod-points")
# The game's own crates that also become dylibs beside the API closure (mixin mods and their patch crates
# link the game crates dynamically). With the API closure roots and the anchor they form the dylib set that
# `prepare` chains in `dylib_order`: each dylib links every earlier one as a dependency, so a dylib root
# never links two dylibs that statically include the same crate ("cannot satisfy dependencies so `X` only
# shows up once").
DYLIB_EXTRAS = frozenset(("horizon-client", "horizon-mod-package", "horizon-guest-stack", "horizon-theme",
                          "horizon-mod-wasm", "horizon-mod-host"))
# The entry library (the NativeActivity cdylib): never a dylib.
ENTRY = "horizon-game"
# The one small dylib every other dylib of the Android build links dynamically (always first in the chain).
ANCHOR = "horizon-dylib-anchor"
ANCHOR_DIR = "_anchor"

# The NDK / entry flags, as Starling's packaging/android/build_apk.py:
#   * every LOAD segment aligned for 16 KB pages (Android 15 devices),
#   * a BuildId for native tombstones,
#   * the pinned toolchain's Android target keeps thread_locals in pthread keys (bionic gives 128), so std
#     is built from rust-src with emulated TLS (`-Z has-thread-local=yes`, `-Zbuild-std=std,panic_unwind`),
#     and the emulated TLS runtime is one shared libhz_emutls.so beside the NDK's builtins archive (every
#     library's hidden copy of the runtime would hand out colliding slots).
PAGE_FLAGS = "-C link-arg=-Wl,-z,max-page-size=16384"
BUILD_ID_FLAGS = "-C link-arg=-Wl,--build-id=sha1"
TLS_FLAGS = "-Z has-thread-local=yes"
BUILD_STD = "-Zbuild-std=std,panic_unwind"
EMUTLS_SONAME = "libhz_emutls.so"
# The dylibs of the engine (the API closure and the anchor): their SONAME is libhz_<crate>.so (and the
# collector ships them under that name), so they never replace Starling's libmod_api.so & co in jniLibs.
API_DYLIB_CRATES = ("mod_api", "mod_vocab", "mod_points", "horizon_core", "horizon_simd",
                    "horizon_mod_runtime", "horizon_guest_stack", "horizon_mod_package", "horizon_client",
                    "horizon_mod_wasm", "horizon_mod_host", "horizon_theme", "horizon_dylib_anchor")
PREFER_DYNAMIC = "-C prefer-dynamic"

# The mod's own crate name as a Rust library name (the API route's `crate_name`).
IDENT = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
MOD_ID = re.compile(r"[a-z0-9][a-z0-9_]{0,63}")
SHA256 = re.compile(r"[0-9a-f]{64}")
LIBRARY = re.compile(r"lib[A-Za-z0-9_]{1,64}\.so")
SIDES = {"both": "Both", "client": "Client", "server": "Server"}
HOOKS = re.compile(r"#\[\s*(?:[A-Za-z_][A-Za-z0-9_]*\s*::\s*)?horizon_mod\s*(?:\]|[\s(])")
HOOKS_TOKEN = re.compile(r"\bmod_api\b")
FORBID = re.compile(r"#!\[\s*forbid\s*\(([^\]]*?)\)\s*\]")

# What the mod's own package can split into a crate: a path dependency inside it.
SKIPPED_TOP_KEYS = ("workspace", "patch", "replace", "profile", "dev-dependencies", "dev_dependencies")
DEP_KEYS = ("version", "features", "default-features", "optional", "package", "path")


def run(command, **kwargs) -> str:
    print("+", " ".join(map(str, command)), flush=True)
    done = subprocess.run([str(part) for part in command], text=True, capture_output=True, **kwargs)
    if done.returncode != 0:
        print(done.stdout, end="")
        print(done.stderr, end="", file=sys.stderr)
        raise SystemExit(f"failed ({done.returncode}): {' '.join(map(str, command))}")
    return done.stdout


def run_stream(command, **kwargs) -> subprocess.CompletedProcess:
    print("+", " ".join(map(str, command)), flush=True)
    return subprocess.run([str(part) for part in command], text=True, **kwargs)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def git_head(root: Path) -> str:
    done = subprocess.run(["git", "rev-parse", "HEAD"], cwd=root, text=True, capture_output=True)
    if done.returncode != 0 or not done.stdout.strip():
        sys.exit(f"{root} has no git HEAD; set HORIZON_GAME_BUILD_ID")
    return done.stdout.strip()


def build_identity(root: Path) -> tuple[str, str]:
    """(commit, rustc release): what horizon-mod-host's build.rs bakes in and every mod's identity names."""
    commit = (os.environ.get("HORIZON_GAME_BUILD_ID") or "").strip() or git_head(root)
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        sys.exit(f"Not a Horizon build id: {commit!r}")
    verbose = run(["rustc", "-vV"])
    release = next((line.removeprefix("release: ") for line in verbose.splitlines()
                    if line.startswith("release: ")), None)
    if not release:
        sys.exit("rustc -vV has no release line")
    return commit, release


def ndk_dir() -> Path:
    candidates = [os.environ.get("ANDROID_NDK_HOME"), os.environ.get("ANDROID_NDK_ROOT")]
    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if home:
        candidates.append(str(Path(home) / "ndk" / NDK_PIN))
        candidates.append(str(Path(home) / "ndk"))
    for candidate in candidates:
        if candidate and (Path(candidate) / "toolchains" / "llvm").is_dir():
            return Path(candidate)
    sys.exit("horizon_android_sdk: no Android NDK (set ANDROID_NDK_HOME or ANDROID_HOME)")


def ndk_tool(ndk: Path, name: str) -> Path:
    host = "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"
    path = ndk / "toolchains" / "llvm" / "prebuilt" / host / "bin" / name
    if not path.is_file():
        sys.exit(f"horizon_android_sdk: no {name} in {ndk}")
    return path


def host_tools_dir(ndk: Path) -> Path:
    return ndk / "toolchains" / "llvm" / "prebuilt" / ("darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64")


def clang_builtins(ndk: Path, abi: str) -> Path:
    """The NDK's compiler runtime for `abi`, whose `emutls.c` is LLVM's emulated TLS (`__emutls_get_address`)."""
    arch = TARGETS[abi].split("-")[0]
    folder = host_tools_dir(ndk) / "lib" / "clang"
    found = sorted(folder.glob(f"*/lib/linux/libclang_rt.builtins-{arch}-android.a"))
    if not found:
        sys.exit(f"horizon_android_sdk: no libclang_rt.builtins-{arch}-android.a under {folder}")
    path = found[-1]
    if " " in str(path):
        sys.exit(f"horizon_android_sdk: {path} has a space, which RUSTFLAGS would split: move the NDK")
    return path


def emutls_shared(root: Path, ndk: Path, abi: str) -> Path:
    """`libhz_emutls.so`: the emulated TLS runtime as one shared library for the whole multi-library game."""
    archive = clang_builtins(ndk, abi)
    folder = root / "target" / TARGETS[abi] / "emutls"
    folder.mkdir(parents=True, exist_ok=True)
    ar = ndk_tool(ndk, "llvm-ar")
    members = [name for name in run([ar, "t", archive]).split() if "emutls" in name]
    if len(members) != 1:
        sys.exit(f"horizon_android_sdk: expected one emutls object in {archive}, found {members}")
    library = folder / EMUTLS_SONAME
    object_file = folder / members[0]
    if not object_file.is_file():
        run([ar, "x", archive, members[0]], cwd=folder)
    compiler = f"{TARGETS[abi]}{MIN_SDK}-clang"
    run([ndk_tool(ndk, compiler), "-shared", "-o", library, object_file,
         f"-Wl,-soname,{EMUTLS_SONAME}", "-Wl,-z,max-page-size=16384", "-Wl,--build-id=sha1"])
    return library


def rustflags(root: Path, ndk: Path, abi: str) -> str:
    emutls = emutls_shared(root, ndk, abi)
    archive = clang_builtins(ndk, abi)
    if " " in str(root) or " " in str(archive):
        sys.exit("horizon_android_sdk: a space in the checkout or NDK path, which RUSTFLAGS would split")
    return " ".join([
        PREFER_DYNAMIC, PAGE_FLAGS, BUILD_ID_FLAGS, TLS_FLAGS,
        f"-C link-arg={emutls}", f"-C link-arg={archive}",
    ])


def rustc_wrapper(root: Path) -> Path:
    """A RUSTC_WRAPPER giving the engine's dylibs (API_DYLIB_CRATES) SONAME libhz_<crate>.so and running
    sccache under it when the CI has it. Cargo offers no per-crate link argument, and the soname is what
    the linker records in DT_NEEDED (the engine library's and every mod's)."""
    path = root / "target" / "hz-rustc"
    path.parent.mkdir(parents=True, exist_ok=True)
    crates = " ".join(API_DYLIB_CRATES)
    path.write_text(
        "#!/bin/sh\n"
        "# Zeryth Android SDK: SONAME libhz_<crate>.so for the engine's dylibs, then sccache/rustc.\n"
        'real="$1"; shift\n'
        'crate=""; dylib=0; prev=""\n'
        'for a in "$@"; do\n'
        '  if [ "$prev" = "--crate-name" ]; then crate="$a"; fi\n'
        '  if [ "$prev" = "--crate-type" ] && [ "$a" = "dylib" ]; then dylib=1; fi\n'
        '  if [ "$prev" = "--crate-type" ] && [ "$a" = "cdylib" ]; then dylib=0; fi\n'
        '  prev="$a"\n'
        'done\n'
        'case " ' + crates + ' " in\n'
        '  *" $crate "*) if [ "$dylib" = 1 ] && [ -n "$crate" ]; then\n'
        '      set -- "$@" -C "link-arg=-Wl,-soname,libhz_${crate}.so"\n'
        '    fi ;;\n'
        'esac\n'
        'if command -v sccache >/dev/null 2>&1 && [ -n "${SCCACHE_PATH:-}" ]; then\n'
        '  exec sccache "$real" "$@"\n'
        'fi\n'
        'exec "$real" "$@"\n'
    )
    path.chmod(0o755)
    return path


def cargo_env(root: Path, ndk: Path, abi: str, commit: str, extra=None) -> dict:
    env = {key: value for key, value in os.environ.items() if key != "CARGO_ENCODED_RUSTFLAGS"}
    env.update({
        "ANDROID_HOME": os.environ.get("ANDROID_HOME") or env.get("ANDROID_HOME") or str(ndk.parent.parent),
        "ANDROID_NDK_HOME": str(ndk),
        # Incremental compilation is part of a profile and of every symbol hash: off everywhere, so a
        # library built beside any copy of this game build loads in the APK.
        "CARGO_INCREMENTAL": "0",
        "RUSTC_BOOTSTRAP": "1",
        "RUSTFLAGS": rustflags(root, ndk, abi),
        "HORIZON_GAME_BUILD_ID": commit,
        "RUSTC_WRAPPER": str(rustc_wrapper(root)),
    })
    if extra:
        env.update(extra)
    sysroot = run(["rustc", "--print", "sysroot"], env=env).strip()
    if not (Path(sysroot) / "lib" / "rustlib" / "src" / "rust" / "library").is_dir():
        sys.exit("horizon_android_sdk: the Rust toolchain has no rust-src, which the std build needs "
                 "(rustup component add rust-src)")
    return env


# --- stage -----------------------------------------------------------------

# The mixins tool pin (mixins_tool::REV): where horizon-mixins (the mod compiler's mixin patcher) comes from.
MIXINS_REV = "4b21053b491513f3991272cca1898e39889de06c"
MIXINS_URL = f"https://codeload.github.com/horizon-rust/horizon-mixins/tar.gz/{MIXINS_REV}"


def host_cargo_env(target_dir: Path, bootstrap: bool = True) -> dict:
    """Host (non-Android) cargo env: no Android RUSTFLAGS, sccache's RUSTC_WRAPPER kept when inherited."""
    env = {**os.environ, "CARGO_TARGET_DIR": str(target_dir)}
    if bootstrap:
        env["RUSTC_BOOTSTRAP"] = "1"
    env.pop("RUSTFLAGS", None)
    env.pop("CARGO_ENCODED_RUSTFLAGS", None)
    return env


def download(url: str, into: Path) -> None:
    """Fetch `url` into `into`, retrying 3 times with a 120 s timeout."""
    last = None
    for attempt in range(1, 4):
        try:
            print(f"stage: downloading {url} (attempt {attempt}/3)", flush=True)
            with urllib.request.urlopen(url, timeout=120) as response, into.open("wb") as file:
                shutil.copyfileobj(response, file)
            return
        except OSError as error:
            last = error
            print(f"stage: download failed: {error}", flush=True)
    sys.exit(f"stage: could not download {url}: {last}")


def safe_extract(archive: tarfile.TarFile, into: Path) -> None:
    """Extract `archive` under `into`, refusing members whose name is absolute or climbs out."""
    base = into.resolve()
    into.mkdir(parents=True, exist_ok=True)
    for member in archive.getmembers():
        name = member.name
        target = (into / name).resolve()
        if name.startswith(("/", "\\")) or ".." in Path(name).parts or not target.is_relative_to(base):
            sys.exit(f"stage: refusing unsafe tar member {name!r}")
    try:
        archive.extractall(into, filter="data")
    except TypeError:  # Python < 3.12 has no extraction filters.
        archive.extractall(into)


def mixins_tool(root: Path, tools: Path, kept: Path) -> Path:
    """`<root>/target/horizon-tools/horizon-mixins`: the pinned mixins tool (or HORIZON_MIXINS_TOOL)."""
    dest = kept / "horizon-mixins"
    if dest.is_file():
        print(f"stage: {dest} already exists, skipping the mixins tool build", flush=True)
        return dest
    given = os.environ.get("HORIZON_MIXINS_TOOL")
    if given and Path(given).is_file():
        shutil.copy2(given, dest)
        print(f"stage: copied horizon-mixins from {given}", flush=True)
        return dest
    archive = tools / "mixins-src.tar.gz"
    extracted = tools / "mixins-src"
    mixins_root = tools / "mixins-root"
    mixins_build = tools / "mixins-build"
    for leftover in (archive, extracted, mixins_root, mixins_build):
        if leftover.is_dir():
            shutil.rmtree(leftover)
        elif leftover.exists():
            leftover.unlink()
    download(MIXINS_URL, archive)
    with tarfile.open(archive, "r:gz") as tar:
        safe_extract(tar, extracted)
    tops = [entry for entry in extracted.iterdir() if entry.is_dir()]
    if len(tops) != 1:
        sys.exit(f"stage: expected one folder in the mixins archive, found {[t.name for t in tops]}")
    top = tops[0]
    cli = top / "crates" / "horizon-mixins-cli"
    if not (cli / "Cargo.toml").is_file():
        sys.exit("stage: the mixins source has no crates/horizon-mixins-cli")
    print(f"stage: building horizon-mixins {MIXINS_REV[:10]} (host)", flush=True)
    env = {**os.environ, "CARGO_TARGET_DIR": str(mixins_build)}
    env.pop("RUSTFLAGS", None)
    env.pop("CARGO_ENCODED_RUSTFLAGS", None)
    run(["cargo", "install", "--locked", "--path", str(cli), "--root", str(mixins_root)], cwd=top, env=env)
    built = mixins_root / "bin" / "horizon-mixins"
    if not built.is_file():
        sys.exit(f"stage: no horizon-mixins at {built}")
    shutil.copy2(built, dest)
    for leftover in (archive, extracted, mixins_root, mixins_build):
        if leftover.is_dir():
            shutil.rmtree(leftover, ignore_errors=True)
        elif leftover.exists():
            leftover.unlink()
    print(f"stage: horizon-mixins built from {MIXINS_REV[:10]} in {dest}", flush=True)
    return dest


def stage(root: Path, commit: str) -> None:
    """Horizon's staging pass over the patched checkout, keeping the unstaged copy in `.unstaged`."""
    root = root.resolve()
    if (root / "functions.json").is_file():
        sys.exit(f"stage: {root} is already staged")
    tools = root / "target" / "host-tools"
    kept = root / "target" / "horizon-tools"
    print("stage: building horizon-stage (host)", flush=True)
    run(["cargo", "build", "--release", "-q", "-p", "horizon-stage", "--bin", "horizon-stage"],
        cwd=root, env=host_cargo_env(tools))
    tool = tools / "release" / "horizon-stage"
    if not tool.is_file():
        sys.exit(f"stage: no horizon-stage at {tool}")
    unstaged = root / ".unstaged"
    if unstaged.exists():
        shutil.rmtree(unstaged)
    print("stage: keeping the unstaged source in .unstaged", flush=True)
    shutil.copytree(root, unstaged, symlinks=True, ignore=shutil.ignore_patterns(
        ".git", "target", ".unstaged", MODS_DIR))
    print(f"stage: horizon-stage {root} points.json internals.json {commit}", flush=True)
    done = subprocess.run([str(tool), str(root), str(root / "points.json"), str(root / "internals.json"), commit],
                          cwd=root, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    print(done.stdout, end="", flush=True)
    if done.returncode != 0:
        sys.exit(f"stage: horizon-stage failed ({done.returncode})")
    for name in ("points.json", "internals.json", "loops.json", "functions.json"):
        if not (root / name).is_file():
            sys.exit(f"stage: horizon-stage wrote no {name}")
    print("stage: building horizon-android-patch (host)", flush=True)
    run(["cargo", "build", "--release", "-q", "-p", "horizon-android-patch", "--bin", "horizon-android-patch"],
        cwd=root, env=host_cargo_env(tools))
    patch_tool = tools / "release" / "horizon-android-patch"
    if not patch_tool.is_file():
        sys.exit(f"stage: no horizon-android-patch at {patch_tool}")
    kept.mkdir(parents=True, exist_ok=True)
    for name, built in (("horizon-stage", tool), ("horizon-android-patch", patch_tool)):
        shutil.copy2(built, kept / name)
        print(f"stage: kept {name} in {kept}", flush=True)
    mixins_tool(root, tools, kept)
    # The kept tool binaries stay (a mixin build may run them again); their build folder goes.
    shutil.rmtree(tools)
    print(f"stage: tools in {kept}: " + ", ".join(sorted(p.name for p in kept.iterdir() if p.is_file())), flush=True)
    print(f"stage: staged source in {root} (.unstaged beside it)", flush=True)


# --- prepare ---------------------------------------------------------------

def metadata(root: Path) -> dict:
    done = run(["cargo", "metadata", "--format-version", "1"], cwd=root)
    return json.loads(done)


def api_closure(meta: dict, roots=API_ROOTS) -> set[str]:
    """The package IDs an API-only mod's build reads: `roots` and their normal dependencies. A proc macro is
    a leaf, since its own dependencies are inside its library (`tools/prebuilt_game.py::api_closure`)."""
    packages = {package["id"]: package for package in meta["packages"]}
    nodes = {node["id"]: node for node in meta["resolve"]["nodes"]}
    pending = [package["id"] for package in meta["packages"] if package["name"] in roots]
    closure = set()
    while pending:
        package_id = pending.pop()
        if package_id in closure:
            continue
        closure.add(package_id)
        if any("proc-macro" in target["kind"] for target in packages[package_id]["targets"]):
            continue
        pending.extend(dependency["pkg"] for dependency in nodes[package_id]["deps"]
                       if any(kind["kind"] is None for kind in dependency["dep_kinds"]))
    return closure


LIB_KINDS = frozenset(("lib", "rlib", "dylib", "cdylib", "staticlib"))


def lib_target_or_none(package: dict) -> dict | None:
    """The package's [lib] target (`kind` ["lib"], ["cdylib"], ["rlib", "dylib"], ...), if it has one."""
    for target in package["targets"]:
        kinds = target["kind"]
        if kinds and all(kind in LIB_KINDS for kind in kinds):
            return target
    return None


def dylib_manifests(meta: dict, root: Path) -> list[tuple[dict, Path, Path]]:
    """(package, manifest, crate root) of the crates that become Rust dylibs beside the entry library."""
    closure = api_closure(meta)
    found = {}
    for package in meta["packages"]:
        if (package["id"] not in closure and package["name"] not in DYLIB_EXTRAS
                and package["name"] != ANCHOR):
            continue
        if package["name"] == ENTRY:
            continue
        lib = lib_target_or_none(package)
        if lib is None:
            continue
        manifest = Path(package["manifest_path"]).resolve()
        if not manifest.is_relative_to(root):
            continue  # Registry dependencies are owned by Cargo, not rewritten.
        found[manifest] = (package, manifest, Path(lib["src_path"]).resolve())
    return [found[manifest] for manifest in sorted(found)]


def validate_toml(text: str, manifest: Path, root: Path) -> None:
    try:
        tomllib.loads(text)
    except tomllib.TOMLDecodeError as error:
        try:
            name = manifest.relative_to(root)
        except ValueError:
            name = manifest
        sys.exit(f"prepare: edited {name} is not valid TOML: {error}")


CRATE_TYPE = re.compile(r"^(\s*)crate-type\s*=\s*\[[^\]]*\]\s*$", re.M)


def set_dylib_crate_type(manifest: Path, relative: Path, root: Path | None = None) -> bool:
    """`[lib] crate-type = ["rlib", "dylib"]` in `manifest`: whether it changed."""
    text = manifest.read_text(encoding="utf-8")
    data = tomllib.loads(text)
    lib = data.get("lib") or {}
    wanted = ["rlib", "dylib"]
    if lib.get("crate-type") == wanted:
        return False
    matches = list(CRATE_TYPE.finditer(text))
    if matches:
        text = CRATE_TYPE.sub(lambda match: match.group(1) + 'crate-type = ["rlib", "dylib"]', text, count=1)
    elif re.search(r"(?m)^\[lib\]\s*$", text):
        text = re.sub(r"(?m)^\[lib\]\s*$", '[lib]\ncrate-type = ["rlib", "dylib"]', text, count=1)
    else:
        text = text.rstrip("\n") + '\n\n[lib]\ncrate-type = ["rlib", "dylib"]\n'
    validate_toml(text, manifest, root or manifest.parent)
    manifest.write_text(text, encoding="utf-8")
    print(f"prepare: {relative}: crate-type = [\"rlib\", \"dylib\"]", flush=True)
    return True


def lib_target(package: dict) -> dict:
    target = lib_target_or_none(package)
    if target is None:
        sys.exit(f"prepare: package {package['name']} has no lib target")
    return target


def dylib_order(meta: dict, packages) -> list[str]:
    """The dylib packages in a deterministic topological order (dependencies first), the anchor first.

    Edges are the crates' normal dependencies inside the dylib set (Kahn's algorithm, ties by package name),
    so every dylib can link every earlier one and no crate is statically carried by two dylibs of a link."""
    ids = {package["name"]: package["id"] for package in meta["packages"]}
    package_names = {package["id"]: package["name"] for package in meta["packages"]}
    nodes = {node["id"]: node for node in meta["resolve"]["nodes"]}
    names = sorted({package["name"] if isinstance(package, dict) else package for package in packages})
    names = [name for name in names if name != ANCHOR]
    remaining = {name: set() for name in names}
    for name in names:
        node = nodes.get(ids.get(name))
        if node is None:
            continue
        for dependency in node["deps"]:
            if not any(kind["kind"] is None for kind in dependency["dep_kinds"]):
                continue
            target = package_names.get(dependency["pkg"])
            if target in remaining and target != name:
                remaining[name].add(target)
    order = []
    while remaining:
        ready = sorted(name for name, deps in remaining.items() if not deps)
        if not ready:
            raise ValueError(f"dylib dependency cycle among: {', '.join(sorted(remaining))}")
        name = ready[0]
        order.append(name)
        del remaining[name]
        for deps in remaining.values():
            deps.discard(name)
    return [ANCHOR, *order]


ANCHOR_LIB = "horizon_dylib_anchor"


def placeholder(root: Path) -> None:
    """An empty package in the mods' folder: Cargo takes a members glob that matches nothing for a path."""
    folder = root / MODS_DIR / "_placeholder"
    (folder / "src").mkdir(parents=True, exist_ok=True)
    (folder / "Cargo.toml").write_text(
        '[package]\nname = "horizon-native-mods-placeholder"\nversion = "0.0.0"\nedition = "2024"\npublish = false\n')
    (folder / "src" / "lib.rs").write_text("//! Keeps the workspace's native-mods-build/* glob matching a package.\n")


def anchor(root: Path) -> Path:
    """One small dylib every other dylib of the Android build links dynamically (used below): only ONE dylib
    in a multi-dylib link may statically carry std (build-std builds std as an rlib), and every other dylib
    that links it dynamically only names it as dynamic. Without one anchor, two leaf dylibs in one crate's
    dependency list both statically carry std and rustc refuses with "cannot satisfy dependencies so `std`
    only shows up twice"."""
    folder = root / MODS_DIR / ANCHOR_DIR
    (folder / "src").mkdir(parents=True, exist_ok=True)
    (folder / "Cargo.toml").write_text(
        '[package]\nname = "horizon-dylib-anchor"\nversion = "0.0.0"\nedition = "2024"\npublish = false\n\n'
        '[lib]\ncrate-type = ["rlib", "dylib"]\n')
    (folder / "src" / "lib.rs").write_text(
        "//! The one dylib every other Horizon dylib links dynamically, so only it statically carries std.\n"
        "pub fn anchor() {}\n")
    return folder


def top_level_dependency_key(text: str, name: str) -> str | None:
    """The `[dependencies]` key the manifest uses for package `name`, if any."""
    data = tomllib.loads(text)
    deps = data.get("dependencies") or {}
    if not isinstance(deps, dict):
        return None
    for key, spec in deps.items():
        package = spec.get("package", key) if isinstance(spec, dict) else key
        if package == name:
            return key
    return None


def dependency_extern(text: str, name: str, libname: str) -> str | None:
    """Extern crate name a top-level dependency on package `name` gives (its key when renamed), if declared."""
    data = tomllib.loads(text)
    deps = data.get("dependencies") or {}
    if not isinstance(deps, dict):
        return None
    for key, spec in deps.items():
        if isinstance(spec, dict):
            if spec.get("package", key) != name:
                continue
            return key.replace("-", "_") if "package" in spec else libname
        if key == name:
            return libname
    return None


def dependency_alias(data, name: str) -> str | None:
    """Another dependency table's key for package `name` (Cargo refuses the same package under two names)."""
    if isinstance(data, dict):
        for key, value in data.items():
            if key in ("dependencies", "dev-dependencies", "build-dependencies") and isinstance(value, dict):
                for dep_key, spec in value.items():
                    if isinstance(spec, dict) and spec.get("package") == name and dep_key != name:
                        return dep_key
            found = dependency_alias(value, name)
            if found is not None:
                return found
    return None


def add_dependency(text: str, name: str, relative: str, alias: str | None = None) -> tuple[str, bool]:
    """Add a dependency on package `name` to `[dependencies]` (under `alias` when Cargo needs it): (text, changed)."""
    if top_level_dependency_key(text, name) is not None:
        return text, False
    if alias is None:
        line = f'{name} = {{ path = "{relative}", default-features = false }}\n'
    else:
        line = f'{alias} = {{ package = "{name}", path = "{relative}", default-features = false }}\n'
    header = re.search(r"(?m)^\[dependencies\][ \t]*$", text)
    if header is None:
        return text.rstrip("\n") + "\n\n[dependencies]\n" + line, True
    end = header.end()
    if end < len(text) and text[end] == "\n":
        end += 1
    else:
        line = "\n" + line
    return text[:end] + line + text[end:], True


def add_extern_crate(text: str, libname: str) -> tuple[str, bool]:
    """Append `extern crate <libname> as _;` with an idempotent marker: (text, changed)."""
    line = f"extern crate {libname} as _;"
    if line in text:
        return text, False
    addition = f"// Zeryth Android: links {libname}.\n{line}\n"
    prefix = text.rstrip("\n")
    return (prefix + "\n\n" + addition) if prefix else addition, True


def link_package(root: Path, manifest: Path, source: Path, name: str, directory: Path, libname: str) -> bool:
    """`manifest` depends on package `name` (dylib at `directory`) and `source` links it: whether either changed."""
    text = manifest.read_text(encoding="utf-8")
    extern_name = dependency_extern(text, name, libname)
    changed_manifest = False
    if extern_name is None:
        alias = dependency_alias(tomllib.loads(text), name)
        relative = os.path.relpath(directory, manifest.parent).replace("\\", "/")
        new_text, changed_manifest = add_dependency(text, name, relative, alias)
        if changed_manifest:
            validate_toml(new_text, manifest, root)
            manifest.write_text(new_text, encoding="utf-8")
            print(f"prepare: {manifest.relative_to(root)}: depends on {name}", flush=True)
            extern_name = dependency_extern(new_text, name, libname)
    if extern_name is None:
        sys.exit(f"prepare: {manifest.relative_to(root)} declares no dependency on {name}")
    source_text = source.read_text(encoding="utf-8")
    new_source, changed_source = add_extern_crate(source_text, extern_name)
    if changed_source:
        source.write_text(new_source, encoding="utf-8")
        print(f"prepare: {source.relative_to(root)}: links {extern_name}", flush=True)
    return changed_manifest or changed_source


def prepare(root: Path) -> None:
    root = root.resolve()
    meta = metadata(root)
    anchor(root)
    manifests = dylib_manifests(meta, root)
    packages = [package for package, _, _ in manifests]
    by_name = {}
    for package, manifest, source in manifests:
        by_name[package["name"]] = (manifest, source, lib_target(package)["name"])
    try:
        order = dylib_order(meta, packages)
    except ValueError as error:
        sys.exit(f"prepare: {error}")
    print("prepare: dylib order: " + " -> ".join(order), flush=True)
    changed = set()
    for package, manifest, source in manifests:
        if set_dylib_crate_type(manifest, manifest.relative_to(root), root):
            changed.add(manifest)
    # Chain: every dylib depends on and links each earlier dylib of the order (the anchor is always first).
    for index, name in enumerate(order):
        if name == ANCHOR:
            continue
        if name not in by_name:
            sys.exit(f"prepare: dylib package {name} has no lib manifest")
        manifest, source, _libname = by_name[name]
        for prev in order[:index]:
            if prev == ANCHOR:
                prev_dir, prev_lib = root / MODS_DIR / ANCHOR_DIR, ANCHOR_LIB
            else:
                if prev not in by_name:
                    sys.exit(f"prepare: dylib package {prev} has no lib manifest")
                prev_dir, prev_lib = by_name[prev][0].parent, by_name[prev][2]
            if link_package(root, manifest, source, prev, prev_dir, prev_lib):
                changed.add(manifest)
    # The entry cdylib links every dylib of the order too (horizon-game is not one of them).
    entry = next((package for package in meta["packages"] if package["name"] == ENTRY), None)
    if entry is None:
        sys.exit(f"prepare: the workspace has no {ENTRY} package")
    entry_manifest = Path(entry["manifest_path"]).resolve()
    entry_source = Path(lib_target(entry)["src_path"]).resolve()
    for name in order:
        if name == ANCHOR:
            directory, libname = root / MODS_DIR / ANCHOR_DIR, ANCHOR_LIB
        else:
            if name not in by_name:
                sys.exit(f"prepare: dylib package {name} has no lib manifest")
            directory, libname = by_name[name][0].parent, by_name[name][2]
        if link_package(root, entry_manifest, entry_source, name, directory, libname):
            changed.add(entry_manifest)
    print(f"prepare: {len(changed)} manifest(s) rewritten, {len(order)} dylib(s) chained from {ANCHOR}", flush=True)
    workspace = root / "Cargo.toml"
    text = workspace.read_text(encoding="utf-8")
    if f'"{MODS_DIR}/*"' not in text:
        if text.count("members = [\n") != 1:
            sys.exit("prepare: Cargo.toml has no single `members = [` to add the mods' folder to")
        workspace.write_text(text.replace("members = [\n", f'members = [\n    "{MODS_DIR}/*",\n', 1), encoding="utf-8")
        print(f'prepare: workspace members gain "{MODS_DIR}/*"', flush=True)
    placeholder(root)


# --- engine build ----------------------------------------------------------

SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libaaudio.so", "libmediandk.so",
    "libOpenSLES.so", "libz.so", "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so",
    "libvulkan.so", "libjnigraphics.so", "libnativewindow.so", "libc++_shared.so", "libsync.so",
    "libamidi.so", "libstdc++.so",
}


def readelf_needed(readelf: Path, path: Path) -> list[str]:
    text = subprocess.run([str(readelf), "-d", str(path)], check=True, text=True, capture_output=True).stdout
    return re.findall(r"\(NEEDED\)\s+Shared library: \[(.+?)\]", text)


def ensure_features(env: dict) -> None:
    """cargo-ndk, from PATH (CI installs it; the base caches its cargo home)."""
    if shutil.which("cargo-ndk", path=env.get("PATH")) is None:
        sys.exit("horizon_android_sdk: no cargo-ndk on PATH (cargo install cargo-ndk --version 4.1.2)")


def cargo_ndk_build(root: Path, env: dict, abi: str, profile: str, packages: list[str], check=False) -> None:
    ensure_features(env)
    command = [
        "cargo", "ndk", "-t", abi, "--platform", MIN_SDK,
        "check" if check else "build", BUILD_STD, "--profile", profile, "--lib",
        "--no-default-features", "--features", "horizon-game/system-allocator",
        *(flag for package in packages for flag in ("-p", package)),
        *(["--verbose"] if os.environ.get("HORIZON_SDK_VERBOSE") else []),
    ]
    done = run_stream(command, cwd=root, env=env)
    if done.returncode != 0:
        sys.exit(done.returncode)


def find_built(root: Path, abi: str, profile: str, names: list[str]) -> Path:
    triple = TARGETS[abi]
    base = root / "target" / triple / profile
    for name in names:
        for candidate in (base / name, base / "deps" / name):
            if candidate.is_file():
                return candidate
        found = sorted((base / "deps").glob(name.replace(".so", "-*.so"))) if (base / "deps").is_dir() else []
        if found:
            return found[0]
    sys.exit(f"horizon_android_sdk: none of {names} under {base}")


def build(root: Path, out: Path, profile: str, abi: str) -> None:
    root, out = root.resolve(), out.resolve()
    if profile not in PROFILES:
        sys.exit(f"Not a profile: {profile}")
    if abi not in TARGETS:
        sys.exit(f"Not an ABI: {abi}")
    commit, _release = build_identity(root)
    ndk = ndk_dir()
    env = cargo_env(root, ndk, abi, commit)
    cargo_ndk_build(root, env, abi, profile, [ENTRY])
    built = find_built(root, abi, profile, ["libhorizon.so"])
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    strip = ndk_tool(ndk, "llvm-strip")
    readelf = ndk_tool(ndk, "llvm-readelf")
    run([strip, "--strip-unneeded", "-o", out / "libhorizon.so", built])
    triple = TARGETS[abi]
    folders = (root / "target" / triple / profile / "deps", root / "target" / triple / profile,
               root / "target" / triple / "emutls")
    sonames: dict[str, Path] = {}

    def by_soname(name: str) -> Path | None:
        if not sonames:
            for folder in folders:
                if not folder.is_dir():
                    continue
                for candidate in sorted(folder.glob("*.so")):
                    if candidate.name == "libhorizon.so":
                        continue
                    try:
                        text = subprocess.run([str(readelf), "-d", str(candidate)], text=True,
                                              capture_output=True).stdout
                    except OSError:
                        continue
                    match = re.search(r"\(SONAME\)\s+Library soname: \[(.+?)\]", text)
                    if match:
                        sonames.setdefault(match.group(1), candidate)
        return sonames.get(name)

    copied: list[str] = []
    pending = [built]
    seen = {"libhorizon.so"}
    while pending:
        source = pending.pop()
        for name in readelf_needed(readelf, source):
            if name in seen or name in SYSTEM_LIBS:
                continue
            found = next((folder / name for folder in folders if (folder / name).is_file()), None)
            if found is None:
                found = by_soname(name)
            if found is None:
                if name == EMUTLS_SONAME:
                    sys.exit(f"horizon_android_sdk: {name} was not built")
                sys.exit(f"horizon_android_sdk: needed library {name} (from {source.name}) not found under target/{triple}")
            seen.add(name)
            run([strip, "--strip-unneeded", "-o", out / name, found])
            copied.append(name)
            pending.append(found)
    if EMUTLS_SONAME not in seen:
        emutls = root / "target" / triple / "emutls" / EMUTLS_SONAME
        if emutls.is_file():
            shutil.copy2(emutls, out / EMUTLS_SONAME)
    names = ["libhorizon.so", *sorted(copied)]
    if EMUTLS_SONAME not in names and (out / EMUTLS_SONAME).is_file():
        names.append(EMUTLS_SONAME)
    print("build: " + ", ".join(names), flush=True)
    (out / "libraries.txt").write_text("\n".join(names) + "\n")
    for name in names:
        print(f"  {name}: {sha256(out / name)} {(out / name).stat().st_size} bytes", flush=True)


# --- mods ------------------------------------------------------------------

class Refused(Exception):
    """A package the build refuses, with the reason the player reads."""


def unpack(path: Path, into: Path) -> None:
    """The package's files under `into`, refusing any name that would leave it."""
    into.mkdir(parents=True, exist_ok=True)
    try:
        archive = zipfile.ZipFile(path)
    except zipfile.BadZipFile:
        raise Refused("is not a .hmod") from None
    with archive:
        for info in archive.infolist():
            name = info.filename
            parts = Path(name).parts
            if info.is_dir() or not name or name.startswith(("/", "\\")) or ".." in parts or ":" in name:
                continue
            target = into / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(info))


def crate_ident(manifest: dict) -> str:
    """The mod's library name (`api::Project::crate_name`): its [lib] name, else its package name."""
    lib = manifest.get("lib") or {}
    name = lib.get("name") or str((manifest.get("package") or {}).get("name") or "").replace("-", "_")
    if IDENT.fullmatch(name):
        return name
    cleaned = re.sub(r"[^A-Za-z0-9_]", "_", name).lstrip("_")
    return "m_" + cleaned if cleaned else "m_mod"


def lib_path(manifest: dict) -> str:
    lib = manifest.get("lib") or {}
    path = lib.get("path") or "src/lib.rs"
    if not isinstance(path, str) or path.startswith("/") or ".." in Path(path).parts:
        raise Refused("has an invalid [lib] path")
    return path


def hooks_module(work: Path, lib_root: Path) -> str:
    """Where `#[mod_api::horizon_mod]` puts `hooks()`: the module of the file that has the attribute."""
    src = work / "src"
    files = sorted(src.rglob("*.rs")) if src.is_dir() else []
    if lib_root not in files and lib_root.is_file():
        files.insert(0, lib_root)
    for file in files:
        text = file.read_text(encoding="utf-8", errors="replace")
        if not HOOKS.search(text):
            continue
        if file.resolve() == lib_root.resolve():
            return "crate::hooks"
        try:
            relative = file.resolve().relative_to(src.resolve())
        except ValueError:
            return "crate::hooks"
        module = list(relative.with_suffix("").parts)
        if file.name == "mod.rs":
            module = module[:-1]
        elif module and module[-1] == "lib":
            module = module[:-1]
        return "::".join(["crate", *module, "hooks"]) if module else "crate::hooks"
    return "crate::hooks"


def sdk_dep(spec, name: str, package: str, root: Path, work: Path) -> str:
    """One SDK dependency as this workspace's crate path: `E_SDK_SOURCE` unless the pinned path form."""
    if isinstance(spec, str):
        raise Refused(f"E_SDK_SOURCE: {name}: the SDK is named by path, not {spec!r}")
    if not isinstance(spec, dict) or not isinstance(spec.get("path"), str):
        raise Refused(f"E_SDK_SOURCE: {name}: the SDK must be named by its path `.horizon/sdk/api/crates/{package}`")
    expected = f".horizon/sdk/api/crates/{package}"
    if spec["path"].replace("\\", "/").rstrip("/") != expected:
        raise Refused(f"E_SDK_SOURCE: {name}: the path must be \"{expected}\"")
    if spec.get("features"):
        raise Refused(f"E_NATIVE_FEATURES: {name}: features on an SDK dependency")
    if package == "horizon-client":
        raise Refused("E_GAME_DEPENDENCY: it depends on horizon-client")
    if package == "horizon-internals":
        raise Refused("uses horizon-internals, which this compiler does not build yet")
    target = root / "crates" / package
    if package not in API_ROOTS and not (target / "Cargo.toml").is_file():
        raise Refused(f"E_SDK_SOURCE: {name}: {package} is not a crate of this game build")
    if not (target / "Cargo.toml").is_file():
        raise Refused(f"E_SDK_SOURCE: {name}: {package} is not in this game's crates")
    rel = os.path.relpath(target, work).replace("\\", "/")
    fields = [f'path = "{rel}"']
    if spec.get("optional"):
        fields.append("optional = true")
    return f'{name} = {{ {", ".join(fields)} }}'


def own_crate(work: Path, name: str, spec: dict) -> Path:
    path = (work / spec["path"]).resolve()
    if not path.is_relative_to(work.resolve()) or not (path / "Cargo.toml").is_file():
        raise Refused(f"E_OWN_CRATE: dependency {name} holds no crate inside the package at {spec['path']}")
    return path


def rewrite_own(work: Path, root: Path, cargo: dict) -> None:
    """The mod's own path crates: their SDK dependency becomes this workspace's crate path too."""
    pending = [(work, name, spec) for name, spec in (cargo.get("dependencies") or {}).items()
               if isinstance(spec, dict) and "path" in spec and not is_sdk(name, spec)]
    seen = set()
    while pending:
        at, name, spec = pending.pop()
        path = own_crate(at, name, spec)
        if path in seen:
            continue
        seen.add(path)
        manifest = path / "Cargo.toml"
        text = manifest.read_text(encoding="utf-8")
        data = tomllib.loads(text)
        for dep_name, dep in (data.get("dependencies") or {}).items():
            if isinstance(dep, dict) and "path" in dep and is_sdk(dep_name, dep):
                package = dep.get("package", dep_name)
                target = root / "crates" / package
                if not (target / "Cargo.toml").is_file():
                    raise Refused(f"E_SDK_SOURCE: {dep_name}: {package} is not in this game's crates")
                rel = os.path.relpath(target, path).replace("\\", "/")
                pattern = re.compile(r'(?m)^(\s*' + re.escape(dep_name) + r'\s*=\s*\{[^}\n]*?path\s*=\s*)"[^"]*"')
                if pattern.search(text):
                    text = pattern.sub(lambda m: m.group(1) + f'"{rel}"', text, count=1)
                else:
                    raise Refused(f"E_SDK_SOURCE: {dep_name}: the SDK dependency is not written where this build reads it")
            elif isinstance(dep, dict) and "path" in dep and not is_sdk(dep_name, dep):
                pending.append((path, dep_name, dep))
        if "features" in data and data["features"]:
            raise Refused(f"E_NATIVE_FEATURES: own crate {path.name} declares features")
        manifest.write_text(text, encoding="utf-8")


def is_sdk(name: str, spec) -> bool:
    if name.startswith("horizon-") or name in ("horizon-mod-api", "horizon-mod-points", "horizon-internals"):
        return True
    if isinstance(spec, dict) and str(spec.get("package", "")).startswith("horizon-"):
        return True
    return name == "mod_api" or name == "mod_vocab" or name == "mod_points"


def package_manifest(mod_id: str, version: str, crate: str, cargo: dict, work: Path, root: Path) -> str:
    package = cargo.get("package") or {}
    edition = str(package.get("edition") or "2024")
    if edition not in ("2015", "2018", "2021", "2024"):
        raise Refused(f"has an invalid edition {edition!r}")
    lib = cargo.get("lib") or {}
    path = lib_path(cargo)
    lines = ["[package]", f'name = "smod-{mod_id}"', 'version = "0.0.0"', f'edition = "{edition}"',
             "publish = false", "", "[lib]", f'name = "{crate}"', f'path = "{path}"',
             'crate-type = ["dylib"]', "", "[dependencies]"]
    for name, spec in (cargo.get("dependencies") or {}).items():
        package_name = spec.get("package", name) if isinstance(spec, dict) else name
        if is_sdk(name, spec):
            if name in ("mod_api", "mod_vocab", "mod_points") and not (isinstance(spec, dict) and spec.get("package")):
                raise Refused(f"E_SDK_SOURCE: {name}: write the SDK dependency as horizon-mod-api")
            lines.append(sdk_dep(spec, name, package_name, root, work))
        elif isinstance(spec, str):
            lines.append(f'{name} = "{spec}"')
        elif "path" in spec:
            if "git" in spec:
                raise Refused(f"E_GIT_DEPENDENCY: {name} is a git dependency")
            own = own_crate(work, name, spec)
            fields = [f'path = "{spec["path"]}"']
            for key in ("features", "default-features", "optional", "package"):
                if key in spec:
                    fields.append(f"{key} = {json.dumps(spec[key])}")
            lines.append(f'{name} = {{ {", ".join(fields)} }}')
        elif "git" in spec or "branch" in spec or "tag" in spec or "rev" in spec or spec.get("workspace"):
            raise Refused(f"E_GIT_DEPENDENCY: {name} is a git or workspace dependency")
        else:
            fields = ", ".join(f"{key} = {json.dumps(value)}" for key, value in spec.items()
                               if key in ("version", "features", "default-features", "optional", "package"))
            lines.append(f"{name} = {{ {fields} }}")
    return "\n".join(lines) + "\n"


def entry_source(template: str, mod_id: str, version: str, side: str, build: str, release: str, hooks: str,
                 api: str = "mod_api") -> str:
    rows = {
        "NATIVE_BUILD": f"{build} {mod_id} {version} {release}",
        "MOD_ENTRIES": f'"{mod_id}" => {hooks},',
        "BUILT_MODS": f'mod_api::__private::native::BuiltMod {{ id: "{mod_id}", version: "{version}", '
                      f"side: mod_api::Side::{side} }},",
        "MOD_SLOTS": "",
        "MOD_REDIRECTS": "",
    }
    entry = template
    for marker, value in rows.items():
        if f"/* {marker} */" not in entry:
            raise Refused(f"the entry template has no /* {marker} */ marker")
        entry = entry.replace(f"/* {marker} */", value)
    if api != "mod_api":
        entry = HOOKS_TOKEN.sub(api, entry)
    return entry


def stage_mod(path: Path, package_root: Path, build: str, release: str, template: str, out: Path) -> tuple[str, str, str, str]:
    """One `.hmod` into the workspace; returns (id, version, crate, identity)."""
    folder = out / "pkg" / path.stem
    if folder.exists():
        shutil.rmtree(folder)
    unpack(path, folder)
    manifest_file = folder / "horizon-mod.toml"
    if not manifest_file.is_file():
        raise Refused("has no horizon-mod.toml (not a native Horizon mod)")
    try:
        manifest = tomllib.loads(manifest_file.read_text(encoding="utf-8"))
    except tomllib.TOMLDecodeError as error:
        raise Refused(f"has an invalid horizon-mod.toml: {error}") from None
    native = manifest.get("native")
    if not isinstance(native, dict):
        raise Refused("is not a native mod (no [native] table)")
    mod_id = manifest.get("id")
    version = manifest.get("version")
    if not isinstance(mod_id, str) or not MOD_ID.fullmatch(mod_id):
        raise Refused(f"has an invalid id {mod_id!r}")
    if not isinstance(version, str) or not version:
        raise Refused("has no version")
    rows = sorted(key for key, value in native.items() if key not in ("game", "horizon", "mixins") and value)
    if rows:
        raise Refused("E_MIXIN_UNSUPPORTED: it has [native." + "], [native.".join(rows)
                      + "] rows, which this compiler does not build yet")
    if manifest.get("api") not in ("0.2", None):
        raise Refused(f"is made for mod API {manifest.get('api')}, not this game's 0.2")
    cargo_file = folder / "Cargo.toml"
    if not cargo_file.is_file():
        raise Refused("has no Cargo.toml")
    try:
        cargo = tomllib.loads(cargo_file.read_text(encoding="utf-8"))
    except tomllib.TOMLDecodeError as error:
        raise Refused(f"has an invalid Cargo.toml: {error}") from None
    for section in ("patch", "replace"):
        if cargo.get(section):
            raise Refused(f"has a [{section}] table, which a native mod may not")
    workspace = cargo.get("workspace")
    if workspace and set(workspace) - {"exclude", "resolver"}:
        raise Refused("has a [workspace] table beyond exclude/resolver")
    for section in ("features",):
        if cargo.get(section):
            raise Refused(f"E_NATIVE_FEATURES: it declares [{section}]")
    package = cargo.get("package") or {}
    if package.get("build") not in (None, False) or (folder / "build.rs").is_file():
        raise Refused("E_NATIVE_BUILD_SCRIPT: it has a build script")
    dependencies = cargo.get("dependencies") or {}
    api_alias = None
    for name, spec in dependencies.items():
        pkg = spec.get("package", name) if isinstance(spec, dict) else name
        if pkg == "horizon-mod-api":
            api_alias = None if name in ("horizon-mod-api", "mod_api") else name.replace("-", "_")
    if not any((s.get("package", n) if isinstance(s, dict) else n) == "horizon-mod-api"
               for n, s in dependencies.items()):
        raise Refused("E_NO_API: its Cargo.toml has no horizon-mod-api dependency")

    # The copy the workspace builds (the original stays in OUT/horizon-native-mods/<id>/).
    work = package_root / mod_id
    if work.exists():
        shutil.rmtree(work)
    shutil.copytree(folder, work, symlinks=False)
    crate = crate_ident(cargo)
    root = package_root.parent
    rewrite_own(work, root, cargo)
    (work / "Cargo.toml").write_text(package_manifest(mod_id, version, crate, cargo, work, root), encoding="utf-8")
    source = work / lib_path(cargo)
    if not source.is_file():
        raise Refused(f"has no crate root {lib_path(cargo)}")
    root_text = source.read_text(encoding="utf-8")
    forbidden = [match for match in FORBID.finditer(root_text)
                 if "unsafe_code" in [lint.strip() for lint in match.group(1).split(",")]]
    if forbidden:
        raise Refused("uses #![forbid(unsafe_code)], which the entry module cannot be added to")
    hooks = hooks_module(work, source)
    if api_alias:
        hooks = HOOKS_TOKEN.sub(api_alias, hooks)
    side = SIDES.get(str(manifest.get("side", "both")), "None")
    if side == "None":
        raise Refused(f"has an invalid side {manifest.get('side')!r}")
    entry = entry_source(template, mod_id, version, side, build, release, hooks, api_alias or "mod_api")
    entry_file = source.with_name("__horizon_entry.rs")
    entry_file.write_text(entry, encoding="utf-8")
    source.write_text(root_text + '\n#[allow(unsafe_code)]\n#[path = "__horizon_entry.rs"] mod __horizon_entry;\n',
                      encoding="utf-8")
    # The installed package the engine reads back at start: the original, untouched.
    install = out / "horizon-native-mods" / mod_id
    if install.exists():
        shutil.rmtree(install)
    shutil.copytree(folder, install, symlinks=False)
    identity = f"{build} {mod_id} {version} {release}"
    print(f"mods: staged {mod_id} {version} (crate {crate}, hooks {hooks}, side {side})", flush=True)
    return mod_id, version, crate, identity


def mods(root: Path, out: Path, packages: list[Path], profile: str, abi: str, check=False) -> None:
    root, out = root.resolve(), out.resolve()
    if profile not in PROFILES:
        sys.exit(f"Not a profile: {profile}")
    if abi not in TARGETS:
        sys.exit(f"Not an ABI: {abi}")
    if not (root / "functions.json").is_file() or not (root / ".unstaged").is_dir():
        sys.exit("mods: build from a staged base (run `stage` first)")
    if f'"{MODS_DIR}/*"' not in (root / "Cargo.toml").read_text(encoding="utf-8"):
        sys.exit("mods: run `prepare` first, before the engine's build")
    build, release = build_identity(root)
    template = (root / "crates" / "horizon-client" / "src" / "native_mod_entry.rs.template").read_text(encoding="utf-8")
    package_root = root / MODS_DIR
    for old in package_root.iterdir():
        if old.name not in ("_placeholder", ANCHOR_DIR):
            shutil.rmtree(old, ignore_errors=True)
    placeholder(root)
    if out.exists():
        shutil.rmtree(out)
    (out / "horizon-native-mods").mkdir(parents=True)
    staged, refused = [], {}
    for path in packages:
        before = {p.name for p in package_root.iterdir()}
        try:
            staged.append(stage_mod(path, package_root, build, release, template, out))
        except Refused as error:
            if not check:
                sys.exit(f"{path.name}: this mod {error}.")
            refused[path.name] = str(error)
            for left in [p for p in package_root.iterdir() if p.name not in before]:
                shutil.rmtree(left, ignore_errors=True)
    if not staged and not check:
        sys.exit("mods: nothing to build")
    ndk = ndk_dir()
    env = cargo_env(root, ndk, abi, build)
    names = [f"smod-{mod_id}" for mod_id, *_ in staged]
    if check:
        cargo_ndk_build(root, env, abi, profile, [ENTRY, *names], check=True)
        answer = {"packages": {mod_id: {"ok": True} for mod_id, *_ in staged}, "refused": refused}
        for name, why in refused.items():
            answer["packages"][name] = {"ok": False, "refused": why}
        (out / "check.json").write_text(json.dumps(answer, indent=1) + "\n")
        return
    cargo_ndk_build(root, env, abi, profile, [ENTRY, *names])
    strip = ndk_tool(ndk, "llvm-strip")
    records = []
    for mod_id, version, crate, identity in staged:
        built = find_built(root, abi, profile, [f"lib{crate}.so"])
        library = out / f"lib{mod_id}.so"
        run([strip, "--strip-unneeded", "-o", library, built])
        digest = sha256(library)
        records.append({"file": library.name, "sha256": digest, "kind": "mod", "mod": mod_id, "identity": identity})
        print(f"mods: {library.name}: {digest} {library.stat().st_size} bytes ({identity})", flush=True)
    (out / "native-mods.json").write_text(json.dumps({"libraries": records}, indent=2) + "\n")
    shutil.rmtree(out / "pkg", ignore_errors=True)
    print(f"mods: {', '.join(m for m, *_ in staged)} for {build[:10]} in {out}", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    one = sub.add_parser("stage")
    one.add_argument("root", type=Path)
    one.add_argument("commit")
    one = sub.add_parser("prepare")
    one.add_argument("root", type=Path)
    one = sub.add_parser("build")
    one.add_argument("root", type=Path)
    one.add_argument("out", type=Path)
    one.add_argument("--profile", default="fast")
    one.add_argument("--abi", default=ABI)
    # `mods OUT MOD.hmod...` runs from the checkout itself (mod-builds' base: cwd = the source root).
    one = sub.add_parser("mods")
    one.add_argument("out", type=Path)
    one.add_argument("packages", type=Path, nargs="+")
    one.add_argument("--root", type=Path, default=Path.cwd())
    one.add_argument("--profile", default="fast")
    one.add_argument("--abi", default=ABI)
    one.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.command == "stage":
        stage(args.root, args.commit)
    elif args.command == "prepare":
        prepare(args.root)
    elif args.command == "build":
        build(args.root, args.out, args.profile, args.abi)
    else:
        mods(args.root, args.out, [p.resolve() for p in args.packages], args.profile, args.abi, args.check)


if __name__ == "__main__":
    main()
