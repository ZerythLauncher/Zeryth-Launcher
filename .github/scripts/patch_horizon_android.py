#!/usr/bin/env python3
"""Zeryth Android spike: build horizon-client as a NativeActivity cdylib.

Applied to a pinned horizon-rust/horizon checkout in CI (build.yml, job
engine-libs-horizon). Every edit is anchored on current upstream text; a
missing/duplicated anchor fails loudly (pin drift). Idempotent: a second
run changes nothing.

Edits:
1. crates/horizon-client/Cargo.toml: add [lib] name = "horizon"
   (matches AndroidManifest.xml android.app.lib_name="horizon") and
   crate-type = ["cdylib"].
2. crates/horizon-client/src/android_main.rs (new): winit/android-activity
   `android_main(app: AndroidApp)` entry point plus the args helper and the
   `new_event_loop()` helper.
   - Args: the launcher writes <engineHome>/horizon-args.txt and a private
     copy <filesDir>/horizon-args.txt. The shim reads that file (no JNI
     intent read: horizon-client is #![forbid(unsafe_code)] and has no jni
     dependency; AndroidApp exposes vm_as_ptr/activity_as_ptr for JNI only
     through unsafe calls, so we use paths and AndroidApp's safe
     internal_data_path()/external_data_path() instead). Tokens are one per
     line, exactly as written by HorizonEngineLauncher (--game-dir, --home,
     --resources, then --session-file or --name).
     Candidate paths embed applicationId android.zeryth.launcher and the
     launcher's resolveEngineHome layout: the default game home is
     <external files dir>/.minecraft; isolated versions live under
     .minecraft/versions/<name> (unpredictable name), which is why the
     launcher also writes filesDir/horizon-args.txt.
   - App state: AndroidApp is Clone + Send + Sync (android-activity 0.6
     docs), so both the AndroidApp and the token Vec live in OnceLock.
   - Entry flow: mirrors horizon-game::main's engine part
     (horizon_client::entry::prepare() then entry::start(...)) with an
     empty Runtime and empty StartupPackages (spike: no native/wasm mods;
     horizon-mod-host is not linked here and cannot be, it depends on this
     crate).
3. crates/horizon-client/src/lib.rs: expose pub(crate) mod android_main;
   relax #![forbid(unsafe_code)] to #![deny(unsafe_code)] so the single
   #[unsafe(no_mangle)] export can carry #[allow(unsafe_code)] (Rust 2024
   unsafe attributes; no unsafe blocks are added).
4. crates/horizon-client/src/entry.rs: replace std::env::args_os().skip(1)
   with the stored tokens on Android. LaunchArguments::parse reads args
   without a program name (Command::get_args()), so no dummy argv[0] is
   prepended.
5. EventLoop::new() at the three sites that can show the first window
   (loading_screen.rs:44, no_resources.rs:45, resource_loader.rs:440) ->
   crate::android_main::new_event_loop()? (winit 0.30.13
   EventLoopBuilderExtAndroid::with_android_app on Android, EventLoop::new()
   elsewhere).

No home_dir()/dirs::home_dir() assumptions were found in the startup path:
LaunchArguments::parse defaults home to data_dir_with(env)/horizon (HOME,
XDG_DATA_HOME, else temp_dir) and the launcher now passes --home, so no
home fallback patch is needed.
"""
import pathlib
import sys

ROOT = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "horizon-src")
CRATES = ROOT / "crates"
CLIENT = CRATES / "horizon-client"


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        raise SystemExit(f"patch: missing file {path}")
    return path.read_text(encoding="utf-8")


def replace_once(path: pathlib.Path, old: str, new: str, marker: str) -> None:
    text = read(path)
    if marker in text:
        print(f"patch: {path.relative_to(ROOT)}: already applied ({marker!r})")
        return
    hits = text.count(old)
    if hits != 1:
        raise SystemExit(
            f"patch: anchor not unique/found in {path}: {old!r} (count={hits}, pin drift?)"
        )
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    print(f"patch: {path.relative_to(ROOT)}: patched ({marker!r})")


# --- 1. horizon-client Cargo.toml: cdylib named horizon -------------------
cargo = CLIENT / "Cargo.toml"
cargo_text = read(cargo)
LIB_BLOCK = (
    "\n[lib]\n"
    "# Zeryth Android spike: NativeActivity loads android.app.lib_name=\"horizon\".\n"
    'name = "horizon"\n'
    'crate-type = ["cdylib"]\n'
)
if "\n[lib]\n" not in cargo_text:
    anchor = "\n[build-dependencies]\n"
    if cargo_text.count(anchor) != 1:
        raise SystemExit(
            f"patch: Cargo.toml [build-dependencies] anchor not unique/found in {cargo} (pin drift?)"
        )
    cargo.write_text(cargo_text.replace(anchor, LIB_BLOCK + anchor, 1), encoding="utf-8")
    print(f"patch: {cargo.relative_to(ROOT)}: [lib] name=horizon crate-type=cdylib")
