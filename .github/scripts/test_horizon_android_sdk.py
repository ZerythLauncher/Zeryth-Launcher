#!/usr/bin/env python3
"""Unit tests of horizon_android_sdk.py's pure Python: python3 .github/scripts/test_horizon_android_sdk.py"""
import importlib.util
import io
import json
import pathlib
import tempfile
import textwrap
import unittest
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("horizon_android_sdk", HERE / "horizon_android_sdk.py")
sdk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sdk)

TEMPLATE = (HERE.parents[1] / "crates/horizon-client/src/native_mod_entry.rs.template")
MANIFEST = """\
id = "{id}"
name = "{id}"
version = "1.2.3"
api = "0.2"
side = "both"
[native]
game = "26.4.1"
horizon = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
mixins = "4b21053b491513f3991272cca1898e39889de06c"
{native}
"""


def hmod(files):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as z:
        for name, data in files.items():
            z.writestr(name, data)
    return buffer.getvalue()


class Fixture:
    def __init__(self, tmp):
        self.tmp = pathlib.Path(tmp)
        self.root = self.tmp / "root"
        (self.root / "crates/horizon-mod-api").mkdir(parents=True)
        (self.root / "crates/horizon-mod-api/Cargo.toml").write_text("[package]\nname = 'horizon-mod-api'\n")
        (self.root / "crates/horizon-mod-points").mkdir(parents=True)
        (self.root / "crates/horizon-mod-points/Cargo.toml").write_text("[package]\nname = 'horizon-mod-points'\n")
        (self.root / "crates/horizon-client/src").mkdir(parents=True)
        (self.root / "crates/horizon-client/src/native_mod_entry.rs.template").write_text(
            "extern crate mod_api;\n"
            "pub fn entries() -> Vec<mod_api::ModEntry> { native_mods! {\n    /* MOD_ENTRIES */\n    } }\n"
            "pub fn slots() { vec![\n/* MOD_SLOTS */\n    ] }\n"
            "fn installs() -> Vec<(&'static str, &'static [&'static str], bool)> { vec![\n/* MOD_REDIRECTS */\n] }\n"
            "static BUILT: &[mod_api::__private::native::BuiltMod] = &[\n/* BUILT_MODS */\n];\n"
            "pub extern \"C\" fn horizon_native_build() -> *const std::os::raw::c_char {\n"
            "    b\"/* NATIVE_BUILD */\\0\".as_ptr().cast()\n}\n")
        self.template = (self.root / "crates/horizon-client/src/native_mod_entry.rs.template").read_text()
        self.out = self.tmp / "out"
        self.pkg_root = self.root / "native-mods-build"
        (self.pkg_root / "_placeholder").mkdir(parents=True)
        (self.out / "horizon-native-mods").mkdir(parents=True)

    def stage(self, files, stem="a"):
        path = self.tmp / f"{stem}.hmod"
        path.write_bytes(hmod(files))
        return sdk.stage_mod(path, self.pkg_root, "f" * 40, "1.99.1", self.template, self.out)


def mod_files(mod_id, cargo, source="pub fn x() {}", native="", extra=None):
    files = {
        "horizon-mod.toml": MANIFEST.format(id=mod_id, native=native),
        "Cargo.toml": cargo,
        "src/lib.rs": source,
    }
    files.update(extra or {})
    return files


API_CARGO = textwrap.dedent("""\
    [package]
    name = "mod-{id}"
    version = "1.2.3"
    edition = "2024"
    [dependencies]
    horizon-mod-api = {{ path = ".horizon/sdk/api/crates/horizon-mod-api" }}
    """)


