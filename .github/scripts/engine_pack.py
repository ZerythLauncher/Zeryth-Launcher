#!/usr/bin/env python3
"""Package and publish the on-demand Starling/Horizon engine packs (Zeryth).

    engine_pack.py pack --kind starling|horizon --abi ABI --src DIR --output ZIP
                        --readelf llvm-readelf --patchelf patchelf
                        --build ID --source-offer URL --license NAME
    engine_pack.py resources --version 26.4.1 --src DIR --output ZIP
                             --build ID --source-offer URL --license NAME
    engine_pack.py manifest --old OLD.json --dist DIR --repo OWNER/REPO --tag TAG --output manifest.json

`pack` zips an engine closure (its .so files, plus Horizon's shared
horizon-wasm-std.wasm member), writes load-order.txt in DT_NEEDED dependency
order with the entry library last, and writes a JSON sidecar with its size,
SHA-256, library list and source/license information.
`resources` does the same for a prepared Horizon resources tree and records the
SHA-1 of its asset-index.json. `manifest` merges the sidecars into the manifest
the launcher downloads; packs never bake into the APK.
"""
import argparse
import datetime
import hashlib
import json
import pathlib
import re
import shutil
import subprocess
import sys
import zipfile

NEEDED = re.compile(r"\(NEEDED\)\s+Shared library: \[(.+?)\]")
ENTRY = {"starling": "libsunrise_android.so", "horizon": "libhorizon.so"}
WASM_STD = "horizon-wasm-std.wasm"
LIBRARY = re.compile(r"[A-Za-z0-9_+.-]+\.so")
VERSION = re.compile(r"[A-Za-z0-9._-]+")