else:
    if 'name = "horizon"' not in cargo_text or 'crate-type = ["cdylib"]' not in cargo_text:
        raise SystemExit(f"patch: {cargo} has an unexpected [lib] section (pin drift?)")
    print(f"patch: {cargo.relative_to(ROOT)}: [lib] already patched")

# --- 2. android_main.rs ----------------------------------------------------
ANDROID_MAIN = r'''//! Zeryth Android spike entry point for libhorizon.so (NativeActivity).
//!
//! Generated by .github/scripts/patch_horizon_android.py. The launcher
//! (HorizonEngineLauncher) writes `<engineHome>/horizon-args.txt` and a
//! private copy `<filesDir>/horizon-args.txt`, one argv token per line.
//! The file is located through AndroidApp::internal_data_path() /
//! external_data_path() (safe APIs; no JNI intent read here, as this crate
//! is #![forbid(unsafe_code)] + an allow on the export only) plus the
//! absolute fallbacks for applicationId android.zeryth.launcher below.

use winit::error::EventLoopError;
use winit::event_loop::EventLoop;

#[cfg(target_os = "android")]
use std::path::PathBuf;
#[cfg(target_os = "android")]
use std::sync::OnceLock;
#[cfg(target_os = "android")]
use winit::platform::android::activity::AndroidApp;

#[cfg(target_os = "android")]
static ANDROID_APP: OnceLock<AndroidApp> = OnceLock::new();
#[cfg(target_os = "android")]
static ANDROID_ARGS: OnceLock<Vec<String>> = OnceLock::new();

/// Tokens read from horizon-args.txt; entry::prepare feeds them to the
/// patched LaunchArguments parser on Android.
#[cfg(target_os = "android")]
pub(crate) fn stored_args() -> Vec<String> {
    ANDROID_ARGS.get().cloned().unwrap_or_default()
}

/// Files the launcher may have written, most reliable first.
#[cfg(target_os = "android")]
fn args_file_candidates(app: &AndroidApp) -> Vec<PathBuf> {
    const APP_ID: &str = "android.zeryth.launcher";
    const ARGS_FILE: &str = "horizon-args.txt";
    let mut paths = Vec::new();
    // Private copy written by HorizonEngineLauncher: <filesDir>/horizon-args.txt.
    if let Some(internal) = app.internal_data_path() {
        paths.push(internal.join(ARGS_FILE)); // filesDir/horizon-args.txt
        paths.push(internal.join("files").join(ARGS_FILE)); // dataDir/files/horizon-args.txt
    }
    // Default game home: external files dir + "/.minecraft" (GamePathManager
    // default). resolveEngineHome returns the version dir when isolated and
    // the custom path when set; those names are not predictable, hence the
    // private copy above.
    if let Some(external) = app.external_data_path() {
        paths.push(external.join(".minecraft").join(ARGS_FILE));
    }
    // Absolute fallbacks (primary user; release applicationId).
    for root in [
        format!("/data/user/0/{APP_ID}/files"),
        format!("/data/data/{APP_ID}/files"),
        format!("/storage/emulated/0/Android/data/{APP_ID}/files/.minecraft"),
    ] {
        paths.push(PathBuf::from(root).join(ARGS_FILE));
    }
    paths
}

/// Read the first existing, non-empty horizon-args.txt; otherwise start in a
/// writable private folder so the no-resources screen can still come up.
#[cfg(target_os = "android")]
fn resolve_args(app: &AndroidApp) -> Vec<String> {
    for path in args_file_candidates(app) {
        let Ok(text) = std::fs::read_to_string(&path) else {
            continue;
        };
        let tokens: Vec<String> = text
            .lines()
            .map(str::trim)
            .filter(|line| !line.is_empty())
            .map(str::to_owned)
            .collect();
        if !tokens.is_empty() {
            eprintln!("Horizon spike: args from {}", path.display());
            return tokens;
        }
    }
    let fallback = app
        .internal_data_path()
        .unwrap_or_else(|| PathBuf::from("/data/local/tmp"))
        .join("horizon_home");
    let _ = std::fs::create_dir_all(&fallback);
    let dir = fallback.to_string_lossy().into_owned();
    eprintln!("Horizon spike: no horizon-args.txt; fallback game dir {dir}");
    vec![
        "--game-dir".to_owned(),
        dir.clone(),
        "--home".to_owned(),
        dir,
    ]
}

/// winit/android-activity entry point (NativeActivity thread): exported,
/// unmangled, "Rust" ABI `fn android_main(app: AndroidApp)`.
#[cfg(target_os = "android")]
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub fn android_main(app: AndroidApp) {
    let _ = ANDROID_ARGS.set(resolve_args(&app));
    let _ = ANDROID_APP.set(app);
    // Same engine flow as horizon-game::main(), without horizon-mod-host
    // (spike: no native or wasm mods; Runtime/StartupPackages are empty).
    let startup = crate::entry::prepare();
    crate::entry::start(
        horizon_mod_package::runtime::Runtime::default(),
        |_native, _launch| (horizon_mod_package::selection::StartupPackages::read(&[]), ()),
        crate::entry::CodeRuntime {
            refusal: |_| None,
            startup_refused: |_| false,
        },
        startup,
    );
}

/// Event loop for the loading and no-resources screens. Android requires the
/// AndroidApp from android_main (EventLoopBuilderExtAndroid::with_android_app,
/// winit 0.30.13); other targets keep EventLoop::new().
pub(crate) fn new_event_loop() -> Result<EventLoop<()>, EventLoopError> {
    #[cfg(target_os = "android")]
    {
        use winit::platform::android::EventLoopBuilderExtAndroid;
        let app = ANDROID_APP
            .get()
            .cloned()
            .expect("android_main stores the AndroidApp before the event loop");
        let mut builder = EventLoop::builder();
        builder.with_android_app(app);
        builder.build()
    }
    #[cfg(not(target_os = "android"))]
    {
        EventLoop::new()
    }
}
'''
am_path = CLIENT / "src" / "android_main.rs"
if am_path.is_file() and am_path.read_text(encoding="utf-8") == ANDROID_MAIN:
    print(f"patch: {am_path.relative_to(ROOT)}: already present")