class StageMod(unittest.TestCase):
    def test_api_mod_steps_into_the_workspace(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            mod_id, version, crate, identity = fx.stage(mod_files(
                "demo", API_CARGO.format(id="demo"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for Demo {}\nstruct Demo;\n"
                       "impl Default for Demo { fn default() -> Self { Demo } }\n"))
            self.assertEqual((mod_id, version), ("demo", "1.2.3"))
            self.assertEqual(crate, "mod_demo")
            self.assertEqual(identity, "ffffffffffffffffffffffffffffffffffffffff demo 1.2.3 1.99.1")
            work = fx.pkg_root / "demo"
            manifest = (work / "Cargo.toml").read_text()
            self.assertIn('name = "smod-demo"', manifest)
            self.assertIn('[lib]\nname = "mod_demo"\npath = "src/lib.rs"\ncrate-type = ["dylib"]', manifest)
            self.assertIn('horizon-mod-api = { path = "../../crates/horizon-mod-api" }', manifest)
            self.assertNotIn(".horizon/sdk", manifest)
            entry = (work / "src/__horizon_entry.rs").read_text()
            self.assertIn('"demo" => crate::hooks,', entry)
            self.assertIn('BuiltMod { id: "demo", version: "1.2.3", side: mod_api::Side::Both },', entry)
            self.assertIn('b"ffffffffffffffffffffffffffffffffffffffff demo 1.2.3 1.99.1\\0"', entry)
            root = (work / "src/lib.rs").read_text()
            self.assertTrue(root.rstrip().endswith('mod __horizon_entry;'))
            self.assertIn('#[path = "__horizon_entry.rs"]', root)
            # The installed package is the original, untouched.
            install = fx.out / "horizon-native-mods/demo"
            self.assertIn(".horizon/sdk/api/crates/horizon-mod-api", (install / "Cargo.toml").read_text())
            self.assertFalse((install / "src/__horizon_entry.rs").exists())

    def test_hooks_in_a_module_and_aliased_api(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cargo = textwrap.dedent("""\
                [package]
                name = "aliased"
                version = "0.1.0"
                edition = "2024"
                [dependencies]
                api = { package = "horizon-mod-api", path = ".horizon/sdk/api/crates/horizon-mod-api" }
                """)
            fx.stage(mod_files("aliased", cargo, source="pub mod hooks_mod;\n",
                               extra={"src/hooks_mod.rs": "#[api::horizon_mod]\nimpl api::Hooks for X {}\n"}),
                     stem="b")
            work = fx.pkg_root / "aliased"
            self.assertIn('api = { path = "../../crates/horizon-mod-api" }', (work / "Cargo.toml").read_text())
            entry = (work / "src/__horizon_entry.rs").read_text()
            self.assertIn('"aliased" => crate::hooks_mod::hooks,', entry)
            self.assertNotIn("mod_api", entry)
            self.assertIn("extern crate api;", entry)

    def test_own_crate_joins_the_workspace(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cargo = textwrap.dedent("""\
                [package]
                name = "owner"
                version = "0.1.0"
                edition = "2024"
                [dependencies]
                horizon-mod-api = { path = ".horizon/sdk/api/crates/horizon-mod-api" }
                helper = { package = "owner_helper", path = "src/helper" }
                """)
            fx.stage(mod_files("owner", cargo, source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for X {}\n",
                               extra={"src/helper/Cargo.toml": textwrap.dedent("""\
                    [package]
                    name = "owner_helper"
                    version = "0.1.0"
                    edition = "2024"
                    [dependencies]
                    horizon-mod-api = { path = "../../../.horizon/sdk/api/crates/horizon-mod-api" }
                    """), "src/helper/src/lib.rs": ""}))
            work = fx.pkg_root / "owner"
            self.assertIn('helper = { path = "src/helper", package = "owner_helper" }', (work / "Cargo.toml").read_text())
            helper = (work / "src/helper/Cargo.toml").read_text()
            self.assertIn("path = ", helper)
            self.assertNotIn(".horizon/sdk", helper)

    def test_refusals(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cases = [
                ("mixin", mod_files("mix", API_CARGO.format(id="mix"),
                                    native="[[native.mixin]]\nid = 'x'\n"), "E_MIXIN_UNSUPPORTED"),
                ("notnative", {**mod_files("notnative", API_CARGO.format(id="notnative")),
                               "horizon-mod.toml": "id = 'notnative'\nname = 'notnative'\nversion = '1.0.0'\n"
                                                    "api = '0.2'\n"}, "not a native mod"),
                ("buildscript", mod_files("buildscript", API_CARGO.format(id="buildscript") + "\n[package.metadata]\n",
                                          extra={"build.rs": "fn main() {}\n"}), "E_NATIVE_BUILD_SCRIPT"),
                ("feat", mod_files("feat", API_CARGO.format(id="feat") + "\n[features]\nfast = []\n"),
                 "E_NATIVE_FEATURES"),
                ("sdkstr", mod_files("sdkstr", '[package]\nname = "a"\nversion = "1.0.0"\nedition = "2024"\n'
                                                '[dependencies]\nhorizon-mod-api = "0.2"\n'), "E_SDK_SOURCE"),
                ("forbid", mod_files("forbid", API_CARGO.format(id="forbid"),
                                     source="#![forbid(unsafe_code)]\n#[mod_api::horizon_mod]\n"
                                            "impl mod_api::Hooks for X {}\n"), "forbid(unsafe_code)"),
                ("noapi", mod_files("noapi", '[package]\nname = "a"\nversion = "1.0.0"\nedition = "2024"\n'),
                 "E_NO_API"),
                ("game", mod_files("game", '[package]\nname = "a"\nversion = "1.0.0"\nedition = "2024"\n'
                                           '[dependencies]\nhorizon-mod-api = { path = ".horizon/sdk/api/crates/horizon-mod-api" }\n'
                                           'horizon-client = { path = ".horizon/sdk/api/crates/horizon-client" }\n'),
                 "E_GAME_DEPENDENCY"),
            ]
            for stem, files, expected in cases:
                path = fx.tmp / f"{stem}.hmod"
                path.write_bytes(hmod(files))
                with self.subTest(stem):
                    with self.assertRaises(sdk.Refused) as caught:
                        sdk.stage_mod(path, fx.pkg_root, "f" * 40, "1.99.1", fx.template, fx.out)
                    self.assertIn(expected, str(caught.exception))

    def test_zip_slip_is_dropped(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            files = mod_files("slip", API_CARGO.format(id="slip"),
                              source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for X {}\n")
            files["../escape.rs"] = "bad"
            fx.stage(files)
            self.assertFalse((fx.tmp / "escape.rs").exists())

    def test_registry_dep_kept(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cargo = API_CARGO.format(id="reg") + 'serde_json = { version = "1", features = ["preserve_order"] }\n'
            fx.stage(mod_files("reg", cargo, source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for X {}\n"))
            manifest = (fx.pkg_root / "reg/Cargo.toml").read_text()
            self.assertIn('serde_json = { version = "1", features = ["preserve_order"] }', manifest)


class PrepareManifest(unittest.TestCase):
    def test_crate_type_inserted_and_idempotent(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            plain = root / "crates/a/Cargo.toml"
            plain.parent.mkdir(parents=True)
            plain.write_text('[package]\nname = "a"\n\n[dependencies]\nserde = "1"\n')
            withlib = root / "crates/b/Cargo.toml"
            withlib.parent.mkdir(parents=True)
            withlib.write_text('[package]\nname = "b"\n\n[lib]\nname = "b_lib"\n\n[dependencies]\n')
            own = root / "crates/c/Cargo.toml"
            own.parent.mkdir(parents=True)
            own.write_text('[package]\nname = "c"\n\n[lib]\ncrate-type = ["cdylib"]\n')
            for manifest in (plain, withlib, own):
                self.assertTrue(sdk.set_dylib_crate_type(manifest, manifest.relative_to(root)))
                self.assertFalse(sdk.set_dylib_crate_type(manifest, manifest.relative_to(root)))
            self.assertTrue(plain.read_text().rstrip().endswith('[lib]\ncrate-type = ["rlib", "dylib"]'))
            self.assertIn('[lib]\ncrate-type = ["rlib", "dylib"]\nname = "b_lib"', withlib.read_text())
            self.assertIn('crate-type = ["rlib", "dylib"]', own.read_text())
            self.assertNotIn("cdylib", own.read_text())


def fake_meta(edges):
    """Minimal cargo metadata: edges name -> [dependency name or (name, dep_kind)]."""
    names = set(edges)
    for deps in edges.values():
        for dep in deps:
            names.add(dep[0] if isinstance(dep, tuple) else dep)
    packages = [{"id": f"path+file:///w/{name}", "name": name,
                 "manifest_path": f"/w/{name}/Cargo.toml",
                 "targets": [{"kind": ["lib"], "name": name.replace("-", "_"),
                              "src_path": f"/w/{name}/src/lib.rs"}]}
                for name in sorted(names)]
    ids = {package["name"]: package["id"] for package in packages}
    nodes = []
    for name in sorted(names):
        deps = edges.get(name, [])
        nodes.append({"id": ids[name], "deps": [
            {"pkg": ids[dep[0] if isinstance(dep, tuple) else dep],
             "dep_kinds": [{"kind": dep[1] if isinstance(dep, tuple) else None}]}
            for dep in deps]})
    return {"packages": packages, "resolve": {"nodes": nodes}}


class DylibOrder(unittest.TestCase):
    def test_diamond_with_anchor_first(self):
        meta = fake_meta({
            "horizon-client": ["horizon-mod-host", "horizon-mod-package"],
            "horizon-mod-host": ["horizon-mod-api"],
            "horizon-mod-package": ["horizon-mod-api"],
            "horizon-mod-api": [],
        })
        order = sdk.dylib_order(meta, meta["packages"])
        self.assertEqual(order, [sdk.ANCHOR, "horizon-mod-api", "horizon-mod-host",
                                 "horizon-mod-package", "horizon-client"])
        # The anchor stays first even when it is one of the packages.
        with_anchor = [*meta["packages"], {"name": sdk.ANCHOR, "id": "anchor-id"}]
        self.assertEqual(sdk.dylib_order(meta, with_anchor), order)

    def test_non_normal_dependencies_are_ignored(self):
        meta = fake_meta({
            "a": [("b", "dev"), ("c", "build")],
            "b": [],
            "c": [],
        })
        order = sdk.dylib_order(meta, meta["packages"])
        self.assertEqual(order, [sdk.ANCHOR, "a", "b", "c"])

    def test_cycle_raises(self):
        meta = fake_meta({"a": ["b"], "b": ["c"], "c": ["a"]})
        with self.assertRaises(ValueError) as caught:
            sdk.dylib_order(meta, meta["packages"])
        self.assertIn("cycle", str(caught.exception))
        for name in ("a", "b", "c"):
            self.assertIn(name, str(caught.exception))


class DylibChain(unittest.TestCase):
    def test_add_dependency_is_idempotent(self):
        text = '[package]\nname = "a"\n\n[dependencies]\nserde = "1"\n'
        new, changed = sdk.add_dependency(text, "horizon-mod-api", "../../horizon-mod-api")
        self.assertTrue(changed)
        self.assertIn('horizon-mod-api = { path = "../../horizon-mod-api", default-features = false }\nserde = "1"',
                      new)
        again, changed = sdk.add_dependency(new, "horizon-mod-api", "../../horizon-mod-api")
        self.assertFalse(changed)
        self.assertEqual(again, new)
        renamed = text + 'api = { package = "horizon-mod-api", path = "x" }\n'
        self.assertFalse(sdk.add_dependency(renamed, "horizon-mod-api", "y")[1])
        dotted = text + "horizon-mod-api.workspace = true\n"
        self.assertFalse(sdk.add_dependency(dotted, "horizon-mod-api", "y")[1])
        bare, changed = sdk.add_dependency('[package]\nname = "b"\n', "horizon-dylib-anchor", "x")
        self.assertTrue(changed)
        self.assertTrue(bare.endswith('[dependencies]\nhorizon-dylib-anchor = { path = "x", default-features = false }\n'))

    def test_add_extern_crate_is_idempotent(self):
        new, changed = sdk.add_extern_crate("pub fn x() {}\n", "horizon_mod_api")
        self.assertTrue(changed)
        self.assertTrue(new.endswith("// Zeryth Android: links horizon_mod_api.\n"
                                     "extern crate horizon_mod_api as _;\n"))
        again, changed = sdk.add_extern_crate(new, "horizon_mod_api")
        self.assertFalse(changed)
        self.assertEqual(again, new)
        empty, changed = sdk.add_extern_crate("", "a")
        self.assertTrue(changed)
        self.assertEqual(empty, "// Zeryth Android: links a.\nextern crate a as _;\n")

    def test_link_package_edits_and_keeps_toml_valid(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            manifest = root / "crates/a/Cargo.toml"
            source = root / "crates/a/src/lib.rs"
            source.parent.mkdir(parents=True)
            manifest.write_text('[package]\nname = "a"\n\n[dependencies]\n')
            source.write_text("pub fn a() {}\n")
            prev = root / "crates/b"
            self.assertTrue(sdk.link_package(root, manifest, source, "b", prev, "b_lib"))
            self.assertIn('b = { path = "../b", default-features = false }', manifest.read_text())
            self.assertIn("extern crate b_lib as _;", source.read_text())
            self.assertFalse(sdk.link_package(root, manifest, source, "b", prev, "b_lib"))

    def test_aliased_package_reuses_the_alias(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            manifest = root / "crates/client/Cargo.toml"
            source = root / "crates/client/src/lib.rs"
            source.parent.mkdir(parents=True)
            manifest.write_text('[package]\nname = "client"\n\n[dependencies]\n\n[dev-dependencies]\n'
                                'mod_platform = { package = "horizon-mod-api", path = "../horizon-mod-api" }\n')
            source.write_text("pub fn x() {}\n")
            directory = root / "crates/horizon-mod-api"
            self.assertTrue(sdk.link_package(root, manifest, source, "horizon-mod-api", directory, "mod_api"))
            self.assertIn('mod_platform = { package = "horizon-mod-api", path = "../horizon-mod-api", '
                          'default-features = false }', manifest.read_text())
            self.assertIn("extern crate mod_platform as _;", source.read_text())
            self.assertFalse(sdk.link_package(root, manifest, source, "horizon-mod-api", directory, "mod_api"))


class EntrySource(unittest.TestCase):
    def test_template_markers(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            entry = sdk.entry_source(fx.template, "m", "1.0.0", "Client", "c" * 40, "1.99.1", "crate::hooks")
            self.assertIn('"m" => crate::hooks,', entry)
            self.assertIn('side: mod_api::Side::Client', entry)
            self.assertIn('b"cccccccccccccccccccccccccccccccccccccccc m 1.0.0 1.99.1\\0"', entry)


if __name__ == "__main__":
    unittest.main()