def sha256_file(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def sha1_file(path: pathlib.Path) -> str:
    digest = hashlib.sha1()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def parse_needed(text: str) -> list[str]:
    return NEEDED.findall(text)


def read_needed(readelf: str, path: pathlib.Path) -> list[str]:
    done = subprocess.run([readelf, "-d", str(path)], text=True, capture_output=True)
    if done.returncode != 0:
        raise SystemExit(f"engine_pack: readelf failed for {path}: {done.stderr.strip()}")
    return parse_needed(done.stdout)


def order_libraries(dependencies: dict[str, set[str]]) -> list[str]:
    """Dependencies-first deterministic topological order; raises on a cycle."""
    remaining = {name: set(deps) for name, deps in dependencies.items()}
    order: list[str] = []
    while remaining:
        ready = sorted(name for name, deps in remaining.items() if not deps)
        if not ready:
            raise ValueError(f"DT_NEEDED dependency cycle among: {', '.join(sorted(remaining))}")
        name = ready[0]
        order.append(name)
        del remaining[name]
        for deps in remaining.values():
            deps.discard(name)
    return order


def deterministic_zip(output: pathlib.Path, files: list[tuple[str, pathlib.Path | bytes]]) -> None:
    """Writes a zip with fixed metadata so identical inputs have identical SHA-256."""
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for name, source in files:
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            with archive.open(info, "w") as destination:
                if isinstance(source, bytes):
                    destination.write(source)
                else:
                    with source.open("rb") as input_file:
                        shutil.copyfileobj(input_file, destination, 1 << 20)


def write_sidecar(output: pathlib.Path, metadata: dict) -> pathlib.Path:
    sidecar = output.with_name(output.name + ".json")
    sidecar.write_text(json.dumps(metadata, indent=2, sort_keys=True) + "\n")
    return sidecar


def patch_runpath(patchelf: str, libraries: list[pathlib.Path]) -> None:
    """Adds DT_RUNPATH=$ORIGIN so Android's linker resolves sibling engine libs.

    The engine pack lives in filesDir; the app's classloader namespace does not
    search that directory, but bionic honours a library's own DT_RUNPATH under
    permitted /data paths. Without it System.load() of the entry library cannot
    resolve its DT_NEEDED libraries from the extracted pack.
    """
    for library in libraries:
        done = subprocess.run([patchelf, "--set-rpath", "$ORIGIN", str(library)],
                              text=True, capture_output=True)
        if done.returncode != 0:
            raise SystemExit(f"engine_pack: patchelf failed for {library}: {done.stderr.strip()}")


def pack_engine(kind: str, abi: str, src: pathlib.Path, output: pathlib.Path,
                readelf: str, build: str, source_offer: str, license_name: str,
                patchelf: str | None = None) -> pathlib.Path:
    if kind not in ENTRY:
        raise SystemExit(f"engine_pack: unknown engine {kind}")
    libs = sorted(path.name for path in src.iterdir()
                  if path.is_file() and path.name.endswith(".so") and LIBRARY.fullmatch(path.name))
    if ENTRY[kind] not in libs:
        raise SystemExit(f"engine_pack: {ENTRY[kind]} missing from {src}")
    local = set(libs)
    dependencies = {}
    for name in libs:
        needed = read_needed(readelf, src / name)
        dependencies[name] = {needed_name for needed_name in needed
                              if needed_name in local and needed_name != name}
    try:
        order = order_libraries(dependencies)
    except ValueError as error:
        raise SystemExit(f"engine_pack: {error}") from None
    entry = ENTRY[kind]
    if order[-1] != entry:
        order.remove(entry)
        order.append(entry)
    if patchelf:
        patch_runpath(patchelf, [src / name for name in order])
    files: list[tuple[str, pathlib.Path | bytes]] = [
        ("load-order.txt", ("\n".join(order) + "\n").encode("utf-8")),
    ]
    if kind == "horizon":
        wasm_std = src / WASM_STD
        if not wasm_std.is_file():
            raise SystemExit(f"engine_pack: {WASM_STD} missing from {src}")
        files.append((WASM_STD, wasm_std))
    files.extend((name, src / name) for name in order)
    deterministic_zip(output, files)
    metadata = {
        "kind": "engine",
        "engine": kind,
        "abi": abi,
        "filename": output.name,
        "size": output.stat().st_size,
        "sha256": sha256_file(output),
        "libraries": order,
        "build": build,
        "source": source_offer,
        "license": license_name,
    }
    write_sidecar(output, metadata)
    return output


def pack_resources(version: str, src: pathlib.Path, output: pathlib.Path,
                   build: str, source_offer: str, license_name: str) -> pathlib.Path:
    for required in ("horizon-resources.json", "asset-index.json"):
        if not (src / required).is_file():
            raise SystemExit(f"engine_pack: {required} missing from {src}")
    files = []
    for path in sorted(src.rglob("*")):
        if path.is_file() and not path.is_symlink():
            files.append((path.relative_to(src).as_posix(), path))
    deterministic_zip(output, files)
    metadata = {
        "kind": "resources",
        "engine": "horizon",
        "version": version,
        "filename": output.name,
        "size": output.stat().st_size,
        "sha256": sha256_file(output),
        "assetIndexSha1": sha1_file(src / "asset-index.json"),
        "build": build,
        "source": source_offer,
        "license": license_name,
    }
    write_sidecar(output, metadata)
    return output


def sidecars(dist: pathlib.Path) -> list[dict]:
    result = []
    for path in sorted(dist.glob("*.json")):
        if path.name == "manifest.json":
            continue
        data = json.loads(path.read_text())
        filename = data.get("filename", "")
        if not re.fullmatch(r"[A-Za-z0-9._-]+\.zip", filename):
            raise SystemExit(f"engine_pack: bad artifact filename {filename!r} in {path.name}")
        result.append(data)
    return result


def merge_manifest(old: dict, updates: list[dict], repo: str, tag: str, generated: str) -> dict:
    manifest = json.loads(json.dumps(old)) if isinstance(old, dict) else {}
    manifest["schema"] = 1
    manifest["generated"] = generated
    engines = manifest.setdefault("engines", {})
    for update in updates:
        engine = update.get("engine")
        kind = update.get("kind")
        if not engine or not re.fullmatch(r"[a-z0-9_-]+", engine):
            raise ValueError(f"bad sidecar engine {engine!r}")
        target = engines.setdefault(engine, {})
        url = f"https://github.com/{repo}/releases/download/{tag}/{update['filename']}"
        if kind == "engine":
            abi = update.get("abi", "")
            libraries = update.get("libraries") or []
            if not abi or not libraries:
                raise ValueError(f"bad engine sidecar for {engine}")
            target["build"] = update.get("build", "")
            target["source"] = update.get("source", "")
            target["license"] = update.get("license", "")
            target.setdefault("abis", {})[abi] = {
                "url": url,
                "size": int(update["size"]),
                "sha256": update["sha256"],
                "libraries": libraries,
            }
        elif kind == "resources":
            version = update.get("version", "")
            if not version:
                raise ValueError("bad resources sidecar: missing version")
            target["build"] = target.get("build") or update.get("build", "")
            target["source"] = target.get("source") or update.get("source", "")
            target["license"] = target.get("license") or update.get("license", "")
            target.setdefault("resources", {})[version] = {
                "url": url,
                "size": int(update["size"]),
                "sha256": update["sha256"],
                "assetIndexSha1": update.get("assetIndexSha1", ""),
                "build": update.get("build", ""),
                "source": update.get("source", ""),
                "license": update.get("license", ""),
            }
        else:
            raise ValueError(f"unknown sidecar kind {kind!r}")
    return manifest


def command_pack(args) -> None:
    output = pack_engine(args.kind, args.abi, args.src, args.output, args.readelf,
                         args.build, args.source_offer, args.license, args.patchelf)
    data = json.loads(output.with_name(output.name + ".json").read_text())
    print(f"engine_pack: {output.name}: {data['sha256']} {data['size']} bytes "
          f"({len(data['libraries'])} libraries)")


def command_resources(args) -> None:
    output = pack_resources(args.version, args.src, args.output, args.build,
                            args.source_offer, args.license)
    data = json.loads(output.with_name(output.name + ".json").read_text())
    print(f"engine_pack: {output.name}: {data['sha256']} {data['size']} bytes "
          f"(asset-index {data['assetIndexSha1']})")


def command_manifest(args) -> None:
    old = {}
    if args.old.is_file() and args.old.stat().st_size > 0:
        old = json.loads(args.old.read_text())
    generated = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    manifest = merge_manifest(old, sidecars(args.dist), args.repo, args.tag, generated)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")
    print(f"engine_pack: wrote {args.output} ({len(manifest.get('engines', {}))} engines)")


def main() -> None:
    parser = argparse.ArgumentParser(description="Package on-demand Rust engine packs")
    sub = parser.add_subparsers(dest="command", required=True)

    one = sub.add_parser("pack")
    one.add_argument("--kind", choices=sorted(ENTRY), required=True)
    one.add_argument("--abi", required=True)
    one.add_argument("--src", type=pathlib.Path, required=True)
    one.add_argument("--output", type=pathlib.Path, required=True)
    one.add_argument("--readelf", required=True)
    one.add_argument("--patchelf", required=True)
    one.add_argument("--build", required=True)
    one.add_argument("--source-offer", required=True)
    one.add_argument("--license", required=True)
    one.set_defaults(run=command_pack)

    one = sub.add_parser("resources")
    one.add_argument("--version", required=True)
    one.add_argument("--src", type=pathlib.Path, required=True)
    one.add_argument("--output", type=pathlib.Path, required=True)
    one.add_argument("--build", required=True)
    one.add_argument("--source-offer", required=True)
    one.add_argument("--license", required=True)
    one.set_defaults(run=command_resources)

    one = sub.add_parser("manifest")
    one.add_argument("--old", type=pathlib.Path, required=True)
    one.add_argument("--dist", type=pathlib.Path, required=True)
    one.add_argument("--repo", required=True)
    one.add_argument("--tag", required=True)
    one.add_argument("--output", type=pathlib.Path, required=True)
    one.set_defaults(run=command_manifest)

    args = parser.parse_args()
    args.run(args)


if __name__ == "__main__":
    main()
