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
from unittest import mock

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
        pkg = sdk.read_package(path, self.out)
        sdk.install_package(pkg, self.out)
        if pkg["mixin"]:
            return sdk.stage_mixin_mod(pkg, self.pkg_root, self.root)
        return sdk.stage_api_mod(pkg, self.pkg_root, "f" * 40, "1.99.1", self.template, self.out)

    def stage_refused(self, files, stem):
        path = self.tmp / f"{stem}.hmod"
        path.write_bytes(hmod(files))
        pkg = sdk.read_package(path, self.out)
        sdk.install_package(pkg, self.out)
        if pkg["mixin"]:
            return sdk.stage_mixin_mod(pkg, self.pkg_root, self.root)
        return sdk.stage_api_mod(pkg, self.pkg_root, "f" * 40, "1.99.1", self.template, self.out)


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
            self.assertIn('horizon-mod-api = { path = "../../crates/horizon-mod-api", default-features = false }',
                          manifest)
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
            self.assertIn('api = { path = "../../crates/horizon-mod-api", default-features = false }',
                          (work / "Cargo.toml").read_text())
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

    def test_nested_sibling_own_crates_resolve_inside_the_package(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cargo = textwrap.dedent("""\
                [package]
                name = "owner"
                version = "0.1.0"
                edition = "2024"
                [dependencies]
                horizon-mod-api = { path = ".horizon/sdk/api/crates/horizon-mod-api" }
                config = { path = "src/config" }
                """)
            files = mod_files(
                "owner", cargo, source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for X {}\n",
                extra={
                    "src/config/Cargo.toml": textwrap.dedent("""\
                        [package]
                        name = "owner_config"
                        version = "0.1.0"
                        edition = "2024"
                        [dependencies]
                        horizon-mod-api = { path = "../../../.horizon/sdk/api/crates/horizon-mod-api" }
                        cloth = { path = "../cloth" }
                        """),
                    "src/config/src/lib.rs": "",
                    "src/cloth/Cargo.toml": textwrap.dedent("""\
                        [package]
                        name = "owner_cloth"
                        version = "0.1.0"
                        edition = "2024"
                        [dependencies]
                        horizon-mod-api = { path = "../../../.horizon/sdk/api/crates/horizon-mod-api" }
                        """),
                    "src/cloth/src/lib.rs": "",
                })
            fx.stage(files)
            cloth = (fx.pkg_root / "owner/src/cloth/Cargo.toml").read_text()
            self.assertNotIn(".horizon/sdk", cloth)
            self.assertIn("crates/horizon-mod-api", cloth)

    def test_permission_booleans_and_bridge_rows_are_accepted(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            bridge = ("[[native.bridge]]\nid = 'stack_in'\nkind = 'INVOKE'\n"
                      "target = \"horizon_client::game::shield::Game<'_>::stack_in\"\n")
            native = "http = true\nworld_control = true\nlevel_reset = false\n" + bridge
            staged = fx.stage(mod_files("perms", API_CARGO.format(id="perms"),
                                        native=native, extra={"src/helper.rs": ""}))
            self.assertTrue(staged["mixin"])
            # API-only path can carry permissions too.
            api = fx.stage(mod_files("apiperms", API_CARGO.format(id="apiperms"),
                                     native="http = true\nworld_control = true\n",
                                     source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for A {}\n"),
                           stem="b")
            self.assertEqual(api[0], "apiperms")
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            with self.assertRaises(sdk.Refused) as caught:
                fx.stage_refused(mod_files("badperm", API_CARGO.format(id="badperm"),
                                           native="http = 'yes'\n"), "badperm")
            self.assertIn("non-boolean [native] http permission", str(caught.exception))

    def test_native_dependency_library_stages_target_and_dependency_crates(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            target_path = fx.tmp / "hub_atlas.hmod"
            target_path.write_bytes(hmod(mod_files(
                "hub_atlas", API_CARGO.format(id="hub_atlas"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for H {}\n"
                       "pub fn perk() -> Option<u32> { serverkeys::client_perk_tier(\"x\") }\n",
                native="[dependencies]\nserverkeys = { version = '^0.14.1' }\n")))
            dep_path = fx.tmp / "serverkeys.hmod"
            dep_path.write_bytes(hmod(mod_files(
                "serverkeys", API_CARGO.format(id="serverkeys"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for S {}\n"
                       "pub fn client_perk_tier(_: &str) -> Option<u32> { None }\n")))
            target = sdk.read_package(target_path, fx.out)
            dep = sdk.read_package(dep_path, fx.out)
            for pkg in (target, dep):
                sdk.install_package(pkg, fx.out)
            ids = {target["id"], dep["id"]}
            self.assertEqual(sdk.required_mod_deps(target, ids), ["serverkeys"])
            self.assertEqual(sdk.required_mod_deps(dep, ids), [])
            with self.assertRaises(sdk.Refused) as caught:
                sdk.required_mod_deps(target, {"hub_atlas"})
            self.assertIn("depends on native mod serverkeys", str(caught.exception))
            staged = [sdk.stage_mixin_mod(pkg, fx.pkg_root, fx.root,
                                          extra_deps=sdk.required_mod_deps(pkg, ids))
                      for pkg in (target, dep)]
            library = sdk.stage_api_dependency_library(target, staged, fx.root, fx.out,
                                                       "f" * 40, "1.99.1", fx.template)
            self.assertEqual(library["mods"], ["hub_atlas", "serverkeys"])
            self.assertEqual(library["package"], "smod-hub_atlas-library")
            target_manifest = (fx.pkg_root / "hub_atlas/Cargo.toml").read_text()
            self.assertIn('serverkeys = { path = "../serverkeys", package = "smod-serverkeys" }',
                          target_manifest)
            self.assertIn('name = "smod-hub_atlas"', target_manifest)
            dep_manifest = (fx.pkg_root / "serverkeys/Cargo.toml").read_text()
            self.assertIn('name = "smod-serverkeys"', dep_manifest)
            self.assertIn('crate-type = ["rlib"]', dep_manifest)
            self.assertNotIn('serverkeys = { path =', dep_manifest)
            lib_manifest = (fx.pkg_root / "hub_atlas-library/Cargo.toml").read_text()
            self.assertIn('name = "smod-hub_atlas-library"', lib_manifest)
            self.assertIn('mod_hub_atlas = { path = "../hub_atlas", package = "smod-hub_atlas" }',
                          lib_manifest)
            self.assertIn('mod_serverkeys = { path = "../serverkeys", package = "smod-serverkeys" }',
                          lib_manifest)
            entry = (fx.pkg_root / "hub_atlas-library/src/lib.rs").read_text()
            self.assertIn('"hub_atlas" => mod_hub_atlas::__horizon_hooks,', entry)
            self.assertIn('"serverkeys" => mod_serverkeys::__horizon_hooks,', entry)
            self.assertIn('BuiltMod { id: "serverkeys"', entry)

    def test_mixin_dependency_keeps_the_requested_mod_identity(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            target_path = fx.tmp / "printer.hmod"
            target_path.write_bytes(hmod(mod_files(
                "printer", API_CARGO.format(id="printer"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for P {}\n",
                native="[dependencies]\nlitematica = '^0.29.2-h1'\n")))
            dep_path = fx.tmp / "litematica.hmod"
            dep_path.write_bytes(hmod(mod_files(
                "litematica", API_CARGO.format(id="litematica"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for L {}\n",
                native="[[native.mixin]]\nid = 'm'\ntarget = 'game::f'\nkind = 'HEAD'\nhelper = 'h.rs'\n",
                extra={"h.rs": "// helper\n"})))
            target = sdk.read_package(target_path, fx.out)
            dep = sdk.read_package(dep_path, fx.out)
            for pkg in (target, dep):
                sdk.install_package(pkg, fx.out)
            ids = {target["id"], dep["id"]}
            ordered = [target, dep]
            staged = {pkg["id"]: sdk.stage_mixin_mod(
                pkg, fx.pkg_root, fx.root, extra_deps=sdk.required_mod_deps(pkg, ids))
                for pkg in ordered}
            calls = {}

            def fake_patch(root, out, build, packages):
                calls["packages"] = [p["id"] for p in packages]
                return {"crates": [], "installs": []}

            with mock.patch.object(sdk, "run_patch", side_effect=fake_patch):
                library = sdk.stage_mixin_set([staged["litematica"], staged["printer"]],
                                              fx.root, fx.out, "f" * 40, "1.99.1", fx.template,
                                              fixed_identity=("printer", "1.2.3"))
            self.assertEqual(calls["packages"], ["litematica", "printer"])
            self.assertEqual(library["set_id"], "printer")
            self.assertEqual(library["version"], "1.2.3")
            self.assertEqual(library["identity"], "f" * 40 + " printer 1.2.3 1.99.1")
            self.assertEqual(library["mods"], ["litematica", "printer"])
            self.assertIn('litematica = { path = "../litematica", package = "smod-litematica" }',
                          (fx.pkg_root / "printer/Cargo.toml").read_text())

    def test_mods_builds_a_dependency_library_and_records_its_mods(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            (fx.root / "functions.json").write_text("{}")
            (fx.root / ".unstaged").mkdir()
            (fx.root / "Cargo.toml").write_text('[workspace]\nmembers = [\n    "native-mods-build/*",\n]\n')
            target_path = fx.tmp / "hub_atlas.hmod"
            target_path.write_bytes(hmod(mod_files(
                "hub_atlas", API_CARGO.format(id="hub_atlas"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for H {}\n"
                       "pub fn perk() -> Option<u32> { serverkeys::client_perk_tier(\"x\") }\n",
                native="[dependencies]\nserverkeys = { version = '^0.14.1' }\n")))
            dep_path = fx.tmp / "serverkeys.hmod"
            dep_path.write_bytes(hmod(mod_files(
                "serverkeys", API_CARGO.format(id="serverkeys"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for S {}\n"
                       "pub fn client_perk_tier(_: &str) -> Option<u32> { None }\n")))
            built = fx.root / "target" / sdk.TARGETS["arm64-v8a"] / "fast"

            def fake_cargo(root, env, abi, profile, names, check=False):
                built.mkdir(parents=True, exist_ok=True)
                self.assertEqual(names, ["horizon-game", "smod-hub_atlas-library"])
                (built / "libhub_atlas_library.so").write_bytes(b"ELF dependency library")

            def fake_strip(strip, objcopy, source, target):
                pathlib.Path(target).write_bytes(pathlib.Path(source).read_bytes())
                return pathlib.Path(target)

            with mock.patch.object(sdk, "ndk_dir", return_value=fx.tmp), \
                    mock.patch.object(sdk, "cargo_env", return_value={}), \
                    mock.patch.object(sdk, "cargo_ndk_build", side_effect=fake_cargo), \
                    mock.patch.object(sdk, "build_identity", return_value=("f" * 40, "1.99.1")), \
                    mock.patch.object(sdk, "ndk_tool", side_effect=lambda ndk, name: fx.tmp / name), \
                    mock.patch.object(sdk, "strip_library", side_effect=fake_strip):
                sdk.mods(fx.root, fx.out, [target_path, dep_path], "fast", "arm64-v8a")
            record = json.loads((fx.out / "native-mods.json").read_text())
            row = next(r for r in record["libraries"] if r["mod"] == "hub_atlas")
            self.assertEqual(row["file"], "libhub_atlas.so")
            self.assertEqual(row["mods"], ["hub_atlas", "serverkeys"])
            self.assertEqual((fx.out / "libhub_atlas.so").read_bytes(), b"ELF dependency library")

    def test_refusals(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            cases = [
                ("state", mod_files("state", API_CARGO.format(id="state"),
                                    native="[[native.state]]\nid = 'x'\n"), "E_MIXIN_UNSUPPORTED"),
                ("loop", mod_files("loop", API_CARGO.format(id="loop"),
                                   native="[[native.loop]]\nid = 'x'\n"), "E_MIXIN_UNSUPPORTED"),
                ("internals", {**mod_files("internals", API_CARGO.format(id="internals")),
                               "horizon-mod.toml": MANIFEST.format(id="internals", native="")
                                                    + "[[internals]]\npath = 'x'\n"},
                 "E_MIXIN_UNSUPPORTED: [[internals]] rows"),
                ("patch", mod_files("patch", API_CARGO.format(id="patch") + "\n[patch.crates-io]\n"),
                 "[patch] table"),
                ("workspace", mod_files("workspace", API_CARGO.format(id="workspace")
                                        + "\n[workspace]\nmembers = []\n"), "[workspace] table"),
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
                with self.subTest(stem):
                    with self.assertRaises(sdk.Refused) as caught:
                        fx.stage_refused(files, stem)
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


    def test_mixin_mod_stages_as_an_rlib(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            native = ("[[native.mixin]]\nid = 'x'\ntarget = 'game::f'\nkind = 'HEAD'\n"
                      "helper = 'src/helper.rs'\n")
            staged = fx.stage(mod_files(
                "mix", API_CARGO.format(id="mix"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for X {}\n",
                native=native, extra={"src/helper.rs": "// helper\n"}))
            self.assertEqual((staged["id"], staged["crate"], staged["hooks"]),
                             ("mix", "mod_mix", "mod_mix::__horizon_hooks"))
            manifest = (fx.pkg_root / "mix/Cargo.toml").read_text()
            self.assertIn('name = "smod-mix"', manifest)
            self.assertIn('crate-type = ["rlib"]', manifest)
            self.assertIn('horizon-mod-api = { path = "../../crates/horizon-mod-api", default-features = false }',
                          manifest)
            self.assertFalse((fx.pkg_root / "mix/src/__horizon_entry.rs").exists())
            root = (fx.pkg_root / "mix/src/lib.rs").read_text()
            self.assertNotIn("__horizon_entry", root)
            self.assertIn("pub fn __horizon_hooks() -> Box<dyn mod_api::Hooks> { crate::hooks() }", root)

    def test_hooks_in_a_commented_attribute_are_not_mistaken_for_code(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            files = mod_files(
                "comments", API_CARGO.format(id="comments"),
                source="#[mod_api::horizon_mod]\nimpl mod_api::Hooks for Comments {}\n",
                native="[[native.mixin]]\nid = 'x'\ntarget = 'game::f'\nkind = 'HEAD'\nhelper = 'h.rs'\n",
                extra={"src/earlier.rs": "//! mentions #[mod_api::horizon_mod] in a comment\n"
                                        "/* #[mod_api::horizon_mod] */\n"},
            )
            staged = fx.stage(files)
            self.assertEqual(staged["hooks"], "mod_comments::__horizon_hooks")
            self.assertIn("crate::hooks()", (fx.pkg_root / "comments/src/lib.rs").read_text())

    def test_mixin_hooks_in_a_private_module_get_a_public_root_wrapper(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            files = mod_files(
                "private_hooks", API_CARGO.format(id="private_hooks"),
                source="mod inner;\n",
                native="[[native.module]]\nid = 'm'\nfile = 'crates/x/src/lib.rs'\nname = 'm'\nsource = 'src/m.rs'\n",
                extra={"src/inner.rs": "#[mod_api::horizon_mod]\nimpl mod_api::Hooks for M {}\n"},
            )
            staged = fx.stage(files)
            self.assertEqual(staged["hooks"], "mod_private_hooks::__horizon_hooks")
            root = (fx.pkg_root / "private_hooks/src/lib.rs").read_text()
            self.assertIn("pub fn __horizon_hooks() -> Box<dyn mod_api::Hooks> { crate::inner::hooks() }", root)

    def test_module_row_is_a_mixin_package(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            native = ("[[native.module]]\nid = 'm'\nfile = 'crates/x/src/lib.rs'\nname = 'm'\n"
                      "source = 'src/module.rs'\n")
            staged = fx.stage(mod_files("mixed", API_CARGO.format(id="mixed"),
                                        native=native, extra={"src/module.rs": "// module\n"}),
                              stem="m")
            self.assertTrue(staged["mixin"])
            self.assertIn('crate-type = ["rlib"]', (fx.pkg_root / "mixed/Cargo.toml").read_text())

    def test_hooks_in_a_submodule_are_qualified_by_the_crate(self):
        self.assertEqual(sdk.hooks_in_crate("crate::hooks", "demo_mod"), "demo_mod::hooks")
        self.assertEqual(sdk.hooks_in_crate("crate::a::hooks", "demo_mod"), "demo_mod::a::hooks")
        self.assertEqual(sdk.hooks_in_crate("other::hooks", "demo_mod"), "other::hooks")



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


class MixinHelpers(unittest.TestCase):
    def test_sdk_dep_sets_default_features_false_and_keeps_optional(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp) / "root"
            work = root / "native-mods-build" / "demo"
            (root / "crates/horizon-mod-api").mkdir(parents=True)
            (root / "crates/horizon-mod-api/Cargo.toml").write_text("[package]\nname = 'horizon-mod-api'\n")
            work.mkdir(parents=True)
            spec = {"path": ".horizon/sdk/api/crates/horizon-mod-api"}
            self.assertEqual(sdk.sdk_dep(spec, "horizon-mod-api", "horizon-mod-api", root, work),
                             'horizon-mod-api = { path = "../../crates/horizon-mod-api", default-features = false }')
            self.assertEqual(sdk.sdk_dep({**spec, "optional": True}, "horizon-mod-api", "horizon-mod-api",
                                         root, work),
                             'horizon-mod-api = { path = "../../crates/horizon-mod-api", '
                             'default-features = false, optional = true }')

    def test_mixin_identity_one_and_many(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            one = tmp / "a.hmod"
            one.write_bytes(b"one")
            two = tmp / "b.hmod"
            two.write_bytes(b"two")
            a = {"id": "alpha", "version": "1.2.3", "path": one}
            self.assertEqual(sdk.mixin_identity([a], "f" * 40, "1.99.1"),
                             ("alpha", "1.2.3", "ffffffffffffffffffffffffffffffffffffffff alpha 1.2.3 1.99.1"))
            b = {"id": "beta", "version": "0.1.0", "path": two}
            import hashlib
            rows = sorted([f"alpha 1.2.3 {sdk.sha256(one)}", f"beta 0.1.0 {sdk.sha256(two)}"])
            version = "set-" + hashlib.sha256("\n".join(rows).encode("utf-8")).hexdigest()[:12]
            self.assertEqual(sdk.mixin_identity([b, a], "f" * 40, "1.99.1"),
                             ("mixins", version, f"{'f' * 40} mixins {version} 1.99.1"))

    def test_patched_manifest_deps_and_common_externs(self):
        packages = [{"id": "alpha", "crate": "alpha_mod"}, {"id": "beta", "crate": "beta_mod"}]
        deps = [
            {"lib": "horizon_client", "package": "horizon-client", "path": "crates/horizon-client"},
            {"lib": "log", "package": "log", "path": "crates/log"},
        ]
        text = sdk.patched_manifest("alpha", "horizon_patched", packages, deps)
        self.assertIn('name = "hzpatch-alpha-horizon_patched"', text)
        self.assertIn('[lib]\nname = "horizon_patched"\npath = "src/lib.rs"\ncrate-type = ["rlib"]', text)
        self.assertIn('alpha_mod = { path = "../alpha", package = "smod-alpha" }', text)
        self.assertIn('beta_mod = { path = "../beta", package = "smod-beta" }', text)
        self.assertIn('horizon_client = { path = "../../crates/horizon-client", package = "horizon-client", '
                      'default-features = false }', text)
        self.assertIn('log = { path = "../../crates/log", package = "log", default-features = false }', text)
        self.assertIn('serde = { version = "1", features = ["derive"] }', text)
        self.assertIn('serde_json = "1"', text)
        self.assertIn('bytemuck = { version = "1", features = ["derive"] }', text)
        self.assertIn('glam = "0.30"', text)
        self.assertNotIn('log = "0.4"', text)
        import tomllib
        data = tomllib.loads(text)
        self.assertEqual(data["dependencies"]["log"]["path"], "../../crates/log")
        for name in ("serde", "serde_json", "bytemuck", "glam", "alpha_mod", "beta_mod"):
            self.assertIn(name, data["dependencies"])

    def test_patched_manifest_includes_registry_deps_named_by_mirrors(self):
        packages = [{"id": "alpha", "crate": "alpha_mod"}]
        deps = [{"lib": "horizon_client", "package": "horizon-client", "path": "crates/horizon-client"}]
        registry = [{"key": "winit", "line": 'winit = { version = "0.30.13", features = ["android-native-activity"] }'}]
        text = sdk.patched_manifest("alpha", "horizon_patched", packages, deps, registry)
        self.assertIn('winit = { version = "0.30.13", features = ["android-native-activity"] }', text)
        import tomllib
        parsed = tomllib.loads(text)
        self.assertEqual(parsed["dependencies"]["winit"]["version"], "0.30.13")
        self.assertEqual(parsed["dependencies"]["winit"]["features"], ["android-native-activity"])
        self.assertEqual(parsed["dependencies"]["horizon_client"]["package"], "horizon-client")
        # Common externs still fill anything the game did not name.
        self.assertIn('serde = { version = "1", features = ["derive"] }', text)
        # A malformed registry dependency from the host tool is refused, not written.
        with self.assertRaises(sdk.Refused):
            sdk.patched_manifest("alpha", "horizon_patched", packages, deps,
                                 [{"key": "bad key", "line": "bad key = 1"}])
        with self.assertRaises(sdk.Refused):
            sdk.patched_manifest("alpha", "horizon_patched", packages, deps,
                                 [{"key": "winit", "line": "other = 1"}])

    def test_library_package_is_the_cargo_package_name(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            mod = {"id": "alpha", "version": "1.2.3", "crate": "alpha", "side": "Both",
                   "hooks": "alpha::hooks",
                   "mixins": [{"id": "r", "kind": "HEAD", "helper": "h.rs", "target": "t"}],
                   "modules": []}
            calls = {}

            def fake_patch(root, out, build, packages):
                calls["packages"] = [p["id"] for p in packages]
                return {"crates": [], "installs": []}

            original = sdk.run_patch
            sdk.run_patch = fake_patch
            try:
                staged = sdk.stage_mixin_set([mod], fx.root, fx.out, "f" * 40, "1.99.1", fx.template)
            finally:
                sdk.run_patch = original
            manifest = (fx.pkg_root / "alpha-library" / "Cargo.toml").read_text()
            package = manifest.splitlines()[1].split('"')[1]
            self.assertEqual(package, "smod-alpha-library")
            self.assertEqual(staged["package"], package)
            self.assertEqual(calls["packages"], ["alpha"])

    def test_library_manifest(self):
        packages = [{"id": "alpha", "crate": "alpha_mod"}]
        text = sdk.library_manifest("alpha", packages, ["horizon_patched"])
        self.assertIn('name = "smod-alpha-library"', text)
        self.assertIn('name = "alpha_library"', text)
        self.assertIn('crate-type = ["dylib"]', text)
        self.assertIn('horizon-mod-api = { path = "../../crates/horizon-mod-api", default-features = false }', text)
        self.assertIn('horizon-mod-host = { path = "../../crates/horizon-mod-host", default-features = false }', text)
        self.assertIn('alpha_mod = { path = "../alpha", package = "smod-alpha" }', text)
        self.assertIn('horizon_patched = { path = "../alpha-patched-horizon_patched", '
                      'package = "hzpatch-alpha-horizon_patched" }', text)
        import tomllib
        tomllib.loads(text)

    def test_library_entry_markers(self):
        with tempfile.TemporaryDirectory() as tmp:
            fx = Fixture(tmp)
            packages = [
                {"id": "alpha", "version": "1.2.3", "side": "Both", "crate": "alpha_mod", "hooks": "alpha_mod::hooks"},
                {"id": "beta", "version": "0.1.0", "side": "Client", "crate": "beta_mod",
                 "hooks": "beta_mod::hooks"},
            ]
            installs = ['("horizon_client::game::tick", &["alpha"], true)']
            entry = sdk.library_entry(fx.template, "f" * 40 + " mixins set-abc 1.99.1", packages, installs)
            self.assertNotIn("/* MOD_", entry)
            self.assertIn('"alpha" => alpha_mod::hooks,', entry)
            self.assertIn('"beta" => beta_mod::hooks,', entry)
            self.assertIn('mod_api::__private::native::BuiltMod { id: "alpha", version: "1.2.3", '
                          'side: mod_api::Side::Both },', entry)
            self.assertIn('mod_api::__private::native::BuiltMod { id: "beta", version: "0.1.0", '
                          'side: mod_api::Side::Client },', entry)
            self.assertIn('        ("horizon_client::game::tick", &["alpha"], true),', entry)
            self.assertIn('b"ffffffffffffffffffffffffffffffffffffffff mixins set-abc 1.99.1\\0"', entry)
            self.assertTrue(entry.endswith("\nextern crate alpha_mod;\n\nextern crate beta_mod;\n"
                                           "\nextern crate horizon_mod_host as _;\n"))

    def test_patch_error_parsing(self):
        good = json.dumps({"dir": "/x", "crates": [], "installs": [], "mods": []})
        self.assertEqual(sdk.parse_patch_output("noise\n" + good + "\n"), json.loads(good))
        self.assertIsNone(sdk.patch_error(good, "", 0, json.loads(good)))
        refused = json.dumps({"error": "E_MIXIN_TARGET: nope"})
        self.assertEqual(sdk.parse_patch_output(refused), {"error": "E_MIXIN_TARGET: nope"})
        self.assertEqual(sdk.patch_error(refused, "", 2, sdk.parse_patch_output(refused)),
                         "E_MIXIN_TARGET: nope")
        self.assertEqual(sdk.patch_error("", "boom", 1, None), "boom")
        self.assertEqual(sdk.patch_error(good, "", 0, None), "horizon-android-patch wrote no result")

    def test_patched_sources_keep_relative_paths_and_skip_cargo_toml(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            src = tmp / "patch/dir"
            (src / "src").mkdir(parents=True)
            (src / "Cargo.toml").write_text("[package]\n")
            (src / "src/lib.rs").write_text("lib")
            (src / "src/extra.rs").write_text("extra")
            target = tmp / "target"
            sdk.copy_patched_sources(src, target)
            self.assertEqual((target / "src/lib.rs").read_text(), "lib")
            self.assertEqual((target / "src/extra.rs").read_text(), "extra")
            self.assertFalse((target / "Cargo.toml").exists())



class StripShippedCopy(unittest.TestCase):
    def test_strips_and_removes_rustc_from_the_shipped_copy(self):
        calls = []
        sdk.strip_library("llvm-strip", "llvm-objcopy", "target/lib.so", "out/lib.so",
                          runner=lambda command: calls.append(list(map(str, command))))
        self.assertEqual(calls, [
            ["llvm-strip", "--strip-unneeded", "-o", "out/lib.so", "target/lib.so"],
            ["llvm-objcopy", "--remove-section=.rustc", "out/lib.so"],
        ])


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
