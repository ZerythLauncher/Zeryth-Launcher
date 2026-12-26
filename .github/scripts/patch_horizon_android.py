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
   src/android_main.rs: an .init_array constructor sets RUST_MIN_STACK=64MiB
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
   (`mcpe button ...`); tap schemes aim a tap at its surface point
   (`mcpe_tap_aim` consumed by Game::aim for that tick); touch look gets
   Starling's 1.75x/0.15-floor mobile sensitivity ratio.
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
pub static ZERYTH_BALL_VISIBLE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
pub static ZERYTH_TOUCH_RELOAD: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
pub static ZERYTH_EDITOR: std::sync::atomic::AtomicBool =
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

pub fn zeryth_set_fps(fps: i32) {
    ZERYTH_FPS.store(fps, std::sync::atomic::Ordering::Relaxed);
}

pub fn zeryth_fps() -> i32 {
    ZERYTH_FPS.load(std::sync::atomic::Ordering::Relaxed)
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
replace_once(
    game_rs,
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
    "    if game.options.headless {\n",
    "pub(super) fn run_event_loop(mut game: Game<'_>) -> Result<()> {\n"
    '    crate::android_main::bootlog("loading_screen::run_event_loop entered");\n'
    "    if game.options.headless {\n",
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
replace_once(
    game_rs,
    '    crate::android_main::bootlog("game: missing_resources=None");\n',
    '    crate::android_main::bootlog("game: missing_resources=None");\n'
    '    crate::android_main::bootlog("game: post-check start (settings, mods, registration)");\n',
    "game: post-check start (settings, mods, registration)",
)
replace_once(
    game_rs,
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
/// 64 MiB stack. The constructor runs at dlopen, before android-activity's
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
        std::env::set_var("RUST_MIN_STACK", "67108864");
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
        std::env::set_var("RUST_MIN_STACK", "67108864");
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

/// winit/android-activity entry point: exported, unmangled, "Rust" ABI
/// `fn android_main(app: AndroidApp)` (android-activity 0.6).
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub fn android_main(app: AndroidApp) {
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
    bootlog(&format!(
        "main thread stack limit: {}; RUST_MIN_STACK={:?}; android_main glue thread stack requested=64MiB",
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
    "            App::Loading(loading) => loading.window_event(event_loop, id, event),\n"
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
    "            App::Loading(loading) => loading.window_event(event_loop, id, event),\n"
    "            App::Ready(game) => game.window_event(event_loop, id, event),\n"
    "        }\n"
    "    }\n",
    "crate::android_main::touch_events",
)

# 9b. Game's ApplicationHandler (window_handler.rs; used by paths that call it
# directly, e.g. split/repro handlers that bypass loading_screen::App).
wh_rs = CLIENT / "src" / "game" / "runtime" / "window_handler.rs"
replace_once(
    wh_rs,
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        let key = if self.window.as_ref().is_some_and(|w| w.id() == id)\n",
    "    fn window_event(&mut self, event_loop: &ActiveEventLoop, id: WindowId, event: WindowEvent) {\n"
    "        if matches!(event, WindowEvent::Touch(_)) {\n"
    "            // Zeryth C1: in play the in-engine MCPE touch controls (when\n"
    "            // active: Android, no zeryth-controls.json marker) consume\n"
    "            // touches in Game's own Touch handling (handle_window_event\n"
    "            // -> handle_window_event_inner); menus, loading, prompts and\n"
    "            // the ZL2/ZL1 overlay keep the H7 mouse synthesis.\n"
    "            self.zeryth_overlay_refresh();\n"
    "            if !self.mcpe_touch_active() {\n"
    "                for synthetic in crate::android_main::touch_events(&event) {\n"
    "                    self.window_event(event_loop, id, synthetic);\n"
    "                }\n"
    "                return;\n"
    "            }\n"
    "        }\n"
    "        let key = if self.window.as_ref().is_some_and(|w| w.id() == id)\n",
    "crate::android_main::touch_events",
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
    game_rs,
    "            // A missing or unreadable file gives the defaults; mod buttons are\n"
    "            // merged at read time, never persisted.\n"
    "            touch_settings: horizon_client_render::touch::Settings::load(\n"
    "                &Self::touch_settings_path(),\n"
    "            ),\n",
    "            // A missing or unreadable file gives the defaults; mod buttons are\n"
    "            // merged at read time, never persisted.\n"
    "            touch_settings: horizon_client_render::touch::Settings::load(\n"
    "                &Self::touch_settings_path(),\n"
    "            ),\n"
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
    game_rs,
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
    game_rs,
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
    "        self.draw_pad_over_hud(batch);\n    }\n",
    "        self.draw_pad_over_hud(batch);\n"
    "        // Zeryth C1: in-world MCPE touch controls over the world HUD.\n"
    "        if self.mcpe_touch_active() && !self.ui.hide_gui {\n"
    "            crate::android_main::mcpe_log_draw();\n"
    "            self.touch_controls.draw(batch, &self.gui.atlas);\n"
    "        }\n"
    "    }\n",
    "crate::android_main::mcpe_log_draw();",
)

# 10h. HUD throttle: never reuse a cached batch while touch controls draw.
ht_rs = CLIENT / "src" / "game" / "interface" / "hud_throttle.rs"
replace_once(
    ht_rs,
    "    pub(in crate::game) fn hud_reusable(&self) -> bool {\n"
    "        use mod_api::{__private::listened, HookId};\n"
    "        self.screen == Screen::Playing\n",
    "    pub(in crate::game) fn hud_reusable(&self) -> bool {\n"
    "        use mod_api::{__private::listened, HookId};\n"
    "        // Zeryth C1: the MCPE touch controls are redrawn every frame.\n"
    "        !self.mcpe_touch_active()\n"
    "            && self.screen == Screen::Playing\n",
    "!self.mcpe_touch_active()\n            && self.screen == Screen::Playing",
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
    "        let mut state = hardware.merge(&self.pad.injected);\n"
    "        for button in std::mem::take(&mut self.pad.taps) {\n"
    "            self.pad.injected.set(button, false);\n"
    "        }\n",
    r"""        let mut state = hardware.merge(&self.pad.injected);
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
            // screen, let any custom-button releases go out, and drop a pending
            // tap aim.
            self.touch_controls.clear();
            self.mcpe_tap_aim.set(None);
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
    "        self.pad_output_frame();\n",
    r"""        self.pad.state = state;
        // Zeryth C1/C2: touch tokens (custom buttons, offhand swap), a short
        // world tap (with tap-scheme aim) and the icon buttons go through the
        // physical-input mapping dispatch after the state is committed.
        self.mcpe_dispatch_touch_tokens(touch_keys);
        if let Some(held_use) = touch_tap {
            // Zeryth C2: tap-mode aiming: a non-crosshair tap aims the click at
            // the tapped surface point (`mcpe_tap_aim`, read by `aim()` for the
            // tick that acts on it, cleared in `release_tick_targets`); the
            // default Crosshair scheme keeps the crosshair ray untouched.
            self.mcpe_tap_aim
                .set(if self.touch_controls.crosshair() { None } else { touch_aim });
            self.mcpe_dispatch_tap(held_use);
        }
        self.mcpe_dispatch_button_requests(touch_requests);
        self.pad_radial_frame();
        self.pad_drop_frame();
        self.pad_output_frame();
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
opt_rs = CRATES / "horizon-client-render" / "src" / "options_ui.rs"
options_rs = CLIENT / "src" / "game" / "interface" / "options.rs"
play_keys_rs = CLIENT / "src" / "game" / "interface" / "play_keys.rs"
hand_rs = CLIENT / "src" / "game" / "items" / "hand.rs"
remote_input_rs = CLIENT / "src" / "game" / "network" / "remote" / "input.rs"

# 11a. render Settings: the touch layout lives in Settings for the options UI.
replace_once(
    settings_rs,
    r"""    pub packs_override_leaves: Option<bool>,
}
""",
    r"""    pub packs_override_leaves: Option<bool>,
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
            packs_override_leaves: None,
        }
    }
}
fn put_f(f: &mut OptionsFile, key: &str, v: f32) {
""",
    r"""            running_pack: None,
            packs_override_leaves: None,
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
    r"""            packs_override_leaves: None,
            auto_jump: f.bool("autoJump"),
""",
    r"""            packs_override_leaves: None,
            touch: Default::default(),
            auto_jump: f.bool("autoJump"),
""",
    "            touch: Default::default(),\n            auto_jump: f.bool(\"autoJump\"),",
)
replace_once(
    settings_rs,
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
    opt_rs,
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
    opt_rs,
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
    opt_rs,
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
    opt_rs,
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
    opt_rs,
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
    opt_rs,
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
    opt_rs,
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

# 11d. game.rs: mcpe_tap_aim field + init, and the tap ray in aim().
replace_once(
    game_rs,
    r"""    zeryth_overlay_checked: Instant,
    zeryth_overlay: bool,
""",
    r"""    zeryth_overlay_checked: Instant,
    zeryth_overlay: bool,
    /// Zeryth C2: a tap-scheme world tap's surface aim point (normalized), read
    /// by `aim()` for the tick that acts on it and cleared after that tick.
    mcpe_tap_aim: std::cell::Cell<Option<[f32; 2]>>,
    /// Zeryth C2: the Touch Controls page changed the layout; save it on the
    /// options' Changed/Close (a dragged slider saves once on release).
    touch_settings_dirty: bool,
""",
    "    mcpe_tap_aim: std::cell::Cell<Option<[f32; 2]>>,",
)
replace_once(
    game_rs,
    r"""            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),
""",
    r"""            zeryth_overlay: crate::android_main::zeryth_controls_present(&Self::game_dir()),
            mcpe_tap_aim: Default::default(),
            touch_settings_dirty: false,
""",
    "            mcpe_tap_aim: Default::default(),",
)
replace_once(
    game_rs,
    r"""    fn aim(&self) -> Option<([f64; 3], [f64; 3])> {
        // Minecraft.pick: from the camera entity's eyes along its view
""",
    r"""    fn aim(&self) -> Option<([f64; 3], [f64; 3])> {
        // Zeryth C2: a world tap in the tap schemes aims through the tapped
        // surface point (`aim::screen_direction`) instead of the crosshair for
        // the tick that consumes it; cleared by `release_tick_targets`.
        if let Some(point) = self.mcpe_tap_aim.get() {
            let (origin, yaw, pitch) = if let Some(e) = self.spectated_camera_snapshot() {
                let [x, y, z] = e.position;
                ([x, y + f64::from(e.eye_height), z], e.y_rot, e.x_rot)
            } else {
                (self.eye_position()?, self.yaw, self.pitch)
            };
            let fov = self.fov_degrees(1.0, origin);
            let [width, height] = self
                .renderer
                .as_ref()
                .map_or([1, 1], |r| [r.config.width.max(1), r.config.height.max(1)]);
            let dir = horizon_client_render::touch::screen_direction(
                pick_view_vector(yaw, pitch),
                pick_view_vector(yaw, pitch - 90.0),
                point,
                f64::from(width) / f64::from(height),
                f64::from(fov),
            );
            return Some((origin, dir));
        }
        // Minecraft.pick: from the camera entity's eyes along its view
""",
    "// Zeryth C2: a world tap in the tap schemes aims through the tapped",
)

# 11e. hand.rs: a pending tap aim covers one tick's picks, then clears.
replace_once(
    hand_rs,
    r"""    pub(super) fn release_tick_targets(&mut self) {
        self.tick_hit.set(None);
        self.tick_mob = None;
        self.physical_hotbar_presses.end_tick();
    }
""",
    r"""    pub(super) fn release_tick_targets(&mut self) {
        self.tick_hit.set(None);
        self.tick_mob = None;
        // Zeryth C2: a tap's aim covered this tick's picks only.
        self.mcpe_tap_aim.set(None);
        self.physical_hotbar_presses.end_tick();
    }
""",
    "self.mcpe_tap_aim.set(None);\n        self.physical_hotbar_presses.end_tick();",
)
replace_once(
    hand_rs,
    r"""            self.clicks.miss_time = 10000;
            self.attack_clicks.clear();
""",
    r"""            self.clicks.miss_time = 10000;
            self.mcpe_tap_aim.set(None);
            self.attack_clicks.clear();
""",
    "self.clicks.miss_time = 10000;\n            self.mcpe_tap_aim.set(None);",
)

# 11f. remote input: a screen opening drops queued clicks and the tap aim with them.
replace_once(
    remote_input_rs,
    r"""        if !ready {
            // A screen's opening released the keys (`KeyMapping.releaseAll`).
            self.hotbar_presses.clear();
""",
    r"""        if !ready {
            // A screen's opening released the keys (`KeyMapping.releaseAll`).
            self.mcpe_tap_aim.set(None);
            self.hotbar_presses.clear();
""",
    "self.mcpe_tap_aim.set(None);\n            self.hotbar_presses.clear();",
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
    game_rs,
    r"""            touch_settings_dirty: false,
""",
    r"""            touch_settings_dirty: false,
            zeryth_jni_touch: Default::default(),
""",
    "            zeryth_jni_touch: Default::default(),",
)
replace_once(
    game_rs,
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
replace_once(game_rs, _look_old, _look_new, "self.mcpe_apply_look(delta, width, height);")
replace_once(
    game_rs,
    r"""                        if self.fps_at.elapsed() >= Duration::from_secs(1) {
                            self.fps = self.fps_frames as f32 / self.fps_at.elapsed().as_secs_f32();
                            self.fps_frames = 0;
                            self.fps_at = Instant::now();
                        }
""",
    r"""                        if self.fps_at.elapsed() >= Duration::from_secs(1) {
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
                if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {
                    log::warn!("Zeryth token {token}: {error}");
                }
            }
            return;
        }
        if let Some(button) = horizon_client::keybinds::mouse_button(token) {
            if let Err(error) = self.mouse_mapping(button, down, Source::Keyboard) {
                log::warn!("Zeryth token {token}: {error}");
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
            self.mcpe_tap_aim.set(None);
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
        if !look.is_empty() && (self.mcpe_touch_active() || self.zeryth_marker_playing()) {
            for delta in look {
                self.mcpe_apply_look(delta, width, height);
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
        self.pad.virtual_input = self.pad.injected != PadState::default();
""",
    r"""    pub(super) fn poll_pads(&mut self, event_loop: &dyn EventLoopCtl) {
        // Zeryth C3: consume the launcher overlay's JNI queues first (touch
        // reload, tokens, synthetic touches, look drags) so this iteration's
        // pad poll sees their state.
        self.zeryth_drain(event_loop);
        self.pad.virtual_input = self.pad.injected != PadState::default();
""",
    "        self.zeryth_drain(event_loop);\n        self.pad.virtual_input",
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
    game_rs,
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

print("patch: done")