else:
    am_path.write_text(ANDROID_MAIN, encoding="utf-8")
    print(f"patch: {am_path.relative_to(ROOT)}: written")

# --- 3. lib.rs: module + relax forbid for the unsafe attribute ------------
lib_rs = CLIENT / "src" / "lib.rs"
replace_once(
    lib_rs,
    "pub mod entry;\n",
    "pub mod entry;\npub(crate) mod android_main;\n",
    "pub(crate) mod android_main;",
)
lib_text = read(lib_rs)
if "#![forbid(unsafe_code)]" in lib_text:
    if lib_text.count("#![forbid(unsafe_code)]") != 1:
        raise SystemExit(f"patch: forbid(unsafe_code) not unique in {lib_rs} (pin drift?)")
    lib_rs.write_text(
        lib_text.replace(
            "#![forbid(unsafe_code)]",
            "// Zeryth Android spike: deny (not forbid) so the one exported\n"
            "// android_main can carry #[allow(unsafe_code)] for #[unsafe(no_mangle)].\n"
            "#![deny(unsafe_code)]",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {lib_rs.relative_to(ROOT)}: forbid(unsafe_code) -> deny(unsafe_code)")
elif "#![deny(unsafe_code)]" in lib_text:
    print(f"patch: {lib_rs.relative_to(ROOT)}: deny(unsafe_code) already present")
else:
    raise SystemExit(f"patch: unsafe_code lint attribute not found in {lib_rs} (pin drift?)")

# --- 4. entry.rs: stored args on Android -----------------------------------
entry_rs = CLIENT / "src" / "entry.rs"
replace_once(
    entry_rs,
    "        let mut command = std::process::Command::new(std::env::current_exe()?);\n"
    "        command.args(std::env::args_os().skip(1));\n",
    "        let mut command = std::process::Command::new(std::env::current_exe()?);\n"
    "        // Zeryth Android spike: NativeActivity has no useful argv; tokens\n"
    "        // come from horizon-args.txt via android_main::stored_args().\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        command.args(crate::android_main::stored_args());\n"
    "        #[cfg(not(target_os = \"android\"))]\n"
    "        command.args(std::env::args_os().skip(1));\n",
    "crate::android_main::stored_args()",
)

# --- 5. EventLoop::new() -> new_event_loop() at the three window sites -----
# loading_screen.rs:44, no_resources.rs:45, resource_loader.rs:440.
for rel, old, new in [
    (
        "src/game/runtime/loading_screen.rs",
        "    let result = EventLoop::new()?.run_app(&mut app);\n",
        "    let result = crate::android_main::new_event_loop()?.run_app(&mut app);\n",
    ),
    (
        "src/game/runtime/no_resources.rs",
        "    EventLoop::new()?.run_app(&mut app)?;\n",
        "    crate::android_main::new_event_loop()?.run_app(&mut app)?;\n",
    ),
    (
        "src/game/runtime/resource_loader.rs",
        "    let result = EventLoop::new()?.run_app(&mut app);\n",
        "    let result = crate::android_main::new_event_loop()?.run_app(&mut app);\n",
    ),
]:
    replace_once(CLIENT / rel, old, new, "crate::android_main::new_event_loop()")

print("patch: done")
