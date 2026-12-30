#!/usr/bin/env python3
"""Unit tests of engine_pack.py: python3 .github/scripts/test_engine_pack.py"""
import importlib.util
import json
import pathlib
import tempfile
import unittest
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("engine_pack", HERE / "engine_pack.py")
pack = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pack)


class Order(unittest.TestCase):
    def test_dependencies_first_and_deterministic(self):
        deps = {
            "entry.so": {"b.so", "a.so"},
            "a.so": {"c.so"},
            "b.so": {"c.so"},
            "c.so": set(),
        }
        self.assertEqual(pack.order_libraries(deps), ["c.so", "a.so", "b.so", "entry.so"])

    def test_cycle_is_refused(self):
        with self.assertRaises(ValueError) as caught:
            pack.order_libraries({"a.so": {"b.so"}, "b.so": {"a.so"}})
        self.assertIn("cycle", str(caught.exception))

    def test_parse_needed(self):
        text = (" 0x0001 (NEEDED) Shared library: [libc.so]\n"
                " 0x0001 (NEEDED) Shared library: [libhz_core.so]\n")
        self.assertEqual(pack.parse_needed(text), ["libc.so", "libhz_core.so"])

    def test_patch_runpath_sets_origin(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            log = tmp / "log"
            tool = tmp / "fake-patchelf"
            tool.write_text("#!/bin/sh\nprintf '%s\\n' \"$*\" >> " + str(log) + "\n")
            tool.chmod(0o755)
            libs = [tmp / "liba.so", tmp / "libb.so"]
            for lib in libs:
                lib.write_bytes(b"x")
            pack.patch_runpath(str(tool), libs)
            lines = log.read_text().splitlines()
            self.assertEqual(lines, [
                "--set-rpath $ORIGIN " + str(libs[0]),
                "--set-rpath $ORIGIN " + str(libs[1]),
            ])


class Packs(unittest.TestCase):
    def fake_readelf(self, root):
        tool = root / "fake-readelf"
        tool.write_text("#!/bin/sh\n"
                        "case \"$2\" in\n"
                        "  *libhorizon.so) printf '(NEEDED) Shared library: [libc.so]\\n(NEEDED) Shared library: [libhz_client.so]\\n' ;;\n"
                        "  *libhz_client.so) printf '(NEEDED) Shared library: [libhz_core.so]\\n' ;;\n"
                        "  *) printf '(NEEDED) Shared library: [libc.so]\\n' ;;\n"
                        "esac\n")
        tool.chmod(0o755)
        return str(tool)

    def test_engine_pack_zip_sidecar_and_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            src = tmp / "src"
            src.mkdir()
            for name, data in {"libhorizon.so": b"entry", "libhz_client.so": b"client",
                               "libhz_core.so": b"core", "notes.txt": b"skip",
                               pack.WASM_STD: b"\0asm\x01\0\0\0"}.items():
                (src / name).write_bytes(data)
            out = tmp / "dist" / "horizon-arm64-v8a.zip"
            pack.pack_engine("horizon", "arm64-v8a", src, out, self.fake_readelf(tmp),
                             "f" * 40, "https://example.invalid/src", "LGPL-3.0-or-later")
            with zipfile.ZipFile(out) as archive:
                self.assertEqual(archive.namelist(),
                                 ["load-order.txt", pack.WASM_STD, "libhz_core.so",
                                  "libhz_client.so", "libhorizon.so"])
                self.assertEqual(archive.read(pack.WASM_STD), b"\0asm\x01\0\0\0")
                self.assertEqual(archive.read("load-order.txt").decode(),
                                 "libhz_core.so\nlibhz_client.so\nlibhorizon.so\n")
            sidecar = json.loads(out.with_name(out.name + ".json").read_text())
            self.assertEqual(sidecar["kind"], "engine")
            self.assertEqual(sidecar["engine"], "horizon")
            self.assertEqual(sidecar["abi"], "arm64-v8a")
            self.assertEqual(sidecar["libraries"], ["libhz_core.so", "libhz_client.so", "libhorizon.so"])
            self.assertEqual(sidecar["sha256"], pack.sha256_file(out))
            # Deterministic zip metadata: packing again gives the same SHA-256.
            again = tmp / "dist2" / "horizon-arm64-v8a.zip"
            pack.pack_engine("horizon", "arm64-v8a", src, again, self.fake_readelf(tmp),
                             "f" * 40, "https://example.invalid/src", "LGPL-3.0-or-later")
            self.assertEqual(sidecar["sha256"], pack.sha256_file(again))

    def test_horizon_pack_requires_wasm_std(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            src = tmp / "src"
            src.mkdir()
            (src / "libhorizon.so").write_bytes(b"entry")
            out = tmp / "dist" / "horizon-arm64-v8a.zip"
            with self.assertRaises(SystemExit) as caught:
                pack.pack_engine("horizon", "arm64-v8a", src, out, self.fake_readelf(tmp),
                                 "f" * 40, "https://example.invalid/src", "LGPL-3.0-or-later")
            self.assertIn(pack.WASM_STD, str(caught.exception))

    def test_resources_pack_records_asset_index(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            src = tmp / "res"
            (src / "assets/minecraft").mkdir(parents=True)
            (src / "horizon-resources.json").write_text("{}\n")
            (src / "asset-index.json").write_text('{"objects": {}}\n')
            (src / "assets/minecraft/readme.txt").write_text("x")
            out = tmp / "dist" / "horizon-resources-26.4.1.zip"
            pack.pack_resources("26.4.1", src, out, "f" * 40, "https://example.invalid/src",
                                "LGPL-3.0-or-later")
            sidecar = json.loads(out.with_name(out.name + ".json").read_text())
            self.assertEqual(sidecar["kind"], "resources")
            self.assertEqual(sidecar["version"], "26.4.1")
            self.assertEqual(sidecar["assetIndexSha1"], pack.sha1_file(src / "asset-index.json"))
            with zipfile.ZipFile(out) as archive:
                self.assertEqual(archive.namelist(), ["asset-index.json", "assets/minecraft/readme.txt",
                                                      "horizon-resources.json"])

    def test_manifest_merges_old_packs_and_updates(self):
        old = {
            "schema": 1,
            "engines": {
                "starling": {
                    "build": "old", "source": "s", "license": "l",
                    "abis": {"armeabi-v7a": {"url": "old-url", "size": 1, "sha256": "a" * 64,
                                              "libraries": ["libsunrise_android.so"]}},
                },
                "horizon": {"build": "h", "source": "hs", "license": "hl",
                            "abis": {"arm64-v8a": {"url": "old-h", "size": 2, "sha256": "b" * 64,
                                                  "libraries": ["libhorizon.so"]}}},
            },
        }
        updates = [
            {"kind": "engine", "engine": "starling", "abi": "arm64-v8a", "filename": "starling-arm64-v8a.zip",
             "size": 3, "sha256": "c" * 64, "libraries": ["liba.so", "libsunrise_android.so"],
             "build": "v0.9.3-x", "source": "s2", "license": "l2"},
            {"kind": "resources", "engine": "horizon", "version": "26.4.1",
             "filename": "horizon-resources-26.4.1.zip", "size": 4, "sha256": "d" * 64,
             "assetIndexSha1": "e" * 40, "build": "h2", "source": "hs2", "license": "LGPL-3.0-or-later"},
        ]
        merged = pack.merge_manifest(old, updates, "ZerythLauncher/Zeryth-Launcher", "engine-packs-9", "now")
        self.assertEqual(merged["generated"], "now")
        starling = merged["engines"]["starling"]
        self.assertEqual(starling["build"], "v0.9.3-x")
        self.assertIn("armeabi-v7a", starling["abis"])
        new = starling["abis"]["arm64-v8a"]
        self.assertEqual(new["url"], "https://github.com/ZerythLauncher/Zeryth-Launcher/releases/download/"
                                     "engine-packs-9/starling-arm64-v8a.zip")
        self.assertEqual(new["size"], 3)
        horizon = merged["engines"]["horizon"]
        self.assertIn("arm64-v8a", horizon["abis"])
        resources = horizon["resources"]["26.4.1"]
        self.assertEqual(resources["assetIndexSha1"], "e" * 40)
        self.assertEqual(resources["license"], "LGPL-3.0-or-later")
        # Old input was not mutated.
        self.assertNotIn("arm64-v8a", old["engines"]["starling"]["abis"])


if __name__ == "__main__":
    unittest.main()
