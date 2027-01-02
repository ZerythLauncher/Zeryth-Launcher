#!/usr/bin/env python3
"""Zeryth Android spike: build horizon-client as a NativeActivity cdylib.

Applied to a pinned horizon-rust/horizon checkout in CI (build.yml, job
engine-libs-horizon). Every edit is anchored on current upstream text; a
missing/duplicated anchor fails loudly (pin drift). Idempotent: a second
run changes nothing.

Edits:
1. crates/horizon-game/Cargo.toml: add [lib] name = "horizon" (matches
   AndroidManifest.xml android.app.lib_name="horizon") and
   crate-type = ["cdylib"]; horizon-client stays a normal rlib dependency.
2. crates/horizon-client/src/android_main.rs (new): helpers for the Android
   entry (resolve_and_store of the AndroidApp + args, bootlog milestone
   logger, `new_event_loop()`), exported for horizon-game's android_main.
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
3. crates/horizon-client/src/lib.rs: expose pub mod android_main.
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
6. H4: horizon-client's android_main.rs keeps the helpers (bootlog, args,
   statics, new_event_loop) and exposes resolve_and_store(app); the cdylib is
   now horizon-game ([lib] name=horizon, crate-type=cdylib) with its own
   src/android_main.rs: an .init_array constructor sets RUST_MIN_STACK=144MiB
   for the glue android_main thread (JNI_OnLoad kept for loadLibrary paths),
   panic hook -> horizon_client::android_main::
   resolve_and_store -> horizon_game::main() (give_menu_look + mod-host
   registrations + entry::prepare/start). horizon-game's main() skips
   horizon_guest_stack::prepare_main/exit_if_compile_child on Android
   (GuestStackUnavailable: stack inspection is unsupported there).
9. C1 (MCPE touch wiring): Game gains touch_controls (TouchControls),
   zeryth_overlay_checked/zeryth_overlay (the launcher's zeryth-controls.json
   marker, refreshed <= once a second; missing = MCPE); Touch events in play
   feed TouchControls (look through MouseLook::add_motion with only the
   captured/focused gate bypassed), poll_pads merges poll_state() into the
   controller state and dispatches key_events()/take_tap(); the HUD draws the
   controls while mcpe_touch_active(); Resized updates the viewport; the H7
   synthesis at loading_screen::App and Game::window_event is skipped while
   TouchControls own play.
   Bootlog: first 5 `mcpe touch`, first `mcpe pad`, first `mcpe draw`.
10. C2 (complete MCPE scheme surface): the Options > Controls page gains an
   Android-only "Touch Controls..." button opening Page::Touch (all four
   Mode::SCHEMES in Starling's order/labels, the toggles and sliders
   touch::Settings shares with Starling's options page); changes edit
   Settings::touch, and options.rs saves the live layout to horizon-touch.json
   and updates TouchControls; a changed layout saves to horizon-touch.json on the
   options' Changed/Close (bootlog `touch settings saved mode=.. split=..`).
   Hotbar taps select the slot via the number-key path (`mcpe hotbar slot=n`);
   Chat/Settings/Debug/Perspective buttons dispatch as their key shortcuts
   (`mcpe button ...`); a tap scheme aims a tap at its own surface point,
   which rides the queued click into the action that consumes it; touch look
   gets Starling's 1.75x/0.15-floor mobile sensitivity ratio.
11. C3 (JNI bridge): HorizonActivity's natives (HorizonActivity.kt) call
   horizon-client android_main zeryth_* queues (touch, look, custom tokens,
   held set, playing/FPS/ball/reload/editor); horizon-game's android_main.rs
   exports the JNI symbols and adds jni 0.21.1 for the target. Game drains them
   in poll_pads (zeryth_drain): synthetic touches replay as WindowEvent::Touch
   (the C1 touch path in play via zeryth_jni_touch, H7 cursor/click synthesis in
   menus), look drags go through C1's mcpe_apply_look, tokens through
   mapped_key/mouse_mapping/debug_key/mapped_key_event, held tokens fold into
   the PadState as Starling's does; playing/FPS are published per frame; reload
   rereads horizon-touch.json.
12. C4 (overlay host + zeryth suppression): the launcher hosts
   ZerythControlsOverlay on HorizonActivity (same NativeActivity hosting as
   StarlingActivity: onResume sync/resume, onPause pause, onDestroy destroy)
   and the engine mirrors Starling's zeryth_controls() gate: touch.rs gains
   set_zeryth_controls/zeryth_controls; draw(), control_at(),
   control_at_point() and custom_at() suppress the in-engine MCPE controls
   while the marker is present; update() keeps running so look, hotbar taps
   and fingers still work; Game::zeryth_overlay_refresh mirrors the marker
   into the static and bootlogs transitions (`zeryth suppression on/off`).
   Horizon's crosshair is always drawn (no touch_hides_crosshair equivalent)
   and the vendored touch draw has no hub button (BALL stays stored-only).
13. C5 (MCPE layout editor port): touch/editor.rs (generated) ports
   Starling's android_controls/editor.rs state machine to Horizon's vendored
   Settings/Placement/CustomButton + HudBatch: drag-move, corner resize handle,
   size/opacity sliders with apply-all, palette with hidden/ghost toggling,
   add custom button, key picker (game actions + keyboard keys, taps or
   captured keys), undo/redo (40), reset current mode, save to
   horizon-touch.json, save-as/load presets as <slug>.json beside it with
   platform-IME name entry, Back confirm. TouchControls gains editor/
   editor_notices/settings_path; update() routes fingers to the editor first
   and poll_state is neutral; draw() draws editor chrome instead of controls.
   Entry point: the C3 hub editor flag consumed in zeryth_drain (was a
   placeholder) replacing "zeryth jni hub editor requested" with the real
   open; zeryth_overlay_refresh closes+discards an open editor when the
   overlay becomes active; keyboard (Back/capture/text) and IME hooks.
14. H9 (dead touches / tap semantics / crosshair / customize):
   panel hosting parity with Starling kept (parameters identical; Kotlin adds
   panel touchable/marker/playing transition logs); tap semantics fixed to
   Starling's mobile_controls/mod.rs:375-406: hold_uses_item is Starling's
   mobile_hold_uses_item (food/bow/rocket, not item_uses_on_tap), projectile_
   crosshair, short tap = key.use press (or attack an entity under the tap),
   hold_uses_item short tap does nothing; a long press aims at the held point
   across polls (the touch engine keeps it for held actions and visuals) and
   rides the pad trigger merge (LeftTrigger key.use / RightTrigger key.attack); HUD
   crosshair hidden in the tap schemes while MCPE owns play (Starling
   touch_hides_crosshair, forced shown under the overlay); hub Customize
   refreshes the marker stat now and opens the editor when MCPE owns touch
   (refusal bootlog otherwise); Page::Touch shows a ZL2-overlay banner
   and no rows while the overlay is active (Starling hub disables engine
   controls there); bootlogs: mcpe_active/overlay/mode transitions, tap aim
   set (first 5), tap hold start/end (first 5). The pad pipeline's
   hardware-off early return no longer skips the MCPE touch feed.
8. H7 touch: android_main.rs gains touch_events() (first 5 touches logged to
   horizon-boot.log, Touch -> CursorMoved + MouseInput Left synthesis) called
   from loading_screen::App, window_handler::Game and no_resources::Missing.
7. Black-screen diagnosis (H2-diag): android_main.rs gains a best-effort
   file milestone logger `bootlog(msg)` (elapsed ms since android_main entry,
   append to <external_data_path>/horizon-boot.log, <internal_data_path>/
   horizon-boot.log and <--game-dir>/horizon-boot.log), plus bootlog calls
   inserted at anchored points in entry.rs (prepare/start), game.rs
   (missing_resources branch), no_resources.rs (show/atlas/resumed/window/
   renderer/draw), loading_screen.rs (run_event_loop) and new_event_loop.
   Rust stderr is invisible on the device; the log file is the only channel.
   No behavior changes: every insertion only logs and keeps the original
   expressions/results.
"""
import pathlib
import shutil
import sys

ROOT = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "horizon-src")
CRATES = ROOT / "crates"
CLIENT = CRATES / "horizon-client"
UI = CRATES / "horizon-client-ui"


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


# --- 1b. Re-home the touch module (upstream moved it render -> ui; move it back).
# At the pinned fbf1ec3 (launcher 0.2.156) the touch controls lived in
# horizon-client-render and every Zeryth patch targets that crate. At 766fbfb
# (launcher 0.2.179) upstream moved the module to horizon-client-ui (the files
# are byte-identical; only the crate home changed). Restore the render location
# so the C1/C2/C5/H9+ patches keep their anchors, then re-point the few
# upstream references. Idempotent: a second run finds the module already home.
def _touch_moved() -> bool:
    return (CRATES / "horizon-client-render" / "src" / "touch.rs").is_file()


if not _touch_moved():
    src_touch = UI / "src" / "touch"
    if not (UI / "src" / "touch.rs").is_file() or not src_touch.is_dir():
        raise SystemExit("patch: missing crates/horizon-client-ui/src/touch (pin drift?)")
    shutil.move(
        str(UI / "src" / "touch.rs"),
        str(CRATES / "horizon-client-render" / "src" / "touch.rs"),
    )
    shutil.move(str(src_touch), str(CRATES / "horizon-client-render" / "src" / "touch"))
    print("patch: moved horizon-client-ui/src/touch -> horizon-client-render/src/touch")
    for candidate in sorted(CRATES.rglob("*.rs")):
        try:
            text0 = candidate.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            continue
        if "horizon_client_ui::touch" in text0:
            candidate.write_text(
                text0.replace("horizon_client_ui::touch", "horizon_client_render::touch"),
                encoding="utf-8",
            )
    print("patch: re-pointed horizon_client_ui::touch -> horizon_client_render::touch")
    # render lib.rs: declare the module (alphabetical; touch sits between trims and ui).
    replace_once(
        CRATES / "horizon-client-render" / "src" / "lib.rs",
        "pub mod trims;\npub mod ui;\n",
        "pub mod trims;\npub mod touch;\npub mod ui;\n",
        "pub mod touch;",
    )
    # ui lib.rs: drop the moved module and keep `horizon_client_ui::touch`
    # public (horizon-client-lib re-exports it) and `crate::touch` resolving
    # for the C2 options page.
    replace_once(
        UI / "src" / "lib.rs",
        "};\n\n#[cfg(any(test, feature = \"test-support\"))]\n",
        "};\n\npub use horizon_client_render::touch;\n\n#[cfg(any(test, feature = \"test-support\"))]\n",
        "pub use horizon_client_render::touch;",
    )
    ui_lib_text = (UI / "src" / "lib.rs").read_text(encoding="utf-8")
    if "pub mod touch;\n" in ui_lib_text:
        (UI / "src" / "lib.rs").write_text(
            ui_lib_text.replace("pub mod touch;\n", ""), encoding="utf-8"
        )
        print("patch: crates/horizon-client-ui/src/lib.rs: removed pub mod touch")
else:
    print("patch: touch already in horizon-client-render")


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
pub use winit::platform::android::activity::AndroidApp;

#[cfg(target_os = "android")]
static ANDROID_APP: OnceLock<AndroidApp> = OnceLock::new();
#[cfg(target_os = "android")]
static ANDROID_ARGS: OnceLock<Vec<String>> = OnceLock::new();
#[cfg(target_os = "android")]
static BOOT_START: OnceLock<std::time::Instant> = OnceLock::new();

/// Boot milestone log for the Android spike (Rust stderr is invisible on the
/// device). Appends "<elapsed_ms> <msg>\n" to every writable candidate:
/// <external_data_path>/horizon-boot.log (the launcher's File Manager root),
/// <internal_data_path>/horizon-boot.log, and once args are stored
/// <--game-dir>/horizon-boot.log. Best effort: errors are ignored, never
/// panics, no unsafe code. Non-Android builds: no-op.
pub fn bootlog(msg: &str) {
    #[cfg(target_os = "android")]
    {
        use std::io::Write;
        static LOG_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
        let _guard = LOG_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let elapsed_ms = BOOT_START
            .get_or_init(std::time::Instant::now)
            .elapsed()
            .as_millis();
        let line = format!("{elapsed_ms} {msg}\n");
        for path in bootlog_paths() {
            if let Some(parent) = path.parent() {
                let _ = std::fs::create_dir_all(parent);
            }
            if let Ok(mut file) = std::fs::OpenOptions::new()
                .create(true)
                .append(true)
                .open(&path)
            {
                let _ = file.write_all(line.as_bytes());
            }
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = msg;
    }
}

#[cfg(target_os = "android")]
fn bootlog_paths() -> Vec<PathBuf> {
    let mut paths = Vec::new();
    let Some(app) = ANDROID_APP.get() else {
        return paths;
    };
    if let Some(external) = app.external_data_path() {
        paths.push(external.join("horizon-boot.log"));
    }
    if let Some(internal) = app.internal_data_path() {
        paths.push(internal.join("horizon-boot.log"));
    }
    if let Some(args) = ANDROID_ARGS.get() {
        let mut iter = args.iter();
        while let Some(tok) = iter.next() {
            if tok == "--game-dir" {
                if let Some(dir) = iter.next() {
                    paths.push(PathBuf::from(dir).join("horizon-boot.log"));
                }
            }
        }
    }
    paths
}

/// Args for the log line: the token after --session-file is shown as <path>.
#[cfg(target_os = "android")]
fn display_args(tokens: &[String]) -> String {
    let mut out: Vec<String> = Vec::with_capacity(tokens.len());
    let mut redact_next = false;
    for token in tokens {
        if redact_next {
            out.push("<path>".to_owned());
            redact_next = false;
            continue;
        }
        out.push(token.clone());
        redact_next = token == "--session-file";
    }
    out.join(" ")
}

/// Android delivers finger touches only as `WindowEvent::Touch`: winit
/// 0.30.13's Android backend maps every MotionEvent to Touch
/// (`platform_impl/android/mod.rs` handle_input_event; it never emits
/// MouseInput/CursorMoved, and its `_ => None // TODO mouse events` arm drops
/// other mouse actions). Horizon's menus/buttons are driven by CursorMoved +
/// MouseInput Left, so translate a touch here: Started -> CursorMoved + left
/// press, Moved -> CursorMoved, Ended -> CursorMoved + left release,
/// Cancelled -> nothing. Callers consume the Touch and dispatch these through
/// the same window_event handlers, so cursor, hover, drags and clicks use the
/// single existing logic. Logs the first 5 touches (delivery + coordinates).
pub(crate) fn touch_events(event: &winit::event::WindowEvent) -> Vec<winit::event::WindowEvent> {
    use winit::event::{ElementState, MouseButton, TouchPhase, WindowEvent};
    let WindowEvent::Touch(touch) = event else {
        return Vec::new();
    };
    static TOUCH_LOG_COUNT: std::sync::atomic::AtomicU32 =
        std::sync::atomic::AtomicU32::new(0);
    let n = TOUCH_LOG_COUNT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let phase = match touch.phase {
        TouchPhase::Started => "Started",
        TouchPhase::Moved => "Moved",
        TouchPhase::Ended => "Ended",
        TouchPhase::Cancelled => "Cancelled",
    };
    if n < 5 {
        bootlog(&format!(
            "touch #{n} phase={phase} pos=({:.1},{:.1})",
            touch.location.x, touch.location.y
        ));
    }
    match touch.phase {
        TouchPhase::Started => vec![
            WindowEvent::CursorMoved {
                device_id: touch.device_id,
                position: touch.location,
            },
            WindowEvent::MouseInput {
                device_id: touch.device_id,
                state: ElementState::Pressed,
                button: MouseButton::Left,
            },
        ],
        TouchPhase::Moved => vec![WindowEvent::CursorMoved {
            device_id: touch.device_id,
            position: touch.location,
        }],
        TouchPhase::Ended => vec![
            WindowEvent::CursorMoved {
                device_id: touch.device_id,
                position: touch.location,
            },
            WindowEvent::MouseInput {
                device_id: touch.device_id,
                state: ElementState::Released,
                button: MouseButton::Left,
            },
        ],
        TouchPhase::Cancelled => Vec::new(),
    }
}

/// Zeryth C1 (MCPE touch wiring): the launcher's control-style marker
/// `zeryth-controls.json` lives in the game dir (Kotlin `gameHome`; the
/// engine's cwd is `--game-dir`, the same folder). Present = the ZL2/ZL1
/// overlay owns controls; absent = the in-engine MCPE touch controls do.
pub(crate) fn zeryth_controls_present(game_dir: &std::path::Path) -> bool {
    game_dir.join("zeryth-controls.json").is_file()
}

/// Zeryth C1: bootlog the first in-world MCPE touch updates (first 5), with
/// normalized position and the look delta TouchControls returned.
pub(crate) fn mcpe_log_touch(
    id: u64,
    phase: winit::event::TouchPhase,
    point: [f32; 2],
    delta: [f32; 2],
) {
    use std::sync::atomic::{AtomicU32, Ordering};
    static COUNT: AtomicU32 = AtomicU32::new(0);
    let n = COUNT.fetch_add(1, Ordering::Relaxed);
    if n >= 5 {
        return;
    }
    let phase = match phase {
        winit::event::TouchPhase::Started => "Started",
        winit::event::TouchPhase::Moved => "Moved",
        winit::event::TouchPhase::Ended => "Ended",
        winit::event::TouchPhase::Cancelled => "Cancelled",
    };
    bootlog(&format!(
        "mcpe touch #{n} id={id} phase={phase} pos=({:.4},{:.4}) delta=({:.5},{:.5})",
        point[0], point[1], delta[0], delta[1]
    ));
}

/// Zeryth C1: bootlog the first merged touch PadState (buttons/axes).
pub(crate) fn mcpe_log_pad(state: &crate::gamepad::PadState, aim: Option<[f32; 2]>) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if LOGGED.swap(true, Ordering::Relaxed) {
        return;
    }
    bootlog(&format!(
        "mcpe pad buttons=0x{:x} triggers=({:.2},{:.2}) left=({:.2},{:.2}) right=({:.2},{:.2}) aim={:?}",
        state.buttons,
        state.triggers[0],
        state.triggers[1],
        state.left[0],
        state.left[1],
        state.right[0],
        state.right[1],
        aim
    ));
}

/// Zeryth C1: bootlog the first in-world MCPE controls draw.
pub(crate) fn mcpe_log_draw() {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        bootlog("mcpe draw first call");
    }
}

/// Zeryth C2: bootlog the first in-world MCPE hotbar tap (slot 0..8).
pub(crate) fn mcpe_log_hotbar(slot: usize) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        bootlog(&format!("mcpe hotbar slot={slot}"));
    }
}

/// Zeryth H9: bootlog the first 5 tap-scheme aims set (short tap or hold).
pub(crate) fn mcpe_log_tap_aim(point: [f32; 2], mode: &str) {
    use std::sync::atomic::{AtomicU32, Ordering};
    static COUNT: AtomicU32 = AtomicU32::new(0);
    if COUNT.fetch_add(1, Ordering::Relaxed) < 5 {
        bootlog(&format!(
            "tap aim set=({:.4},{:.4}) mode={mode}",
            point[0], point[1]
        ));
    }
}

/// Zeryth H9: bootlog the first 5 long-press (hold) starts and ends.
pub(crate) fn mcpe_log_tap_hold(start: bool, aim: Option<[f32; 2]>) {
    use std::sync::atomic::{AtomicU32, Ordering};
    static COUNT: AtomicU32 = AtomicU32::new(0);
    if COUNT.fetch_add(1, Ordering::Relaxed) < 5 {
        bootlog(&format!(
            "tap hold {} aim={aim:?}",
            if start { "start" } else { "end" }
        ));
    }
}

/// Zeryth C2: bootlog the first use of each on-screen icon button.
pub(crate) fn mcpe_log_button(name: &'static str) {
    use std::sync::atomic::{AtomicU32, Ordering};
    static SEEN: AtomicU32 = AtomicU32::new(0);
    let bit = match name {
        "chat" => 1,
        "settings" => 2,
        "debug" => 4,
        "perspective" => 8,
        _ => return,
    };
    if SEEN.fetch_or(bit, Ordering::Relaxed) & bit == 0 {
        bootlog(&format!("mcpe button {name}"));
    }
}

/// Zeryth H10b: the hub's "Engine Touch Settings" request: open the engine's
/// Options page at Page::Touch. Consumed in poll_pads' JNI drain.
pub static ZERYTH_TOUCH_SETTINGS: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

pub fn zeryth_request_touch_settings() {
    ZERYTH_TOUCH_SETTINGS.store(true, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_take_touch_settings() -> bool {
    ZERYTH_TOUCH_SETTINGS.swap(false, std::sync::atomic::Ordering::SeqCst)
}

/// Zeryth H14: bootlog the bundled MCPE touch textures found in the HUD
/// atlas (sprites gui/bedrock/*) against the bundled pack total. Nothing is
/// drawn as rect art when one is missing: the control is skipped, so this
/// line is how a short pack shows up.
pub(crate) fn mcpe_log_touch_textures(count: usize) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        let total = horizon_client_render::touch::TOUCH_TEXTURE_TOTAL;
        let missing = total.saturating_sub(count);
        if missing == 0 {
            bootlog(&format!(
                "touch textures loaded count={count} expected={total}"
            ));
        } else {
            bootlog(&format!(
                "touch textures loaded count={count} expected={total} missing={missing}"
            ));
        }
    }
}

/// Zeryth H10a: bootlog the first MCPE "..." drawer action token.
pub(crate) fn mcpe_log_drawer_action(token: &str) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        bootlog(&format!("mcpe drawer action {token}"));
    }
}

/// Zeryth C3: JNI bridge from HorizonActivity's natives (the launcher's
/// ZL1/ZL2 controls overlay) to the game loop. Mutexes are only held for a
/// push/take, never across JNI or game logic; bounded so a stuck producer
/// cannot grow them without bound.
pub static ZERYTH_TOUCH: std::sync::Mutex<Vec<(i32, i32, f32, f32)>> =
    std::sync::Mutex::new(Vec::new());
pub static ZERYTH_TOUCH_LOOK: std::sync::Mutex<Vec<[f32; 2]>> =
    std::sync::Mutex::new(Vec::new());
pub static ZERYTH_CUSTOM_TAPS: std::sync::Mutex<Vec<String>> =
    std::sync::Mutex::new(Vec::new());
pub static ZERYTH_CUSTOM_STATES: std::sync::Mutex<Vec<(String, bool)>> =
    std::sync::Mutex::new(Vec::new());
pub static ZERYTH_HELD: std::sync::Mutex<std::collections::BTreeSet<String>> =
    std::sync::Mutex::new(std::collections::BTreeSet::new());
pub static ZERYTH_PLAYING: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
pub static ZERYTH_FPS: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(0);
pub static ZERYTH_CURSOR_SHAPE: std::sync::atomic::AtomicI32 =
    std::sync::atomic::AtomicI32::new(0);
pub static ZERYTH_BALL_VISIBLE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
pub static ZERYTH_TOUCH_RELOAD: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
pub static ZERYTH_EDITOR: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
/// Zeryth: launcher hub/recorder start in flight; pause_if_inactive and
/// Android suspend must not open the pause screen while it holds focus loss.
pub static ZERYTH_HUB_OPEN: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

/// Synthetic touches from the overlay (action 0=down, 1=move, 2=up,
/// 3=cursor move for menus; x/y are fractions of the drawable surface).
pub fn zeryth_push_touch_event(action: i32, pointer: i32, x: f32, y: f32) {
    if !(x.is_finite() && y.is_finite()) {
        return;
    }
    {
        use std::sync::atomic::{AtomicBool, Ordering};
        static FIRST: AtomicBool = AtomicBool::new(false);
        if !FIRST.swap(true, Ordering::Relaxed) {
            bootlog("zeryth jni first touch");
        }
        if action == 3 {
            // Zeryth H11: the launcher's virtual mouse cursor (CURSOR_MOVE).
            static FIRST_CURSOR: AtomicBool = AtomicBool::new(false);
            if !FIRST_CURSOR.swap(true, Ordering::Relaxed) {
                bootlog("zeryth jni first cursor-move");
            }
        }
    }
    if let Ok(mut queue) = ZERYTH_TOUCH.lock() {
        if queue.len() < 128 {
            queue.push((action, pointer, x, y));
        }
    }
}

pub fn zeryth_take_touch_events() -> Vec<(i32, i32, f32, f32)> {
    ZERYTH_TOUCH
        .lock()
        .map(|mut queue| std::mem::take(&mut *queue))
        .unwrap_or_default()
}

/// Zeryth H19: the menu touch pointer. Out of play the first finger is a
/// desktop mouse: it lands the cursor where it touches, a lift where it
/// landed clicks, a vertical drag scrolls the list under it with wheel
/// events sized so the list follows the finger, and a sideways drag (or a
/// drag that started on a scrollbar, or a hold on an item screen) presses
/// and drags as a held mouse button does. Other fingers are ignored.
pub enum ZerythMenuOp {
    Cursor(f32, f32),
    Press,
    Release,
    Wheel(f32),
}

pub struct ZerythMenuPointer {
    finger: u64,
    start: [f32; 2],
    last: [f32; 2],
    down: std::time::Instant,
    gesture: u8,
    slop: f32,
    drag: bool,
    scroll_only: bool,
    slider: bool,
    hold_presses: bool,
    scroll_scale: f32,
}

pub static ZERYTH_MENU_POINTER: std::sync::Mutex<Option<ZerythMenuPointer>> =
    std::sync::Mutex::new(None);

/// Zeryth H19: a menu finger landed. `slop` is the window-pixel travel before
/// a tap becomes a scroll or a drag; `scroll_scale` turns a window pixel of
/// finger travel into the wheel pixels that move a list the same distance.
#[allow(clippy::too_many_arguments)]
pub fn zeryth_menu_start(
    id: u64,
    x: f32,
    y: f32,
    slop: f32,
    scroll_scale: f32,
    drag: bool,
    scroll_only: bool,
    slider: bool,
    hold_presses: bool,
) -> Vec<ZerythMenuOp> {
    let mut guard = match ZERYTH_MENU_POINTER.lock() {
        Ok(guard) => guard,
        Err(_) => return Vec::new(),
    };
    if guard.is_some() {
        return Vec::new();
    }
    *guard = Some(ZerythMenuPointer {
        finger: id,
        start: [x, y],
        last: [x, y],
        down: std::time::Instant::now(),
        gesture: 0,
        slop,
        drag,
        scroll_only,
        slider,
        hold_presses,
        scroll_scale,
    });
    vec![ZerythMenuOp::Cursor(x, y)]
}

pub fn zeryth_menu_move(id: u64, x: f32, y: f32) -> Vec<ZerythMenuOp> {
    let mut guard = match ZERYTH_MENU_POINTER.lock() {
        Ok(guard) => guard,
        Err(_) => return Vec::new(),
    };
    let Some(pointer) = guard.as_mut() else {
        return Vec::new();
    };
    if pointer.finger != id {
        return Vec::new();
    }
    let mut out = Vec::new();
    if pointer.gesture == 0 {
        let (dx, dy) = (x - pointer.start[0], y - pointer.start[1]);
        if dx.hypot(dy) > pointer.slop {
            let sideways = if pointer.slider {
                dx.abs() > 2.0 * dy.abs()
            } else {
                dy.abs() <= dx.abs()
            };
            if pointer.scroll_only || (!sideways && !pointer.drag) {
                pointer.gesture = 1;
                // Scrolling picks up from where the finger landed.
                pointer.last = pointer.start;
            } else {
                pointer.gesture = 2;
                out.push(ZerythMenuOp::Press);
            }
        }
    }
    match pointer.gesture {
        1 => out.push(ZerythMenuOp::Wheel((y - pointer.last[1]) * pointer.scroll_scale)),
        2 => out.push(ZerythMenuOp::Cursor(x, y)),
        _ => {}
    }
    pointer.last = [x, y];
    out
}

/// Zeryth H19: a finger held still past 300 ms presses (item drags on the
/// inventory and creative screens), as a held mouse button does.
pub fn zeryth_menu_hold() -> Vec<ZerythMenuOp> {
    let mut guard = match ZERYTH_MENU_POINTER.lock() {
        Ok(guard) => guard,
        Err(_) => return Vec::new(),
    };
    let Some(pointer) = guard.as_mut() else {
        return Vec::new();
    };
    if pointer.hold_presses
        && pointer.gesture == 0
        && pointer.down.elapsed() >= std::time::Duration::from_millis(300)
    {
        pointer.gesture = 2;
        return vec![ZerythMenuOp::Press];
    }
    Vec::new()
}

/// Zeryth H19: whether `id` is the menu pointer's finger.
pub fn zeryth_menu_owned(id: u64) -> bool {
    ZERYTH_MENU_POINTER
        .lock()
        .map(|guard| guard.as_ref().is_some_and(|pointer| pointer.finger == id))
        .unwrap_or(false)
}

/// Zeryth H19: the finger's lift (or cancel). `None` when this finger is not
/// the menu pointer; the ops end the gesture wherever it landed, even in
/// play: a menu press must not stay held in the physical button set.
pub fn zeryth_menu_end(id: u64, x: f32, y: f32, cancelled: bool) -> Option<Vec<ZerythMenuOp>> {
    let mut guard = match ZERYTH_MENU_POINTER.lock() {
        Ok(guard) => guard,
        Err(_) => return None,
    };
    if guard.as_ref().is_none_or(|pointer| pointer.finger != id) {
        return None;
    }
    let Some(pointer) = guard.take() else {
        return None;
    };
    Some(match pointer.gesture {
        0 if !cancelled => vec![
            ZerythMenuOp::Cursor(x, y),
            ZerythMenuOp::Press,
            ZerythMenuOp::Release,
        ],
        2 => vec![ZerythMenuOp::Cursor(x, y), ZerythMenuOp::Release],
        _ => Vec::new(),
    })
}

/// Look drags from the overlay (surface fractions, as TouchControls::update
/// returns them).
pub fn zeryth_push_touch_look(dx: f32, dy: f32) {
    if !(dx.is_finite() && dy.is_finite()) {
        return;
    }
    {
        use std::sync::atomic::{AtomicBool, Ordering};
        static FIRST: AtomicBool = AtomicBool::new(false);
        if !FIRST.swap(true, Ordering::Relaxed) {
            bootlog("zeryth jni first look");
        }
    }
    if let Ok(mut queue) = ZERYTH_TOUCH_LOOK.lock() {
        if queue.len() < 64 {
            queue.push([dx, dy]);
        }
    }
}

pub fn zeryth_take_touch_look() -> Vec<[f32; 2]> {
    ZERYTH_TOUCH_LOOK
        .lock()
        .map(|mut queue| std::mem::take(&mut *queue))
        .unwrap_or_default()
}

/// One-shot custom-input tokens (taps) from the overlay/hub.
pub fn zeryth_push_custom_input(token: String) {
    if let Ok(mut queue) = ZERYTH_CUSTOM_TAPS.lock() {
        if queue.len() < 256 {
            queue.push(token);
        }
    }
}

pub fn zeryth_take_custom_inputs() -> Vec<String> {
    ZERYTH_CUSTOM_TAPS
        .lock()
        .map(|mut queue| std::mem::take(&mut *queue))
        .unwrap_or_default()
}

/// Held custom-input tokens: edge queue plus the held set folded into PadState.
pub fn zeryth_push_custom_input_state(token: String, down: bool) {
    if let Ok(mut held) = ZERYTH_HELD.lock() {
        if down {
            held.insert(token.clone());
        } else {
            held.remove(&token);
        }
    }
    if let Ok(mut queue) = ZERYTH_CUSTOM_STATES.lock() {
        if queue.len() < 512 {
            queue.push((token, down));
        }
    }
}

pub fn zeryth_take_custom_input_states() -> Vec<(String, bool)> {
    ZERYTH_CUSTOM_STATES
        .lock()
        .map(|mut queue| std::mem::take(&mut *queue))
        .unwrap_or_default()
}

pub fn zeryth_held_tokens() -> Vec<String> {
    ZERYTH_HELD
        .lock()
        .map(|held| held.iter().cloned().collect())
        .unwrap_or_default()
}

pub fn zeryth_clear_held() {
    if let Ok(mut held) = ZERYTH_HELD.lock() {
        held.clear();
    }
}

/// Zeryth C3: bootlog the first time each distinct overlay token reaches the
/// engine (token names only, capped).
pub fn zeryth_log_token(token: &str) {
    static SEEN: std::sync::Mutex<Vec<String>> = std::sync::Mutex::new(Vec::new());
    if let Ok(mut seen) = SEEN.lock() {
        if seen.len() >= 32 || seen.iter().any(|t| t == token) {
            return;
        }
        seen.push(token.to_owned());
        bootlog(&format!("zeryth jni first token {token}"));
    }
}

pub fn zeryth_set_playing(playing: bool) {
    ZERYTH_PLAYING.store(playing, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_playing() -> bool {
    ZERYTH_PLAYING.load(std::sync::atomic::Ordering::SeqCst)
}

pub fn zeryth_set_hub_open(open: bool) {
    ZERYTH_HUB_OPEN.store(open, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_hub_open() -> bool {
    ZERYTH_HUB_OPEN.load(std::sync::atomic::Ordering::SeqCst)
}

pub fn zeryth_set_fps(fps: i32) {
    ZERYTH_FPS.store(fps, std::sync::atomic::Ordering::Relaxed);
    // Zeryth H11: bootlog the first nonzero store so a device log shows the
    // engine side of the ball FPS (nativeGetZerythFps reads this atomic).
    if fps > 0 {
        use std::sync::atomic::{AtomicBool, Ordering};
        static LOGGED: AtomicBool = AtomicBool::new(false);
        if !LOGGED.swap(true, Ordering::Relaxed) {
            bootlog(&format!("zeryth fps first={fps}"));
        }
    }
}

/// Zeryth H11: bootlog the first overlay look drag the engine actually
/// applied (camera turn added), so a device log distinguishes "look deltas
/// arrived" from "look deltas were dropped by a gate".
pub(crate) fn zeryth_log_look_applied() {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        bootlog("zeryth look first applied");
    }
}

/// Zeryth H11: bootlog the first look drag the drain gate dropped, with the
/// gate inputs, so a dead-look device log names the gate.
pub(crate) fn zeryth_log_look_dropped(overlay: bool, marker_playing: bool) {
    use std::sync::atomic::{AtomicBool, Ordering};
    static LOGGED: AtomicBool = AtomicBool::new(false);
    if !LOGGED.swap(true, Ordering::Relaxed) {
        bootlog(&format!(
            "zeryth look dropped overlay={overlay} marker_playing={marker_playing}"
        ));
    }
}

pub fn zeryth_fps() -> i32 {
    ZERYTH_FPS.load(std::sync::atomic::Ordering::Relaxed)
}

pub fn zeryth_set_cursor_shape(shape: i32) {
    ZERYTH_CURSOR_SHAPE.store(shape.clamp(0, 7), std::sync::atomic::Ordering::Relaxed);
}

pub fn zeryth_cursor_shape() -> i32 {
    ZERYTH_CURSOR_SHAPE.load(std::sync::atomic::Ordering::Relaxed)
}

pub fn zeryth_set_ball_visible(visible: bool) {
    ZERYTH_BALL_VISIBLE.store(visible, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_ball_visible() -> bool {
    ZERYTH_BALL_VISIBLE.load(std::sync::atomic::Ordering::SeqCst)
}

pub fn zeryth_request_touch_reload() {
    ZERYTH_TOUCH_RELOAD.store(true, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_take_touch_reload() -> bool {
    ZERYTH_TOUCH_RELOAD.swap(false, std::sync::atomic::Ordering::SeqCst)
}

pub fn zeryth_request_editor() {
    ZERYTH_EDITOR.store(true, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_take_editor() -> bool {
    ZERYTH_EDITOR.swap(false, std::sync::atomic::Ordering::SeqCst)
}

/// Zeryth H10a: the engine's request to start the launcher's Zeryth Hub
/// overlay: 0 = none, 1 = pause menu row, 2 = MCPE drawer. Set on the game
/// thread (a pause-menu click); consumed by zeryth_drain in poll_pads, which
/// logs the source and calls the JNI opener below.
pub static ZERYTH_HUB: std::sync::atomic::AtomicU8 =
    std::sync::atomic::AtomicU8::new(0);

pub fn zeryth_request_hub(source: u8) {
    ZERYTH_HUB.store(source, std::sync::atomic::Ordering::SeqCst);
}

pub fn zeryth_take_hub() -> u8 {
    ZERYTH_HUB.swap(0, std::sync::atomic::Ordering::SeqCst)
}

/// The JNI hand-off registered by the horizon-game cdylib's android_main
/// (this crate forbids unsafe code and has no jni dependency; the cdylib has
/// both). It calls HorizonActivity.openHubFromNative().
static ZERYTH_HUB_OPENER: std::sync::Mutex<Option<fn(&str)>> =
    std::sync::Mutex::new(None);

pub fn zeryth_set_hub_opener(opener: fn(&str)) {
    if let Ok(mut slot) = ZERYTH_HUB_OPENER.lock() {
        *slot = Some(opener);
    }
}

/// Ask the launcher to open its Zeryth Hub overlay (`source` names where the
/// request came from) and bootlog the hand-off result.
pub fn zeryth_open_hub(source: &str) {
    let opener = ZERYTH_HUB_OPENER.lock().ok().and_then(|slot| *slot);
    match opener {
        Some(opener) => opener(source),
        None => bootlog(&format!("hub jni open result err no opener (via {source})")),
    }
}

/// Zeryth H17: on-screen keyboard edits forwarded by the launcher's hidden
/// editor on Android (winit's Android backend never emits WindowEvent::Ime).
pub enum ZerythImeOp {
    Text(String),
    Backspace,
    Enter,
}

static ZERYTH_IME_OPS: std::sync::Mutex<Vec<ZerythImeOp>> =
    std::sync::Mutex::new(Vec::new());

pub fn zeryth_push_ime_op(op: ZerythImeOp) {
    if let Ok(mut queue) = ZERYTH_IME_OPS.lock() {
        if queue.len() < 256 {
            queue.push(op);
        }
    }
}

pub fn zeryth_take_ime_ops() -> Vec<ZerythImeOp> {
    ZERYTH_IME_OPS
        .lock()
        .map(|mut queue| std::mem::take(&mut *queue))
        .unwrap_or_default()
}

/// The JNI hand-off registered by horizon-game's android_main: calls
/// HorizonActivity.setImeFieldOpen(bool) so the hidden editor focuses and
/// the keyboard appears only while a text field has focus.
static ZERYTH_IME_FIELD_OPENER: std::sync::Mutex<Option<fn(bool)>> =
    std::sync::Mutex::new(None);

pub fn zeryth_set_ime_field_opener(opener: fn(bool)) {
    if let Ok(mut slot) = ZERYTH_IME_FIELD_OPENER.lock() {
        *slot = Some(opener);
    }
}

pub fn zeryth_request_ime_field(open: bool) {
    let opener = ZERYTH_IME_FIELD_OPENER.lock().ok().and_then(|slot| *slot);
    match opener {
        Some(opener) => opener(open),
        None => bootlog(&format!("ime field request open={open} err no opener")),
    }
}

/// Zeryth: what the keyboard's editor (HorizonTextMirror.java, the port of
/// Starling's TextMirror) did, for the game thread to apply in order
/// (game/interface/text_mirror.rs).
pub enum ZerythMirrorEvent {
    /// The whole text after an edit, cursor and selection anchor in code points,
    /// and the game's update the edit was made on.
    Edit {
        text: String,
        cursor: usize,
        anchor: usize,
        generation: i32,
    },
    /// The keyboard's action key (Send, Done...).
    Action,
    /// A key for the game: Android's KeyEvent.KEYCODE_*.
    Key(i32),
}

static ZERYTH_MIRROR_EVENTS: std::sync::Mutex<Vec<ZerythMirrorEvent>> =
    std::sync::Mutex::new(Vec::new());

pub fn zeryth_push_mirror_event(event: ZerythMirrorEvent) {
    if let Ok(mut events) = ZERYTH_MIRROR_EVENTS.lock() {
        // Each edit holds the whole text: of a run of them, the last is enough.
        if matches!(event, ZerythMirrorEvent::Edit { .. })
            && matches!(events.last(), Some(ZerythMirrorEvent::Edit { .. }))
        {
            events.pop();
        }
        events.push(event);
    }
}

pub fn zeryth_take_mirror_events() -> Vec<ZerythMirrorEvent> {
    ZERYTH_MIRROR_EVENTS
        .lock()
        .map(|mut events| std::mem::take(&mut *events))
        .unwrap_or_default()
}

/// Zeryth: the on-screen keyboard's height in window pixels (from
/// HorizonActivity's insets listener; 0 when hidden).
static ZERYTH_IME_HEIGHT: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

pub fn zeryth_set_ime_height(pixels: i32) {
    ZERYTH_IME_HEIGHT.store(pixels.max(0) as u32, std::sync::atomic::Ordering::Relaxed);
}

pub fn zeryth_ime_height() -> u32 {
    ZERYTH_IME_HEIGHT.load(std::sync::atomic::Ordering::Relaxed)
}

/// Zeryth: the engine's side of the keyboard's editor (HorizonActivity's
/// showTextMirror/updateTextMirror/hideTextMirror/hideKeyboard), installed by
/// horizon-game's cdylib.
static ZERYTH_TEXT_MIRROR_OPENER: std::sync::Mutex<Option<fn(bool, &str, i32, i32, i32, i32, i32)>> =
    std::sync::Mutex::new(None);
static ZERYTH_HIDE_MIRROR_OPENER: std::sync::Mutex<Option<fn()>> = std::sync::Mutex::new(None);
static ZERYTH_HIDE_KEYBOARD_OPENER: std::sync::Mutex<Option<fn()>> = std::sync::Mutex::new(None);

pub fn zeryth_set_mirror_openers(
    text_mirror: fn(bool, &str, i32, i32, i32, i32, i32),
    hide_mirror: fn(),
    hide_keyboard: fn(),
) {
    if let Ok(mut slot) = ZERYTH_TEXT_MIRROR_OPENER.lock() {
        *slot = Some(text_mirror);
    }
    if let Ok(mut slot) = ZERYTH_HIDE_MIRROR_OPENER.lock() {
        *slot = Some(hide_mirror);
    }
    if let Ok(mut slot) = ZERYTH_HIDE_KEYBOARD_OPENER.lock() {
        *slot = Some(hide_keyboard);
    }
}

/// Show or update the launcher's keyboard editor: the focused field's text,
/// cursor/anchor (in code points, -1 to keep the editor's own), maximum length
/// (0 for none), flags and generation.
pub fn zeryth_text_mirror(
    show: bool,
    text: &str,
    cursor: i32,
    anchor: i32,
    max: i32,
    flags: i32,
    generation: i32,
) {
    let opener = ZERYTH_TEXT_MIRROR_OPENER.lock().ok().and_then(|slot| *slot);
    if let Some(opener) = opener {
        opener(show, text, cursor, anchor, max, flags, generation);
    }
}

/// Put the keyboard and its editor away.
pub fn zeryth_hide_text_mirror() {
    let opener = ZERYTH_HIDE_MIRROR_OPENER.lock().ok().and_then(|slot| *slot);
    if let Some(opener) = opener {
        opener();
    }
}

/// Put the on-screen keyboard away, however it was shown (native fields).
pub fn zeryth_hide_keyboard() {
    let opener = ZERYTH_HIDE_KEYBOARD_OPENER.lock().ok().and_then(|slot| *slot);
    if let Some(opener) = opener {
        opener();
    }
}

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
        bootlog(&format!("resolve_args: trying {}", path.display()));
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
            bootlog(&format!("resolve_args: chosen {}", path.display()));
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
    bootlog("resolve_args: none, fallback args");
    eprintln!("Horizon spike: no horizon-args.txt; fallback game dir {dir}");
    vec![
        "--game-dir".to_owned(),
        dir.clone(),
        "--home".to_owned(),
        dir,
    ]
}

/// Store the AndroidApp and resolve the launcher's args (called by the
/// horizon-game cdylib's android_main before horizon_game::main()).
#[cfg(target_os = "android")]
pub fn resolve_and_store(app: AndroidApp) {
    let _ = BOOT_START.set(std::time::Instant::now());
    let app_for_args = app.clone();
    let _ = ANDROID_APP.set(app);
    bootlog("android_main entered");
    let tokens = resolve_args(&app_for_args);
    bootlog(&format!(
        "args tokens={}: {}",
        tokens.len(),
        display_args(&tokens)
    ));
    let _ = ANDROID_ARGS.set(tokens);
}

/// Event loop for the loading and no-resources screens. Android requires the
/// AndroidApp from android_main (EventLoopBuilderExtAndroid::with_android_app,
/// winit 0.30.13); other targets keep EventLoop::new().
pub(crate) fn new_event_loop() -> Result<EventLoop<()>, EventLoopError> {
    #[cfg(target_os = "android")]
    {
        use winit::platform::android::EventLoopBuilderExtAndroid;
        bootlog(&format!(
            "new_event_loop: android app present={}",
            ANDROID_APP.get().is_some()
        ));
        let app = ANDROID_APP
            .get()
            .cloned()
            .expect("android_main stores the AndroidApp before the event loop");
        let mut builder = EventLoop::builder();
        builder.with_android_app(app);
        let result = builder.build();
        match &result {
            Ok(_) => bootlog("new_event_loop: Ok"),
            Err(e) => bootlog(&format!("new_event_loop: Err: {e}")),
        }
        result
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
    "pub mod entry;\npub mod android_main;\n",
    "pub mod android_main;",
)

# --- 4. entry.rs: stored args on Android -----------------------------------
entry_rs = CLIENT / "src" / "entry.rs"
replace_once(
    entry_rs,
    "        let mut command = std::process::Command::new(std::env::current_exe()?);\n"
    "        command.args(args()); // ios: the host's command line\n",
    "        let mut command = std::process::Command::new(std::env::current_exe()?);\n"
    "        // Zeryth Android spike: NativeActivity has no useful argv; tokens\n"
    "        // come from horizon-args.txt via android_main::stored_args().\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        command.args(crate::android_main::stored_args());\n"
    "        #[cfg(not(target_os = \"android\"))]\n"
    "        command.args(args()); // ios: the host's command line\n",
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

# --- 6. Black-screen diagnosis: boot milestone logging (H2-diag) ----------
# Every insertion below only calls crate::android_main::bootlog and keeps the
# original expressions/results (diagnostic build: no behavior changes).

# --- entry.rs: prepare() ----------------------------------------------------
replace_once(
    entry_rs,
    "pub fn prepare() -> Startup {\n",
    "pub fn prepare() -> Startup {\n"
    '    crate::android_main::bootlog("entry::prepare entered");\n',
    "entry::prepare entered",
)
replace_once(
    entry_rs,
    "        let launch = LaunchArguments::for_command(&command)?;\n",
    "        let launch = LaunchArguments::for_command(&command)?;\n"
    '        crate::android_main::bootlog(&format!(\n'
    '            "entry::prepare: launch game_dir={} home={} dev_mods={}",\n'
    "            launch.context.game_dir.display(),\n"
    "            launch.context.home.display(),\n"
    "            launch.context.dev_mods.len()\n"
    "        ));\n",
    "entry::prepare: launch game_dir=",
)
replace_once(
    entry_rs,
    "        let options = game::Options::validate(launch.clone())?;\n",
    "        let options = game::Options::validate(launch.clone())?;\n"
    '        crate::android_main::bootlog("entry::prepare: options validated");\n',
    "entry::prepare: options validated",
)
replace_once(
    entry_rs,
    "    Startup {\n        launch,\n        options,\n        _capture: capture,\n    }\n",
    '    crate::android_main::bootlog("entry::prepare: returning Startup");\n'
    "    Startup {\n        launch,\n        options,\n        _capture: capture,\n    }\n",
    "entry::prepare: returning Startup",
)

# --- entry.rs: start() ------------------------------------------------------
replace_once(
    entry_rs,
    ") {\n"
    "    // The startup spans count from here, before the allocator, hooks and languages are set up.\n"
    "    let started = std::time::Instant::now();\n",
    ") {\n"
    '    crate::android_main::bootlog("entry::start entered");\n'
    "    // The startup spans count from here, before the allocator, hooks and languages are set up.\n"
    "    let started = std::time::Instant::now();\n",
    "entry::start entered",
)
replace_once(
    entry_rs,
    "    runtime_environment::capture(&launch);\n"
    "    horizon_threads::configure_allocator();\n",
    "    runtime_environment::capture(&launch);\n"
    "    horizon_threads::configure_allocator();\n"
    '    crate::android_main::bootlog("entry::start: allocator configured");\n',
    "entry::start: allocator configured",
)
replace_once(
    entry_rs,
    "    install_client_hooks();\n"
    "    raise_open_file_limit();\n"
    "    if let Err(error) = game::run_with(options, native, packages) {\n",
    "    install_client_hooks();\n"
    "    raise_open_file_limit();\n"
    '    crate::android_main::bootlog("entry::start: entering game run");\n'
    "    if let Err(error) = game::run_with(options, native, packages) {\n",
    "entry::start: entering game run",
)

# --- game.rs: missing_resources branch --------------------------------------
game_rs = CLIENT / "src" / "game.rs"
game_init_rs = CLIENT / "src" / "game" / "loop_split" / "game_init.rs"
game_window_events_rs = CLIENT / "src" / "game" / "loop_split" / "game_window_events.rs"
game_render_scene_rs = CLIENT / "src" / "game" / "loop_split" / "game_render_scene.rs"
game_raycast_rs = CLIENT / "src" / "game" / "loop_split" / "game_raycast.rs"
replace_once(
    game_init_rs,
    '''    if let Some(error) = missing_resources(&vanilla_root, horizon_hooks::engine::get_the_game()) {
        // The game build started by hand (the release's zip), not by the
        // launcher: a window says where to get it. Scripts and servers get
        // the error.
        if !options.offscreen && !synchronous_startup(&options) {
            log::error!("Horizon: {error}");
            let settings = Settings::load(&Game::options_path());
            return no_resources::show(&vanilla_root, &settings);
        }
        return Err(error.into());
    }
''',
    '''    crate::android_main::bootlog(&format!(
        "game: checking resources vanilla_root={} offscreen={}",
        vanilla_root.display(),
        options.offscreen
    ));
    if let Some(error) = missing_resources(&vanilla_root, horizon_hooks::engine::get_the_game()) {
        crate::android_main::bootlog(&format!("game: missing_resources=Some: {error}"));
        // The game build started by hand (the release's zip), not by the
        // launcher: a window says where to get it. Scripts and servers get
        // the error.
        if !options.offscreen && !synchronous_startup(&options) {
            crate::android_main::bootlog("game: branch=no_resources");
            log::error!("Horizon: {error}");
            let settings = Settings::load(&Game::options_path());
            return no_resources::show(&vanilla_root, &settings);
        }
        crate::android_main::bootlog(
            "game: branch=error return (offscreen or synchronous_startup)",
        );
        return Err(error.into());
    }
    crate::android_main::bootlog("game: missing_resources=None");
''',
    "game: missing_resources=",
)

# --- no_resources.rs: show / atlas build ------------------------------------
nr_rs = CLIENT / "src" / "game" / "runtime" / "no_resources.rs"
replace_once(
    nr_rs,
    "pub(super) fn show(looked_in: &std::path::Path, settings: &Settings) -> Result<()> {\n"
    "    // The player's language, from the strings compiled in: there are no prepared ones.\n",
    "pub(super) fn show(looked_in: &std::path::Path, settings: &Settings) -> Result<()> {\n"
    '    crate::android_main::bootlog("no_resources::show entered");\n'
    "    crate::android_main::bootlog(&format!(\n"
    '        "no_resources: looked_in={}",\n'
    "        looked_in.display()\n"
    "    ));\n"
    "    // The player's language, from the strings compiled in: there are no prepared ones.\n",
    "no_resources::show entered",
)
replace_once(
    nr_rs,
    "            atlas: HudAtlas::build(&horizon_assets::resource_source::ResourceSource::directory(\n"
    "                looked_in.to_path_buf(),\n"
    "            ))?,\n",
    "            atlas: {\n"
    "                let built = HudAtlas::build(&horizon_assets::resource_source::ResourceSource::directory(\n"
    "                    looked_in.to_path_buf(),\n"
    "                ));\n"
    "                match &built {\n"
    '                    Ok(_) => crate::android_main::bootlog("no_resources: atlas build ok"),\n'
    "                    Err(e) => crate::android_main::bootlog(&format!(\n"
    '                        "no_resources: atlas build err: {e}"\n'
    "                    )),\n"
    "                }\n"
    "                built?\n"
    "            },\n",
    "no_resources: atlas build ok",
)

# --- no_resources.rs: Missing::resumed --------------------------------------
replace_once(
    nr_rs,
    "    fn resumed(&mut self, event_loop: &ActiveEventLoop) {\n"
    "        if self.window.is_some() {\n"
    "            return;\n"
    "        }\n",
    "    fn resumed(&mut self, event_loop: &ActiveEventLoop) {\n"
    "        crate::android_main::bootlog(&format!(\n"
    '            "no_resources: resumed entered (window_some={})",\n'
    "            self.window.is_some()\n"
    "        ));\n"
    "        if self.window.is_some() {\n"
    "            return;\n"
    "        }\n",
    "no_resources: resumed entered",
)
replace_once(
    nr_rs,
    "            Ok(Arc::new(event_loop.create_window(attributes.clone())?))\n",
    "            let window = event_loop.create_window(attributes.clone());\n"
    "            match &window {\n"
    '                Ok(_) => crate::android_main::bootlog("no_resources: create_window ok"),\n'
    "                Err(e) => crate::android_main::bootlog(&format!(\n"
    '                    "no_resources: create_window err: {e}"\n'
    "                )),\n"
    "            }\n"
    "            Ok(Arc::new(window?))\n",
    "no_resources: create_window ok",
)
replace_once(
    nr_rs,
    "            #[cfg(not(windows))]\n"
    "            let window = window.into();\n"
    "            let renderer = loading_renderer(\n",
    "            #[cfg(not(windows))]\n"
    "            let window = window.into();\n"
    '            crate::android_main::bootlog("no_resources: loading_renderer starting");\n'
    "            let renderer = loading_renderer(\n",
    "no_resources: loading_renderer starting",
)
replace_once(
    nr_rs,
    '''        match made {
            Ok((window, renderer)) => {
                window.request_redraw();
                self.window = Some(window);
                self.renderer = Some(renderer);
            }
            Err(e) => {
                self.error = Some(e);
                event_loop.exit();
            }
        }
''',
    '''        match made {
            Ok((window, renderer)) => {
                crate::android_main::bootlog(&format!(
                    "no_resources: loading_renderer ok (api={:?})",
                    self.api
                ));
                window.request_redraw();
                self.window = Some(window);
                self.renderer = Some(renderer);
            }
            Err(e) => {
                crate::android_main::bootlog(&format!(
                    "no_resources: loading_renderer err: {e}"
                ));
                self.error = Some(e);
                event_loop.exit();
            }
        }
''',
    "no_resources: loading_renderer ok",
)

# --- no_resources.rs: draw() first 5 results + first Err --------------------
replace_once(
    nr_rs,
    '''        match renderer.render(&loading_frame(&batch)) {
            Ok(true) => return,
            Ok(false) => {}
            Err(e) => log::warn!("Horizon: frame failed: {e}"),
        }
''',
    '''        static DRAW_LOG_COUNT: std::sync::atomic::AtomicU32 =
            std::sync::atomic::AtomicU32::new(0);
        static DRAW_ERR_LOGGED: std::sync::atomic::AtomicBool =
            std::sync::atomic::AtomicBool::new(false);
        let draw_n = DRAW_LOG_COUNT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        match renderer.render(&loading_frame(&batch)) {
            Ok(true) => {
                if draw_n < 5 {
                    crate::android_main::bootlog(&format!(
                        "no_resources: draw #{draw_n} ok shown"
                    ));
                }
                return;
            }
            Ok(false) => {
                if draw_n < 5 {
                    crate::android_main::bootlog(&format!(
                        "no_resources: draw #{draw_n} ok not-shown"
                    ));
                }
            }
            Err(e) => {
                if draw_n < 5
                    || !DRAW_ERR_LOGGED.swap(true, std::sync::atomic::Ordering::Relaxed)
                {
                    crate::android_main::bootlog(&format!(
                        "no_resources: draw #{draw_n} err: {e}"
                    ));
                }
                log::warn!("Horizon: frame failed: {e}");
            }
        }
''',
    "no_resources: draw #",
)

# --- loading_screen.rs: run_event_loop entry --------------------------------
ls_rs = CLIENT / "src" / "game" / "runtime" / "loading_screen.rs"
replace_once(
    ls_rs,
    "pub(super) fn run_event_loop(mut game: Game<'_>) -> Result<()> {\n"
    "    if game.options.windowless() {\n",
    "pub(super) fn run_event_loop(mut game: Game<'_>) -> Result<()> {\n"
    '    crate::android_main::bootlog("loading_screen::run_event_loop entered");\n'
    "    if game.options.windowless() {\n",
    "loading_screen::run_event_loop entered",
)


# --- 7. H4: post-check diagnostics anchors ---------------------------------
# The shim now runs horizon_game::main() (mod-host included), so the H3
# "engine platform socket is not installed" exit is fixed there. These extra
# milestones and error logs cover the remaining post-check failures.
replace_once(
    entry_rs,
    "    let (launch, options) = result.unwrap_or_else(|error| {\n"
    "        eprintln!(\"Horizon: {error}\");\n"
    "        std::process::exit(game::exit_code::USAGE);\n"
    "    });\n",
    "    let (launch, options) = result.unwrap_or_else(|error| {\n"
    "        crate::android_main::bootlog(&format!(\"entry::prepare: error: {error}\"));\n"
    "        eprintln!(\"Horizon: {error}\");\n"
    "        std::process::exit(game::exit_code::USAGE);\n"
    "    });\n",
    "entry::prepare: error:",
)
replace_once(
    entry_rs,
    "    if let Err(error) = game::run_with(options, native, packages) {\n",
    "    if let Err(error) = game::run_with(options, native, packages) {\n"
    "        crate::android_main::bootlog(&format!(\"entry::start: run_with error: {error}\"));\n",
    "entry::start: run_with error:",
)
# Zeryth Android: never call std::process::exit inside android_main. Bionic's
# exit runs TLS destructors while jni 0.22.5's android-activity attachment
# guards (the outer permanent attach + its local-frame guard) are still alive,
# tripping jni-rs's thread_attach_guard_level() == 0 assertion. Returning from
# entry::start lets android-activity unwind/detach cleanly and finish the
# activity; the normal non-Android exit is unchanged.
replace_once(
    entry_rs,
    "        std::process::exit(if usage {\n"
    "            game::exit_code::USAGE\n"
    "        } else {\n"
    "            game::exit_code::ERROR\n"
    "        });\n",
    "        // Zeryth Android: return from entry::start on error so the JNI\n"
    "        // attachment guards drop before process teardown.\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        {\n"
    "            horizon_hooks::engine::shutdown();\n"
    "            logging::flush();\n"
    "            return;\n"
    "        }\n"
    "        #[cfg(not(target_os = \"android\"))]\n"
    "        std::process::exit(if usage {\n"
    "            game::exit_code::USAGE\n"
    "        } else {\n"
    "            game::exit_code::ERROR\n"
    "        });\n",
    "Zeryth Android: return from entry::start on error",
)
replace_once(
    entry_rs,
    "    if game::exit_code::restart_requested() {\n"
    "        std::process::exit(game::exit_code::RESTART);\n"
    "    }\n",
    "    if game::exit_code::restart_requested() {\n"
    "        // Zeryth Android: no process exit under the JNI attachment guards.\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        return;\n"
    "        #[cfg(not(target_os = \"android\"))]\n"
    "        std::process::exit(game::exit_code::RESTART);\n"
    "    }\n",
    "Zeryth Android: no process exit under the JNI attachment guards",
)
replace_once(
    game_init_rs,
    '    crate::android_main::bootlog("game: missing_resources=None");\n',
    '    crate::android_main::bootlog("game: missing_resources=None");\n'
    '    crate::android_main::bootlog("game: post-check start (settings, mods, registration)");\n',
    "game: post-check start (settings, mods, registration)",
)
replace_once(
    game_init_rs,
    "    if !synchronous_startup(&options) {\n"
    "        return run_loading(options, early_settings, vanilla_root, None, started);\n"
    "    }\n",
    '    crate::android_main::bootlog("game: post-check done; entering loading path");\n'
    "    if !synchronous_startup(&options) {\n"
    "        return run_loading(options, early_settings, vanilla_root, None, started);\n"
    "    }\n",
    "game: post-check done; entering loading path",
)

# --- 8. H4: horizon-game as the Android cdylib (full game composition) -----
# horizon-client's shim only called entry::prepare/start with an empty Runtime
# and no mod-host registrations, so game::run_with exited at
# mods::install_registration_data -> horizon_engine_slots::platform()?
# ("engine platform socket is not installed"). horizon-game::main() composes
# the real entry: give_menu_look() (bundled Geist fonts + design tokens via
# menu_style::install), horizon_guest_stack, horizon_mod_host::main_with
# (pack formats, chunk-native, mod instrumentation, engine platform slots,
# mod_render/antidupe/chat_filter installs) and entry::prepare/start.
GAME = CRATES / "horizon-game"

# 8a. horizon-game Cargo.toml: [lib] name = "horizon", crate-type = ["cdylib"].
game_cargo = GAME / "Cargo.toml"
game_cargo_text = read(game_cargo)
GAME_LIB_BLOCK = (
    "\n[lib]\n"
    "# Zeryth Android spike: zip the full game entry (give_menu_look + mod_host\n"
    "# registrations + entry::start) as libhorizon.so for NativeActivity.\n"
    'name = "horizon"\n'
    'crate-type = ["cdylib"]\n'
)
if "\n[lib]\n" not in game_cargo_text:
    anchor = "\n[dependencies]\n"
    if game_cargo_text.count(anchor) != 1:
        raise SystemExit(
            f"patch: horizon-game Cargo.toml [dependencies] anchor not unique/found (pin drift?)"
        )
    game_cargo.write_text(game_cargo_text.replace(anchor, GAME_LIB_BLOCK + anchor, 1), encoding="utf-8")
    print(f"patch: {game_cargo.relative_to(ROOT)}: [lib] name=horizon crate-type=cdylib")
else:
    if 'name = "horizon"' not in game_cargo_text or 'crate-type = ["cdylib"]' not in game_cargo_text:
        raise SystemExit(f"patch: {game_cargo} has an unexpected [lib] section (pin drift?)")
    print(f"patch: {game_cargo.relative_to(ROOT)}: [lib] already patched")

# 8b. horizon-game lib.rs: module + relax forbid for the exported symbol;
#     skip the desktop-only guest-stack/compile-child steps on Android.
game_lib_rs = GAME / "src" / "lib.rs"
replace_once(
    game_lib_rs,
    "mod look;\n",
    "mod look;\n#[cfg(target_os = \"android\")]\nmod android_main;\n",
    "mod android_main;",
)
game_lib_text = read(game_lib_rs)
if "#![forbid(unsafe_code)]" in game_lib_text:
    if game_lib_text.count("#![forbid(unsafe_code)]") != 1:
        raise SystemExit(f"patch: forbid(unsafe_code) not unique in {game_lib_rs} (pin drift?)")
    game_lib_rs.write_text(
        game_lib_text.replace(
            "#![forbid(unsafe_code)]",
            "// Zeryth Android spike: deny (not forbid) so the exported\n"
            "// android_main can carry #[allow(unsafe_code)] for #[unsafe(no_mangle)].\n"
            "#![deny(unsafe_code)]",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {game_lib_rs.relative_to(ROOT)}: forbid(unsafe_code) -> deny(unsafe_code)")
elif "#![deny(unsafe_code)]" in game_lib_text:
    print(f"patch: {game_lib_rs.relative_to(ROOT)}: deny(unsafe_code) already present")
else:
    raise SystemExit(f"patch: unsafe_code lint attribute not found in {game_lib_rs} (pin drift?)")
replace_once(
    game_lib_rs,
    "    horizon_guest_stack::prepare_main();\n"
    "    horizon_mod_host::exit_if_compile_child();\n",
    "    // Zeryth Android: horizon-guest-stack cannot inspect an Android thread's\n"
    "    // stack (GuestStackUnavailable) and exits; skip the guest stack reservation\n"
    "    // and the native-mod compile-child spawn on Android.\n"
    "    #[cfg(not(target_os = \"android\"))]\n"
    "    horizon_guest_stack::prepare_main();\n"
    "    #[cfg(not(target_os = \"android\"))]\n"
    "    horizon_mod_host::exit_if_compile_child();\n",
    "Zeryth Android: horizon-guest-stack cannot inspect",
)

# 8c. horizon-game/src/android_main.rs: exported entry + panic hook + game main.
GAME_ANDROID_MAIN = r"""//! Zeryth Android entry point for libhorizon.so (NativeActivity).
//!
//! Built as the horizon-game cdylib so the full game composition runs:
//! give_menu_look() (bundled Geist fonts / design tokens), horizon_guest_stack,
//! horizon_mod_host::main_with's registrations (pack formats, chunk-native, mod
//! instrumentation, engine platform slots, hooks) and entry::prepare/start.
//! Generated by .github/scripts/patch_horizon_android.py (spike).

use horizon_client::android_main::{bootlog, resolve_and_store, AndroidApp};

/// Library constructor (.init_array): runs when NativeActivity's glue dlopens
/// libhorizon.so, before any Rust thread in this cdylib is spawned. The glue
/// path never calls JNI_OnLoad (NativeActivity loads the library with a plain
/// dlopen, not System.loadLibrary), which is why the H5 JNI_OnLoad env set
/// never ran (bootlog showed RUST_MIN_STACK=Err(NotPresent)).
///
/// android-activity 0.6.1 spawns the android_main thread with plain
/// `std::thread::spawn` (src/native_activity/glue.rs:908): no stack-size knob
/// and no metadata config. `std::thread::spawn` honors the documented
/// `RUST_MIN_STACK` environment variable (Rust std reads it once, on the
/// first spawned thread), so setting it here gives the glue thread itself a
/// 144 MiB stack (horizon-guest-stack needs 136 MiB: 128 MiB guest stack plus
/// 8 MiB host headroom, with 8 MiB to spare). The constructor runs at dlopen,
/// before android-activity's
/// stdio-to-logcat thread spawn (init.rs:33) and the glue android_main spawn
/// (glue.rs:908).
///
/// Keeping the game on the glue thread matters: android-activity's
/// poll_events asserts `ALooper_forThread() == self.looper` ("Application
/// tried to poll events from non-main thread",
/// src/native_activity/mod.rs:205), and the looper is bound to the glue
/// thread, so a worker-thread game would panic there.
///
/// The crash this fixes: `Loading::finish` reserves a ~1.21 MiB stack frame
/// (prologue `sub sp, sp, #0x1000` loop over 0x12e000+0x1f0; crash PC is the
/// stack probe `ldr xzr, [sp]`), overflowing the glue thread's default 2 MiB.
#[allow(unsafe_code)]
extern "C" fn horizon_stack_init() {
    // SAFETY: .init_array runs during dlopen on the loader/app thread, before
    // this cdylib spawns any std::thread (std reads RUST_MIN_STACK lazily on
    // the first spawn).
    unsafe {
        std::env::set_var("RUST_MIN_STACK", "150994944");
    }
}

#[allow(unsafe_code)]
#[used]
#[unsafe(link_section = ".init_array")]
static HORIZON_STACK_INIT: extern "C" fn() = horizon_stack_init;

/// JNI entry point: covers any Java System.loadLibrary path (runs at
/// System.loadLibrary before NativeActivity.onCreate spawns any thread).
/// Under the manifest's NativeActivity dlopen path this is never called; the
/// `.init_array` constructor above is the one that takes effect.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn JNI_OnLoad(
    _vm: *mut std::ffi::c_void,
    _reserved: *mut std::ffi::c_void,
) -> i32 {
    // SAFETY: called by the JVM during System.loadLibrary on the Java main
    // thread; no thread of this cdylib has spawned yet (the first
    // std::thread::spawn happens later, in NativeActivity.onCreate).
    unsafe {
        std::env::set_var("RUST_MIN_STACK", "150994944");
    }
    0x0001_0006 // JNI_VERSION_1_6
}

/// "Max stack size" from /proc/self/limits (the RLIMIT_STACK line, which is
/// not the android_main thread's actual stack) for the boot log.
fn main_stack_limit() -> String {
    std::fs::read_to_string("/proc/self/limits")
        .ok()
        .and_then(|text| {
            text.lines()
                .find(|line| line.starts_with("Max stack size"))
                .map(|line| line.trim().to_owned())
        })
        .unwrap_or_else(|| "unknown".to_owned())
}

/// Zeryth H10a: the JavaVM and NativeActivity jobject taken from the
/// AndroidApp in android_main(app), for the hub hand-off below.
static ZERYTH_VM: std::sync::atomic::AtomicPtr<std::ffi::c_void> =
    std::sync::atomic::AtomicPtr::new(std::ptr::null_mut());
static ZERYTH_ACTIVITY: std::sync::atomic::AtomicPtr<std::ffi::c_void> =
    std::sync::atomic::AtomicPtr::new(std::ptr::null_mut());

/// Zeryth H10a: hand the engine's hub request (the pause menu's Zeryth Hub
/// row) to HorizonActivity.openHubFromNative, which starts the launcher's
/// Compose hub overlay (HorizonHubOverlayActivity) in this :horizon process.
/// Runs on the game's android_main thread: attach the thread to the app's
/// JavaVM, call the activity instance method, clear any pending JNI exception
/// and bootlog the outcome. Mirrors Starling's android::open_zeryth_hub.
#[allow(unsafe_code)]
fn open_hub_jni(source: &str) {
    use std::sync::atomic::Ordering;
    let vm_ptr = ZERYTH_VM.load(Ordering::Acquire) as *mut jni::sys::JavaVM;
    let activity_ptr = ZERYTH_ACTIVITY.load(Ordering::Acquire) as jni::sys::jobject;
    let outcome: Result<(), String> = if vm_ptr.is_null() || activity_ptr.is_null() {
        Err("null vm/activity".to_owned())
    } else {
        // SAFETY: vm_ptr and activity_ptr were taken from the live AndroidApp
        // in android_main(app) below (its JavaVM and the NativeActivity);
        // the activity stays alive while the game runs. The JavaVM wrapper
        // borrows the VM for this call only, the thread guard detaches on
        // drop, and openHubFromNative posts startActivity to the UI thread.
        unsafe {
            match jni::JavaVM::from_raw(vm_ptr) {
                Ok(vm) => match vm.attach_current_thread() {
                    Ok(mut env) => {
                        let activity = jni::objects::JObject::from_raw(activity_ptr);
                        match env.call_method(&activity, "openHubFromNative", "()V", &[]) {
                            Ok(_) => Ok(()),
                            Err(error) => {
                                let _ = env.exception_clear();
                                Err(error.to_string())
                            }
                        }
                    }
                    Err(error) => Err(error.to_string()),
                },
                Err(error) => Err(error.to_string()),
            }
        }
    };
    match outcome {
        Ok(()) => bootlog(&format!("hub jni open result ok (via {source})")),
        Err(error) => bootlog(&format!("hub jni open result err {error} (via {source})")),
    }
}

/// Zeryth: the engine's side of the keyboard editor — call
/// HorizonActivity.showTextMirror / updateTextMirror with the focused field's
/// text, cursor/anchor (code points, -1 keeps the editor's), maximum length,
/// flags and generation. Mirrors open_hub_jni.
#[allow(unsafe_code)]
fn text_mirror_jni(
    show: bool,
    text: &str,
    cursor: i32,
    anchor: i32,
    max: i32,
    flags: i32,
    generation: i32,
) {
    use std::sync::atomic::Ordering;
    let vm_ptr = ZERYTH_VM.load(Ordering::Acquire) as *mut jni::sys::JavaVM;
    let activity_ptr = ZERYTH_ACTIVITY.load(Ordering::Acquire) as jni::sys::jobject;
    if vm_ptr.is_null() || activity_ptr.is_null() {
        return;
    }
    // SAFETY: vm_ptr and activity_ptr were taken from the live AndroidApp in
    // android_main(app) below (its JavaVM and the NativeActivity); the activity
    // stays alive while the game runs. The JavaVM wrapper borrows the VM for
    // this call only, the thread guard detaches on drop, and the activity's
    // method posts to the UI thread.
    let outcome: Result<(), String> = unsafe {
        match jni::JavaVM::from_raw(vm_ptr) {
            Ok(vm) => match vm.attach_current_thread() {
                Ok(mut env) => {
                    let activity = jni::objects::JObject::from_raw(activity_ptr);
                    let method = if show {
                        "showTextMirror"
                    } else {
                        "updateTextMirror"
                    };
                    match env.new_string(text) {
                        Ok(jtext) => {
                            let called = env.call_method(
                                &activity,
                                method,
                                "(Ljava/lang/String;IIIII)V",
                                &[
                                    jni::objects::JValue::Object(&jtext),
                                    jni::objects::JValue::Int(cursor),
                                    jni::objects::JValue::Int(anchor),
                                    jni::objects::JValue::Int(max),
                                    jni::objects::JValue::Int(flags),
                                    jni::objects::JValue::Int(generation),
                                ],
                            );
                            let _ = env.delete_local_ref(jtext);
                            match called {
                                Ok(_) => Ok(()),
                                Err(error) => {
                                    let _ = env.exception_clear();
                                    Err(error.to_string())
                                }
                            }
                        }
                        Err(error) => Err(error.to_string()),
                    }
                }
                Err(error) => Err(error.to_string()),
            },
            Err(error) => Err(error.to_string()),
        }
    };
    if let Err(error) = outcome {
        bootlog(&format!("text mirror jni show={show} err {error}"));
    }
}

/// Zeryth: call HorizonActivity.hideTextMirror — the keyboard and its editor
/// put away (no focused field the editor mirrors).
#[allow(unsafe_code)]
fn hide_text_mirror_jni() {
    use std::sync::atomic::Ordering;
    let vm_ptr = ZERYTH_VM.load(Ordering::Acquire) as *mut jni::sys::JavaVM;
    let activity_ptr = ZERYTH_ACTIVITY.load(Ordering::Acquire) as jni::sys::jobject;
    if vm_ptr.is_null() || activity_ptr.is_null() {
        return;
    }
    // SAFETY: as in text_mirror_jni.
    unsafe {
        if let Ok(vm) = jni::JavaVM::from_raw(vm_ptr)
            && let Ok(mut env) = vm.attach_current_thread()
        {
            let activity = jni::objects::JObject::from_raw(activity_ptr);
            if let Err(error) = env.call_method(&activity, "hideTextMirror", "()V", &[]) {
                let _ = env.exception_clear();
                bootlog(&format!("hide text mirror jni err {error}"));
            }
        }
    }
}

/// Zeryth: call HorizonActivity.hideKeyboard — put the on-screen keyboard away,
/// however it was shown (fields the mirror cannot read keep the system IME).
#[allow(unsafe_code)]
fn hide_keyboard_jni() {
    use std::sync::atomic::Ordering;
    let vm_ptr = ZERYTH_VM.load(Ordering::Acquire) as *mut jni::sys::JavaVM;
    let activity_ptr = ZERYTH_ACTIVITY.load(Ordering::Acquire) as jni::sys::jobject;
    if vm_ptr.is_null() || activity_ptr.is_null() {
        return;
    }
    // SAFETY: as in text_mirror_jni.
    unsafe {
        if let Ok(vm) = jni::JavaVM::from_raw(vm_ptr)
            && let Ok(mut env) = vm.attach_current_thread()
        {
            let activity = jni::objects::JObject::from_raw(activity_ptr);
            if let Err(error) = env.call_method(&activity, "hideKeyboard", "()V", &[]) {
                let _ = env.exception_clear();
                bootlog(&format!("hide keyboard jni err {error}"));
            }
        }
    }
}

/// Zeryth H12: bind HorizonActivity's JNI natives explicitly. NativeActivity's
/// glue dlopens libhorizon.so itself (JNI_OnLoad never runs there and the
/// handle is not registered on the app classloader), so ART's name-based
/// lookup for `Java_android_zeryth_launcher_engine_HorizonActivity_native*`
/// can throw UnsatisfiedLinkError (which HorizonBridge used to swallow).
/// RegisterNatives on the activity's class works regardless of how the
/// library was loaded. Bootlogs "jni register natives ok|err <...>".
#[allow(unsafe_code)]
fn register_natives_jni() {
    use std::ffi::{c_char, c_void, CString};
    use std::sync::atomic::Ordering;
    let vm_ptr = ZERYTH_VM.load(Ordering::Acquire) as *mut jni::sys::JavaVM;
    let activity_ptr = ZERYTH_ACTIVITY.load(Ordering::Acquire) as jni::sys::jobject;
    if vm_ptr.is_null() || activity_ptr.is_null() {
        bootlog("jni register natives err null vm/activity");
        return;
    }
    // SAFETY: vm_ptr and activity_ptr are the live AndroidApp's JavaVM and
    // NativeActivity taken in android_main(app); the table points at this
    // cdylib's exported Java_* functions, whose signatures match the Kotlin
    // external fun declarations in HorizonActivity.kt exactly.
    let outcome: Result<(), String> = unsafe {
        match jni::JavaVM::from_raw(vm_ptr) {
            Ok(vm) => match vm.attach_current_thread() {
                Ok(mut env) => {
                    let activity = jni::objects::JObject::from_raw(activity_ptr);
                    match env.get_object_class(&activity) {
                        Ok(class) => {
                            let table: [(&str, &str, *const ()); 16] = [
                                (
                                    "nativeSendTouchEvent",
                                    "(IIFF)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendTouchEvent
                                        as *const (),
                                ),
                                (
                                    "nativeSendTouchLook",
                                    "(FF)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendTouchLook
                                        as *const (),
                                ),
                                (
                                    "nativeSendCustomInput",
                                    "(Ljava/lang/String;)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendCustomInput
                                        as *const (),
                                ),
                                (
                                    "nativeSendCustomInputState",
                                    "(Ljava/lang/String;Z)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendCustomInputState
                                        as *const (),
                                ),
                                (
                                    "nativeZerythPlaying",
                                    "()Z",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeZerythPlaying
                                        as *const (),
                                ),
                                (
                                    "nativeGetZerythFps",
                                    "()I",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeGetZerythFps
                                        as *const (),
                                ),
                                (
                                    "nativeZerythCursorShape",
                                    "()I",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeZerythCursorShape
                                        as *const (),
                                ),
                                (
                                    "nativeSetZerythHubOpen",
                                    "(Z)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSetZerythHubOpen
                                        as *const (),
                                ),
                                (
                                    "nativeSetZerythBallVisible",
                                    "(Z)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeSetZerythBallVisible
                                        as *const (),
                                ),
                                (
                                    "nativeRequestTouchReload",
                                    "()V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestTouchReload
                                        as *const (),
                                ),
                                (
                                    "nativeRequestHubEditor",
                                    "()V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestHubEditor
                                        as *const (),
                                ),
                                (
                                    "nativeRequestTouchSettings",
                                    "()V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestTouchSettings
                                        as *const (),
                                ),
                                (
                                    "nativeMirrorEdit",
                                    "(Ljava/lang/String;III)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorEdit
                                        as *const (),
                                ),
                                (
                                    "nativeMirrorAction",
                                    "()V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorAction
                                        as *const (),
                                ),
                                (
                                    "nativeMirrorKey",
                                    "(I)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorKey
                                        as *const (),
                                ),
                                (
                                    "nativeImeHeight",
                                    "(I)V",
                                    Java_android_zeryth_launcher_engine_HorizonActivity_nativeImeHeight
                                        as *const (),
                                ),
                            ];
                            let names: Vec<CString> = table
                                .iter()
                                .map(|(n, _, _)| CString::new(*n).expect("C string"))
                                .collect();
                            let sigs: Vec<CString> = table
                                .iter()
                                .map(|(_, sg, _)| CString::new(*sg).expect("C string"))
                                .collect();
                            let methods: Vec<jni::sys::JNINativeMethod> = table
                                .iter()
                                .enumerate()
                                .map(|(i, (_, _, f))| jni::sys::JNINativeMethod {
                                    name: names[i].as_ptr() as *mut c_char,
                                    signature: sigs[i].as_ptr() as *mut c_char,
                                    fnPtr: *f as *mut c_void,
                                })
                                .collect();
                            let functions = *env.get_native_interface();
                            let rc = match (*functions).RegisterNatives {
                                Some(register) => register(
                                    env.get_native_interface(),
                                    class.as_raw(),
                                    methods.as_ptr(),
                                    methods.len() as jni::sys::jint,
                                ),
                                None => -1,
                            };
                            if rc == 0 {
                                Ok(())
                            } else {
                                let _ = env.exception_clear();
                                Err(format!("RegisterNatives rc={rc}"))
                            }
                        }
                        Err(error) => Err(error.to_string()),
                    }
                }
                Err(error) => Err(error.to_string()),
            },
            Err(error) => Err(error.to_string()),
        }
    };
    match outcome {
        Ok(()) => bootlog("jni register natives ok"),
        Err(error) => bootlog(&format!("jni register natives err {error}")),
    }
}

/// winit/android-activity entry point: exported, unmangled, "Rust" ABI
/// `fn android_main(app: AndroidApp)` (android-activity 0.6).
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub fn android_main(app: AndroidApp) {
    // Zeryth H10a: keep the JavaVM/activity pointers and register the hub
    // hand-off before the app is stored for the event loop.
    ZERYTH_VM.store(app.vm_as_ptr(), std::sync::atomic::Ordering::Release);
    ZERYTH_ACTIVITY.store(
        app.activity_as_ptr(),
        std::sync::atomic::Ordering::Release,
    );
    horizon_client::android_main::zeryth_set_hub_opener(open_hub_jni);
    horizon_client::android_main::zeryth_set_mirror_openers(
        text_mirror_jni,
        hide_text_mirror_jni,
        hide_keyboard_jni,
    );
    // Panic hook FIRST: the Android spike has no visible stderr, so every
    // panic is appended to the same horizon-boot.log files as the milestones.
    std::panic::set_hook(Box::new(|info| {
        let location = info
            .location()
            .map(|l| format!("{}:{}:{}", l.file(), l.line(), l.column()))
            .unwrap_or_else(|| "unknown".to_owned());
        let payload = if let Some(text) = info.payload().downcast_ref::<&str>() {
            (*text).to_owned()
        } else if let Some(text) = info.payload().downcast_ref::<String>() {
            text.clone()
        } else {
            "non-string panic payload".to_owned()
        };
        bootlog(&format!("PANIC {location}: {payload}"));
    }));
    resolve_and_store(app);
    // Zeryth H12: bind HorizonActivity's native methods now (after the app is
    // stored so the bootlog has its paths).
    register_natives_jni();
    bootlog(&format!(
        "main thread stack limit: {}; RUST_MIN_STACK={:?}; android_main glue thread stack requested=144MiB",
        main_stack_limit(),
        std::env::var("RUST_MIN_STACK")
    ));
    bootlog("game android_main: calling horizon_game::main");
    crate::main();
    bootlog("game android_main: horizon_game::main returned");
}

// --- Zeryth C3: JNI bridge for the launcher's controls overlay ---------------
// Instance methods on android.zeryth.launcher.engine.HorizonActivity; the
// standard JNI names need no RegisterNatives. NativeActivity's glue dlopens
// libhorizon.so in onCreate before HorizonActivity's onCreate body sets the
// bridge, so these symbols resolve by the time the overlay calls them.

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendTouchEvent(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    action: jni::sys::jint,
    pointer: jni::sys::jint,
    x: jni::sys::jfloat,
    y: jni::sys::jfloat,
) {
    horizon_client::android_main::zeryth_push_touch_event(action, pointer, x, y);
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendTouchLook(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    dx: jni::sys::jfloat,
    dy: jni::sys::jfloat,
) {
    horizon_client::android_main::zeryth_push_touch_look(dx, dy);
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendCustomInput(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    token: jni::objects::JString,
) {
    if token.is_null() {
        return;
    }
    if let Ok(token) = env.get_string(&token) {
        horizon_client::android_main::zeryth_push_custom_input(String::from(token));
    }
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSendCustomInputState(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    token: jni::objects::JString,
    down: jni::sys::jboolean,
) {
    if token.is_null() {
        return;
    }
    if let Ok(token) = env.get_string(&token) {
        horizon_client::android_main::zeryth_push_custom_input_state(
            String::from(token),
            down != 0,
        );
    }
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeZerythPlaying(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jboolean {
    jni::sys::jboolean::from(horizon_client::android_main::zeryth_playing())
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeGetZerythFps(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jint {
    horizon_client::android_main::zeryth_fps()
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeZerythCursorShape(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jint {
    horizon_client::android_main::zeryth_cursor_shape()
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSetZerythHubOpen(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    open: jni::sys::jboolean,
) {
    horizon_client::android_main::zeryth_set_hub_open(open != 0);
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeSetZerythBallVisible(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    visible: jni::sys::jboolean,
) {
    horizon_client::android_main::zeryth_set_ball_visible(visible != 0);
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestTouchReload(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    horizon_client::android_main::zeryth_request_touch_reload();
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestHubEditor(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    horizon_client::android_main::zeryth_request_editor();
}

/// Zeryth H10b: the hub's "Engine Touch Settings" entry opens Options > Touch.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeRequestTouchSettings(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    horizon_client::android_main::zeryth_request_touch_settings();
}

/// Zeryth: the hidden keyboard editor (HorizonTextMirror) forwards an edit: the
/// whole text, cursor and selection anchor (code points) and generation.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorEdit(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    text: jni::objects::JString,
    cursor: i32,
    anchor: i32,
    generation: i32,
) {
    if text.is_null() {
        return;
    }
    if let Ok(text) = env.get_string(&text) {
        horizon_client::android_main::zeryth_push_mirror_event(
            horizon_client::android_main::ZerythMirrorEvent::Edit {
                text: String::from(text),
                cursor: cursor.max(0) as usize,
                anchor: anchor.max(0) as usize,
                generation,
            },
        );
    }
}

/// Zeryth: the hidden keyboard editor's action key (Send, Done...).
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorAction(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    horizon_client::android_main::zeryth_push_mirror_event(
        horizon_client::android_main::ZerythMirrorEvent::Action,
    );
}

/// Zeryth: a key the hidden keyboard editor passed on (KeyEvent.KEYCODE_*).
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeMirrorKey(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    key_code: i32,
) {
    horizon_client::android_main::zeryth_push_mirror_event(
        horizon_client::android_main::ZerythMirrorEvent::Key(key_code),
    );
}

/// Zeryth: the on-screen keyboard's height in window pixels (0 when hidden).
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_android_zeryth_launcher_engine_HorizonActivity_nativeImeHeight(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    pixels: i32,
) {
    horizon_client::android_main::zeryth_set_ime_height(pixels);
}
"""
game_am_path = GAME / "src" / "android_main.rs"
if game_am_path.is_file() and game_am_path.read_text(encoding="utf-8") == GAME_ANDROID_MAIN:
    print(f"patch: {game_am_path.relative_to(ROOT)}: already present")
else:
    game_am_path.write_text(GAME_ANDROID_MAIN, encoding="utf-8")
    print(f"patch: {game_am_path.relative_to(ROOT)}: written")


# --- 9. H7: touch -> cursor + left-click synthesis (Android menus) ----------
# winit's Android backend emits only WindowEvent::Touch for finger touches
# (no MouseInput/CursorMoved synthesis), while Horizon's title, loading and
# in-game screens click on CursorMoved/MouseInput. Each ApplicationHandler's
# window_event consumes Touch and replays the synthesized events through the
# same handler (recursion stops because synthetic events are not Touch).
# 9a. loading_screen::App (Loading + Ready/Game on the game event loop).
replace_once(
    ls_rs,
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        match self {\n"
    "            App::Loading(loading) => {\n"
    "                let _resize = if matches!(event, WindowEvent::Resized(_)) {\n"
    "                    startup::quiet_step(\"loading.resize\")\n"
    "                } else {\n"
    "                    None\n"
    "                };\n"
    "                loading.window_event(event_loop, id, event);\n"
    "            }\n"
    "            App::Ready(game) => game.window_event(event_loop, id, event),\n"
    "        }\n"
    "    }\n",
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        if matches!(event, WindowEvent::Touch(_)) {\n"
    "            // Zeryth C1: once the game is Ready, in-play MCPE touches go to\n"
    "            // Game's own Touch handling (TouchControls) instead of the H7\n"
    "            // mouse synthesis; Loading and every other state keep synthesis\n"
    "            // (as do menus in Game::window_event).\n"
    "            let mcpe = match self {\n"
    "                App::Ready(game) => {\n"
    "                    let game = game.game();\n"
    "                    game.zeryth_overlay_refresh();\n"
    "                    game.mcpe_touch_active()\n"
    "                }\n"
    "                App::Loading(_) => false,\n"
    "            };\n"
    "            if !mcpe {\n"
    "                for synthetic in crate::android_main::touch_events(&event) {\n"
    "                    self.window_event(event_loop, id, synthetic);\n"
    "                }\n"
    "                return;\n"
    "            }\n"
    "        }\n"
    "        match self {\n"
    "            App::Loading(loading) => {\n"
    "                let _resize = if matches!(event, WindowEvent::Resized(_)) {\n"
    "                    startup::quiet_step(\"loading.resize\")\n"
    "                } else {\n"
    "                    None\n"
    "                };\n"
    "                loading.window_event(event_loop, id, event);\n"
    "            }\n"
    "            App::Ready(game) => game.window_event(event_loop, id, event),\n"
    "        }\n"
    "    }\n",
    "crate::android_main::touch_events",
)

# 9b. Game's ApplicationHandler (window_handler.rs; used by paths that call it
# directly, e.g. split/repro handlers that bypass loading_screen::App). The
# touch interception lives at the top of `window_input`, before the ios block
# and the handle_window_event routing (play_touch/menu_touch).
wh_rs = CLIENT / "src" / "game" / "runtime" / "window_handler.rs"
replace_once(
    wh_rs,
    "    pub(super) fn window_input(\n"
    "        &mut self,\n"
    "        event_loop: &ActiveEventLoop,\n"
    "        id: WindowId,\n"
    "        event: WindowEvent,\n"
    "    ) {\n"
    "        // ios: fingers drive the touch controls (game/interface/touch_input.rs).\n",
    "    pub(super) fn window_input(\n"
    "        &mut self,\n"
    "        event_loop: &ActiveEventLoop,\n"
    "        id: WindowId,\n"
    "        event: WindowEvent,\n"
    "    ) {\n"
    "        if matches!(event, WindowEvent::Touch(_)) {\n"
    "            // Zeryth C1: in play the in-engine MCPE touch controls (when\n"
    "            // active: Android, no zeryth-controls.json marker) consume\n"
    "            // touches in Game's own Touch handling (handle_window_event\n"
    "            // -> handle_window_event_inner); menus, loading, prompts and\n"
    "            // the ZL2/ZL1 overlay keep the H7 mouse synthesis.\n"
    "            self.zeryth_overlay_refresh();\n"
    "            if self.mcpe_touch_active() {\n"
    "                // Zeryth C1: route in-play MCPE touches to our touch_controls\n"
    "                // path (with tap schemes) instead of upstream play_touch.\n"
    "                self.handle_window_event(\n"
    "                    event_loop, id, event, input_trace::InputOrigin::User,\n"
    "                );\n"
    "                return;\n"
    "            }\n"
    "            for synthetic in crate::android_main::touch_events(&event) {\n"
    "                self.window_input(event_loop, id, synthetic);\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        // ios: fingers drive the touch controls (game/interface/touch_input.rs).\n",
    "crate::android_main::touch_events",
)

# 9b2. Disable upstream Android touch (play_touch/menu_touch). It now lives in
# handle_window_event_as, so routing in-play MCPE touches there let upstream
# consume them and draw a second, forced-crosshair TouchControls overlay on
# top of ours. The C1/H7 path in Game::dispatch_window_event owns touches.
replace_once(
    wh_rs,
    "        // Android only: part 11a promises no desktop change, so a\n"
    "        // desktop touchscreen does not get the play controls.\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        if let WindowEvent::Touch(touch) = event {\n",
    "        // Zeryth: upstream Android touch (play_touch/menu_touch) is disabled;\n"
    "        // the in-engine MCPE controls and the launcher's ZL2 overlay own\n"
    "        // touches through the C1/H7 path instead.\n"
    "        #[cfg(any())]\n"
    "        if let WindowEvent::Touch(touch) = event {\n",
    "Zeryth: upstream Android touch (play_touch/menu_touch) is disabled",
)

# 9c. Missing (no-resources screen) ApplicationHandler.
replace_once(
    nr_rs,
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        let Some(window) = self.window.clone().filter(|w| w.id() == id) else {\n",
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        if matches!(event, WindowEvent::Touch(_)) {\n"
    "            for synthetic in crate::android_main::touch_events(&event) {\n"
    "                self.window_event(event_loop, id, synthetic);\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        let Some(window) = self.window.clone().filter(|w| w.id() == id) else {\n",
    "crate::android_main::touch_events",
)


# --- 10. C1: wire the vendored TouchControls (MCPE touch/crosshair) ---------
# Game already loads the touch layout (touch_settings: horizon-touch.json) and
# owns a TouchControls now; while mcpe_touch_active() (Android, Playing, no
# launcher marker zeryth-controls.json, no prompt/pause) winit Touch events
# feed it, poll_pads merges its PadState into the controller state and routes
# key_events()/take_tap() through the physical-input dispatch, the HUD draws
# it, and the H7 menu synthesis at Game::window_event is skipped so each touch
# has one consumer. Bootlog counters live in android_main.rs helpers.
# 10a. android_main.rs helpers (zeryth_controls_present, mcpe_log_*) are part
# of ANDROID_MAIN above.

# 10b. Game struct: touch_controls + marker stat fields.
replace_once(
    game_rs,
    "    /// This player's touch layout (`horizon-touch.json`), loaded at client start.\n"
    "    touch_settings: horizon_client_render::touch::Settings,\n",
    "    /// This player's touch layout (`horizon-touch.json`), loaded at client start.\n"
    "    touch_settings: horizon_client_render::touch::Settings,\n"
    "    /// Zeryth C1: in-engine MCPE touch controls (Android), fed from winit\n"
    "    /// `Touch` in `handle_window_event_inner` while `mcpe_touch_active()`.\n"
    "    touch_controls: horizon_client_render::touch::TouchControls,\n"
    "    /// Zeryth C1: launcher `zeryth-controls.json` marker stat (present =\n"
    "    /// the ZL2/ZL1 overlay owns controls, absent = MCPE), refreshed at most\n"
    "    /// once a second by `zeryth_overlay_refresh`. C4 formalizes the gate.\n"
    "    zeryth_overlay_checked: Instant,\n"
    "    zeryth_overlay: bool,\n",
    "touch_controls: horizon_client_render::touch::TouchControls,",
)

# 10c. Game constructor: initialise the controls from the same layout file
# (the viewport aspect follows the first Resized/touch; TouchControls defaults
# 16:9 until then) and stat the marker once at startup.
replace_once(
    game_init_rs,
    "            // A missing or unreadable file gives the defaults; mod buttons are\n"
    "            // merged at read time, never persisted.\n"
    "            touch_settings: horizon_client_render::touch::Settings::load(&Self::touch_settings_path()),\n",
    "            // A missing or unreadable file gives the defaults; mod buttons are\n"
    "            // merged at read time, never persisted.\n"
    "            touch_settings: horizon_client_render::touch::Settings::load(&Self::touch_settings_path()),\n"
    "            touch_controls: {\n"
    "                let mut controls = horizon_client_render::touch::TouchControls::default();\n"
    "                controls.settings = horizon_client_render::touch::Settings::load(\n"
    "                    &Self::touch_settings_path(),\n"
    "                );\n"
    "                controls\n"
    "            },\n"
    "            zeryth_overlay_checked: Instant::now(),\n"
    "            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),\n",
    "zeryth_overlay_checked: Instant::now(),",
)

# 10d. Game's Touch handling: feed TouchControls while MCPE owns play.
replace_once(
    game_window_events_rs,
    "        if matches!(event, WindowEvent::Touch(_)) && !self.scripted_run() {\n"
    "            self.last_input = Instant::now();\n"
    "        }\n",
    r"""        if let WindowEvent::Touch(touch) = &event
            && !self.scripted_run()
        {
            self.last_input = Instant::now();
            // Zeryth C1: in-world MCPE touch controls. The H7 menu synthesis
            // is skipped for this touch while mcpe_touch_active(), so the
            // controls are the single consumer; menus keep synthesis because
            // mcpe_touch_active() is Playing-only.
            if self.mcpe_touch_active() {
                let size = self
                    .window
                    .as_ref()
                    .map(|w| w.inner_size())
                    .unwrap_or_default();
                let (width, height) = (size.width.max(1), size.height.max(1));
                self.touch_controls.viewport(width, height);
                let point = [
                    touch.location.x as f32 / width as f32,
                    touch.location.y as f32 / height as f32,
                ];
                let started = touch.phase == winit::event::TouchPhase::Started;
                // Mirror Starling's Android controls: Cancelled lifts the
                // finger as Ended does (touch.rs lift() removes its role).
                let ended = matches!(
                    touch.phase,
                    winit::event::TouchPhase::Ended | winit::event::TouchPhase::Cancelled
                );
                // Read when the finger lands (touch.rs snapshots it in land()):
                // whether a hold on the world uses the held item.
                self.touch_controls.hold_uses_item = self
                    .inventory
                    .get(self.selected)
                    .and_then(|stack| stack.as_ref())
                    .is_some_and(|stack| {
                        horizon_client_render::touch::item_uses_on_tap(&stack.item)
                    });
                // Zeryth C2: a tap on the hotbar selects its slot (Starling's
                // pointer() hotbar handling: Started, no control under the
                // finger, the GUI-pixel hotbar rect) through the number-key
                // path; the finger is ignored so it never becomes a world tap.
                let mut hotbar_tap = None;
                if started && self.touch_controls.control_at(point).is_none() {
                    let gui =
                        Self::gui_metrics([width, height], self.settings.gui_scale_inputs());
                    let gui_point = [
                        touch.location.x as f32 / gui.scale,
                        touch.location.y as f32 / gui.scale,
                    ];
                    if let Some(slot) = horizon_client_render::touch::hotbar_slot(
                        gui.width,
                        gui.height,
                        gui_point,
                    ) {
                        self.touch_controls.ignore(touch.id);
                        hotbar_tap = Some(slot);
                    }
                }
                let delta = if hotbar_tap.is_some() {
                    [0.0, 0.0]
                } else {
                    self.touch_controls.update(touch.id, point, started, ended)
                };
                crate::android_main::mcpe_log_touch(touch.id, touch.phase, point, delta);
                if let Some(slot) = hotbar_tap {
                    self.mcpe_hotbar_tap(slot);
                    crate::android_main::mcpe_log_hotbar(slot);
                }
                if delta != [0.0, 0.0] {
                    // Camera turn in degrees (touch sensitivity included);
                    // 0.15 deg per mouse unit, so the frame's apply_mouse_look
                    // turns it with exactly the mouse path's sensitivity,
                    // invert, smooth camera, scoping and zoom, bypassing only
                    // its captured/focused gate for mcpe_touch_active().
                    let mut turn = horizon_client_render::touch::camera_delta(
                        delta,
                        width,
                        height,
                        &self.touch_controls.settings,
                    );
                    if turn != [0.0, 0.0] {
                        // Starling's mobile touch look carries its 1.75x
                        // thumb-turn boost and 0.15 mouse floor (`mouse_scale` in
                        // crates/sunrise-client-render/src/android_controls.rs:125);
                        // MouseLook applies the bare vanilla curve, so scale by
                        // the same ratio here (touch look only) to match it.
                        let m = f64::from(self.settings.sensitivity.clamp(0.0, 1.0));
                        let ss = m * 0.6 + 0.2;
                        let vanilla = ss * ss * ss * 8.0;
                        let boost = vanilla.max(0.15) * 1.75 / vanilla;
                        turn = [
                            (f64::from(turn[0]) * boost) as f32,
                            (f64::from(turn[1]) * boost) as f32,
                        ];
                        self.mouse.add_motion(
                            f64::from(turn[0]) / 0.15,
                            f64::from(turn[1]) / 0.15,
                        );
                    }
                }
            }
        }
""",
    "crate::android_main::mcpe_log_touch",
)

# 10e. Resized: keep the touch controls' aspect in sync with the surface.
replace_once(
    game_window_events_rs,
    "                WindowEvent::Resized(size) => {\n"
    "                    if let Some(r) = &mut self.renderer {\n"
    "                        r.resize(size.width, size.height);\n"
    "                    }\n"
    "                    self.observe_fullscreen();\n"
    "                }\n",
    "                WindowEvent::Resized(size) => {\n"
    "                    if let Some(r) = &mut self.renderer {\n"
    "                        r.resize(size.width, size.height);\n"
    "                    }\n"
    "                    self.touch_controls.viewport(size.width, size.height);\n"
    "                    self.observe_fullscreen();\n"
    "                }\n",
    "self.touch_controls.viewport(size.width, size.height);",
)

# 10f. apply_mouse_look: bypass only the captured/focused gate for touch look.
pc_rs = CLIENT / "src" / "game" / "interface" / "pointer_capture.rs"
replace_once(
    pc_rs,
    "        let pointer = self.captured || self.agent_pointer;\n"
    "        let grabbed = pointer && self.screen == Screen::Playing && self.player.is_some();\n"
    "        let active = self.focused || self.agent_pointer;\n",
    "        // Zeryth C1: MCPE touch look accumulates in the same MouseLook\n"
    "        // (`mouse.add_motion` in the Touch handler); bypass only its\n"
    "        // captured/focused gate while the touch controls own play.\n"
    "        let touch_look = self.mcpe_touch_active();\n"
    "        let pointer = self.captured || self.agent_pointer || touch_look;\n"
    "        let grabbed = pointer && self.screen == Screen::Playing && self.player.is_some();\n"
    "        let active = self.focused || self.agent_pointer || touch_look;\n",
    "let touch_look = self.mcpe_touch_active()",
)

# 10g. HUD: draw the controls over the world HUD while MCPE owns play.
hud_rs = CLIENT / "src" / "game" / "interface" / "hud.rs"
replace_once(
    hud_rs,
    "        self.draw_pad_over_hud(batch);\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        self.draw_touch_controls(size, batch);\n",
    "        self.draw_pad_over_hud(batch);\n"
    "        // Zeryth C1: in-world MCPE touch controls over the world HUD.\n"
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        self.draw_touch_controls(size, batch);\n",
    "crate::android_main::mcpe_log_draw();",
)

# 10h. HUD throttle: never reuse a cached batch while touch controls draw.
ht_rs = CLIENT / "src" / "game" / "interface" / "hud_throttle.rs"
replace_once(
    ht_rs,
    "    pub(in crate::game) fn hud_reusable(&self) -> bool {\n"
    "        use mod_api::{__private::listened, HookId};\n"
    "        (self.screen == Screen::Playing || self.chat_reusable())\n",
    "    pub(in crate::game) fn hud_reusable(&self) -> bool {\n"
    "        use mod_api::{__private::listened, HookId};\n"
    "        // Zeryth C1: the MCPE touch controls are redrawn every frame.\n"
    "        !self.mcpe_touch_active()\n"
    "            && (self.screen == Screen::Playing || self.chat_reusable())\n",
    "!self.mcpe_touch_active()\n            && (self.screen == Screen::Playing || self.chat_reusable())",
)

# 10i. pad/mod.rs: marker refresh + mcpe_touch_active + token/tap dispatch.
pad_rs = CLIENT / "src" / "game" / "interface" / "pad" / "mod.rs"
replace_once(
    pad_rs,
    "    fn pad_context(&self) -> Context {\n",
    "    /// Zeryth C1: refresh the launcher's control-style marker\n"
    "    /// (`<game dir>/zeryth-controls.json`, written/deleted by the launcher's\n"
    "    /// control-style picker; `game_dir()` is the cwd set by `--game-dir`,\n"
    "    /// the same folder as Kotlin's gameHome) at most once a second. Present\n"
    "    /// = the ZL2/ZL1 overlay owns controls; absent = the in-engine MCPE\n"
    "    /// touch controls are active. C4 formalizes this marker gate through\n"
    "    /// `zeryth_controls`; the marker stat is the interim equivalent.\n"
    "    pub(in crate::game) fn zeryth_overlay_refresh(&mut self) {\n"
    "        if self.zeryth_overlay_checked.elapsed() < Duration::from_secs(1) {\n"
    "            return;\n"
    "        }\n"
    "        self.zeryth_overlay_checked = Instant::now();\n"
    "        self.zeryth_overlay = crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "    }\n"
    "\n"
    "    /// Zeryth C1: whether the in-engine MCPE touch controls own in-world\n"
    "    /// touches: Android only, no `zeryth-controls.json` marker, in play with\n"
    "    /// no screen, prompt or pause over the world and a local player.\n"
    "    pub(in crate::game) fn mcpe_touch_active(&self) -> bool {\n"
    "        cfg!(target_os = \"android\")\n"
    "            && !self.zeryth_overlay\n"
    "            && !self.pause\n"
    "            && !self.pad_in_menu()\n"
    "            && self.screen == Screen::Playing\n"
    "            && self.player.is_some()\n"
    "    }\n"
    "\n"
    "    /// Zeryth C1: dispatch TouchControls key/action tokens through the same\n"
    "    /// mapping paths as physical input (`mapped_key_event` for the mapping's\n"
    "    /// default key, `mouse_mapping` for its default mouse button).\n"
    "    fn mcpe_dispatch_touch_tokens(&mut self, tokens: Vec<(String, bool)>) {\n"
    "        for (token, down) in tokens {\n"
    "            if let Some(mapping) = token.strip_prefix(\"action:\") {\n"
    "                let default = horizon_client::keybinds::KeyBinds::default_of(mapping);\n"
    "                if let Some(key) = horizon_client::keybinds::key_code(default) {\n"
    "                    if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                        log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                    }\n"
    "                } else if let Some(button) =\n"
    "                    horizon_client::keybinds::mouse_button(default)\n"
    "                {\n"
    "                    if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {\n"
    "                        log::warn!(\"Zeryth MCPE mouse {token}: {error}\");\n"
    "                    }\n"
    "                }\n"
    "            } else if let Some(key) = horizon_client::keybinds::key_code(&token) {\n"
    "                if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                    log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "    }\n"
    "\n"
    "    /// Zeryth C1: route a world tap (`TouchControls::take_tap`) through the\n"
    "    /// mouse-click-in-world dispatch (`mouse_mapping` -> `play_mouse`): a tap\n"
    "    /// without a held use item is the attack button (left), with one the use\n"
    "    /// button (right), pressed and released once. Horizon aims world actions\n"
    "    /// along the crosshair; in the default Crosshair scheme TouchControls::aim\n"
    "    /// is (0.5, 0.5).\n"
    "    fn mcpe_dispatch_tap(&mut self, held_use: bool) {\n"
    "        let button = if held_use {\n"
    "            MouseButton::Right\n"
    "        } else {\n"
    "            MouseButton::Left\n"
    "        };\n"
    "        for pressed in [true, false] {\n"
    "            if let Err(error) = self.mouse_mapping(button, pressed, Source::Keyboard) {\n"
    "                log::warn!(\"Zeryth MCPE tap: {error}\");\n"
    "            }\n"
    "        }\n"
    "    }\n"
    "\n"
    "    fn pad_context(&self) -> Context {\n",
    "pub(in crate::game) fn mcpe_touch_active(&self) -> bool {",
)

# 10j. poll_pads: poll_state + merge into the pad state; release off play.
replace_once(
    pad_rs,
    "        let mut state = hardware.merge(&self.pad.injected).merge(&touch_state);\n"
    "        for button in std::mem::take(&mut self.pad.taps) {\n"
    "            self.pad.injected.set(button, false);\n"
    "        }\n",
    r"""        let mut state = hardware.merge(&self.pad.injected).merge(&touch_state);
        for button in std::mem::take(&mut self.pad.taps) {
            self.pad.injected.set(button, false);
        }
        // Zeryth C1/C2: in-world MCPE touch controls (Android, Playing, no
        // zeryth-controls.json marker). poll_state/key_events/take_tap and the
        // icon-button requests are consumed exactly once here, once per loop
        // iteration before the pad edges and the tick, as Starling's
        // mobile_frame does. C4 formalizes the marker gate; the marker stat is
        // the interim equivalent.
        let (touch_keys, touch_tap, touch_aim, touch_requests): (
            Vec<(String, bool)>,
            Option<bool>,
            Option<[f32; 2]>,
            [bool; 4],
        ) = if self.mcpe_touch_active() {
            let touch = self.touch_controls.poll_state();
            crate::android_main::mcpe_log_pad(&touch, self.touch_controls.aim);
            // Merge into the controller state the game already reads: buttons
            // OR and triggers clamp-add (PadState::merge); a touch stick wins
            // its axis pair only when its magnitude exceeds the pad's
            // (Starling's touch/pad fold).
            let base_left = state.left;
            let base_right = state.right;
            state = state.merge(&touch);
            state.left = if touch.left[0].hypot(touch.left[1])
                > base_left[0].hypot(base_left[1])
            {
                touch.left
            } else {
                base_left
            };
            state.right = if touch.right[0].hypot(touch.right[1])
                > base_right[0].hypot(base_right[1])
            {
                touch.right
            } else {
                base_right
            };
            // Zeryth C2: the on-screen Chat/Settings/Debug/Perspective buttons.
            let requests = [
                std::mem::take(&mut self.touch_controls.chat_requested),
                std::mem::take(&mut self.touch_controls.settings_requested),
                std::mem::take(&mut self.touch_controls.debug_requested),
                std::mem::take(&mut self.touch_controls.perspective_requested),
            ];
            let keys = self.touch_controls.key_events();
            let tap = self.touch_controls.take_tap();
            let aim = self.touch_controls.aim;
            (keys, tap, aim, requests)
        } else {
            // Off play (menus, prompts, pause, overlay marker): release every
            // touch finger/button so nothing stays held while a menu owns the
            // screen, and let any custom-button releases go out.
            self.touch_controls.clear();
            (self.touch_controls.key_events(), None, None, [false; 4])
        };
""",
    "Zeryth C2: the on-screen Chat/Settings/Debug/Perspective buttons.",
)

# 10k. poll_pads: dispatch the tokens and the tap after the state is committed.
replace_once(
    pad_rs,
    "        self.pad.state = state;\n"
    "        self.pad_radial_frame();\n"
    "        self.pad_drop_frame();\n"
    "        if self.options.agent_session.is_none() {\n"
    "            self.pad_output_frame();\n"
    "        }\n",
    r"""        self.pad.state = state;
        // Zeryth C1/C2/H15: touch tokens (custom buttons, offhand swap), a
        // short world tap and the icon buttons go through the physical-input
        // mapping dispatch after the state is committed. A tap carries its own
        // surface point into the click it queues, so it needs no shared slot.
        self.mcpe_dispatch_touch_tokens(touch_keys);
        if let Some(held_use) = touch_tap {
            let aim = if self.touch_controls.crosshair() {
                None
            } else {
                touch_aim
            };
            self.mcpe_dispatch_tap(held_use, aim);
        }
        self.mcpe_dispatch_button_requests(touch_requests);
        self.pad_radial_frame();
        self.pad_drop_frame();
        if self.options.agent_session.is_none() {
            self.pad_output_frame();
        }
""",
    "self.mcpe_dispatch_button_requests(touch_requests);",
)

# 10l. idle(): refresh the marker stat at most once a second.
replace_once(
    wh_rs,
    "        self.flush_dropped_files();\n"
    "        self.input_frame();\n",
    "        self.flush_dropped_files();\n"
    "        // Zeryth C1: refresh the control-style marker stat (<= once a second).\n"
    "        self.zeryth_overlay_refresh();\n"
    "        self.input_frame();\n",
    "        // Zeryth C1: refresh the control-style marker stat (<= once a second).\n        self.zeryth_overlay_refresh();",
)


# --- 11. C2: complete MCPE scheme surface -----------------------------------
# Settings page (Android only, Starling's placement: Options > Controls >
# "Touch Controls..."), hotbar tap, icon buttons, tap-scheme aiming and the
# Starling touch-look sensitivity ratio.
settings_rs = CRATES / "horizon-client-render" / "src" / "settings.rs"
opt_rs = CRATES / "horizon-client-ui" / "src" / "options_ui.rs"
opt_opt_rs = CRATES / "horizon-client-ui" / "src" / "options_ui" / "opt.rs"
rows_rs = CRATES / "horizon-client-ui" / "src" / "options_ui" / "rows.rs"
options_rs = CLIENT / "src" / "game" / "interface" / "options.rs"
play_keys_rs = CLIENT / "src" / "game" / "interface" / "play_keys.rs"
hand_rs = CLIENT / "src" / "game" / "items" / "hand.rs"
remote_input_rs = CLIENT / "src" / "game" / "network" / "remote" / "input.rs"

# 11a. render Settings: the touch layout lives in Settings for the options UI.
replace_once(
    settings_rs,
    r"""    pub leaf_culling_support: Option<crate::resource_source::LeafCullingSupport>,
}
""",
    r"""    pub leaf_culling_support: Option<crate::resource_source::LeafCullingSupport>,
    /// The touch controls layout (`horizon-touch.json`), edited by the Touch
    /// Controls options page (Zeryth C2; loaded/saved by the game, not options.txt).
    pub touch: crate::touch::Settings,
}
""",
    "pub touch: crate::touch::Settings,",
)
replace_once(
    settings_rs,
    r"""            running_pack: None,
            leaf_culling_support: None,
        }
    }
}
fn put_f(f: &mut OptionsFile, key: &str, v: f32) {
""",
    r"""            running_pack: None,
            leaf_culling_support: None,
            touch: Default::default(),
        }
    }
}
fn put_f(f: &mut OptionsFile, key: &str, v: f32) {
""",
    "            touch: Default::default(),\n        }\n    }\n}\nfn put_f",
)
replace_once(
    settings_rs,
    r"""            leaf_culling_support: None,
            auto_jump: f.bool("autoJump"),
""",
    r"""            leaf_culling_support: None,
            touch: Default::default(),
            auto_jump: f.bool("autoJump"),
""",
    "            touch: Default::default(),\n            auto_jump: f.bool(\"autoJump\"),",
)
replace_once(
    opt_opt_rs,
    r"""    /// `Options.maxAnisotropyBit`.
    MaxAnisotropy,
}
""",
    r"""    /// `Options.maxAnisotropyBit`.
    MaxAnisotropy,
    /// Zeryth C2: the Touch Controls page (`touch::Settings`, `horizon-touch.json`).
    TouchMode,
    TouchCrosshairGestures,
    TouchAttackButtonLook,
    TouchOffhand,
    TouchShield,
    TouchLeftHand,
    TouchSwapJumpSneak,
    TouchSprintButton,
    TouchSprintToggle,
    TouchAutoSprint,
    TouchInteract,
    TouchDynamicJoystick,
    TouchSensitivity,
    TouchSensitivityHorizontal,
    TouchSensitivityVertical,
    TouchButtonScale,
    TouchCircleSize,
    TouchDynamicAreaX,
    TouchDynamicAreaY,
}
""",
    "    TouchDynamicAreaY,\n}",
)

# 11b. options_ui.rs: Page::Touch, the Controls button (Android only) and the
# Touch Controls rows + Opt arms (captions/values/ranges/cycles from Starling's
# options_ui.rs, with Horizon touch::Settings' fields).
replace_once(
    opt_rs,
    r"""    Mouse,
    Chat,
""",
    r"""    Mouse,
    /// Touch Controls (Zeryth C2): the in-engine MCPE touch layout and scheme,
    /// Android only (Starling's Page::Touch behind Controls' button).
    Touch,
    Chat,
""",
    "    /// Touch Controls (Zeryth C2)",
)
replace_once(
    opt_rs,
    r"""            Page::Mouse => "options.mouse_settings.title",
""",
    r"""            Page::Mouse => "options.mouse_settings.title",
            Page::Touch => "Touch Controls",
""",
    '            Page::Touch => "Touch Controls",',
)
replace_once(
    rows_rs,
    r"""            Page::Controls => {
                let mut rows = vec![Row::Buttons(
                    button(
                        0.0,
                        0.0,
                        150.0,
                        tr("options.mouse_settings"),
                        Act::Push(Page::Mouse),
                    ),
                    Some(button(
                        0.0,
                        0.0,
                        150.0,
                        tr("controls.keybinds"),
                        Act::Push(Page::KeyBinds),
                    )),
                )];
""",
    r"""            Page::Controls => {
                let mut rows = vec![Row::Buttons(
                    button(
                        0.0,
                        0.0,
                        150.0,
                        tr("options.mouse_settings"),
                        Act::Push(Page::Mouse),
                    ),
                    Some(button(
                        0.0,
                        0.0,
                        150.0,
                        tr("controls.keybinds"),
                        Act::Push(Page::KeyBinds),
                    )),
                )];
                // Zeryth C2: the in-engine MCPE touch controls page, Android only
                // (Starling shows its Touch Controls button under
                // `cfg!(target_os = "android")` on the Controls page).
                if cfg!(target_os = "android") {
                    rows.push(Row::Buttons(
                        button(
                            0.0,
                            0.0,
                            310.0,
                            Text::literal("Touch Controls..."),
                            Act::Push(Page::Touch),
                        ),
                        None,
                    ));
                }
""",
    'Text::literal("Touch Controls...")',
)
replace_once(
    rows_rs,
    r"""            Page::Mouse => pairs(MOUSE_OPTIONS),
""",
    r"""            Page::Touch => {
                let mut rows = vec![Row::Header("Movement & Look Sensitivity")];
                rows.push(Row::Big(Opt::TouchMode));
                rows.extend(pairs(&[
                    Opt::TouchCrosshairGestures,
                    Opt::TouchAttackButtonLook,
                    Opt::TouchSensitivity,
                    Opt::TouchSensitivityHorizontal,
                    Opt::TouchSensitivityVertical,
                ]));
                rows.push(Row::Header("HUD Buttons & Layout"));
                rows.extend(pairs(&[
                    Opt::TouchOffhand,
                    Opt::TouchShield,
                    Opt::TouchButtonScale,
                    Opt::TouchCircleSize,
                    Opt::TouchLeftHand,
                    Opt::TouchSwapJumpSneak,
                ]));
                rows.push(Row::Header("Joystick & Actions"));
                rows.extend(pairs(&[
                    Opt::TouchSprintButton,
                    Opt::TouchSprintToggle,
                    Opt::TouchAutoSprint,
                    Opt::TouchInteract,
                    Opt::TouchDynamicJoystick,
                    Opt::TouchDynamicAreaX,
                    Opt::TouchDynamicAreaY,
                ]));
                // No search box on this page (not in `settings_search_active`):
                // rows stay unfiltered, so a query left on Controls can't hide them.
                rows
            }
            Page::Mouse => pairs(MOUSE_OPTIONS),
""",
    "            Page::Touch => {",
)
replace_once(
    opt_opt_rs,
    r"""            Opt::MusicToast => "options.musicToast",
            Opt::Page(page, row) => pages::slider_caption(page, row),
""",
    r"""            Opt::MusicToast => "options.musicToast",
            // Zeryth C2: the Touch Controls page's captions (Starling's option
            // captions, English literals via lang's missing-key fallback).
            Opt::TouchMode => "Control scheme",
            Opt::TouchCrosshairGestures => "Touch gestures",
            Opt::TouchAttackButtonLook => "Look while interacting",
            Opt::TouchSensitivity => "Touch sensitivity",
            Opt::TouchSensitivityHorizontal => "Horizontal sensitivity",
            Opt::TouchSensitivityVertical => "Vertical sensitivity",
            Opt::TouchOffhand => "Swap hands button",
            Opt::TouchShield => "Raise shield with",
            Opt::TouchButtonScale => "Control button size",
            Opt::TouchCircleSize => "Touch circle size",
            Opt::TouchLeftHand => "Left handed",
            Opt::TouchSwapJumpSneak => "Swap jump / sneak",
            Opt::TouchSprintButton => "Sprint button",
            Opt::TouchSprintToggle => "Toggle sprint button",
            Opt::TouchAutoSprint => "Auto Sprint",
            Opt::TouchInteract => "Interact button",
            Opt::TouchDynamicJoystick => "Dynamic joystick",
            Opt::TouchDynamicAreaX => "Dynamic joystick width",
            Opt::TouchDynamicAreaY => "Dynamic joystick height",
            Opt::Page(page, row) => pages::slider_caption(page, row),
""",
    '            Opt::TouchMode => "Control scheme",',
)
replace_once(
    opt_opt_rs,
    r"""            Opt::Page(page, row) => pages::slider_kind(page, row),
            _ => Kind::Cycle,
        }
    }
    /// OptionInstance's static or value-dependent tooltip translation.
""",
    r"""            // Zeryth C2: Touch Controls sliders (Starling's ranges/steps).
            Opt::TouchCircleSize => unit(s.touch.circle_size, 16.0, 64.0),
            Opt::TouchDynamicAreaX => unit(s.touch.dynamic_area_x, 0.0, 1.0),
            Opt::TouchDynamicAreaY => unit(s.touch.dynamic_area_y, 0.0, 1.0),
            Opt::TouchSensitivity => unit(s.touch.sensitivity, 0.1, 3.0),
            Opt::TouchSensitivityHorizontal => unit(s.touch.sensitivity_horizontal, 0.1, 3.0),
            Opt::TouchSensitivityVertical => unit(s.touch.sensitivity_vertical, 0.1, 3.0),
            Opt::TouchButtonScale => unit(s.touch.button_scale, 0.5, 2.0),
            Opt::Page(page, row) => pages::slider_kind(page, row),
            _ => Kind::Cycle,
        }
    }
    /// OptionInstance's static or value-dependent tooltip translation.
""",
    "            Opt::TouchSensitivity => unit(s.touch.sensitivity, 0.1, 3.0),",
)
replace_once(
    opt_opt_rs,
    r"""        let c = self.caption();
        match self {
            Opt::ChatDelay => chat_delay_label(s),
""",
    r"""        let c = self.caption();
        // Zeryth C2: the Touch Controls page's rows (Starling's option captions
        // and value wording; English literals, the same fallback the page title
        // uses).
        let touch_value = match self {
            Opt::TouchMode => Some(
                crate::touch::Mode::SCHEMES
                    .iter()
                    .find(|(mode, split, _)| {
                        *mode == s.touch.mode
                            && (!matches!(
                                mode,
                                crate::touch::Mode::Dpad | crate::touch::Mode::Tap
                            ) || *split == s.touch.split_controls)
                    })
                    .map_or("Joystick & aim crosshair", |(_, _, label)| *label)
                    .to_owned(),
            ),
            Opt::TouchCircleSize => Some(format!("{} px", s.touch.circle_size.round())),
            Opt::TouchSensitivity => Some(format!("{:.0}%", s.touch.sensitivity * 100.0)),
            Opt::TouchSensitivityHorizontal => {
                Some(format!("{:.0}%", s.touch.sensitivity_horizontal * 100.0))
            }
            Opt::TouchSensitivityVertical => {
                Some(format!("{:.0}%", s.touch.sensitivity_vertical * 100.0))
            }
            Opt::TouchButtonScale => Some(format!("{:.0}%", s.touch.button_scale * 100.0)),
            Opt::TouchDynamicAreaX => Some(format!("{:.0}%", s.touch.dynamic_area_x * 100.0)),
            Opt::TouchDynamicAreaY => Some(format!("{:.0}%", s.touch.dynamic_area_y * 100.0)),
            Opt::TouchAttackButtonLook => {
                Some((if s.touch.attack_button_look { "ON" } else { "OFF" }).into())
            }
            Opt::TouchCrosshairGestures => {
                Some((if s.touch.crosshair_gestures { "ON" } else { "OFF" }).into())
            }
            Opt::TouchOffhand => Some((if s.touch.offhand_button { "ON" } else { "OFF" }).into()),
            Opt::TouchShield => Some((if s.touch.shield_button { "Button" } else { "Sneak" }).into()),
            Opt::TouchLeftHand => Some((if s.touch.left_handed { "ON" } else { "OFF" }).into()),
            Opt::TouchSwapJumpSneak => {
                Some((if s.touch.swap_jump_sneak { "ON" } else { "OFF" }).into())
            }
            Opt::TouchSprintButton => {
                Some((if s.touch.sprint_button { "ON" } else { "OFF" }).into())
            }
            Opt::TouchSprintToggle => {
                Some((if s.touch.sprint_toggle { "ON" } else { "OFF" }).into())
            }
            Opt::TouchAutoSprint => {
                Some((if s.touch.sprint_with_joystick { "ON" } else { "OFF" }).into())
            }
            Opt::TouchInteract => {
                Some((if s.touch.contextual_interact { "ON" } else { "OFF" }).into())
            }
            Opt::TouchDynamicJoystick => {
                Some((if s.touch.dynamic_joystick { "ON" } else { "OFF" }).into())
            }
            _ => None,
        };
        if let Some(value) = touch_value {
            return Text::literal(format!("{c}: {value}"));
        }
        match self {
            Opt::ChatDelay => chat_delay_label(s),
""",
    "        let touch_value = match self {",
)
replace_once(
    opt_opt_rs,
    r"""            Opt::Page(page, row) => pages::slide(page, row, v),
            _ => {}
        }
        if self.affects_preset() {
""",
    r"""            // Zeryth C2: Touch Controls sliders (Starling's ranges/steps).
            Opt::TouchCircleSize => s.touch.circle_size = step(16.0, 64.0),
            Opt::TouchDynamicAreaX => s.touch.dynamic_area_x = (v * 100.0).round() / 100.0,
            Opt::TouchDynamicAreaY => s.touch.dynamic_area_y = (v * 100.0).round() / 100.0,
            Opt::TouchSensitivity => s.touch.sensitivity = 0.1 + v * 2.9,
            Opt::TouchSensitivityHorizontal => s.touch.sensitivity_horizontal = 0.1 + v * 2.9,
            Opt::TouchSensitivityVertical => s.touch.sensitivity_vertical = 0.1 + v * 2.9,
            Opt::TouchButtonScale => s.touch.button_scale = 0.5 + v * 1.5,
            Opt::Page(page, row) => pages::slide(page, row, v),
            _ => {}
        }
        if self.affects_preset() {
""",
    "            Opt::TouchSensitivity => s.touch.sensitivity = 0.1 + v * 2.9,",
)
replace_once(
    opt_opt_rs,
    r"""            Opt::PadRadialMode | Opt::PadRadialStick => self.radial_step(s, back),
            _ => {}
        }
        if self.affects_preset() {
""",
    r"""            Opt::PadRadialMode | Opt::PadRadialStick => self.radial_step(s, back),
            // Zeryth C2: Touch Controls scheme (4 Mode::SCHEMES in Starling's
            // order/labels) and toggles.
            Opt::TouchMode => {
                let i = crate::touch::Mode::SCHEMES
                    .iter()
                    .position(|(mode, split, _)| {
                        *mode == s.touch.mode
                            && (!matches!(
                                mode,
                                crate::touch::Mode::Dpad | crate::touch::Mode::Tap
                            ) || *split == s.touch.split_controls)
                    })
                    .unwrap_or(0);
                let (mode, split, _) = crate::touch::Mode::SCHEMES[usize::from(next(
                    i as u8,
                    crate::touch::Mode::SCHEMES.len() as u8,
                ))];
                s.touch.mode = mode;
                s.touch.split_controls = split;
            }
            Opt::TouchCrosshairGestures => s.touch.crosshair_gestures ^= true,
            Opt::TouchAttackButtonLook => s.touch.attack_button_look ^= true,
            Opt::TouchOffhand => s.touch.offhand_button ^= true,
            Opt::TouchShield => s.touch.shield_button ^= true,
            Opt::TouchLeftHand => s.touch.left_handed ^= true,
            Opt::TouchSwapJumpSneak => s.touch.swap_jump_sneak ^= true,
            Opt::TouchSprintButton => s.touch.sprint_button ^= true,
            Opt::TouchSprintToggle => s.touch.sprint_toggle ^= true,
            Opt::TouchAutoSprint => s.touch.sprint_with_joystick ^= true,
            Opt::TouchInteract => s.touch.contextual_interact ^= true,
            Opt::TouchDynamicJoystick => s.touch.dynamic_joystick ^= true,
            _ => {}
        }
        if self.affects_preset() {
""",
    "            Opt::TouchMode => {",
)

# 11c. options.rs: seed Settings.touch when Options opens; save live layout to
# horizon-touch.json on Changed (bootlog), apply on SliderDrag.
replace_once(
    options_rs,
    r"""    /// Open the options screens (OptionsScreen) from the title or pause menu.
    pub(super) fn open_options(&mut self, from_title: bool) {
""",
    r"""    /// Zeryth C2: pull the Touch Controls page's layout (`settings.touch`,
    /// edited in place by the options UI) into the live controls, marking it
    /// dirty for the next save.
    fn sync_touch_settings_live(&mut self) {
        if self.settings.touch != self.touch_settings {
            self.touch_settings = self.settings.touch.clone();
            self.touch_controls.settings = self.touch_settings.clone();
            self.touch_settings_dirty = true;
        }
    }
    /// Zeryth C2: sync live, then save a dirty layout to `horizon-touch.json`
    /// (`touch::Settings::save`; the file game.rs loads at client start) with a
    /// bootlog line for the saved scheme.
    fn sync_touch_settings_from_options(&mut self) {
        self.sync_touch_settings_live();
        if !self.touch_settings_dirty {
            return;
        }
        self.touch_settings_dirty = false;
        if let Err(error) = self.touch_settings.save(&Self::touch_settings_path()) {
            log::warn!("Zeryth touch settings save: {error}");
            return;
        }
        crate::android_main::bootlog(&format!(
            "touch settings saved mode={:?} split={}",
            self.touch_settings.mode, self.touch_settings.split_controls
        ));
    }
    /// Open the options screens (OptionsScreen) from the title or pause menu.
    pub(super) fn open_options(&mut self, from_title: bool) {
""",
    "    fn sync_touch_settings_from_options(&mut self) {",
)
replace_once(
    options_rs,
    r"""        self.options_from_title = from_title;
        let minecart_improvements = self.minecart_improvements();
""",
    r"""        self.options_from_title = from_title;
        // Zeryth C2: the Touch Controls page (Android) edits `horizon-touch.json`
        // through `settings.touch`; seed it with the live layout.
        self.settings.touch = self.touch_settings.clone();
        let minecart_improvements = self.minecart_improvements();
""",
    "        self.settings.touch = self.touch_settings.clone();",
)
replace_once(
    options_rs,
    r"""                Event::Changed => {
                    self.settings.save(&Self::options_path());
                    self.settings.keys.sync_action_bindings();
                    self.apply_settings();
                    self.switch_mods();
                    self.sync_native_switches();
                    self.sync_pregen_option();
                    self.sync_agent_control();
                    self.ui.options.agent_status = self.agent_status_lines();
                }
                Event::SliderDrag => {
                    self.apply_settings();
                }
""",
    r"""                Event::Changed => {
                    self.settings.save(&Self::options_path());
                    self.settings.keys.sync_action_bindings();
                    self.apply_settings();
                    self.switch_mods();
                    self.sync_native_switches();
                    self.sync_pregen_option();
                    self.sync_agent_control();
                    self.ui.options.agent_status = self.agent_status_lines();
                    // Zeryth C2: persist a Touch Controls page change (`horizon-touch.json`)
                    // and update the live controls immediately.
                    self.sync_touch_settings_from_options();
                }
                Event::SliderDrag => {
                    self.apply_settings();
                    // Zeryth C2: touch sliders apply live; the release emits Changed.
                    self.sync_touch_settings_live();
                }
""",
    "                    self.sync_touch_settings_from_options();",
)
replace_once(
    options_rs,
    r"""                    self.settings.save(&Self::options_path());
                    let to_game = self.options_from_title;
""",
    r"""                    self.settings.save(&Self::options_path());
                    self.sync_touch_settings_from_options();
                    let to_game = self.options_from_title;
""",
    "                    self.sync_touch_settings_from_options();\n                    let to_game = self.options_from_title;",
)

# 11d. game.rs: the Touch Controls page change flag (saved on Changed/Close).
# Zeryth H15: the H14 `mcpe_tap_aim` cell that shared this block is gone; a
# tap's point now rides its own queued click (section 21).
replace_once(
    game_rs,
    r"""    zeryth_overlay_checked: Instant,
    zeryth_overlay: bool,
""",
    r"""    zeryth_overlay_checked: Instant,
    zeryth_overlay: bool,
    /// Zeryth C2: the Touch Controls page changed the layout; save it on the
    /// options' Changed/Close (a dragged slider saves once on release).
    touch_settings_dirty: bool,
""",
    "    touch_settings_dirty: bool,",
)
replace_once(
    game_init_rs,
    r"""            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),
""",
    r"""            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),
            touch_settings_dirty: false,
""",
    "            touch_settings_dirty: false,",
)

# 11g. play_keys.rs: hotbar tap selects through the number-key path.
replace_once(
    play_keys_rs,
    r"""    /// Handle a hotbar number key (`0..9`) while playing. Physical/gamepad presses queue into
""",
    r"""    /// Zeryth C2: an in-world MCPE hotbar tap selects `slot` through the same
    /// path a number-key press takes (Starling's pointer() hotbar handling).
    pub(in crate::game) fn mcpe_hotbar_tap(&mut self, slot: usize) {
        self.press_hotbar_slot(slot);
    }

    /// Handle a hotbar number key (`0..9`) while playing. Physical/gamepad presses queue into
""",
    "pub(in crate::game) fn mcpe_hotbar_tap(&mut self, slot: usize) {",
)

# 11h. pad/mod.rs: the icon-button requests (Chat/Settings/Debug/Perspective).
replace_once(
    pad_rs,
    r"""    fn pad_context(&self) -> Context {
""",
    r"""    /// Zeryth C2: consume the on-screen Chat/Settings/Debug/Perspective buttons
    /// (TouchControls' `*_requested` flags), each through the same dispatch as
    /// its keyboard shortcut: chat and perspective through `mapped_key_event`
    /// with the mapping's own key (`key.chat`, `key.togglePerspective`), debug
    /// through `debug_key`'s press/release pair on `key.debug.overlay`'s key
    /// (as Starling's mobile_frame does), settings by opening Options as the
    /// pause menu's Options button does.
    fn mcpe_dispatch_button_requests(&mut self, requests: [bool; 4]) {
        let [chat, settings, debug, perspective] = requests;
        // The physical key a mapping is bound to now (so a rebound key still
        // drives the button), else the mapping's default key.
        let key_for = |keys: &horizon_client::keybinds::KeyBinds, mapping: &str| {
            let bound = keys.get(mapping).to_owned();
            horizon_client::keybinds::key_code(&bound).or_else(|| {
                horizon_client::keybinds::key_code(
                    horizon_client::keybinds::KeyBinds::default_of(mapping),
                )
            })
        };
        if chat {
            crate::android_main::mcpe_log_button("chat");
            let key = key_for(&self.settings.keys, "key.chat");
            if let Some(key) = key {
                for pressed in [true, false] {
                    if let Err(error) = self.mapped_key_event(key, pressed, false) {
                        log::warn!("Zeryth MCPE chat key: {error}");
                    }
                }
            }
        }
        if settings {
            crate::android_main::mcpe_log_button("settings");
            self.open_options(false);
            self.capture(false);
        }
        if debug {
            crate::android_main::mcpe_log_button("debug");
            // `debug_key` takes the debug overlay's own KeyAction (debug_keys).
            let key = key_for(&self.settings.keys, "key.debug.overlay").unwrap_or(KeyCode::F3);
            let _ = self.debug_key(key, horizon_client::debug_keys::KeyAction::Press);
            let _ = self.debug_key(key, horizon_client::debug_keys::KeyAction::Release);
        }
        if perspective {
            crate::android_main::mcpe_log_button("perspective");
            let key = key_for(&self.settings.keys, "key.togglePerspective");
            if let Some(key) = key {
                for pressed in [true, false] {
                    if let Err(error) = self.mapped_key_event(key, pressed, false) {
                        log::warn!("Zeryth MCPE perspective key: {error}");
                    }
                }
            }
        }
    }

    fn pad_context(&self) -> Context {
""",
    "    fn mcpe_dispatch_button_requests(&mut self, requests: [bool; 4]) {",
)


# --- 12. C3: JNI bridge for the launcher's ZL1/ZL2 overlay input -------------
# The launcher's HorizonActivity natives feed the zeryth_* queues declared in
# android_main.rs (above); the game consumes them here. The Kotlin side
# (EngineBridge/HorizonBridge) is committed in the launcher sources.
game_cargo = GAME / "Cargo.toml"

# 12a. jni 0.21.1 for horizon-game on Android (already in the workspace lock via
# cpal/hickory), matching Starling's android_lib.rs JNI style.
replace_once(
    game_cargo,
    r"""[build-dependencies]
winresource = "0.1"
""",
    r"""# Zeryth C3: JNI bridge for the launcher's controls overlay (HorizonActivity).
[target.'cfg(target_os = "android")'.dependencies]
jni = "0.21.1"

[build-dependencies]
winresource = "0.1"
""",
    '[target.\'cfg(target_os = "android")\'.dependencies]',
)

# 12b. game.rs: the JNI flag field + init, the C1 touch gate accepts
# JNI-dispatched touches, the look block calls the shared helper, and FPS is
# published for nativeGetZerythFps.
replace_once(
    game_rs,
    r"""    touch_settings_dirty: bool,
""",
    r"""    touch_settings_dirty: bool,
    /// Zeryth C3: this synthetic WindowEvent::Touch came from the JNI bridge
    /// (launcher overlay): take the in-play TouchControls path even with the
    /// zeryth-controls.json marker present.
    zeryth_jni_touch: std::cell::Cell<bool>,
""",
    "    zeryth_jni_touch: std::cell::Cell<bool>,",
)
replace_once(
    game_init_rs,
    r"""            touch_settings_dirty: false,
""",
    r"""            touch_settings_dirty: false,
            zeryth_jni_touch: Default::default(),
""",
    "            zeryth_jni_touch: Default::default(),",
)
replace_once(
    game_window_events_rs,
    r"""            if self.mcpe_touch_active() {
                let size = self
                    .window
                    .as_ref()
                    .map(|w| w.inner_size())
                    .unwrap_or_default();
""",
    r"""            // Zeryth C3: JNI overlay touches feed the same in-play touch
            // path as real touches, even with the marker present.
            if self.zeryth_jni_touch.replace(false) || self.mcpe_touch_active() {
                let size = self
                    .window
                    .as_ref()
                    .map(|w| w.inner_size())
                    .unwrap_or_default();
""",
    "if self.zeryth_jni_touch.replace(false) || self.mcpe_touch_active() {",
)
_look_old = (
    "                if delta != [0.0, 0.0] {\n"
    "                    // Camera turn in degrees (touch sensitivity included);\n"
    "                    // 0.15 deg per mouse unit, so the frame's apply_mouse_look\n"
    "                    // turns it with exactly the mouse path's sensitivity,\n"
    "                    // invert, smooth camera, scoping and zoom, bypassing only\n"
    "                    // its captured/focused gate for mcpe_touch_active().\n"
    "                    let mut turn = horizon_client_render::touch::camera_delta(\n"
    "                        delta,\n"
    "                        width,\n"
    "                        height,\n"
    "                        &self.touch_controls.settings,\n"
    "                    );\n"
    "                    if turn != [0.0, 0.0] {\n"
    "                        // Starling's mobile touch look carries its 1.75x\n"
    "                        // thumb-turn boost and 0.15 mouse floor (`mouse_scale` in\n"
    "                        // crates/sunrise-client-render/src/android_controls.rs:125);\n"
    "                        // MouseLook applies the bare vanilla curve, so scale by\n"
    "                        // the same ratio here (touch look only) to match it.\n"
    "                        let m = f64::from(self.settings.sensitivity.clamp(0.0, 1.0));\n"
    "                        let ss = m * 0.6 + 0.2;\n"
    "                        let vanilla = ss * ss * ss * 8.0;\n"
    "                        let boost = vanilla.max(0.15) * 1.75 / vanilla;\n"
    "                        turn = [\n"
    "                            (f64::from(turn[0]) * boost) as f32,\n"
    "                            (f64::from(turn[1]) * boost) as f32,\n"
    "                        ];\n"
    "                        self.mouse.add_motion(\n"
    "                            f64::from(turn[0]) / 0.15,\n"
    "                            f64::from(turn[1]) / 0.15,\n"
    "                        );\n"
    "                    }\n"
    "                }\n"
)
_look_new = (
    "                if delta != [0.0, 0.0] {\n"
    "                    // Zeryth C1/C3: shared touch-look application (also used\n"
    "                    // by the JNI overlay look queue).\n"
    "                    self.mcpe_apply_look(delta, width, height);\n"
    "                }\n"
)
replace_once(game_window_events_rs, _look_old, _look_new, "self.mcpe_apply_look(delta, width, height);")
replace_once(
    game_window_events_rs,
    r"""            if self.fps_at.elapsed() >= Duration::from_secs(1) {
                self.fps = self.fps_frames as f32 / self.fps_at.elapsed().as_secs_f32();
                self.fps_frames = 0;
                self.fps_at = Instant::now();
            }
""",
    r"""            if self.fps_at.elapsed() >= Duration::from_secs(1) {
                self.fps = self.fps_frames as f32 / self.fps_at.elapsed().as_secs_f32();
                self.fps_frames = 0;
                self.fps_at = Instant::now();
                // Zeryth C3: nativeGetZerythFps reads the rolling FPS.
                crate::android_main::zeryth_set_fps(self.fps.round() as i32);
            }
""",
    "crate::android_main::zeryth_set_fps(self.fps.round() as i32);",
)

# 12c. pad/mod.rs: overlay marker-playing predicate, shared look helper, token
# dispatch and the JNI queue drain; poll_pads drains first and folds held tokens.
replace_once(
    pad_rs,
    r"""    fn pad_context(&self) -> Context {
""",
    r"""    /// Zeryth C3: the launcher's controls overlay marker is present while
    /// playing (no menu/pause over the world): the overlay owns the buttons and
    /// its JNI look/touches pass the touch gates like MCPE's do.
    pub(in crate::game) fn zeryth_marker_playing(&self) -> bool {
        cfg!(target_os = "android")
            && self.zeryth_overlay
            && self.title.is_none()
            && !self.pause
            && !self.pad_in_menu()
            && self.screen == Screen::Playing
            && self.player.is_some()
    }

    /// Zeryth C1/C3: apply a touch look delta (surface fractions, as
    /// `TouchControls::update` returns) through the shared mouse-look sink:
    /// `camera_delta` (touch sensitivity) times Starling's mouse curve with the
    /// 1.75x/0.15 mobile ratio (`camera_delta_with_mouse`, Starling
    /// android_controls.rs:106-136), fed to `MouseLook`'s accumulator so
    /// `apply_mouse_look` applies sensitivity, invert, smooth camera, scoping
    /// and zoom exactly as for a grabbed mouse.
    pub(in crate::game) fn mcpe_apply_look(&mut self, delta: [f32; 2], width: u32, height: u32) {
        let mut turn = horizon_client_render::touch::camera_delta(
            delta,
            width,
            height,
            &self.touch_controls.settings,
        );
        if turn == [0.0, 0.0] {
            return;
        }
        // Starling's mobile touch look carries its 1.75x thumb-turn boost and
        // 0.15 mouse floor (`mouse_scale` in crates/sunrise-client-render/src/
        // android_controls.rs:125); MouseLook applies the bare vanilla curve,
        // so scale by the same ratio here (touch look only) to match it.
        let m = f64::from(self.settings.sensitivity.clamp(0.0, 1.0));
        let ss = m * 0.6 + 0.2;
        let vanilla = ss * ss * ss * 8.0;
        let boost = vanilla.max(0.15) * 1.75 / vanilla;
        turn = [
            (f64::from(turn[0]) * boost) as f32,
            (f64::from(turn[1]) * boost) as f32,
        ];
        self.mouse
            .add_motion(f64::from(turn[0]) / 0.15, f64::from(turn[1]) / 0.15);
    }

    /// Zeryth C3: dispatch one overlay token as the physical input it names:
    /// `action:<mapping>` through the mapping's default binding
    /// (`mapped_key`/`mouse_mapping`), `key.mouse.*` as that mouse button,
    /// `mouse.scroll.*` as a synthetic wheel event (menus/hotbar take it like a
    /// mouse's), `key.keyboard.*` through `debug_key` then `mapped_key_event`
    /// as a physical key (so F3/F5/F1 quick keys and rebinds work).
    fn zeryth_dispatch_token(
        &mut self,
        event_loop: &dyn EventLoopCtl,
        id: winit::window::WindowId,
        token: &str,
        down: bool,
    ) {
        crate::android_main::zeryth_log_token(token);
        self.last_input = Instant::now();
        if let Some(mapping) = token.strip_prefix("action:") {
            let default = horizon_client::keybinds::KeyBinds::default_of(mapping);
            if let Some(key) = horizon_client::keybinds::key_code(default) {
                if let Err(error) = self.mapped_key(key, down, false, key, Source::Keyboard) {
                    log::warn!("Zeryth token {token}: {error}");
                }
            } else if let Some(button) = horizon_client::keybinds::mouse_button(default) {
                self.zeryth_dispatch_mouse(event_loop, id, button, down);
            }
            return;
        }
        if let Some(button) = horizon_client::keybinds::mouse_button(token) {
            self.zeryth_dispatch_mouse(event_loop, id, button, down);
            return;
        }
        if let Some(rest) = token.strip_prefix("mouse.scroll.delta:") {
            if down
                && let Some((x, y)) = rest.split_once(':')
                && let (Ok(x), Ok(y)) = (x.parse::<f32>(), y.parse::<f32>())
                && x.is_finite()
                && y.is_finite()
            {
                self.handle_window_event(
                    event_loop,
                    id,
                    winit::event::WindowEvent::MouseWheel {
                        device_id: winit::event::DeviceId::dummy(),
                        delta: winit::event::MouseScrollDelta::LineDelta(x, y),
                        phase: winit::event::TouchPhase::Moved,
                    },
                    super::input_trace::InputOrigin::User,
                );
            }
            return;
        }
        if token == "mouse.scroll.up" || token == "mouse.scroll.down" {
            if down {
                let delta = if token.ends_with(".up") { 1.0 } else { -1.0 };
                self.handle_window_event(
                    event_loop,
                    id,
                    winit::event::WindowEvent::MouseWheel {
                        device_id: winit::event::DeviceId::dummy(),
                        delta: winit::event::MouseScrollDelta::LineDelta(0.0, delta),
                        phase: winit::event::TouchPhase::Moved,
                    },
                    super::input_trace::InputOrigin::User,
                );
            }
            return;
        }
        if token == "mouse.look" || token == "mouse.virtual.toggle" {
            return;
        }
        if let Some(key) = horizon_client::keybinds::key_code(token) {
            let action = if down {
                horizon_client::debug_keys::KeyAction::Press
            } else {
                horizon_client::debug_keys::KeyAction::Release
            };
            if self.debug_key(key, action) {
                return;
            }
            if let Err(error) = self.mapped_key_event(key, down, false) {
                log::warn!("Zeryth token {token}: {error}");
            }
        }
    }

    /// Zeryth: one overlay mouse-button token as the real mouse input.
    /// Gameplay keeps `mouse_mapping` (the ZL2 overlay is not a grabbed
    /// pointer, so the window's capture-first press gate does not apply);
    /// screens/inventories dispatch a synthetic `MouseInput` through the
    /// normal window path so widgets, slots and drags behave as Starling's
    /// `android_custom_mouse`/`android_menu_mouse` do.
    fn zeryth_dispatch_mouse(
        &mut self,
        event_loop: &dyn EventLoopCtl,
        id: winit::window::WindowId,
        button: winit::event::MouseButton,
        down: bool,
    ) {
        let gameplay = self.screen == Screen::Playing
            && self.title.is_none()
            && !self.pause
            && !self.pad_in_menu();
        if gameplay {
            if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {
                log::warn!("Zeryth mouse token: {error}");
            }
            return;
        }
        self.handle_window_event(
            event_loop,
            id,
            winit::event::WindowEvent::MouseInput {
                device_id: winit::event::DeviceId::dummy(),
                state: if down {
                    winit::event::ElementState::Pressed
                } else {
                    winit::event::ElementState::Released
                },
                button,
            },
            super::input_trace::InputOrigin::User,
        );
    }

    /// Zeryth C3: drain the JNI bridge queues (HorizonActivity's natives feed
    /// them from the launcher overlay): touch-settings reload, editor request,
    /// held/one-shot custom tokens, synthetic touches and look drags. Runs once
    /// per loop iteration at the top of `poll_pads`; the queues live in
    /// horizon-client::android_main and never hold a lock across JNI or game
    /// logic.
    fn zeryth_drain(&mut self, event_loop: &dyn EventLoopCtl) {
        if crate::android_main::zeryth_take_touch_reload() {
            let fresh =
                horizon_client_render::touch::Settings::load(&Self::touch_settings_path());
            self.touch_settings = fresh.clone();
            self.touch_controls.settings = fresh;
            self.touch_controls.clear();
            crate::android_main::zeryth_clear_held();
            crate::android_main::bootlog("zeryth touch reload applied");
        }
        if crate::android_main::zeryth_take_editor() {
            // The Horizon touch stack has no layout editor yet (C5): record the
            // request so device logs show the bridge reached the engine.
            crate::android_main::bootlog("zeryth jni hub editor requested");
        }
        let window_id = self
            .window
            .as_ref()
            .map(|w| w.id())
            .unwrap_or_else(winit::window::WindowId::dummy);
        for (token, down) in crate::android_main::zeryth_take_custom_input_states() {
            self.zeryth_dispatch_token(event_loop, window_id, &token, down);
        }
        for token in crate::android_main::zeryth_take_custom_inputs() {
            self.zeryth_dispatch_token(event_loop, window_id, &token, true);
            if token != "mouse.scroll.up"
                && token != "mouse.scroll.down"
                && token != "mouse.virtual.toggle"
                && !token.starts_with("mouse.scroll.delta:")
            {
                self.zeryth_dispatch_token(event_loop, window_id, &token, false);
            }
        }
        let size = self
            .window
            .as_ref()
            .map(|w| w.inner_size())
            .unwrap_or_default();
        let (width, height) = (size.width.max(1), size.height.max(1));
        for (action, pointer, x, y) in crate::android_main::zeryth_take_touch_events() {
            let position = winit::dpi::PhysicalPosition::new(
                f64::from(x) * f64::from(width),
                f64::from(y) * f64::from(height),
            );
            if action == 3 {
                // Not a touch: menu hover cursor, as a desktop mouse's move.
                self.handle_window_event(
                    event_loop,
                    window_id,
                    winit::event::WindowEvent::CursorMoved {
                        device_id: winit::event::DeviceId::dummy(),
                        position,
                    },
                    super::input_trace::InputOrigin::User,
                );
                continue;
            }
            let phase = match action {
                0 => winit::event::TouchPhase::Started,
                1 => winit::event::TouchPhase::Moved,
                2 => winit::event::TouchPhase::Ended,
                _ => continue,
            };
            let touch = winit::event::WindowEvent::Touch(winit::event::Touch {
                device_id: winit::event::DeviceId::dummy(),
                phase,
                location: position,
                force: None,
                id: pointer.max(0) as u64,
            });
            let gameplay = self.screen == Screen::Playing
                && self.title.is_none()
                && !self.pause
                && !self.pad_in_menu();
            if gameplay {
                // In play the overlay's touches are the engine's control touches
                // (look/hotbar/tap): the same C1 touch path, even with the
                // zeryth-controls.json marker present (C4 adds button suppression).
                self.zeryth_jni_touch.set(true);
                self.handle_window_event(
                    event_loop,
                    window_id,
                    touch,
                    super::input_trace::InputOrigin::User,
                );
                self.zeryth_jni_touch.set(false);
            } else {
                // Menus/title/pause: replay as the H7 cursor + left-click events.
                for event in crate::android_main::touch_events(&touch) {
                    self.handle_window_event(
                        event_loop,
                        window_id,
                        event,
                        super::input_trace::InputOrigin::User,
                    );
                }
            }
        }
        let look = crate::android_main::zeryth_take_touch_look();
        if !look.is_empty() {
            if self.mcpe_touch_active() || self.zeryth_marker_playing() {
                for delta in look {
                    self.mcpe_apply_look(delta, width, height);
                }
            } else {
                // Zeryth H11: first dropped drag (gate state in the bootlog).
                crate::android_main::zeryth_log_look_dropped(
                    self.zeryth_overlay,
                    self.zeryth_marker_playing(),
                );
            }
        }
    }

    fn pad_context(&self) -> Context {
""",
    "pub(in crate::game) fn zeryth_marker_playing(&self) -> bool {",
)
replace_once(
    pad_rs,
    r"""    pub(super) fn poll_pads(&mut self, event_loop: &dyn EventLoopCtl) {
""",
    r"""    pub(super) fn poll_pads(&mut self, event_loop: &dyn EventLoopCtl) {
        // Zeryth C3: consume the launcher overlay's JNI queues first (touch
        // reload, tokens, synthetic touches, look drags) so this iteration's
        // pad poll sees their state.
        self.zeryth_drain(event_loop);
""",
    "Zeryth C3: consume the launcher overlay's JNI queues first",
)
replace_once(
    pad_rs,
    r"""        ) = if self.mcpe_touch_active() {
            let touch = self.touch_controls.poll_state();
            crate::android_main::mcpe_log_pad(&touch, self.touch_controls.aim);
""",
    r"""        ) = if self.mcpe_touch_active() || self.zeryth_marker_playing() {
            let mut touch = self.touch_controls.poll_state();
            // Zeryth C3: held overlay tokens fold into the controller state
            // exactly as Starling's TouchControls::state() does
            // (android_controls.rs:1263-1286) while the overlay is active in
            // gameplay (not in an inventory/menu).
            if self.zeryth_marker_playing() {
                for token in crate::android_main::zeryth_held_tokens() {
                    match token.as_str() {
                        "key.keyboard.space" | "action:key.jump" => {
                            touch.set(Button::South, true);
                        }
                        "key.keyboard.w" | "action:key.forward" => {
                            touch.left[1] = touch.left[1].max(1.0);
                        }
                        "key.keyboard.s" | "action:key.back" => {
                            touch.left[1] = touch.left[1].min(-1.0);
                        }
                        "key.keyboard.a" | "action:key.left" => {
                            touch.left[0] = touch.left[0].min(-1.0);
                        }
                        "key.keyboard.d" | "action:key.right" => {
                            touch.left[0] = touch.left[0].max(1.0);
                        }
                        _ => {}
                    }
                }
            }
            crate::android_main::mcpe_log_pad(&touch, self.touch_controls.aim);
""",
    "Zeryth C3: held overlay tokens fold into the controller state",
)

# 12d. pointer_capture.rs: the mouse-look gate also lets the overlay marker's
# JNI look through (as mcpe_touch_active does for MCPE touch).
replace_once(
    CLIENT / "src" / "game" / "interface" / "pointer_capture.rs",
    r"""        let touch_look = self.mcpe_touch_active();
""",
    r"""        // Zeryth C3: the overlay's JNI look passes the same gate while its
        // marker is active in gameplay.
        let touch_look = self.mcpe_touch_active() || self.zeryth_marker_playing();
""",
    "let touch_look = self.mcpe_touch_active() || self.zeryth_marker_playing();",
)

# 12e. window_handler.rs idle(): publish the overlay's playing flag each loop.
replace_once(
    wh_rs,
    r"""        // Zeryth C1: refresh the control-style marker stat (<= once a second).
        self.zeryth_overlay_refresh();
        self.input_frame();
""",
    r"""        // Zeryth C1: refresh the control-style marker stat (<= once a second).
        self.zeryth_overlay_refresh();
        // Zeryth C3: gameplay flag for the launcher's controls overlay
        // (Starling's mobile_frame predicate: title closed, Playing, not paused,
        // not in a pad menu).
        crate::android_main::zeryth_set_playing(
            self.title.is_none()
                && !self.pause
                && !self.pad_in_menu()
                && self.screen == Screen::Playing,
        );
        self.input_frame();
""",
    "self.title.is_none()\n                && !self.pause",
)


# --- 13. C4: Zeryth controls suppression gate (overlay owns touch) ----------
# Mirrors Starling's android_controls zeryth_controls() patch
# (patch_starling_display_name.py: layout.rs flag + draw/control_at/
# control_at_point/custom_at gates + crosshair): with zeryth-controls.json
# present the launcher's Compose overlay draws the ZL2/ZL1 controls over the
# game; the engine keeps look, hotbar and menus but draws and hit-tests no
# touch controls of its own. Horizon's HUD always draws the crosshair (hud.rs
# has no touch_hides_crosshair equivalent) and the vendored touch draw has no
# hub button (ZERYTH_BALL stays stored-only from C3).
touch_rs = CRATES / "horizon-client-render" / "src" / "touch.rs"
replace_once(
    touch_rs,
    "use std::time::{Duration, Instant};\n",
    "use std::time::{Duration, Instant};\n\n"
    "/// Zeryth C4: the hosting launcher's Compose controls are drawn over the\n"
    "/// game (ZL2/ZL1); the engine keeps look, hotbar and menus but draws and\n"
    "/// hit-tests no touch controls of its own (mirrors Starling's\n"
    "/// android_controls::zeryth_controls).\n"
    "pub static ZERYTH_CONTROLS: std::sync::atomic::AtomicBool =\n"
    "    std::sync::atomic::AtomicBool::new(false);\n\n"
    "pub fn set_zeryth_controls(on: bool) {\n"
    "    ZERYTH_CONTROLS.store(on, std::sync::atomic::Ordering::SeqCst);\n"
    "}\n\n"
    "pub fn zeryth_controls() -> bool {\n"
    "    ZERYTH_CONTROLS.load(std::sync::atomic::Ordering::SeqCst)\n"
    "}\n",
    "pub static ZERYTH_CONTROLS:",
)

# 13a. touch.rs control_at(): no built-in button under a finger while the
# launcher's overlay owns the buttons. update() keeps running: land() sees
# control_at() == None and makes every finger a Look gesture (camera delta,
# short tap, hold) exactly as Starling's pointer() does with control_at gated;
# held fingers stay tracked so look never sticks.
replace_once(
    touch_rs,
    "    pub fn control_at(&self, point: [f32; 2]) -> Option<Control> {\n"
    "        Control::ALL.into_iter().rev().find(|&c| {\n",
    "    pub fn control_at(&self, point: [f32; 2]) -> Option<Control> {\n"
    "        // Zeryth C4: the launcher's overlay controls own the buttons.\n"
    "        if zeryth_controls() {\n"
    "            return None;\n"
    "        }\n"
    "        Control::ALL.into_iter().rev().find(|&c| {\n",
    "Zeryth C4: the launcher's overlay controls own the buttons.",
)

# 13b. custom.rs custom_at()/control_at_point(): the launcher's layer owns
# custom buttons too; neither a hit-test nor a press can come from the engine.
custom_rs = CRATES / "horizon-client-render" / "src" / "touch" / "custom.rs"
replace_once(
    custom_rs,
    "    pub fn custom_at(&self, point: [f32; 2]) -> Option<usize> {\n"
    "        (0..self.settings.custom_buttons.len())\n",
    "    pub fn custom_at(&self, point: [f32; 2]) -> Option<usize> {\n"
    "        // Zeryth C4: the launcher's overlay controls own the buttons.\n"
    "        if super::zeryth_controls() {\n"
    "            return None;\n"
    "        }\n"
    "        (0..self.settings.custom_buttons.len())\n",
    "Zeryth C4: the launcher's overlay controls own the buttons.\n        if super::zeryth_controls() {",
)
replace_once(
    custom_rs,
    "    pub fn control_at_point(&self, point: [f32; 2]) -> bool {\n"
    "        self.custom_at(point).is_some() || self.control_at(point).is_some()\n",
    "    pub fn control_at_point(&self, point: [f32; 2]) -> bool {\n"
    "        // Zeryth C4: the launcher's overlay controls own the buttons.\n"
    "        if super::zeryth_controls() {\n"
    "            return false;\n"
    "        }\n"
    "        self.custom_at(point).is_some() || self.control_at(point).is_some()\n",
    "            return false;\n        }\n        self.custom_at(point).is_some()",
)

# 13c. draw.rs draw(): the launcher's overlay draws ZL2/ZL1 over the game;
# the engine draws no touch controls (buttons, joystick, custom, tap marker).
draw_rs = CRATES / "horizon-client-render" / "src" / "touch" / "draw.rs"
replace_once(
    draw_rs,
    "    pub fn draw(&self, b: &mut HudBatch, a: &HudAtlas) {\n"
    "        let state = self.state();\n",
    "    pub fn draw(&self, b: &mut HudBatch, a: &HudAtlas) {\n"
    "        // Zeryth C4: the launcher's overlay draws the controls over the game.\n"
    "        if super::zeryth_controls() {\n"
    "            return;\n"
    "        }\n"
    "        let state = self.state();\n",
    "the launcher's overlay draws the controls over the game.",
)

# 13d. game.rs init: seed the gate static with the initial marker state (the
# suppression static mirrors Game.zeryth_overlay from the first frame). Log
# only when the overlay is active at launch.
replace_once(
    game_init_rs,
    "            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),\n",
    "            // Zeryth C4: the render suppression gate mirrors the marker\n"
    "            // from the first frame; refresh keeps it in sync after that.\n"
    "            zeryth_overlay: {\n"
    "                let present =\n"
    "                    crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "                horizon_client_render::touch::set_zeryth_controls(present);\n"
    "                if present {\n"
    "                    crate::android_main::bootlog(\"zeryth suppression on\");\n"
    "                }\n"
    "                present\n"
    "            },\n",
    "set_zeryth_controls(present);",
)

# 13e. pad/mod.rs zeryth_overlay_refresh: edge-triggered bootlog of the
# suppression transitions and mirror the marker into the render gate.
replace_once(
    pad_rs,
    "        self.zeryth_overlay_checked = Instant::now();\n"
    "        self.zeryth_overlay = crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "    }\n",
    "        self.zeryth_overlay_checked = Instant::now();\n"
    "        let present = crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "        if present != self.zeryth_overlay {\n"
    "            // Zeryth C4: edge-triggered bootlog (marker added/removed).\n"
    "            crate::android_main::bootlog(if present {\n"
    "                \"zeryth suppression on\"\n"
    "            } else {\n"
    "                \"zeryth suppression off\"\n"
    "            });\n"
    "        }\n"
    "        self.zeryth_overlay = present;\n"
    "        // Zeryth C4: single source of truth - the render touch gate mirrors\n"
    "        // the marker field (overlay present = launcher controls own touch).\n"
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "    }\n",
    "\"zeryth suppression off\"",
)


# --- 14. C5: MCPE in-engine touch layout editor port --------------------------
# Generated file: crates/horizon-client-render/src/touch/editor.rs (adapted
# from Starling v0.9.3 android_controls/editor.rs to Horizon's vendored
# Settings/Placement/CustomButton and HudBatch drawing).
EDITOR_RS = r'''// Adapted from Starling (https://github.com/starling-client/starling, v0.9.3,
// `crates/sunrise-client-render/src/android_controls/editor.rs`), written by
// Vasysik and the Starling contributors. Copyright (c) 2026 Ludovic Marie and
// the Horizon contributors, under the same MIT license as Horizon.
//
//! Zeryth C5: the in-engine MCPE touch layout editor, ported from Starling's
//! editor state machine and adapted to Horizon's vendored `touch/` types
//! (`Settings`/`Placement`/`CustomButton`) and `HudBatch` drawing. Starling
//! keeps the editor UI in `android_control_ui.rs`; here the editor state, touch
//! handling and drawing live with the vendored touch controls:
//! `TouchControls::update` routes every finger to `edit_touch` while the editor
//! is open, `TouchControls::draw` calls `draw_editor` instead of the normal
//! controls, and the game opens it from the pause menu or the hub's editor
//! request. Capabilities mapped from Starling: drag-to-move controls and custom
//! buttons, corner resize handle plus size/opacity sliders with apply-to-all,
//! palette of built-in controls with hidden/ghost toggling, add custom button,
//! key picker (game actions and keyboard keys, taps or captured keys),
//! undo/redo (40 deep), reset current mode, save to `horizon-touch.json`,
//! save-as/load presets as `<slug>.json` beside it, Back confirmation and
//! bootlog milestones.
use super::layout::contains;
use super::{Control, Settings, TouchControls};
use crate::hud::{HudAtlas, HudBatch, rgba};
use std::path::{Path, PathBuf};

/// Mirrors `Settings::sanitize`'s cap on custom buttons.
pub const MOST_CUSTOM_BUTTONS: usize = 32;
/// Undo history depth (Starling: 40 snapshots).
const UNDO_DEPTH: usize = 40;
/// Longest preset name accepted from the name field (Starling: 28).
const NAME_MAX: usize = 28;
/// How many presets the save dialog lists.
const PRESETS_SHOWN: usize = 5;

// Toolbar (taskbar row 1 and row 2).
const BTN_DONE: [f32; 4] = [0.02, 0.04, 0.10, 0.075];
const BTN_CANCEL: [f32; 4] = [0.13, 0.04, 0.10, 0.075];
const BTN_SAVE: [f32; 4] = [0.24, 0.04, 0.10, 0.075];
const BTN_RESET: [f32; 4] = [0.35, 0.04, 0.10, 0.075];
const BTN_UNDO: [f32; 4] = [0.46, 0.04, 0.085, 0.075];
const BTN_REDO: [f32; 4] = [0.555, 0.04, 0.085, 0.075];
const BTN_PALETTE: [f32; 4] = [0.02, 0.13, 0.20, 0.075];
const BTN_GHOSTS: [f32; 4] = [0.23, 0.13, 0.19, 0.075];
const TOOLBAR_BOTTOM: f32 = 0.205;

// Selected control / custom button properties.
const BTN_APPLY_ALL: [f32; 4] = [0.32, 0.61, 0.36, 0.06];
const SLIDER: [f32; 4] = [0.335, 0.72, 0.33, 0.025];
const BTN_SIZE: [f32; 4] = [0.32, 0.79, 0.17, 0.07];
const BTN_OPACITY: [f32; 4] = [0.51, 0.79, 0.17, 0.07];
const BTN_REMOVE: [f32; 4] = [0.32, 0.88, 0.36, 0.07];
const BTN_ACTION: [f32; 4] = [0.32, 0.54, 0.36, 0.07];

// Palette of built-in controls ("Add buttons...").
const PALETTE_PANEL: [f32; 4] = [0.2, 0.22, 0.6, 0.62];
const BTN_CREATE: [f32; 4] = [0.22, 0.86, 0.56, 0.07];

// Key picker for a custom button.
const PICKER_PANEL: [f32; 4] = [0.12, 0.14, 0.76, 0.81];
const BTN_TAB_ACTION: [f32; 4] = [0.15, 0.16, 0.33, 0.06];
const BTN_TAB_KEYS: [f32; 4] = [0.52, 0.16, 0.33, 0.06];
const BTN_PREV: [f32; 4] = [0.2, 0.86, 0.18, 0.07];
const BTN_PICKER_BACK: [f32; 4] = [0.41, 0.86, 0.18, 0.07];
const BTN_NEXT: [f32; 4] = [0.62, 0.86, 0.18, 0.07];

// Save dialog (name entry, save-as, presets to load).
const SAVE_PANEL: [f32; 4] = [0.15, 0.16, 0.7, 0.68];
const BTN_NAME_FIELD: [f32; 4] = [0.2, 0.28, 0.6, 0.07];
const BTN_SAVE_AS: [f32; 4] = [0.2, 0.38, 0.28, 0.07];
const BTN_SAVE_DONE: [f32; 4] = [0.52, 0.38, 0.28, 0.07];
const BTN_DIALOG_BACK: [f32; 4] = [0.3, 0.80, 0.4, 0.06];

// Back confirmation ([Save] / [Back] = discard & exit).
const CONFIRM_PANEL: [f32; 4] = [0.25, 0.30, 0.5, 0.32];
const BTN_CONFIRM_SAVE: [f32; 4] = [0.28, 0.50, 0.2, 0.07];
const BTN_CONFIRM_DISCARD: [f32; 4] = [0.52, 0.50, 0.2, 0.07];

/// What a finger is dragging in the editor.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum EditorDragKind {
    /// Move a control or custom button; the grab offset from its centre.
    Move { offset: [f32; 2] },
    /// Resize the selected control from its corner handle.
    Resize { center: [f32; 2] },
    /// Drag the size (`option == 0`) or opacity (`option == 1`) slider.
    Slider { option: usize },
}

/// One open editing session over `TouchControls::settings` (Starling's
/// `Editor` field for field, minus the fields for Horizon's absent GoyControl
/// style, event slots, per-button stroke/shape/colour inspector and label
/// editing: Horizon's `Placement`/`CustomButton` carry none of those).
pub struct Editor {
    /// The selected built-in control, if any.
    pub selected: Option<Control>,
    /// The selected custom button, if any.
    pub selected_custom: Option<usize>,
    /// Which slider the property panel shows: 0 = Size, 1 = Opacity.
    pub option: Option<usize>,
    /// Apply the slider to every control in the current mode's layout row.
    pub apply_all: bool,
    /// The layout as it was when the editor opened (Cancel/Back restores it).
    pub original: Settings,
    /// The active finger drag.
    drag: Option<(u64, EditorDragKind)>,
    /// Last save error, shown in the status line.
    pub error: Option<String>,
    /// The built-in controls' visibility palette is open.
    pub palette: bool,
    /// The key picker for the selected custom button is open.
    pub key_picker: bool,
    /// Key picker page (8 entries each).
    pub key_page: usize,
    /// Key picker page: game actions (`false`) or keyboard keys (`true`).
    pub raw_keys: bool,
    /// Show hidden built-in controls as translucent ghosts.
    pub show_hidden: bool,
    /// Undo snapshots, up to [`UNDO_DEPTH`].
    pub undo_stack: Vec<Settings>,
    /// Redo snapshots.
    pub redo_stack: Vec<Settings>,
    /// Status banner message.
    pub status_msg: Option<String>,
    /// The Save dialog is open (name entry, save-as, presets to load).
    pub save_dialog_open: bool,
    /// The preset name field's text.
    pub save_name_input: String,
    /// The preset name field is focused (the platform IME is asked for text).
    pub editing_save_name: bool,
    /// The Back confirmation dialog (`[Save]` / `[Back]`) is open.
    pub back_confirm_open: bool,
    /// Presets found beside `horizon-touch.json` (`(slug, display)`).
    pub presets: Vec<(String, String)>,
    /// The current preset's slug (`horizon-touch` for the live layout file).
    pub preset_current: String,
}

impl Editor {
    pub(super) fn cancel_gesture(&mut self) {
        self.drag = None;
    }
}

impl TouchControls {
    /// Zeryth C5: open the in-engine MCPE layout editor (Starling's
    /// `TouchControls::open_editor`). Refused while the launcher's ZL2/ZL1
    /// overlay owns the controls. Returns whether the editor opened.
    pub fn open_editor(&mut self) -> bool {
        if super::zeryth_controls() || self.editor.is_some() {
            return false;
        }
        self.clear();
        let current = self
            .settings_path
            .as_ref()
            .and_then(|p| p.file_stem())
            .and_then(|s| s.to_str())
            .unwrap_or("horizon-touch")
            .to_owned();
        let is_default = current == "horizon-touch";
        self.editor = Some(Editor {
            selected: Some(Control::Move),
            selected_custom: None,
            option: None,
            apply_all: false,
            original: self.settings.clone(),
            drag: None,
            error: None,
            palette: false,
            key_picker: false,
            key_page: 0,
            raw_keys: false,
            show_hidden: true,
            undo_stack: Vec::new(),
            redo_stack: Vec::new(),
            status_msg: None,
            save_dialog_open: false,
            save_name_input: if is_default {
                String::new()
            } else {
                current.clone()
            },
            editing_save_name: false,
            back_confirm_open: false,
            presets: Vec::new(),
            preset_current: current,
        });
        true
    }

    /// Zeryth C5: whether the layout editor is open.
    pub fn editor_active(&self) -> bool {
        self.editor.is_some()
    }

    /// Zeryth C5: close the editor and keep the edits (or drop them when
    /// `discard`), used when the launcher's overlay takes over mid-edit.
    pub fn cancel_editor_discard(&mut self) {
        if let Some(e) = self.editor.take() {
            self.settings = e.original;
            self.editor_notices
                .push("mcpe editor closed (discarded)".into());
            self.clear();
        }
    }

    /// Starling's `cancel_editor`: drop the editor and restore the layout it
    /// opened on (the editor's own changes are discarded).
    pub fn cancel_editor(&mut self) {
        if let Some(e) = self.editor.take() {
            self.settings = e.original;
        }
        self.clear();
    }

    /// Zeryth C5: whether the layout differs from the one the editor opened on.
    pub fn has_unsaved_changes(&self) -> bool {
        self.editor
            .as_ref()
            .is_some_and(|e| self.settings != e.original)
    }

    /// Zeryth C5: bootlog notices from the editor since the last drain.
    pub fn take_editor_notices(&mut self) -> Vec<String> {
        std::mem::take(&mut self.editor_notices)
    }

    /// Zeryth C5: whether the editor asks the platform input method for text
    /// (the preset name field, or the keyboard-key page of the key picker).
    pub fn editor_wants_keyboard(&self) -> bool {
        self.editor.as_ref().is_some_and(|e| {
            (e.save_dialog_open && e.editing_save_name) || (e.key_picker && e.raw_keys)
        })
    }

    /// Zeryth C5: committed text (platform IME or key event text) while the
    /// editor is open: the preset name field, or a keyboard key captured on
    /// the key picker's keyboard page. Returns whether the editor took it.
    pub fn editor_type_text(&mut self, text: &str) -> bool {
        let Some(mut e) = self.editor.take() else {
            return false;
        };
        let mut handled = false;
        if e.save_dialog_open && e.editing_save_name {
            for ch in text.chars() {
                if !ch.is_control() && e.save_name_input.chars().count() < NAME_MAX {
                    e.save_name_input.push(ch);
                    handled = true;
                }
            }
        } else if e.key_picker && e.raw_keys
            && let Some(ch) = text.chars().find(|c| !c.is_control())
            && let Some(token) = Self::char_to_key_token(ch)
        {
            handled = self.editor_capture_in(&mut e, token);
        }
        self.editor = Some(e);
        handled
    }

    /// Zeryth C5: Backspace in the preset name field.
    pub fn editor_backspace(&mut self) {
        if let Some(e) = self.editor.as_mut()
            && e.save_dialog_open
            && e.editing_save_name
        {
            e.save_name_input.pop();
        }
    }

    /// Zeryth C5: a hardware key pressed while the key picker is open assigns
    /// it to the selected custom button (Starling's `capture_custom_key_code`).
    pub fn capture_custom_key_code(&mut self, code: winit::keyboard::KeyCode) -> bool {
        let Some(name) = crate::keybinds::key_name(code) else {
            return false;
        };
        self.capture_custom_key(name)
    }

    /// Zeryth C5: a token name captured while the key picker is open.
    pub fn capture_custom_key(&mut self, name: &str) -> bool {
        if crate::keybinds::key_code(name).is_none() {
            return false;
        }
        let Some(mut e) = self.editor.take() else {
            return false;
        };
        let handled = if e.key_picker {
            self.editor_capture_in(&mut e, name)
        } else {
            false
        };
        self.editor = Some(e);
        handled
    }

    /// A typed character to its `key.keyboard.*` token (Starling's
    /// `char_to_key_token`, Horizon's token vocabulary).
    pub fn char_to_key_token(ch: char) -> Option<&'static str> {
        match ch.to_ascii_lowercase() {
            'a' => Some("key.keyboard.a"),
            'b' => Some("key.keyboard.b"),
            'c' => Some("key.keyboard.c"),
            'd' => Some("key.keyboard.d"),
            'e' => Some("key.keyboard.e"),
            'f' => Some("key.keyboard.f"),
            'g' => Some("key.keyboard.g"),
            'h' => Some("key.keyboard.h"),
            'i' => Some("key.keyboard.i"),
            'j' => Some("key.keyboard.j"),
            'k' => Some("key.keyboard.k"),
            'l' => Some("key.keyboard.l"),
            'm' => Some("key.keyboard.m"),
            'n' => Some("key.keyboard.n"),
            'o' => Some("key.keyboard.o"),
            'p' => Some("key.keyboard.p"),
            'q' => Some("key.keyboard.q"),
            'r' => Some("key.keyboard.r"),
            's' => Some("key.keyboard.s"),
            't' => Some("key.keyboard.t"),
            'u' => Some("key.keyboard.u"),
            'v' => Some("key.keyboard.v"),
            'w' => Some("key.keyboard.w"),
            'x' => Some("key.keyboard.x"),
            'y' => Some("key.keyboard.y"),
            'z' => Some("key.keyboard.z"),
            '0' | ')' => Some("key.keyboard.0"),
            '1' | '!' => Some("key.keyboard.1"),
            '2' | '@' => Some("key.keyboard.2"),
            '3' | '#' => Some("key.keyboard.3"),
            '4' | '$' => Some("key.keyboard.4"),
            '5' | '%' => Some("key.keyboard.5"),
            '6' | '^' => Some("key.keyboard.6"),
            '7' | '&' => Some("key.keyboard.7"),
            '8' | '*' => Some("key.keyboard.8"),
            '9' | '(' => Some("key.keyboard.9"),
            ' ' => Some("key.keyboard.space"),
            '/' | '?' => Some("key.keyboard.slash"),
            '.' | '>' => Some("key.keyboard.period"),
            ',' | '<' => Some("key.keyboard.comma"),
            ';' | ':' => Some("key.keyboard.semicolon"),
            '\'' | '"' => Some("key.keyboard.apostrophe"),
            '[' | '{' => Some("key.keyboard.left.bracket"),
            ']' | '}' => Some("key.keyboard.right.bracket"),
            '-' | '_' => Some("key.keyboard.minus"),
            '=' | '+' => Some("key.keyboard.equal"),
            '\\' | '|' => Some("key.keyboard.backslash"),
            '`' | '~' => Some("key.keyboard.grave.accent"),
            _ => None,
        }
    }

    /// Handle Android Back / Escape inside the layout editor (Starling's
    /// `request_editor_back`): close the topmost sub-dialog first; at the root
    /// canvas with unsaved changes open the `[Save]` `[Back]` confirmation;
    /// otherwise close the editor and return `true`.
    pub fn request_editor_back(&mut self) -> bool {
        let Some(mut e) = self.editor.take() else {
            return true;
        };
        let mut closed = false;
        if e.key_picker {
            e.key_picker = false;
        } else if e.save_dialog_open {
            e.save_dialog_open = false;
            e.editing_save_name = false;
        } else if e.back_confirm_open {
            e.back_confirm_open = false;
        } else if e.palette {
            e.palette = false;
        } else if self.settings != e.original {
            e.back_confirm_open = true;
        } else {
            self.editor_notices
                .push("mcpe editor closed (discarded)".into());
            self.clear();
            closed = true;
        }
        if !closed {
            self.editor = Some(e);
        }
        closed
    }

    /// The editor owns every finger: editing cannot move, mine or open menus.
    /// Returns true when Done/Cancel/Save closed the editor.
    pub fn edit_touch(&mut self, id: u64, p: [f32; 2], started: bool, ended: bool) -> bool {
        let Some(mut e) = self.editor.take() else {
            return false;
        };
        let closed = self.editor_step(&mut e, id, p, started, ended);
        if !closed {
            self.editor = Some(e);
        }
        closed
    }

    fn editor_step(
        &mut self,
        e: &mut Editor,
        id: u64,
        p: [f32; 2],
        started: bool,
        ended: bool,
    ) -> bool {
        self.editor_clamp_selection(e);
        self.clicked |= started;
        if e.save_dialog_open {
            return self.editor_save_dialog(e, p, started);
        }
        if e.back_confirm_open {
            if started {
                if contains(BTN_CONFIRM_SAVE, p) {
                    return match self.editor_save_current(e) {
                        Ok(()) => {
                            self.editor_notices
                                .push("mcpe editor closed (saved)".into());
                            self.clear();
                            true
                        }
                        Err(()) => {
                            e.back_confirm_open = false;
                            false
                        }
                    };
                }
                if contains(BTN_CONFIRM_DISCARD, p) {
                    // Back: discard the edits and leave.
                    self.settings = e.original.clone();
                    e.back_confirm_open = false;
                    self.editor_notices
                        .push("mcpe editor closed (discarded)".into());
                    self.clear();
                    return true;
                }
            }
            self.editor_drag(e, id, p, ended);
            return false;
        }
        if e.key_picker {
            if started {
                self.editor_key_picker_tap(e, p);
            }
            self.editor_drag(e, id, p, ended);
            return false;
        }
        if started && p[1] < TOOLBAR_BOTTOM {
            if contains(BTN_DONE, p) {
                if self.editor_save_current(e).is_ok() {
                    self.editor_notices
                        .push("mcpe editor closed (saved)".into());
                    self.clear();
                    return true;
                }
                return false;
            }
            if contains(BTN_CANCEL, p) {
                self.settings = e.original.clone();
                self.editor_notices
                    .push("mcpe editor closed (discarded)".into());
                self.clear();
                return true;
            }
            if contains(BTN_SAVE, p) {
                e.save_dialog_open = true;
                e.editing_save_name = false;
                e.presets = self.editor_scan_presets();
                return false;
            }
            if contains(BTN_RESET, p) {
                self.editor_checkpoint(e);
                let def = Settings::default();
                let mode = self.settings.mode.index();
                self.settings.layouts[mode] = def.layouts[mode];
                self.editor_clamp_selection(e);
                return false;
            }
            if contains(BTN_UNDO, p) {
                self.editor_undo(e);
                return false;
            }
            if contains(BTN_REDO, p) {
                self.editor_redo(e);
                return false;
            }
            if contains(BTN_PALETTE, p) {
                e.palette = !e.palette;
                e.selected = None;
                e.selected_custom = None;
                e.key_picker = false;
                e.option = None;
                e.drag = None;
                return false;
            }
            if contains(BTN_GHOSTS, p) {
                e.show_hidden = !e.show_hidden;
                return false;
            }
            return false;
        }
        if e.palette {
            if started {
                for (index, control) in Control::ALL.into_iter().enumerate() {
                    if contains(palette_rect(index), p) {
                        self.editor_checkpoint(e);
                        let show = !self.visible(control);
                        self.settings.button_visibility[index] = if show { 1 } else { 2 };
                        return false;
                    }
                }
                if contains(BTN_CREATE, p)
                    && self.settings.custom_buttons.len() < MOST_CUSTOM_BUTTONS
                {
                    self.editor_checkpoint(e);
                    let index = self.settings.custom_buttons.len();
                    self.settings
                        .custom_buttons
                        .push(super::CustomButton::new("key.keyboard.unknown".into(), index));
                    e.selected = None;
                    e.selected_custom = Some(index);
                    e.key_picker = true;
                    e.raw_keys = false;
                    e.key_page = 0;
                    e.palette = false;
                    e.option = None;
                    e.apply_all = false;
                    e.drag = None;
                }
            }
            return false;
        }
        if started {
            if let Some(selected) = e.selected {
                if contains(BTN_REMOVE, p) {
                    self.editor_checkpoint(e);
                    self.settings.button_visibility[selected as usize] = 2;
                    e.selected = None;
                    e.drag = None;
                    return false;
                }
                if contains(BTN_APPLY_ALL, p) && e.option.is_some() {
                    e.apply_all = !e.apply_all;
                    return false;
                }
                if contains(BTN_SIZE, p) {
                    e.option = Some(0);
                    return false;
                }
                if contains(BTN_OPACITY, p) {
                    e.option = Some(1);
                    return false;
                }
                if contains(SLIDER, p) && e.option.is_some() {
                    self.editor_checkpoint(e);
                    e.drag = Some((
                        id,
                        EditorDragKind::Slider {
                            option: e.option.unwrap_or(0),
                        },
                    ));
                    self.editor_drag(e, id, p, ended);
                    return false;
                }
                let aspect = self.aspect();
                if contains(self.editor_resize_handle(selected, aspect), p) {
                    self.editor_checkpoint(e);
                    let center = self.placement(selected).center;
                    e.drag = Some((id, EditorDragKind::Resize { center }));
                    return false;
                }
            }
            if let Some(idx) = e.selected_custom {
                if contains(BTN_ACTION, p) {
                    e.key_picker = true;
                    e.raw_keys = false;
                    e.key_page = 0;
                    e.drag = None;
                    return false;
                }
                if contains(BTN_REMOVE, p) {
                    self.editor_checkpoint(e);
                    if idx < self.settings.custom_buttons.len() {
                        self.settings.custom_buttons.remove(idx);
                    }
                    e.selected_custom = None;
                    e.drag = None;
                    return false;
                }
                if contains(BTN_SIZE, p) {
                    e.option = Some(0);
                    return false;
                }
                if contains(BTN_OPACITY, p) {
                    e.option = Some(1);
                    return false;
                }
                if contains(SLIDER, p) && e.option.is_some() {
                    self.editor_checkpoint(e);
                    e.drag = Some((
                        id,
                        EditorDragKind::Slider {
                            option: e.option.unwrap_or(0),
                        },
                    ));
                    self.editor_drag(e, id, p, ended);
                    return false;
                }
            }
            // Canvas: select a built-in control first, then a custom button.
            let aspect = self.aspect();
            if let Some(c) = Control::ALL
                .into_iter()
                .rev()
                .find(|c| self.visible(*c) && contains(self.placement(*c).rect(aspect), p))
            {
                e.selected = Some(c);
                e.selected_custom = None;
                e.option = None;
                e.apply_all = false;
                let center = self.placement(c).center;
                self.editor_checkpoint(e);
                e.drag = Some((
                    id,
                    EditorDragKind::Move {
                        offset: [p[0] - center[0], p[1] - center[1]],
                    },
                ));
                self.editor_drag(e, id, p, ended);
                return false;
            }
            if let Some(index) = self.editor_custom_at(p) {
                e.selected = None;
                e.selected_custom = Some(index);
                e.option = None;
                e.apply_all = false;
                let center = self.custom_placement(index).center;
                self.editor_checkpoint(e);
                e.drag = Some((
                    id,
                    EditorDragKind::Move {
                        offset: [p[0] - center[0], p[1] - center[1]],
                    },
                ));
                self.editor_drag(e, id, p, ended);
                return false;
            }
            e.selected = None;
            e.selected_custom = None;
            e.option = None;
            e.drag = None;
        }
        self.editor_drag(e, id, p, ended);
        false
    }

    fn editor_drag(&mut self, e: &mut Editor, id: u64, p: [f32; 2], ended: bool) {
        let Some((owner, drag)) = e.drag else {
            return;
        };
        if owner != id {
            return;
        }
        let aspect = self.aspect();
        let mode_idx = self.settings.mode.index();
        match drag {
            EditorDragKind::Move { offset } => {
                let mut center = [p[0] - offset[0], p[1] - offset[1]];
                if self.settings.left_handed {
                    center[0] = 1.0 - center[0];
                }
                if let Some(selected) = e.selected {
                    let slot = self.settings.slot(selected);
                    let scale = self.settings.button_scale;
                    let place = &mut self.settings.layouts[mode_idx][slot];
                    let size = (place.size * scale).min(aspect).min(1.0);
                    place.center = [
                        center[0].clamp(size / aspect / 2.0, 1.0 - size / aspect / 2.0),
                        center[1].clamp(size / 2.0, 1.0 - size / 2.0),
                    ];
                } else if let Some(idx) = e.selected_custom {
                    let scale = self.settings.button_scale;
                    if let Some(btn) = self.settings.custom_buttons.get_mut(idx) {
                        let place = &mut btn.layouts[mode_idx];
                        let size = (place.size * scale).min(aspect).min(1.0);
                        place.center = [
                            center[0].clamp(size / aspect / 2.0, 1.0 - size / aspect / 2.0),
                            center[1].clamp(size / 2.0, 1.0 - size / 2.0),
                        ];
                    }
                }
            }
            EditorDragKind::Resize { center } => {
                let half_w = ((p[0] - center[0]).abs() * aspect).clamp(0.0, 0.45);
                let half_h = (p[1] - center[1]).abs().clamp(0.0, 0.45);
                let size = (2.0 * half_w.max(half_h)).clamp(0.045, 0.45);
                if let Some(selected) = e.selected {
                    let slot = self.settings.slot(selected);
                    self.settings.layouts[mode_idx][slot].size = size;
                }
            }
            EditorDragKind::Slider { option } => {
                let value = ((p[0] - SLIDER[0]) / SLIDER[2]).clamp(0.0, 1.0);
                if let Some(selected) = e.selected {
                    let slot = self.settings.slot(selected);
                    if option == 0 {
                        if e.apply_all {
                            for place in self.settings.layouts[mode_idx].iter_mut() {
                                place.size = 0.045 + value * 0.405;
                            }
                        } else {
                            self.settings.layouts[mode_idx][slot].size = 0.045 + value * 0.405;
                        }
                    } else if e.apply_all {
                        for place in self.settings.layouts[mode_idx].iter_mut() {
                            place.opacity = value;
                        }
                    } else {
                        self.settings.layouts[mode_idx][slot].opacity = value;
                    }
                } else if let Some(idx) = e.selected_custom
                    && let Some(btn) = self.settings.custom_buttons.get_mut(idx)
                {
                    let place = &mut btn.layouts[mode_idx];
                    if option == 0 {
                        place.size = 0.045 + value * 0.405;
                    } else {
                        place.opacity = value;
                    }
                }
            }
        }
        if ended {
            e.drag = None;
        }
    }

    fn editor_custom_at(&self, p: [f32; 2]) -> Option<usize> {
        let aspect = self.aspect();
        (0..self.settings.custom_buttons.len())
            .rev()
            .find(|&i| contains(self.custom_placement(i).rect(aspect), p))
    }

    fn editor_resize_handle(&self, c: Control, aspect: f32) -> [f32; 4] {
        let r = self.placement(c).rect(aspect);
        let side = (r[3] * 0.55).clamp(0.05, 0.09);
        [
            r[0] + r[2] - side / aspect,
            r[1] + r[3] - side,
            side / aspect,
            side,
        ]
    }

    fn editor_clamp_selection(&self, e: &mut Editor) {
        if e.selected_custom
            .is_some_and(|idx| idx >= self.settings.custom_buttons.len())
        {
            e.selected_custom = None;
            e.drag = None;
        }
    }

    /// Push the pre-change layout for Undo (40 deep), dropping a snapshot that
    /// equals the newest one so a bare selection tap does not add dead steps.
    fn editor_checkpoint(&mut self, e: &mut Editor) {
        if e.undo_stack.last() == Some(&self.settings) {
            e.redo_stack.clear();
            return;
        }
        if e.undo_stack.len() >= UNDO_DEPTH {
            e.undo_stack.remove(0);
        }
        e.undo_stack.push(self.settings.clone());
        e.redo_stack.clear();
        e.error = None;
    }

    fn editor_undo(&mut self, e: &mut Editor) {
        loop {
            let Some(prev) = e.undo_stack.pop() else {
                return;
            };
            if prev == self.settings {
                continue;
            }
            if e.redo_stack.len() >= UNDO_DEPTH {
                e.redo_stack.remove(0);
            }
            e.redo_stack.push(self.settings.clone());
            self.settings = prev;
            self.editor_clamp_selection(e);
            e.error = None;
            return;
        }
    }

    fn editor_redo(&mut self, e: &mut Editor) {
        loop {
            let Some(next) = e.redo_stack.pop() else {
                return;
            };
            if next == self.settings {
                continue;
            }
            if e.undo_stack.len() >= UNDO_DEPTH {
                e.undo_stack.remove(0);
            }
            e.undo_stack.push(self.settings.clone());
            self.settings = next;
            self.editor_clamp_selection(e);
            e.error = None;
            return;
        }
    }

    fn editor_key_picker_tap(&mut self, e: &mut Editor, p: [f32; 2]) {
        if contains(BTN_TAB_ACTION, p) {
            e.raw_keys = false;
            e.key_page = 0;
            return;
        }
        if contains(BTN_TAB_KEYS, p) {
            e.raw_keys = true;
            e.key_page = 0;
            return;
        }
        if contains(BTN_PREV, p) {
            e.key_page = e.key_page.saturating_sub(1);
            return;
        }
        if contains(BTN_PICKER_BACK, p) {
            e.key_picker = false;
            return;
        }
        let choices = editor_choices(e.raw_keys);
        let pages = choices.len().div_ceil(8).max(1);
        if contains(BTN_NEXT, p) {
            e.key_page = (e.key_page + 1).min(pages - 1);
            return;
        }
        for (i, (token, _)) in choices
            .into_iter()
            .skip(e.key_page * 8)
            .take(8)
            .enumerate()
        {
            if contains(key_rect(i), p) {
                self.editor_capture_in(e, &token);
                e.key_picker = false;
                break;
            }
        }
    }

    fn editor_capture_in(&mut self, e: &mut Editor, token: &str) -> bool {
        let Some(index) = e.selected_custom else {
            return false;
        };
        if !super::CustomButton::valid_token(token) {
            return false;
        }
        self.editor_checkpoint(e);
        if let Some(btn) = self.settings.custom_buttons.get_mut(index) {
            btn.key = token.to_owned();
        }
        e.key_picker = false;
        e.status_msg = Some(format!("Captured key '{}'.", friendly_token_name(token)));
        true
    }

    fn editor_save_dialog(&mut self, e: &mut Editor, p: [f32; 2], started: bool) -> bool {
        if !started {
            return false;
        }
        if contains(BTN_NAME_FIELD, p) {
            e.editing_save_name = true;
            return false;
        }
        if contains(BTN_DIALOG_BACK, p) {
            e.save_dialog_open = false;
            e.editing_save_name = false;
            return false;
        }
        if contains(BTN_SAVE_DONE, p) {
            e.editing_save_name = false;
            if self.editor_save_current(e).is_ok() {
                e.save_dialog_open = false;
                self.editor_notices
                    .push("mcpe editor closed (saved)".into());
                self.clear();
                return true;
            }
            return false;
        }
        if contains(BTN_SAVE_AS, p) {
            e.editing_save_name = false;
            let slug = preset_slug(&e.save_name_input);
            if self.editor_save_preset(e, &slug) {
                e.save_dialog_open = false;
                self.editor_notices
                    .push("mcpe editor closed (saved)".into());
                self.clear();
                return true;
            }
            return false;
        }
        let presets = e.presets.clone();
        for (i, (slug, _)) in presets.iter().take(PRESETS_SHOWN).enumerate() {
            if contains(preset_rect(i), p) {
                self.editor_load_preset(e, slug);
                return false;
            }
        }
        false
    }

    fn editor_save_preset(&mut self, e: &mut Editor, slug: &str) -> bool {
        let path = self.editor_presets_dir().join(format!("{slug}.json"));
        match self.settings.save(&path) {
            Ok(()) => {
                // Mirror Starling's Save-As: the new preset also becomes the
                // current layout (written as horizon-touch.json).
                if let Err(error) = self.settings.save(&self.editor_path()) {
                    e.error = Some(error.to_string());
                    return false;
                }
                e.preset_current = slug.to_owned();
                e.save_name_input.clear();
                self.editor_notices
                    .push(format!("mcpe editor preset saved {slug}"));
                true
            }
            Err(error) => {
                e.error = Some(error.to_string());
                false
            }
        }
    }

    fn editor_load_preset(&mut self, e: &mut Editor, slug: &str) {
        let path = self.editor_presets_dir().join(format!("{slug}.json"));
        if !path.is_file() {
            return;
        }
        self.editor_checkpoint(e);
        self.settings = Settings::load(&path);
        self.editor_clamp_selection(e);
        e.preset_current = slug.to_owned();
        if let Err(error) = self.settings.save(&self.editor_path()) {
            e.error = Some(error.to_string());
        }
        e.status_msg = Some(format!("Loaded preset '{slug}'."));
        e.save_dialog_open = false;
        e.editing_save_name = false;
        self.editor_notices
            .push(format!("mcpe editor preset loaded {slug}"));
    }

    fn editor_save_current(&mut self, e: &mut Editor) -> Result<(), ()> {
        match self.settings.save(&self.editor_path()) {
            Ok(()) => {
                self.editor_notices.push("mcpe editor saved".into());
                Ok(())
            }
            Err(error) => {
                e.error = Some(error.to_string());
                Err(())
            }
        }
    }

    fn editor_path(&self) -> PathBuf {
        self.settings_path
            .clone()
            .unwrap_or_else(|| PathBuf::from("horizon-touch.json"))
    }

    fn editor_presets_dir(&self) -> PathBuf {
        self.editor_path()
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .map(Path::to_path_buf)
            .unwrap_or_else(|| PathBuf::from("."))
    }

    /// Presets live beside `horizon-touch.json` as `<slug>.json` (Starling's
    /// `controls/<style>/<slug>.json`): any JSON there with touch-layout keys,
    /// newest names sorted and capped at [`PRESETS_SHOWN`].
    fn editor_scan_presets(&self) -> Vec<(String, String)> {
        let mut out = Vec::new();
        if let Ok(entries) = std::fs::read_dir(self.editor_presets_dir()) {
            for entry in entries.flatten() {
                let path = entry.path();
                if path.extension().and_then(|e| e.to_str()) != Some("json") {
                    continue;
                }
                let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                    continue;
                };
                if stem == "horizon-touch" {
                    continue;
                }
                let Ok(text) = std::fs::read_to_string(&path) else {
                    continue;
                };
                let Ok(value) = serde_json::from_str::<serde_json::Value>(&text) else {
                    continue;
                };
                if value.get("layouts").is_none()
                    && value.get("button_visibility").is_none()
                    && value.get("custom_buttons").is_none()
                {
                    continue;
                }
                out.push((stem.to_owned(), stem.to_owned()));
            }
        }
        out.sort();
        out.truncate(PRESETS_SHOWN);
        out
    }

    /// Draws the editor in place of the normal controls (called by
    /// `TouchControls::draw` while `editor` is open): ghosts for hidden
    /// controls, the controls and custom buttons, the toolbar, property
    /// panels, palette, key picker, save dialog and Back confirmation, all with
    /// the HUD's button sprite and glyph font (`super::draw::button`).
    pub(super) fn draw_editor(&self, b: &mut HudBatch, a: &HudAtlas) {
        let Some(e) = self.editor.as_ref() else {
            return;
        };
        let (w, h) = (b.width, b.height);
        b.fill(a, 0.0, 0.0, w, h, rgba(0, 0, 0, 96));
        let aspect = self.aspect();
        let editing =
            !e.palette && !e.key_picker && !e.save_dialog_open && !e.back_confirm_open;
        if e.show_hidden && editing {
            for control in Control::ALL {
                if self.visible(control) {
                    continue;
                }
                let p = self.placement(control);
                let bounds = super::draw::square(b, p.center, p.size);
                super::draw::button(b, a, bounds, control.name(), false, rgba(255, 255, 255, 70));
            }
        }
        for control in Control::ALL {
            if !self.visible(control) {
                continue;
            }
            let p = self.placement(control);
            let bounds = super::draw::square(b, p.center, p.size);
            let color = if e.selected == Some(control) {
                rgba(100, 210, 90, 255)
            } else {
                rgba(255, 255, 255, 225)
            };
            super::draw::button(b, a, bounds, control.name(), false, color);
            if e.selected == Some(control) && editing {
                let [x, y, rw, rh] = self.editor_resize_handle(control, aspect);
                b.fill(a, x * w, y * h, rw * w, rh * h, rgba(100, 210, 90, 255));
            }
        }
        for (i, btn) in self.settings.custom_buttons.iter().enumerate() {
            let p = self.custom_placement(i);
            let bounds = super::draw::square(b, p.center, p.size);
            let color = if e.selected_custom == Some(i) {
                rgba(100, 210, 90, 255)
            } else {
                rgba(255, 255, 255, 225)
            };
            super::draw::button(b, a, bounds, &btn.label(), false, color);
        }
        if !e.key_picker && !e.save_dialog_open && !e.back_confirm_open {
            plate(b, a, BTN_DONE, "Done", false);
            plate(b, a, BTN_CANCEL, "Cancel", false);
            plate(b, a, BTN_SAVE, "Save...", false);
            plate(b, a, BTN_RESET, "Reset", false);
            plate(b, a, BTN_UNDO, "Undo", false);
            plate(b, a, BTN_REDO, "Redo", false);
            plate(b, a, BTN_PALETTE, "Add buttons...", e.palette);
            plate(
                b,
                a,
                BTN_GHOSTS,
                if e.show_hidden {
                    "Ghosts: On"
                } else {
                    "Ghosts: Off"
                },
                e.show_hidden,
            );
        }
        if editing && !e.palette {
            if let Some(selected) = e.selected {
                let p = self.placement(selected);
                plate(
                    b,
                    a,
                    BTN_APPLY_ALL,
                    if e.apply_all {
                        "Apply to all: On"
                    } else {
                        "Apply to all: Off"
                    },
                    e.apply_all,
                );
                plate(b, a, BTN_SIZE, "Size", e.option == Some(0));
                plate(b, a, BTN_OPACITY, "Opacity", e.option == Some(1));
                plate(b, a, BTN_REMOVE, "Remove button", false);
                if let Some(option) = e.option {
                    let value = if option == 0 {
                        ((p.size - 0.045) / 0.405).clamp(0.0, 1.0)
                    } else {
                        p.opacity
                    };
                    slider(b, a, value);
                    let percent = if option == 0 { p.size } else { p.opacity } * 100.0;
                    b.text(
                        a,
                        &format!("{} {:.0}%", selected.name(), percent),
                        0.325 * w,
                        0.655 * h,
                        rgba(245, 245, 245, 255),
                        true,
                    );
                }
            } else if let Some(i) = e.selected_custom
                && let Some(btn) = self.settings.custom_buttons.get(i)
            {
                let p = btn.layouts[self.settings.mode.index()];
                plate(b, a, BTN_ACTION, &format!("Action: {}", btn.label()), false);
                plate(b, a, BTN_SIZE, "Size", e.option == Some(0));
                plate(b, a, BTN_OPACITY, "Opacity", e.option == Some(1));
                plate(b, a, BTN_REMOVE, "Remove button", false);
                if let Some(option) = e.option {
                    let value = if option == 0 {
                        ((p.size - 0.045) / 0.405).clamp(0.0, 1.0)
                    } else {
                        p.opacity
                    };
                    slider(b, a, value);
                    let percent = if option == 0 { p.size } else { p.opacity } * 100.0;
                    b.text(
                        a,
                        &format!(
                            "{} {:.0}%",
                            if option == 0 { "Size" } else { "Opacity" },
                            percent
                        ),
                        0.325 * w,
                        0.655 * h,
                        rgba(245, 245, 245, 255),
                        true,
                    );
                }
            }
        }
        if e.palette {
            panel(b, a, PALETTE_PANEL);
            for (index, control) in Control::ALL.into_iter().enumerate() {
                let shown = self.visible(control);
                plate(
                    b,
                    a,
                    palette_rect(index),
                    &format!("{} {}", if shown { "[-]" } else { "[+]" }, control.name()),
                    shown,
                );
            }
            plate(b, a, BTN_CREATE, "Create button...", false);
        }
        if e.key_picker {
            panel(b, a, PICKER_PANEL);
            plate(b, a, BTN_TAB_ACTION, "Game action", !e.raw_keys);
            plate(b, a, BTN_TAB_KEYS, "Keyboard key", e.raw_keys);
            for (i, (_, label)) in editor_choices(e.raw_keys)
                .iter()
                .skip(e.key_page * 8)
                .take(8)
                .enumerate()
            {
                plate(b, a, key_rect(i), label, false);
            }
            plate(b, a, BTN_PREV, "Previous", false);
            plate(b, a, BTN_PICKER_BACK, "Back", false);
            plate(b, a, BTN_NEXT, "Next", false);
        }
        if e.save_dialog_open {
            panel(b, a, SAVE_PANEL);
            b.text(
                a,
                &format!("Save touch layout - {}", e.preset_current),
                0.2 * w,
                0.2 * h,
                rgba(245, 245, 245, 255),
                true,
            );
            let name = if e.save_name_input.is_empty() {
                "<tap to name a preset>"
            } else {
                e.save_name_input.as_str()
            };
            plate(
                b,
                a,
                BTN_NAME_FIELD,
                &format!("Name: {name}"),
                e.editing_save_name,
            );
            plate(b, a, BTN_SAVE_AS, "Save as preset", false);
            plate(b, a, BTN_SAVE_DONE, "Save & Done", false);
            for (i, (slug, _)) in e.presets.iter().enumerate().take(PRESETS_SHOWN) {
                plate(b, a, preset_rect(i), &format!("Load: {slug}"), false);
            }
            if e.presets.is_empty() {
                b.text(
                    a,
                    "No saved presets yet",
                    0.22 * w,
                    0.48 * h,
                    rgba(200, 200, 200, 255),
                    false,
                );
            }
            plate(b, a, BTN_DIALOG_BACK, "Back", false);
        }
        if e.back_confirm_open {
            panel(b, a, CONFIRM_PANEL);
            b.text(
                a,
                "Unsaved changes",
                0.29 * w,
                0.34 * h,
                rgba(245, 245, 245, 255),
                true,
            );
            plate(b, a, BTN_CONFIRM_SAVE, "Save", false);
            plate(b, a, BTN_CONFIRM_DISCARD, "Back", false);
        }
        if let Some(error) = &e.error {
            b.text(
                a,
                &format!("Save failed: {error}"),
                0.3 * w,
                0.955 * h,
                rgba(255, 120, 120, 255),
                true,
            );
        } else if let Some(status) = &e.status_msg {
            b.text(
                a,
                status,
                0.3 * w,
                0.955 * h,
                rgba(180, 240, 180, 255),
                true,
            );
        }
    }
}

fn palette_rect(index: usize) -> [f32; 4] {
    [
        0.22 + (index % 2) as f32 * 0.29,
        0.25 + (index / 2) as f32 * 0.082,
        0.27,
        0.072,
    ]
}

fn key_rect(i: usize) -> [f32; 4] {
    [0.15, 0.25 + i as f32 * 0.072, 0.7, 0.06]
}

fn preset_rect(i: usize) -> [f32; 4] {
    [0.2, 0.47 + i as f32 * 0.058, 0.6, 0.05]
}

fn plate(b: &mut HudBatch, a: &HudAtlas, [x, y, w, h]: [f32; 4], label: &str, on: bool) {
    let (bw, bh) = (b.width, b.height);
    let color = if on {
        rgba(100, 210, 90, 255)
    } else {
        rgba(245, 245, 245, 255)
    };
    super::draw::button(b, a, [x * bw, y * bh, w * bw, h * bh], label, false, color);
}

fn panel(b: &mut HudBatch, a: &HudAtlas, [x, y, w, h]: [f32; 4]) {
    let (bw, bh) = (b.width, b.height);
    b.fill(a, x * bw, y * bh, w * bw, h * bh, rgba(15, 15, 15, 235));
}

fn slider(b: &mut HudBatch, a: &HudAtlas, value: f32) {
    let (w, h) = (b.width, b.height);
    let [x, y, sw, sh] = SLIDER;
    let value = value.clamp(0.0, 1.0);
    let cy = (y + sh * 0.5) * h;
    b.fill(a, x * w, cy - 2.0, sw * w, 4.0, rgba(30, 30, 30, 230));
    b.fill(a, x * w, cy - 1.0, sw * w * value, 2.0, rgba(100, 210, 90, 255));
    b.fill(
        a,
        (x + sw * value) * w - 4.0,
        cy - sh * 0.5 * h - 2.0,
        8.0,
        sh * h + 4.0,
        rgba(245, 245, 245, 255),
    );
}

fn preset_slug(name: &str) -> String {
    let mut out = String::new();
    for ch in name.trim().chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch.to_ascii_lowercase());
        } else if (ch == ' ' || ch == '-' || ch == '_')
            && !out.is_empty()
            && !out.ends_with('-')
        {
            out.push('-');
        }
    }
    let mut slug: String = out.trim_matches('-').chars().take(NAME_MAX).collect();
    if slug.is_empty() {
        slug = "preset".into();
    }
    if slug == "horizon-touch" {
        slug.push_str("-preset");
    }
    slug
}

/// The key picker's entries: game action tokens (`action:<mapping>`, Starling's
/// `custom::choices(false)`) or keyboard key tokens (Starling's `choices(true)`,
/// filtered to Horizon's key table so only valid `key.keyboard.*` tokens show).
fn editor_choices(raw_keys: bool) -> Vec<(String, String)> {
    if raw_keys {
        KEYBOARD_TOKENS
            .iter()
            .filter(|name| crate::keybinds::key_code(name).is_some())
            .map(|name| ((*name).to_owned(), friendly_token_name(name)))
            .collect()
    } else {
        crate::keybinds::all_mappings()
            .filter(|m| m.1 != "key.keyboard.unknown")
            .map(|(name, _, _)| {
                let token = format!("action:{name}");
                let label = friendly_token_name(&token);
                (token, label)
            })
            .collect()
    }
}

fn friendly_token_name(token: &str) -> String {
    match token {
        "" | "key.keyboard.unknown" => "Unassigned".into(),
        _ => {
            if let Some(name) = token.strip_prefix("action:") {
                let tr = crate::text::Text::translate(name, &[]).plain();
                if tr == name || tr.starts_with("key.") {
                    match name {
                        "key.attack" => "Attack / Mine".into(),
                        "key.use" => "Use / Place".into(),
                        "key.forward" => "Walk Forward".into(),
                        "key.left" => "Strafe Left".into(),
                        "key.back" => "Walk Back".into(),
                        "key.right" => "Strafe Right".into(),
                        "key.jump" => "Jump".into(),
                        "key.sneak" => "Sneak".into(),
                        "key.sprint" => "Sprint".into(),
                        "key.drop" => "Drop Item".into(),
                        "key.inventory" => "Inventory".into(),
                        "key.chat" => "Open Chat".into(),
                        "key.playerlist" => "Player List".into(),
                        "key.pickItem" => "Pick Block".into(),
                        "key.command" => "Command /".into(),
                        "key.toggleGui" => "Hide HUD (F1)".into(),
                        "key.screenshot" => "Screenshot (F2)".into(),
                        "key.togglePerspective" => "Perspective (F5)".into(),
                        "key.swapOffhand" => "Swap Hands (F)".into(),
                        "key.advancements" => "Advancements (L)".into(),
                        "key.debug.overlay" => "Debug Info (F3)".into(),
                        other => other.trim_start_matches("key.").into(),
                    }
                } else {
                    tr
                }
            } else {
                token.trim_start_matches("key.keyboard.").to_uppercase()
            }
        }
    }
}

/// Keyboard tokens offered on the picker's keyboard page (only names present in
/// Horizon's key table are shown).
const KEYBOARD_TOKENS: &[&str] = &[
    "key.keyboard.a",
    "key.keyboard.b",
    "key.keyboard.c",
    "key.keyboard.d",
    "key.keyboard.e",
    "key.keyboard.f",
    "key.keyboard.g",
    "key.keyboard.h",
    "key.keyboard.i",
    "key.keyboard.j",
    "key.keyboard.k",
    "key.keyboard.l",
    "key.keyboard.m",
    "key.keyboard.n",
    "key.keyboard.o",
    "key.keyboard.p",
    "key.keyboard.q",
    "key.keyboard.r",
    "key.keyboard.s",
    "key.keyboard.t",
    "key.keyboard.u",
    "key.keyboard.v",
    "key.keyboard.w",
    "key.keyboard.x",
    "key.keyboard.y",
    "key.keyboard.z",
    "key.keyboard.0",
    "key.keyboard.1",
    "key.keyboard.2",
    "key.keyboard.3",
    "key.keyboard.4",
    "key.keyboard.5",
    "key.keyboard.6",
    "key.keyboard.7",
    "key.keyboard.8",
    "key.keyboard.9",
    "key.keyboard.space",
    "key.keyboard.enter",
    "key.keyboard.escape",
    "key.keyboard.backspace",
    "key.keyboard.tab",
    "key.keyboard.minus",
    "key.keyboard.equal",
    "key.keyboard.left.bracket",
    "key.keyboard.right.bracket",
    "key.keyboard.backslash",
    "key.keyboard.semicolon",
    "key.keyboard.apostrophe",
    "key.keyboard.grave.accent",
    "key.keyboard.comma",
    "key.keyboard.period",
    "key.keyboard.slash",
    "key.keyboard.caps.lock",
    "key.keyboard.left.shift",
    "key.keyboard.right.shift",
    "key.keyboard.left.control",
    "key.keyboard.right.control",
    "key.keyboard.left.alt",
    "key.keyboard.right.alt",
    "key.keyboard.up",
    "key.keyboard.down",
    "key.keyboard.left",
    "key.keyboard.right",
    "key.keyboard.home",
    "key.keyboard.end",
    "key.keyboard.page.up",
    "key.keyboard.page.down",
    "key.keyboard.insert",
    "key.keyboard.delete",
    "key.keyboard.f1",
    "key.keyboard.f2",
    "key.keyboard.f3",
    "key.keyboard.f4",
    "key.keyboard.f5",
    "key.keyboard.f6",
    "key.keyboard.f7",
    "key.keyboard.f8",
    "key.keyboard.f9",
    "key.keyboard.f10",
    "key.keyboard.f11",
    "key.keyboard.f12",
];
'''
editor_path = CRATES / "horizon-client-render" / "src" / "touch" / "editor.rs"
if editor_path.is_file() and editor_path.read_text(encoding="utf-8") == EDITOR_RS:
    print(f"patch: {editor_path.relative_to(ROOT)}: already present")
else:
    editor_path.write_text(EDITOR_RS, encoding="utf-8")
    print(f"patch: {editor_path.relative_to(ROOT)}: written")

# 14a. touch.rs: module/export, editor fields, update()/poll_state()/clear()
# hooks.
touch_rs = CRATES / "horizon-client-render" / "src" / "touch.rs"
replace_once(
    touch_rs,
    "pub mod aim;\nmod custom;\nmod draw;\npub mod holds;\npub mod layout;\n",
    "pub mod aim;\nmod custom;\nmod draw;\nmod editor;\npub mod holds;\npub mod layout;\n",
    "mod editor;",
)
replace_once(
    touch_rs,
    "pub use custom::CustomButton;\n",
    "pub use custom::CustomButton;\npub use editor::{Editor, EditorDragKind};\n",
    "pub use editor::{Editor, EditorDragKind};",
)
replace_once(
    touch_rs,
    "    last_marker: Option<([f32; 2], Instant)>,\n"
    "    last_sneak_tap: Option<Instant>,\n"
    "    sprint_latched: bool,\n"
    "    aspect: f32,\n"
    "}\n",
    "    last_marker: Option<([f32; 2], Instant)>,\n"
    "    last_sneak_tap: Option<Instant>,\n"
    "    sprint_latched: bool,\n"
    "    /// Zeryth C5: the in-engine MCPE layout editor while it is open.\n"
    "    pub editor: Option<Editor>,\n"
    "    /// Zeryth C5: bootlog notices from the editor (drained by the game).\n"
    "    editor_notices: Vec<String>,\n"
    "    /// Zeryth C5: horizon-touch.json (Save/Save-As/presets use it and its dir).\n"
    "    pub settings_path: Option<std::path::PathBuf>,\n"
    "    aspect: f32,\n"
    "}\n",
    "pub editor: Option<Editor>,",
)
replace_once(
    touch_rs,
    "    pub fn update(&mut self, id: u64, point: [f32; 2], started: bool, ended: bool) -> [f32; 2] {\n"
    "        if self.custom_update(id, point, started, ended) {\n",
    "    pub fn update(&mut self, id: u64, point: [f32; 2], started: bool, ended: bool) -> [f32; 2] {\n"
    "        // Zeryth C5: the layout editor owns every finger while open (drag,\n"
    "        // resize, sliders, palette, key picker, save dialog) and never turns\n"
    "        // the camera.\n"
    "        if self.editor.is_some() {\n"
    "            self.edit_touch(id, point, started, ended);\n"
    "            return [0.0; 2];\n"
    "        }\n"
    "        if self.custom_update(id, point, started, ended) {\n",
    "Zeryth C5: the layout editor owns every finger while open",
)
replace_once(
    touch_rs,
    "        self.perspective_requested = false;\n    }\n",
    "        self.perspective_requested = false;\n"
    "        // Zeryth C5: an interrupted gesture drops its drag; the editor and\n"
    "        // its changes stay open (Starling's cancel_editor_gesture in clear).\n"
    "        if let Some(editor) = &mut self.editor {\n"
    "            editor.cancel_gesture();\n"
    "        }\n"
    "    }\n",
    "editor.cancel_gesture();",
)
replace_once(
    touch_rs,
    "    pub fn poll_state(&mut self) -> PadState {\n"
    "        let mut state = self.state().merge(&std::mem::take(&mut self.pending));\n",
    "    pub fn poll_state(&mut self) -> PadState {\n"
    "        // Zeryth C5: neutral while the layout editor is open (no movement,\n"
    "        // look, holds or world taps reach the game).\n"
    "        if self.editor.is_some() {\n"
    "            self.aim = None;\n"
    "            self.holding = false;\n"
    "            self.holding_use = false;\n"
    "            self.pending = PadState::default();\n"
    "            self.tap_aim = None;\n"
    "            self.pending_tap = None;\n"
    "            return PadState::default();\n"
    "        }\n"
    "        let mut state = self.state().merge(&std::mem::take(&mut self.pending));\n",
    "Zeryth C5: neutral while the layout editor is open",
)

# 14b. draw.rs: the editor draws its own chrome instead of the controls.
draw_rs = CRATES / "horizon-client-render" / "src" / "touch" / "draw.rs"
replace_once(
    draw_rs,
    "    pub fn draw(&self, b: &mut HudBatch, a: &HudAtlas) {\n"
    "        // Zeryth C4: the launcher's overlay draws the controls over the game.\n"
    "        if super::zeryth_controls() {\n"
    "            return;\n"
    "        }\n"
    "        let state = self.state();\n",
    "    pub fn draw(&self, b: &mut HudBatch, a: &HudAtlas) {\n"
    "        // Zeryth C5: the in-engine MCPE layout editor draws its chrome and\n"
    "        // control ghosts in place of the normal controls.\n"
    "        if self.editor.is_some() {\n"
    "            self.draw_editor(b, a);\n"
    "            return;\n"
    "        }\n"
    "        // Zeryth C4: the launcher's overlay draws the controls over the game.\n"
    "        if super::zeryth_controls() {\n"
    "            return;\n"
    "        }\n"
    "        let state = self.state();\n",
    "self.draw_editor(b, a);",
)

# 14c. game.rs: touch settings path for the editor's save/presets; editor touch
# routing in the Touch arm; editor keyboard handling (Back/key capture/text).
replace_once(
    game_init_rs,
    "            touch_controls: {\n"
    "                let mut controls = horizon_client_render::touch::TouchControls::default();\n"
    "                controls.settings = horizon_client_render::touch::Settings::load(\n"
    "                    &Self::touch_settings_path(),\n"
    "                );\n"
    "                controls\n"
    "            },\n",
    "            touch_controls: {\n"
    "                let mut controls = horizon_client_render::touch::TouchControls::default();\n"
    "                controls.settings = horizon_client_render::touch::Settings::load(\n"
    "                    &Self::touch_settings_path(),\n"
    "                );\n"
    "                // Zeryth C5: Save/Save-As/presets live beside horizon-touch.json.\n"
    "                controls.settings_path = Some(Self::touch_settings_path());\n"
    "                controls\n"
    "            },\n",
    "controls.settings_path = Some(Self::touch_settings_path());",
)
replace_once(
    game_window_events_rs,
    "            if self.zeryth_jni_touch.replace(false) || self.mcpe_touch_active() {\n"
    "                let size = self\n",
    "            // Zeryth C5: while the MCPE touch layout editor is open it owns\n"
    "            // every finger: drag/resize/sliders/palette/key picker/save dialog\n"
    "            // only, never hotbar taps or camera look (TouchControls::update\n"
    "            // routes to the editor first and poll_state stays neutral).\n"
    "            if self.touch_controls.editor_active() {\n"
    "                let size = self\n"
    "                    .window\n"
    "                    .as_ref()\n"
    "                    .map(|w| w.inner_size())\n"
    "                    .unwrap_or_default();\n"
    "                let (width, height) = (size.width.max(1), size.height.max(1));\n"
    "                let point = [\n"
    "                    touch.location.x as f32 / width as f32,\n"
    "                    touch.location.y as f32 / height as f32,\n"
    "                ];\n"
    "                let started = touch.phase == winit::event::TouchPhase::Started;\n"
    "                let ended = matches!(\n"
    "                    touch.phase,\n"
    "                    winit::event::TouchPhase::Ended | winit::event::TouchPhase::Cancelled\n"
    "                );\n"
    "                self.touch_controls.update(touch.id, point, started, ended);\n"
    "                self.drain_editor_notices();\n"
    "            } else if self.zeryth_jni_touch.replace(false) || self.mcpe_touch_active() {\n"
    "                let size = self\n",
    "self.touch_controls.update(touch.id, point, started, ended);",
)
replace_once(
    game_window_events_rs,
    "        // Fullscreen is a window shortcut, before screens consume keyboard input.\n",
    "        // Zeryth C5: the MCPE layout editor owns the keyboard while open\n"
    "        // (Starling's mobile_back_key): Back/Escape backs out of a sub-dialog\n"
    "        // or asks to save unsaved changes; a pressed key is captured by the\n"
    "        // custom-button key picker; Backspace and typed text edit the preset\n"
    "        // name field (platform IME text arrives as Ime::Commit too).\n"
    "        if self.touch_controls.editor_active()\n"
    "            && let WindowEvent::KeyboardInput { event, .. } = &event\n"
    "        {\n"
    "            if event.state == ElementState::Pressed {\n"
    "                self.last_input = Instant::now();\n"
    "                let back = event.physical_key == PhysicalKey::Code(KeyCode::Escape)\n"
    "                    || event.logical_key\n"
    "                        == winit::keyboard::Key::Named(winit::keyboard::NamedKey::BrowserBack);\n"
    "                if back && !event.repeat {\n"
    "                    self.touch_controls.request_editor_back();\n"
    "                } else {\n"
    "                    let mut handled = false;\n"
    "                    if let PhysicalKey::Code(key) = event.physical_key {\n"
    "                        handled = self.touch_controls.capture_custom_key_code(key);\n"
    "                        if !handled && key == KeyCode::Backspace {\n"
    "                            self.touch_controls.editor_backspace();\n"
    "                            handled = true;\n"
    "                        }\n"
    "                    }\n"
    "                    if !handled && let Some(text) = event.text.as_deref() {\n"
    "                        self.touch_controls.editor_type_text(text);\n"
    "                    }\n"
    "                }\n"
    "                self.drain_editor_notices();\n"
    "            }\n"
    "            return true;\n"
    "        }\n"
    "        // Fullscreen is a window shortcut, before screens consume keyboard input.\n",
    "the MCPE layout editor owns the keyboard while open",
)

# 14d. hud.rs: draw the editor over the HUD and the pause menu while open.
hud_rs = CLIENT / "src" / "game" / "interface" / "hud.rs"
replace_once(
    hud_rs,
    "        // Zeryth C1: in-world MCPE touch controls over the world HUD.\n"
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n",
    "        // Zeryth C1: in-world MCPE touch controls over the world HUD.\n"
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n"
    "        // Zeryth C5: the in-engine MCPE layout editor draws over the HUD and\n"
    "        // the pause menu while open (even with F1 hiding the HUD).\n"
    "        if self.touch_controls.editor_active() {\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n",
    "Zeryth C5: the in-engine MCPE layout editor draws over the HUD",
)

# 14e. window_handler.rs: H7 menu synthesis must not swallow editor touches.
replace_once(
    wh_rs,
    "            if self.mcpe_touch_active() {\n"
    "                // Zeryth C1: route in-play MCPE touches to our touch_controls\n"
    "                // path (with tap schemes) instead of upstream play_touch.\n"
    "                self.handle_window_event(\n",
    "            // Zeryth C5: the layout editor owns every touch while open too (it\n"
    "            // may be opened from the pause menu, where mcpe_touch_active()\n"
    "            // is false).\n"
    "            if self.mcpe_touch_active() || self.touch_controls.editor_active() {\n"
    "                // Zeryth C1: route in-play MCPE touches to our touch_controls\n"
    "                // path (with tap schemes) instead of upstream play_touch.\n"
    "                self.handle_window_event(\n",
    "// Zeryth C5: the layout editor owns every touch while open too",
)

# 14f. pad/mod.rs: editor entry helper, notice drain, hub flag consumption,
# poll_pads branch, overlay-transition close.
replace_once(
    pad_rs,
    "    pub(in crate::game) fn zeryth_marker_playing(&self) -> bool {\n",
    "    /// Zeryth C5: the in-engine MCPE layout editor's entry points are\n"
    "    /// available only on Android while the launcher's ZL2/ZL1 controls\n"
    "    /// overlay is not active (in MCPE mode the engine owns touch).\n"
    "    pub(in crate::game) fn touch_editor_visible(&self) -> bool {\n"
    "        cfg!(target_os = \"android\") && !self.zeryth_overlay\n"
    "    }\n\n"
    "    /// Zeryth C5: bootlog the editor's milestone notices (\"mcpe editor\n"
    "    /// saved\", \"mcpe editor preset saved/loaded <name>\", \"mcpe editor\n"
    "    /// closed (...)\").\n"
    "    pub(in crate::game) fn drain_editor_notices(&mut self) {\n"
    "        for notice in self.touch_controls.take_editor_notices() {\n"
    "            crate::android_main::bootlog(&notice);\n"
    "        }\n"
    "    }\n\n"
    "    pub(in crate::game) fn zeryth_marker_playing(&self) -> bool {\n",
    "pub(in crate::game) fn touch_editor_visible(&self) -> bool {",
)
replace_once(
    pad_rs,
    "        if crate::android_main::zeryth_take_editor() {\n"
    "            // The Horizon touch stack has no layout editor yet (C5): record the\n"
    "            // request so device logs show the bridge reached the engine.\n"
    "            crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "        }\n",
    "        if crate::android_main::zeryth_take_editor() {\n"
    "            // Zeryth C5: the hub's \"Customize Controls\" asks the engine to\n"
    "            // open the MCPE layout editor. Gated like the pause-menu entry\n"
    "            // (Android, launcher overlay not active).\n"
    "            if self.touch_editor_visible() && self.touch_controls.open_editor() {\n"
    "                self.capture(false);\n"
    "                crate::android_main::bootlog(\"mcpe editor opened (via hub)\");\n"
    "                crate::android_main::bootlog(\"mcpe editor opened via hub request\");\n"
    "            } else {\n"
    "                crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "            }\n"
    "        }\n",
    "mcpe editor opened via hub request",
)
replace_once(
    pad_rs,
    "                crate::android_main::zeryth_log_look_dropped(\n"
    "                    self.zeryth_overlay,\n"
    "                    self.zeryth_marker_playing(),\n"
    "                );\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "                crate::android_main::zeryth_log_look_dropped(\n"
    "                    self.zeryth_overlay,\n"
    "                    self.zeryth_marker_playing(),\n"
    "                );\n"
    "            }\n"
    "        }\n"
    "        // Zeryth C5: flush the layout editor's milestone notices.\n"
    "        self.drain_editor_notices();\n"
    "    }\n",
    "flush the layout editor's milestone notices",
)
replace_once(
    pad_rs,
    ") = if self.mcpe_touch_active() || self.zeryth_marker_playing() {\n",
    ") = if self.mcpe_touch_active()\n"
    "            || self.zeryth_marker_playing()\n"
    "            || self.touch_controls.editor_active()\n"
    "        {\n",
    "|| self.touch_controls.editor_active()",
)
replace_once(
    pad_rs,
    "        self.zeryth_overlay = present;\n"
    "        // Zeryth C4: single source of truth - the render touch gate mirrors\n"
    "        // the marker field (overlay present = launcher controls own touch).\n"
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "    }\n",
    "        self.zeryth_overlay = present;\n"
    "        // Zeryth C4: single source of truth - the render touch gate mirrors\n"
    "        // the marker field (overlay present = launcher controls own touch).\n"
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "        // Zeryth C5: if the launcher's overlay becomes active while the\n"
    "        // in-engine layout editor is open, close and discard it (Starling has\n"
    "        // no such transition handling; the overlay panel would cover the\n"
    "        // editor and the C4 gate suppresses its hit tests).\n"
    "        if present && self.touch_controls.editor_active() {\n"
    "            self.touch_controls.cancel_editor_discard();\n"
    "            self.drain_editor_notices();\n"
    "        }\n"
    "    }\n",
    "self.touch_controls.cancel_editor_discard();",
)

# 14h. ime.rs: the editor's name field / key capture requests the platform IME,
# and committed text reaches the editor.
ime_rs = CLIENT / "src" / "game" / "interface" / "ime.rs"
replace_once(
    ime_rs,
    "    pub(super) fn text_field_focused(&mut self) -> bool {\n"
    "        if self.dialog_open() {\n",
    "    pub(super) fn text_field_focused(&mut self) -> bool {\n"
    "        // Zeryth C5: the MCPE touch editor's preset name field and keyboard\n"
    "        // key capture request the platform input method while focused.\n"
    "        if self.touch_controls.editor_wants_keyboard() {\n"
    "            return true;\n"
    "        }\n"
    "        if self.dialog_open() {\n",
    "if self.touch_controls.editor_wants_keyboard() {",
)
replace_once(
    ime_rs,
    "    pub(super) fn ime_commit(&mut self, text: &str) {\n"
    "        preedit::mark_committed();\n"
    "        if text.is_empty() {\n"
    "            return;\n"
    "        }\n",
    "    pub(super) fn ime_commit(&mut self, text: &str) {\n"
    "        preedit::mark_committed();\n"
    "        if text.is_empty() {\n"
    "            return;\n"
    "        }\n"
    "        // Zeryth C5: committed text goes to the touch layout editor while it\n"
    "        // asks for it (preset name, keyboard key capture), not a game screen.\n"
    "        if self.touch_controls.editor_type_text(text) {\n"
    "            self.drain_editor_notices();\n"
    "            return;\n"
    "        }\n",
    "if self.touch_controls.editor_type_text(text) {",
)


# --- 15. H9: dead touches, Tap-mode semantics, crosshair, Customize ----------
# 15a. android_main.rs: first-5 bootlogs for tap aim and tap hold transitions.
replace_once(
    CLIENT / "src" / "android_main.rs",
    "/// Zeryth C2: bootlog the first use of each on-screen icon button.\n",
    "/// Zeryth H9: bootlog the first 5 tap-scheme aims set (short tap or hold).\n"
    "pub(crate) fn mcpe_log_tap_aim(point: [f32; 2], mode: &str) {\n"
    "    use std::sync::atomic::{AtomicU32, Ordering};\n"
    "    static COUNT: AtomicU32 = AtomicU32::new(0);\n"
    "    if COUNT.fetch_add(1, Ordering::Relaxed) < 5 {\n"
    "        bootlog(&format!(\n"
    "            \"tap aim set=({:.4},{:.4}) mode={mode}\",\n"
    "            point[0], point[1]\n"
    "        ));\n"
    "    }\n"
    "}\n\n"
    "/// Zeryth H9: bootlog the first 5 long-press (hold) starts and ends.\n"
    "pub(crate) fn mcpe_log_tap_hold(start: bool, aim: Option<[f32; 2]>) {\n"
    "    use std::sync::atomic::{AtomicU32, Ordering};\n"
    "    static COUNT: AtomicU32 = AtomicU32::new(0);\n"
    "    if COUNT.fetch_add(1, Ordering::Relaxed) < 5 {\n"
    "        bootlog(&format!(\n"
    "            \"tap hold {} aim={aim:?}\",\n"
    "            if start { \"start\" } else { \"end\" }\n"
    "        ));\n"
    "    }\n"
    "}\n\n"
    "/// Zeryth C2: bootlog the first use of each on-screen icon button.\n",
    "fn mcpe_log_tap_aim(point: [f32; 2], mode: &str) {",
)

# 15b. game.rs: the two H9 transition-tracking fields and Starling's
# hold_uses_item/projectile_crosshair snapshot in the Touch arm.
replace_once(
    game_rs,
    "    zeryth_jni_touch: std::cell::Cell<bool>,\n",
    "    zeryth_jni_touch: std::cell::Cell<bool>,\n"
    "    /// Zeryth H9: last logged MCPE-active / touch-hold gate states.\n"
    "    zeryth_mcpe_active: bool,\n"
    "    zeryth_touch_holding: bool,\n",
    "    zeryth_mcpe_active: bool,",
)
replace_once(
    game_init_rs,
    "            zeryth_jni_touch: Default::default(),\n",
    "            zeryth_jni_touch: Default::default(),\n"
    "            zeryth_mcpe_active: false,\n"
    "            zeryth_touch_holding: false,\n",
    "            zeryth_mcpe_active: false,",
)
replace_once(
    game_window_events_rs,
    "                // Read when the finger lands (touch.rs snapshots it in land()):\n"
    "                // whether a hold on the world uses the held item.\n"
    "                self.touch_controls.hold_uses_item = self\n"
    "                    .inventory\n"
    "                    .get(self.selected)\n"
    "                    .and_then(|stack| stack.as_ref())\n"
    "                    .is_some_and(|stack| {\n"
    "                        horizon_client_render::touch::item_uses_on_tap(&stack.item)\n"
    "                    });\n",
    "                // Zeryth H9: Starling mobile_controls/mod.rs:663-668 sets\n"
    "                // both before `update()`: projectile_crosshair (a bow or\n"
    "                // the like aims along the crosshair in the tap schemes)\n"
    "                // and hold_uses_item (a long hold uses the held item\n"
    "                // instead of mining: food, bow... not item_uses_on_tap).\n"
    "                self.touch_controls.projectile_crosshair = self.mcpe_projectile_crosshair();\n"
    "                self.touch_controls.hold_uses_item = self.mcpe_hold_uses_item();\n",
    "self.touch_controls.hold_uses_item = self.mcpe_hold_uses_item();",
)

# 15c. pad/mod.rs: the H9 helpers (mode name, projectile, rocket boost, hold
# uses item, crosshair hide), Starling tap dispatch, tap/hold aim in poll_pads,
# refresh-now for the editor entries, hardware-off no longer skipping touch.
replace_once(
    pad_rs,
    "    /// Zeryth C5: the in-engine MCPE layout editor's entry points are\n",
    "    /// Zeryth H9: the MCPE control scheme's name for bootlogs.\n"
    "    pub(in crate::game) fn mcpe_mode_name(&self) -> &'static str {\n"
    "        match self.touch_controls.settings.mode {\n"
    "            horizon_client_render::touch::Mode::Crosshair => \"Crosshair\",\n"
    "            horizon_client_render::touch::Mode::Tap => \"Tap\",\n"
    "            horizon_client_render::touch::Mode::Dpad => \"Dpad\",\n"
    "        }\n"
    "    }\n\n"
    "    /// Zeryth H9: held item aimed like a projectile (Starling\n"
    "    /// mobile_frame:663-667): a bow, crossbow, trident, snowball... in\n"
    "    /// either hand aims and shows the crosshair in the tap schemes.\n"
    "    pub(in crate::game) fn mcpe_projectile_crosshair(&self) -> bool {\n"
    "        self.held()\n"
    "            .into_iter()\n"
    "            .chain(self.offhand.as_ref())\n"
    "            .any(|s| horizon_client_render::touch::projectile_crosshair(&s.item))\n"
    "    }\n\n"
    "    /// Zeryth H9: Starling's mobile_rocket_boost\n"
    "    /// (starling/mobile_controls/mod.rs:100-109): fall flying with a\n"
    "    /// firework rocket in hand.\n"
    "    fn mcpe_rocket_boost(&self) -> bool {\n"
    "        self.player.as_ref().is_some_and(|p| p.fall_flying)\n"
    "            && self\n"
    "                .held()\n"
    "                .into_iter()\n"
    "                .chain(self.offhand.as_ref())\n"
    "                .any(|s| &*s.item == \"minecraft:firework_rocket\")\n"
    "    }\n\n"
    "    /// Zeryth H9: Starling's mobile_hold_uses_item\n"
    "    /// (starling/mobile_controls/mod.rs:106-120): a long hold on the world\n"
    "    /// uses the held item instead of breaking (food, bow...). The offhand\n"
    "    /// counts only off a block; a shield never (its own button raises it);\n"
    "    /// a rocket boost counts. (Replaces C1's item_uses_on_tap test, which\n"
    "    /// is the short-tap set and inverted the long-press behaviour.)\n"
    "    pub(in crate::game) fn mcpe_hold_uses_item(&self) -> bool {\n"
    "        let uses = |stack: &horizon_client::items::ItemStack| {\n"
    "            !horizon_client_render::touch::item_uses_on_tap(&stack.item)\n"
    "                && self.blocks_attacks(stack).is_none()\n"
    "                && self\n"
    "                    .items()\n"
    "                    .get(&stack.item)\n"
    "                    .is_some_and(super::remote::item_has_use)\n"
    "        };\n"
    "        self.mcpe_rocket_boost()\n"
    "            || self.held().is_some_and(uses)\n"
    "            || (self.pick().is_none() && self.offhand.as_ref().is_some_and(uses))\n"
    "    }\n\n"
    "    /// Zeryth H9: Starling's touch_hides_crosshair\n"
    "    /// (starling/touch/mod.rs:604-703 + the ZL2 force-show): the tap\n"
    "    /// schemes hide the HUD crosshair while the in-engine MCPE touch\n"
    "    /// controls own play, except while a projectile item is held; the\n"
    "    /// launcher's overlay (marker) keeps it shown (mcpe_touch_active is\n"
    "    /// false there).\n"
    "    pub(in crate::game) fn touch_hides_crosshair(&self) -> bool {\n"
    "        cfg!(target_os = \"android\")\n"
    "            && self.mcpe_touch_active()\n"
    "            && !self.touch_controls.crosshair()\n"
    "            && !self.touch_controls.projectile_crosshair\n"
    "            && !self.touch_controls.editor_active()\n"
    "    }\n\n"
    "    /// Zeryth C5: the in-engine MCPE layout editor's entry points are\n",
    "pub(in crate::game) fn mcpe_mode_name(&self) -> &'static str {",
)
replace_once(
    pad_rs,
    "    /// Zeryth C1: route a world tap (`TouchControls::take_tap`) through the\n"
    "    /// mouse-click-in-world dispatch (`mouse_mapping` -> `play_mouse`): a tap\n"
    "    /// without a held use item is the attack button (left), with one the use\n"
    "    /// button (right), pressed and released once. Horizon aims world actions\n"
    "    /// along the crosshair; in the default Crosshair scheme TouchControls::aim\n"
    "    /// is (0.5, 0.5).\n"
    "    fn mcpe_dispatch_tap(&mut self, held_use: bool) {\n"
    "        let button = if held_use {\n"
    "            MouseButton::Right\n"
    "        } else {\n"
    "            MouseButton::Left\n"
    "        };\n"
    "        for pressed in [true, false] {\n"
    "            if let Err(error) = self.mouse_mapping(button, pressed, Source::Keyboard) {\n"
    "                log::warn!(\"Zeryth MCPE tap: {error}\");\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "    /// Zeryth C1/H9: a short world tap in the tap schemes, mirroring\n"
    "    /// Starling's mobile_controls/mod.rs:391-406: an entity under the tap\n"
    "    /// is attacked (left click); otherwise, unless the held item is a\n"
    "    /// hold-to-use one (food, bow...: a short tap does nothing there, the\n"
    "    /// long press uses it) and not a rocket boost, the tap is one key.use\n"
    "    /// press (right click: interact, place, use-on-tap items) at the tapped\n"
    "    /// point its click carries (section 21: `tap_click_point` -> the click\n"
    "    /// queue -> the one action consuming that click). The old C1/C2 mapping\n"
    "    /// sent left click for every non-bucket item (breaking blocks instead\n"
    "    /// of interacting).\n"
    "    fn mcpe_dispatch_tap(&mut self, held_use: bool) {\n"
    "        if held_use {\n"
    "            return;\n"
    "        }\n"
    "        let button = if self.using.is_none() && self.pick_entity_hit().is_some() {\n"
    "            MouseButton::Left\n"
    "        } else if self.mcpe_rocket_boost() {\n"
    "            return;\n"
    "        } else {\n"
    "            MouseButton::Right\n"
    "        };\n"
    "        for pressed in [true, false] {\n"
    "            if let Err(error) = self.mouse_mapping(button, pressed, Source::Keyboard) {\n"
    "                log::warn!(\"Zeryth MCPE tap: {error}\");\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "Zeryth C1/H9: a short world tap in the tap schemes",
)
replace_once(
    pad_rs,
    "            let mut touch = self.touch_controls.poll_state();\n",
    "            let mut touch = self.touch_controls.poll_state();\n"
    "            // Zeryth H9: log long-press (hold) start/end transitions (first 5).\n"
    "            let holding = self.touch_controls.holding;\n"
    "            if holding != self.zeryth_touch_holding {\n"
    "                self.zeryth_touch_holding = holding;\n"
    "                crate::android_main::mcpe_log_tap_hold(holding, self.touch_controls.aim);\n"
    "            }\n",
    "crate::android_main::mcpe_log_tap_hold(holding, self.touch_controls.aim);",
)
replace_once(
    pad_rs,
    "            self.touch_controls.clear();\n"
    "            (self.touch_controls.key_events(), None, None, [false; 4])\n",
    "            self.touch_controls.clear();\n"
    "            self.zeryth_touch_holding = false;\n"
    "            (self.touch_controls.key_events(), None, None, [false; 4])\n",
    "self.zeryth_touch_holding = false;",
)
replace_once(
    pad_rs,
    "        // Zeryth C1/C2/H15: touch tokens (custom buttons, offhand swap), a\n"
    "        // short world tap and the icon buttons go through the physical-input\n"
    "        // mapping dispatch after the state is committed. A tap carries its own\n"
    "        // surface point into the click it queues, so it needs no shared slot.\n"
    "        self.mcpe_dispatch_touch_tokens(touch_keys);\n"
    "        if let Some(held_use) = touch_tap {\n"
    "            let aim = if self.touch_controls.crosshair() {\n"
    "                None\n"
    "            } else {\n"
    "                touch_aim\n"
    "            };\n"
    "            self.mcpe_dispatch_tap(held_use, aim);\n"
    "        }\n",
    "        // Zeryth C1/C2/H9/H15: touch tokens (custom buttons, offhand swap), a\n"
    "        // short world tap or a long-press hold go through the physical-input\n"
    "        // mapping dispatch after the state is committed (Starling\n"
    "        // mobile_controls/mod.rs:375-406: `touch_aim` from `controls.aim` goes\n"
    "        // in before the click, `take_tap` after). The tap's own surface point\n"
    "        // rides the click it queues.\n"
    "        self.mcpe_dispatch_touch_tokens(touch_keys);\n"
    "        let tap_scheme = !self.touch_controls.crosshair();\n"
    "        if let Some(held_use) = touch_tap {\n"
    "            // Zeryth H9: the single tap press, at the tapped point.\n"
    "            let aim = if tap_scheme { touch_aim } else { None };\n"
    "            if let Some(point) = aim {\n"
    "                crate::android_main::mcpe_log_tap_aim(point, self.mcpe_mode_name());\n"
    "            }\n"
    "            self.mcpe_dispatch_tap(held_use, aim);\n"
    "        } else if tap_scheme && self.touch_controls.holding {\n"
    "            // Zeryth H9: a long press (poll_state's committed look finger,\n"
    "            // which also raises the use/attack trigger) aims at the held point\n"
    "            // for as long as the finger stays down: the touch engine keeps\n"
    "            // that aim for held actions and visuals, independently of any\n"
    "            // queued click (Starling touch_aim_point = controls.aim).\n"
    "            if let Some(point) = touch_aim {\n"
    "                crate::android_main::mcpe_log_tap_aim(point, self.mcpe_mode_name());\n"
    "            }\n"
    "        }\n",
    "let tap_scheme = !self.touch_controls.crosshair();",
)
replace_once(
    pad_rs,
    "        if self.input_source.is_some()\n"
    "            || (!self.settings.controller.enabled && !self.touch_play_active())\n"
    "        {\n"
    "            let _ = self.touch_poll_state();\n"
    "            self.pad_output_off();\n",
    "        // Zeryth H9: the in-engine MCPE touch state rides this same pad merge,\n"
    "        // so the hardware-off return must not skip it while touch controls\n"
    "        // (or the overlay's playing state / the editor) are active.\n"
    "        let hardware_off = self.input_source.is_some()\n"
    "            || (!self.settings.controller.enabled && !self.touch_play_active());\n"
    "        if hardware_off\n"
    "            && !self.mcpe_touch_active()\n"
    "            && !self.zeryth_marker_playing()\n"
    "            && !self.touch_controls.editor_active()\n"
    "        {\n"
    "            let _ = self.touch_poll_state();\n"
    "            self.pad_output_off();\n",
    "let hardware_off = self.input_source.is_some()",
)
# Zeryth C1 touch-clear fix: the hardware-off early return skips the normal touch branch's
# `clear()` when out of play. On MCPE controls the Pause button is
# `Button::Start`; its finger stayed in TouchControls (and the press stayed
# latched) while the pause menu was open, so after Resume the button had no
# fresh down edge and worked only once. Release touch controls and flush their
# key releases on this early return too.
replace_once(
    pad_rs,
    "        {\n"
    "            let _ = self.touch_poll_state();\n"
    "            self.pad_output_off();\n"
    "            self.pad_cancel_inputs(event_loop);\n"
    "            // The radial menu closed with the pad: its overlay fades out, as for a cancel.\n",
    "        {\n"
    "            // Zeryth C1 touch-clear fix: leaving play (pause/menus/overlay) must release the\n"
    "            // MCPE touch controls even with controller hardware off; this early\n"
    "            // return used to skip the touch branch's clear(), leaving a pause\n"
    "            // finger's Button::Start latched across Resume. Flush queued key\n"
    "            // releases too.\n"
    "            self.touch_controls.clear();\n"
    "            self.zeryth_touch_holding = false;\n"
    "            let touch_keys = self.touch_controls.key_events();\n"
    "            let _ = self.touch_poll_state();\n"
    "            self.pad_output_off();\n"
    "            self.pad_cancel_inputs(event_loop);\n"
    "            self.mcpe_dispatch_touch_tokens(touch_keys);\n"
    "            // The radial menu closed with the pad: its overlay fades out, as for a cancel.\n",
    "self.zeryth_touch_holding = false;\n            let touch_keys = self.touch_controls.key_events();",
)
replace_once(
    pad_rs,
    "            _ if self.options.agent_session.is_some() || self.scripted_run() => None,\n",
    "            _ if hardware_off || self.options.agent_session.is_some() || self.scripted_run() => None,\n",
    "_ if hardware_off || self.options.agent_session.is_some()",
)
replace_once(
    pad_rs,
    "        if !self.settings.controller.enabled && !self.touch_play_active() {\n"
    "            return None;\n",
    "        // Zeryth H9: the touch stick drives the player even with controllers off.\n"
    "        if !self.settings.controller.enabled\n"
    "            && !self.touch_play_active()\n"
    "            && !self.mcpe_touch_active()\n"
    "            && !self.zeryth_marker_playing()\n"
    "        {\n"
    "            return None;\n",
    "the touch stick drives the player even with controllers off.\n        if !self.settings.controller.enabled",
)
replace_once(
    pad_rs,
    "        let settings = &self.settings.controller;\n"
    "        let axes = self.pad.state.right;\n"
    "        if !settings.enabled\n"
    "            || self.pad_in_menu()\n",
    "        let settings = &self.settings.controller;\n"
    "        let axes = self.pad.state.right;\n"
    "        // Zeryth H9: the touch right-stick look works with controllers off too.\n"
    "        if (!settings.enabled && !self.mcpe_touch_active() && !self.zeryth_marker_playing())\n"
    "            || self.pad_in_menu()\n",
    "(!settings.enabled && !self.mcpe_touch_active() && !self.zeryth_marker_playing())\n            || self.pad_in_menu()\n            || self.player.is_none()",
)

# 15d. pad/mod.rs: the marker refresh is re-entrant (refresh-now for entry
# points), logs mcpe_active/overlay/mode, and the hub editor request refreshes
# the stat before deciding and logs both outcomes.
replace_once(
    pad_rs,
    "    pub(in crate::game) fn zeryth_overlay_refresh(&mut self) {\n"
    "        if self.zeryth_overlay_checked.elapsed() < Duration::from_secs(1) {\n"
    "            return;\n"
    "        }\n"
    "        self.zeryth_overlay_checked = Instant::now();\n"
    "        let present = crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "        if present != self.zeryth_overlay {\n"
    "            // Zeryth C4: edge-triggered bootlog (marker added/removed).\n"
    "            crate::android_main::bootlog(if present {\n"
    "                \"zeryth suppression on\"\n"
    "            } else {\n"
    "                \"zeryth suppression off\"\n"
    "            });\n"
    "        }\n"
    "        self.zeryth_overlay = present;\n"
    "        // Zeryth C4: single source of truth - the render touch gate mirrors\n"
    "        // the marker field (overlay present = launcher controls own touch).\n"
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "        // Zeryth C5: if the launcher's overlay becomes active while the\n"
    "        // in-engine layout editor is open, close and discard it (Starling has\n"
    "        // no such transition handling; the overlay panel would cover the\n"
    "        // editor and the C4 gate suppresses its hit tests).\n"
    "        if present && self.touch_controls.editor_active() {\n"
    "            self.touch_controls.cancel_editor_discard();\n"
    "            self.drain_editor_notices();\n"
    "        }\n"
    "    }\n",
    "    pub(in crate::game) fn zeryth_overlay_refresh(&mut self) {\n"
    "        if self.zeryth_overlay_checked.elapsed() < Duration::from_secs(1) {\n"
    "            return;\n"
    "        }\n"
    "        self.zeryth_overlay_refresh_now();\n"
    "    }\n\n"
    "    /// Zeryth H9: stat the marker now (no 1 s throttle) for entry points\n"
    "    /// that must see a scheme switch made a moment ago (the hub's Customize\n"
    "    /// Controls, the pause menu's Touch layout row).\n"
    "    pub(in crate::game) fn zeryth_overlay_refresh_now(&mut self) {\n"
    "        self.zeryth_overlay_checked = Instant::now();\n"
    "        let present = crate::android_main::zeryth_controls_present(&Self::game_dir());\n"
    "        if present != self.zeryth_overlay {\n"
    "            // Zeryth C4/H9: edge-triggered bootlog (marker added/removed),\n"
    "            // with the gate state and scheme for device diagnosis (the C4\n"
    "            // form was \"zeryth suppression on\" / \"zeryth suppression off\").\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"zeryth suppression {} mcpe_active={} overlay={} mode={}\",\n"
    "                if present { \"on\" } else { \"off\" },\n"
    "                self.mcpe_touch_active(),\n"
    "                present,\n"
    "                self.mcpe_mode_name(),\n"
    "            ));\n"
    "        }\n"
    "        self.zeryth_overlay = present;\n"
    "        // Zeryth C4: single source of truth - the render touch gate mirrors\n"
    "        // the marker field (overlay present = launcher controls own touch).\n"
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "        // Zeryth C5: if the launcher's overlay becomes active while the\n"
    "        // in-engine layout editor is open, close and discard it (Starling has\n"
    "        // no such transition handling; the overlay panel would cover the\n"
    "        // editor and the C4 gate suppresses its hit tests).\n"
    "        if present && self.touch_controls.editor_active() {\n"
    "            self.touch_controls.cancel_editor_discard();\n"
    "            self.drain_editor_notices();\n"
    "        }\n"
    "    }\n",
    "pub(in crate::game) fn zeryth_overlay_refresh_now(&mut self) {",
)
replace_once(
    pad_rs,
    "        if crate::android_main::zeryth_take_editor() {\n"
    "            // Zeryth C5: the hub's \"Customize Controls\" asks the engine to\n"
    "            // open the MCPE layout editor. Gated like the pause-menu entry\n"
    "            // (Android, launcher overlay not active).\n"
    "            if self.touch_editor_visible() && self.touch_controls.open_editor() {\n"
    "                self.capture(false);\n"
    "                crate::android_main::bootlog(\"mcpe editor opened (via hub)\");\n"
    "                crate::android_main::bootlog(\"mcpe editor opened via hub request\");\n"
    "            } else {\n"
    "                crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "            }\n"
    "        }\n",
    "        if crate::android_main::zeryth_take_editor() {\n"
    "            // Zeryth C5/H9: the hub's \"Customize Controls\" asks the engine\n"
    "            // to open the MCPE layout editor. Refresh the marker stat first\n"
    "            // so a scheme switch in the hub a moment ago (marker deleted)\n"
    "            // is seen; open only while the ZL2/ZL1 overlay is not active\n"
    "            // (the Kotlin side is JNI-only, mirroring\n"
    "            // StarlingActivity.requestHubEditor; ZL2's Customize is disabled\n"
    "            // in the hub by engineControlsEnabled).\n"
    "            self.zeryth_overlay_refresh_now();\n"
    "            if self.touch_editor_visible() && self.touch_controls.open_editor() {\n"
    "                self.capture(false);\n"
    "                crate::android_main::bootlog(\"customize: mcpe editor\");\n"
    "                crate::android_main::bootlog(\"mcpe editor opened (via hub)\");\n"
    "                crate::android_main::bootlog(\"mcpe editor opened via hub request\");\n"
    "            } else {\n"
    "                crate::android_main::bootlog(\"mcpe editor refused (overlay active)\");\n"
    "                crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "            }\n"
    "        }\n",
    "crate::android_main::bootlog(\"customize: mcpe editor\");",
)

# 15e. window_handler.rs: mcpe_active/overlay/mode transition bootlog next to
# the per-loop playing flag.
replace_once(
    wh_rs,
    "        crate::android_main::zeryth_set_playing(\n"
    "            self.title.is_none()\n"
    "                && !self.pause\n"
    "                && !self.pad_in_menu()\n"
    "                && self.screen == Screen::Playing,\n"
    "        );\n"
    "        self.input_frame();\n",
    "        crate::android_main::zeryth_set_playing(\n"
    "            self.title.is_none()\n"
    "                && !self.pause\n"
    "                && !self.pad_in_menu()\n"
    "                && self.screen == Screen::Playing,\n"
    "        );\n"
    "        // Zeryth H9: log the mcpe_active gate's transitions with the overlay\n"
    "        // state and scheme.\n"
    "        let mcpe_active = self.mcpe_touch_active();\n"
    "        if mcpe_active != self.zeryth_mcpe_active {\n"
    "            self.zeryth_mcpe_active = mcpe_active;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"mcpe_active={} overlay={} mode={}\",\n"
    "                mcpe_active,\n"
    "                self.zeryth_overlay,\n"
    "                self.mcpe_mode_name(),\n"
    "            ));\n"
    "        }\n"
    "        self.input_frame();\n",
    "let mcpe_active = self.mcpe_touch_active();",
)

# 15g. hud.rs: crosshair hidden in the tap schemes while MCPE touch owns play.
hud_rs = CLIENT / "src" / "game" / "interface" / "hud.rs"
replace_once(
    hud_rs,
    "            if self.camera_type.is_first_person()\n"
    "                && (!spectator || self.spectator_crosshair())\n"
    "                && !self.debug_crosshair()\n"
    "                && !self.overlay_holds_view()\n"
    "            {\n",
    "            // Zeryth H9: the tap schemes hide the crosshair while the\n"
    "            // in-engine MCPE controls own play (Starling's\n"
    "            // touch_hides_crosshair; the overlay keeps it shown).\n"
    "            if self.camera_type.is_first_person()\n"
    "                && (!spectator || self.spectator_crosshair())\n"
    "                && !self.debug_crosshair()\n"
    "                && !self.overlay_holds_view()\n"
    "                && !self.touch_hides_crosshair()\n"
    "            {\n",
    "&& !self.touch_hides_crosshair()",
)

# 15i. options_ui.rs: the Touch Controls page shows a ZL2-overlay banner and no
# rows while the overlay is active (Starling's hub disables engine controls
# there; the engine's own page has no such gate in Starling, so this notes the
# state instead of editing a layout that is not playing).
opt_rs = CRATES / "horizon-client-ui" / "src" / "options_ui.rs"
replace_once(
    rows_rs,
    "            Page::Touch => {\n"
    "                let mut rows = vec![Row::Header(\"Movement & Look Sensitivity\")];\n"
    "                rows.push(Row::Big(Opt::TouchMode));\n",
    "            Page::Touch => {\n"
    "                if crate::touch::zeryth_controls() {\n"
    "                    // Zeryth H9: under the ZL2/ZL1 overlay the engine's MCPE\n"
    "                    // touch layout is not what plays (Starling's hub disables\n"
    "                    // the engine controls there): point at the hub instead.\n"
    "                    return vec![Row::Header(\n"
    "                        \"ZL2 overlay active - switch control style in Zeryth Hub\",\n"
    "                    )];\n"
    "                }\n"
    "                let mut rows = vec![Row::Header(\"Movement & Look Sensitivity\")];\n"
    "                rows.push(Row::Big(Opt::TouchMode));\n",
    "ZL2 overlay active - switch control style in Zeryth Hub",
)

# --- 16. H10a: Hub entry point (JNI openHub) + MCPE "..." drawer ---

# 16b. touch/layout.rs: the More control at the end of Control (default
# placement top-left, Starling's "..." spot), Settings::more_button (Starling's
# show_control_hub) and serde padding so a horizon-touch.json saved before the
# control (14 entries) still loads with More's default slot.
layout_rs = CRATES / "horizon-client-render" / "src" / "touch" / "layout.rs"
replace_once(
    layout_rs,
    "    Offhand,\n    Shield,\n}\n\n/// How many built-in controls a layout row holds.",
    "    Offhand,\n    Shield,\n    /// Zeryth H10a: the \"...\" drawer button, at the end so the saved\n"
    "    /// per-control arrays keep their existing indices.\n    More,\n}\n\n"
    "/// How many built-in controls a layout row holds.",
    "/// Zeryth H10a: the \"...\" drawer button",
)
replace_once(
    layout_rs,
    "    pub const ALL: [Self; 14] = [\n",
    "    pub const ALL: [Self; 15] = [\n",
    "[Self; 15]",
)
replace_once(
    layout_rs,
    "        Self::Offhand,\n        Self::Shield,\n    ];\n",
    "        Self::Offhand,\n        Self::Shield,\n        Self::More,\n    ];\n",
    "        Self::More,\n    ];\n",
)
replace_once(
    layout_rs,
    "            Self::Shield => \"Raise shield\",\n",
    "            Self::Shield => \"Raise shield\",\n"
    "            Self::More => \"More (...) drawer\",\n",
    "Self::More => \"More (...) drawer\",",
)
replace_once(
    layout_rs,
    "    pub offhand_button: bool,\n    pub shield_button: bool,\n",
    "    pub offhand_button: bool,\n    pub shield_button: bool,\n"
    "    /// Zeryth H10a: the \"...\" drawer button shows (Starling's\n"
    "    /// `show_control_hub`). The drawer holds Starling's utility keys.\n"
    "    pub more_button: bool,\n",
    "pub more_button: bool,",
)
replace_once(
    layout_rs,
    "    /// Per control: [`FOLLOW_SCHEME`], [`SHOWN`] or [`HIDDEN`].\n"
    "    pub button_visibility: [u8; CONTROLS],\n"
    "    /// One row of placements per [`Mode`], indexed by [`Control`].\n"
    "    pub layouts: [[Placement; CONTROLS]; 3],\n",
    "    /// Per control: [`FOLLOW_SCHEME`], [`SHOWN`] or [`HIDDEN`].\n"
    "    /// Zeryth H10a: de_button_visibility pads a saved file from before the\n"
    "    /// More control (14 entries) with its default slot.\n"
    "    #[serde(deserialize_with = \"de_button_visibility\")]\n"
    "    pub button_visibility: [u8; CONTROLS],\n"
    "    /// One row of placements per [`Mode`], indexed by [`Control`].\n"
    "    /// Zeryth H10a: de_layouts pads rows saved before the More control.\n"
    "    #[serde(deserialize_with = \"de_layouts\")]\n"
    "    pub layouts: [[Placement; CONTROLS]; 3],\n",
    "deserialize_with = \"de_button_visibility\"",
)
replace_once(
    layout_rs,
    "            Placement::new(0.92, 0.36, 0.12),   // Shield\n        ];\n",
    "            Placement::new(0.92, 0.36, 0.12),   // Shield\n"
    "            Placement::new(0.065, 0.055, 0.075), // More (Zeryth H10a drawer)\n"
    "        ];\n",
    "Placement::new(0.065, 0.055, 0.075), // More (Zeryth H10a drawer)",
)
replace_once(
    layout_rs,
    "            offhand_button: false,\n            shield_button: true,\n",
    "            offhand_button: false,\n            shield_button: true,\n            more_button: true,\n",
    "            more_button: true,\n",
)
replace_once(
    layout_rs,
    "            Control::Offhand => self.offhand_button,\n",
    "            Control::Offhand => self.offhand_button,\n            Control::More => self.more_button,\n",
    "Control::More => self.more_button,",
)
replace_once(
    layout_rs,
    "fn finite_or(value: f32, fallback: f32) -> f32 {\n"
    "    if value.is_finite() { value } else { fallback }\n"
    "}\n",
    "fn finite_or(value: f32, fallback: f32) -> f32 {\n"
    "    if value.is_finite() { value } else { fallback }\n"
    "}\n\n"
    "/// Zeryth H10a: old horizon-touch.json files predate the More control; pad\n"
    "/// the shorter array with FOLLOW_SCHEME so they still load.\n"
    "fn de_button_visibility<'de, D>(deserializer: D) -> Result<[u8; CONTROLS], D::Error>\n"
    "where\n"
    "    D: serde::Deserializer<'de>,\n"
    "{\n"
    "    let saved = Vec::<u8>::deserialize(deserializer)?;\n"
    "    let mut out = [FOLLOW_SCHEME; CONTROLS];\n"
    "    for (slot, value) in out.iter_mut().zip(saved) {\n"
    "        *slot = value;\n"
    "    }\n"
    "    Ok(out)\n"
    "}\n\n"
    "/// Zeryth H10a: old horizon-touch.json files predate the More control; keep\n"
    "/// their saved placements and give the new slot the default placement.\n"
    "fn de_layouts<'de, D>(deserializer: D) -> Result<[[Placement; CONTROLS]; 3], D::Error>\n"
    "where\n"
    "    D: serde::Deserializer<'de>,\n"
    "{\n"
    "    let saved = Vec::<Vec<Placement>>::deserialize(deserializer)?;\n"
    "    let mut out = Settings::default().layouts;\n"
    "    for (slot, row) in out.iter_mut().zip(saved) {\n"
    "        for (cell, placement) in slot.iter_mut().zip(row) {\n"
    "            *cell = placement;\n"
    "        }\n"
    "    }\n"
    "    Ok(out)\n"
    "}\n",
    "fn de_button_visibility<'de, D>(deserializer: D) -> Result<[u8; CONTROLS], D::Error>",
)

# 16c. touch.rs: the drawer module, its fields, the touch routing (editor
# first, then the open drawer, then custom buttons/controls/world), the More
# button's land() toggle, and clear() closing the drawer / releasing HoldF3.
touch_rs = CRATES / "horizon-client-render" / "src" / "touch.rs"
replace_once(
    touch_rs,
    "mod custom;\nmod draw;\nmod editor;\n",
    "mod custom;\nmod draw;\nmod drawer;\nmod editor;\n",
    "mod drawer;",
)
replace_once(
    touch_rs,
    "    pub force_crosshair: bool,\n",
    "    pub force_crosshair: bool,\n"
    "    /// Zeryth H10a: the MCPE \"...\" drawer is open (Starling's TouchUi\n"
    "    /// `expanded`): the utility strip and key grid show and take their taps.\n"
    "    pub drawer_expanded: bool,\n"
    "    /// Zeryth H10a: HoldF3 latch (Starling's `f3_latched`): F3 stays down.\n"
    "    pub f3_latched: bool,\n"
    "    /// Zeryth H10a: the drawer was just opened/closed (for the bootlog).\n"
    "    drawer_announce: Option<bool>,\n"
    "    /// Zeryth H10a: the last drawer action token (for the bootlog).\n"
    "    drawer_action: Option<&'static str>,\n",
    "/// Zeryth H10a: the MCPE \"...\" drawer is open",
)
replace_once(
    touch_rs,
    "                | Control::Settings\n                | Control::Perspective\n",
    "                | Control::Settings\n                | Control::Perspective\n"
    "                // Zeryth H10a: the \"...\" drawer is a shortcut too.\n"
    "                | Control::More\n",
    "// Zeryth H10a: the \"...\" drawer is a shortcut too.",
)
replace_once(
    touch_rs,
    "        if self.editor.is_some() {\n"
    "            self.edit_touch(id, point, started, ended);\n"
    "            return [0.0; 2];\n"
    "        }\n"
    "        if self.custom_update(id, point, started, ended) {\n",
    "        if self.editor.is_some() {\n"
    "            self.edit_touch(id, point, started, ended);\n"
    "            return [0.0; 2];\n"
    "        }\n"
    "        // Zeryth H10a: an open \"...\" drawer takes its own taps first\n"
    "        // (before the custom buttons, the controls and the world gestures).\n"
    "        if self.drawer_update(id, point, started, ended) {\n"
    "            return [0.0; 2];\n"
    "        }\n"
    "        if self.custom_update(id, point, started, ended) {\n",
    "if self.drawer_update(id, point, started, ended) {",
)
replace_once(
    touch_rs,
    "            Some(Control::Shield) => {\n"
    "                self.clicked = true;\n"
    "                self.pending.triggers[0] = 1.0;\n"
    "                Role::Shield\n"
    "            }\n",
    "            Some(Control::Shield) => {\n"
    "                self.clicked = true;\n"
    "                self.pending.triggers[0] = 1.0;\n"
    "                Role::Shield\n"
    "            }\n"
    "            Some(Control::More) => {\n"
    "                // Zeryth H10a: the \"...\" button opens or closes the drawer.\n"
    "                self.clicked = true;\n"
    "                self.drawer_expanded = !self.drawer_expanded;\n"
    "                self.drawer_announce = Some(self.drawer_expanded);\n"
    "                Role::Ignore\n"
    "            }\n",
    "self.drawer_announce = Some(self.drawer_expanded);",
)
replace_once(
    touch_rs,
    "        self.perspective_requested = false;\n"
    "        // Zeryth C5: an interrupted gesture drops its drag; the editor and\n",
    "        self.perspective_requested = false;\n"
    "        // Zeryth H10a: closing the controls closes the drawer and lets go\n"
    "        // of a latched HoldF3 (Starling closes its floating menu).\n"
    "        if self.drawer_expanded {\n"
    "            self.drawer_expanded = false;\n"
    "            self.drawer_announce = Some(false);\n"
    "        }\n"
    "        if self.f3_latched {\n"
    "            self.f3_latched = false;\n"
    "            self.key_events.push((\"key.keyboard.f3\".to_owned(), false));\n"
    "        }\n"
    "        // Zeryth C5: an interrupted gesture drops its drag; the editor and\n",
    "Zeryth H10a: closing the controls closes the drawer",
)

# 16d. touch/draw.rs: the More button's "..." label and drawing the open
# drawer over the controls (the draw() early returns keep it hidden under the
# editor and the ZL2/ZL1 overlay).
draw_rs = CRATES / "horizon-client-render" / "src" / "touch" / "draw.rs"
replace_once(
    draw_rs,
    "        Control::Inventory => return \"...\".to_owned(),\n",
    "        Control::Inventory => return \"...\".to_owned(),\n"
    "        // Zeryth H10a: the drawer toggle (Starling's \"...\" More button).\n"
    "        Control::More => return \"...\".to_owned(),\n",
    "Control::More => return \"...\".to_owned(),",
)
replace_once(
    draw_rs,
    "            if inner > 0.0 {\n"
    "                disc(b, a, center, inner, rgba(255, 255, 255, 90));\n"
    "                ring(b, a, center, inner, rgba(255, 255, 255, 220));\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "            if inner > 0.0 {\n"
    "                disc(b, a, center, inner, rgba(255, 255, 255, 90));\n"
    "                ring(b, a, center, inner, rgba(255, 255, 255, 220));\n"
    "            }\n"
    "        }\n"
    "        // Zeryth H10a: the expanded \"...\" drawer draws over the controls.\n"
    "        self.draw_drawer(b, a);\n"
    "    }\n",
    "self.draw_drawer(b, a);",
)

# 16e. touch/drawer.rs: the drawer itself (Starling's strip + key grid +
# HoldF3, mapped onto Horizon key tokens).
drawer_rs = CRATES / "horizon-client-render" / "src" / "touch" / "drawer.rs"
DRAWER_RS = '''// Zeryth H10a: the MCPE "..." drawer, ported from Starling's Android utility
// drawer (`sunrise-client/src/android_control_ui.rs`: `TouchUi::action` with
// `Action::More`, the F3/F5/Chat strip and the 4 x 7 `KEYS` grid at :960-1030,
// `TouchUi::draw` at :1069-1150; dispatched in
// `mobile_controls/mod.rs:2055-2110`). Starling draws it as a GUI-pixel strip
// at the top-left; here the strip and key grid are laid out from the More
// control's placement in surface fractions, so the layout editor can move the
// "..." button like any other control. Actions go out through the same
// `key_events` queue the MCPE buttons use (the game dispatches it with its key
// bindings).
use super::{Control, TouchControls, layout};
use crate::hud::{HudAtlas, HudBatch, rgba};

/// What a drawer button does.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum DrawerAction {
    /// A one-shot key press (press and release), as Starling's `Action::Key`.
    Key(&'static str),
    /// A debug combination: F3 held around the key (`Action::DebugCombo`).
    Combo(&'static str),
    /// Toggle F3 held (Starling's HoldF3 / `Action::LatchF3`).
    LatchF3,
}

/// Starling's strip beside "...": F3, F5, Chat (android_control_ui.rs:1006-1017).
/// Starling's "Keys" button opens its own built-in soft keyboard, which
/// Horizon does not have, so it is not drawn.
const STRIP: [(&str, DrawerAction); 3] = [
    ("F3", DrawerAction::Key("key.keyboard.f3")),
    ("F5", DrawerAction::Key("key.keyboard.f5")),
    ("Chat", DrawerAction::Key("key.keyboard.t")),
];

/// Starling's key grid (`KEYS`, 4 columns x 7 rows): labels and order verbatim,
/// each mapped to Horizon's key token (`keybinds::key_name`). Pick sends the
/// middle mouse button as Starling's `Action::Pick` does, and the F3+... entries
/// are Starling's `Action::DebugCombo`.
const KEYS: [(&str, DrawerAction); 28] = [
    ("F1", DrawerAction::Key("key.keyboard.f1")),
    ("F2", DrawerAction::Key("key.keyboard.f2")),
    ("F3", DrawerAction::Key("key.keyboard.f3")),
    ("F4", DrawerAction::Key("key.keyboard.f4")),
    ("F5", DrawerAction::Key("key.keyboard.f5")),
    ("F6", DrawerAction::Key("key.keyboard.f6")),
    ("F7", DrawerAction::Key("key.keyboard.f7")),
    ("F8", DrawerAction::Key("key.keyboard.f8")),
    ("F9", DrawerAction::Key("key.keyboard.f9")),
    ("F10", DrawerAction::Key("key.keyboard.f10")),
    ("F11", DrawerAction::Key("key.keyboard.f11")),
    ("F12", DrawerAction::Key("key.keyboard.f12")),
    ("Tab", DrawerAction::Key("key.keyboard.tab")),
    ("Swap", DrawerAction::Key("key.keyboard.f")),
    ("Drop", DrawerAction::Key("key.keyboard.q")),
    ("Adv", DrawerAction::Key("key.keyboard.l")),
    ("Chat", DrawerAction::Key("key.keyboard.t")),
    ("/", DrawerAction::Key("key.keyboard.slash")),
    ("Enter", DrawerAction::Key("key.keyboard.enter")),
    ("Esc", DrawerAction::Key("key.keyboard.escape")),
    ("Shift", DrawerAction::Key("key.keyboard.left.shift")),
    ("Ctrl", DrawerAction::Key("key.keyboard.left.control")),
    ("Inv", DrawerAction::Key("key.keyboard.e")),
    ("Pick", DrawerAction::Key("key.mouse.middle")),
    ("F3+B", DrawerAction::Combo("key.keyboard.b")),
    ("F3+G", DrawerAction::Combo("key.keyboard.g")),
    ("F3+A", DrawerAction::Combo("key.keyboard.a")),
    ("F3+T", DrawerAction::Combo("key.keyboard.t")),
];

/// The gap between drawer buttons, as a fraction of the More button's size.
const GAP: f32 = 0.25;

impl TouchControls {
    /// Zeryth H10a: every drawer button and the panel it covers, as
    /// `[x, y, w, h]` in surface fractions, laid out from the More button's
    /// placement and this surface's aspect.
    fn drawer_layout(&self) -> (Vec<([f32; 4], &'static str, DrawerAction)>, [f32; 4]) {
        let aspect = self.aspect();
        let [mx, my, mw, mh] = self.placement(Control::More).rect(aspect);
        let s = mh.max(0.04);
        let gap_x = GAP * s / aspect;
        let gap_y = GAP * s;
        let mut buttons: Vec<([f32; 4], &'static str, DrawerAction)> =
            Vec::with_capacity(STRIP.len() + KEYS.len() + 1);
        // Starling's expanded strip right of "...": F3, F5, Chat.
        let bar_w = 1.65 * s / aspect;
        let mut x = mx + mw + gap_x;
        for (label, action) in STRIP {
            let bx = x.min(1.0 - bar_w).max(0.0);
            buttons.push(([bx, my, bar_w, s], label, action));
            x += bar_w + gap_x;
        }
        // The key grid below: 4 columns x 7 rows in Starling's order.
        let cell_w = 2.4 * s / aspect;
        let row_y = my + s + gap_y;
        let rows = (KEYS.len() + 3) / 4;
        for (i, &(label, action)) in KEYS.iter().enumerate() {
            let col = i % 4;
            let row = i / 4;
            let bx = (mx + (col as f32) * (cell_w + gap_x))
                .min(1.0 - cell_w)
                .max(0.0);
            let by = (row_y + (row as f32) * (s + gap_y))
                .min(1.0 - s)
                .max(0.0);
            buttons.push(([bx, by, cell_w, s], label, action));
        }
        // The HoldF3 latch below the grid (Starling's "HoldF3"/"F3 ON").
        let latch_y = (row_y + rows as f32 * (s + gap_y))
            .min(1.0 - s)
            .max(0.0);
        buttons.push((
            [mx.min(1.0 - cell_w).max(0.0), latch_y, cell_w, s],
            if self.f3_latched { "F3 ON" } else { "HoldF3" },
            DrawerAction::LatchF3,
        ));
        let right = (mx + 4.0 * cell_w + 3.0 * gap_x).max(x - gap_x).min(1.0);
        let bottom = (latch_y + s + gap_y).min(1.0);
        let panel = [
            mx.max(0.0),
            my.max(0.0),
            (right - mx).max(0.0),
            (bottom - my).max(0.0),
        ];
        (buttons, panel)
    }

    /// Zeryth H10a: the drawer's part of `update()`. A touch down on the open
    /// drawer's panel is consumed here: a button runs its action, a gap is
    /// swallowed (Starling's `action()` returns None inside its grid); the
    /// More button itself stays a control so it still toggles the drawer.
    pub(super) fn drawer_update(
        &mut self,
        id: u64,
        point: [f32; 2],
        started: bool,
        ended: bool,
    ) -> bool {
        // Zeryth H11: while the launcher's overlay owns controls no engine
        // MCPE UI may swallow its touches (a drawer left open across a scheme
        // switch must never eat ZL2 touches).
        if super::zeryth_controls() {
            return false;
        }
        if !self.drawer_expanded || !started {
            return false;
        }
        let aspect = self.aspect();
        let more = self.placement(Control::More).rect(aspect);
        if layout::contains(more, point) {
            return false;
        }
        let (buttons, panel) = self.drawer_layout();
        if !layout::contains(panel, point) {
            return false;
        }
        self.ignore(id);
        if ended {
            self.fingers.remove(&id);
        }
        for (rect, _, action) in buttons {
            if layout::contains(rect, point) {
                self.run_drawer_action(action);
                break;
            }
        }
        true
    }

    /// Zeryth H10a: queue a drawer button's action through the same `key_events`
    /// queue the MCPE controls use (the game dispatches it with its key
    /// bindings), and remember the token for the first-action bootlog.
    fn run_drawer_action(&mut self, action: DrawerAction) {
        self.clicked = true;
        self.drawer_action = Some(match action {
            DrawerAction::Key(token) => {
                self.key_events.push((token.to_owned(), true));
                self.key_events.push((token.to_owned(), false));
                token
            }
            DrawerAction::Combo(token) => {
                // One event; the game's MCPE dispatch holds F3 around it.
                self.key_events.push((format!("debug:{token}"), true));
                token
            }
            DrawerAction::LatchF3 => {
                self.f3_latched = !self.f3_latched;
                self.key_events
                    .push(("key.keyboard.f3".to_owned(), self.f3_latched));
                if self.f3_latched {
                    "f3 latch on"
                } else {
                    "f3 latch off"
                }
            }
        });
    }

    /// Zeryth H10a: the last drawer action's token, for the first-action bootlog.
    pub fn take_drawer_action(&mut self) -> Option<&'static str> {
        self.drawer_action.take()
    }

    /// Zeryth H10a: the drawer was opened (`Some(true)`) or closed (`Some(false)`).
    pub fn take_drawer_change(&mut self) -> Option<bool> {
        self.drawer_announce.take()
    }

    /// Zeryth H11: close the drawer and release a latched HoldF3 (scheme
    /// switches and the launcher overlay taking over; Starling closes its
    /// menu on the same transitions).
    pub fn close_drawer(&mut self) {
        if self.drawer_expanded {
            self.drawer_expanded = false;
            self.drawer_announce = Some(false);
        }
        if self.f3_latched {
            self.f3_latched = false;
            self.key_events.push(("key.keyboard.f3".to_owned(), false));
        }
    }

    /// Zeryth H10a: draw the open drawer (strip, key grid, HoldF3) over the
    /// controls. The More button itself is an ordinary control.
    pub(super) fn draw_drawer(&self, b: &mut HudBatch, a: &HudAtlas) {
        if !self.drawer_expanded {
            return;
        }
        let (buttons, panel) = self.drawer_layout();
        let (width, height) = (b.width, b.height);
        b.fill(
            a,
            panel[0] * width,
            panel[1] * height,
            panel[2] * width,
            panel[3] * height,
            rgba(16, 18, 24, 150),
        );
        for (rect, label, action) in buttons {
            let bounds = [
                rect[0] * width,
                rect[1] * height,
                rect[2] * width,
                rect[3] * height,
            ];
            let pressed = matches!(action, DrawerAction::LatchF3) && self.f3_latched;
            super::draw::button(b, a, bounds, label, pressed, rgba(255, 255, 255, 215));
        }
    }
}
'''
if drawer_rs.is_file() and drawer_rs.read_text(encoding="utf-8") == DRAWER_RS:
    print(f"patch: {drawer_rs.relative_to(ROOT)}: already present")
else:
    drawer_rs.write_text(DRAWER_RS, encoding="utf-8")
    print(f"patch: {drawer_rs.relative_to(ROOT)}: written")

# 16f. pad/mod.rs: the hub request drain (logs the source, calls the JNI
# opener), the drawer's debug combos / raw mouse buttons / debug_key in the
# MCPE token dispatch, and the drawer's open/close + action bootlogs.
pad_rs = CLIENT / "src" / "game" / "interface" / "pad" / "mod.rs"
replace_once(
    pad_rs,
    "            } else {\n"
    "                crate::android_main::bootlog(\"mcpe editor refused (overlay active)\");\n"
    "                crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "            }\n"
    "        }\n"
    "        let window_id = self\n",
    "            } else {\n"
    "                crate::android_main::bootlog(\"mcpe editor refused (overlay active)\");\n"
    "                crate::android_main::bootlog(\"zeryth jni hub editor requested\");\n"
    "            }\n"
    "        }\n"
    "        // Zeryth H10a: the engine's request to open the launcher's Zeryth Hub\n"
    "        // overlay (the pause menu's Zeryth Hub row; the ZL2 overlay opens its\n"
    "        // own in-overlay hub, and Starling has no hub button in the \"...\"\n"
    "        // drawer either). Logs the source and hands it to the cdylib's JNI\n"
    "        // opener (HorizonActivity.openHubFromNative), which bootlogs the\n"
    "        // result (\"hub jni open result ok|err ...\").\n"
    "        let hub = crate::android_main::zeryth_take_hub();\n"
    "        if hub != 0 {\n"
    "            let source = if hub == 2 { \"drawer\" } else { \"pause\" };\n"
    "            crate::android_main::bootlog(&format!(\"hub open requested via {source}\"));\n"
    "            crate::android_main::zeryth_open_hub(source);\n"
    "        }\n"
    "        let window_id = self\n",
    "hub open requested via {source}",
)
replace_once(
    pad_rs,
    "        ) = if self.mcpe_touch_active()\n"
    "            || self.zeryth_marker_playing()\n"
    "            || self.touch_controls.editor_active()\n"
    "        {\n"
    "            let mut touch = self.touch_controls.poll_state();\n",
    "        ) = if self.mcpe_touch_active()\n"
    "            || self.zeryth_marker_playing()\n"
    "            || self.touch_controls.editor_active()\n"
    "        {\n"
    "            // Zeryth H10a: the \"...\" drawer's open/close and first action.\n"
    "            if let Some(open) = self.touch_controls.take_drawer_change() {\n"
    "                crate::android_main::bootlog(if open {\n"
    "                    \"mcpe drawer opened\"\n"
    "                } else {\n"
    "                    \"mcpe drawer closed\"\n"
    "                });\n"
    "            }\n"
    "            if let Some(token) = self.touch_controls.take_drawer_action() {\n"
    "                crate::android_main::mcpe_log_drawer_action(token);\n"
    "            }\n"
    "            let mut touch = self.touch_controls.poll_state();\n",
    "crate::android_main::mcpe_log_drawer_action(token);",
)
replace_once(
    pad_rs,
    "    fn mcpe_dispatch_touch_tokens(&mut self, tokens: Vec<(String, bool)>) {\n"
    "        for (token, down) in tokens {\n"
    "            if let Some(mapping) = token.strip_prefix(\"action:\") {\n"
    "                let default = horizon_client::keybinds::KeyBinds::default_of(mapping);\n"
    "                if let Some(key) = horizon_client::keybinds::key_code(default) {\n"
    "                    if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                        log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                    }\n"
    "                } else if let Some(button) =\n"
    "                    horizon_client::keybinds::mouse_button(default)\n"
    "                {\n"
    "                    if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {\n"
    "                        log::warn!(\"Zeryth MCPE mouse {token}: {error}\");\n"
    "                    }\n"
    "                }\n"
    "            } else if let Some(key) = horizon_client::keybinds::key_code(&token) {\n"
    "                if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                    log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "    fn mcpe_dispatch_touch_tokens(&mut self, tokens: Vec<(String, bool)>) {\n"
    "        for (token, down) in tokens {\n"
    "            // Zeryth H10a: a debug combination from the \"...\" drawer: F3\n"
    "            // held around the key, as Starling's Action::DebugCombo does.\n"
    "            if let Some(name) = token.strip_prefix(\"debug:\") {\n"
    "                if !down {\n"
    "                    continue;\n"
    "                }\n"
    "                if let Some(key) = horizon_client::keybinds::key_code(name) {\n"
    "                    let held = self.debug_keys.modifier_down;\n"
    "                    if !held {\n"
    "                        self.debug_key(KeyCode::F3, horizon_client::debug_keys::KeyAction::Press);\n"
    "                    }\n"
    "                    self.debug_key(key, horizon_client::debug_keys::KeyAction::Press);\n"
    "                    self.debug_key(key, horizon_client::debug_keys::KeyAction::Release);\n"
    "                    if !held {\n"
    "                        self.debug_key(KeyCode::F3, horizon_client::debug_keys::KeyAction::Release);\n"
    "                    }\n"
    "                }\n"
    "                continue;\n"
    "            }\n"
    "            let action = if down {\n"
    "                horizon_client::debug_keys::KeyAction::Press\n"
    "            } else {\n"
    "                horizon_client::debug_keys::KeyAction::Release\n"
    "            };\n"
    "            if let Some(mapping) = token.strip_prefix(\"action:\") {\n"
    "                let default = horizon_client::keybinds::KeyBinds::default_of(mapping);\n"
    "                if let Some(key) = horizon_client::keybinds::key_code(default) {\n"
    "                    if self.debug_key(key, action) {\n"
    "                        continue;\n"
    "                    }\n"
    "                    if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                        log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                    }\n"
    "                } else if let Some(button) =\n"
    "                    horizon_client::keybinds::mouse_button(default)\n"
    "                {\n"
    "                    if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {\n"
    "                        log::warn!(\"Zeryth MCPE mouse {token}: {error}\");\n"
    "                    }\n"
    "                }\n"
    "            } else if let Some(key) = horizon_client::keybinds::key_code(&token) {\n"
    "                if self.debug_key(key, action) {\n"
    "                    continue;\n"
    "                }\n"
    "                if let Err(error) = self.mapped_key_event(key, down, false) {\n"
    "                    log::warn!(\"Zeryth MCPE key {token}: {error}\");\n"
    "                }\n"
    "            } else if let Some(button) = horizon_client::keybinds::mouse_button(&token) {\n"
    "                // Zeryth H10a: the drawer's Pick button sends mouse.middle.\n"
    "                if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {\n"
    "                    log::warn!(\"Zeryth MCPE mouse {token}: {error}\");\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "Zeryth H10a: a debug combination from the",
)


# --- 17. H10b: hub touch-settings entry + instant scheme switch --------------
# 17a. pad/mod.rs: the hub's touch-settings JNI flag opens the engine's
# Page::Touch options page, and a touch reload also re-stats the control-style
# marker so the hub's scheme picker takes effect on the next frame.
replace_once(
    pad_rs,
    "        if crate::android_main::zeryth_take_touch_reload() {\n"
    "            let fresh =\n"
    "                horizon_client_render::touch::Settings::load(&Self::touch_settings_path());\n"
    "            self.touch_settings = fresh.clone();\n"
    "            self.touch_controls.settings = fresh;\n"
    "            self.touch_controls.clear();\n"
    "            crate::android_main::zeryth_clear_held();\n"
    "            crate::android_main::bootlog(\"zeryth touch reload applied\");\n"
    "        }\n",
    "        if crate::android_main::zeryth_take_touch_reload() {\n"
    "            // Zeryth H10b: a reload also re-stats the control-style marker,\n"
    "            // so the hub's scheme picker takes effect on the next frame\n"
    "            // (the hub writes/deletes zeryth-controls.json then reloads).\n"
    "            self.zeryth_overlay_refresh_now();\n"
    "            let fresh =\n"
    "                horizon_client_render::touch::Settings::load(&Self::touch_settings_path());\n"
    "            self.touch_settings = fresh.clone();\n"
    "            self.touch_controls.settings = fresh;\n"
    "            self.touch_controls.clear();\n"
    "            crate::android_main::zeryth_clear_held();\n"
    "            crate::android_main::bootlog(\"zeryth touch reload applied\");\n"
    "        }\n",
    "Zeryth H10b: a reload also re-stats the control-style marker",
)
replace_once(
    pad_rs,
    "        let hub = crate::android_main::zeryth_take_hub();\n"
    "        if hub != 0 {\n"
    "            let source = if hub == 2 { \"drawer\" } else { \"pause\" };\n"
    "            crate::android_main::bootlog(&format!(\"hub open requested via {source}\"));\n"
    "            crate::android_main::zeryth_open_hub(source);\n"
    "        }\n",
    "        let hub = crate::android_main::zeryth_take_hub();\n"
    "        if hub != 0 {\n"
    "            let source = if hub == 2 { \"drawer\" } else { \"pause\" };\n"
    "            crate::android_main::bootlog(&format!(\"hub open requested via {source}\"));\n"
    "            crate::android_main::zeryth_open_hub(source);\n"
    "        }\n"
    "        // Zeryth H10b: the hub's \"Engine Touch Settings\" entry opens the\n"
    "        // engine's own Touch Controls options page (Page::Touch: the C2 page\n"
    "        // editing horizon-touch.json with the engine's full option set).\n"
    "        if crate::android_main::zeryth_take_touch_settings() {\n"
    "            crate::android_main::bootlog(\"hub touch settings requested\");\n"
    "            self.zeryth_overlay_refresh_now();\n"
    "            self.capture(false);\n"
    "            self.open_options_at(false, horizon_client::options_ui::Page::Touch);\n"
    "            crate::android_main::bootlog(\"touch page opened via hub\");\n"
    "        }\n",
    "touch page opened via hub",
)


# --- 18. H11: touch routing fixes, ZL2 crosshair semantics, ball FPS, bootlogs ---
# 18a. loading_screen.rs: the active Android event handler must let the engine's
# touch editor own touches (C5's window_handler hook was only on the unused-by-
# Android Game ApplicationHandler; pause-open editors got H7 synthesis instead,
# could not be dismissed and then swallowed all in-world touches).
replace_once(
    ls_rs,
    "            let mcpe = match self {\n"
    "                App::Ready(game) => {\n"
    "                    let game = game.game();\n"
    "                    game.zeryth_overlay_refresh();\n"
    "                    game.mcpe_touch_active()\n"
    "                }\n"
    "                App::Loading(_) => false,\n"
    "            };\n"
    "            if !mcpe {\n",
    "            // Zeryth H11: the engine's touch editor owns every touch while\n"
    "            // open (it may be opened from the pause menu or the hub over\n"
    "            // pause, where mcpe_touch_active() is false), so H7 synthesis\n"
    "            // must not take them first; Game's Touch block routes them to\n"
    "            // edit_touch (mirrors window_handler.rs's Game-level hook).\n"
    "            let (mcpe, editor) = match self {\n"
    "                App::Ready(game) => {\n"
    "                    let game = game.game();\n"
    "                    game.zeryth_overlay_refresh();\n"
    "                    (game.mcpe_touch_active(), game.touch_controls.editor_active())\n"
    "                }\n"
    "                App::Loading(_) => (false, false),\n"
    "            };\n"
    "            if !mcpe && !editor {\n",
    "Zeryth H11: the engine's touch editor owns every touch while",
)

# 18b. game.rs: fields for the touch-route bootlog and the Android ball FPS window.
replace_once(
    game_rs,
    "    fps_frames: u64,\n"
    "    fps_at: Instant,\n",
    "    fps_frames: u64,\n"
    "    fps_at: Instant,\n"
    "    /// Zeryth H11: the launcher ball's 1 s frame window (window_handler::idle).\n"
    "    zeryth_fps_frames: u64,\n"
    "    zeryth_fps_at: std::time::Instant,\n",
    "zeryth_fps_frames: u64,",
)
replace_once(
    game_init_rs,
    "            fps_frames: 0,\n"
    "            fps_at: now,\n",
    "            fps_frames: 0,\n"
    "            fps_at: now,\n"
    "            zeryth_fps_frames: 0,\n"
    "            zeryth_fps_at: now,\n",
    "zeryth_fps_frames: 0,",
)
replace_once(
    game_rs,
    "    zeryth_mcpe_active: bool,\n"
    "    zeryth_touch_holding: bool,\n",
    "    zeryth_mcpe_active: bool,\n"
    "    zeryth_touch_holding: bool,\n"
    "    /// Zeryth H11: last logged touch-route bitmask (mcpe/overlay/drawer/editor).\n"
    "    zeryth_route_bits: u8,\n",
    "zeryth_route_bits: u8,",
)
replace_once(
    game_init_rs,
    "            zeryth_mcpe_active: false,\n"
    "            zeryth_touch_holding: false,\n",
    "            zeryth_mcpe_active: false,\n"
    "            zeryth_touch_holding: false,\n"
    "            zeryth_route_bits: 0,\n",
    "            zeryth_route_bits: 0,",
)

# 18c. window_handler.rs idle(): Android ball FPS window + touch route flip log.
replace_once(
    wh_rs,
    "        // Zeryth C1: refresh the control-style marker stat (<= once a second).\n"
    "        self.zeryth_overlay_refresh();\n",
    "        // Zeryth C1: refresh the control-style marker stat (<= once a second).\n"
    "        self.zeryth_overlay_refresh();\n"
    "        // Zeryth H11: an engine-owned 1 s frame window for the launcher's\n"
    "        // ball FPS (idle runs once per loop pass; independent of the render\n"
    "        // path's rolling fps and of any debug-HUD setting). Stored in the\n"
    "        // same atomic nativeGetZerythFps reads; the first nonzero store is\n"
    "        // bootlogged (\"zeryth fps first=<n>\").\n"
    "        if cfg!(target_os = \"android\") {\n"
    "            self.zeryth_fps_frames += 1;\n"
    "            let fps_elapsed = self.zeryth_fps_at.elapsed();\n"
    "            if fps_elapsed >= Duration::from_secs(1) {\n"
    "                let fps =\n"
    "                    (self.zeryth_fps_frames as f32 / fps_elapsed.as_secs_f32()).round() as i32;\n"
    "                self.zeryth_fps_frames = 0;\n"
    "                self.zeryth_fps_at = Instant::now();\n"
    "                if fps > 0 {\n"
    "                    crate::android_main::zeryth_set_fps(fps);\n"
    "                }\n"
    "            }\n"
    "        }\n",
    "Zeryth H11: an engine-owned 1 s frame window",
)
replace_once(
    wh_rs,
    "        let mcpe_active = self.mcpe_touch_active();\n"
    "        if mcpe_active != self.zeryth_mcpe_active {\n"
    "            self.zeryth_mcpe_active = mcpe_active;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"mcpe_active={} overlay={} mode={}\",\n"
    "                mcpe_active,\n"
    "                self.zeryth_overlay,\n"
    "                self.mcpe_mode_name(),\n"
    "            ));\n"
    "        }\n",
    "        let mcpe_active = self.mcpe_touch_active();\n"
    "        if mcpe_active != self.zeryth_mcpe_active {\n"
    "            self.zeryth_mcpe_active = mcpe_active;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"mcpe_active={} overlay={} mode={}\",\n"
    "                mcpe_active,\n"
    "                self.zeryth_overlay,\n"
    "                self.mcpe_mode_name(),\n"
    "            ));\n"
    "        }\n"
    "        // Zeryth H11: log the touch routing state (which consumer owns\n"
    "        // touches: MCPE controls, launcher overlay, \"...\" drawer, editor)\n"
    "        // on any flip, so a dead-touch device log names the gate that moved.\n"
    "        let overlay = self.zeryth_overlay;\n"
    "        let drawer = self.touch_controls.drawer_expanded;\n"
    "        let editor = self.touch_controls.editor_active();\n"
    "        let route_bits = u8::from(mcpe_active)\n"
    "            | (u8::from(overlay) << 1)\n"
    "            | (u8::from(drawer) << 2)\n"
    "            | (u8::from(editor) << 3);\n"
    "        if route_bits != self.zeryth_route_bits {\n"
    "            self.zeryth_route_bits = route_bits;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"touch route mcpe_active={mcpe_active} overlay={overlay} drawer={drawer} editor={editor}\"\n"
    "            ));\n"
    "        }\n",
    "touch route mcpe_active={mcpe_active} overlay={overlay} drawer={drawer} editor={editor}",
)

# 18d. pad/mod.rs: overlay forces the crosshair scheme (Starling's ZL2
# `settings.mode = Crosshair` under zeryth_controls) and closes a stale drawer;
# look application bootlog.
replace_once(
    pad_rs,
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "        // Zeryth C5: if the launcher's overlay becomes active while the\n",
    "        horizon_client_render::touch::set_zeryth_controls(present);\n"
    "        // Zeryth H11: while the launcher overlay owns controls the engine's\n"
    "        // touch state matches Starling's ZL2: touches aim at the crosshair and\n"
    "        // no MCPE tap/hold dispatch runs from overlay touches (Starling\n"
    "        // forces settings.mode = Crosshair under zeryth_controls), and any\n"
    "        // open \"...\" drawer closes so it cannot swallow overlay touches.\n"
    "        self.touch_controls.force_crosshair = present;\n"
    "        if present {\n"
    "            self.touch_controls.close_drawer();\n"
    "            // Zeryth H15: overlay touches never queue MCPE clicks, so any\n"
    "            // tap click still queued is dropped with its point.\n"
    "            self.hand_input.attack.clear();\n"
    "            self.hand_input.use_item.clear();\n"
    "            if let Some(remote) = self.remote.as_mut() {\n"
    "                drop(remote.input.take_queued());\n"
    "            }\n"
    "        }\n"
    "        // Zeryth C5: if the launcher's overlay becomes active while the\n",
    "Zeryth H11: while the launcher overlay owns controls the engine's",
)
replace_once(
    pad_rs,
    "        self.mouse\n"
    "            .add_motion(f64::from(turn[0]) / 0.15, f64::from(turn[1]) / 0.15);\n"
    "    }\n",
    "        self.mouse\n"
    "            .add_motion(f64::from(turn[0]) / 0.15, f64::from(turn[1]) / 0.15);\n"
    "        // Zeryth H11: a look delta reached the camera (first-time bootlog).\n"
    "        crate::android_main::zeryth_log_look_applied();\n"
    "    }\n",
    "crate::android_main::zeryth_log_look_applied();",
)


# --- 19. H13: Starling visual parity for MCPE controls (visibility, icons, Back, tap aim) ---
# 19a. layout.rs: Attack/Use exist only in crosshair schemes even when a saved
# button_visibility override says SHOWN (Starling's tap mode has no Attack/Use).
replace_once(
    layout_rs,
    "    pub fn visible(&self, c: Control) -> bool {\n"
    "        match self.button_visibility[c as usize] {\n"
    "            SHOWN => return true,\n"
    "            HIDDEN => return false,\n"
    "            _ => {}\n"
    "        }\n",
    "    pub fn visible(&self, c: Control) -> bool {\n"
    "        // Zeryth H13: Attack/Use exist only in the crosshair schemes\n"
    "        // (Mode::Crosshair or Dpad split): Starling hides them in the tap\n"
    "        // schemes, and a saved SHOWN override must not bring back the\n"
    "        // half-tap/half-crosshair hybrid (the hub's visibility preset writes\n"
    "        // button_visibility = SHOWN for every control).\n"
    "        if matches!(c, Control::Attack | Control::Use) && !self.crosshair() {\n"
    "            return false;\n"
    "        }\n"
    "        match self.button_visibility[c as usize] {\n"
    "            SHOWN => return true,\n"
    "            HIDDEN => return false,\n"
    "            _ => {}\n"
    "        }\n",
    "if matches!(c, Control::Attack | Control::Use) && !self.crosshair() {",
)

# 19b. touch.rs: export the Back button geometry helpers.
replace_once(
    touch_rs,
    "pub use layout::{Control, Mode, Placement, Settings};\n",
    "pub use layout::{Control, Mode, Placement, Settings};\n"
    "// Zeryth H13: Starling's screen Back button (top-right, GUI pixels).\n"
    "pub use draw::{back_button_at, back_button_rect};\n",
    "pub use draw::{back_button_at, back_button_rect};",
)

# 19c. draw.rs: the screen Back button, and the helpers its rect/hit-test use.
# Zeryth H14: the MCPE control buttons and the joystick are drawn from the
# exact bundled bedrock sprites by 20b; this section no longer adds the H13
# rect-art icons (Icon/control_icon/icon_button) or the rect-drawn joystick,
# so no fallback art exists on any normal draw path.
# - Back button helpers before the test module.
replace_once(
    draw_rs,
    "#[cfg(test)]\nmod tests {\n",
    "/// Zeryth H13: Starling's screen Back button rect in GUI pixels\n"
    "/// (TouchUi::draw `button(\"Back\", width - 53, 3, 50)`; action() hit-test\n"
    "/// `width-53..w-3` x `3..23`).\n"
    "pub fn back_button_rect(gui_width: f32, _gui_height: f32) -> [f32; 4] {\n"
    "    [gui_width - 53.0, 3.0, 50.0, 20.0]\n"
    "}\n\n"
    "/// Zeryth H13: whether a touch at GUI-pixel `point` lands on the Back button.\n"
    "pub fn back_button_at(gui_width: f32, gui_height: f32, point: [f32; 2]) -> bool {\n"
    "    let [x, y, w, h] = back_button_rect(gui_width, gui_height);\n"
    "    point[0] >= x && point[0] <= x + w && point[1] >= y && point[1] <= y + h\n"
    "}\n\n"
    "#[cfg(test)]\nmod tests {\n",
    "pub fn back_button_at(gui_width: f32, gui_height: f32, point: [f32; 2]) -> bool {",
)
# - TouchControls::draw_menu_back method (after draw_drawer call in draw(); anchor near end of impl).
replace_once(
    draw_rs,
    "        // Zeryth H10a: the expanded \"...\" drawer draws over the controls.\n"
    "        self.draw_drawer(b, a);\n"
    "    }\n",
    "        // Zeryth H10a: the expanded \"...\" drawer draws over the controls.\n"
    "        self.draw_drawer(b, a);\n"
    "    }\n\n"
    "    /// Zeryth H13: Starling's screen Back button (top-right dark plate with a\n"
    "    /// \"Back\" label), drawn while a menu screen is open. Hidden under the\n"
    "    /// ZL2/ZL1 overlay (Starling's mobile_draw early-returns there too).\n"
    "    pub fn draw_menu_back(&self, b: &mut HudBatch, a: &HudAtlas) {\n"
    "        if super::zeryth_controls() {\n"
    "            return;\n"
    "        }\n"
    "        let [x, y, w, h] = back_button_rect(b.width, b.height);\n"
    "        b.fill(a, x, y, w, h, rgba(16, 18, 24, 180));\n"
    "        let label = \"Back\";\n"
    "        let tw = HudBatch::text_width(a, label);\n"
    "        b.text(\n"
    "            a,\n"
    "            label,\n"
    "            x + (w - tw) / 2.0,\n"
    "            y + (h - 8.0) / 2.0,\n"
    "            rgba(245, 245, 245, 255),\n"
    "            true,\n"
    "        );\n"
    "    }\n",
    "pub fn draw_menu_back(&self, b: &mut HudBatch, a: &HudAtlas) {",
)

# 19d. hud.rs: draw the Back button while a menu screen is open.
replace_once(
    hud_rs,
    "        // Zeryth C5: the in-engine MCPE layout editor draws over the HUD and\n"
    "        // the pause menu while open (even with F1 hiding the HUD).\n"
    "        if self.touch_controls.editor_active() {\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n",
    "        // Zeryth C5: the in-engine MCPE layout editor draws over the HUD and\n"
    "        // the pause menu while open (even with F1 hiding the HUD).\n"
    "        if self.touch_controls.editor_active() {\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n"
    "        // Zeryth H13: Starling's screen Back button (top-right) while a menu\n"
    "        // screen is open (`pad_in_menu` mirrors Starling's `menu`): a tap\n"
    "        // there presses Escape (android_back_button_touch). Hidden while\n"
    "        // Playing and under the ZL2 overlay (draw_menu_back returns early).\n"
    "        if self.pad_in_menu() && !self.ui.hide_gui && !self.mcpe_touch_active() {\n"
    "            self.touch_controls.draw_menu_back(batch, &self.gui.atlas);\n"
    "        }\n",
    "Zeryth H13: Starling's screen Back button (top-right) while a menu",
)

# 19e. pad/mod.rs: Back-button touch (Escape) + touch_hides_outline.
replace_once(
    pad_rs,
    "    pub(in crate::game) fn touch_hides_crosshair(&self) -> bool {\n"
    "        cfg!(target_os = \"android\")\n"
    "            && self.mcpe_touch_active()\n"
    "            && !self.touch_controls.crosshair()\n"
    "            && !self.touch_controls.projectile_crosshair\n"
    "            && !self.touch_controls.editor_active()\n"
    "    }\n",
    "    pub(in crate::game) fn touch_hides_crosshair(&self) -> bool {\n"
    "        cfg!(target_os = \"android\")\n"
    "            && self.mcpe_touch_active()\n"
    "            && !self.touch_controls.crosshair()\n"
    "            && !self.touch_controls.projectile_crosshair\n"
    "            && !self.touch_controls.editor_active()\n"
    "    }\n\n"
    "    /// Zeryth H13: Starling's `touch_hides_outline`: in the tap schemes the\n"
    "    /// block outline is hidden until a finger aims (touch_controls.aim is\n"
    "    /// this tick's tap/hold point); projectiles and the crosshair schemes\n"
    "    /// keep it (Starling touch/mod.rs:704).\n"
    "    pub(in crate::game) fn touch_hides_outline(&self) -> bool {\n"
    "        cfg!(target_os = \"android\")\n"
    "            && self.mcpe_touch_active()\n"
    "            && !self.touch_controls.crosshair()\n"
    "            && !self.touch_controls.projectile_crosshair\n"
    "            && self.touch_controls.aim.is_none()\n"
    "            && !self.touch_controls.editor_active()\n"
    "    }\n\n"
    "    /// Zeryth H13: Starling's screen Back button: while a menu screen is open\n"
    "    /// (`pad_in_menu`, the same predicate Starling's `menu` uses), a touch\n"
    "    /// started in the top-right Back rect presses Escape (Starling's\n"
    "    /// Action::Key(Escape)) and is consumed before H7 synthesis. Returns true\n"
    "    /// when the touch was consumed.\n"
    "    pub(in crate::game) fn android_back_button_touch(\n"
    "        &mut self,\n"
    "        event_loop: &dyn EventLoopCtl,\n"
    "        touch: &winit::event::Touch,\n"
    "    ) -> bool {\n"
    "        if !self.pad_in_menu() || self.touch_controls.editor_active() {\n"
    "            return false;\n"
    "        }\n"
    "        if touch.phase != winit::event::TouchPhase::Started {\n"
    "            return false;\n"
    "        }\n"
    "        let size = self\n"
    "            .window\n"
    "            .as_ref()\n"
    "            .map(|w| w.inner_size())\n"
    "            .unwrap_or_default();\n"
    "        let (width, height) = (size.width.max(1), size.height.max(1));\n"
    "        let gui = Self::gui_metrics([width, height], self.settings.gui_scale_inputs());\n"
    "        let point = [\n"
    "            touch.location.x as f32 / gui.scale,\n"
    "            touch.location.y as f32 / gui.scale,\n"
    "        ];\n"
    "        if !horizon_client_render::touch::back_button_at(gui.width, gui.height, point) {\n"
    "            return false;\n"
    "        }\n"
    "        let _ = event_loop;\n"
    "        for down in [true, false] {\n"
    "            if let Err(error) = self.mapped_key_event(\n"
    "                winit::keyboard::KeyCode::Escape,\n"
    "                down,\n"
    "                false,\n"
    "            ) {\n"
    "                log::warn!(\"Zeryth back button Escape: {error}\");\n"
    "            }\n"
    "        }\n"
    "        true\n"
    "    }\n",
    "pub(in crate::game) fn touch_hides_outline(&self) -> bool {",
)

# 19f. game.rs: hide the block outline in the tap schemes without an aim.
replace_once(
    game_render_scene_rs,
    "        let draw_outline =\n"
    "            block_outline_drawn(self.ui.hide_gui, entity_targeted, can_build, panorama);\n",
    "        // Zeryth H13: Starling's touch_hides_outline — in the tap schemes the\n"
    "        // outline waits for a finger aim (touch_controls.aim).\n"
    "        let draw_outline = block_outline_drawn(self.ui.hide_gui, entity_targeted, can_build, panorama)\n"
    "            && !self.touch_hides_outline();\n",
    "&& !self.touch_hides_outline();",
)

# 19g. Back button tap in the two Touch handlers before H7 synthesis.
replace_once(
    wh_rs,
    "            if self.mcpe_touch_active() || self.touch_controls.editor_active() {\n"
    "                // Zeryth C1: route in-play MCPE touches to our touch_controls\n"
    "                // path (with tap schemes) instead of upstream play_touch.\n"
    "                self.handle_window_event(\n"
    "                    event_loop, id, event, input_trace::InputOrigin::User,\n"
    "                );\n"
    "                return;\n"
    "            }\n"
    "            for synthetic in crate::android_main::touch_events(&event) {\n",
    "            if self.mcpe_touch_active() || self.touch_controls.editor_active() {\n"
    "                // Zeryth C1: route in-play MCPE touches to our touch_controls\n"
    "                // path (with tap schemes) instead of upstream play_touch.\n"
    "                self.handle_window_event(\n"
    "                    event_loop, id, event, input_trace::InputOrigin::User,\n"
    "                );\n"
    "                return;\n"
    "            }\n"
    "            // Zeryth H13: the screen Back button (top-right) consumes its\n"
    "            // tap as Escape before the H7 synthesis turns it into a click.\n"
    "            if let WindowEvent::Touch(touch) = &event\n"
    "                && self.android_back_button_touch(event_loop, touch)\n"
    "            {\n"
    "                return;\n"
    "            }\n"
    "            for synthetic in crate::android_main::touch_events(&event) {\n",
    "Zeryth H13: the screen Back button (top-right) consumes its",
)
replace_once(
    ls_rs,
    "            let (mcpe, editor) = match self {\n"
    "                App::Ready(game) => {\n"
    "                    let game = game.game();\n"
    "                    game.zeryth_overlay_refresh();\n"
    "                    (game.mcpe_touch_active(), game.touch_controls.editor_active())\n"
    "                }\n"
    "                App::Loading(_) => (false, false),\n"
    "            };\n"
    "            if !mcpe && !editor {\n",
    "            let (mcpe, editor, consumed) = match self {\n"
    "                App::Ready(game) => {\n"
    "                    let game = game.game();\n"
    "                    game.zeryth_overlay_refresh();\n"
    "                    let mcpe = game.mcpe_touch_active();\n"
    "                    let editor = game.touch_controls.editor_active();\n"
    "                    let mut consumed = false;\n"
    "                    // Zeryth H13: the screen Back button (top-right) consumes\n"
    "                    // its tap as Escape before H7 synthesis.\n"
    "                    if !mcpe\n"
    "                        && !editor\n"
    "                        && let WindowEvent::Touch(touch) = &event\n"
    "                    {\n"
    "                        consumed = game.android_back_button_touch(event_loop, touch);\n"
    "                    }\n"
    "                    (mcpe, editor, consumed)\n"
    "                }\n"
    "                App::Loading(_) => (false, false, false),\n"
    "            };\n"
    "            if consumed {\n"
    "                return;\n"
    "            }\n"
    "            if !mcpe && !editor {\n",
    "let (mcpe, editor, consumed) = match self {",
)

# --- 20. H14: exact Starling MCPE textures, Back button fix, tap exclusivity ---
# 20a. touch.rs: re-export the atlas texture count helper and the bundled
# pack total it is bootlogged against (mod draw is private to the crate).
replace_once(
    touch_rs,
    "pub use draw::{back_button_at, back_button_rect};\n",
    "pub use draw::{back_button_at, back_button_rect};\n"
    "// Zeryth H14: count of bundled gui/bedrock/* sprites in the HUD atlas and\n"
    "// the PNG total of the bundled pack the bootlog compares it with.\n"
    "pub use draw::{touch_texture_count, TOUCH_TEXTURE_TOTAL};\n",
    "pub use draw::{touch_texture_count, TOUCH_TEXTURE_TOTAL};",
)

# 20b. draw.rs: Starling's exact bedrock textures (sprites gui/bedrock/<name>,
# the H14 bundled Mojang overlay pack). Zeryth H14: no rect/text fallback on
# any MCPE control path -- Swap, Shield and More keep Starling's text plate,
# and a missing sprite draws nothing (`touch textures loaded count=<n>` in the
# bootlog is what flags it). `button`/`menu_frame` stay for non-MCPE uses.
replace_once(
    draw_rs,
    "            button(b, a, bounds, &self.label(control), pressed, color);\n"
    "        }\n"
    "        self.draw_custom(b, a);\n",
    "            // Zeryth H14: Starling's exact MCPE textures (bundled bedrock\n"
    "            // overlay: sprites gui/bedrock/ui/*, gui/bedrock/controls/*,\n"
    "            // gui/bedrock/gui). Swap, Shield and More keep Starling's text\n"
    "            // plate; a built-in control whose sprite is missing is skipped\n"
    "            // (the bootlog texture count flags it), never drawn as rect art.\n"
    "            if matches!(control, Control::Offhand | Control::Shield | Control::More) {\n"
    "                button(b, a, bounds, &self.label(control), pressed, color);\n"
    "            } else {\n"
    "                self.draw_control_texture(b, a, control, bounds, pressed, color);\n"
    "            }\n"
    "        }\n"
    "        self.draw_custom(b, a);\n",
    "self.draw_control_texture(b, a, control, bounds, pressed, color)",
)
# move: Starling's 3x3 D-pad sprites and the exact frame + knob textures.
# Zeryth H14: both replace the H13 rect joystick/D-pad outright; a missing
# texture draws nothing rather than falling back to rect art.
replace_once(
    draw_rs,
    "        if self.settings.mode == Mode::Dpad {\n"
    "            let cell = size / 3.0;\n"
    "            for ([dx, dy], label, pressed) in dpad(state.left) {\n"
    "                let bounds = [x + cell * dx, y + cell * dy, cell, cell];\n"
    "                button(b, a, bounds, label, pressed, color);\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        let middle = [x + size / 2.0, y + size / 2.0];\n"
    "        let [r, g, blue, opacity] = color.to_le_bytes();\n"
    "        ring(b, a, middle, size / 2.0, color);\n"
    "        disc(b, a, middle, size / 2.0, rgba(0, 0, 0, opacity / 3));\n"
    "        let knob = knob(middle, state.left, size);\n"
    "        disc(b, a, knob, size * 0.17, rgba(r, g, blue, opacity / 2));\n"
    "        ring(b, a, knob, size * 0.17, color);\n"
    "    }\n",
    "        if self.settings.mode == Mode::Dpad {\n"
    "            // Zeryth H14: Starling's 3x3 D-pad from the bundled bedrock\n"
    "            // sprites: controls/{up,left,right,down}[_pressed] in the four\n"
    "            // edge cells, plus controls/{up,down}_{left,right}[_pressed]\n"
    "            // while the vertical axis is held (vanilla shows no diagonals\n"
    "            // at rest). Missing art draws nothing, never rect art.\n"
    "            let cell = size / 3.0;\n"
    "            for ([dx, dy], slug, pressed) in dpad(state.left) {\n"
    "                let base = format!(\"controls/{slug}\");\n"
    "                let name = dpad_sprite(a, &base, pressed);\n"
    "                fitted_tex(b, a, &name, [x + cell * dx, y + cell * dy, cell, cell], color);\n"
    "            }\n"
    "            if state.left[1].abs() > 0.2 {\n"
    "                let (dy, prefix) = if state.left[1] > 0.0 {\n"
    "                    (0.0, \"up\")\n"
    "                } else {\n"
    "                    (2.0, \"down\")\n"
    "                };\n"
    "                for (dx, suffix) in [(0.0, \"left\"), (2.0, \"right\")] {\n"
    "                    let pressed = if dx == 0.0 {\n"
    "                        state.left[0] < -0.2\n"
    "                    } else {\n"
    "                        state.left[0] > 0.2\n"
    "                    };\n"
    "                    let name = dpad_sprite(a, &format!(\"controls/{prefix}_{suffix}\"), pressed);\n"
    "                    fitted_tex(b, a, &name, [x + cell * dx, y + cell * dy, cell, cell], color);\n"
    "                }\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        let middle = [x + size / 2.0, y + size / 2.0];\n"
    "        // Zeryth H14: Starling's exact joystick textures: ui/joystick_frame\n"
    "        // over the whole square and ui/joystick_knob at 0.33..0.67 shifted\n"
    "        // by the stick. A missing frame draws nothing (no rect fallback).\n"
    "        if !fitted_tex(b, a, \"ui/joystick_frame\", [x, y, size, size], color) {\n"
    "            return;\n"
    "        }\n"
    "        let knob = knob(middle, state.left, size);\n"
    "        let k = size * 0.34;\n"
    "        fitted_tex(\n"
    "            b,\n"
    "            a,\n"
    "            \"ui/joystick_knob\",\n"
    "            [knob[0] - k / 2.0, knob[1] - k / 2.0, k, k],\n"
    "            color,\n"
    "        );\n"
    "    }\n",
    "controls/{up,left,right,down}[_pressed] in the four",
)
# dpad(): sprite slugs instead of the H13 "^ < > v" labels, and the sprite
# picker that prefers the bundled `_pressed` art.
replace_once(
    draw_rs,
    "/// The D-pad's arrows: each one's cell in a 3x3 grid, its label and whether\n"
    "/// the stick (`left`, up positive) presses it.\n"
    "fn dpad(left: [f32; 2]) -> [([f32; 2], &'static str, bool); 4] {\n"
    "    [\n"
    "        ([1.0, 0.0], \"^\", left[1] > 0.2),\n"
    "        ([0.0, 1.0], \"<\", left[0] < -0.2),\n"
    "        ([2.0, 1.0], \">\", left[0] > 0.2),\n"
    "        ([1.0, 2.0], \"v\", left[1] < -0.2),\n"
    "    ]\n"
    "}\n",
    "/// Zeryth H14: the D-pad's cardinal arrows: each one's cell in a 3x3 grid,\n"
    "/// its bedrock sprite slug (`controls/<slug>`) and whether the stick\n"
    "/// (`left`, up positive) presses it.\n"
    "fn dpad(left: [f32; 2]) -> [([f32; 2], &'static str, bool); 4] {\n"
    "    [\n"
    "        ([1.0, 0.0], \"up\", left[1] > 0.2),\n"
    "        ([0.0, 1.0], \"left\", left[0] < -0.2),\n"
    "        ([2.0, 1.0], \"right\", left[0] > 0.2),\n"
    "        ([1.0, 2.0], \"down\", left[1] < -0.2),\n"
    "    ]\n"
    "}\n\n"
    "/// Zeryth H14: `base` with the `_pressed` suffix when the bundled pack has\n"
    "/// that sprite and the arrow is held, else `base` itself.\n"
    "fn dpad_sprite(a: &HudAtlas, base: &str, pressed: bool) -> String {\n"
    "    if pressed && a.sprites.contains_key(&format!(\"gui/bedrock/{base}_pressed\")) {\n"
    "        format!(\"{base}_pressed\")\n"
    "    } else {\n"
    "        base.to_owned()\n"
    "    }\n"
    "}\n",
    "fn dpad_sprite(a: &HudAtlas, base: &str, pressed: bool) -> String {",
)
# dpad() test: assert the sprite slugs (cell positions and pressed unchanged).
replace_once(
    draw_rs,
    "        assert_eq!(only([0.0, 0.5]), ([1.0, 0.0], \"^\"));\n"
    "        assert_eq!(only([0.0, -0.5]), ([1.0, 2.0], \"v\"));\n"
    "        assert_eq!(only([-0.5, 0.0]), ([0.0, 1.0], \"<\"));\n"
    "        assert_eq!(only([0.5, 0.0]), ([2.0, 1.0], \">\"));\n",
    "        assert_eq!(only([0.0, 0.5]), ([1.0, 0.0], \"up\"));\n"
    "        assert_eq!(only([0.0, -0.5]), ([1.0, 2.0], \"down\"));\n"
    "        assert_eq!(only([-0.5, 0.0]), ([0.0, 1.0], \"left\"));\n"
    "        assert_eq!(only([0.5, 0.0]), ([2.0, 1.0], \"right\"));\n",
    "assert_eq!(only([0.0, 0.5]), ([1.0, 0.0], \"up\"));",
)
# draw_control_texture + Starling sprite helpers, before the Back-button
# helpers 19c inserts (the H13 Icon enum those used to precede is gone).
replace_once(
    draw_rs,
    "/// Zeryth H13: Starling's screen Back button rect in GUI pixels\n",
    "/// Zeryth H14: port of Starling's android_controls draw: a fitted sprite from\n"
    "/// the bundled bedrock overlay (sprite key gui/bedrock/<name>). Returns false\n"
    "/// when the texture is absent; callers then draw nothing (the bootlog\n"
    "/// texture count flags the short pack) -- never rect art.\n"
    "fn fitted_tex(\n"
    "    b: &mut HudBatch,\n"
    "    a: &HudAtlas,\n"
    "    name: &str,\n"
    "    [x, y, w, h]: [f32; 4],\n"
    "    color: u32,\n"
    ") -> bool {\n"
    "    let Some(rect) = a.sprites.get(&format!(\"gui/bedrock/{name}\")).copied() else {\n"
    "        return false;\n"
    "    };\n"
    "    let scale = (w / rect.w as f32).min(h / rect.h as f32);\n"
    "    let (width, height) = (rect.w as f32 * scale, rect.h as f32 * scale);\n"
    "    texture_quad(\n"
    "        b,\n"
    "        a,\n"
    "        x + (w - width) / 2.0,\n"
    "        y + (h - height) / 2.0,\n"
    "        width,\n"
    "        height,\n"
    "        rect,\n"
    "        color,\n"
    "    );\n"
    "    true\n"
    "}\n\n"
    "/// Zeryth H14: Starling's `region`: a sub-rectangle (source px) of a\n"
    "/// gui/bedrock/<name> sprite stretched over `bounds`.\n"
    "fn region_tex(\n"
    "    b: &mut HudBatch,\n"
    "    a: &HudAtlas,\n"
    "    name: &str,\n"
    "    [sx, sy, sw, sh]: [f32; 4],\n"
    "    bounds: [f32; 4],\n"
    "    color: u32,\n"
    ") -> bool {\n"
    "    let Some(mut r) = a.sprites.get(&format!(\"gui/bedrock/{name}\")).copied() else {\n"
    "        return false;\n"
    "    };\n"
    "    let (u, v) = (r.u0, r.v0);\n"
    "    let (du, dv) = ((r.u1 - u) / r.w as f32, (r.v1 - v) / r.h as f32);\n"
    "    r.u0 = u + sx * du;\n"
    "    r.u1 = u + (sx + sw) * du;\n"
    "    r.v0 = v + sy * dv;\n"
    "    r.v1 = v + (sy + sh) * dv;\n"
    "    texture_quad(b, a, bounds[0], bounds[1], bounds[2], bounds[3], r, color);\n"
    "    true\n"
    "}\n\n"
    "/// Zeryth H14: Starling's `menu_frame` (the bedrock 9-slice from\n"
    "/// gui/bedrock/gui at [200..218, 82..100]).\n"
    "fn menu_frame_tex(b: &mut HudBatch, a: &HudAtlas, [x, y, w, h]: [f32; 4], color: u32) -> bool {\n"
    "    if !a.sprites.contains_key(\"gui/bedrock/gui\") {\n"
    "        return false;\n"
    "    }\n"
    "    let border = (w / 18.0 * 2.0).min(h / 2.0);\n"
    "    let xs = [200.0, 202.0, 216.0, 218.0];\n"
    "    let ys = [82.0, 84.0, 96.0, 100.0];\n"
    "    let dx = [x, x + border, x + w - border, x + w];\n"
    "    let dy = [y, y + border, y + h - border * 2.0, y + h];\n"
    "    for row in 0..3 {\n"
    "        for col in 0..3 {\n"
    "            let source = if row == 1 && col == 1 {\n"
    "                [202.0, 84.0, 1.0, 1.0]\n"
    "            } else {\n"
    "                [\n"
    "                    xs[col],\n"
    "                    ys[row],\n"
    "                    xs[col + 1] - xs[col],\n"
    "                    ys[row + 1] - ys[row],\n"
    "                ]\n"
    "            };\n"
    "            region_tex(\n"
    "                b,\n"
    "                a,\n"
    "                \"gui\",\n"
    "                source,\n"
    "                [\n"
    "                    dx[col],\n"
    "                    dy[row],\n"
    "                    dx[col + 1] - dx[col],\n"
    "                    dy[row + 1] - dy[row],\n"
    "                ],\n"
    "                color,\n"
    "            );\n"
    "        }\n"
    "    }\n"
    "    true\n"
    "}\n\n"
    "/// Zeryth H14: Starling's `control_quad`: texel-centred UVs, pixel-snapped\n"
    "/// screen edges (Stirling's android_controls.rs:1935 ff.).\n"
    "fn texture_quad(\n"
    "    b: &mut HudBatch,\n"
    "    a: &HudAtlas,\n"
    "    x: f32,\n"
    "    y: f32,\n"
    "    w: f32,\n"
    "    h: f32,\n"
    "    mut r: crate::hud::Rect,\n"
    "    color: u32,\n"
    ") {\n"
    "    let half = [0.5 / a.width.max(1) as f32, 0.5 / a.height.max(1) as f32];\n"
    "    r.u0 += half[0];\n"
    "    r.u1 -= half[0];\n"
    "    r.v0 += half[1];\n"
    "    r.v1 -= half[1];\n"
    "    let snap = |v: f32| (v * b.scale).round() / b.scale;\n"
    "    let (left, top, right, bottom) = (snap(x), snap(y), snap(x + w), snap(y + h));\n"
    "    b.rect_uv(left, top, right - left, bottom - top, r, color);\n"
    "}\n\n"
    "/// Zeryth H14: the PNG count of the bundled touch pack: the 59 bedrock\n"
    "/// PNGs (packaging/android/bedrock-controls.json: 60 entries, 59 PNGs\n"
    "/// plus LICENSE.md) and Starling's 6 generated utility-button sprites\n"
    "/// (zeryth/*; pause, inventory, settings and their pressed art). The\n"
    "/// bootlog compares the atlas against it.\n"
    "pub const TOUCH_TEXTURE_TOTAL: usize = 65;\n\n"
    "/// Zeryth H14: how many gui/bedrock/* textures the HUD atlas carries (the\n"
    "/// bootlog line \"touch textures loaded count=<n> expected=65\").\n"
    "pub fn touch_texture_count(a: &HudAtlas) -> usize {\n"
    "    a.sprites.keys().filter(|k| k.starts_with(\"gui/bedrock/\")).count()\n"
    "}\n\n"
    "impl TouchControls {\n"
    "    /// Zeryth H14: Starling's per-control sprite draw (android_controls.rs\n"
    "    /// draw: ui/attack sword, ui/interact, ui/jump, ui/sneak, ui/sprint,\n"
    "    /// controls/* water/fly/dismount/dpad variants, ui/more-dots inventory,\n"
    "    /// menu_frame + ui/pause_icon/ui/gear, gui.png regions for chat/debug/\n"
    "    /// perspective). Returns false when no texture is available (Swap, Shield,\n"
    "    /// More and custom buttons keep Starling's text plate; a missing sprite\n"
    "    /// draws nothing and the bootlog texture count flags it).\n"
    "    fn draw_control_texture(\n"
    "        &self,\n"
    "        b: &mut HudBatch,\n"
    "        a: &HudAtlas,\n"
    "        control: Control,\n"
    "        bounds: [f32; 4],\n"
    "        pressed: bool,\n"
    "        color: u32,\n"
    "    ) -> bool {\n"
    "        let [x, y, size, _] = bounds;\n"
    "        if control == Control::Move\n"
    "            || matches!(control, Control::Offhand | Control::Shield | Control::More)\n"
    "        {\n"
    "            return false;\n"
    "        }\n"
    "        let vertical = self.swimming || self.vertical_movement;\n"
    "        let name = match control {\n"
    "            Control::Sprint => \"ui/sprint\",\n"
    "            Control::Attack => \"ui/attack\",\n"
    "            Control::Use => \"ui/interact\",\n"
    "            Control::Jump if self.swimming => \"controls/waterascend\",\n"
    "            Control::Sneak if self.swimming => \"controls/waterdescend\",\n"
    "            Control::Jump if vertical => \"controls/flyingascend\",\n"
    "            Control::Sneak if vertical => \"controls/flyingdescend\",\n"
    "            Control::Sneak if self.mounted => \"controls/dismount\",\n"
    "            Control::Jump if self.settings.mode == Mode::Dpad => \"controls/jump_dpad\",\n"
    "            Control::Sneak if self.settings.mode == Mode::Dpad => \"controls/sneak_dpad\",\n"
    "            Control::Jump => \"ui/jump\",\n"
    "            Control::Sneak => \"ui/sneak\",\n"
    "            Control::Pause => \"ui/pause_icon\",\n"
    "            Control::Chat | Control::Debug | Control::Perspective => \"gui\",\n"
    "            Control::Inventory => \"ui/more-dots\",\n"
    "            Control::Settings => \"ui/gear\",\n"
    "            Control::Move | Control::Offhand | Control::Shield | Control::More => return false,\n"
    "        };\n"
    "        match control {\n"
    "            Control::Chat => {\n"
    "                region_tex(b, a, \"gui\", [200.0, 82.0, 18.0, 18.0], bounds, color)\n"
    "            }\n"
    "            Control::Debug => {\n"
    "                region_tex(b, a, \"gui\", [236.0, 82.0, 18.0, 18.0], bounds, color)\n"
    "            }\n"
    "            Control::Perspective => {\n"
    "                region_tex(b, a, \"gui\", [236.0, 46.0, 18.0, 18.0], bounds, color)\n"
    "            }\n"
    "            Control::Inventory => {\n"
    "                if !fitted_tex(b, a, \"ui/joystick_knob\", bounds, color) {\n"
    "                    return false;\n"
    "                }\n"
    "                fitted_tex(\n"
    "                    b,\n"
    "                    a,\n"
    "                    \"ui/more-dots\",\n"
    "                    [x + size * 0.2, y + size * 0.2, size * 0.6, size * 0.6],\n"
    "                    color,\n"
    "                );\n"
    "                true\n"
    "            }\n"
    "            Control::Pause | Control::Settings => {\n"
    "                if !menu_frame_tex(b, a, bounds, color) {\n"
    "                    return false;\n"
    "                }\n"
    "                fitted_tex(\n"
    "                    b,\n"
    "                    a,\n"
    "                    name,\n"
    "                    [x + size * 0.23, y + size * 0.23, size * 0.54, size * 0.54],\n"
    "                    color,\n"
    "                );\n"
    "                true\n"
    "            }\n"
    "            _ => {\n"
    "                // Starling uses the `_pressed` art while the control is held\n"
    "                // (the button's own held state); otherwise the base sprite.\n"
    "                let key = if pressed {\n"
    "                    let pressed_key = format!(\"gui/bedrock/{name}_pressed\");\n"
    "                    if a.sprites.contains_key(&pressed_key) {\n"
    "                        format!(\"{name}_pressed\")\n"
    "                    } else {\n"
    "                        name.to_owned()\n"
    "                    }\n"
    "                } else {\n"
    "                    name.to_owned()\n"
    "                };\n"
    "                fitted_tex(b, a, &key, bounds, color)\n"
    "            }\n"
    "        }\n"
    "    }\n"
    "}\n\n",
    "pub fn touch_texture_count(a: &HudAtlas) -> usize {",
)

# 20b-2. draw.rs: Starling's drawn utility buttons (pause, inventory,
# settings) come from the zeryth/* sprites Starling builds from the bedrock
# plate and its own glyphs, not the raw bedrock pause/gear icons and white
# dots. Offhand/Shield and custom buttons use Starling's MCPE text button
# (bedrock menu frame); the More hub button and its drawer keep Horizon's
# original widget-button look.
replace_once(
    draw_rs,
    "/// Zeryth H14: the PNG count of the bundled touch pack: the 59 bedrock\n",
    "/// Zeryth: Starling's drawn utility buttons (pause, inventory, settings):\n"
    "/// the sprites Starling builds from the blanked bedrock plate and its own\n"
    "/// glyphs (`starling:android-controls`), bundled as gui/bedrock/zeryth/*.png.\n"
    "fn starling_utility_tex(\n"
    "    b: &mut HudBatch,\n"
    "    a: &HudAtlas,\n"
    "    control: Control,\n"
    "    bounds: [f32; 4],\n"
    "    pressed: bool,\n"
    "    color: u32,\n"
    ") -> bool {\n"
    "    let name = match control {\n"
    "        Control::Pause => \"pause\",\n"
    "        Control::Inventory => \"inventory\",\n"
    "        Control::Settings => \"settings\",\n"
    "        _ => return false,\n"
    "    };\n"
    "    let base = format!(\"zeryth/{name}\");\n"
    "    let key = if pressed {\n"
    "        let pressed_key = format!(\"zeryth/{name}_pressed\");\n"
    "        if a.sprites.contains_key(&format!(\"gui/bedrock/{pressed_key}\")) {\n"
    "            pressed_key\n"
    "        } else {\n"
    "            base\n"
    "        }\n"
    "    } else {\n"
    "        base\n"
    "    };\n"
    "    fitted_tex(b, a, &key, bounds, color)\n"
    "}\n\n"
    "/// Zeryth: Starling's MCPE text button for Swap, Shield and custom buttons:\n"
    "/// the bedrock menu frame tinted while held, with the white label. Falls\n"
    "/// back to Horizon's original widget button without the overlay.\n"
    "pub(super) fn mcpe_text_button(\n"
    "    b: &mut HudBatch,\n"
    "    a: &HudAtlas,\n"
    "    bounds: [f32; 4],\n"
    "    label: &str,\n"
    "    pressed: bool,\n"
    "    color: u32,\n"
    ") {\n"
    "    let [x, y, w, h] = bounds;\n"
    "    let [r, g, blue, opacity] = color.to_le_bytes();\n"
    "    let tint = if pressed {\n"
    "        rgba(r / 2, g / 2, blue / 2, opacity)\n"
    "    } else {\n"
    "        color\n"
    "    };\n"
    "    if !menu_frame_tex(b, a, bounds, tint) {\n"
    "        button(b, a, bounds, label, pressed, color);\n"
    "        return;\n"
    "    }\n"
    "    if label.is_empty() {\n"
    "        return;\n"
    "    }\n"
    "    let drop = if pressed { (h / 18.0).min(2.0) } else { 0.0 };\n"
    "    let width = HudBatch::text_width(a, label);\n"
    "    let start = b.vertices.len();\n"
    "    b.text(\n"
    "        a,\n"
    "        label,\n"
    "        x + (w - width) / 2.0,\n"
    "        y + (h - 8.0) / 2.0 + drop,\n"
    "        color,\n"
    "        false,\n"
    "    );\n"
    "    let fit_width = (w - 6.0).max(1.0) / width.max(1.0);\n"
    "    let height_cap = ((h - 6.0).max(1.0) / 8.0).min(1.0);\n"
    "    let scale = fit_width.min(height_cap);\n"
    "    b.scale_since(start, x + w / 2.0, y + h / 2.0 + drop, scale, scale);\n"
    "}\n\n"
    "/// Zeryth H14: the PNG count of the bundled touch pack: the 59 bedrock\n",
    "fn starling_utility_tex(",
)
replace_once(
    draw_rs,
    "        if control == Control::Move\n"
    "            || matches!(control, Control::Offhand | Control::Shield | Control::More)\n"
    "        {\n"
    "            return false;\n"
    "        }\n"
    "        let vertical = self.swimming || self.vertical_movement;\n",
    "        if matches!(control, Control::Pause | Control::Inventory | Control::Settings)\n"
    "            && starling_utility_tex(b, a, control, bounds, pressed, color)\n"
    "        {\n"
    "            return true;\n"
    "        }\n"
    "        if control == Control::Move\n"
    "            || matches!(control, Control::Offhand | Control::Shield | Control::More)\n"
    "        {\n"
    "            return false;\n"
    "        }\n"
    "        let vertical = self.swimming || self.vertical_movement;\n",
    "starling_utility_tex(b, a, control, bounds, pressed, color)",
)
replace_once(
    draw_rs,
    "            if matches!(control, Control::Offhand | Control::Shield | Control::More) {\n"
    "                button(b, a, bounds, &self.label(control), pressed, color);\n"
    "            } else {\n"
    "                self.draw_control_texture(b, a, control, bounds, pressed, color);\n"
    "            }\n",
    "            if control == Control::More {\n"
    "                // Zeryth: the top-left hub button and its drawer keep\n"
    "                // Horizon's original button style.\n"
    "                button(b, a, bounds, &self.label(control), pressed, color);\n"
    "            } else if matches!(control, Control::Offhand | Control::Shield) {\n"
    "                mcpe_text_button(b, a, bounds, &self.label(control), pressed, color);\n"
    "            } else {\n"
    "                self.draw_control_texture(b, a, control, bounds, pressed, color);\n"
    "            }\n",
    "Horizon's original button style.",
)
replace_once(
    custom_rs,
    "            draw::button(b, a, bounds, &button.label(), pressed, color);\n",
    "            draw::mcpe_text_button(b, a, bounds, &button.label(), pressed, color);\n",
    "draw::mcpe_text_button(b, a, bounds, &button.label(), pressed, color)",
)

# 20c. hud.rs: bootlog the touch textures found in the atlas.
replace_once(
    hud_rs,
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n",
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            crate::android_main::mcpe_log_touch_textures(\n"
    "                horizon_client_render::touch::touch_texture_count(&self.gui.atlas),\n"
    "            );\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n",
    "crate::android_main::mcpe_log_touch_textures(",
)

# 20d. Back button: through Horizon's own pad Escape path (pad_back), the same
# handler the keyboard Escape and the gamepad Back use.
replace_once(
    pad_rs,
    "        let _ = event_loop;\n"
    "        for down in [true, false] {\n"
    "            if let Err(error) = self.mapped_key_event(\n"
    "                winit::keyboard::KeyCode::Escape,\n"
    "                down,\n"
    "                false,\n"
    "            ) {\n"
    "                log::warn!(\"Zeryth back button Escape: {error}\");\n"
    "            }\n"
    "        }\n"
    "        true\n"
    "    }\n",
    "        // Zeryth H14: the screen Back button goes through pad_back, the same\n"
    "        // handler the keyboard Escape and the gamepad Back use (prompt ->\n"
    "        // options -> title -> editor -> mod screen -> Escape), not\n"
    "        // mapped_key_event (which only handles bound game keys).\n"
    "        let _ = event_loop;\n"
    "        let before = self.screen;\n"
    "        let error = self.pad_back().err();\n"
    "        crate::android_main::bootlog(&match error {\n"
    "            Some(error) => format!(\n"
    "                \"back button tapped screen={:?} -> {:?} error={error}\",\n"
    "                before, self.screen\n"
    "            ),\n"
    "            None => format!(\n"
    "                \"back button tapped screen={:?} -> {:?}\",\n"
    "                before, self.screen\n"
    "            ),\n"
    "        });\n"
    "        true\n"
    "    }\n",
    "back button tapped screen={:?} -> {:?}",
)

# 20e. Tap exclusivity: tap dispatch only in tap schemes (or crosshair_gestures),
# and the tap's point reaches the action through the click it queues (section
# 21: `with_tap_aim`), never a shared slot.
replace_once(
    pad_rs,
    "        let tap_scheme = !self.touch_controls.crosshair();\n"
    "        if let Some(held_use) = touch_tap {\n"
    "            // Zeryth H9: the single tap press, at the tapped point.\n",
    "        let tap_scheme = !self.touch_controls.crosshair();\n"
    "        // Zeryth H14: taps dispatch only in the tap schemes (Starling's\n"
    "        // tap-to-interact) or while the crosshair-gestures option is on; a\n"
    "        // tap never leaks into the plain Crosshair scheme, and a gesture in\n"
    "        // that scheme acts at the crosshair (`aim` stays None).\n"
    "        let tap_ok = tap_scheme || self.touch_controls.settings.crosshair_gestures;\n"
    "        if let Some(held_use) = touch_tap.filter(|_| tap_ok) {\n"
    "            // Zeryth H9: the single tap press, at the tapped point.\n",
    "let tap_ok = tap_scheme || self.touch_controls.settings.crosshair_gestures;",
)
replace_once(
    pad_rs,
    "            self.touch_controls.clear();\n"
    "            crate::android_main::zeryth_clear_held();\n"
    "            crate::android_main::bootlog(\"zeryth touch reload applied\");\n",
    "            self.touch_controls.clear();\n"
    "            // Zeryth H15: a mode switch drops queued tap clicks with their\n"
    "            // points, like every other release on the change.\n"
    "            self.hand_input.attack.clear();\n"
    "            self.hand_input.use_item.clear();\n"
    "            if let Some(remote) = self.remote.as_mut() {\n"
    "                drop(remote.input.take_queued());\n"
    "            }\n"
    "            crate::android_main::bootlog(\"zeryth touch mode switch: queued clicks cleared\");\n"
    "            crate::android_main::zeryth_clear_held();\n"
    "            crate::android_main::bootlog(\"zeryth touch reload applied\");\n",
    "zeryth touch mode switch: queued clicks cleared",
)

# 20f. Bootlog the tap-scheme crosshair/hidden state on changes.
replace_once(
    game_rs,
    "    /// Zeryth H11: last logged touch-route bitmask (mcpe/overlay/drawer/editor).\n"
    "    zeryth_route_bits: u8,\n",
    "    /// Zeryth H11: last logged touch-route bitmask (mcpe/overlay/drawer/editor).\n"
    "    zeryth_route_bits: u8,\n"
    "    /// Zeryth H14: last logged tap-scheme state (crosshair/hidden/projectile).\n"
    "    zeryth_tap_bits: u8,\n",
    "zeryth_tap_bits: u8,",
)
replace_once(
    game_init_rs,
    "            zeryth_route_bits: 0,\n",
    "            zeryth_route_bits: 0,\n"
    "            zeryth_tap_bits: 0,\n",
    "            zeryth_tap_bits: 0,",
)
replace_once(
    wh_rs,
    "        if route_bits != self.zeryth_route_bits {\n"
    "            self.zeryth_route_bits = route_bits;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"touch route mcpe_active={mcpe_active} overlay={overlay} drawer={drawer} editor={editor}\"\n"
    "            ));\n"
    "        }\n",
    "        if route_bits != self.zeryth_route_bits {\n"
    "            self.zeryth_route_bits = route_bits;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"touch route mcpe_active={mcpe_active} overlay={overlay} drawer={drawer} editor={editor}\"\n"
    "            ));\n"
    "        }\n"
    "        // Zeryth H14: the tap-scheme state on any flip (does this layout use\n"
    "        // the tap schemes, is the crosshair hidden, is a projectile held),\n"
    "        // so a device log shows Tap vs Crosshair mode and the aim source.\n"
    "        let crosshair_scheme = self.touch_controls.crosshair();\n"
    "        let crosshair_hidden = self.touch_hides_crosshair();\n"
    "        let projectile = self.touch_controls.projectile_crosshair;\n"
    "        let tap_bits = u8::from(crosshair_scheme)\n"
    "            | (u8::from(crosshair_hidden) << 1)\n"
    "            | (u8::from(projectile) << 2);\n"
    "        if tap_bits != self.zeryth_tap_bits {\n"
    "            self.zeryth_tap_bits = tap_bits;\n"
    "            crate::android_main::bootlog(&format!(\n"
    "                \"tap scheme crosshair={crosshair_scheme} hidden={crosshair_hidden} projectile={projectile} mode={}\",\n"
    "                self.mcpe_mode_name(),\n"
    "            ));\n"
    "        }\n",
    "tap scheme crosshair={crosshair_scheme} hidden={crosshair_hidden} projectile={projectile} mode={}",
)

# --- 21. H15: a tap's point rides its own queued click to the action that
# consumes it. The H14 `mcpe_tap_aim` cell is gone: it was one global slot,
# cleared by every idle poll and overwritten by a second tap.
input_queue_rs = CRATES / "horizon-client-input" / "src" / "input_queue.rs"
interaction_input_rs = CRATES / "horizon-client-input" / "src" / "interaction_input.rs"
first_person_rs = CLIENT / "src" / "first_person.rs"
native_presses_rs = CLIENT / "src" / "game" / "modding" / "native_mapping_presses.rs"
remote_mod_rs = CLIENT / "src" / "game" / "network" / "remote" / "mod.rs"

# 21a. ClickQueue: one entry per queued click, each carrying the surface point
# its touch tap aimed at (`None` for an ordinary crosshair click).
replace_once(
    input_queue_rs,
    "/// The clicks of one button waiting for the tick: a count, bounded as a queue is.\n"
    "#[derive(Clone, Copy, Debug)]\n"
    "pub struct ClickQueue {\n"
    "    count: u32,\n"
    "    limits: QueueLimits,\n"
    "    refused: bool,\n"
    "}\n",
    "/// The clicks of one button waiting for the tick: one entry per click,\n"
    "/// bounded as a queue is. A click can carry the surface point (`[f32; 2]`,\n"
    "/// normalized to the surface) a touch tap aimed at: it travels with that\n"
    "/// click through partial drains and merges, so an idle poll or another\n"
    "/// click can neither clear it nor take it. `None` is an ordinary click and\n"
    "/// acts along the crosshair; mouse, keyboard, controller and mod clicks all\n"
    "/// press `None`.\n"
    "#[derive(Clone, Debug)]\n"
    "pub struct ClickQueue {\n"
    "    points: std::collections::VecDeque<Option<[f32; 2]>>,\n"
    "    limits: QueueLimits,\n"
    "    refused: bool,\n"
    "}\n",
    "pub struct ClickQueue {\n    points: std::collections::VecDeque<Option<[f32; 2]>>,",
)
replace_once(
    input_queue_rs,
    "    pub const fn new(limits: QueueLimits) -> Self {\n"
    "        Self {\n"
    "            count: 0,\n"
    "            limits,\n"
    "            refused: false,\n"
    "        }\n"
    "    }\n"
    "    fn max(&self) -> u32 {\n"
    "        u32::try_from(self.limits.max_len).unwrap_or(u32::MAX)\n"
    "    }\n"
    "    /// One more click; at the maximum it is refused.\n"
    "    pub fn press(&mut self) {\n"
    "        self.add(1);\n"
    "    }\n"
    "    fn add(&mut self, clicks: u32) {\n"
    "        let count = self.count.saturating_add(clicks).min(self.max());\n"
    "        if count - self.count < clicks {\n"
    "            refuse(&mut self.refused, self.limits);\n"
    "        }\n"
    "        self.count = count;\n"
    "    }\n"
    "    /// The clicks this tick acts on, at most `per_tick`; the rest stay queued.\n"
    "    pub fn take_tick(&mut self) -> u32 {\n"
    "        let taken = self\n"
    "            .count\n"
    "            .min(u32::try_from(self.limits.per_tick).unwrap_or(u32::MAX));\n"
    "        self.count -= taken;\n"
    "        taken\n"
    "    }\n"
    "    /// Add the clicks of `other`, queued after these.\n"
    "    pub fn merge(&mut self, other: Self) {\n"
    "        self.refused |= other.refused;\n"
    "        self.add(other.count);\n"
    "    }\n"
    "    /// Drop every click.\n"
    "    pub fn clear(&mut self) {\n"
    "        self.count = 0;\n"
    "    }\n"
    "    /// Replace the queued count, respecting the same bound and diagnostic as\n"
    "    /// `press`/`merge`. Used when a native hook replaces this tick's input.\n"
    "    pub fn set_count(&mut self, count: u32) {\n"
    "        let clamped = count.min(self.max());\n"
    "        if clamped < count {\n"
    "            refuse(&mut self.refused, self.limits);\n"
    "        }\n"
    "        self.count = clamped;\n"
    "    }\n"
    "    /// The queued clicks.\n"
    "    pub fn count(&self) -> u32 {\n"
    "        self.count\n"
    "    }\n",
    "    pub const fn new(limits: QueueLimits) -> Self {\n"
    "        Self {\n"
    "            points: std::collections::VecDeque::new(),\n"
    "            limits,\n"
    "            refused: false,\n"
    "        }\n"
    "    }\n"
    "    fn max(&self) -> u32 {\n"
    "        u32::try_from(self.limits.max_len).unwrap_or(u32::MAX)\n"
    "    }\n"
    "    /// One more click; at the maximum it is refused.\n"
    "    pub fn press(&mut self) {\n"
    "        self.press_point(None);\n"
    "    }\n"
    "    /// One more click that acts on the surface point `point` when its tick\n"
    "    /// comes (`None` is `press`). A touch tap's point stays with this click\n"
    "    /// alone: later presses and partial drains keep their own entries.\n"
    "    pub fn press_at(&mut self, point: Option<[f32; 2]>) {\n"
    "        self.press_point(point);\n"
    "    }\n"
    "    fn press_point(&mut self, point: Option<[f32; 2]>) {\n"
    "        if self.points.len() as u32 >= self.max() {\n"
    "            refuse(&mut self.refused, self.limits);\n"
    "        } else {\n"
    "            self.points.push_back(point);\n"
    "        }\n"
    "    }\n"
    "    /// The clicks this tick acts on, at most `per_tick`; the rest stay queued.\n"
    "    pub fn take_tick(&mut self) -> u32 {\n"
    "        self.take_tick_points().len() as u32\n"
    "    }\n"
    "    /// The clicks `take_tick` takes, oldest first, each with the point it was\n"
    "    /// pressed at. Count and points come from one drain, so they cannot\n"
    "    /// diverge.\n"
    "    pub fn take_tick_points(&mut self) -> Vec<Option<[f32; 2]>> {\n"
    "        let taken = self.points.len().min(self.limits.per_tick);\n"
    "        self.points.drain(..taken).collect()\n"
    "    }\n"
    "    /// Add the clicks of `other`, queued after these with their points.\n"
    "    pub fn merge(&mut self, other: Self) {\n"
    "        self.refused |= other.refused;\n"
    "        for point in other.points {\n"
    "            self.press_point(point);\n"
    "        }\n"
    "    }\n"
    "    /// Drop every click.\n"
    "    pub fn clear(&mut self) {\n"
    "        self.points.clear();\n"
    "    }\n"
    "    /// Replace the queued count, respecting the same bound and diagnostic as\n"
    "    /// `press`/`merge`. Used when a native hook replaces this tick's input;\n"
    "    /// added clicks are ordinary ones, and a shorter count drops the newest\n"
    "    /// clicks with their points.\n"
    "    pub fn set_count(&mut self, count: u32) {\n"
    "        let clamped = count.min(self.max());\n"
    "        if clamped < count {\n"
    "            refuse(&mut self.refused, self.limits);\n"
    "        }\n"
    "        while self.points.len() as u32 > clamped {\n"
    "            self.points.pop_back();\n"
    "        }\n"
    "        while (self.points.len() as u32) < clamped {\n"
    "            self.points.push_back(None);\n"
    "        }\n"
    "    }\n"
    "    /// The queued clicks.\n"
    "    pub fn count(&self) -> u32 {\n"
    "        self.points.len() as u32\n"
    "    }\n",
    "    pub fn take_tick_points(&mut self) -> Vec<Option<[f32; 2]>> {",
)
# HotbarQueue: a non-Copy ClickQueue, so the slots are built, not repeated.
replace_once(
    input_queue_rs,
    "    pub const fn new(limits: QueueLimits) -> Self {\n"
    "        let per_slot = QueueLimits {\n"
    "            per_tick: 1,\n"
    "            ..limits\n"
    "        };\n"
    "        Self {\n"
    "            slots: [ClickQueue::new(per_slot); HOTBAR_SLOTS],\n"
    "            next_slot: 0,\n"
    "        }\n"
    "    }\n",
    "    pub fn new(limits: QueueLimits) -> Self {\n"
    "        let per_slot = QueueLimits {\n"
    "            per_tick: 1,\n"
    "            ..limits\n"
    "        };\n"
    "        Self {\n"
    "            slots: std::array::from_fn(|_| ClickQueue::new(per_slot)),\n"
    "            next_slot: 0,\n"
    "        }\n"
    "    }\n",
    "            slots: std::array::from_fn(|_| ClickQueue::new(per_slot)),",
)

# 21a2. ClickQueue's unit test wrote the removed `count` field directly; with
# the points deque as the only storage the same bounds hold via set_count/press.
replace_once(
    input_queue_rs,
    "        let mut more = ClickQueue::new(SMALL);\n"
    "        more.count = 7;\n"
    "        clicks.merge(more);\n"
    "        assert_eq!(clicks.count(), 8);\n"
    "        let mut huge = ClickQueue::new(QueueLimits {\n"
    "            max_len: usize::MAX,\n"
    "            ..SMALL\n"
    "        });\n"
    "        huge.count = u32::MAX - 1;\n"
    "        huge.press();\n"
    "        huge.press();\n"
    "        assert_eq!(huge.count(), u32::MAX);\n",
    "        let mut more = ClickQueue::new(SMALL);\n"
    "        for _ in 0..7 {\n"
    "            more.press();\n"
    "        }\n"
    "        clicks.merge(more);\n"
    "        assert_eq!(clicks.count(), 8);\n"
    "        let mut small = ClickQueue::new(SMALL);\n"
    "        small.set_count(7);\n"
    "        small.press();\n"
    "        small.press();\n"
    "        assert_eq!(small.count(), 8);\n",
    "        small.set_count(7);\n        small.press();",
)

# 21b. HotbarQueue: a ClickQueue is no longer Copy, so neither is it.
replace_once(
    input_queue_rs,
    "#[derive(Clone, Copy, Debug)]\n"
    "pub struct HotbarQueue {\n",
    "#[derive(Clone, Debug)]\n"
    "pub struct HotbarQueue {\n",
    "#[derive(Clone, Debug)]\npub struct HotbarQueue {",
)
# 21c. ClickQueue: an empty copy keeping the limits and refusal latch (for
# `InteractionInput::take_queued`).
replace_once(
    input_queue_rs,
    "    /// The queued clicks.\n"
    "    pub fn count(&self) -> u32 {\n"
    "        self.points.len() as u32\n"
    "    }\n",
    "    /// The queued clicks.\n"
    "    pub fn count(&self) -> u32 {\n"
    "        self.points.len() as u32\n"
    "    }\n"
    "    /// An empty queue with these limits and refusal latch: clearing input\n"
    "    /// must not restart diagnostics during the lifetime of the owning Remote.\n"
    "    pub fn cleared(&self) -> Self {\n"
    "        Self {\n"
    "            points: std::collections::VecDeque::new(),\n"
    "            limits: self.limits,\n"
    "            refused: self.refused,\n"
    "        }\n"
    "    }\n",
    "    pub fn cleared(&self) -> Self {",
)

# 21d. interaction_input.rs: press_at, the two non-Copy adjustments, per-click
# begin_click/end_click around each action, and the trait defaults.
replace_once(
    interaction_input_rs,
    "impl InteractionInput {\n"
    "    pub fn press(&mut self, button: Button) {\n"
    "        self.clicks[button as usize].press();\n"
    "    }\n",
    "impl InteractionInput {\n"
    "    pub fn press(&mut self, button: Button) {\n"
    "        self.clicks[button as usize].press();\n"
    "    }\n"
    "    /// Zeryth H15: one click at the surface point `point` (`None` is `press`).\n"
    "    pub fn press_at(&mut self, button: Button, point: Option<[f32; 2]>) {\n"
    "        self.clicks[button as usize].press_at(point);\n"
    "    }\n",
    "    pub fn press_at(&mut self, button: Button, point: Option<[f32; 2]>) {",
)
replace_once(
    interaction_input_rs,
    "    pub fn take_queued(&mut self) -> Self {\n"
    "        let empty = Self {\n"
    "            clicks: self.clicks.map(|mut clicks| {\n"
    "                clicks.clear();\n"
    "                clicks\n"
    "            }),\n"
    "        };\n"
    "        std::mem::replace(self, empty)\n"
    "    }\n",
    "    pub fn take_queued(&mut self) -> Self {\n"
    "        // Zeryth H15: ClickQueue is no longer Copy, so the empty queues are\n"
    "        // built from the taken ones' limits and latches (`cleared`).\n"
    "        let empty = Self {\n"
    "            clicks: std::array::from_fn(|i| self.clicks[i].cleared()),\n"
    "        };\n"
    "        std::mem::replace(self, empty)\n"
    "    }\n",
    "clicks: std::array::from_fn(|i| self.clicks[i].cleared()),",
)
replace_once(
    interaction_input_rs,
    "    pub fn queued(&self) -> [u32; 3] {\n"
    "        self.clicks.map(|clicks| clicks.count())\n"
    "    }\n",
    "    pub fn queued(&self) -> [u32; 3] {\n"
    "        self.clicks.each_ref().map(|clicks| clicks.count())\n"
    "    }\n",
    "self.clicks.each_ref().map(|clicks| clicks.count())",
)
replace_once(
    interaction_input_rs,
    "    fn release_hit_result(&mut self);\n"
    "    fn using_item(&self) -> bool;\n",
    "    fn release_hit_result(&mut self);\n"
    "    /// Zeryth H15: the surface point of the click about to act (`None` for an\n"
    "    /// ordinary click); the world scopes its aim override for that one action.\n"
    "    fn begin_click(&mut self, _point: Option<[f32; 2]>) {}\n"
    "    fn end_click(&mut self) {}\n"
    "    fn using_item(&self) -> bool;\n",
    "    fn begin_click(&mut self, _point: Option<[f32; 2]>) {}",
)
replace_once(
    interaction_input_rs,
    "            // Up to each button's bound; the rest act on the next ticks (`CLICK_QUEUES`).\n"
    "            let [attack, use_item, pick] = self.clicks.each_mut().map(|c| c.take_tick());\n"
    "            for _ in 0..attack {\n"
    "                instant |= world.start_attack();\n"
    "            }\n"
    "            for _ in 0..use_item {\n"
    "                world.start_use(false);\n"
    "            }\n"
    "            for _ in 0..pick {\n"
    "                world.pick();\n"
    "            }\n",
    "            // Up to each button's bound; the rest act on the next ticks (`CLICK_QUEUES`).\n"
    "            // Zeryth H15: each click's own point scopes the action it queues for.\n"
    "            let [attack, use_item, pick] = self.clicks.each_mut().map(|c| c.take_tick_points());\n"
    "            for point in attack {\n"
    "                world.begin_click(point);\n"
    "                instant |= world.start_attack();\n"
    "                world.end_click();\n"
    "            }\n"
    "            for point in use_item {\n"
    "                world.begin_click(point);\n"
    "                world.start_use(false);\n"
    "                world.end_click();\n"
    "            }\n"
    "            for point in pick {\n"
    "                world.begin_click(point);\n"
    "                world.pick();\n"
    "                world.end_click();\n"
    "            }\n",
    "let [attack, use_item, pick] = self.clicks.each_mut().map(|c| c.take_tick_points());",
)

# 21e. first_person.rs: the HandWorld point hooks and Clicks::tick_points.
replace_once(
    first_person_rs,
    "pub trait HandWorld {\n"
    "    /// What a break keeps of the main-hand stack it began with\n",
    "pub trait HandWorld {\n"
    "    /// Zeryth H15: the surface point of the click about to act (`None` for an\n"
    "    /// ordinary click); a world scopes its aim override for that one action.\n"
    "    fn begin_click(&mut self, _point: Option<[f32; 2]>) {}\n"
    "    fn end_click(&mut self) {}\n"
    "    /// What a break keeps of the main-hand stack it began with\n",
    "    fn begin_click(&mut self, _point: Option<[f32; 2]>) {}\n    fn end_click(&mut self) {}\n    /// What a break keeps of the main-hand stack it began with",
)
replace_once(
    first_person_rs,
    "    pub fn tick(\n"
    "        &mut self,\n"
    "        w: &mut impl HandWorld<Held = H>,\n"
    "        attack_clicks: u32,\n"
    "        use_clicks: u32,\n"
    "        attack_down: bool,\n"
    "        use_down: bool,\n"
    "    ) {\n"
    "        if self.right_click_delay > 0 {\n"
    "            self.right_click_delay -= 1;\n"
    "        }\n"
    "        let mut instant = false;\n"
    "        if w.using_item() {\n"
    "            if !use_down {\n"
    "                w.release_using();\n"
    "            }\n"
    "        } else {\n"
    "            for _ in 0..attack_clicks {\n"
    "                instant |= self.start_attack(w);\n"
    "            }\n"
    "            for _ in 0..use_clicks {\n"
    "                self.start_use_item(w);\n"
    "            }\n"
    "        }\n"
    "        if use_down && self.right_click_delay == 0 && !w.using_item() {\n"
    "            self.start_use_item(w);\n"
    "        }\n"
    "        self.continue_attack(w, !instant && attack_down);\n"
    "        if self.miss_time > 0 {\n"
    "            self.miss_time -= 1;\n"
    "        }\n"
    "    }\n",
    "    pub fn tick(\n"
    "        &mut self,\n"
    "        w: &mut impl HandWorld<Held = H>,\n"
    "        attack_clicks: u32,\n"
    "        use_clicks: u32,\n"
    "        attack_down: bool,\n"
    "        use_down: bool,\n"
    "    ) {\n"
    "        let no_attack: Vec<Option<[f32; 2]>> = vec![None; attack_clicks as usize];\n"
    "        let no_use: Vec<Option<[f32; 2]>> = vec![None; use_clicks as usize];\n"
    "        self.tick_points(w, &no_attack, &no_use, attack_down, use_down);\n"
    "    }\n"
    "    /// Zeryth H15: `tick` for clicks that may carry the surface point a touch\n"
    "    /// tap aimed at; each click's point arms `begin_click`/`end_click` around\n"
    "    /// its own action only, and held repeats act with no point.\n"
    "    pub fn tick_points(\n"
    "        &mut self,\n"
    "        w: &mut impl HandWorld<Held = H>,\n"
    "        attack_points: &[Option<[f32; 2]>],\n"
    "        use_points: &[Option<[f32; 2]>],\n"
    "        attack_down: bool,\n"
    "        use_down: bool,\n"
    "    ) {\n"
    "        if self.right_click_delay > 0 {\n"
    "            self.right_click_delay -= 1;\n"
    "        }\n"
    "        let mut instant = false;\n"
    "        if w.using_item() {\n"
    "            if !use_down {\n"
    "                w.release_using();\n"
    "            }\n"
    "        } else {\n"
    "            for point in attack_points {\n"
    "                w.begin_click(*point);\n"
    "                instant |= self.start_attack(w);\n"
    "                w.end_click();\n"
    "            }\n"
    "            for point in use_points {\n"
    "                w.begin_click(*point);\n"
    "                self.start_use_item(w);\n"
    "                w.end_click();\n"
    "            }\n"
    "        }\n"
    "        if use_down && self.right_click_delay == 0 && !w.using_item() {\n"
    "            self.start_use_item(w);\n"
    "        }\n"
    "        self.continue_attack(w, !instant && attack_down);\n"
    "        if self.miss_time > 0 {\n"
    "            self.miss_time -= 1;\n"
    "        }\n"
    "    }\n",
    "    pub fn tick_points(",
)

# 21f. hand.rs: local sink — points from the queues, the tap-aware attack-range
# ray, and GameHands' begin_click/end_click.
replace_once(
    hand_rs,
    "        let eye = v3(self.eye_position()?);\n"
    "        let look = v3(super::view_vector(self.yaw, self.pitch));\n",
    "        // Zeryth H15: the aim ray, which a tap click scopes to its own point.\n"
    "        let (eye, look) = self.aim()?;\n"
    "        let eye = v3(eye);\n"
    "        let look = v3(look);\n",
    "the aim ray, which a tap click scopes",
)
replace_once(
    hand_rs,
    "            let attack_clicks = self.hand_input.attack.take_tick();\n"
    "            let use_clicks = self.hand_input.use_item.take_tick();\n"
    "            let mut world = GameHands {\n"
    "                game: self,\n"
    "                error: None,\n"
    "            };\n"
    "            clicks.tick(&mut world, attack_clicks, 0, down, false);\n",
    "            // Zeryth H15: each queued click carries the point its tap aimed at.\n"
    "            let attack_points = self.hand_input.attack.take_tick_points();\n"
    "            let use_points = self.hand_input.use_item.take_tick_points();\n"
    "            let mut world = GameHands {\n"
    "                game: self,\n"
    "                error: None,\n"
    "            };\n"
    "            clicks.tick_points(&mut world, &attack_points, &[], down, false);\n",
    "let attack_points = self.hand_input.attack.take_tick_points();",
)
replace_once(
    hand_rs,
    "            let mut used = Ok(());\n"
    "            for _ in 0..use_clicks {\n"
    "                if self.using.is_some() {\n"
    "                    break;\n"
    "                }\n"
    "                used = self.use_with_hand();\n",
    "            let mut used = Ok(());\n"
    "            for point in use_points {\n"
    "                if self.using.is_some() {\n"
    "                    break;\n"
    "                }\n"
    "                // Zeryth H15: this use click acts at its own tap point.\n"
    "                used = self.with_tap_aim(point, |g| g.use_with_hand());\n",
    "used = self.with_tap_aim(point, |g| g.use_with_hand());",
)
replace_once(
    hand_rs,
    "impl HandWorld for GameHands<'_, '_> {\n"
    "    type Held = Option<ItemStack>;\n",
    "impl HandWorld for GameHands<'_, '_> {\n"
    "    type Held = Option<ItemStack>;\n"
    "    fn begin_click(&mut self, point: Option<[f32; 2]>) {\n"
    "        self.game.set_tap_aim(point);\n"
    "    }\n"
    "    fn end_click(&mut self) {\n"
    "        self.game.set_tap_aim(None);\n"
    "    }\n",
    "        self.game.set_tap_aim(point);",
)

# 21g. remote/mod.rs: RemoteInputWorld scopes the same point per click.
replace_once(
    remote_mod_rs,
    "impl horizon_client::interaction_input::InteractionWorld for RemoteInputWorld<'_, '_> {\n"
    "    fn pick_hit_result(&mut self) {\n"
    "        self.0.pick_tick_targets();\n"
    "    }\n",
    "impl horizon_client::interaction_input::InteractionWorld for RemoteInputWorld<'_, '_> {\n"
    "    fn begin_click(&mut self, point: Option<[f32; 2]>) {\n"
    "        self.0.set_tap_aim(point);\n"
    "    }\n"
    "    fn end_click(&mut self) {\n"
    "        self.0.set_tap_aim(None);\n"
    "    }\n"
    "    fn pick_hit_result(&mut self) {\n"
    "        self.0.pick_tick_targets();\n"
    "    }\n",
    "impl horizon_client::interaction_input::InteractionWorld for RemoteInputWorld<'_, '_> {\n    fn begin_click",
)

# 21h. game.rs: the per-click aim cells, the scoped helpers, the tap-aware aim
# ray, and the cached tick picks bypassed for a tap's own action.
replace_once(
    game_rs,
    "    zeryth_jni_touch: std::cell::Cell<bool>,\n",
    "    zeryth_jni_touch: std::cell::Cell<bool>,\n"
    "    /// Zeryth H15: the surface point of the click being acted on, armed only\n"
    "    /// for that one action (`aim` aims along it; never between ticks).\n"
    "    tap_aim: std::cell::Cell<Option<[f32; 2]>>,\n"
    "    /// Zeryth H15: the surface point for the next queued click, set only\n"
    "    /// around a tap's synchronous press dispatch.\n"
    "    tap_click_point: std::cell::Cell<Option<[f32; 2]>>,\n",
    "    tap_aim: std::cell::Cell<Option<[f32; 2]>>,\n    /// Zeryth H15: the surface point for the next queued click",
)
replace_once(
    game_init_rs,
    "            zeryth_jni_touch: Default::default(),\n",
    "            zeryth_jni_touch: Default::default(),\n"
    "            tap_aim: Default::default(),\n"
    "            tap_click_point: Default::default(),\n",
    "            tap_aim: Default::default(),\n            tap_click_point: Default::default(),",
)
replace_once(
    game_raycast_rs,
    "    pub(super) fn aim(&self) -> Option<([f64; 3], [f64; 3])> {\n"
    "        let (eye, dir) = self.view_aim()?;\n"
    "        Some((eye, self.crosshair_direction(eye).unwrap_or(dir)))\n"
    "    }\n",
    "    /// Zeryth H15: run one click action with `point` as its aim surface point\n"
    "    /// (`None`: the ordinary camera aim), restoring the previous point after\n"
    "    /// it returns, early returns included.\n"
    "    pub(in crate::game) fn with_tap_aim<R>(\n"
    "        &mut self,\n"
    "        point: Option<[f32; 2]>,\n"
    "        action: impl FnOnce(&mut Self) -> R,\n"
    "    ) -> R {\n"
    "        let previous = self.tap_aim.replace(point);\n"
    "        let out = action(self);\n"
    "        self.tap_aim.set(previous);\n"
    "        out\n"
    "    }\n"
    "    /// Zeryth H15: arm or clear the active click's surface point, for the\n"
    "    /// per-click sinks whose action runs behind a trait world.\n"
    "    pub(in crate::game) fn set_tap_aim(&self, point: Option<[f32; 2]>) {\n"
    "        self.tap_aim.set(point);\n"
    "    }\n"
    "    /// Zeryth H15: the live surface point of an MCPE long-press hold while\n"
    "    /// the finger stays down, independent of any queued click.\n"
    "    fn held_touch_aim(&self) -> Option<[f32; 2]> {\n"
    "        if !self.mcpe_touch_active()\n"
    "            || self.touch_controls.crosshair()\n"
    "            || !self.touch_controls.holding\n"
    "        {\n"
    "            return None;\n"
    "        }\n"
    "        self.touch_controls.aim\n"
    "    }\n"
    "    pub(super) fn aim(&self) -> Option<([f64; 3], [f64; 3])> {\n"
    "        // Zeryth H15: a touch click aims through its own surface point\n"
    "        // (`screen_direction`) for the one action that consumes it; a\n"
    "        // long-press hold aims at the held finger's point. Crosshair, split\n"
    "        // and projectile aim never take a touch point (defense in depth:\n"
    "        // `mcpe_dispatch_tap` passes None in those schemes).\n"
    "        if let Some(point) = self\n"
    "            .tap_aim\n"
    "            .get()\n"
    "            .filter(|_| !self.touch_controls.crosshair())\n"
    "            .or_else(|| self.held_touch_aim())\n"
    "        {\n"
    "            let (origin, yaw, pitch) = if let Some(e) = self.spectated_camera_snapshot() {\n"
    "                let [x, y, z] = e.position;\n"
    "                ([x, y + f64::from(e.eye_height), z], e.y_rot, e.x_rot)\n"
    "            } else {\n"
    "                (self.eye_position()?, self.yaw, self.pitch)\n"
    "            };\n"
    "            let fov = self.fov_degrees(1.0, origin);\n"
    "            let [width, height] = self\n"
    "                .renderer\n"
    "                .as_ref()\n"
    "                .map_or([1, 1], |r| [r.config.width.max(1), r.config.height.max(1)]);\n"
    "            let dir = horizon_client_render::touch::screen_direction(\n"
    "                pick_view_vector(yaw, pitch),\n"
    "                pick_view_vector(yaw, pitch - 90.0),\n"
    "                point,\n"
    "                f64::from(width) / f64::from(height),\n"
    "                f64::from(fov),\n"
    "            );\n"
    "            return Some((origin, dir));\n"
    "        }\n"
    "        let (eye, dir) = self.view_aim()?;\n"
    "        Some((eye, self.crosshair_direction(eye).unwrap_or(dir)))\n"
    "    }\n",
    "    pub(in crate::game) fn with_tap_aim<R>(",
)
# 21i. native_mapping_presses.rs: the click the tap's press queues carries the
# point left by mcpe_dispatch_tap.
replace_once(
    native_presses_rs,
    "    pub(super) fn mouse_mapping_click(&mut self, button: MouseButton) {\n"
    "        use horizon_client::interaction_input::Button;\n"
    "        if button == MouseButton::Right {\n",
    "    pub(super) fn mouse_mapping_click(&mut self, button: MouseButton) {\n"
    "        use horizon_client::interaction_input::Button;\n"
    "        // Zeryth H15: the tap's surface point, set only around its own\n"
    "        // synchronous press dispatch, rides the click this queues.\n"
    "        let tap_point = self.tap_click_point.take();\n"
    "        if button == MouseButton::Right {\n",
    "let tap_point = self.tap_click_point.take();",
)
replace_once(
    native_presses_rs,
    "            remote.input.press(input);\n"
    "            return;\n",
    "            remote.input.press_at(input, tap_point);\n"
    "            return;\n",
    "remote.input.press_at(input, tap_point);",
)
replace_once(
    native_presses_rs,
    "            MouseButton::Left => self.hand_input.attack.press(),\n",
    "            MouseButton::Left => self.hand_input.attack.press_at(tap_point),\n",
    "MouseButton::Left => self.hand_input.attack.press_at(tap_point),",
)
replace_once(
    native_presses_rs,
    "                if self.using.is_none() {\n"
    "                    self.hand_input.use_item.press();\n"
    "                }\n",
    "                if self.using.is_none() {\n"
    "                    self.hand_input.use_item.press_at(tap_point);\n"
    "                }\n",
    "self.hand_input.use_item.press_at(tap_point);",
)

# 21j. pad/mod.rs: the tap passes its own point into the press, and the
# entity-first short-tap check reads it too.
replace_once(
    pad_rs,
    "    fn mcpe_dispatch_tap(&mut self, held_use: bool) {\n"
    "        if held_use {\n"
    "            return;\n"
    "        }\n"
    "        let button = if self.using.is_none() && self.pick_entity_hit().is_some() {\n"
    "            MouseButton::Left\n"
    "        } else if self.mcpe_rocket_boost() {\n"
    "            return;\n"
    "        } else {\n"
    "            MouseButton::Right\n"
    "        };\n"
    "        for pressed in [true, false] {\n"
    "            if let Err(error) = self.mouse_mapping(button, pressed, Source::Keyboard) {\n"
    "                log::warn!(\"Zeryth MCPE tap: {error}\");\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "    fn mcpe_dispatch_tap(&mut self, held_use: bool, aim: Option<[f32; 2]>) {\n"
    "        if held_use {\n"
    "            return;\n"
    "        }\n"
    "        // Zeryth H15: the entity-first choice reads the tap's own aim, as\n"
    "        // Starling checks the entity before held-use suppression.\n"
    "        let entity = self.with_tap_aim(aim, |g| g.pick_entity_hit().is_some());\n"
    "        let button = if self.using.is_none() && entity {\n"
    "            MouseButton::Left\n"
    "        } else if self.mcpe_rocket_boost() {\n"
    "            return;\n"
    "        } else {\n"
    "            MouseButton::Right\n"
    "        };\n"
    "        for pressed in [true, false] {\n"
    "            // Zeryth H15: the press's queued click carries `aim`; the field\n"
    "            // lives only across this synchronous dispatch and is cleared\n"
    "            // whatever the mapping returns, so no other input can take it.\n"
    "            if pressed {\n"
    "                self.tap_click_point.set(aim);\n"
    "            }\n"
    "            let result = self.mouse_mapping(button, pressed, Source::Keyboard);\n"
    "            self.tap_click_point.set(None);\n"
    "            if let Err(error) = result {\n"
    "                log::warn!(\"Zeryth MCPE tap: {error}\");\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "let entity = self.with_tap_aim(aim, |g| g.pick_entity_hit().is_some());",
)

# 21k. interaction_input.rs unit tests for the per-click point carrier.
replace_once(
    interaction_input_rs,
    "            [\n"
    "                \"held_repeat_input(false,false)\",\n"
    "                \"use_held\",\n"
    "                \"continue_attack(true)\",\n"
    "            ]\n"
    "        );\n"
    "    }\n"
    "}\n",
    "            [\n"
    "                \"held_repeat_input(false,false)\",\n"
    "                \"use_held\",\n"
    "                \"continue_attack(true)\",\n"
    "            ]\n"
    "        );\n"
    "    }\n"
    "}\n"
    "\n"
    "#[cfg(test)]\n"
    "mod zeryth_tap_click_tests {\n"
    "    use super::*;\n"
    "\n"
    "    #[derive(Default)]\n"
    "    struct Picking {\n"
    "        points: Vec<Option<[f32; 2]>>,\n"
    "    }\n"
    "    impl InteractionWorld for Picking {\n"
    "        fn pick_hit_result(&mut self) {}\n"
    "        fn release_hit_result(&mut self) {}\n"
    "        fn begin_click(&mut self, point: Option<[f32; 2]>) {\n"
    "            self.points.push(point);\n"
    "        }\n"
    "        fn using_item(&self) -> bool {\n"
    "            false\n"
    "        }\n"
    "        fn release_using(&mut self) {}\n"
    "        fn start_attack(&mut self) -> bool {\n"
    "            true\n"
    "        }\n"
    "        fn start_use(&mut self, _held: bool) {}\n"
    "        fn pick(&mut self) {}\n"
    "        fn use_delay(&self) -> u32 {\n"
    "            1\n"
    "        }\n"
    "        fn continue_attack(&mut self, _down: bool) {}\n"
    "    }\n"
    "\n"
    "    #[test]\n"
    "    fn a_taps_point_rides_its_own_click() {\n"
    "        let mut input = InteractionInput::default();\n"
    "        input.press_at(Button::Attack, Some([0.25, 0.75]));\n"
    "        input.press(Button::Attack);\n"
    "        input.press_at(Button::Attack, Some([0.5, 0.1]));\n"
    "        let mut world = Picking::default();\n"
    "        input.tick(&mut world, false, false);\n"
    "        assert_eq!(world.points, [Some([0.25, 0.75]), None, Some([0.5, 0.1])]);\n"
    "    }\n"
    "\n"
    "    #[test]\n"
    "    fn a_native_count_override_keeps_the_points_it_keeps() {\n"
    "        let mut input = InteractionInput::default();\n"
    "        input.press_at(Button::Use, Some([0.1, 0.2]));\n"
    "        input.press(Button::Use);\n"
    "        input.set_queued(Button::Use, 1);\n"
    "        let mut world = Picking::default();\n"
    "        input.tick(&mut world, false, false);\n"
    "        assert_eq!(world.points, [Some([0.1, 0.2])]);\n"
    "        // Growing with an override adds ordinary clicks, never a stale point.\n"
    "        input.set_queued(Button::Use, 2);\n"
    "        let mut world = Picking::default();\n"
    "        input.tick(&mut world, false, false);\n"
    "        assert_eq!(world.points, [None, None]);\n"
    "    }\n"
    "\n"
    "    #[test]\n"
    "    fn a_partial_drain_keeps_the_remaining_points() {\n"
    "        let mut input = InteractionInput::default();\n"
    "        for i in 0..65 {\n"
    "            input.press_at(Button::Attack, Some([i as f32 / 100.0, 0.5]));\n"
    "        }\n"
    "        let mut first = Picking::default();\n"
    "        input.tick(&mut first, false, false);\n"
    "        assert_eq!(first.points.len(), 64);\n"
    "        assert_eq!(first.points[0], Some([0.0, 0.5]));\n"
    "        assert_eq!(first.points[63], Some([0.63, 0.5]));\n"
    "        let mut second = Picking::default();\n"
    "        input.tick(&mut second, false, false);\n"
    "        assert_eq!(second.points, [Some([0.64, 0.5])]);\n"
    "    }\n"
    "}\n",
    "mod zeryth_tap_click_tests {",
)

# --- 21l. Zeryth H16: tap-to-interact aims every action at the finger --------
# Starling's tap scheme aims through the touch point: no crosshair, the block
# outline follows the finger, and attacks, use/place, entity hits and the look
# sent with them all use the finger's ray instead of the tick's cached
# crosshair pick.
game_raycast_rs = CLIENT / "src" / "game" / "loop_split" / "game_raycast.rs"
game_world_tick_rs = CLIENT / "src" / "game" / "loop_split" / "game_world_tick.rs"
use_hand_rs = CLIENT / "src" / "game" / "items" / "use_hand.rs"
remote_use_item_rs = CLIENT / "src" / "game" / "network" / "remote" / "use_item.rs"
remote_use_prediction_rs = CLIENT / "src" / "game" / "network" / "remote" / "use_prediction.rs"
remote_player_state_rs = CLIENT / "src" / "game" / "network" / "remote" / "player_state.rs"

replace_once(
    game_raycast_rs,
    "    /// Zeryth H15: the live surface point of an MCPE long-press hold while\n"
    "    /// the finger stays down, independent of any queued click.\n"
    "    fn held_touch_aim(&self) -> Option<[f32; 2]> {\n"
    "        if !self.mcpe_touch_active()\n"
    "            || self.touch_controls.crosshair()\n"
    "            || !self.touch_controls.holding\n"
    "        {\n"
    "            return None;\n"
    "        }\n"
    "        self.touch_controls.aim\n"
    "    }\n"
    "    pub(super) fn aim(&self) -> Option<([f64; 3], [f64; 3])> {\n"
    "        // Zeryth H15: a touch click aims through its own surface point\n"
    "        // (`screen_direction`) for the one action that consumes it; a\n"
    "        // long-press hold aims at the held finger's point. Crosshair, split\n"
    "        // and projectile aim never take a touch point (defense in depth:\n"
    "        // `mcpe_dispatch_tap` passes None in those schemes).\n"
    "        if let Some(point) = self\n"
    "            .tap_aim\n"
    "            .get()\n"
    "            .filter(|_| !self.touch_controls.crosshair())\n"
    "            .or_else(|| self.held_touch_aim())\n"
    "        {\n"
    "            let (origin, yaw, pitch) = if let Some(e) = self.spectated_camera_snapshot() {\n"
    "                let [x, y, z] = e.position;\n"
    "                ([x, y + f64::from(e.eye_height), z], e.y_rot, e.x_rot)\n"
    "            } else {\n"
    "                (self.eye_position()?, self.yaw, self.pitch)\n"
    "            };\n"
    "            let fov = self.fov_degrees(1.0, origin);\n"
    "            let [width, height] = self\n"
    "                .renderer\n"
    "                .as_ref()\n"
    "                .map_or([1, 1], |r| [r.config.width.max(1), r.config.height.max(1)]);\n"
    "            let dir = horizon_client_render::touch::screen_direction(\n"
    "                pick_view_vector(yaw, pitch),\n"
    "                pick_view_vector(yaw, pitch - 90.0),\n"
    "                point,\n"
    "                f64::from(width) / f64::from(height),\n"
    "                f64::from(fov),\n"
    "            );\n"
    "            return Some((origin, dir));\n"
    "        }\n"
    "        let (eye, dir) = self.view_aim()?;\n"
    "        Some((eye, self.crosshair_direction(eye).unwrap_or(dir)))\n"
    "    }\n",
    "    /// Zeryth H16: the surface point a tap-to-interact finger aims at: a\n"
    "    /// click's own point, else the touch controls' aim (a finger resting on\n"
    "    /// the world, a held block, or the tick's tap point). None outside the\n"
    "    /// tap schemes, in the layout editor or under the launcher overlay.\n"
    "    pub(in crate::game) fn touch_aim_point(&self) -> Option<[f32; 2]> {\n"
    "        if !self.mcpe_touch_active()\n"
    "            || self.touch_controls.crosshair()\n"
    "            || self.touch_controls.editor_active()\n"
    "        {\n"
    "            return None;\n"
    "        }\n"
    "        self.tap_aim.get().or(self.touch_controls.aim)\n"
    "    }\n"
    "    /// Zeryth H16: the ray through `point` from the camera, the camera's own\n"
    "    /// fov and aspect (Starling's touch_aim_dir): the direction is normalized.\n"
    "    fn touch_aim_direction(&self, point: [f32; 2]) -> Option<([f64; 3], [f64; 3])> {\n"
    "        let (origin, yaw, pitch) = if let Some(e) = self.spectated_camera_snapshot() {\n"
    "            let [x, y, z] = e.position;\n"
    "            ([x, y + f64::from(e.eye_height), z], e.y_rot, e.x_rot)\n"
    "        } else {\n"
    "            (self.eye_position()?, self.yaw, self.pitch)\n"
    "        };\n"
    "        let fov = self.fov_degrees(1.0, origin);\n"
    "        let [width, height] = self\n"
    "            .renderer\n"
    "            .as_ref()\n"
    "            .map_or([1, 1], |r| [r.config.width.max(1), r.config.height.max(1)]);\n"
    "        let dir = horizon_client_render::touch::screen_direction(\n"
    "            pick_view_vector(yaw, pitch),\n"
    "            pick_view_vector(yaw, pitch - 90.0),\n"
    "            point,\n"
    "            f64::from(width) / f64::from(height),\n"
    "            f64::from(fov),\n"
    "        );\n"
    "        Some((origin, dir))\n"
    "    }\n"
    "    pub(super) fn aim(&self) -> Option<([f64; 3], [f64; 3])> {\n"
    "        // Zeryth H15/H16: tap-to-interact aims through the finger's surface\n"
    "        // point (`screen_direction`): a click's own point, a resting or\n"
    "        // holding finger, or the tick's tap point. Crosshair, split and the\n"
    "        // editor never take a touch point.\n"
    "        if let Some(point) = self.touch_aim_point() {\n"
    "            return self.touch_aim_direction(point);\n"
    "        }\n"
    "        let (eye, dir) = self.view_aim()?;\n"
    "        Some((eye, self.crosshair_direction(eye).unwrap_or(dir)))\n"
    "    }\n"
    "    /// Zeryth H16: Starling's `touch_aim_rotation`: the yaw and pitch along\n"
    "    /// the finger's ray, kept near the player's own yaw; None when no finger\n"
    "    /// aims. Used for BlockPlaceContext and the server's PlayerRotation.\n"
    "    pub(in crate::game) fn touch_aim_rotation(&self) -> Option<(f32, f32)> {\n"
    "        let (_, dir) = self.touch_aim_direction(self.touch_aim_point()?)?;\n"
    "        let yaw = (-dir[0]).atan2(dir[2]).to_degrees() as f32;\n"
    "        let pitch = (-dir[1]).clamp(-1.0, 1.0).asin().to_degrees() as f32;\n"
    "        let turn = (yaw - self.yaw).rem_euclid(360.0);\n"
    "        let turn = if turn > 180.0 { turn - 360.0 } else { turn };\n"
    "        Some((self.yaw + turn, pitch))\n"
    "    }\n"
    "    /// Zeryth H16: the look an interaction acts with (Starling's\n"
    "    /// `interaction_rotation`): the finger's while tap-to-interact aims at\n"
    "    /// it, else the view's.\n"
    "    pub(in crate::game) fn interaction_rotation(&self) -> (f32, f32) {\n"
    "        self.touch_aim_rotation().unwrap_or((self.yaw, self.pitch))\n"
    "    }\n",
    "pub(in crate::game) fn touch_aim_point(&self) -> Option<[f32; 2]> {",
)

# 21m. pick()/mob_hit() ignore the tick's cached crosshair hit while a finger
# aims (tap-to-interact), so clicks and the outline use the finger's ray.
replace_once(
    game_raycast_rs,
    "        if let client_targeting::Pick::Fixed(hit) = self.crosshair.block.get() {\n"
    "            return hit;\n"
    "        }\n",
    "        // Zeryth H16: a finger aiming (tap-to-interact) picks along its own\n"
    "        // ray, never the tick's cached crosshair hit.\n"
    "        if self.touch_aim_point().is_none()\n"
    "            && let client_targeting::Pick::Fixed(hit) = self.crosshair.block.get()\n"
    "        {\n"
    "            return hit;\n"
    "        }\n",
    "a finger aiming (tap-to-interact) picks along its own",
)
replace_once(
    game_world_tick_rs,
    "    pub(super) fn mob_hit(&self) -> Option<(usize, f64, [f64; 3])> {\n"
    "        if let client_targeting::Pick::Fixed(hit) = self.crosshair.mob {\n",
    "    pub(super) fn mob_hit(&self) -> Option<(usize, f64, [f64; 3])> {\n"
    "        // Zeryth H16: a finger aiming (tap-to-interact) picks along its own\n"
    "        // ray, never the tick's cached crosshair mob.\n"
    "        if self.touch_aim_point().is_none()\n"
    "            && let client_targeting::Pick::Fixed(hit) = self.crosshair.mob\n"
    "        {\n",
    "never the tick's cached crosshair mob",
)

# 21n. use_hand.rs: BlockPlaceContext's player look is the finger's while tap
# to interact aims (Starling interaction_rotation).
replace_once(
    use_hand_rs,
    "            source: PlacementSource::Player {\n"
    "                yaw: self.yaw,\n"
    "                pitch: self.pitch,\n"
    "                sneaking: self.keys.held(Mapping::Sneak),\n"
    "            },\n",
    "            source: {\n"
    "                // Zeryth H16: the look the finger aims with (tap to interact).\n"
    "                let (yaw, pitch) = self.interaction_rotation();\n"
    "                PlacementSource::Player {\n"
    "                    yaw,\n"
    "                    pitch,\n"
    "                    sneaking: self.keys.held(Mapping::Sneak),\n"
    "                }\n"
    "            },\n",
    "let (yaw, pitch) = self.interaction_rotation();",
)

# 21o. use_prediction.rs: the placement preview/can-place contexts use the same
# finger look.
replace_once(
    remote_use_prediction_rs,
    "            source: horizon_world::level::PlacementSource::Player {\n"
    "                yaw: self.yaw,\n"
    "                pitch: self.pitch,\n"
    "                sneaking: self.remote_shift_down(),\n"
    "            },\n"
    "            item: stack.item.to_string(),\n"
    "            can_use_game_master_blocks: self.can_use_game_master_blocks(),\n"
    "        };\n"
    "        self.with_placed_stack(stack, |b, level, live| {\n"
    "            b.block_place_can_place_dry(&mut DryLevel::new(level), live, &ctx)\n",
    "            // Zeryth H16: the first placement preview uses the finger look.\n"
    "            source: {\n"
    "                let (yaw, pitch) = self.interaction_rotation();\n"
    "                horizon_world::level::PlacementSource::Player {\n"
    "                    yaw,\n"
    "                    pitch,\n"
    "                    sneaking: self.remote_shift_down(),\n"
    "                }\n"
    "            },\n"
    "            item: stack.item.to_string(),\n"
    "            can_use_game_master_blocks: self.can_use_game_master_blocks(),\n"
    "        };\n"
    "        self.with_placed_stack(stack, |b, level, live| {\n"
    "            b.block_place_can_place_dry(&mut DryLevel::new(level), live, &ctx)\n",
    "Zeryth H16: the first placement preview uses the finger look",
)
replace_once(
    remote_use_prediction_rs,
    "            source: horizon_world::level::PlacementSource::Player {\n"
    "                yaw: self.yaw,\n"
    "                pitch: self.pitch,\n"
    "                sneaking: self.remote_shift_down(),\n"
    "            },\n"
    "            item: stack.item.to_string(),\n"
    "            can_use_game_master_blocks: self.can_use_game_master_blocks(),\n"
    "        };\n"
    "        let registry = &self.pack.assets.registry.clone();\n",
    "            // Zeryth H16: the second placement preview uses the finger look.\n"
    "            source: {\n"
    "                let (yaw, pitch) = self.interaction_rotation();\n"
    "                horizon_world::level::PlacementSource::Player {\n"
    "                    yaw,\n"
    "                    pitch,\n"
    "                    sneaking: self.remote_shift_down(),\n"
    "                }\n"
    "            },\n"
    "            item: stack.item.to_string(),\n"
    "            can_use_game_master_blocks: self.can_use_game_master_blocks(),\n"
    "        };\n"
    "        let registry = &self.pack.assets.registry.clone();\n",
    "Zeryth H16: the second placement preview uses the finger look",
)

# 21p. use_item.rs: ServerboundUseItem's yaw/pitch is the finger's look while
# aiming (Starling interaction_rotation).
replace_once(
    remote_use_item_rs,
    "        let seq = self.next_sequence();\n"
    "        self.send(S::UseItem(play::UseItem {\n"
    "            hand: hand_id(hand),\n"
    "            sequence: seq,\n"
    "            yaw: self.yaw,\n"
    "            pitch: self.pitch,\n"
    "        }));\n",
    "        let seq = self.next_sequence();\n"
    "        // Zeryth H16: the server takes the look a finger aims with (tap to interact).\n"
    "        let (yaw, pitch) = self.interaction_rotation();\n"
    "        self.send(S::UseItem(play::UseItem {\n"
    "            hand: hand_id(hand),\n"
    "            sequence: seq,\n"
    "            yaw,\n"
    "            pitch,\n"
    "        }));\n",
    "the server takes the look a finger aims with",
)

# 21q. player_state.rs: the PlayerRotation movement packets carry the finger's
# look while aiming, so the server sees the player look at what the tap acts on.
replace_once(
    remote_player_state_rs,
    "        let (yaw, pitch) = (self.yaw, self.pitch);\n"
    "        let riding = self.riding.is_some();\n",
    "        // Zeryth H16: the look a finger aims with (tap to interact) goes to the\n"
    "        // server while it aims, as Starling's interaction_rotation; else the view's.\n"
    "        let (yaw, pitch) = self.interaction_rotation();\n"
    "        let riding = self.riding.is_some();\n",
    "let (yaw, pitch) = self.interaction_rotation();\n        let riding = self.riding.is_some();",
)

# 22. Zeryth H16: the launcher overlay panel routes every Android touch
# through the JNI queue (Game::zeryth_drain), so winit never delivers
# WindowEvent::Touch and App::window_event's H13 Back-button hook never
# fires there. Check the Back tap in zeryth_drain's menu branch before the
# H7 cursor + click synthesis, and keep the Back finger out of the synthesis
# until it lifts so its release cannot click what lies under it.
replace_once(
    pad_rs,
    "            } else {\n"
    "                // Menus/title/pause: replay as the H7 cursor + left-click events.\n"
    "                for event in crate::android_main::touch_events(&touch) {\n",
    "            } else {\n"
    "                // Zeryth H16: the launcher overlay panel takes every Android\n"
    "                // touch and replays it through this JNI queue (never winit's\n"
    "                // WindowEvent::Touch), so the H13 Back-button tap is checked\n"
    "                // here before the H7 cursor + left-click synthesis. The\n"
    "                // finger that pressed Back stays out of the synthesis until\n"
    "                // it lifts, so its release cannot click what lies under it.\n"
    "                static BACK_FINGER: std::sync::atomic::AtomicU64 =\n"
    "                    std::sync::atomic::AtomicU64::new(u64::MAX);\n"
    "                if let winit::event::WindowEvent::Touch(ref back) = touch {\n"
    "                    if self.android_back_button_touch(event_loop, back) {\n"
    "                        BACK_FINGER.store(back.id, std::sync::atomic::Ordering::Relaxed);\n"
    "                        continue;\n"
    "                    }\n"
    "                    if matches!(\n"
    "                        back.phase,\n"
    "                        winit::event::TouchPhase::Ended | winit::event::TouchPhase::Cancelled\n"
    "                    ) && BACK_FINGER\n"
    "                        .compare_exchange(\n"
    "                            back.id,\n"
    "                            u64::MAX,\n"
    "                            std::sync::atomic::Ordering::Relaxed,\n"
    "                            std::sync::atomic::Ordering::Relaxed,\n"
    "                        )\n"
    "                        .is_ok()\n"
    "                    {\n"
    "                        continue;\n"
    "                    }\n"
    "                }\n"
    "                // Menus/title/pause: replay as the H7 cursor + left-click events.\n"
    "                for event in crate::android_main::touch_events(&touch) {\n",
    "Zeryth H16: the launcher overlay panel takes every Android",
)

# --- 23. Zeryth H17: Android on-screen keyboard (Starling's TextMirror port) --
# Android has no working winit IME: winit 0.30.13's Android backend never emits
# WindowEvent::Ime and set_ime_allowed only pokes the decor view. The launcher's
# hidden editor (HorizonTextMirror.java, the port of Starling's TextMirror) gets
# the IME's edits; game/interface/text_mirror.rs mirrors the focused field into
# it (text, cursor/selection, max length, IME flags), applies its edits through
# the field's own typing path, and drives when the keyboard appears: the typing
# screens (chat, sign, book, command block) open it with the screen, the other
# text fields on a tap on the field, a tap beside them or the system Back key
# hides it, and the controls overlay's IME button toggles a keyboard-only editor
# whose edits never reach the game. Fields the editor cannot read (options,
# world options, the block editor, dialogs, the layout editor, mods' own fields)
# keep the incremental path. With the chat open the HUD lifts above the keyboard.

# 23a. ime.rs: on Android, sync_ime drives the mirror's keyboard frame; desktop
# and iOS keep the window's input method.
replace_once(
    ime_rs,
    "    /// Allow the input method only while a text box has focus.\n"
    "    pub(super) fn sync_ime(&mut self) {\n"
    "        let want = self.text_field_focused();\n"
    "        // ios: while a controller plays, its own on-screen keyboard types and the system one\n"
    "        // stays away; a finger on the screen takes over from the pad and brings it up.\n"
    "        #[cfg(target_os = \"ios\")]\n"
    "        let want = want && self.touch_wants_keyboard() && !self.pad.in_use;\n"
    "        if want != self.ime_allowed\n"
    "            && let Some(window) = &self.window\n"
    "        {\n"
    "            window.set_ime_allowed(want);\n"
    "            self.ime_allowed = want;\n"
    "            // The field lost the focus (or a new one took it): the composition\n"
    "            // and the candidate window's place belong to the old one.\n"
    "            self.ime_area = None;\n"
    "            if !want {\n"
    "                preedit::reset();\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "    /// Allow the input method only while a text box has focus.\n"
    "    pub(super) fn sync_ime(&mut self) {\n"
    "        // Zeryth: on Android the on-screen keyboard is driven by the text mirror\n"
    "        // (game/interface/text_mirror.rs): the typing screens open it with the\n"
    "        // screen, the other fields on a tap, and a tap beside them or the system\n"
    "        // Back key hides it. Desktop/iOS keep the window's input method.\n"
    "        #[cfg(target_os = \"android\")]\n"
    "        {\n"
    "            self.zeryth_keyboard_frame();\n"
    "        }\n"
    "        #[cfg(not(target_os = \"android\"))]\n"
    "        {\n"
    "            let want = self.text_field_focused();\n"
    "            // ios: while a controller plays, its own on-screen keyboard types and the system one\n"
    "            // stays away; a finger on the screen takes over from the pad and brings it up.\n"
    "            #[cfg(target_os = \"ios\")]\n"
    "            let want = want && self.touch_wants_keyboard() && !self.pad.in_use;\n"
    "            if want != self.ime_allowed\n"
    "                && let Some(window) = &self.window\n"
    "            {\n"
    "                window.set_ime_allowed(want);\n"
    "                self.ime_allowed = want;\n"
    "                // The field lost the focus (or a new one took it): the composition\n"
    "                // and the candidate window's place belong to the old one.\n"
    "                self.ime_area = None;\n"
    "                if !want {\n"
    "                    preedit::reset();\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "    }\n",
    "self.zeryth_keyboard_frame();",
)

# 23b. game.rs / game_init.rs: the keyboard state (game/interface/text_mirror.rs).
replace_once(
    game_rs,
    "    zeryth_tap_bits: u8,\n",
    "    zeryth_tap_bits: u8,\n"
    "    /// Zeryth: the on-screen keyboard's trigger/mirror state (Android).\n"
    "    zeryth_keyboard: text_mirror::Keyboard,\n",
    "    zeryth_keyboard: text_mirror::Keyboard,",
)
replace_once(
    game_init_rs,
    "            zeryth_tap_bits: 0,\n",
    "            zeryth_tap_bits: 0,\n"
    "            zeryth_keyboard: Default::default(),\n",
    "            zeryth_keyboard: Default::default(),",
)

# 23c. focused_text_field.rs: expose the focused box read/write to the mirror.
replace_once(
    CLIENT / "src" / "game" / "interface" / "focused_text_field.rs",
    "    fn focused_text_edit(&mut self, edited: Option<&TextEdit>) -> Option<TextEdit> {\n",
    "    pub(super) fn focused_text_edit(&mut self, edited: Option<&TextEdit>) -> Option<TextEdit> {\n",
    "pub(super) fn focused_text_edit(",
)

# 23d. game/interface/text_mirror.rs: the mirror and trigger module (the port of
# Starling's game/starling/touch/text_mirror.rs to Horizon's text fields).
TEXT_MIRROR_RS = r"""//! Zeryth: the Android on-screen keyboard's editor (the port of Starling's
//! game/starling/touch/text_mirror.rs to Horizon's text fields).
//!
//! The launcher's hidden EditText (HorizonTextMirror.java, Starling's
//! TextMirror) mirrors the focused text field: its text, cursor and selection,
//! maximum length and IME flags (suggestions, multiline, password, action key).
//! Each edit comes back whole (text and selection) and is set on the field
//! through the field's own typing path; the field's own changes (Tab
//! completion, the history, a line sent, a hardware keyboard) go back to the
//! editor. Fields the editor cannot read (the options pages, the world options,
//! the block editor, dialogs, the layout editor and mods' own fields) keep the
//! incremental path: the editor is shown empty and its edits are replayed
//! through `text_entry` / the screen's own typing.
//!
//! Triggers follow Starling: the typing screens (chat, sign, book, command
//! block) open the keyboard with the screen; the other text fields open it on
//! a tap on the field and a tap beside them closes it; a tap on an unchanged
//! field reopens it; the system Back key hides the keyboard first; the
//! controls overlay's IME button toggles a keyboard-only editor whose edits
//! never reach the game. With the chat open the HUD lifts above the keyboard.
#![allow(dead_code)]

use super::editor_overlay::EditorOverlay;
use super::{Game, Screen, books::BookScreen};
use horizon_client::hud::HudBatch;
use horizon_client::screen_draw::{Measure, TextField};
use winit::keyboard::KeyCode;

/// The editor's flags (HorizonTextMirror.java): autocorrect and suggestions
/// (messages, books, signs), else none (commands, names, searches); several
/// lines; password. The keyboard's action key is in the bits from 8
/// (EditorInfo.IME_ACTION_*).
const SUGGEST: i32 = 1;
const MULTILINE: i32 = 2;
const PASSWORD: i32 = 4;
const SEARCH: i32 = 3 << 8;
const SEND: i32 = 4 << 8;
const NEXT: i32 = 5 << 8;
const DONE: i32 = 6 << 8;

/// The field shown now, as the editor mirrors it.
#[derive(Clone, PartialEq, Eq)]
pub(in crate::game) struct Field {
    /// Which field: another one starts afresh in the editor.
    id: (&'static str, usize),
    text: String,
    /// The cursor and the selection's other end, in characters; None where the
    /// field has none (it types at its end).
    selection: Option<(usize, usize)>,
    /// The most characters it takes, 0 where only its width limits it.
    max: usize,
    flags: i32,
}

impl std::fmt::Debug for Field {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Field")
            .field("id", &self.id)
            .field(
                "text",
                &if self.flags & PASSWORD != 0 {
                    "<hidden>"
                } else {
                    &self.text
                },
            )
            .field("selection", &self.selection)
            .field("max", &self.max)
            .field("flags", &self.flags)
            .finish()
    }
}

/// What the editor is told this frame.
#[derive(Debug, PartialEq, Eq)]
pub(in crate::game) enum Push {
    /// Focused with the keyboard up, holding the field; or holding the field's
    /// own change. The cursor and anchor are -1 to keep the editor's own.
    Show(Field, i32, i32, i32),
    Update(Field, i32, i32, i32),
    /// Put away with the keyboard.
    Hide,
}

/// The editor as the game last told it or heard from it.
#[derive(Default)]
pub(in crate::game) struct Mirror {
    /// What the editor holds; None while it is put away.
    shown: Option<Field>,
    /// The game's last show or update: an edit made before it reaches the game
    /// after it.
    generation: i32,
    /// The show or update the field shown now started with: edits older than
    /// it were made on another field.
    field_generation: i32,
    /// The field the editor was last told about, kept once it is put away: its
    /// last edit may come after (typed just before the back key).
    field: Option<(&'static str, usize)>,
}

impl Mirror {
    /// The field shown now (None: no editor wanted) against what the editor
    /// holds: what to tell it, if anything.
    fn sync(&mut self, field: Option<Field>) -> Option<Push> {
        let Some(field) = field else {
            return self.shown.take().map(|_| Push::Hide);
        };
        let shown = self.shown.as_ref().filter(|s| s.id == field.id);
        if let Some(shown) = shown
            && shown.text == field.text
            && shown.max == field.max
            && shown.flags == field.flags
            && (field.selection.is_none() || field.selection == shown.selection)
        {
            return None;
        }
        let (selection, cursor, anchor) = held(&field, shown);
        let fresh = self.shown.is_none();
        if shown.is_none() {
            self.field_generation = self.generation + 1;
        }
        self.generation += 1;
        let push = if fresh {
            Push::Show(field.clone(), cursor, anchor, self.generation)
        } else {
            Push::Update(field.clone(), cursor, anchor, self.generation)
        };
        self.field = Some(field.id);
        self.shown = Some(Field { selection, ..field });
        Some(push)
    }

    /// An explicit field tap must reopen even a floating keyboard, whose
    /// height stays zero.
    fn sync_requested(&mut self, field: Option<Field>, requested: bool) -> Option<Push> {
        match self.sync(field) {
            Some(Push::Update(f, cursor, anchor, generation)) if requested => {
                Some(Push::Show(f, cursor, anchor, generation))
            }
            None if requested => {
                let f = self.shown.clone()?;
                let (_, cursor, anchor) = held(&f, Some(&f));
                Some(Push::Show(f, cursor, anchor, self.generation))
            }
            push => push,
        }
    }

    /// An edit the editor made on the update `generation` saw: whether it is
    /// for `field`, the field shown now.
    fn takes(&self, generation: i32, field: Option<(&'static str, usize)>) -> bool {
        field.is_some() && field == self.field && generation >= self.field_generation
    }

    /// The editor holds `text` after an edit made on the latest update: what it
    /// holds now.
    fn edited(&mut self, generation: i32, text: &str, cursor: usize, anchor: usize) {
        if generation == self.generation
            && let Some(shown) = &mut self.shown
        {
            shown.text = text.to_owned();
            shown.selection = Some((cursor, anchor));
        }
    }
}

/// The selection the editor holds once told about `field`, and the cursor and
/// anchor to tell it. A field without a cursor types at its end: the editor's
/// goes there when the text changes, and stays where the player put it
/// otherwise.
fn held(field: &Field, shown: Option<&Field>) -> (Option<(usize, usize)>, i32, i32) {
    let index = |i: usize| i.min(i32::MAX as usize) as i32;
    match field.selection {
        Some((c, a)) => (Some((c, a)), index(c), index(a)),
        None => match shown {
            Some(shown) if shown.text == field.text => (shown.selection, -1, -1),
            _ => {
                let len = field.text.chars().count();
                (Some((len, len)), index(len), index(len))
            }
        },
    }
}

/// Android's KEYCODE_* the editor passes on (HorizonTextMirror.key), as winit's.
fn android_key(code: i32) -> Option<KeyCode> {
    Some(match code {
        19 => KeyCode::ArrowUp,
        20 => KeyCode::ArrowDown,
        61 => KeyCode::Tab,
        67 => KeyCode::Backspace,
        92 => KeyCode::PageUp,
        93 => KeyCode::PageDown,
        111 => KeyCode::Escape,
        _ => return None,
    })
}

/// The screen a finger lands on, to tell a tap that opened another one.
#[derive(Clone, Copy, PartialEq, Eq)]
struct ScreenMark {
    screen: std::mem::Discriminant<Screen>,
    title: Option<u64>,
}

/// The on-screen keyboard's state on the game's side.
#[derive(Default)]
pub(in crate::game) struct Keyboard {
    /// The editor's mirror state (a field the editor can read).
    mirror: Mirror,
    /// The keyboard is wanted over the text field shown now: a typing screen
    /// opened, or a tap landed on the field; a tap beside it, the back key or
    /// the field going away end it.
    wanted: bool,
    /// The text field the keyboard was last decided for (`text_context`).
    context: Option<&'static str>,
    /// The on-screen keyboard was asked for (the last frame's decision).
    keyboard: bool,
    /// The keyboard has shown since it was asked for: its height falling to 0
    /// then means the player put it away (the back key), which the game is not
    /// told otherwise.
    ime_seen: bool,
    /// Reissue an explicit show request: floating IMEs can hide without
    /// changing their height.
    keyboard_request: bool,
    /// Where the last finger landed: lifted about there, it was a tap.
    tap_from: Option<[f32; 2]>,
    /// The screen that finger landed on: a tap that opened another one decided
    /// nothing.
    tap_screen: Option<ScreenMark>,
    /// A tap checked after drawing, when even an unknown screen has reported
    /// its focused box.
    field_tap: Option<[f32; 2]>,
    /// The focused widget box the game reported after drawing.
    focused_field: Option<[f32; 4]>,
    // Diff mode: a field the editor cannot read (options, world options, block
    // editor, dialogs, the layout editor, mods' own screens). The editor is
    // shown empty and its edits are replayed through `text_entry` / the
    // screen's own typing.
    diff_active: bool,
    diff_context: &'static str,
    diff_text: String,
    diff_generation: i32,
}

/// Whether the keyboard is wanted after a tap on `context`'s screen: `on` says
/// whether the tap was on the text box (None where its place is not known),
/// `below_line` that it was on/below the chat's line, `was_context` and
/// `was_wanted` the state before it.
fn keyboard_wanted_after_tap(
    context: &str,
    on: Option<bool>,
    below_line: bool,
    was_context: Option<&str>,
    was_wanted: bool,
) -> bool {
    match (context, on) {
        // Its line, above the keyboard, keeps it; a tap on the rest puts it
        // away, and with it away any tap brings it back.
        ("chat", _) => !was_wanted || below_line,
        (_, Some(on)) => on,
        // Its place isn't known (the options' searches, the world options, a
        // mod's field): the tap that focused it opens it, then a tap goes
        // either way.
        (_, None) => was_context != Some(context) || !was_wanted,
    }
}

/// The editor's flags for a field the mirror cannot read: no suggestions, the
/// Done action key.
fn diff_flags(_context: &str) -> i32 {
    DONE
}

/// The text field's value and selection set through its own filter and limit.
fn text_field_set(field: &mut TextField, m: &Measure, text: &str, cursor: usize, anchor: usize) {
    if field.value != text {
        field.move_cursor_to(m, usize::MAX, false);
        field.move_cursor_to(m, 0, true);
        field.insert_text(m, text);
    }
    field.move_cursor_to(m, anchor, false);
    field.move_cursor_to(m, cursor, true);
}

impl Game<'_> {
    /// The focused text field shown now, by name: the chat, a sign, a book, a
    /// command block, the anvil's name, the creative and recipe searches, the
    /// title's forms, the options' searches, the world options' boxes, the
    /// block editor, the social/debug/mod-browser searches, the layout
    /// editor's name field, or a mod's own field.
    pub(in crate::game) fn text_context(&mut self) -> Option<&'static str> {
        if self.touch_controls.editor_wants_keyboard() {
            return Some("editor");
        }
        // A server's dialog takes the input over whatever is under it.
        if self.dialog_open() {
            return self.dialog_typing().then_some("dialog");
        }
        if self.screen == Screen::Chat {
            return Some("chat");
        }
        if let Some(editor) = self.active_editor_overlay() {
            return Some(match editor {
                EditorOverlay::Sign => "sign",
                EditorOverlay::Book => "book",
            });
        }
        if self.command_block_screen.is_some() {
            return Some("command");
        }
        if self.station_typing() {
            return Some("anvil");
        }
        if self.screen == Screen::Creative && self.creative_screen.tab().search {
            return Some("creative");
        }
        if self.recipe_search_focused() {
            return Some("recipe");
        }
        if self.title_input_active()
            && let Some(title) = self.title.as_mut()
            && (title.has_caret_field() || title.focused_field().is_some())
        {
            return Some("title");
        }
        if self.screen == Screen::Options && self.ui.options.typing() {
            return Some("options");
        }
        if self.screen == Screen::WorldOptions && self.world_options_typing() {
            return Some("world");
        }
        if self.screen == Screen::BlockEditor
            && self.block_editor.as_ref().is_some_and(|s| s.text_focused())
        {
            return Some("blockeditor");
        }
        if self.screen == Screen::Social {
            return Some("social");
        }
        if self.screen == Screen::DebugOptions
            && self.debug_options.as_ref().is_some_and(|s| s.search_focused())
        {
            return Some("debug");
        }
        if self.mod_browser_typing() {
            return Some("modbrowser");
        }
        if self.pad_mod_field_focused() {
            return Some("native-field");
        }
        None
    }

    /// The text field shown now as the editor mirrors it; None where there is
    /// none, or one the editor cannot read (diff mode).
    fn mirror_field(&mut self) -> Option<Field> {
        let context = self.text_context()?;
        match context {
            "chat" => {
                let screen = self.ui.chat_screen.as_ref()?;
                let input = &screen.input;
                // Autocorrect would wreck a command's words.
                let flags = if input.value.starts_with('/') {
                    SEND
                } else {
                    SUGGEST | SEND
                };
                Some(Field {
                    id: ("chat", 0),
                    text: input.value.clone(),
                    selection: Some((input.cursor, input.highlight)),
                    max: input.max_length,
                    flags,
                })
            }
            "command" => {
                let screen = self.command_block_screen.as_ref()?;
                let input = &screen.command.input;
                Some(Field {
                    id: ("command", 0),
                    text: input.value.clone(),
                    selection: Some((input.cursor, input.highlight)),
                    max: input.max_length,
                    flags: DONE,
                })
            }
            "sign" => {
                let (line, text, cursor, highlight, max) = self.zeryth_sign_field()?;
                Some(Field {
                    id: ("sign", line),
                    text,
                    selection: Some((cursor, highlight)),
                    max,
                    flags: SUGGEST | NEXT,
                })
            }
            "book" => match self.book.as_ref()? {
                BookScreen::Edit {
                    signing: true,
                    title_edit,
                    ..
                } => Some(Field {
                    id: ("book.title", 0),
                    text: title_edit.value.clone(),
                    selection: Some((title_edit.cursor, title_edit.highlight)),
                    max: title_edit.max_length,
                    flags: SUGGEST | DONE,
                }),
                BookScreen::Edit { page_edit, page, .. } => Some(Field {
                    id: ("book.page", *page),
                    text: page_edit.value.clone(),
                    selection: Some((page_edit.cursor, page_edit.highlight)),
                    max: page_edit.max_length,
                    flags: SUGGEST | MULTILINE,
                }),
                BookScreen::View { .. } => None,
            },
            "anvil" | "creative" | "recipe" | "title" | "social" | "debug" | "modbrowser" => {
                let state = self.focused_text_edit(None)?;
                let (id, flags) = match context {
                    "anvil" => (("anvil", 0), DONE),
                    "creative" => (("creative", 0), SEARCH),
                    "recipe" => (("recipe", 0), SEARCH),
                    "title" => (("title", 0), DONE),
                    "social" => (("social", 0), SEARCH),
                    "debug" => (("debug", 0), SEARCH),
                    _ => (("modbrowser", 0), SEARCH),
                };
                Some(Field {
                    id,
                    text: state.value,
                    selection: Some((state.cursor, state.highlight)),
                    max: state.max_length,
                    flags,
                })
            }
            // Diff-mode contexts (the editor is shown empty; see
            // android_keyboard): options, world options, the block editor,
            // dialogs, the layout editor, mods' own fields.
            _ => None,
        }
    }

    /// The editor's text and selection on the field shown now, through the
    /// field's own typing (its filters and limits hold).
    fn mirror_write(&mut self, text: &str, cursor: usize, anchor: usize) {
        let Some(context) = self.text_context() else {
            return;
        };
        match context {
            "chat" => {
                let m = Measure(&self.gui.atlas.font);
                let c = super::chat::chat_commands(&self.remote, &self.ui.registries);
                if let Some(screen) = self.ui.chat_screen.as_mut() {
                    screen.edit_input(&m, &c, |input| {
                        text_field_set(input, &m, text, cursor, anchor)
                    });
                }
            }
            "command" => {
                let m = Measure(&self.gui.atlas.font);
                let c = super::chat::chat_commands(&self.remote, &self.ui.registries);
                if let Some(screen) = self.command_block_screen.as_mut() {
                    screen.command.edit_input(&m, &c, |input| {
                        text_field_set(input, &m, text, cursor, anchor)
                    });
                }
            }
            "sign" => self.zeryth_sign_write(text, cursor, anchor),
            "book" => self.zeryth_book_write(text, cursor, anchor),
            "anvil" | "creative" | "recipe" | "title" | "social" | "debug" | "modbrowser" => {
                let mut edited = mod_api::client::widgets::TextEdit::new(0);
                edited.value = text.to_owned();
                edited.cursor = cursor;
                edited.highlight = anchor;
                let _ = self.focused_text_edit(Some(&edited));
            }
            _ => {}
        }
    }

    /// A key on the field shown now, as the keyboard's would be: Enter,
    /// Backspace, the history's arrows, Tab.
    fn mirror_key(&mut self, key: KeyCode) {
        match self.text_context() {
            Some("chat") => self.chat_key_code(key, None),
            Some("sign") => self.sign_input(Some(key), None),
            Some("book") => self.book_input(Some(key), None),
            Some("command") => self.command_block_key_code(key, None, None),
            Some("anvil") if key == KeyCode::Backspace => self.station_text(None, true),
            Some("creative") if key == KeyCode::Backspace => self.creative_search_backspace(false),
            Some("recipe") if key == KeyCode::Backspace => self.recipe_text(None, true),
            Some("social") if key == KeyCode::Backspace => self.social_backspace(),
            Some("debug") if key == KeyCode::Backspace => self.debug_options_backspace(),
            Some("modbrowser") if key == KeyCode::Backspace => self.mod_browser_text(None, true),
            Some("title") => match key {
                KeyCode::Enter | KeyCode::NumpadEnter => {
                    if let Some(t) = self.title.as_mut() {
                        t.confirm_edit();
                    }
                }
                KeyCode::Backspace => self.title_edit(None, true),
                KeyCode::Tab => {
                    if let Some(t) = self.title.as_mut() {
                        t.tab();
                    }
                }
                _ => {}
            },
            _ => {}
        }
    }

    /// The keyboard's action key: the field's Enter. Where Enter leaves the
    /// field as it was (a search, a name), the keyboard goes away, as after
    /// Done in any app.
    fn mirror_action(&mut self) {
        let before = self.mirror_field();
        self.mirror_key(KeyCode::Enter);
        if before.is_some() && self.mirror_field() == before {
            self.zeryth_keyboard.wanted = false;
        }
    }

    /// An edit from the editor: set on the field when it is the field the edit
    /// was made on.
    fn mirror_edit(&mut self, text: &str, cursor: usize, anchor: usize, generation: i32) {
        let field = self.mirror_field().map(|f| f.id);
        if !self.zeryth_keyboard.mirror.takes(generation, field) {
            return;
        }
        self.mirror_write(text, cursor, anchor);
        self.zeryth_keyboard.mirror.edited(generation, text, cursor, anchor);
    }

    /// An edit in diff mode (a field the editor cannot read): the common prefix
    /// is kept, the rest backspaced and typed through `text_entry`.
    fn diff_edit(&mut self, text: &str) {
        let common = self
            .zeryth_keyboard
            .diff_text
            .chars()
            .zip(text.chars())
            .take_while(|(a, b)| a == b)
            .count();
        let old_len = self.zeryth_keyboard.diff_text.chars().count();
        for _ in common..old_len {
            let _ = self.text_entry(super::text_entry::TextEntry::Backspace);
        }
        let rest: String = text.chars().skip(common).collect();
        if !rest.is_empty() {
            if self.touch_controls.editor_wants_keyboard() {
                if self.touch_controls.editor_type_text(&rest) {
                    self.drain_editor_notices();
                }
            } else {
                let _ = self.text_entry(super::text_entry::TextEntry::Text(rest.as_str()));
            }
        }
        self.zeryth_keyboard.diff_text = text.to_owned();
    }

    /// The keyboard's action key in diff mode: Enter through `text_entry` (the
    /// layout editor captures it); where it leaves the field as it was, the
    /// keyboard goes away.
    fn diff_action(&mut self) {
        let before = self.text_context();
        if self.touch_controls.editor_wants_keyboard() {
            let _ = self.touch_controls.capture_custom_key_code(KeyCode::Enter);
            self.drain_editor_notices();
        } else {
            let _ = self.text_entry(super::text_entry::TextEntry::Enter);
        }
        if before.is_some() && self.text_context() == before {
            self.zeryth_keyboard.wanted = false;
        }
    }

    /// A key in diff mode: Backspace and Enter edit the field; Escape closes the
    /// keyboard's field (chat, screen, or the layout editor's dialog); the
    /// arrows and Tab go to the screen as key taps.
    fn diff_key(&mut self, code: i32) {
        let Some(key) = android_key(code) else {
            return;
        };
        if self.touch_controls.editor_wants_keyboard() {
            if key == KeyCode::Escape {
                self.touch_controls.request_editor_back();
            } else if key == KeyCode::Backspace {
                self.touch_controls.editor_backspace();
            } else {
                let _ = self.touch_controls.capture_custom_key_code(key);
            }
            self.drain_editor_notices();
            return;
        }
        if key == KeyCode::Escape {
            for down in [true, false] {
                let _ = self.mapped_key_event(KeyCode::Escape, down, false);
            }
        } else if key == KeyCode::Backspace {
            let _ = self.text_entry(super::text_entry::TextEntry::Backspace);
        } else {
            for down in [true, false] {
                let _ = self.mapped_key_event(key, down, false);
            }
        }
    }

    /// The keyboard on Android, each frame once `keyboard` (wanted, the window
    /// focused) is decided: what the editor did applied in order, then the
    /// editor shown, told the field's own changes or put away; or the empty
    /// diff-mode editor for a field it cannot read.
    #[cfg(target_os = "android")]
    pub(in crate::game) fn android_keyboard(&mut self, keyboard: bool) {
        let synced = self.zeryth_keyboard.mirror.shown.is_some();
        let diff = self.zeryth_keyboard.diff_active;
        for event in crate::android_main::zeryth_take_mirror_events() {
            match event {
                crate::android_main::ZerythMirrorEvent::Edit {
                    text,
                    cursor,
                    anchor,
                    generation,
                } => {
                    if synced {
                        self.mirror_edit(&text, cursor, anchor, generation);
                    } else if diff {
                        self.diff_edit(&text);
                    }
                }
                crate::android_main::ZerythMirrorEvent::Action => {
                    if synced {
                        self.mirror_action();
                    } else if diff {
                        self.diff_action();
                    }
                }
                crate::android_main::ZerythMirrorEvent::Key(code) => {
                    if synced {
                        if code == 111 {
                            // Escape goes to the game as a key (closing the
                            // chat or screen); the field going away hides the
                            // keyboard with it.
                            for down in [true, false] {
                                let _ = self.mapped_key_event(KeyCode::Escape, down, false);
                            }
                        } else if let Some(key) = android_key(code) {
                            self.mirror_key(key);
                        }
                    } else if diff {
                        self.diff_key(code);
                    }
                }
            }
        }
        let field = if keyboard { self.mirror_field() } else { None };
        let context = if keyboard { self.text_context() } else { None };
        let diff = keyboard && field.is_none() && context.is_some();
        // Leaving diff mode: put its empty editor away.
        if !diff && self.zeryth_keyboard.diff_active {
            self.zeryth_keyboard.diff_active = false;
            self.zeryth_keyboard.diff_context = "";
            self.zeryth_keyboard.diff_text.clear();
            crate::android_main::zeryth_hide_text_mirror();
        }
        let requested = std::mem::take(&mut self.zeryth_keyboard.keyboard_request);
        let push = self
            .zeryth_keyboard
            .mirror
            .sync_requested(field, requested && keyboard && !diff);
        match &push {
            Some(Push::Show(f, cursor, anchor, generation))
            | Some(Push::Update(f, cursor, anchor, generation)) => {
                let show = matches!(&push, Some(Push::Show(..)));
                let max = f.max.min(i32::MAX as usize) as i32;
                crate::android_main::zeryth_text_mirror(
                    show,
                    &f.text,
                    *cursor,
                    *anchor,
                    max,
                    f.flags,
                    *generation,
                );
            }
            Some(Push::Hide) => crate::android_main::zeryth_hide_text_mirror(),
            None => {}
        }
        // Entering/holding diff mode: show the empty editor for a field the
        // mirror cannot read (and re-show it on an explicit field tap).
        if diff {
            let ctx_id = context.unwrap_or("");
            let kb = &mut self.zeryth_keyboard;
            if !kb.diff_active || kb.diff_context != ctx_id || requested {
                kb.diff_active = true;
                kb.diff_context = ctx_id;
                kb.diff_text.clear();
                kb.diff_generation += 1;
                let flags = diff_flags(ctx_id);
                let generation = kb.diff_generation;
                crate::android_main::zeryth_text_mirror(
                    true,
                    "",
                    0,
                    0,
                    0,
                    flags,
                    generation,
                );
            }
        }
    }

    /// The keyboard's frame: the typing screens open it with the screen, the
    /// other fields on a tap; the system Back key (height falling to 0) and a
    /// tap beside the field hide it.
    #[cfg(target_os = "android")]
    pub(in crate::game) fn zeryth_keyboard_frame(&mut self) {
        let context = self.text_context();
        if context != self.zeryth_keyboard.context {
            self.zeryth_keyboard.context = context;
            self.zeryth_keyboard.wanted =
                matches!(context, Some("chat" | "sign" | "book" | "command" | "editor"));
            // The finger that opened it lifts on the new screen: that is not a
            // tap beside its field.
            if self.zeryth_keyboard.wanted {
                self.zeryth_keyboard.tap_from = None;
            }
        }
        if self.zeryth_keyboard.keyboard {
            if crate::android_main::zeryth_ime_height() > 0 {
                self.zeryth_keyboard.ime_seen = true;
            } else if self.zeryth_keyboard.ime_seen {
                // Put away with the back key: a tap on the field brings it back.
                self.zeryth_keyboard.wanted = false;
                self.zeryth_keyboard.ime_seen = false;
            }
        }
        let keyboard = self.zeryth_keyboard.wanted && self.focused;
        if self.window.is_some() {
            self.android_keyboard(keyboard);
        }
        if keyboard != self.zeryth_keyboard.keyboard && self.window.is_some() {
            self.zeryth_keyboard.keyboard = keyboard;
            self.zeryth_keyboard.ime_seen = false;
        }
    }

    /// The screen the title shows, for telling a tap that opened another one.
    fn zeryth_screen_mark(&self) -> ScreenMark {
        ScreenMark {
            screen: std::mem::discriminant(&self.screen),
            title: self.title.as_ref().map(|t| t.screen_key()),
        }
    }

    /// Whether the cursor is on the text field shown now; None where the
    /// field's place is not known.
    fn zeryth_on_text_field_at(&mut self, cursor: (f32, f32)) -> Option<bool> {
        let gui = self.pointer_metrics()?;
        let size = gui.screen;
        let inside = |r: [f32; 4]| {
            cursor.0 >= r[0]
                && cursor.0 < r[0] + r[2]
                && cursor.1 >= r[1]
                && cursor.1 < r[1] + r[3]
        };
        let context = self.text_context()?;
        match context {
            // The chat's input line, at the bottom (lifted over the keyboard).
            "chat" => Some(cursor.1 >= gui.height - 16.0),
            // SignEditScreen and HangingSignEditScreen's board, around
            // (w / 2, 90..125).
            "sign" => Some(inside([gui.width / 2.0 - 50.0, 60.0, 100.0, 110.0])),
            // BookEditScreen's page text, inside the 192x192 book.
            "book" => Some(inside([gui.width / 2.0 - 66.0, 26.0, 132.0, 140.0])),
            // CommandBlockEditScreen's command box.
            "command" => Some(inside([gui.width / 2.0 - 150.0, 50.0, 300.0, 20.0])),
            // AnvilScreen's name box (62, 24), 103 wide.
            "anvil" => {
                let batch = HudBatch::new(size, self.settings.gui_scale_inputs());
                let (ox, oy) = self.inventory_origin(&batch);
                Some(inside([ox + 60.0, oy + 21.0, 107.0, 16.0]))
            }
            // CreativeModeInventoryScreen's search box (82, 6), 80 wide.
            "creative" => {
                let batch = HudBatch::new(size, self.settings.gui_scale_inputs());
                let (ox, oy) = Self::creative_origin(&batch);
                Some(inside([ox + 80.0, oy + 3.0, 86.0, 14.0]))
            }
            "title" => {
                let rect = self
                    .title
                    .as_ref()
                    .and_then(|t| t.zeryth_field_rect((gui.width, gui.height)));
                rect.map(inside)
            }
            "dialog" => Some(self.dialog_typing()),
            "world" => Some(self.world_options_typing()),
            "native-field" => Some(match self.zeryth_keyboard.focused_field {
                Some(rect) => inside(rect),
                None => self.pad_mod_field_focused(),
            }),
            // Options, the block editor, the layout editor, the social/debug/
            // mod-browser searches: the field's place is not known; the first
            // tap opens the keyboard, then a tap goes either way.
            _ => None,
        }
    }

    /// A tap's effect on the keyboard: on the field it opens it (or keeps the
    /// chat's), beside it it puts it away, and on the chat's message log it
    /// goes away.
    fn zeryth_keyboard_after_tap(&mut self, p: [f32; 2]) {
        let Some(context) = self.text_context() else {
            return;
        };
        let was_context = self.zeryth_keyboard.context;
        let was_wanted = self.zeryth_keyboard.wanted;
        let Some(gui) = self.pointer_metrics() else {
            return;
        };
        let lift = self.zeryth_chat_lift(gui.scale);
        let on = self.zeryth_on_text_field_at((p[0], p[1]));
        let below_line = p[1] + lift >= gui.height - 16.0;
        let wanted = keyboard_wanted_after_tap(context, on, below_line, was_context, was_wanted);
        self.zeryth_keyboard.wanted = wanted;
        // A tap that just focused the field: the frame must not take it for a
        // new screen's and put the keyboard away.
        if wanted {
            self.zeryth_keyboard.context = Some(context);
            self.zeryth_keyboard.keyboard_request = true;
        }
    }

    /// A touch event for the keyboard's tap trigger (menus): a finger that
    /// lands and lifts without dragging is a tap; one that moved is a scroll or
    /// drag and leaves the keyboard as it is.
    pub(in crate::game) fn zeryth_keyboard_touch(&mut self, touch: &winit::event::Touch) {
        let Some(gui) = self.pointer_metrics() else {
            return;
        };
        // As the pointer projects a touch (MouseHandler.getScaledXPos): the
        // same GUI point the click under this finger lands on.
        let (x, y) = gui.project(touch.location).input();
        let p = [x, y];
        // Ten window pixels, in GUI pixels.
        let slop = 10.0 / gui.scale.max(0.001);
        match touch.phase {
            winit::event::TouchPhase::Started => {
                if self.zeryth_keyboard.tap_from.is_none() {
                    self.zeryth_keyboard.tap_from = Some(p);
                    self.zeryth_keyboard.tap_screen = Some(self.zeryth_screen_mark());
                }
            }
            winit::event::TouchPhase::Moved => {
                if let Some(from) = self.zeryth_keyboard.tap_from
                    && (p[0] - from[0]).hypot(p[1] - from[1]) >= slop
                {
                    self.zeryth_keyboard.tap_from = None;
                }
            }
            winit::event::TouchPhase::Ended => {
                let Some(from) = self.zeryth_keyboard.tap_from.take() else {
                    self.zeryth_keyboard.tap_screen = None;
                    return;
                };
                let landed = self.zeryth_keyboard.tap_screen.take();
                if (p[0] - from[0]).hypot(p[1] - from[1]) >= slop {
                    return;
                }
                if landed.is_some_and(|landed| landed != self.zeryth_screen_mark()) {
                    // The screen it opened has a focused box that was not
                    // tapped: nothing asks for the keyboard, and one up for the
                    // screen left goes.
                    self.zeryth_keyboard.wanted = false;
                    self.zeryth_keyboard.field_tap = None;
                    return;
                }
                self.zeryth_keyboard.field_tap = Some(p);
                self.zeryth_keyboard_after_tap(p);
            }
            winit::event::TouchPhase::Cancelled => {
                self.zeryth_keyboard.tap_from = None;
                self.zeryth_keyboard.tap_screen = None;
            }
        }
    }

    /// How far the on-screen keyboard covers the window, in pixels (Android).
    pub(in crate::game) fn zeryth_keyboard_height(&self) -> u32 {
        #[cfg(target_os = "android")]
        if self.zeryth_keyboard.keyboard {
            return crate::android_main::zeryth_ime_height();
        }
        0
    }

    /// The current GUI scale, for lifting pointer coordinates over the keyboard.
    pub(in crate::game) fn zeryth_gui_scale(&self) -> f32 {
        self.renderer.as_ref().map_or(1.0, |r| {
            HudBatch::new(
                [r.config.width, r.config.height],
                self.settings.gui_scale_inputs(),
            )
            .scale
        })
    }

    /// How far, in GUI pixels at `scale`, the chat lifts above the keyboard:
    /// what a point on the screen adds to its height to be where the chat lays
    /// it out.
    pub(in crate::game) fn zeryth_chat_lift(&self, scale: f32) -> f32 {
        let height = self.zeryth_keyboard_height();
        if self.screen != Screen::Chat || height == 0 || scale <= 0.0 {
            return 0.0;
        }
        height as f32 / scale
    }

    /// With the chat open over the on-screen keyboard, the HUD moves up above
    /// it. What reads the pointer over it takes `zeryth_chat_lift` back.
    pub(in crate::game) fn zeryth_lift_over_keyboard(&self, batch: &mut HudBatch) {
        let height = self.zeryth_keyboard_height();
        if self.screen != Screen::Chat || height == 0 {
            return;
        }
        let lift = self.zeryth_chat_lift(batch.scale);
        for vertex in &mut batch.vertices {
            vertex.pos[1] -= lift;
        }
        for (_, blend) in &mut batch.blends {
            if let horizon_client::hud::Blend::Depth(rect) = blend {
                rect[1] = rect[1].saturating_sub(height);
            }
        }
    }
}
"""
text_mirror_path = CLIENT / "src" / "game" / "interface" / "text_mirror.rs"
if text_mirror_path.is_file() and text_mirror_path.read_text(encoding="utf-8") == TEXT_MIRROR_RS:
    print(f"patch: {text_mirror_path.relative_to(ROOT)}: already present")
else:
    text_mirror_path.write_text(TEXT_MIRROR_RS, encoding="utf-8")
    print(f"patch: {text_mirror_path.relative_to(ROOT)}: written")


def append_once(path: pathlib.Path, text: str, marker: str) -> None:
    body = read(path)
    if marker in body:
        print(f"patch: {path.relative_to(ROOT)}: already applied ({marker!r})")
        return
    path.write_text(body + text, encoding="utf-8")
    print(f"patch: {path.relative_to(ROOT)}: appended ({marker!r})")


# 23e. sign_edit.rs / books.rs / title/input.rs: the focused field's state and
# write through its own validators, for the mirror.
append_once(
    CLIENT / "src" / "game" / "interface" / "sign_edit.rs",
    r"""

impl Game<'_> {
    /// Zeryth: the sign editor's focused line box, for the keyboard's editor:
    /// (line, text, cursor, highlight, max length).
    pub(in crate::game) fn zeryth_sign_field(&self) -> Option<(usize, String, usize, usize, usize)> {
        let edit = self.sign_edit.as_ref()?;
        let e = &edit.edit;
        Some((edit.line, e.value.clone(), e.cursor, e.highlight, e.max_length))
    }
    /// Zeryth: the editor's whole text and selection set on the sign line
    /// through its own filter and width check.
    pub(in crate::game) fn zeryth_sign_write(&mut self, text: &str, cursor: usize, anchor: usize) {
        self.sign_change(|edit| {
            if edit.value != text {
                edit.set_value(text);
            }
            edit.set_cursor(anchor, false);
            edit.set_cursor(cursor, true);
        });
    }
}
""",
    "fn zeryth_sign_field(",
)
append_once(
    CLIENT / "src" / "game" / "interface" / "books.rs",
    r"""

impl Game<'_> {
    /// Zeryth: the keyboard editor's text and selection on the book editor's
    /// focused field, through its own filter, limit and line check.
    pub(in crate::game) fn zeryth_book_write(&mut self, text: &str, cursor: usize, anchor: usize) {
        let signing = matches!(&self.book, Some(BookScreen::Edit { signing: true, .. }));
        if signing {
            if let Some(BookScreen::Edit { title, title_edit, .. }) = self.book.as_mut() {
                let before = title_edit.value.clone();
                if title_edit.value != text {
                    title_edit.set_value(text);
                }
                title_edit.set_cursor(anchor, false);
                title_edit.set_cursor(cursor, true);
                if title_edit.value != before {
                    title.clone_from(&title_edit.value);
                }
            }
            return;
        }
        self.page_change(|edit| {
            if edit.value != text {
                edit.set_value(text);
            }
            edit.set_cursor(anchor, false);
            edit.set_cursor(cursor, true);
        });
    }
}
""",
    "fn zeryth_book_write(",
)
append_once(
    CLIENT / "src" / "title" / "input.rs",
    r"""

impl Title {
    /// Zeryth: the focused title field's box on screen, for the keyboard's tap
    /// trigger.
    pub fn zeryth_field_rect(&self, size: (f32, f32)) -> Option<[f32; 4]> {
        self.focused_rect(size)
    }
}
""",
    "fn zeryth_field_rect(",
)

# 23f. Chat lift over the on-screen keyboard (Starling's lift_over_keyboard and
# chat_lift): the HUD batch lifts when the chat is open over the keyboard, the
# cache is not reused while lifted, and the chat's pointer coordinates take the
# lift back.
game_render_frame_rs = CLIENT / "src" / "game" / "loop_split" / "game_render_frame.rs"
replace_once(
    game_render_frame_rs,
    "        self.hud_built(&hud, size, !transient_overlay);\n",
    "        // Zeryth: with the chat open over the on-screen keyboard, the HUD lifts above it.\n"
    "        self.zeryth_lift_over_keyboard(&mut hud);\n"
    "        self.hud_built(&hud, size, !transient_overlay);\n",
    "self.zeryth_lift_over_keyboard(&mut hud);",
)
replace_once(
    ht_rs,
    "        !self.mcpe_touch_active()\n"
    "            && (self.screen == Screen::Playing || self.chat_reusable())\n",
    "        !self.mcpe_touch_active()\n"
    "            && (self.screen == Screen::Playing || self.chat_reusable())\n"
    "            // Zeryth: the HUD is lifted over the on-screen keyboard while the chat is open.\n"
    "            && self.zeryth_keyboard_height() == 0\n",
    "&& self.zeryth_keyboard_height() == 0",
)
replace_once(
    CLIENT / "src" / "game" / "interface" / "chat" / "screen.rs",
    "    pub(super) fn chat_click(&mut self) {\n"
    "        let cursor = self.cursor.input();\n"
    "        let height = self.renderer.as_ref().map_or(720.0, |r| {\n",
    "    pub(super) fn chat_click(&mut self) {\n"
    "        // Zeryth: the chat is drawn lifted over the on-screen keyboard, so the\n"
    "        // point under a finger is that much lower in it.\n"
    "        let lift = self.zeryth_chat_lift(self.zeryth_gui_scale());\n"
    "        let cursor = self.cursor.input();\n"
    "        let cursor = (cursor.0, cursor.1 + lift);\n"
    "        let height = self.renderer.as_ref().map_or(720.0, |r| {\n",
    "let lift = self.zeryth_chat_lift(self.zeryth_gui_scale());",
)
replace_once(
    CLIENT / "src" / "game" / "interface" / "chat" / "screen.rs",
    "    pub(super) fn draw_chat_screen(&mut self, batch: &mut HudBatch) {\n"
    "        let cursor = self.cursor.pixel();\n",
    "    pub(super) fn draw_chat_screen(&mut self, batch: &mut HudBatch) {\n"
    "        // Zeryth: the batch is lifted over the on-screen keyboard at the end of\n"
    "        // the frame (zeryth_lift_over_keyboard); the pointer over it takes the\n"
    "        // lift back.\n"
    "        let lift = self.zeryth_chat_lift(batch.scale);\n"
    "        let cursor = self.cursor.pixel();\n"
    "        let cursor = (cursor.0, cursor.1 + lift);\n",
    "let cursor = (cursor.0, cursor.1 + lift);\n        // A change no key",
)
replace_once(
    CLIENT / "src" / "game" / "interface" / "chat" / "screen.rs",
    "        let mouse = self.cursor.pixel_i32();\n",
    "        let mouse = self.cursor.pixel_i32();\n"
    "        let mouse = (mouse.0, mouse.1 + lift as i32);\n",
    "let mouse = (mouse.0, mouse.1 + lift as i32);",
)
replace_once(
    CLIENT / "src" / "game" / "interface" / "chat.rs",
    "    pub(super) fn chat_scroll(&mut self, amount: f32) {\n"
    "        let cursor = self.cursor.input();\n"
    "        let mouse = (cursor.0.floor() as i32, cursor.1.floor() as i32);\n",
    "    pub(super) fn chat_scroll(&mut self, amount: f32) {\n"
    "        // Zeryth: the chat is drawn lifted over the on-screen keyboard.\n"
    "        let lift = self.zeryth_chat_lift(self.zeryth_gui_scale());\n"
    "        let cursor = self.cursor.input();\n"
    "        let cursor = (cursor.0, cursor.1 + lift);\n"
    "        let mouse = (cursor.0.floor() as i32, cursor.1.floor() as i32);\n",
    "let lift = self.zeryth_chat_lift(self.zeryth_gui_scale());\n        let cursor = self.cursor.input();\n        let cursor = (cursor.0, cursor.1 + lift);",
)

# 23g. Tap triggers: window_input's real touches (menus, MCPE controls absent)
# and the JNI overlay's menu touches (pad/mod.rs, section 24) report taps.
replace_once(
    wh_rs,
    "            for synthetic in crate::android_main::touch_events(&event) {\n"
    "                self.window_input(event_loop, id, synthetic);\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        // ios: fingers drive the touch controls (game/interface/touch_input.rs).\n",
    "            if let WindowEvent::Touch(touch) = &event\n"
    "                && touch.phase != winit::event::TouchPhase::Ended\n"
    "            {\n"
    "                // Zeryth: a tap in a menu opens or closes the on-screen keyboard.\n"
    "                self.zeryth_keyboard_touch(touch);\n"
    "            }\n"
    "            for synthetic in crate::android_main::touch_events(&event) {\n"
    "                self.window_input(event_loop, id, synthetic);\n"
    "            }\n"
    "            // Zeryth: the tap is decided after its click focused the field.\n"
    "            if let WindowEvent::Touch(touch) = &event\n"
    "                && touch.phase == winit::event::TouchPhase::Ended\n"
    "            {\n"
    "                self.zeryth_keyboard_touch(touch);\n"
    "            }\n"
    "            return;\n"
    "        }\n"
    "        // ios: fingers drive the touch controls (game/interface/touch_input.rs).\n",
    "self.zeryth_keyboard_touch(touch);",
)
# --- 24. Zeryth H19: the menu touch pointer (finger scroll, tap on lift) ----
# Out of play the first finger is a desktop mouse (Starling's TouchPointer):
# touch-down just moves the cursor; lifting without dragging clicks on lift;
# a vertical drag becomes synthetic mouse-wheel events sized so a list
# follows the finger (18 GUI px per notch, the game's own LIST_PIXELS_PER_STEP);
# a sideways drag presses, moves and releases (sliders, item drags, creative
# scrollbar). The Options screen needs a clearly sideways drag (dx > 2*dy) to
# move a slider, otherwise the finger scrolls; every other screen scrolls on
# any drag (so a drag never presses a menu button). Inventory/Creative press
# after a 300 ms hold for item drags. Extra fingers are ignored. A finger the
# pointer owns stays the menu's wherever it lifts: its UP landing back in play
# ends the gesture there (a held press is released), the H18 invariant.
replace_once(
    pad_rs,
    "            let touch = winit::event::WindowEvent::Touch(winit::event::Touch {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                phase,\n"
    "                location: position,\n"
    "                force: None,\n"
    "                id: pointer.max(0) as u64,\n"
    "            });\n"
    "            let gameplay = self.screen == Screen::Playing\n",
    "            let touch_id = pointer.max(0) as u64;\n"
    "            let touch_event = winit::event::Touch {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                phase,\n"
    "                location: position,\n"
    "                force: None,\n"
    "                id: touch_id,\n"
    "            };\n"
    "            let keyboard_tap = touch_event.phase == winit::event::TouchPhase::Ended;\n"
    "            if !keyboard_tap {\n"
    "                // Zeryth: a tap in a menu opens or closes the on-screen keyboard.\n"
    "                self.zeryth_keyboard_touch(&touch_event);\n"
    "            }\n"
    "            let touch = winit::event::WindowEvent::Touch(touch_event);\n"
    "            let gameplay = self.screen == Screen::Playing\n",
    "let touch_id = pointer.max(0) as u64;",
)
replace_once(
    pad_rs,
    "            if gameplay {\n"
    "                // In play the overlay's touches are the engine's control touches\n",
    "            if gameplay {\n"
    "                // Zeryth H19: a finger the menu pointer owns (its DOWN took\n"
    "                // the menu branch) is the menu's wherever it lifts: end its\n"
    "                // gesture (a held press is released) and keep it out of\n"
    "                // play. A press left in the physical button set makes every\n"
    "                // later Source::Pad attack release look \"held elsewhere\".\n"
    "                if crate::android_main::zeryth_menu_owned(touch_id) {\n"
    "                    if matches!(\n"
    "                        phase,\n"
    "                        winit::event::TouchPhase::Ended | winit::event::TouchPhase::Cancelled\n"
    "                    ) && let Some(ops) = crate::android_main::zeryth_menu_end(\n"
    "                        touch_id,\n"
    "                        position.x as f32,\n"
    "                        position.y as f32,\n"
    "                        phase == winit::event::TouchPhase::Cancelled,\n"
    "                    ) {\n"
    "                        for op in ops {\n"
    "                            self.zeryth_menu_op(event_loop, window_id, op);\n"
    "                        }\n"
    "                    }\n"
    "                    continue;\n"
    "                }\n"
    "                // In play the overlay's touches are the engine's control touches\n",
    "crate::android_main::zeryth_menu_owned(touch_id)",
)
replace_once(
    pad_rs,
    "                // Menus/title/pause: replay as the H7 cursor + left-click events.\n"
    "                for event in crate::android_main::touch_events(&touch) {\n"
    "                    self.handle_window_event(\n"
    "                        event_loop,\n"
    "                        window_id,\n"
    "                        event,\n"
    "                        super::input_trace::InputOrigin::User,\n"
    "                    );\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "        let look = crate::android_main::zeryth_take_touch_look();\n",
    "                // Zeryth H19: the menu touch pointer (android_main's\n"
    "                // ZerythMenuPointer): a tap clicks on lift, a vertical drag\n"
    "                // scrolls the list under the finger with wheel events sized\n"
    "                // so it follows the finger, and a sideways drag (or a drag\n"
    "                // from a scrollbar, or a hold on an item screen) drags as a\n"
    "                // held mouse button does.\n"
    "                let (px, py) = (position.x as f32, position.y as f32);\n"
    "                let ops = match phase {\n"
    "                    winit::event::TouchPhase::Started => {\n"
    "                        let mut slop = 12.0;\n"
    "                        let mut scroll_scale = 0.5;\n"
    "                        let mut drag = false;\n"
    "                        let mut scroll_only = true;\n"
    "                        let mut slider = false;\n"
    "                        let mut hold_presses = false;\n"
    "                        if let Some(b) = self.pointer_metrics() {\n"
    "                            slop = 12.0 * b.scale;\n"
    "                            scroll_scale = 30.0\n"
    "                                / (18.0\n"
    "                                    * b.scale.max(0.1)\n"
    "                                    * self.settings.mouse_wheel_sensitivity.max(0.01));\n"
    "                            let gui = b.project(position).position;\n"
    "                            let (gx, gy) = (gui.0 as f32, gui.1 as f32);\n"
    "                            match self.screen {\n"
    "                                Screen::Options => {\n"
    "                                    slider = horizon_client_render::widgets::last_targets()\n"
    "                                        .iter()\n"
    "                                        .any(|target| {\n"
    "                                            matches!(\n"
    "                                                target.kind,\n"
    "                                                horizon_client_render::widgets::Kind::Slider { .. }\n"
    "                                            ) && (target.rect[0]..target.rect[0] + target.rect[2])\n"
    "                                                .contains(&gx)\n"
    "                                                && (target.rect[1]..target.rect[1] + target.rect[3])\n"
    "                                                    .contains(&gy)\n"
    "                                        });\n"
    "                                    scroll_only = !slider;\n"
    "                                }\n"
    "                                Screen::Creative => {\n"
    "                                    let mut batch = horizon_client::hud::HudBatch::scratch(b.gui.size);\n"
    "                                    batch.reset_with_gui_size(b.gui);\n"
    "                                    let (ox, oy) = Self::creative_origin(&batch);\n"
    "                                    drag = self.creative_screen.inside_scrollbar(gx - ox, gy - oy);\n"
    "                                    scroll_only = false;\n"
    "                                    hold_presses = true;\n"
    "                                }\n"
    "                                Screen::Inventory => {\n"
    "                                    scroll_only = false;\n"
    "                                    hold_presses = true;\n"
    "                                }\n"
    "                                _ => {}\n"
    "                            }\n"
    "                        }\n"
    "                        crate::android_main::zeryth_menu_start(\n"
    "                            touch_id,\n"
    "                            px,\n"
    "                            py,\n"
    "                            slop,\n"
    "                            scroll_scale,\n"
    "                            drag,\n"
    "                            scroll_only,\n"
    "                            slider,\n"
    "                            hold_presses,\n"
    "                        )\n"
    "                    }\n"
    "                    winit::event::TouchPhase::Moved => {\n"
    "                        crate::android_main::zeryth_menu_move(touch_id, px, py)\n"
    "                    }\n"
    "                    _ => crate::android_main::zeryth_menu_end(\n"
    "                        touch_id,\n"
    "                        px,\n"
    "                        py,\n"
    "                        phase == winit::event::TouchPhase::Cancelled,\n"
    "                    )\n"
    "                    .unwrap_or_default(),\n"
    "                };\n"
    "                for op in ops {\n"
    "                    self.zeryth_menu_op(event_loop, window_id, op);\n"
    "                }\n"
    "                // Zeryth: the tap is decided after its click focused the field.\n"
    "                if keyboard_tap\n"
    "                    && let winit::event::WindowEvent::Touch(ref touch) = touch\n"
    "                {\n"
    "                    self.zeryth_keyboard_touch(touch);\n"
    "                }\n"
    "            }\n"
    "        }\n"
    "        // Zeryth H19: a finger resting on the inventory or creative screen\n"
    "        // presses after 300 ms (item drags), as a held mouse button does.\n"
    "        // Never in play: a finger left over from a closed menu must not\n"
    "        // press the mouse there.\n"
    "        if !(self.screen == Screen::Playing\n"
    "            && self.title.is_none()\n"
    "            && !self.pause\n"
    "            && !self.pad_in_menu())\n"
    "        {\n"
    "            for op in crate::android_main::zeryth_menu_hold() {\n"
    "                self.zeryth_menu_op(event_loop, window_id, op);\n"
    "            }\n"
    "        }\n"
    "        let look = crate::android_main::zeryth_take_touch_look();\n",
    "crate::android_main::zeryth_menu_start(",
)
replace_once(
    pad_rs,
    "    /// Zeryth C3: drain the JNI bridge queues (HorizonActivity's natives feed\n"
    "    /// them from the launcher overlay): touch-settings reload, editor request,\n"
    "    /// held/one-shot custom tokens, synthetic touches and look drags. Runs once\n"
    "    /// per loop iteration at the top of `poll_pads`; the queues live in\n"
    "    /// horizon-client::android_main and never hold a lock across JNI or game\n"
    "    /// logic.\n"
    "    fn zeryth_drain(&mut self, event_loop: &dyn EventLoopCtl) {\n"
    "        if crate::android_main::zeryth_take_touch_reload() {\n",
    "    /// Zeryth H19: one menu touch pointer operation dispatched as the window\n"
    "    /// event it stands for (cursor move, left press/release, wheel).\n"
    "    fn zeryth_menu_op(\n"
    "        &mut self,\n"
    "        event_loop: &dyn EventLoopCtl,\n"
    "        window_id: winit::window::WindowId,\n"
    "        op: crate::android_main::ZerythMenuOp,\n"
    "    ) {\n"
    "        use crate::android_main::ZerythMenuOp;\n"
    "        let event = match op {\n"
    "            ZerythMenuOp::Cursor(x, y) => winit::event::WindowEvent::CursorMoved {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                position: winit::dpi::PhysicalPosition::new(f64::from(x), f64::from(y)),\n"
    "            },\n"
    "            ZerythMenuOp::Press => winit::event::WindowEvent::MouseInput {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                state: winit::event::ElementState::Pressed,\n"
    "                button: winit::event::MouseButton::Left,\n"
    "            },\n"
    "            ZerythMenuOp::Release => winit::event::WindowEvent::MouseInput {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                state: winit::event::ElementState::Released,\n"
    "                button: winit::event::MouseButton::Left,\n"
    "            },\n"
    "            ZerythMenuOp::Wheel(dy) => winit::event::WindowEvent::MouseWheel {\n"
    "                device_id: winit::event::DeviceId::dummy(),\n"
    "                delta: winit::event::MouseScrollDelta::PixelDelta(\n"
    "                    winit::dpi::PhysicalPosition::new(0.0, f64::from(dy)),\n"
    "                ),\n"
    "                phase: winit::event::TouchPhase::Moved,\n"
    "            },\n"
    "        };\n"
    "        self.handle_window_event(\n"
    "            event_loop,\n"
    "            window_id,\n"
    "            event,\n"
    "            super::input_trace::InputOrigin::User,\n"
    "        );\n"
    "    }\n"
    "\n"
    "    /// Zeryth C3: drain the JNI bridge queues (HorizonActivity's natives feed\n"
    "    /// them from the launcher overlay): touch-settings reload, editor request,\n"
    "    /// held/one-shot custom tokens, synthetic touches and look drags. Runs once\n"
    "    /// per loop iteration at the top of `poll_pads`; the queues live in\n"
    "    /// horizon-client::android_main and never hold a lock across JNI or game\n"
    "    /// logic.\n"
    "    fn zeryth_drain(&mut self, event_loop: &dyn EventLoopCtl) {\n"
    "        if crate::android_main::zeryth_take_touch_reload() {\n",
    "fn zeryth_menu_op(",
)

# --- 25. Zeryth C1 touch-clear fix: load native mod libraries from the game directory ---------
# The desktop executable sits in the game directory and loads its checked native
# libraries from beside itself; on Android the engine is libhorizon.so inside the
# APK's native lib dir (read-only, /system/bin/app_process), so the record
# (native-mods.json), the libraries and horizon-native-mods/<id>/ all live in the
# game directory (--game-dir).
# horizon-mod-host gains main_with_folder(&Path, Startup) (the Android-aware copy of
# main() that loads from the given folder), horizon-game::main passes the --game-dir
# (written to HORIZON_NATIVE_ROOT for horizon-mod-package's Runtime::load), and
# Runtime::load prefers HORIZON_NATIVE_ROOT over the executable's directory.
mod_host_nl = CRATES / "horizon-mod-host" / "src" / "native_libraries.rs"
replace_once(
    mod_host_nl,
    "/// Start the fixed executable, registering checked native libraries before the engine seal.\n"
    "pub fn main() {\n",
    "/// Zeryth Android: load the checked native libraries of `folder` (the desktop's fixed\n"
    "/// executable loads them from beside itself) and start the engine with them, as [`main`]\n"
    "/// does with its executable's parent folder.\n"
    "pub fn main_with_folder(folder: &Path, startup: horizon_client::entry::Startup) {\n"
    "    let libraries = match load(folder) {\n"
    "        Ok(libraries) => libraries,\n"
    "        Err(error) => {\n"
    "            eprintln!(\"Horizon: refusing native startup: {error}\");\n"
    "            std::process::exit(1);\n"
    "        }\n"
    "    };\n"
    "    let mut entries = Vec::new();\n"
    "    let mut slots = Vec::new();\n"
    "    let mut built = Vec::new();\n"
    "    let mut installs = Vec::new();\n"
    "    for library in &libraries {\n"
    "        installs.extend((library.installs)());\n"
    "    }\n"
    "    horizon_client::entry::installed(&installs);\n"
    "    for library in libraries {\n"
    "        entries.extend((library.entries)());\n"
    "        slots.extend((library.slots)());\n"
    "        built.extend_from_slice(library.built);\n"
    "    }\n"
    "    crate::main_with(entries, &slots, Box::leak(built.into_boxed_slice()), startup);\n"
    "}\n"
    "\n"
    "/// Start the fixed executable, registering checked native libraries before the engine seal.\n"
    "pub fn main() {\n",
    "pub fn main_with_folder(",
)

mod_host_lib = CRATES / "horizon-mod-host" / "src" / "lib.rs"
replace_once(
    mod_host_lib,
    "pub use native_libraries::{GAME_BUILD_ID, RUSTC_VERSION, main};\n",
    "pub use native_libraries::{GAME_BUILD_ID, RUSTC_VERSION, main, main_with_folder};\n",
    "main_with_folder",
)

runtime_rs = CRATES / "horizon-mod-package" / "src" / "runtime.rs"
replace_once(
    runtime_rs,
    "    pub fn load(executable: &Path, built: &'static [BuiltMod]) -> Result<Self, RuntimeError> {\n"
    "        let root = executable.with_file_name(NATIVE_DIR);\n",
    "    pub fn load(executable: &Path, built: &'static [BuiltMod]) -> Result<Self, RuntimeError> {\n"
    "        // Zeryth Android: the packages live in the game directory (HORIZON_NATIVE_ROOT, set\n"
    "        // from --game-dir by horizon_game::main), not beside the app_process executable.\n"
    "        let root = match std::env::var_os(\"HORIZON_NATIVE_ROOT\") {\n"
    "            Some(dir) if !dir.is_empty() => std::path::PathBuf::from(dir).join(NATIVE_DIR),\n"
    "            _ => executable.with_file_name(NATIVE_DIR),\n"
    "        };\n",
    "HORIZON_NATIVE_ROOT",
)

replace_once(
    runtime_rs,
    "        let mut packages = Vec::with_capacity(built.len());\n"
    "        let mut refused = Vec::new();\n",
    "        let mut packages = Vec::with_capacity(built.len());\n"
    "        // Zeryth Android: compiled entries whose manifest side differs are aligned below.\n"
    "        let mut aligned_built = Vec::with_capacity(built.len());\n"
    "        let mut refused = Vec::new();\n",
    "let mut aligned_built = Vec::with_capacity(built.len());",
)
replace_once(
    runtime_rs,
    "            match packages::read_native(&path) {\n"
    "                Ok(package) => {\n"
    "                    let m = &package.manifest;\n"
    "                    if m.id != expected.id\n"
    "                        || m.version != expected.version\n"
    "                        || m.side != expected.side\n"
    "                    {\n"
    "                        refused.push(PackageError::Identity {\n"
    "                            expected: *expected,\n"
    "                            path,\n"
    "                            found: Box::new(package.manifest),\n"
    "                        });\n"
    "                    } else {\n"
    "                        packages.push(package);\n"
    "                    }\n"
    "                }\n",
    "            match packages::read_native(&path) {\n"
    "                Ok(package) => {\n"
    "                    if package.manifest.id != expected.id\n"
    "                        || package.manifest.version != expected.version\n"
    "                    {\n"
    "                        refused.push(PackageError::Identity {\n"
    "                            expected: *expected,\n"
    "                            path,\n"
    "                            found: Box::new(package.manifest),\n"
    "                        });\n"
    "                    } else {\n"
    "                        // Zeryth Android: the native-mod compiler records BuiltMod.side\n"
    "                        // (a manifest without `side` defaults to Both there, Client in the\n"
    "                        // engine parser). The installed package manifest is authoritative;\n"
    "                        // align the compiled entry instead of refusing startup on a\n"
    "                        // side-only mismatch (rustematica 1.4.2 crashed this way).\n"
    "                        let mut effective = *expected;\n"
    "                        effective.side = package.manifest.side;\n"
    "                        packages.push(package);\n"
    "                        aligned_built.push(effective);\n"
    "                    }\n"
    "                }\n",
    "let mut effective = *expected;",
)
replace_once(
    runtime_rs,
    "            Ok(Self {\n"
    "                built: built.to_vec(),\n"
    "                packages,\n"
    "                refused: Vec::new(),\n"
    "            })\n",
    "            Ok(Self {\n"
    "                built: aligned_built,\n"
    "                packages,\n"
    "                refused: Vec::new(),\n"
    "            })\n",
    "built: aligned_built,",
)

replace_once(
    game_lib_rs,
    "    horizon_mod_host::main_with(Vec::new(), &[], &[], startup);\n",
    "    // Zeryth Android: the checked native mod libraries live in the game directory\n"
    "    // (--game-dir), as the desktop's fixed executable loads them from beside itself.\n"
    "    #[cfg(target_os = \"android\")]\n"
    "    {\n"
    "        let game_dir = startup.launch().context.game_dir.clone();\n"
    "        zeryth_set_native_root(&game_dir);\n"
    "        horizon_mod_host::main_with_folder(&game_dir, startup);\n"
    "    }\n"
    "    #[cfg(not(target_os = \"android\"))]\n"
    "    horizon_mod_host::main_with(Vec::new(), &[], &[], startup);\n",
    "zeryth_set_native_root",
)

replace_once(
    game_lib_rs,
    "/// Runs the game with the hooks registered so far, and returns when it ends. Register hooks\n",
    "/// Zeryth Android: tell the package loader (`horizon_mod_package::runtime::Runtime::load`)\n"
    "/// where the game directory is, whose `horizon-native-mods/` holds the installed packages.\n"
    "#[cfg(target_os = \"android\")]\n"
    "#[allow(unsafe_code)]\n"
    "fn zeryth_set_native_root(game_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at the start of `main`, before the engine starts any thread that\n"
    "    // reads the environment, and the value is never changed after.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_NATIVE_ROOT\", game_dir);\n"
    "    }\n"
    "}\n"
    "\n"
    "/// Runs the game with the hooks registered so far, and returns when it ends. Register hooks\n",
    "fn zeryth_set_native_root(",
)

# --- 26. Zeryth H21: accept Mojang's re-published 26.4.1 version JSON ----------
# Mojang re-published the 26.4.1 version JSON on 2026-12-28 (metadata time only: the client and
# server jars, and the game's contents, did not change; the asset index's checksum did). The
# launcher's horizon-prepare accepts a re-published version JSON and asset index listed in
# research-lock.json; add this re-publication's checksums. The jar pins stay as they were.
research_lock = ROOT / "research-lock.json"
replace_once(
    research_lock,
    '    "manifest_sha1": "2e78ccd27d8b41f8450ba452a9d47689ee544578",\n',
    '    "manifest_sha1": "2e78ccd27d8b41f8450ba452a9d47689ee544578",\n'
    '    "accepted_manifest_sha1": [\n'
    '      "9e644161ef390571bf01f72f722d6a428aedbbfd"\n'
    '    ],\n',
    "9e644161ef390571bf01f72f722d6a428aedbbfd",
)
replace_once(
    research_lock,
    '      "0ce67b61b37acccf33b9851b92095c2b8343f9a9"\n',
    '      "0ce67b61b37acccf33b9851b92095c2b8343f9a9",\n'
    '      "da4a23ffdc2e9251e3c2f374ea9ed7b8029a4f6c"\n',
    "da4a23ffdc2e9251e3c2f374ea9ed7b8029a4f6c",
)

# --- 27. Zeryth H22: host-side mixin patch generator ------------------------
# The Android compiler cannot rebuild the game for a mod's `[[native.mixin]]` rows, so
# `horizon-android-patch` (a workspace binary built by the mod-builds base and run by
# horizon_android_sdk.py's `mods` command) copies each targeted function out of the pinned
# source with horizon-mod-api-gen's patch generator and writes the patch crates as a Cargo
# workspace under `<out>/patch-workspace`; with `--mixins <horizon-mixins>` it also writes
# each mixin mod's files and retargeted rows under `<out>/patch-mods` and runs
# `horizon-mixins apply --workspace <out>/patch-workspace --mods <out>/patch-mods --out
# <out>/patch-applied`, reporting the applied workspace as the patched source and each
# generated crate's dependencies as the workspace crates its final source names.
# Only `[[native.mixin]]` and `[[native.module]]` rows are supported so far; the binary
# refuses state, bridge, loop and internals rows by name.
root_cargo = ROOT / "Cargo.toml"
replace_once(
    root_cargo,
    "members = [\n",
    "members = [\n"
    '    "crates/horizon-android-patch",\n',
    '"crates/horizon-android-patch"',
)

HORIZON_ANDROID_PATCH_CARGO = r'''[package]
name = "horizon-android-patch"
version = "0.1.0"
edition = "2024"
publish = false

[dependencies]
horizon-mod-api-gen = { path = "../horizon-mod-api-gen" }
horizon-mod-package = { path = "../horizon-mod-package" }
proc-macro2 = "1"
serde = { version = "1", features = ["derive"] }
serde_json = "1"
toml = "1.1"
'''

HORIZON_ANDROID_PATCH_MAIN = r'''//! Host-side patch crate generator for Android Horizon mixin mods.
//!
//! Reads the unpacked mod packages (`--mod`), the game build's function index (`--game`) and the
//! matching unstaged game source (`--source`), asks `horizon_mod_api_gen::patch::generate` for the
//! patch crates of every `[[native.mixin]]` target and writes them under `<out>/patch`.

use horizon_mod_api_gen as api_gen;
use horizon_mod_package::manifest::{Manifest, Rules, mixin::Kind};
use serde_json::json;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::ExitCode;

/// The patch crates' name (a lower game crate's is `<name>_<crate>`), as `patch.rs` uses it.
const CRATE: &str = "horizon_patched";

struct Args {
    game: PathBuf,
    source: PathBuf,
    commit: String,
    out: PathBuf,
    mixins: Option<PathBuf>,
    mods: Vec<PathBuf>,
}

struct Mod {
    dir: PathBuf,
    manifest: Manifest,
}

enum Failure {
    /// I/O or environment failure: exit 1.
    Io(String),
    /// A named refusal of the mods or the game build: exit 2.
    Refused(String),
}

fn next_value(it: &mut impl Iterator<Item = String>, flag: &str) -> Result<String, String> {
    it.next()
        .ok_or_else(|| format!("{flag} requires a value"))
}

fn parse_args() -> Result<Args, String> {
    let mut game = None;
    let mut source = None;
    let mut commit = None;
    let mut out = None;
    let mut mixins = None;
    let mut mods = Vec::new();
    let mut it = std::env::args().skip(1);
    while let Some(arg) = it.next() {
        match arg.as_str() {
            "--game" => game = Some(PathBuf::from(next_value(&mut it, "--game")?)),
            "--source" => source = Some(PathBuf::from(next_value(&mut it, "--source")?)),
            "--commit" => commit = Some(next_value(&mut it, "--commit")?),
            "--out" => out = Some(PathBuf::from(next_value(&mut it, "--out")?)),
            "--mixins" => mixins = Some(PathBuf::from(next_value(&mut it, "--mixins")?)),
            "--mod" => mods.push(PathBuf::from(next_value(&mut it, "--mod")?)),
            other => return Err(format!("unknown argument `{other}`")),
        }
    }
    Ok(Args {
        game: game.ok_or("missing --game")?,
        source: source.ok_or("missing --source")?,
        commit: commit.ok_or("missing --commit")?,
        out: out.ok_or("missing --out")?,
        mixins,
        mods,
    })
}

fn print_error(message: &str) {
    println!("{}", json!({ "error": message }));
}

fn main() -> ExitCode {
    let args = match parse_args() {
        Ok(args) => args,
        Err(error) => {
            print_error(&error);
            return ExitCode::from(2);
        }
    };
    match run(&args) {
        Ok(result) => {
            println!("{result}");
            ExitCode::SUCCESS
        }
        Err(Failure::Refused(message)) => {
            print_error(&message);
            ExitCode::from(2)
        }
        Err(Failure::Io(message)) => {
            print_error(&message);
            ExitCode::from(1)
        }
    }
}

fn run(args: &Args) -> Result<serde_json::Value, Failure> {
    let mut mods = Vec::new();
    for dir in &args.mods {
        let path = dir.join(horizon_mod_package::manifest::MANIFEST);
        let text = fs::read_to_string(&path)
            .map_err(|e| Failure::Io(format!("{}: {e}", path.display())))?;
        let manifest = Manifest::parse_with(&text, Rules::Current)
            .map_err(Failure::Refused)?;
        check_supported(&manifest)?;
        mods.push(Mod {
            dir: dir.clone(),
            manifest,
        });
    }
    let index = function_index(&args.game, &args.commit)?;
    check_overwrite_fingerprints(&mods, &index)?;
    let mut extras = extras(&mods)?;

    let mut requests: Vec<(String, String, String)> = Vec::new();
    let mut targets: Vec<String> = Vec::new();
    for m in &mods {
        let Some(native) = &m.manifest.native else {
            continue;
        };
        for row in &native.mixin {
            requests.push((
                m.manifest.id.clone(),
                row.id.clone(),
                row.target.clone(),
            ));
            targets.push(row.target.clone());
        }
    }
    extras.loops = Vec::new();

    let generated = api_gen::patch::generate(&args.source, CRATE, &targets, &extras, &index)
        .map_err(|refused| {
            Failure::Refused(
                refused
                    .iter()
                    .map(|r| target_refusal(r, &requests))
                    .collect::<Vec<_>>()
                    .join("\n"),
            )
        })?;

    let has_mixins = mods.iter().any(|m| {
        m.manifest
            .native
            .as_ref()
            .is_some_and(|native| !native.mixin.is_empty())
    });
    if has_mixins && args.mixins.is_none() {
        return Err(Failure::Refused(
            "horizon-mixins tool missing (--mixins)".to_owned(),
        ));
    }
    let ids: HashMap<&str, &str> = generated
        .patched
        .iter()
        .map(|p| (p.target.as_str(), p.id.as_str()))
        .collect();

    // The workspace horizon-mixins plans against: one patch crate per game crate with copies.
    let workspace = args.out.join("patch-workspace");
    clear_output_dir(&workspace)?;
    fs::create_dir_all(&workspace)
        .map_err(|e| Failure::Io(format!("{}: {e}", workspace.display())))?;
    let names: Vec<&str> = generated
        .libs
        .iter()
        .map(|(name, _)| name.as_str())
        .collect();
    write(
        &workspace.join("Cargo.toml"),
        &format!(
            "[workspace]\nmembers = [{}]\nresolver = \"2\"\n",
            names
                .iter()
                .map(|n| format!("\"{n}\""))
                .collect::<Vec<_>>()
                .join(", ")
        ),
    )?;
    write(
        &workspace.join("Cargo.lock"),
        &format!(
            "# Generated by horizon-android-patch.\nversion = 4\n{}",
            names
                .iter()
                .map(|n| format!("[[package]]\nname = \"{n}\"\nversion = \"0.0.0\"\n"))
                .collect::<String>()
        ),
    )?;
    write(&workspace.join(".horizon-revision"), &args.commit)?;
    for (name, lib) in &generated.libs {
        let dir = workspace.join(name);
        fs::create_dir_all(dir.join("src"))
            .map_err(|e| Failure::Io(format!("{}: {e}", dir.display())))?;
        write(
            &dir.join("Cargo.toml"),
            &format!(
                "[package]\nname = \"{name}\"\nversion = \"0.0.0\"\nedition = \"2024\"\n\n[lib]\npath = \"src/lib.rs\"\n"
            ),
        )?;
        write(&dir.join("src").join("lib.rs"), lib)?;
    }

    // Each mixin mod's files, and its rows retargeted at the copies, as the tool's bundles.
    let mods_dir = args.out.join("patch-mods");
    clear_output_dir(&mods_dir)?;
    for m in &mods {
        let Some(native) = &m.manifest.native else {
            continue;
        };
        if native.mixin.is_empty() {
            continue;
        }
        let dir = mods_dir.join(&m.manifest.id);
        let helpers: Vec<&str> = native.mixin.iter().map(|row| row.helper.as_str()).collect();
        copy_tool_input(&m.dir, &dir, &helpers)?;
        let mut rows = native.mixin.clone();
        for row in &mut rows {
            let Some(id) = ids.get(row.target.as_str()) else {
                return Err(Failure::Io(format!(
                    "{}: no generated patch for target `{}`",
                    m.manifest.id, row.target
                )));
            };
            row.target = (*id).to_owned();
            // The launcher checks the pin; horizon-mixins does not accept a `fingerprint` key.
            row.fingerprint = None;
        }
        let mut manifest = toml::Table::new();
        manifest.insert(
            "mod".into(),
            toml::Value::Table(toml::Table::from_iter([
                ("id".into(), m.manifest.id.clone().into()),
                ("version".into(), m.manifest.version.clone().into()),
            ])),
        );
        manifest.insert(
            "compatibility".into(),
            toml::Value::Table(toml::Table::from_iter([(
                "horizon_revision".into(),
                args.commit.clone().into(),
            )])),
        );
        manifest.insert(
            "injection".into(),
            toml::Value::try_from(&rows).map_err(|e| Failure::Io(e.to_string()))?,
        );
        write(
            &dir.join("horizon-mixin.toml"),
            &toml::to_string(&manifest).map_err(|e| Failure::Io(e.to_string()))?,
        )?;
    }

    let applied_dir = args.out.join("patch-applied");
    let final_dir = if has_mixins {
        let tool = args.mixins.as_ref().expect("checked above");
        // A repeated run in one folder must not stage into an existing --out.
        clear_output_dir(&applied_dir)?;
        let output = std::process::Command::new(tool)
            .arg("apply")
            .arg("--workspace")
            .arg(&workspace)
            .arg("--mods")
            .arg(&mods_dir)
            .arg("--out")
            .arg(&applied_dir)
            .output()
            .map_err(|e| Failure::Io(format!("{}: {e}", tool.display())))?;
        if !output.status.success() {
            let mut combined = String::from_utf8_lossy(&output.stdout).into_owned();
            let stderr = String::from_utf8_lossy(&output.stderr);
            if !combined.is_empty() && !stderr.is_empty() && !combined.ends_with('\n') {
                combined.push('\n');
            }
            combined.push_str(&stderr);
            let trimmed = combined.trim();
            let message = if trimmed.is_empty() {
                format!("horizon-mixins apply failed ({})", output.status)
            } else {
                trimmed.chars().take(2000).collect()
            };
            return Err(Failure::Refused(message));
        }
        applied_dir
    } else {
        workspace.clone()
    };

    // Each patch crate's dependencies: the workspace crates its FINAL source names.
    let libs = workspace_libs(&args.source)?;
    let mut crates = Vec::new();
    for (name, _lib) in &generated.libs {
        let dir = final_dir.join(name);
        let source_path = dir.join("src").join("lib.rs");
        let mut source = fs::read_to_string(&source_path)
            .map_err(|e| Failure::Io(format!("{}: {e}", source_path.display())))?;
        let pruned = prune_unused_import_lines(&source, &libs);
        if pruned != source {
            write(&source_path, &pruned)?;
            source = pruned;
        }
        let deps: Vec<serde_json::Value> = libs
            .iter()
            .filter(|l| l.lib != *name && names_crate(&source, &l.lib))
            .map(|l| {
                json!({
                    "lib": l.lib,
                    "package": l.package,
                    "path": l.path,
                })
            })
            .collect();
        // Registry crates named by a mirrored ancestor `use` (or a copied body), such as
        // `winit` for horizon-client's game root, are not workspace members. Include the
        // source crate's own dependency declaration for each one named in the final source.
        let source_crate = libs
            .iter()
            .find(|l| api_gen::patch::patch_crate(CRATE, &l.lib).as_str() == name.as_str());
        let mut registry_deps = Vec::new();
        if let Some(source_crate) = source_crate {
            for (key, spec) in registry_dependency_specs(&args.source, &source_crate.path)? {
                let ident = key.replace('-', "_");
                let package = spec
                    .get("package")
                    .and_then(toml::Value::as_str)
                    .map(|package| package.replace('-', "_"));
                let named = names_crate(&source, &ident)
                    || package.as_ref().is_some_and(|package| names_crate(&source, package));
                if !named {
                    continue;
                }
                if let Some(line) = registry_dependency_line(&key, &spec) {
                    registry_deps.push(json!({"key": key, "line": line}));
                }
            }
        }
        crates.push(json!({
            "name": name,
            "package": name,
            "dir": dir.display().to_string(),
            "deps": deps,
            "registry_deps": registry_deps,
        }));
    }

    let installs: Vec<String> = generated
        .patched
        .iter()
        .filter_map(|p| {
            let mut owners = requests
                .iter()
                .filter(|(_, _, target)| target == &p.target)
                .map(|(id, _, _)| id.as_str())
                .collect::<Vec<_>>();
            owners.sort_unstable();
            owners.dedup();
            Some(install_expression(&p.target, &owners, p.install.as_ref()?))
        })
        .collect();
    let mod_ids: Vec<&str> = mods.iter().map(|m| m.manifest.id.as_str()).collect();

    Ok(json!({
        "dir": final_dir.display().to_string(),
        "crates": crates,
        "installs": installs,
        "mods": mod_ids,
    }))
}

fn check_supported(manifest: &Manifest) -> Result<(), Failure> {
    let id = &manifest.id;
    if !manifest.internals.is_empty() {
        return Err(Failure::Refused(format!(
            "E_MIXIN_UNSUPPORTED: {id}: internals rows are not supported by this compiler yet"
        )));
    }
    let Some(native) = &manifest.native else {
        return Ok(());
    };
    if !native.state.is_empty() {
        return Err(Failure::Refused(format!(
            "E_MIXIN_STATE_LAYOUT: {id}: state rows are not supported by this compiler yet"
        )));
    }
    if !native.r#loop.is_empty() {
        return Err(Failure::Refused(format!(
            "E_MIXIN_UNSUPPORTED: {id}: loop rows are not supported by this compiler yet"
        )));
    }
    Ok(())
}

/// The game build's function index (`functions.json`), from its SDK at `game`: where each function
/// a row may target is in the source, and whether it can be copied.
fn function_index(game: &Path, commit: &str) -> Result<api_gen::functions::FunctionIndex, Failure> {
    use api_gen::functions::{FILE, FunctionIndex};
    let path = game.join(FILE);
    let text = fs::read_to_string(&path).map_err(|e| {
        Failure::Refused(format!(
            "E_MIXIN_INDEX: {}: {e}: the game build's SDK has no function index, so no function can be copied; fetch the SDK again",
            path.display()
        ))
    })?;
    let (build, index): (_, FunctionIndex) =
        horizon_mod_package::build_data::read(FILE, &text)
            .map_err(|e| Failure::Refused(format!("E_MIXIN_INDEX: {e}")))?;
    if build.commit != commit {
        return Err(Failure::Refused(format!(
            "E_MIXIN_INDEX: {FILE} describes game build {}, not {commit}; fetch the SDK again",
            build.commit
        )));
    }
    index
        .checked()
        .map_err(|e| Failure::Refused(format!("E_MIXIN_INDEX: {e}")))
}

/// Refuses any `OVERWRITE` mixin row whose target function fingerprint is missing or does not
/// match the current function span's SHA-256 in `index`, printing the current fingerprint so the
/// mod author can re-verify the overwritten body after a game update.
fn check_overwrite_fingerprints(
    mods: &[Mod],
    index: &api_gen::functions::FunctionIndex,
) -> Result<(), Failure> {
    let mut refusals = Vec::new();
    for m in mods {
        let Some(native) = &m.manifest.native else {
            continue;
        };
        for mixin in &native.mixin {
            if mixin.kind != Kind::Overwrite {
                continue;
            }
            let key = api_gen::functions::key(&mixin.target);
            let Some(function) = index.functions.get(&key) else {
                continue;
            };
            let owner = format!("{}:{}", m.manifest.id, mixin.id);
            match mixin.fingerprint.as_deref() {
                Some(pinned) if pinned == function.sha256 => {}
                Some(pinned) => refusals.push(format!(
                    "E_MIXIN_OVERWRITE_FINGERPRINT: {owner}: {}: pinned fingerprint `{pinned}` does not match current `{}`",
                    mixin.target, function.sha256
                )),
                None => refusals.push(format!(
                    "E_MIXIN_OVERWRITE_FINGERPRINT: {owner}: {}: OVERWRITE mixin must pin fingerprint = \"{}\"",
                    mixin.target, function.sha256
                )),
            }
        }
    }
    if refusals.is_empty() {
        Ok(())
    } else {
        Err(Failure::Refused(refusals.join("\n")))
    }
}

/// The support modules and the identifiers the rows' helpers name, as `patch.rs`'s `extras` builds.
fn extras(mods: &[Mod]) -> Result<api_gen::patch::Extras, Failure> {
    let mut extras = api_gen::patch::Extras::default();
    for m in mods {
        let Some(native) = &m.manifest.native else {
            continue;
        };
        for row in &native.mixin {
            let mut texts =
                vec![fs::read_to_string(m.dir.join(&row.helper)).unwrap_or_default()];
            fn strings(value: &toml::Value, out: &mut Vec<String>) {
                match value {
                    toml::Value::String(text) => out.push(text.replace('$', " ")),
                    toml::Value::Array(items) => items.iter().for_each(|v| strings(v, out)),
                    toml::Value::Table(table) => table.values().for_each(|v| strings(v, out)),
                    _ => {}
                }
            }
            for value in row.options.values() {
                strings(value, &mut texts);
            }
            for text in texts {
                if let Ok(tokens) = text.parse::<proc_macro2::TokenStream>() {
                    api_gen::patch::idents_in(&tokens, &mut extras.idents);
                }
            }
        }
    }
    for m in mods {
        let Some(native) = &m.manifest.native else {
            continue;
        };
        let id = &m.manifest.id;
        for module in &native.module {
            let path = m.dir.join(&module.source);
            let text = fs::read_to_string(&path)
                .map_err(|e| Failure::Io(format!("{}: {e}", path.display())))?;
            extras.modules.push(api_gen::patch::SupportModule {
                id: format!("{id}:{}", module.id),
                file: module.file.clone(),
                name: module.name.clone(),
                text,
                public: module.visibility.as_deref() == Some("pub"),
            });
        }
        let normalize = |s: &str| s.replace('-', "_").to_ascii_lowercase();
        for bridge in &native.bridge {
            let field = |key: &str| bridge.fields.get(key).and_then(toml::Value::as_str);
            extras.bridges.push(api_gen::patch::Bridge {
                id: format!("{id}:{}", bridge.id),
                method: format!(
                    "__horizon_mixins_{}_{}",
                    normalize(id),
                    normalize(&bridge.id)
                ),
                kind: field("kind").unwrap_or_default().to_owned(),
                target: field("target").unwrap_or_default().to_owned(),
                member: field("member").map(str::to_owned),
            });
        }
    }
    Ok(extras)
}

/// Preserve every requester at the launcher boundary; the generator only knows targets.
fn target_refusal(
    refused: &api_gen::patch::Refusal,
    requests: &[(String, String, String)],
) -> String {
    let owners = requests
        .iter()
        .filter(|(_, _, target)| target == &refused.target)
        .map(|(id, row, _)| format!("{id}:{row}"))
        .collect::<Vec<_>>()
        .join(", ");
    if owners.is_empty() {
        return refused.to_string();
    }
    format!(
        "{}: {owners}: {}: {}",
        refused.code, refused.target, refused.why
    )
}

fn install_expression(target: &str, mods: &[&str], install: &str) -> String {
    format!("({target:?}, &{mods:?}, {install})")
}

fn write(path: &Path, text: &str) -> Result<(), Failure> {
    fs::write(path, text).map_err(|e| Failure::Io(format!("{}: {e}", path.display())))
}

/// The mod package's source files and mixin helpers, as `package.rs::copy_tool_input` copies them.
fn copy_tool_input(from: &Path, to: &Path, helpers: &[&str]) -> Result<(), Failure> {
    fn walk(from: &Path, base: &Path, to: &Path, helpers: &[&str]) -> Result<(), Failure> {
        let entries = fs::read_dir(from)
            .map_err(|e| Failure::Io(format!("{}: {e}", from.display())))?;
        for entry in entries {
            let entry = entry
                .map_err(|e| Failure::Io(format!("{}: {e}", from.display())))?;
            let path = entry.path();
            let meta = fs::symlink_metadata(&path)
                .map_err(|e| Failure::Io(format!("{}: {e}", path.display())))?;
            if meta.file_type().is_symlink() {
                continue;
            }
            if meta.is_dir() {
                walk(&path, base, to, helpers)?;
                continue;
            }
            let relative = path
                .strip_prefix(base)
                .map_err(|e| Failure::Io(e.to_string()))?
                .components()
                .map(|part| part.as_os_str().to_string_lossy().into_owned())
                .collect::<Vec<_>>()
                .join("/");
            if horizon_mod_package::manifest::source_file(&relative)
                || helpers.iter().any(|helper| *helper == relative)
            {
                let target = to.join(&relative);
                if let Some(parent) = target.parent() {
                    fs::create_dir_all(parent)
                        .map_err(|e| Failure::Io(format!("{}: {e}", parent.display())))?;
                }
                fs::copy(&path, &target)
                    .map_err(|e| Failure::Io(format!("{}: {e}", target.display())))?;
            }
        }
        Ok(())
    }
    fs::create_dir_all(to).map_err(|e| Failure::Io(format!("{}: {e}", to.display())))?;
    walk(from, from, to, helpers)
}

/// Removes what a previous run staged at `path`; a symlink is removed as the link itself.
fn clear_output_dir(path: &Path) -> Result<(), Failure> {
    let meta = match fs::symlink_metadata(path) {
        Ok(meta) => meta,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(Failure::Io(format!("{}: {e}", path.display()))),
    };
    let result = if meta.is_dir() {
        fs::remove_dir_all(path)
    } else {
        fs::remove_file(path)
    };
    result.map_err(|e| Failure::Io(format!("{}: {e}", path.display())))
}

struct WorkspaceLib {
    lib: String,
    package: String,
    path: String,
}

/// A dependency table from a crate's Cargo.toml, as an inline table spec.
fn dependency_table(value: &toml::Value) -> Option<toml::Table> {
    match value {
        toml::Value::String(version) => {
            let mut table = toml::Table::new();
            table.insert("version".into(), toml::Value::String(version.clone()));
            Some(table)
        }
        toml::Value::Table(table) => Some(table.clone()),
        _ => None,
    }
}

/// Merges a target-specific dependency declaration into its ordinary one, unioning features
/// (Cargo's target tables add features; they do not replace the ordinary feature set).
fn merge_dependency(into: &mut toml::Table, spec: toml::Table) {
    if let Some(toml::Value::Array(extra)) = spec.get("features") {
        let features = into
            .entry("features")
            .or_insert_with(|| toml::Value::Array(Vec::new()));
        if let toml::Value::Array(current) = features {
            for feature in extra {
                if !current.contains(feature) {
                    current.push(feature.clone());
                }
            }
        }
    }
    for (key, value) in spec {
        if key != "features" {
            into.insert(key, value);
        }
    }
}

/// Whether a `[target.<key>.dependencies]` key applies to the Android target this compiler builds.
fn cfg_targets_android(key: &str) -> bool {
    key.contains("android")
        || key.contains("unix")
        || key.contains("not(target_os = \"macos\")")
        || key.contains("not(target_arch = \"wasm32\")")
        || key.contains("not(target_os = \"windows\")")
        || key.contains("not(windows)")
}

/// Removes single-line `use` imports of workspace crates whose imported name is not
/// mentioned anywhere else in the generated source. Mirrored ancestor preludes can name
/// optional game crates the Android build leaves out (horizon-dualsense's hidapi).
fn prune_unused_import_lines(source: &str, libs: &[WorkspaceLib]) -> String {
    let mut kept = String::with_capacity(source.len());
    for line in source.split_inclusive('\n') {
        let trimmed = line.trim();
        let after_attribute = kept.lines().last().is_some_and(|prev| prev.trim().starts_with("#["));
        if !after_attribute && !trimmed.contains("//") {
            if let Some(rest) = trimmed.strip_prefix("use ") {
                if let Some(path) = rest.strip_suffix(';') {
                    if !path.contains('{')
                        && !path.contains('}')
                        && !path.contains('*')
                        && !path.contains(" as ")
                    {
                        let path = path.trim().trim_start_matches("::");
                        let parts: Vec<&str> = path.split("::").collect();
                        if parts.len() >= 2 && libs.iter().any(|l| l.lib == parts[0]) {
                            let binding = parts[parts.len() - 1].trim();
                            // Only lowercase module/function imports: uppercase traits and
                            // types can be used through methods/receivers without the name
                            // appearing again (`Clipboard::set`, `Mth::msin`).
                            if is_identifier(binding)
                                && binding != "self"
                                && binding.chars().next().is_some_and(|c| c.is_ascii_lowercase())
                            {
                                let mut others = String::with_capacity(source.len());
                                for other in source.lines() {
                                    if other.trim() != trimmed {
                                        others.push_str(other);
                                        others.push('\n');
                                    }
                                }
                                if !mentions_ident(&others, binding) {
                                    continue;
                                }
                            }
                        }
                    }
                }
            }
        }
        kept.push_str(line);
    }
    kept
}

fn is_identifier(text: &str) -> bool {
    let mut chars = text.chars();
    match chars.next() {
        Some(c) if c == '_' || c.is_ascii_alphabetic() => {}
        _ => return false,
    }
    chars.all(|c| c == '_' || c.is_ascii_alphanumeric())
}

fn mentions_ident(source: &str, ident: &str) -> bool {
    let mut start = 0;
    while let Some(offset) = source[start..].find(ident) {
        let at = start + offset;
        let before_ok = at == 0
            || !matches!(source.as_bytes()[at - 1], b'_' | b'0'..=b'9' | b'A'..=b'Z' | b'a'..=b'z');
        let after = at + ident.len();
        let after_ok = after >= source.len()
            || !matches!(source.as_bytes()[after], b'_' | b'0'..=b'9' | b'A'..=b'Z' | b'a'..=b'z');
        if before_ok && after_ok {
            return true;
        }
        start = after;
    }
    false
}

/// Whether `source` names the crate `lib` as a Rust path or import (not only via `lib::`).
fn names_crate(source: &str, lib: &str) -> bool {
    source.contains(&format!("{lib}::"))
        || source.contains(&format!("use {lib} "))
        || source.contains(&format!("use {lib};"))
        || source.contains(&format!("use {lib}::"))
        || source.contains(&format!("use ::{lib} "))
        || source.contains(&format!("use ::{lib};"))
        || source.contains(&format!("use ::{lib}::"))
        || source.contains(&format!("extern crate {lib} "))
        || source.contains(&format!("extern crate {lib};"))
}

fn add_registry_spec(specs: &mut Vec<(String, toml::Table)>, key: String, spec: toml::Table) {
    if let Some((_, existing)) = specs.iter_mut().find(|(name, _)| *name == key) {
        merge_dependency(existing, spec);
    } else {
        specs.push((key, spec));
    }
}

/// Registry dependencies a source crate (and its workspace path dependencies) declare in
/// ordinary and Android/unix target tables, with `workspace = true` entries resolved from
/// the root manifest. Workspace path/git dependencies arrive as `deps` from `workspace_libs`.
fn registry_dependency_specs(
    root: &Path,
    crate_path: &str,
) -> Result<Vec<(String, toml::Table)>, Failure> {
    let root_manifest = root.join("Cargo.toml");
    let root_table: toml::Table = toml::from_str(
        &fs::read_to_string(&root_manifest)
            .map_err(|e| Failure::Io(format!("{}: {e}", root_manifest.display())))?,
    )
    .map_err(|e| Failure::Io(format!("{}: {e}", root_manifest.display())))?;
    let workspace_deps = root_table
        .get("workspace")
        .and_then(toml::Value::as_table)
        .and_then(|workspace| workspace.get("dependencies"))
        .and_then(toml::Value::as_table)
        .cloned()
        .unwrap_or_default();
    let root_canonical = root
        .canonicalize()
        .map_err(|e| Failure::Io(format!("{}: {e}", root.display())))?;
    let mut specs: Vec<(String, toml::Table)> = Vec::new();
    let mut visited = std::collections::BTreeSet::new();
    let mut pending = vec![crate_path.to_owned()];
    while let Some(relative) = pending.pop() {
        let dir = root.join(&relative);
        let canonical = dir
            .canonicalize()
            .map_err(|e| Failure::Io(format!("{}: {e}", dir.display())))?;
        if !visited.insert(canonical) {
            continue;
        }
        let manifest = dir.join("Cargo.toml");
        let table: toml::Table = toml::from_str(
            &fs::read_to_string(&manifest)
                .map_err(|e| Failure::Io(format!("{}: {e}", manifest.display())))?,
        )
        .map_err(|e| Failure::Io(format!("{}: {e}", manifest.display())))?;
        let mut tables: Vec<&toml::Table> = Vec::new();
        if let Some(toml::Value::Table(dependencies)) = table.get("dependencies") {
            tables.push(dependencies);
        }
        if let Some(toml::Value::Table(targets)) = table.get("target") {
            for (target, value) in targets {
                if !cfg_targets_android(target) {
                    continue;
                }
                if let Some(toml::Value::Table(dependencies)) = value
                    .as_table()
                    .and_then(|table| table.get("dependencies"))
                {
                    tables.push(dependencies);
                }
            }
        }
        for dependencies in tables {
            for (key, value) in dependencies {
                let Some(mut spec) = dependency_table(value) else {
                    continue;
                };
                if spec.get("workspace").and_then(toml::Value::as_bool) == Some(true) {
                    let Some(base) = workspace_deps.get(key).and_then(dependency_table) else {
                        continue;
                    };
                    let mut merged = base;
                    spec.remove("workspace");
                    merge_dependency(&mut merged, spec);
                    spec = merged;
                }
                if let Some(path) = spec.get("path").and_then(toml::Value::as_str) {
                    let dep_dir = dir.join(path);
                    if let Ok(dep_canonical) = dep_dir.canonicalize()
                        && dep_canonical.starts_with(&root_canonical)
                        && dep_canonical.join("Cargo.toml").is_file()
                        && let Ok(rel) = dep_canonical.strip_prefix(&root_canonical)
                    {
                        pending.push(rel.to_string_lossy().replace('\\', "/"));
                    }
                    continue;
                }
                if spec.contains_key("git") || spec.contains_key("workspace") {
                    continue;
                }
                add_registry_spec(&mut specs, key.clone(), spec);
            }
        }
    }
    Ok(specs)
}

fn inline_toml(value: &toml::Value) -> Option<String> {
    match value {
        toml::Value::String(text) => serde_json::to_string(text).ok(),
        toml::Value::Boolean(flag) => Some(flag.to_string()),
        toml::Value::Integer(number) => Some(number.to_string()),
        toml::Value::Float(number) => Some(number.to_string()),
        toml::Value::Array(items) => {
            let values: Option<Vec<String>> = items.iter().map(inline_toml).collect();
            Some(format!("[{}]", values?.join(", ")))
        }
        toml::Value::Table(table) => {
            let mut parts = Vec::new();
            for (key, value) in table {
                parts.push(format!("{key} = {}", inline_toml(value)?));
            }
            Some(format!("{{ {} }}", parts.join(", ")))
        }
        _ => None,
    }
}

fn registry_dependency_line(key: &str, spec: &toml::Table) -> Option<String> {
    let mut spec = spec.clone();
    // A dependency the game enables through a default feature must be available to the patch
    // crate unconditionally: the patch crate has no feature table of its own.
    spec.remove("optional");
    let mut parts = Vec::new();
    for (name, value) in spec {
        parts.push(format!("{name} = {}", inline_toml(&value)?));
    }
    if parts.is_empty() {
        return None;
    }
    Some(format!("{key} = {{ {} }}", parts.join(", ")))
}

/// Every workspace crate under `<root>/crates/*/Cargo.toml`, with its package and library name.
fn workspace_libs(root: &Path) -> Result<Vec<WorkspaceLib>, Failure> {
    let crates_dir = root.join("crates");
    let entries = fs::read_dir(&crates_dir)
        .map_err(|e| Failure::Io(format!("{}: {e}", crates_dir.display())))?;
    let mut names = Vec::new();
    for entry in entries {
        let entry = entry.map_err(|e| Failure::Io(format!("{}: {e}", crates_dir.display())))?;
        if entry.path().join("Cargo.toml").is_file() {
            names.push(entry.file_name().to_string_lossy().into_owned());
        }
    }
    names.sort();
    let mut libs = Vec::new();
    for name in names {
        let manifest_path = crates_dir.join(&name).join("Cargo.toml");
        let text = fs::read_to_string(&manifest_path)
            .map_err(|e| Failure::Io(format!("{}: {e}", manifest_path.display())))?;
        let table: toml::Table = toml::from_str(&text)
            .map_err(|e| Failure::Io(format!("{}: {e}", manifest_path.display())))?;
        let Some(package) = table
            .get("package")
            .and_then(|value| value.as_table())
            .and_then(|table| table.get("name"))
            .and_then(|value| value.as_str())
        else {
            continue;
        };
        let lib = table
            .get("lib")
            .and_then(|value| value.as_table())
            .and_then(|table| table.get("name"))
            .and_then(|value| value.as_str())
            .map(str::to_owned)
            .unwrap_or_else(|| package.replace('-', "_"));
        libs.push(WorkspaceLib {
            lib,
            package: package.to_owned(),
            path: format!("crates/{name}"),
        });
    }
    Ok(libs)
}
'''

horizon_android_patch_dir = CRATES / "horizon-android-patch"
for rel, content in (
    ("Cargo.toml", HORIZON_ANDROID_PATCH_CARGO),
    ("src/main.rs", HORIZON_ANDROID_PATCH_MAIN),
):
    path = horizon_android_patch_dir / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.is_file() and path.read_text(encoding="utf-8") == content:
        print(f"patch: {path.relative_to(ROOT)}: already present")
    else:
        path.write_text(content, encoding="utf-8")
        print(f"patch: {path.relative_to(ROOT)}: written")

# --- 28. Zeryth H23: private cache root for mod content overlays -------------
# The launcher's --game-dir is on Android shared storage (/storage/emulated/0/...), where
# symlinks and 0700/0600 permission changes are denied. Horizon builds the mod content and
# resource-pack overlays by symlinking the prepared resources into `<game-dir>/.horizon-cache`
# (`Overlay::link_children`), so enabling any mod fails at startup with EACCES
# ("Permission denied (os error 13)"). The engine also keeps decoded-image, behaviour, recipe
# and wasm caches there. Set HORIZON_CACHE_DIR to `<--home>/.horizon-cache` (the launcher passes
# the app-private files dir as --home) before the engine starts, and make the cache paths prefer
# that directory when set; desktop keeps the game-folder `.horizon-cache` as before.
replace_once(
    game_lib_rs,
    "        let game_dir = startup.launch().context.game_dir.clone();\n"
    "        zeryth_set_native_root(&game_dir);\n"
    "        horizon_mod_host::main_with_folder(&game_dir, startup);\n",
    "        let game_dir = startup.launch().context.game_dir.clone();\n"
    "        zeryth_set_native_root(&game_dir);\n"
    "        zeryth_set_cache_dir(&startup.launch().context.home.join(\".horizon-cache\"));\n"
    "        horizon_mod_host::main_with_folder(&game_dir, startup);\n",
    "zeryth_set_cache_dir(&startup.launch()",
)
replace_once(
    game_lib_rs,
    "fn zeryth_set_native_root(game_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at the start of `main`, before the engine starts any thread that\n"
    "    // reads the environment, and the value is never changed after.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_NATIVE_ROOT\", game_dir);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_native_root(game_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at the start of `main`, before the engine starts any thread that\n"
    "    // reads the environment, and the value is never changed after.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_NATIVE_ROOT\", game_dir);\n"
    "    }\n"
    "}\n"
    "\n"
    "/// Zeryth Android: private cache root (HORIZON_CACHE_DIR). The game dir is on shared\n"
    "/// storage, where symlinked mod overlays and private permissions are denied; --home is\n"
    "/// the app-private files dir, where both work.\n"
    "#[cfg(target_os = \"android\")]\n"
    "#[allow(unsafe_code)]\n"
    "fn zeryth_set_cache_dir(cache_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_CACHE_DIR\", cache_dir);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_cache_dir(",
)
replace_once(
    game_init_rs,
    "    if options.prepare_caches {\n"
    "        let cache_dir = std::env::current_dir()?.join(\".horizon-cache\");\n",
    "    if options.prepare_caches {\n"
    "        // zeryth-cache:prepare — prefer the private HORIZON_CACHE_DIR (Android --home).\n"
    "        let cache_dir = match std::env::var_os(\"HORIZON_CACHE_DIR\") {\n"
    "            Some(dir) => std::path::PathBuf::from(dir),\n"
    "            None => std::env::current_dir()?.join(\".horizon-cache\"),\n"
    "        };\n",
    "zeryth-cache:prepare",
)
replace_once(
    game_init_rs,
    "    let cache_dir = std::env::current_dir()?.join(\".horizon-cache\");\n"
    "    horizon_client::lan::recipe_snapshot::set_cache_dir(cache_dir.clone());\n"
    "    horizon_client::hud::decode_cache::set_cache_dir(&cache_dir);\n",
    "    // zeryth-cache:runtime — prefer the private HORIZON_CACHE_DIR (Android --home).\n"
    "    let cache_dir = match std::env::var_os(\"HORIZON_CACHE_DIR\") {\n"
    "        Some(dir) => std::path::PathBuf::from(dir),\n"
    "        None => std::env::current_dir()?.join(\".horizon-cache\"),\n"
    "    };\n"
    "    horizon_client::lan::recipe_snapshot::set_cache_dir(cache_dir.clone());\n"
    "    horizon_client::hud::decode_cache::set_cache_dir(&cache_dir);\n",
    "zeryth-cache:runtime",
)
replace_once(
    CLIENT / "src" / "game" / "modding" / "mods" / "mod.rs",
    "    let cache = here.join(\".horizon-cache\");\n",
    "    // zeryth-cache:content — mod overlay symlinks need a filesystem that allows them;\n"
    "    // Android's shared game dir does not, so use the private HORIZON_CACHE_DIR.\n"
    "    let cache = match std::env::var_os(\"HORIZON_CACHE_DIR\") {\n"
    "        Some(dir) => std::path::PathBuf::from(dir),\n"
    "        None => here.join(\".horizon-cache\"),\n"
    "    };\n",
    "zeryth-cache:content",
)
replace_once(
    CLIENT / "src" / "game" / "world" / "packs" / "mod.rs",
    "pub fn cache_dir() -> PathBuf {\n"
    "    std::env::current_dir()\n"
    "        .unwrap_or_default()\n"
    "        .join(\".horizon-cache/resourcepacks\")\n"
    "}\n",
    "pub fn cache_dir() -> PathBuf {\n"
    "    // zeryth-cache:resourcepacks — same private cache root as the mod content overlay.\n"
    "    match std::env::var_os(\"HORIZON_CACHE_DIR\") {\n"
    "        Some(dir) => std::path::PathBuf::from(dir).join(\"resourcepacks\"),\n"
    "        None => std::env::current_dir()\n"
    "            .unwrap_or_default()\n"
    "            .join(\".horizon-cache/resourcepacks\"),\n"
    "    }\n"
    "}\n",
    "zeryth-cache:resourcepacks",
)
replace_once(
    CRATES / "horizon-mod-wasm" / "src" / "lib.rs",
    "    let mut cache = module_cache::ModuleCache::new(game_dir.join(module_cache::CACHE_DIR));\n",
    "    // zeryth-cache:wasm — private root keeping the `.horizon-cache/wasm` suffix the\n"
    "    // compile child validates.\n"
    "    let cache_root = match std::env::var_os(\"HORIZON_CACHE_DIR\") {\n"
    "        Some(dir) => std::path::PathBuf::from(dir).join(\"wasm\"),\n"
    "        None => game_dir.join(module_cache::CACHE_DIR),\n"
    "    };\n"
    "    let mut cache = module_cache::ModuleCache::new(cache_root);\n",
    "zeryth-cache:wasm",
)
# Zeryth H25: Android has no game executable beside the wasm standard library
# (current_exe() is app_process). HorizonEngineLauncher stages the shared
# horizon-wasm-std.wasm member from the engine pack into --home; read that
# copy after the desktop executable-relative path so content mods load instead
# of refusing with NoStd.
replace_once(
    CRATES / "horizon-mod-wasm" / "src" / "lib.rs",
    "            let std = std::env::current_exe()\n"
    "                .ok()\n"
    "                .and_then(|exe| std::fs::read(exe.with_file_name(\"horizon-wasm-std.wasm\")).ok());\n",
    "            // zeryth-wasm-std: fall back to the --home copy on Android.\n"
    "            let std = std::env::current_exe()\n"
    "                .ok()\n"
    "                .and_then(|exe| std::fs::read(exe.with_file_name(\"horizon-wasm-std.wasm\")).ok())\n"
    "                .or_else(|| {\n"
    "                    std::fs::read(launch.context.home.join(\"horizon-wasm-std.wasm\")).ok()\n"
    "                });\n",
    "zeryth-wasm-std",
)

# --- 28b. Zeryth H26: guest-sized thread stacks on Android -------------------
# Android is not target_os = "linux", so horizon-guest-stack's inspect()
# takes the unsupported-platform arm and refuses every wasm install/call with
# GuestStackUnavailable. Bionic's pthread_getattr_np/pthread_attr_getstacksize
# expose the real stack size of a pthread, so add the Android arm and include
# Android in the refusal helpers' cfgs. The glue android_main thread is raised
# from 64 MiB to 144 MiB (GUEST_STACK_BYTES + 2*HOST_HEADROOM) so it meets the
# 136 MiB guest-stack requirement with host headroom to spare.
guest_stack_rs = CRATES / "horizon-guest-stack" / "src" / "lib.rs"
replace_once(
    guest_stack_rs,
    "#[cfg(any(\n"
    "    target_os = \"linux\",\n"
    "    target_os = \"freebsd\",\n"
    "    target_vendor = \"apple\",\n"
    "    windows\n"
    "))]\n"
    "fn refuse(why: String) -> Measured {\n",
    "#[cfg(any(\n"
    "    target_os = \"linux\",\n"
    "    target_os = \"android\",\n"
    "    target_os = \"freebsd\",\n"
    "    target_vendor = \"apple\",\n"
    "    windows\n"
    "))]\n"
    "// zeryth-guest-stack:refuse\n"
    "fn refuse(why: String) -> Measured {\n",
    "zeryth-guest-stack:refuse",
)
replace_once(
    guest_stack_rs,
    "/// A refusal where nothing could be measured: the reason, and the requirement.\n"
    "#[cfg(target_os = \"linux\")]\n"
    "fn unmeasured(why: &str) -> Measured {\n",
    "/// A refusal where nothing could be measured: the reason, and the requirement.\n"
    "#[cfg(any(target_os = \"linux\", target_os = \"android\"))]\n"
    "// zeryth-guest-stack:unmeasured\n"
    "fn unmeasured(why: &str) -> Measured {\n",
    "zeryth-guest-stack:unmeasured",
)
replace_once(
    guest_stack_rs,
    "#[cfg(any(\n"
    "    target_os = \"linux\",\n"
    "    target_os = \"freebsd\",\n"
    "    target_vendor = \"apple\",\n"
    "    windows\n"
    "))]\n"
    "fn too_small(size: usize, measured_by: &str) -> Measured {\n",
    "#[cfg(any(\n"
    "    target_os = \"linux\",\n"
    "    target_os = \"android\",\n"
    "    target_os = \"freebsd\",\n"
    "    target_vendor = \"apple\",\n"
    "    windows\n"
    "))]\n"
    "// zeryth-guest-stack:too-small\n"
    "fn too_small(size: usize, measured_by: &str) -> Measured {\n",
    "zeryth-guest-stack:too-small",
)
replace_once(
    guest_stack_rs,
    "    #[cfg(target_vendor = \"apple\")]\n"
    "    {\n"
    "        // SAFETY: pthread_self names the live calling thread.\n",
    "    #[cfg(target_os = \"android\")]\n"
    "    {\n"
    "        // zeryth-guest-stack:android-inspect — bionic reports a worker thread's\n"
    "        // configured stack size; the glue thread and guest workers are sized enough.\n"
    "        let mut attr = std::mem::MaybeUninit::<libc::pthread_attr_t>::uninit();\n"
    "        // SAFETY: pthread_self is live and attr is writable; destroy after success.\n"
    "        unsafe {\n"
    "            if libc::pthread_getattr_np(libc::pthread_self(), attr.as_mut_ptr()) != 0 {\n"
    "                return unmeasured(\n"
    "                    \"cannot inspect the calling thread stack: pthread_getattr_np failed\",\n"
    "                );\n"
    "            }\n"
    "            let mut attr = attr.assume_init();\n"
    "            let mut size = 0;\n"
    "            let result = libc::pthread_attr_getstacksize(&attr, &mut size);\n"
    "            libc::pthread_attr_destroy(&mut attr);\n"
    "            if result != 0 {\n"
    "                return unmeasured(\n"
    "                    \"cannot inspect the calling thread stack: pthread_attr_getstacksize failed\",\n"
    "                );\n"
    "            }\n"
    "            if size < REQUIRED {\n"
    "                return too_small(size, \"pthread_getattr_np\");\n"
    "            }\n"
    "        }\n"
    "    }\n"
    "    #[cfg(target_vendor = \"apple\")]\n"
    "    {\n"
    "        // SAFETY: pthread_self names the live calling thread.\n",
    "zeryth-guest-stack:android-inspect",
)
replace_once(
    guest_stack_rs,
    "    #[cfg(not(any(\n"
    "        target_os = \"linux\",\n"
    "        target_os = \"freebsd\",\n"
    "        target_vendor = \"apple\",\n"
    "        windows\n"
    "    )))]\n"
    "    return Err((\n"
    "        usize::MAX,\n"
    "        \"GuestStackUnavailable: stack inspection is unsupported on this platform\",\n"
    "    ));\n"
    "    #[cfg(any(\n"
    "        target_os = \"linux\",\n"
    "        target_os = \"freebsd\",\n"
    "        target_vendor = \"apple\",\n"
    "        windows\n"
    "    ))]\n"
    "    Ok(enough_from)\n",
    "    // zeryth-guest-stack:android-platform\n"
    "    #[cfg(not(any(\n"
    "        target_os = \"linux\",\n"
    "        target_os = \"android\",\n"
    "        target_os = \"freebsd\",\n"
    "        target_vendor = \"apple\",\n"
    "        windows\n"
    "    )))]\n"
    "    return Err((\n"
    "        usize::MAX,\n"
    "        \"GuestStackUnavailable: stack inspection is unsupported on this platform\",\n"
    "    ));\n"
    "    #[cfg(any(\n"
    "        target_os = \"linux\",\n"
    "        target_os = \"android\",\n"
    "        target_os = \"freebsd\",\n"
    "        target_vendor = \"apple\",\n"
    "        windows\n"
    "    ))]\n"
    "    Ok(enough_from)\n",
    "zeryth-guest-stack:android-platform",
)

# --- 28c. Zeryth H27: compile wasm modules in-process on Android --------------
# ModuleCache::load_or_compile spawns current_exe() as a compiler child to
# enforce the compile budget. On Android current_exe() is app_process, not the
# game, so the child exits without writing a cache entry and every wasm load
# fails with "no valid cache entry". There is no standalone game executable to
# spawn on Android, so compile in-process and write the same private cache.
module_cache_rs = CRATES / "horizon-mod-wasm" / "src" / "module_cache.rs"
replace_once(
    module_cache_rs,
    "        let child = if cfg!(test) {\n"
    "            None\n"
    "        } else {\n"
    "            Some((\n"
    "                production_command as fn(&Path, &str) -> std::process::Command,\n"
    "                self.budget.limit,\n"
    "            ))\n"
    "        };\n",
    "        // zeryth-wasm-cache:android — Android has no standalone game executable\n"
    "        // to spawn (current_exe() is app_process), so compile and cache in-process.\n"
    "        #[cfg(all(unix, not(target_os = \"android\")))]\n"
    "        let child = if cfg!(test) {\n"
    "            None\n"
    "        } else {\n"
    "            Some((\n"
    "                production_command as fn(&Path, &str) -> std::process::Command,\n"
    "                self.budget.limit,\n"
    "            ))\n"
    "        };\n"
    "        #[cfg(any(not(unix), target_os = \"android\"))]\n"
    "        let child = None;\n",
    "zeryth-wasm-cache:android",
)

# --- 29. Zeryth H24: load native mod libraries from a private copy ------------
# Android's shared storage (--game-dir) is mounted noexec, so dlopen() of an installed
# lib<id>.so from there fails with EACCES ("Permission denied"), and the engine's refusal
# exits (tripping the jni TLS assertion). Set HORIZON_NATIVE_LOAD_DIR to
# <--home>/native-libs before loading, and have native_libraries::load copy each verified
# library there (keyed by its sha256) before mapping it. The game-dir record and unpacked
# package stay where they are; only the mapped ELF is on private storage. Startup refusal
# paths also write their message to horizon-boot.log (stderr is invisible on Android).
mod_host_nl = CRATES / "horizon-mod-host" / "src" / "native_libraries.rs"
mod_host_loading = CRATES / "horizon-mod-host" / "src" / "loading.rs"
replace_once(
    game_lib_rs,
    "        zeryth_set_cache_dir(&startup.launch().context.home.join(\".horizon-cache\"));\n"
    "        horizon_mod_host::main_with_folder(&game_dir, startup);\n",
    "        zeryth_set_cache_dir(&startup.launch().context.home.join(\".horizon-cache\"));\n"
    "        zeryth_set_native_load_dir(&startup.launch().context.home.join(\"native-libs\"));\n"
    "        horizon_mod_host::main_with_folder(&game_dir, startup);\n",
    "zeryth_set_native_load_dir(&startup.launch()",
)
replace_once(
    game_lib_rs,
    "fn zeryth_set_cache_dir(cache_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_CACHE_DIR\", cache_dir);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_cache_dir(cache_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_CACHE_DIR\", cache_dir);\n"
    "    }\n"
    "}\n"
    "\n"
    "/// Zeryth Android: app-private directory for the loaded native-mod libraries. Shared\n"
    "/// storage is noexec, so each verified game-dir .so is copied here before dlopen.\n"
    "#[cfg(target_os = \"android\")]\n"
    "#[allow(unsafe_code)]\n"
    "fn zeryth_set_native_load_dir(dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_NATIVE_LOAD_DIR\", dir);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_native_load_dir(",
)
replace_once(
    mod_host_nl,
    "    verify(folder, &record.libraries)?;\n"
    "    let mut loaded = Vec::new();\n"
    "    for row in &record.libraries {\n"
    "        horizon_client::spans::startup::tick(\"mods.open\");\n"
    "        let path = folder.join(&row.file);\n",
    "    verify(folder, &record.libraries)?;\n"
    "    let mut loaded = Vec::new();\n"
    "    for row in &record.libraries {\n"
    "        horizon_client::spans::startup::tick(\"mods.open\");\n"
    "        // zeryth-native:copy — Zeryth Android: shared storage is noexec; map a private copy\n"
    "        // of the verified library from HORIZON_NATIVE_LOAD_DIR (keyed by sha256) when set.\n"
    "        let source = folder.join(&row.file);\n"
    "        let path = match std::env::var_os(\"HORIZON_NATIVE_LOAD_DIR\") {\n"
    "            Some(dir) if !dir.is_empty() => {\n"
    "                let target_dir = std::path::PathBuf::from(dir).join(&row.sha256);\n"
    "                std::fs::create_dir_all(&target_dir)\n"
    "                    .map_err(|e| row.error(folder, LibraryFailure::Read(e)))?;\n"
    "                let target = target_dir.join(&row.file);\n"
    "                let bytes = std::fs::read(&source)\n"
    "                    .map_err(|e| row.error(folder, LibraryFailure::Read(e)))?;\n"
    "                if std::fs::read(&target).ok().as_deref() != Some(bytes.as_slice()) {\n"
    "                    let temp = target_dir.join(format!(\"{}.{}.tmp\", row.file, std::process::id()));\n"
    "                    std::fs::write(&temp, &bytes)\n"
    "                        .map_err(|e| row.error(folder, LibraryFailure::Read(e)))?;\n"
    "                    std::fs::rename(&temp, &target)\n"
    "                        .map_err(|e| row.error(folder, LibraryFailure::Read(e)))?;\n"
    "                }\n"
    "                target\n"
    "            }\n"
    "            _ => source,\n"
    "        };\n",
    "zeryth-native:copy",
)
replace_once(
    mod_host_nl,
    "        Err(error) => {\n"
    "            eprintln!(\"Horizon: refusing native startup: {error}\");\n"
    "            std::process::exit(1);\n"
    "        }\n",
    "        Err(error) => {\n"
    "            eprintln!(\"Horizon: refusing native startup: {error}\");\n"
    "            // zeryth-native:log-folder\n"
    "            horizon_client::android_main::bootlog(&format!(\n"
    "                \"Horizon: refusing native startup: {error}\"\n"
    "            ));\n"
    "            // Zeryth Android: return instead of exiting under the JNI attachment.\n"
    "            #[cfg(target_os = \"android\")]\n"
    "            return;\n"
    "            #[cfg(not(target_os = \"android\"))]\n"
    "            std::process::exit(1);\n"
    "        }\n",
    "zeryth-native:log-folder",
)
replace_once(
    mod_host_nl,
    "        let libraries = result.unwrap_or_else(|error| {\n"
    "            eprintln!(\"Horizon: refusing native startup: {error}\");\n"
    "            std::process::exit(1);\n"
    "        });\n",
    "        let libraries = result.unwrap_or_else(|error| {\n"
    "            eprintln!(\"Horizon: refusing native startup: {error}\");\n"
    "            // zeryth-native:log-main\n"
    "            horizon_client::android_main::bootlog(&format!(\n"
    "                \"Horizon: refusing native startup: {error}\"\n"
    "            ));\n"
    "            std::process::exit(1);\n"
    "        });\n",
    "zeryth-native:log-main",
)
replace_once(
    mod_host_loading,
    "    if let Err(error) = mod_api::__private::initialize() {\n"
    "        eprintln!(\"Horizon: refusing startup because mod instrumentation is unavailable: {error}\");\n"
    "        std::process::exit(1);\n"
    "    }\n",
    "    if let Err(error) = mod_api::__private::initialize() {\n"
    "        eprintln!(\"Horizon: refusing startup because mod instrumentation is unavailable: {error}\");\n"
    "        // zeryth-startup:log-init\n"
    "        horizon_client::android_main::bootlog(&format!(\n"
    "            \"Horizon: refusing startup because mod instrumentation is unavailable: {error}\"\n"
    "        ));\n"
    "        std::process::exit(1);\n"
    "    }\n",
    "zeryth-startup:log-init",
)
replace_once(
    mod_host_loading,
    "        profiler_set_turn: mod_api::__private::profiler::set_turn,\n"
    "    }) {\n"
    "        eprintln!(\"Horizon: {error}\");\n"
    "        std::process::exit(1);\n"
    "    }\n",
    "        profiler_set_turn: mod_api::__private::profiler::set_turn,\n"
    "    }) {\n"
    "        eprintln!(\"Horizon: {error}\");\n"
    "        // zeryth-startup:log-platform\n"
    "        horizon_client::android_main::bootlog(&format!(\"Horizon: {error}\"));\n"
    "        std::process::exit(1);\n"
    "    }\n",
    "zeryth-startup:log-platform",
)
replace_once(
    mod_host_loading,
    "    let mut native = match native {\n"
    "        Ok(native) => native,\n"
    "        Err(error) => {\n"
    "            eprintln!(\"Horizon: {error}\");\n"
    "            std::process::exit(1);\n"
    "        }\n"
    "    };\n",
    "    let mut native = match native {\n"
    "        Ok(native) => native,\n"
    "        Err(error) => {\n"
    "            eprintln!(\"Horizon: {error}\");\n"
    "            // zeryth-startup:log-runtime\n"
    "            horizon_client::android_main::bootlog(&format!(\"Horizon: {error}\"));\n"
    "            // Zeryth Android: return from android_main instead of std::process::exit,\n"
    "            // which trips jni 0.22.5's attachment assertion under the native glue.\n"
    "            #[cfg(target_os = \"android\")]\n"
    "            return;\n"
    "            #[cfg(not(target_os = \"android\"))]\n"
    "            std::process::exit(1);\n"
    "        }\n"
    "    };\n",
    "zeryth-startup:log-runtime",
)

# Zeryth cursor-shape mirror: publish the per-frame widget cursor request to
# the launcher overlay's virtual mouse (same shapes as the Java instance).
replace_once(
    CLIENT / "src" / "game" / "interface" / "pointer_capture.rs",
    "        let effective = if self.settings.allow_cursor_changes && !self.key_focus_driving() {\n"
    "            wanted\n"
    "        } else {\n"
    "            Cursor::Arrow\n"
    "        };\n"
    "        if !self.keyboard_mouse || effective == self.cursor_icon {\n",
    "        let effective = if self.settings.allow_cursor_changes && !self.key_focus_driving() {\n"
    "            wanted\n"
    "        } else {\n"
    "            Cursor::Arrow\n"
    "        };\n"
    "        // Zeryth: mirror the cursor the frame's widgets requested to the\n"
    "        // launcher's virtual mouse overlay (same CursorShape states as Java).\n"
    "        crate::android_main::zeryth_set_cursor_shape(match effective {\n"
    "            Cursor::Arrow => 0,\n"
    "            Cursor::Ibeam => 1,\n"
    "            Cursor::PointingHand => 2,\n"
    "            Cursor::Crosshair => 3,\n"
    "            Cursor::ResizeNs => 4,\n"
    "            Cursor::ResizeEw => 5,\n"
    "            Cursor::ResizeAll => 6,\n"
    "            Cursor::NotAllowed => 7,\n"
    "        });\n"
    "        if !self.keyboard_mouse || effective == self.cursor_icon {\n",
    "zeryth_set_cursor_shape(match effective",
)

# Zeryth recorder/hub no-pause: HorizonActivity's hub overlay, permission dialog,
# consent activity and countdown hold hub-open; Android's suspend callback and
# focus-loss pause must not open the pause screen during that window.
replace_once(
    CLIENT / "src" / "game" / "interface" / "pointer_capture.rs",
    "            && self.settings.file.bool(\"pauseOnLostFocus\")\n"
    "            && !self.pad_keeps_playing_unfocused()\n",
    "            && self.settings.file.bool(\"pauseOnLostFocus\")\n"
    "            && !crate::android_main::zeryth_hub_open()\n"
    "            && !self.pad_keeps_playing_unfocused()\n",
    "zeryth_hub_open()",
)
replace_once(
    game_window_events_rs,
    "    pub(super) fn update_window_focus(&mut self, focused: bool) {\n"
    "        self.focused = focused;\n"
    "        self.focus_lost = (!focused).then(Instant::now);\n"
    "        if focused {\n"
    "            self.regrab_on_refocus();\n",
    "    pub(super) fn update_window_focus(&mut self, focused: bool) {\n"
    "        self.focused = focused;\n"
    "        self.focus_lost = (!focused).then(Instant::now);\n"
    "        if focused {\n"
    "            crate::android_main::zeryth_set_hub_open(false);\n"
    "            self.regrab_on_refocus();\n",
    "crate::android_main::zeryth_set_hub_open(false);",
)

# --- 30. Zeryth H28: SRV resolution on Android (no /etc/resolv.conf) ----------
# Horizon's Minecraft SRV lookup (ServerNameResolver) reads the name servers from
# /etc/resolv.conf, which Android does not have; the query gets no servers and
# returns None, so a server behind a `_minecraft._tcp` SRV record (e.g.
# play.starsarchive.xyz -> jupiter.cheesehosting.net:49105) falls back to
# host:25565 and fails with connect.failed (both in the server list ping and on
# join). The launcher writes the active network's DNS servers to
# <--home>/resolv.conf; horizon-game points HORIZON_RESOLV_CONF at it and the
# resolver reads that file on Android.
dns_rs = CRATES / "horizon-protocol" / "src" / "resolver" / "dns.rs"
replace_once(
    dns_rs,
    "/// JNDI reads them from resolv.conf on Unix and from the network adapters on\n"
    "/// Windows, where it leaves out the scoped IPv6 ones.\n"
    "#[cfg(unix)]\n"
    "pub(super) fn system_name_servers() -> Vec<SocketAddr> {\n"
    "    std::fs::read_to_string(\"/etc/resolv.conf\")\n"
    "        .map_or_else(|_| Vec::new(), |conf| name_servers(&conf))\n"
    "}\n",
    "/// JNDI reads them from resolv.conf on Unix and from the network adapters on\n"
    "/// Windows, where it leaves out the scoped IPv6 ones.\n"
    "#[cfg(unix)]\n"
    "pub(super) fn system_name_servers() -> Vec<SocketAddr> {\n"
    "    // Zeryth Android: Android has no /etc/resolv.conf; the launcher writes the\n"
    "    // active network's name servers to <--home>/resolv.conf and horizon-game\n"
    "    // points HORIZON_RESOLV_CONF at it before the engine starts.\n"
    "    #[cfg(target_os = \"android\")]\n"
    "    if let Some(conf) = std::env::var_os(\"HORIZON_RESOLV_CONF\")\n"
    "        .and_then(|path| std::fs::read_to_string(path).ok())\n"
    "    {\n"
    "        return name_servers(&conf);\n"
    "    }\n"
    "    std::fs::read_to_string(\"/etc/resolv.conf\")\n"
    "        .map_or_else(|_| Vec::new(), |conf| name_servers(&conf))\n"
    "}\n",
    "HORIZON_RESOLV_CONF",
)
replace_once(
    game_lib_rs,
    "        zeryth_set_cache_dir(&startup.launch().context.home.join(\".horizon-cache\"));\n",
    "        zeryth_set_cache_dir(&startup.launch().context.home.join(\".horizon-cache\"));\n"
    "        zeryth_set_resolv_conf(&startup.launch().context.home.join(\"resolv.conf\"));\n",
    "zeryth_set_resolv_conf(&startup.launch()",
)
replace_once(
    game_lib_rs,
    "fn zeryth_set_cache_dir(cache_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_CACHE_DIR\", cache_dir);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_cache_dir(cache_dir: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_CACHE_DIR\", cache_dir);\n"
    "    }\n"
    "}\n"
    "\n"
    "/// Zeryth Android: the SRV resolver's name servers (Android has no /etc/resolv.conf).\n"
    "/// The launcher writes the active network's servers to <--home>/resolv.conf.\n"
    "#[cfg(target_os = \"android\")]\n"
    "#[allow(unsafe_code)]\n"
    "fn zeryth_set_resolv_conf(path: &std::path::Path) {\n"
    "    // SAFETY: called once at startup beside zeryth_set_native_root, before workers read it.\n"
    "    unsafe {\n"
    "        std::env::set_var(\"HORIZON_RESOLV_CONF\", path);\n"
    "    }\n"
    "}\n",
    "fn zeryth_set_resolv_conf(",
)

print("patch: done")
