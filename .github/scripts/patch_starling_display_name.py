#!/usr/bin/env python3
"""Rename Starling -> Zeryth in user-visible display texts only.

Applied to a pinned Starling checkout in CI (see
docs/starling-update-checklist.md). Rules:
- Whole-literal "Starling" -> "Zeryth" only in the audited display files.
- Exact display phrases (control hub title, setup/exit dialogs, splash).
- Language-file string *values* (keys like "starling.*" stay), except
  credits lines, which keep their attribution.
- Never touches: file/folder names (StarlingVisuals.zip, paths), JNI
  symbols, URLs/user-agents, log prefixes ("Starling: ..."), identifiers.

Idempotent: running it twice is a no-op the second time. Fails loudly
when a required replacement is missing (upstream pin drift).
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "starling-src")

def repl(path: pathlib.Path, old: str, new: str, required: bool = True) -> int:
    if not path.is_file():
        if required:
            raise SystemExit(f"patch: missing file {path}")
        return 0
    text = path.read_text(encoding="utf-8")
    hits = text.count(old)
    already = text.count(new)
    if hits == 0 and already == 0 and required:
        raise SystemExit(f"patch: pattern not found in {path}: {old!r} (pin drift?)")
    if hits:
        path.write_text(text.replace(old, new), encoding="utf-8")
        print(f"patch: {path.relative_to(ROOT)}: {old!r} x{hits} -> {new!r}")
    return hits

CRATES = ROOT / "crates"

# Whole-literal display wordmarks/titles in audited files.
for rel in [
    "sunrise-client/src/android_control_theme.rs",
    "sunrise-client/src/ha_launcher/launcher.rs",
    "sunrise-client/src/ha_launcher/launcher_pages.rs",
    "sunrise-client/src/ui_theme.rs",
]:
    repl(CRATES / rel, '"Starling"', '"Zeryth"')

# Exact display phrases anywhere in the client crates.
PHRASES = [
    ('"Starling Control Hub"', '"Zeryth Control Hub"'),
    ('"Set up Starling"', '"Set up Zeryth"'),
    ('"Exit Starling?"', '"Exit Zeryth?"'),
    ('"Starling is ready"', '"Zeryth is ready"'),
    ('"Starling\'s build server"', '"Zeryth\'s build server"'),
    ('"Downloading Starling ', '"Downloading Zeryth '),
    ("so Starling started with the system driver", "so Zeryth started with the system driver"),
]
SEARCH_ROOTS = [
    CRATES / "sunrise-client/src",
    CRATES / "sunrise-client-render/src",
    CRATES / "sunrise-client-gameplay/src",
    CRATES / "sunrise-client-input/src",
]
for old, new in PHRASES:
    total = 0
    for base in SEARCH_ROOTS:
        if not base.is_dir():
            continue
        for path in base.rglob("*.rs"):
            total += repl(path, old, new, required=False)
    if total == 0:
        # Already patched?
        present = any(
            new in p.read_text(encoding="utf-8", errors="ignore")
            for base in SEARCH_ROOTS if base.is_dir()
            for p in base.rglob("*.rs")
        )
        if not present:
            raise SystemExit(f"patch: phrase not found anywhere: {old!r} (pin drift?)")
        print(f"patch: already applied: {old!r}")

# Embedded-launch fix: in the game process, backend::data_dir() falls
# back to the private dir (initialize() is only called by the launcher
# process), so onboarding/setup Config::load(private) resets the active
# theme to defaults after start() set it from the real game folder.
# Pointing the backend home at the routed storage folder in onStorage
# makes every data_dir() load read the hosting launcher's game folder.
repl(
    CRATES / "sunrise-client/src/android_lib.rs",
    "        sunrise_client::android::set_shared_folder(String::from(folder).into());",
    "        let folder = String::from(folder);\n"
    "        sunrise_client::android::set_shared_folder(folder.clone().into());\n"
    "        sunrise_client::ha_launcher::backend::initialize(folder.into());",
)

# In-game Catalog opens the hosting launcher Compose overlay (Android only):
# open_catalog_on hands off via JNI instead of showing the engine catalog.
# Anchor survives replacement, so guard on the new fn's presence instead
# of the generic repl (which would insert it twice on the second pass).
_android_rs = CRATES / "sunrise-client/src/android.rs"
_android_text = _android_rs.read_text(encoding="utf-8")
if "pub fn open_zeryth_catalog" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _android_rs.write_text(
        _android_text.replace(
            _anchor,
            "/// Zeryth integration: hand off to the hosting launcher's mod store\n"
            "/// instead of showing the engine's own catalog screen.\n"
            "pub fn open_zeryth_catalog() {\n"
            "    set_hub_open(true);\n"
            "    with_activity(|env, activity| {\n"
            "        env.call_method(activity, \"openZerythCatalog\", \"()V\", &[]).map(drop)\n"
            "    });\n"
            "}\n\n" + _anchor,
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_android_rs.relative_to(ROOT)}: open_zeryth_catalog inserted")
# Presence-guarded + signature-based: staging widens pub(super) to pub
# and restores pristine files, so match the fn signature line (any
# visibility) and insert the redirect right after its opening brace.
_mod_catalog = CRATES / "sunrise-client-gameplay/src/game/starling/mod_catalog.rs"
_mod_catalog_text = _mod_catalog.read_text(encoding="utf-8")
if "open_zeryth_catalog()" not in _mod_catalog_text:
    import re as _re
    _m = _re.search(r"fn open_catalog_on\(&mut self, shelf: Shelf\) \{\n", _mod_catalog_text)
    if not _m:
        raise SystemExit(f"patch: open_catalog_on signature not found in {_mod_catalog} (pin drift?)")
    _insert = (
        "        #[cfg(target_os = \"android\")]\n"
        "        {\n"
        "            sunrise_client::android::open_zeryth_catalog();\n"
        "            return;\n"
        "        }\n"
    )
    _mod_catalog.write_text(
        _mod_catalog_text[:_m.end()] + _insert + _mod_catalog_text[_m.end():],
        encoding="utf-8",
    )
    print(f"patch: {_mod_catalog.relative_to(ROOT)}: open_catalog_on redirected")

# Hub hand-off: the hub button opens the hosting launcher's Compose hub
# overlay on Android; overlay close requests a touch-settings reload and
# the Customize button requests the Rust layout editor, both consumed at
# the gameplay touch-input site.
_android_rs = CRATES / "sunrise-client/src/android.rs"
_android_text = _android_rs.read_text(encoding="utf-8")
if "pub fn open_zeryth_hub" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _hub_fns = (
        "/// Zeryth integration: flags/requests from the hosting launcher's\n"
        "/// Compose hub overlay.\n"
        "pub static TOUCH_RELOAD_REQUESTED: std::sync::atomic::AtomicBool =\n"
        "    std::sync::atomic::AtomicBool::new(false);\n"
        "pub static EDITOR_REQUESTED: std::sync::atomic::AtomicBool =\n"
        "    std::sync::atomic::AtomicBool::new(false);\n"
        "pub static HUB_OPEN: std::sync::atomic::AtomicBool =\n"
        "    std::sync::atomic::AtomicBool::new(false);\n\n"
        "pub fn request_touch_reload() {\n"
        "    TOUCH_RELOAD_REQUESTED.store(true, std::sync::atomic::Ordering::SeqCst);\n"
        "}\n\n"
        "pub fn take_touch_reload_requested() -> bool {\n"
        "    TOUCH_RELOAD_REQUESTED.swap(false, std::sync::atomic::Ordering::SeqCst)\n"
        "}\n\n"
        "pub fn request_editor() {\n"
        "    EDITOR_REQUESTED.store(true, std::sync::atomic::Ordering::SeqCst);\n"
        "}\n\n"
        "pub fn take_editor_requested() -> bool {\n"
        "    EDITOR_REQUESTED.swap(false, std::sync::atomic::Ordering::SeqCst)\n"
        "}\n\n"
        "pub fn set_hub_open(open: bool) {\n"
        "    HUB_OPEN.store(open, std::sync::atomic::Ordering::SeqCst);\n"
        "}\n\n"
        "pub fn zeryth_hub_open() -> bool {\n"
        "    HUB_OPEN.load(std::sync::atomic::Ordering::SeqCst)\n"
        "}\n\n"
        "/// Zeryth integration: hand off to the hosting launcher's Compose hub.\n"
        "pub fn open_zeryth_hub() {\n"
        "    set_hub_open(true);\n"
        "    with_activity(|env, activity| {\n"
        "        env.call_method(activity, \"openZerythHub\", \"()V\", &[]).map(drop)\n"
        "    });\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _hub_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: open_zeryth_hub inserted")

_android_lib = CRATES / "sunrise-client/src/android_lib.rs"
_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeReloadTouch" not in _android_lib_text:
    _anchor = "        sunrise_client::ha_launcher::backend::initialize(folder.into());\n    }\n}"
    if _anchor not in _android_lib_text:
        raise SystemExit(f"patch: onStorage anchor not found in {_android_lib} (pin drift?)")
    _jni_fns = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeReloadTouch(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        ") {\n"
        "    sunrise_client::android::request_touch_reload();\n"
        "}\n\n"
        "#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeOpenHubEditor(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        ") {\n"
        "    sunrise_client::android::request_editor();\n"
        "}\n\n"
        "#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeSetZerythHubOpen(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    open: jni::sys::jboolean,\n"
        ") {\n"
        "    sunrise_client::android::set_hub_open(open != 0);\n"
        "}"
    )
    _android_lib.write_text(
        _android_lib_text.replace(_anchor, _anchor + _jni_fns, 1), encoding="utf-8"
    )
    print(f"patch: {_android_lib.relative_to(ROOT)}: touch reload/editor JNI inserted")

_hub_toggle = CRATES / "sunrise-client/src/android_control_ui.rs"
_hub_text = _hub_toggle.read_text(encoding="utf-8")
if "sunrise_client::android::open_zeryth_hub()" not in _hub_text:
    _old_toggle = (
        "                        self.floating_menu = !self.floating_menu;\n"
        "                        if self.floating_menu {"
    )
    if _hub_text.count(_old_toggle) != 1:
        raise SystemExit(f"patch: hub toggle anchor not unique/found in {_hub_toggle} (pin drift?)")
    _hub_text = _hub_text.replace(
        _old_toggle,
        "                        // Zeryth integration: on Android the hub button opens\n"
        "                        // the hosting launcher's Compose hub overlay instead.\n"
        "                        #[cfg(target_os = \"android\")]\n"
        "                        {\n"
        "                            sunrise_client::android::open_zeryth_hub();\n"
        "                            return Some(InGameMenuAction::Close);\n"
        "                        }\n" + _old_toggle,
        1,
    )
    _hub_toggle.write_text(_hub_text, encoding="utf-8")
    print(f"patch: {_hub_toggle.relative_to(ROOT)}: hub button redirected")

# Zeryth controls bridge (method B): the hosting launcher draws its own
# ZL2/ZL1 controls as an Android overlay over the game surface and drives
# the engine through JNI. The engine keeps look/menus but draws and
# hit-tests no touch controls while `zeryth-controls.json` exists in the
# game dir; the flag is refreshed in mobile_frame (same place the hub
# requests are consumed). Held tokens (press/release) extend the existing
# one-shot custom input queue.
_controls_layout = CRATES / "sunrise-client-render/src/android_controls/layout.rs"
_controls_layout_text = _controls_layout.read_text(encoding="utf-8")
if "fn zeryth_controls()" not in _controls_layout_text:
    _style_anchor = (
        "#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]\n"
        "pub struct PresetMeta {\n"
    )
    if _controls_layout_text.count(_style_anchor) != 1:
        raise SystemExit(f"patch: PresetMeta anchor not unique/found in {_controls_layout} (pin drift?)")
    _controls_layout.write_text(
        _controls_layout_text.replace(
            _style_anchor,
            "/// Zeryth: the hosting launcher's Compose controls are drawn over the\n"
            "/// game (ZL2/ZL1); the engine keeps look and menus but draws and\n"
            "/// hit-tests no touch controls of its own.\n"
            "pub static ZERYTH_CONTROLS: std::sync::atomic::AtomicBool =\n"
            "    std::sync::atomic::AtomicBool::new(false);\n\n"
            "pub fn set_zeryth_controls(on: bool) {\n"
            "    ZERYTH_CONTROLS.store(on, std::sync::atomic::Ordering::SeqCst);\n"
            "}\n\n"
            "pub fn zeryth_controls() -> bool {\n"
            "    ZERYTH_CONTROLS.load(std::sync::atomic::Ordering::SeqCst)\n"
            "}\n\n"
            "/// Zeryth: whether the launcher's controls overlay is active. The\n"
            "/// marker is stat'ed at most once a second; the touch and per-frame\n"
            "/// sites share this cache, so a scheme change shows within ~1s.\n"
            "pub fn zeryth_controls_present(dir: &std::path::Path) -> bool {\n"
            "    static CACHE: std::sync::Mutex<Option<(std::time::Instant, bool)>> =\n"
            "        std::sync::Mutex::new(None);\n"
            "    let now = std::time::Instant::now();\n"
            "    if let Ok(mut cache) = CACHE.lock() {\n"
            "        if let Some((at, present)) = *cache\n"
            "            && now.duration_since(at).as_secs_f32() < 1.0\n"
            "        {\n"
            "            return present;\n"
            "        }\n"
            "        let present = dir.join(\"zeryth-controls.json\").is_file();\n"
            "        *cache = Some((now, present));\n"
            "        return present;\n"
            "    }\n"
            "    dir.join(\"zeryth-controls.json\").is_file()\n"
            "}\n\n"
            "/// Zeryth: the launcher's floating ball replaces the engine's H hub\n"
            "/// button; only that button is suppressed, not the other controls.\n"
            "pub static ZERYTH_BALL: std::sync::atomic::AtomicBool =\n"
            "    std::sync::atomic::AtomicBool::new(false);\n\n"
            "pub fn set_zeryth_ball(on: bool) {\n"
            "    ZERYTH_BALL.store(on, std::sync::atomic::Ordering::SeqCst);\n"
            "}\n\n"
            "pub fn zeryth_ball() -> bool {\n"
            "    ZERYTH_BALL.load(std::sync::atomic::Ordering::SeqCst)\n"
            "}\n\n" + _style_anchor,
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_controls_layout.relative_to(ROOT)}: zeryth controls flag inserted")

_controls_draw = CRATES / "sunrise-client-render/src/android_controls.rs"
_controls_draw_text = _controls_draw.read_text(encoding="utf-8")
if "zeryth_controls()" not in _controls_draw_text:
    _at_anchor = (
        "    pub fn control_at(&self, point: [f32; 2]) -> Option<Control> {\n"
    )
    _point_anchor = (
        "    pub fn control_at_point(&self, point: [f32; 2]) -> bool {\n"
    )
    for _a in (_at_anchor, _point_anchor):
        if _controls_draw_text.count(_a) != 1:
            raise SystemExit(f"patch: controls anchor not unique/found in {_controls_draw} (pin drift?)")
    _controls_draw_text = _controls_draw_text.replace(
        _at_anchor,
        _at_anchor
        + "        if layout::zeryth_controls() {\n"
        "            return None;\n"
        "        }\n",
        1,
    )
    _controls_draw_text = _controls_draw_text.replace(
        _point_anchor,
        _point_anchor
        + "        if layout::zeryth_controls() {\n"
        "            return false;\n"
        "        }\n",
        1,
    )
    _controls_draw.write_text(_controls_draw_text, encoding="utf-8")
    print(f"patch: {_controls_draw.relative_to(ROOT)}: zeryth controls suppression inserted")

_controls_draw_text = _controls_draw.read_text(encoding="utf-8")
if "set_zeryth_controls," not in _controls_draw_text:
    _reexport_anchor = (
        "pub use layout::{\n"
        "    Control, ControlStyle, JoystickMoveArea, JoystickStyle, Mode, Placement, PresetMeta, Settings,\n"
        "};\n"
    )
    if _controls_draw_text.count(_reexport_anchor) != 1:
        raise SystemExit(f"patch: android_controls re-export anchor not unique/found in {_controls_draw} (pin drift?)")
    _controls_draw.write_text(
        _controls_draw_text.replace(
            _reexport_anchor,
            "pub use layout::{\n"
            "    Control, ControlStyle, JoystickMoveArea, JoystickStyle, Mode, Placement, PresetMeta, Settings,\n"
            "    set_zeryth_ball, set_zeryth_controls, zeryth_ball, zeryth_controls,\n"
            "    zeryth_controls_present,\n"
            "};\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_controls_draw.relative_to(ROOT)}: zeryth controls re-exported")

# The engine's H hub button is replaced by the launcher's floating ball:
# suppress only that button's draw and hit-test while the ball is shown.
_control_ui = CRATES / "sunrise-client/src/android_control_ui.rs"
_control_ui_text = _control_ui.read_text(encoding="utf-8")
if "zeryth_ball()" not in _control_ui_text:
    _draw_anchor = (
        "        if !settings.show_control_hub {\n"
        "            return;\n"
        "        }\n"
    )
    _touch_anchor = (
        "        if !settings.show_control_hub {\n"
        "            self.floating_menu = false;\n"
        "            self.floating_drag = None;\n"
        "            return None;\n"
        "        }\n"
    )
    if _control_ui_text.count(_draw_anchor) != 1:
        raise SystemExit(f"patch: floating menu draw anchor not unique/found in {_control_ui} (pin drift?)")
    if _control_ui_text.count(_touch_anchor) != 1:
        raise SystemExit(f"patch: floating menu touch anchor not unique/found in {_control_ui} (pin drift?)")
    _control_ui_text = _control_ui_text.replace(
        _draw_anchor,
        _draw_anchor
        + "        if crate::android_controls::zeryth_ball() {\n"
        "            return;\n"
        "        }\n",
        1,
    )
    _control_ui_text = _control_ui_text.replace(
        _touch_anchor,
        _touch_anchor
        + "        if crate::android_controls::zeryth_ball() {\n"
        "            self.floating_menu = false;\n"
        "            self.floating_drag = None;\n"
        "            return None;\n"
        "        }\n",
        1,
    )
    _control_ui.write_text(_control_ui_text, encoding="utf-8")
    print(f"patch: {_control_ui.relative_to(ROOT)}: engine H hub button suppressed")

_controls_hud = CRATES / "sunrise-client-gameplay/src/game/starling/mobile_controls/mod.rs"
_controls_hud_text = _controls_hud.read_text(encoding="utf-8")
if "fn mobile_draw(&self, b: &mut HudBatch) {\n        if sunrise_client::android_controls::zeryth_controls()" not in _controls_hud_text:
    # Staging (--widen) rewrites the visibility, so match the signature body.
    _hud_re = _re.compile(r"fn mobile_draw\(&self, b: &mut HudBatch\) \{\n")
    _hud_matches = list(_hud_re.finditer(_controls_hud_text))
    if len(_hud_matches) != 1:
        raise SystemExit(f"patch: mobile_draw anchor not unique/found in {_controls_hud} (pin drift?)")
    _hud_at = _hud_matches[0]
    _controls_hud.write_text(
        _controls_hud_text[: _hud_at.end()]
        + "        if sunrise_client::android_controls::zeryth_controls() {\n"
        "            return;\n"
        "        }\n"
        + _controls_hud_text[_hud_at.end() :],
        encoding="utf-8",
    )
    print(f"patch: {_controls_hud.relative_to(ROOT)}: zeryth controls draw suppressed")

_controls_custom = CRATES / "sunrise-client-render/src/android_controls/custom.rs"
_controls_custom_text = _controls_custom.read_text(encoding="utf-8")
if "zeryth_controls()" not in _controls_custom_text:
    _custom_anchor = "    pub fn custom_at(&self, point: [f32; 2]) -> Option<usize> {\n"
    if _controls_custom_text.count(_custom_anchor) != 1:
        raise SystemExit(f"patch: custom_at anchor not unique/found in {_controls_custom} (pin drift?)")
    _controls_custom.write_text(
        _controls_custom_text.replace(
            _custom_anchor,
            _custom_anchor
            + "        if layout::zeryth_controls() {\n"
            "            return None;\n"
            "        }\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_controls_custom.relative_to(ROOT)}: custom_at suppression inserted")

# First-run choice card removed: it offered "Launcher", an entry into the
# engine's own launcher UI. ZL2 hosts the launcher, so the engine always
# opens the game directly; the pending onboarding state is completed here.
_onboarding = CRATES / "sunrise-client-gameplay/src/game/starling/setup/onboarding.rs"
_onboarding_text = _onboarding.read_text(encoding="utf-8")
if "the first-run choice card is removed" not in _onboarding_text:
    _onb_anchor = (
        "        Self {\n"
        "            onboarding: pending.then_some(Onboarding {\n"
    )
    if _onboarding_text.count(_onb_anchor) != 1:
        raise SystemExit(f"patch: onboarding construction anchor not unique/found in {_onboarding} (pin drift?)")
    _onboarding.write_text(
        _onboarding_text.replace(
            _onb_anchor,
            "        // Zeryth: the first-run choice card is removed (it exposed\n"
            "        // the engine launcher); the game always opens directly.\n"
            "        let pending = if pending {\n"
            "            config.open_directly = true;\n"
            "            config.onboarding = OnboardingState::Complete;\n"
            "            if let Err(error) = config.save(&home) {\n"
            "                log::warn!(\"Starling: could not save first-run setup: {error}\");\n"
            "            }\n"
            "            false\n"
            "        } else {\n"
            "            false\n"
            "        };\n" + _onb_anchor,
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_onboarding.relative_to(ROOT)}: first-run choice card removed")

# Missing session file is not an error: the launcher passes
# --session-file zeryth-session.json, the engine deletes it after reading,
# and a later re-parse of the same args then fails with os error 2, which
# the title screen draws as a long offline_reason string across the top.
# Treat a nonexistent session file as "no session" (offline, no error).
_launch_auth = CRATES / "sunrise-client-gameplay/src/game/runtime/launch_options_client.rs"
_launch_auth_text = _launch_auth.read_text(encoding="utf-8")
if "Path::new(p).exists()" not in _launch_auth_text:
    _session_anchor = "                .filter(|p| !p.is_empty())\n"
    if _launch_auth_text.count(_session_anchor) != 1:
        raise SystemExit(f"patch: session_file filter anchor not unique/found in {_launch_auth} (pin drift?)")
    _launch_auth.write_text(
        _launch_auth_text.replace(
            _session_anchor,
            "                .filter(|p| !p.is_empty() && std::path::Path::new(p).exists())\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_launch_auth.relative_to(ROOT)}: missing session file ignored")

# Clear the hub-open flag atomically with focus regain: Java-side clears
# (onResume/onDestroy) race the engine's Focused(true) event, and a frame
# in between would still trip pause_if_inactive.
_game_client = CRATES / "sunrise-client-gameplay/src/game/game_client.rs"
_game_client_text = _game_client.read_text(encoding="utf-8")
if "set_hub_open(false)" not in _game_client_text:
    _focus_anchor = (
        "                    self.client.focus_lost = (!focused).then(Instant::now);\n"
        "                    if focused {\n"
    )
    if _game_client_text.count(_focus_anchor) != 1:
        raise SystemExit(f"patch: Focused anchor not unique/found in {_game_client} (pin drift?)")
    _game_client.write_text(
        _game_client_text.replace(
            _focus_anchor,
            _focus_anchor
            + "                        sunrise_client::android::set_hub_open(false);\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_game_client.relative_to(ROOT)}: hub-open flag cleared on focus regain")

# No-pause while the Compose hub overlay is open: the overlay activity
# steals window focus, which would otherwise trip pause_if_inactive
# (pauseOnLostFocus) and pop the vanilla Pause screen behind/after the hub.
_pointer = CRATES / "sunrise-client-gameplay/src/game/interface/pointer_capture.rs"
_pointer_text = _pointer.read_text(encoding="utf-8")
if "zeryth_hub_open" not in _pointer_text:
    _pause_anchor = '            && self.client.settings.file.bool("pauseOnLostFocus")\n'
    if _pointer_text.count(_pause_anchor) != 1:
        raise SystemExit(f"patch: pauseOnLostFocus anchor not unique/found in {_pointer} (pin drift?)")
    _pointer.write_text(
        _pointer_text.replace(
            _pause_anchor,
            _pause_anchor
            + "            && !sunrise_client::android::zeryth_hub_open()\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_pointer.relative_to(ROOT)}: hub-open pause suppression inserted")

# ZL2 always draws the crosshair (aiming is crosshair-based) without changing
# the touch Mode, which would alter tap/hotbar semantics.
_touch_cross = CRATES / "sunrise-client-gameplay/src/game/starling/touch/mod.rs"
_touch_cross_text = _touch_cross.read_text(encoding="utf-8")
if "ZL2 always shows the crosshair" not in _touch_cross_text:
    import re as _re

    # Staging (--widen) turns pub(super) into pub, so match the signature
    # regardless of its visibility (as the mobile_draw regex above does).
    _cross_re = _re.compile(
        r"(?m)^[ \t]*(?:pub(?:\([^)\n]*\))?[ \t]+)?fn touch_hides_crosshair\(&self\) -> bool \{\n"
    )
    _cross_matches = list(_cross_re.finditer(_touch_cross_text))
    if len(_cross_matches) != 1:
        raise SystemExit(f"patch: touch_hides_crosshair anchor not unique/found in {_touch_cross} (pin drift?)")
    _cm = _cross_matches[0]
    _touch_cross.write_text(
        _touch_cross_text[: _cm.end()]
        + "        // ZL2 always shows the crosshair.\n"
        "        if sunrise_client::android_controls::zeryth_controls() {\n"
        "            return false;\n"
        "        }\n"
        + _touch_cross_text[_cm.end() :],
        encoding="utf-8",
    )
    print(f"patch: {_touch_cross.relative_to(ROOT)}: ZL2 crosshair draw forced")

_mobile = CRATES / "sunrise-client-gameplay/src/game/starling/mobile_controls/mod.rs"
_mobile_text = _mobile.read_text(encoding="utf-8")
if "take_touch_reload_requested" not in _mobile_text:
    _anchor = "        let hub_before = self.client.mobile.ui.hub_state();"
    if _anchor not in _mobile_text:
        raise SystemExit(f"patch: hub_before anchor not found in {_mobile} (pin drift?)")
    _mobile.write_text(
        _mobile_text.replace(
            _anchor,
            "        // Zeryth integration: the hosting launcher's Compose hub\n"
            "        // writes sunrise-touch.json directly; reload it (and honor\n"
            "        // a Customize Controls delegation) before touch handling.\n"
            "        if sunrise_client::android::take_touch_reload_requested() {\n"
            "            let fresh =\n"
            "                sunrise_client::android_controls::Settings::load_from(\n"
            "                    &Self::game_dir().join(\"sunrise-touch.json\"),\n"
            "                );\n"
            "            self.client.settings.touch = fresh.clone();\n"
            "            self.client.mobile.controls.settings = fresh;\n"
            "            self.client.settings.sunrise =\n"
            "                sunrise_client::graphics::Graphics::load(&Self::game_dir());\n"
            "        }\n"
            "        if sunrise_client::android::take_editor_requested() {\n"
            "            self.client.mobile.controls.open_editor();\n"
            "            self.android_sync_pointer();\n"
            "        }\n"
            "        if let Some(token) = sunrise_client::android::take_custom_input() {\n"
            "            self.android_sync_pointer();\n"
            "            self.android_custom_token_tap(&token);\n"
            "        }\n"
            "        for (token, down) in sunrise_client::android::take_custom_input_states() {\n"
            "            self.android_custom_token_edge(&token, down);\n"
            "        }\n"
            "        sunrise_client::android_controls::set_zeryth_controls(\n"
            "            sunrise_client::android_controls::zeryth_controls_present(&Self::game_dir()),\n"
            "        );\n"
            "        sunrise_client::android::set_zeryth_playing(\n"
            "            self.client.title.0.is_none()\n"
            "                && self.client.screen == Screen::Playing\n"
            "                && !self.pause\n"
            "                && !self.pad_in_menu(),\n"
            "        );\n" + _anchor,
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_mobile.relative_to(ROOT)}: touch reload/editor consumption inserted")

# Per-frame consumption of the same requests in mobile_frame: the touch
# site above only runs on touch events, so the layout editor (and custom
# input tokens) would otherwise wait for the next tap after the hub closes.
_mobile_text = _mobile.read_text(encoding="utf-8")
if "consume hub requests per frame" not in _mobile_text:
    # Staging (--widen) rewrites the signature visibility (and possibly the
    # receiver name), so anchor on the fn name + mobile_init() call instead
    # of the exact pristine signature.
    _frame_re = _re.compile(
        r"fn mobile_frame\([^\n]*\{\n"
        r"(?P<indent>[ \t]*)(?P<recv>self|this)\.mobile_init\(\);\n"
    )
    _frame_matches = list(_frame_re.finditer(_mobile_text))
    if len(_frame_matches) != 1:
        raise SystemExit(f"patch: mobile_frame anchor not unique/found in {_mobile} (pin drift?)")
    _fm = _frame_matches[0]
    _recv = _fm.group("recv")
    _block = (
        "        // Zeryth integration: consume hub requests per frame.\n"
        "        sunrise_client::android::push_frame_time();\n"
        "        if sunrise_client::android::take_touch_reload_requested() {\n"
        "            let fresh =\n"
        "                sunrise_client::android_controls::Settings::load_from(\n"
        "                    &Self::game_dir().join(\"sunrise-touch.json\"),\n"
        "                );\n"
        "            self.client.settings.touch = fresh.clone();\n"
        "            self.client.mobile.controls.settings = fresh;\n"
        "            self.client.settings.sunrise =\n"
        "                sunrise_client::graphics::Graphics::load(&Self::game_dir());\n"
        "        }\n"
        "        if sunrise_client::android::take_editor_requested() {\n"
        "            self.client.mobile.controls.open_editor();\n"
        "            self.android_sync_pointer();\n"
        "        }\n"
        "        if let Some(token) = sunrise_client::android::take_custom_input() {\n"
        "            self.android_sync_pointer();\n"
        "            self.android_custom_token_tap(&token);\n"
        "        }\n"
        # The separate controls window owns every touch while it is touchable,
        # so the engine's touch site never runs: held tokens must be drained
        # here too, and the playing/marker flags refreshed per frame.
        "        for (token, down) in sunrise_client::android::take_custom_input_states() {\n"
        "            self.android_custom_token_edge(&token, down);\n"
        "        }\n"
        # Look drags forwarded by the launcher overlay: normalized fractions
        # of the drawable surface, the units controls.update returns
        # (android_controls.rs: \"Coordinates are fractions of the drawable
        # surface\"). Apply exactly as mobile_touch does at
        # mobile_controls/mod.rs:675-702.
        "        for [dx, dy] in sunrise_client::android::take_touch_look() {\n"
        "            if self.client.screen == Screen::Playing {\n"
        "                let [w, h] = self.touch_size();\n"
        "                let turn = sunrise_client::android_controls::camera_delta_with_mouse(\n"
        "                    [dx, dy],\n"
        "                    w,\n"
        "                    h,\n"
        "                    &self.client.mobile.controls.settings,\n"
        "                    self.client.settings.sensitivity as f32,\n"
        "                    self.client.settings.invert_x,\n"
        "                    self.client.settings.invert_y,\n"
        "                    1.0,\n"
        "                );\n"
        "                if turn != [0., 0.] {\n"
        "                    self.client.tutorial.mouse(turn[0] as f64, turn[1] as f64);\n"
        "                    self.turn_player(turn[0] as f64 / 0.15, turn[1] as f64 / 0.15);\n"
        "                }\n"
        "            }\n"
        "        }\n"
        # Synthetic touches replayed from the launcher panel: fed through the
        # same WindowEvent::Touch entry as real fingers, so menu/gameplay/
        # hotbar routing is identical. x/y are fractions of the drawable
        # surface; winit touches are window pixels.
        "        for (action, pointer, x, y) in sunrise_client::android::take_touch_events() {\n"
        "            let [w, h] = self.touch_size();\n"
        # action 3 is not a touch: it moves the engine cursor so menus
        # highlight under the launcher's virtual mouse.
        "            if action == 3 {\n"
        "                if let Some(id) = self.client.window.0.as_ref().map(|w| w.id()) {\n"
        "                    self.handle_window_event(\n"
        "                        events,\n"
        "                        id,\n"
        "                        winit::event::WindowEvent::CursorMoved {\n"
        "                            device_id: winit::event::DeviceId::dummy(),\n"
        "                            position: winit::dpi::PhysicalPosition::new(\n"
        "                                f64::from(x) * f64::from(w),\n"
        "                                f64::from(y) * f64::from(h),\n"
        "                            ),\n"
        "                        },\n"
        "                        InputOrigin::User,\n"
        "                    );\n"
        "                }\n"
        "                continue;\n"
        "            }\n"
        "            let phase = match action {\n"
        "                0 => winit::event::TouchPhase::Started,\n"
        "                1 => winit::event::TouchPhase::Moved,\n"
        "                2 => winit::event::TouchPhase::Ended,\n"
        "                _ => continue,\n"
        "            };\n"
        "            let touch = winit::event::Touch {\n"
        "                device_id: winit::event::DeviceId::dummy(),\n"
        "                phase,\n"
        "                location: winit::dpi::PhysicalPosition::new(\n"
        "                    f64::from(x) * f64::from(w),\n"
        "                    f64::from(y) * f64::from(h),\n"
        "                ),\n"
        "                force: None,\n"
        "                id: pointer.max(0) as u64,\n"
        "            };\n"
        "            if let Some(id) = self.client.window.0.as_ref().map(|w| w.id()) {\n"
        "                self.handle_window_event(\n"
        "                    events,\n"
        "                    id,\n"
        "                    winit::event::WindowEvent::Touch(touch),\n"
        "                    InputOrigin::User,\n"
        "                );\n"
        "            }\n"
        "        }\n"
        "        sunrise_client::android_controls::set_zeryth_controls(\n"
        "            sunrise_client::android_controls::zeryth_controls_present(&Self::game_dir()),\n"
        "        );\n"
        # ZL2 aims at the crosshair. The hotbar's Started check runs before
        # controls.update and is not mode-gated, so slot selection still works.
        "        if sunrise_client::android_controls::zeryth_controls() {\n"
        "            self.client.mobile.controls.settings.mode =\n"
        "                sunrise_client::android_controls::Mode::Crosshair;\n"
        "        }\n"
        "        sunrise_client::android::set_zeryth_playing(\n"
        "            self.client.title.0.is_none()\n"
        "                && self.client.screen == Screen::Playing\n"
        "                && !self.pause\n"
        "                && !self.pad_in_menu(),\n"
        "        );\n"
    ).replace("self.", _recv + ".")
    _mobile.write_text(
        _mobile_text[: _fm.end()] + _block + _mobile_text[_fm.end() :],
        encoding="utf-8",
    )
    print(f"patch: {_mobile.relative_to(ROOT)}: per-frame hub request consumption inserted")

# Custom-input hand-off: the Compose hub's Send Custom Input picker queues
# a token here; gameplay consumes it through the same dispatch the Rust
# picker's SendCustomInput action uses.
_android_text = _android_rs.read_text(encoding="utf-8")
if "CUSTOM_INPUT_REQUESTED" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _custom_fns = (
        "/// Zeryth integration: a custom-input token queued by the hosting\n"
        "/// launcher's Compose hub (Send Custom Input picker).\n"
        "pub static CUSTOM_INPUT_REQUESTED: std::sync::Mutex<Option<String>> =\n"
        "    std::sync::Mutex::new(None);\n\n"
        "pub fn request_custom_input(token: String) {\n"
        "    if let Ok(mut slot) = CUSTOM_INPUT_REQUESTED.lock() {\n"
        "        *slot = Some(token);\n"
        "    }\n"
        "}\n\n"
        "pub fn take_custom_input() -> Option<String> {\n"
        "    CUSTOM_INPUT_REQUESTED.lock().ok().and_then(|mut slot| slot.take())\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _custom_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: custom input queue inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeSendCustomInput" not in _android_lib_text:
    _anchor = "    sunrise_client::android::request_editor();\n}"
    if _anchor not in _android_lib_text:
        raise SystemExit(f"patch: JNI anchor not found in {_android_lib} (pin drift?)")
    _jni_fn = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeSendCustomInput(\n"
        "    mut _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    token: jni::objects::JString,\n"
        ") {\n"
        "    if token.is_null() {\n"
        "        return;\n"
        "    }\n"
        "    if let Ok(token) = _env.get_string(&token) {\n"
        "        sunrise_client::android::request_custom_input(String::from(token));\n"
        "    }\n"
        "}"
    )
    _android_lib.write_text(
        _android_lib_text.replace(_anchor, _anchor + _jni_fn, 1), encoding="utf-8"
    )
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeSendCustomInput inserted")

# Held-token bridge (method B): the ZL2 controls overlay sends press and
# release for the same tokens the one-shot picker taps, so movement keys
# and mouse buttons can stay held while the launcher overlay owns them.
_android_text = _android_rs.read_text(encoding="utf-8")
if "CUSTOM_INPUT_STATES" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _state_fns = (
        "/// Zeryth integration: held custom-input tokens (ZL2 controls\n"
        "/// overlay press/release pairs).\n"
        "pub static CUSTOM_INPUT_STATES: std::sync::Mutex<Vec<(String, bool)>> =\n"
        "    std::sync::Mutex::new(Vec::new());\n\n"
        "pub fn push_custom_input_state(token: String, down: bool) {\n"
        "    if let Ok(mut queue) = CUSTOM_INPUT_STATES.lock() {\n"
        "        queue.push((token, down));\n"
        "    }\n"
        "}\n\n"
        "pub fn take_custom_input_states() -> Vec<(String, bool)> {\n"
        "    CUSTOM_INPUT_STATES\n"
        "        .lock()\n"
        "        .map(|mut queue| std::mem::take(&mut *queue))\n"
        "        .unwrap_or_default()\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _state_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: held custom input queue inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeSendCustomInputState" not in _android_lib_text:
    _anchor = (
        "    if let Ok(token) = _env.get_string(&token) {\n"
        "        sunrise_client::android::request_custom_input(String::from(token));\n"
        "    }\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: JNI state anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_state = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeSendCustomInputState(\n"
        "    mut _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    token: jni::objects::JString,\n"
        "    down: jni::sys::jboolean,\n"
        ") {\n"
        "    if token.is_null() {\n"
        "        return;\n"
        "    }\n"
        "    if let Ok(token) = _env.get_string(&token) {\n"
        "        sunrise_client::android::push_custom_input_state(String::from(token), down != 0);\n"
        "    }\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_state, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeSendCustomInputState inserted")

_android_text = _android_rs.read_text(encoding="utf-8")
if "ZERYTH_PLAYING" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _playing_fns = (
        "/// Zeryth integration: whether the engine is in active gameplay, so\n"
        "/// the launcher's controls overlay only takes touches then.\n"
        "pub static ZERYTH_PLAYING: std::sync::atomic::AtomicBool =\n"
        "    std::sync::atomic::AtomicBool::new(false);\n\n"
        "pub fn set_zeryth_playing(playing: bool) {\n"
        "    ZERYTH_PLAYING.store(playing, std::sync::atomic::Ordering::SeqCst);\n"
        "}\n\n"
        "pub fn zeryth_playing() -> bool {\n"
        "    ZERYTH_PLAYING.load(std::sync::atomic::Ordering::SeqCst)\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _playing_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: playing flag inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeZerythPlaying" not in _android_lib_text:
    _anchor = (
        "    if let Ok(token) = _env.get_string(&token) {\n"
        "        sunrise_client::android::push_custom_input_state(String::from(token), down != 0);\n"
        "    }\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: playing JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_playing = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeZerythPlaying(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        ") -> jni::sys::jboolean {\n"
        "    jni::sys::jboolean::from(sunrise_client::android::zeryth_playing())\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_playing, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeZerythPlaying inserted")

# Look forwarding (method B v2): the ZL2 controls overlay runs in its own
# window and owns every touch while it is touchable, so unoccupied/move-only
# pointer drags are forwarded as normalized look deltas and applied by the
# game loop, exactly like mobile_touch's touch look.
_android_text = _android_rs.read_text(encoding="utf-8")
if "TOUCH_LOOK" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _look_fns = (
        "/// Zeryth integration: look drags from the ZL2 controls overlay,\n"
        "/// as fractions of the drawable surface (the units controls.update\n"
        "/// returns). Capped so a stuck producer cannot grow it without bound.\n"
        "pub static TOUCH_LOOK: std::sync::Mutex<Vec<[f32; 2]>> =\n"
        "    std::sync::Mutex::new(Vec::new());\n\n"
        "pub fn push_touch_look(dx: f32, dy: f32) {\n"
        "    if !(dx.is_finite() && dy.is_finite()) {\n"
        "        return;\n"
        "    }\n"
        "    if let Ok(mut queue) = TOUCH_LOOK.lock() {\n"
        "        if queue.len() < 64 {\n"
        "            queue.push([dx, dy]);\n"
        "        }\n"
        "    }\n"
        "}\n\n"
        "pub fn take_touch_look() -> Vec<[f32; 2]> {\n"
        "    TOUCH_LOOK\n"
        "        .lock()\n"
        "        .map(|mut queue| std::mem::take(&mut *queue))\n"
        "        .unwrap_or_default()\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _look_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: touch look queue inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeTouchLook" not in _android_lib_text:
    _anchor = (
        "    jni::sys::jboolean::from(sunrise_client::android::zeryth_playing())\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: touch look JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_look = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeTouchLook(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    dx: jni::sys::jfloat,\n"
        "    dy: jni::sys::jfloat,\n"
        ") {\n"
        "    sunrise_client::android::push_touch_look(dx, dy);\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_look, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeTouchLook inserted")

# Synthetic touch replay (method B v3): the ZL2 controls panel owns every
# touch, so unconsumed pointers are replayed through the engine's real
# WindowEvent::Touch entry from mobile_frame (identical menu/gameplay/hotbar
# routing). x/y are fractions of the drawable surface.
_android_text = _android_rs.read_text(encoding="utf-8")
if "TOUCH_INJECT" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _inject_fns = (
        "/// Zeryth integration: synthetic touches from the launcher panel\n"
        "/// (action 0=down, 1=move, 2=up; x/y fractions of the surface).\n"
        "pub static TOUCH_INJECT: std::sync::Mutex<Vec<(i32, i32, f32, f32)>> =\n"
        "    std::sync::Mutex::new(Vec::new());\n\n"
        "pub fn push_touch_event(action: i32, pointer: i32, x: f32, y: f32) {\n"
        "    if !(x.is_finite() && y.is_finite()) {\n"
        "        return;\n"
        "    }\n"
        "    if let Ok(mut queue) = TOUCH_INJECT.lock() {\n"
        "        if queue.len() < 128 {\n"
        "            queue.push((action, pointer, x, y));\n"
        "        }\n"
        "    }\n"
        "}\n\n"
        "pub fn take_touch_events() -> Vec<(i32, i32, f32, f32)> {\n"
        "    TOUCH_INJECT\n"
        "        .lock()\n"
        "        .map(|mut queue| std::mem::take(&mut *queue))\n"
        "        .unwrap_or_default()\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _inject_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: synthetic touch queue inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeTouchEvent" not in _android_lib_text:
    _anchor = (
        "    sunrise_client::android::push_touch_look(dx, dy);\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: touch event JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_event = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeTouchEvent(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    action: jni::sys::jint,\n"
        "    pointer: jni::sys::jint,\n"
        "    x: jni::sys::jfloat,\n"
        "    y: jni::sys::jfloat,\n"
        ") {\n"
        "    sunrise_client::android::push_touch_event(action, pointer, x, y);\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_event, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeTouchEvent inserted")

# FPS for the controls ball: the game loop timestamps frames and the Java
# overlay polls the count in the last second.
_android_text = _android_rs.read_text(encoding="utf-8")
if "FRAME_TIMES" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _anchor not in _android_text:
        raise SystemExit(f"patch: anchor not found in {_android_rs} (pin drift?)")
    _fps_fns = (
        "/// Zeryth integration: recent frame timestamps for the controls ball's FPS.\n"
        "pub static FRAME_TIMES: std::sync::Mutex<Vec<std::time::Instant>> =\n"
        "    std::sync::Mutex::new(Vec::new());\n\n"
        "pub fn push_frame_time() {\n"
        "    let now = std::time::Instant::now();\n"
        "    if let Ok(mut frames) = FRAME_TIMES.lock() {\n"
        "        frames.push(now);\n"
        "        frames.retain(|at| now.duration_since(*at).as_secs_f32() <= 2.0);\n"
        "    }\n"
        "}\n\n"
        "pub fn zeryth_fps() -> i32 {\n"
        "    let now = std::time::Instant::now();\n"
        "    FRAME_TIMES\n"
        "        .lock()\n"
        "        .map(|frames| {\n"
        "            frames\n"
        "                .iter()\n"
        "                .filter(|at| now.duration_since(**at).as_millis() < 1000)\n"
        "                .count() as i32\n"
        "        })\n"
        "        .unwrap_or(0)\n"
        "}\n\n"
    )
    _android_rs.write_text(_android_text.replace(_anchor, _fps_fns + _anchor, 1), encoding="utf-8")
    print(f"patch: {_android_rs.relative_to(ROOT)}: frame time queue inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeZerythFps" not in _android_lib_text:
    _anchor = (
        "    sunrise_client::android::push_touch_event(action, pointer, x, y);\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: FPS JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_fps = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeZerythFps(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        ") -> jni::sys::jint {\n"
        "    sunrise_client::android::zeryth_fps()\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_fps, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeZerythFps inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeZerythBallVisible" not in _android_lib_text:
    _anchor = (
        "    sunrise_client::android::zeryth_fps()\n"
        "}"
    )
    if _android_lib_text.count(_anchor) != 1:
        raise SystemExit(f"patch: ball JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _jni_ball = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeZerythBallVisible(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    visible: jni::sys::jboolean,\n"
        ") {\n"
        "    sunrise_client::android_controls::set_zeryth_ball(visible != 0);\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_anchor, _anchor + _jni_ball, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeZerythBallVisible inserted")

# A phone's settings that predate the tier defaults (or came from another
# launcher): fill in only the keys the settings files do not have, once per
# installation. Every fill is per-key: a key already in the file is the
# player's and is never overwritten. The marker lives in the app's private
# files, like resolution-scale-lifted above it in game.rs.
_game_rs = CRATES / "sunrise-client/src/cut_layout/game.rs"
_game_rs_text = _game_rs.read_text(encoding="utf-8")
if "zeryth-mobile-defaults" not in _game_rs_text:
    _defaults_anchor = (
        "            if let Err(e) = std::fs::write(&marker, b\"\") {\n"
        "                log::warn!(\"Sunrise: {}: {e}\", marker.display());\n"
        "            }\n"
        "        }\n"
        "    }\n"
    )
    if _game_rs_text.count(_defaults_anchor) != 1:
        raise SystemExit(f"patch: mobile defaults anchor not unique/found in {_game_rs} (pin drift?)")
    # options.txt keys -> Settings field (key names from Settings::from_file).
    _option_fills = [
        ("maxFps", "max_fps"),
        ("renderDistance", "render_distance"),
        ("simulationDistance", "simulation_distance"),
        ("renderClouds", "clouds"),
        ("particles", "particles"),
        ("entityShadows", "entity_shadows"),
        ("biomeBlendRadius", "biome_blend"),
        ("mipmapLevels", "mipmap_levels"),
        ("entityDistanceScaling", "entity_distance"),
        ("cutoutLeaves", "cutout_leaves"),
        ("weatherRadius", "weather_radius"),
        ("autoJump", "auto_jump"),
        ("graphicsPreset", "graphics_preset"),
    ]
    # sunrise-graphics.txt keys -> Graphics field (keys from Graphics::parse).
    _graphics_fills = [
        ("preset", "preset"),
        ("resolutionScale", "resolution_scale"),
        ("animatedTextures", "animated_textures"),
        ("farDetail", "far_detail"),
        ("leafCulling", "leaf_culling"),
    ]
    _cache_fills = [
        ("blockEntityCacheShulkerBoxes", "cache_shulker_boxes"),
        ("blockEntityCacheSigns", "cache_signs"),
        ("blockEntityCacheDecoratedPots", "cache_decorated_pots"),
        ("blockEntityCacheBells", "cache_bells"),
        ("blockEntityCacheChests", "cache_chests"),
        ("blockEntityCacheBanners", "cache_banners"),
        ("blockEntityCacheCopperGolemStatues", "cache_copper_golem_statues"),
    ]
    _fill_lines = ""
    for _key, _field in _option_fills:
        _fill_lines += (
            f'            if !has_option("{_key}") {{\n'
            f"                early_settings.{_field} = defaults.{_field};\n"
            "                filled = true;\n"
            "            }\n"
        )
    for _key, _field in _graphics_fills:
        _fill_lines += (
            f'            if !has_graphics("{_key}") {{\n'
            f"                early_settings.sunrise.{_field} = defaults.sunrise.{_field};\n"
            "                filled = true;\n"
            "            }\n"
        )
    # An older file's combined blockEntityCache key already covers every cache.
    _fill_lines += '            let legacy_cache = has_graphics("blockEntityCache");\n'
    for _key, _field in _cache_fills:
        _fill_lines += (
            f'            if !legacy_cache && !has_graphics("{_key}") {{\n'
            f"                early_settings.sunrise.{_field} = defaults.sunrise.{_field};\n"
            "                filled = true;\n"
            "            }\n"
        )
    _defaults_block = (
        "    // Zeryth: fill a phone's missing settings once: the tier defaults for keys\n"
        "    // neither options.txt nor sunrise-graphics.txt has, so a player's own picks\n"
        "    // survive. The marker is written only when the tier is known, so an\n"
        "    // unreadable device retries on the next start.\n"
        "    #[cfg(target_os = \"android\")]\n"
        "    if let Some(private) = std::env::var_os(\"SUNRISE_PRIVATE\") {\n"
        "        let marker = std::path::Path::new(&private).join(\"zeryth-mobile-defaults\");\n"
        "        if !marker.exists()\n"
        "            && let Some(tier) = sunrise_client_lib::system_stats::Tier::here()\n"
        "        {\n"
        "            let mut defaults = early_settings.clone();\n"
        "            sunrise_client_lib::graphics::apply_mobile_defaults(tier, &mut defaults);\n"
        "            // Seeded extras: the culling and block-entity caches a phone wants on\n"
        "            // (Graphics::parse gives the same values the settings file spells).\n"
        "            let seeds = sunrise_client_lib::graphics::Graphics::parse(\n"
        "                \"entityCulling:async\\nparticleCulling:async\\nblockEntityCache:true\\n\",\n"
        "            );\n"
        "            defaults.sunrise.entity_culling = seeds.entity_culling;\n"
        "            defaults.sunrise.particle_culling = seeds.particle_culling;\n"
        "            defaults.sunrise.cache_shulker_boxes = seeds.cache_shulker_boxes;\n"
        "            defaults.sunrise.cache_signs = seeds.cache_signs;\n"
        "            defaults.sunrise.cache_decorated_pots = seeds.cache_decorated_pots;\n"
        "            defaults.sunrise.cache_bells = seeds.cache_bells;\n"
        "            defaults.sunrise.cache_chests = seeds.cache_chests;\n"
        "            defaults.sunrise.cache_banners = seeds.cache_banners;\n"
        "            defaults.sunrise.cache_copper_golem_statues = seeds.cache_copper_golem_statues;\n"
        "            let options_text = std::fs::read_to_string(&options_txt).unwrap_or_default();\n"
        "            let has_option = |key: &str| {\n"
        "                options_text\n"
        "                    .lines()\n"
        "                    .any(|line| line.split_once(':').is_some_and(|(k, _)| k.trim() == key))\n"
        "            };\n"
        "            let graphics_path = options_txt.with_file_name(\"sunrise-graphics.txt\");\n"
        "            let graphics_text = std::fs::read_to_string(&graphics_path).unwrap_or_default();\n"
        "            let has_graphics = |key: &str| {\n"
        "                graphics_text\n"
        "                    .lines()\n"
        "                    .any(|line| line.split_once(':').is_some_and(|(k, _)| k.trim() == key))\n"
        "            };\n"
        "            let mut filled = false;\n"
        + _fill_lines
        + "            if filled {\n"
        "                early_settings.save(&options_txt);\n"
        "                log::info!(\n"
        "                    \"Sunrise: mobile defaults filled in for a {} tier device\",\n"
        "                    tier.name()\n"
        "                );\n"
        "            }\n"
        "            if let Err(e) = std::fs::write(&marker, b\"\") {\n"
        "                log::warn!(\"Sunrise: {}: {e}\", marker.display());\n"
        "            }\n"
        "        }\n"
        "    }\n"
    )
    _game_rs.write_text(
        _game_rs_text.replace(_defaults_anchor, _defaults_anchor + _defaults_block, 1),
        encoding="utf-8",
    )
    print(f"patch: {_game_rs.relative_to(ROOT)}: mobile defaults fill-missing inserted")

# ADPF: the hint session's target follows the panel's fastest refresh rate on
# an uncapped frame (the frame-rate vote already does), instead of assuming
# 120 Hz; 120 stays the fallback when the activity cannot say.
_android_text = _android_rs.read_text(encoding="utf-8")
if "an uncapped frame follows the panel" not in _android_text:
    _adpf_anchor = (
        "    let target_ns = match (cap, adpf_switch().1) {\n"
        "        (None, Some(us)) => us * 1000,\n"
        "        _ => 1_000_000_000 / i64::from(cap.unwrap_or(120)),\n"
        "    };\n"
    )
    if _android_text.count(_adpf_anchor) != 1:
        raise SystemExit(f"patch: ADPF target anchor not unique/found in {_android_rs} (pin drift?)")
    _android_rs.write_text(
        _android_text.replace(
            _adpf_anchor,
            "    let target_ns = match (cap, adpf_switch().1) {\n"
            "        (None, Some(us)) => us * 1000,\n"
            "        _ => {\n"
            "            // Zeryth: an uncapped frame follows the panel's fastest rate,\n"
            "            // as the frame-rate vote below does, not an assumed 120 Hz.\n"
            "            let hz = cap.unwrap_or_else(|| match max_refresh_rate().round() as i32 {\n"
            "                0 => 120,\n"
            "                hz => hz,\n"
            "            });\n"
            "            1_000_000_000 / i64::from(hz)\n"
            "        }\n"
            "    };\n",
            1,
        ),
        encoding="utf-8",
    )
    print(f"patch: {_android_rs.relative_to(ROOT)}: ADPF target follows the panel rate")

# Direct starts (`open_directly`) skip the engine launcher, whose Play applies
# the launcher's settings for the game's run before it restarts into the game:
# apply them in the game's own process too, at the start point both paths share
# (android.rs calls game_started for either), and make the launcher's Graphics
# choice apply the engine's preset table. Every write is absolute (or a min/max
# against the same config), so Play's earlier apply plus this one is the same
# as one. zeryth-launcher-settings
_mod_rs = CRATES / "sunrise-client/src/ha_launcher/mod.rs"
_mod_text = _mod_rs.read_text(encoding="utf-8")
if "zeryth-launcher-settings" not in _mod_text:
    _started_anchor = (
        "pub fn game_started(folder: &Path) {\n"
        "    let config = catalog::Config::load(folder);\n"
    )
    if _mod_text.count(_started_anchor) != 1:
        raise SystemExit(f"patch: game_started anchor not unique/found in {_mod_rs} (pin drift?)")
    _started_block = (
        "    // Zeryth: the launcher's settings for the game's run, applied in the\n"
        "    // game's own process: a direct start (`open_directly`) skips the engine\n"
        "    // launcher, whose Play applies them first. See zeryth-launcher-settings.\n"
        "    {\n"
        "        // Read before any Settings::load below: that load consumes the\n"
        "        // marker and recovers the graphics API itself (Graphics::load).\n"
        "        let renderer_marker = config\n"
        "            .game_home(folder)\n"
        "            .join(sunrise_client_render::graphics::RENDERER_MARKER);\n"
        "        let renderer_written =\n"
        "            std::fs::metadata(&renderer_marker).and_then(|m| m.modified()).ok();\n"
        "        let renderer_crashed = renderer_marker.exists()\n"
        "            && !sunrise_client_render::graphics::ended_without_crash(renderer_written);\n"
        "        let options_path = config.game_home(folder).join(\"options.txt\");\n"
        "        // A first start has no options.txt yet: apply nothing here so the\n"
        "        // engine's first-start tier defaults (and our fill-missing marker\n"
        "        // block, which runs later at game start) run unobstructed; launcher\n"
        "        // settings take effect from the second launch, when it exists.\n"
        "        // Settings::load only reads options.txt, it never creates it.\n"
        "        let options_existed = options_path.exists();\n"
        "        let mut settings =\n"
        "            crate::ha_launcher::client::settings::Settings::load(&options_path);\n"
        "        if options_existed {\n"
        "            // The launcher's Graphics dropdown writes only the vanilla label\n"
        "            // (options.txt `graphicsPreset`): apply the engine's preset table\n"
        "            // for it, as the engine's own preset control does. apply_preset\n"
        "            // marks the label custom, so a choice applies once and later\n"
        "            // engine-side preset edits stay. The labels are vanilla graphics\n"
        "            // modes, not distance tiers: fast is Performance, fancy is\n"
        "            // Balanced (about the mobile-high defaults), fabulous is Quality,\n"
        "            // the ceiling we hand out by default. Ultra (rd24/LOD128) stays\n"
        "            // the engine's own UI choice.\n"
        "            let preset = match settings.graphics_preset.as_str() {\n"
        "                \"fast\" => Some(sunrise_client_render::graphics::Preset::Performance),\n"
        "                \"fancy\" => Some(sunrise_client_render::graphics::Preset::Balanced),\n"
        "                \"fabulous\" => Some(sunrise_client_render::graphics::Preset::Quality),\n"
        "                _ => None,\n"
        "            };\n"
        "            if let Some(preset) = preset {\n"
        "                sunrise_client_render::graphics::apply_preset(preset, &mut settings);\n"
        "                settings.save(&options_path);\n"
        "            }\n"
        "            // After the preset: the performance modes override their own\n"
        "            // fields (distances, particles, upload budget), the launcher's order.\n"
        "            config.apply_experimental_to_game(folder);\n"
        "            // The renderer is applied on a direct start only: Play applies it\n"
        "            // when the player changes it, and re-applying at every Play would\n"
        "            // undo a graphics API changed in the game's Video Settings. It is\n"
        "            // applied once a choice exists (android-launcher.json has the\n"
        "            // renderer key) or the last start crashed: the launcher's choice is\n"
        "            // authoritative only once chosen, and an untouched dropdown must\n"
        "            // not clobber an in-game Video Settings change. A renderer marker\n"
        "            // from the last start means the driver died before its first frame;\n"
        "            // the launcher's graphics_startup::recover handles that for the\n"
        "            // launcher but never runs on a direct start, so mirror it here: the\n"
        "            // launcher's choice moves to OpenGL ES and is saved, or Vulkan is\n"
        "            // re-armed at every start.\n"
        "            if !sunrise_client::logging::private_home().join(PLAY).is_file() {\n"
        "                // Config::save writes android-launcher.json pretty-printed;\n"
        "                // the field is serde's `renderer` (no rename in catalog.rs),\n"
        "                // so the key form pins a chosen renderer, not a value that\n"
        "                // happens to spell it.\n"
        "                let renderer_chosen =\n"
        "                    std::fs::read_to_string(folder.join(\"android-launcher.json\"))\n"
        "                        .unwrap_or_default()\n"
        "                        .contains(\"\\\"renderer\\\":\");\n"
        "                if renderer_chosen || renderer_crashed {\n"
        "                    let mut renderer_config = config.clone();\n"
        "                    if renderer_crashed\n"
        "                        && renderer_config.renderer != catalog::RendererMode::OpenGl\n"
        "                    {\n"
        "                        renderer_config.renderer = catalog::RendererMode::OpenGl;\n"
        "                        if let Err(error) = renderer_config.save(folder) {\n"
        "                            log::warn!(\n"
        "                                \"Launcher: could not save graphics recovery choice: {error}\"\n"
        "                            );\n"
        "                        }\n"
        "                    }\n"
        "                    renderer_config.apply_renderer_to_game(folder);\n"
        "                }\n"
        "            }\n"
        "        }\n"
        "    }\n"
    )
    _mod_rs.write_text(
        _mod_text.replace(_started_anchor, _started_anchor + _started_block, 1),
        encoding="utf-8",
    )
    print(f"patch: {_mod_rs.relative_to(ROOT)}: launcher settings applied at game start")

# Compat (mod-builds 0001): pre-rename EntityRef velocity names for native mods
# written before the movement-writes change renamed them to delta_movement.
# Additive inherent delegators only. Mods compiled against the compat base
# (e.g. spelunkery, mythicupgrades) resolve these symbols in the shipped libs.
_move_write_rs = CRATES / "sunrise-mod-vocab/src/entity/move_write_error.rs"
_move_write_text = _move_write_rs.read_text(encoding="utf-8")
if "Compatibility names for native mods written before" not in _move_write_text:
    _velocity_anchor = (
        "    }\n"
        "}\n"
        "\n"
        "#[cfg(test)]\n"
        "#[test]\n"
        "fn movement_writes_dispatch_to_active_side_and_report_unavailable_without_backend() {\n"
    )
    if _move_write_text.count(_velocity_anchor) != 1:
        raise SystemExit(f"patch: EntityRef velocity compat anchor not unique/found in {_move_write_rs} (pin drift?)")
    _velocity_block = (
        "    }\n"
        "}\n"
        "\n"
        "/// Compatibility names for native mods written before the movement-writes change renamed\n"
        "/// `velocity` to `delta_movement` and `set_velocity` to `set_delta_movement`.\n"
        "impl EntityRef {\n"
        "    /// The entity's velocity in blocks a tick, as `EntityRef::delta_movement` reads it.\n"
        "    pub fn velocity(self, host: &dyn Host) -> Option<[f64; 3]> {\n"
        "        backend_of(host)?.entity_delta_movement(self)\n"
        "    }\n"
        "\n"
        "    /// Replaces the entity's velocity, as [`EntityRef::set_delta_movement`] writes it.\n"
        "    pub fn set_velocity(\n"
        "        self,\n"
        "        host: &mut (impl HostSideMut + ?Sized),\n"
        "        velocity: [f64; 3],\n"
        "    ) -> Result<(), MoveWriteError> {\n"
        "        self.set_delta_movement(host, velocity)\n"
        "    }\n"
        "}\n"
        "\n"
        "#[cfg(test)]\n"
        "#[test]\n"
        "fn movement_writes_dispatch_to_active_side_and_report_unavailable_without_backend() {\n"
    )
    _move_write_rs.write_text(
        _move_write_text.replace(_velocity_anchor, _velocity_block, 1),
        encoding="utf-8",
    )
    print(f"patch: {_move_write_rs.relative_to(ROOT)}: EntityRef velocity compat names inserted")

# Language files: values only, keys untouched, credits keep attribution.
lang_roots = [CRATES / "starling-platform/assets/lang"]
for base in lang_roots:
    if not base.is_dir():
        continue
    for path in sorted(base.glob("*.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            continue
        flag = {"changed": False}
        def walk(obj, key_hint=""):
            if isinstance(obj, dict):
                return {k: walk(v, k) for k, v in obj.items()}
            if isinstance(obj, list):
                return [walk(v, key_hint) for v in obj]
            if isinstance(obj, str) and "credits" not in key_hint:
                new = obj.replace("Starling", "Zeryth")
                if new != obj:
                    flag["changed"] = True
                return new
            return obj
        data = walk(data)
        if flag["changed"]:
            path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            print(f"patch: {path.relative_to(ROOT)}: lang values rebranded")


# Zeryth mouse/touchpad layer: forward the ZL2 panel's wheel deltas with both
# axes and the fractional amount (Java CallbackBridge.sendScroll(x, y)), like
# a desktop mouse's wheel instead of quantized up/down tokens.
_starling_mobile = CRATES / "sunrise-client-gameplay/src/game/starling/mobile_controls/mod.rs"
_starling_mobile_text = _starling_mobile.read_text(encoding="utf-8")
if '!token.starts_with("mouse.scroll.delta:")' not in _starling_mobile_text:
    _tap_old = (
        "    pub(super) fn android_custom_token_tap(&mut self, token: &str) {\n"
        "        self.android_custom_token_edge(token, true);\n"
        "        if token != \"mouse.virtual.toggle\"\n"
        "            && token != \"mouse.scroll.up\"\n"
        "            && token != \"mouse.scroll.down\"\n"
        "        {\n"
        "            self.android_custom_token_edge(token, false);\n"
        "        }\n"
        "    }\n"
    )
    _tap_new = (
        "    pub(super) fn android_custom_token_tap(&mut self, token: &str) {\n"
        "        self.android_custom_token_edge(token, true);\n"
        "        if token != \"mouse.virtual.toggle\"\n"
        "            && token != \"mouse.scroll.up\"\n"
        "            && token != \"mouse.scroll.down\"\n"
        "            && !token.starts_with(\"mouse.scroll.delta:\")\n"
        "        {\n"
        "            self.android_custom_token_edge(token, false);\n"
        "        }\n"
        "    }\n"
    )
    if _starling_mobile_text.count(_tap_old) != 1:
        raise SystemExit(f"patch: mouse delta tap anchor not unique/found in {_starling_mobile} (pin drift?)")
    _starling_mobile_text = _starling_mobile_text.replace(_tap_old, _tap_new, 1)
    _starling_mobile.write_text(_starling_mobile_text, encoding="utf-8")
    print(f"patch: {_starling_mobile.relative_to(ROOT)}: mouse delta scroll tap exclusion inserted")
if 'name.strip_prefix("mouse.scroll.delta:")' not in _starling_mobile_text:
    _wheel_anchor = (
        "        if name == \"mouse.scroll.up\" || name == \"mouse.scroll.down\" {\n"
    )
    if _starling_mobile_text.count(_wheel_anchor) != 1:
        raise SystemExit(f"patch: mouse delta wheel anchor not unique/found in {_starling_mobile} (pin drift?)")
    _wheel_block = (
        "        // Zeryth: a wheel delta from the ZL2 panel's mouse/touchpad layer.\n"
        "        // Both axes and the fractional amount ride one token (Java's\n"
        "        // CallbackBridge.sendScroll(x, y)), instead of quantized up/down taps.\n"
        "        if let Some(rest) = name.strip_prefix(\"mouse.scroll.delta:\") {\n"
        "            if down\n"
        "                && let Some((x, y)) = rest.split_once(':')\n"
        "                && let (Ok(x), Ok(y)) = (x.parse::<f32>(), y.parse::<f32>())\n"
        "                && x.is_finite()\n"
        "                && y.is_finite()\n"
        "            {\n"
        "                if self.pad_in_menu() && self.client.screen == Screen::Options {\n"
        "                    if let Some(b) = self.gui_batch() {\n"
        "                        self.client.chat_ui.options.finger_scroll_at(\n"
        "                            &self.client.settings,\n"
        "                            (b.width, b.height),\n"
        "                            self.client.cursor,\n"
        "                            y,\n"
        "                        );\n"
        "                    }\n"
        "                } else if let Some(id) = self.client.window.0.as_ref().map(|w| w.id()) {\n"
        "                    self.handle_window_event(\n"
        "                        &SyntheticLoop,\n"
        "                        id,\n"
        "                        WindowEvent::MouseWheel {\n"
        "                            device_id: DeviceId::dummy(),\n"
        "                            delta: MouseScrollDelta::LineDelta(x, y),\n"
        "                            phase: TouchPhase::Moved,\n"
        "                        },\n"
        "                        InputOrigin::User,\n"
        "                    );\n"
        "                }\n"
        "            }\n"
        "            return;\n"
        "        }\n"
    )
    _starling_mobile_text = _starling_mobile_text.replace(_wheel_anchor, _wheel_block + _wheel_anchor, 1)
    _starling_mobile.write_text(_starling_mobile_text, encoding="utf-8")
    print(f"patch: {_starling_mobile.relative_to(ROOT)}: mouse delta wheel handler inserted")


# Zeryth cursor-shape mirror: the engine's per-frame widget cursor request is
# published to the launcher overlay's virtual mouse (same shapes the Java
# instance maps from GLFW cursor callbacks).
_starling_android_rs = CRATES / "sunrise-client/src/android.rs"
_android_text = _starling_android_rs.read_text(encoding="utf-8")
if "ZERYTH_CURSOR_SHAPE" not in _android_text:
    _anchor = "pub fn finish_and_exit() -> ! {"
    if _android_text.count(_anchor) != 1:
        raise SystemExit(f"patch: cursor shape anchor not unique/found in {_starling_android_rs} (pin drift?)")
    _cursor_fns = (
        "/// Zeryth integration: cursor shape the engine's widgets request for\n"
        "/// the launcher's virtual mouse overlay. Ordinals mirror Kotlin's\n"
        "/// CursorShape: Arrow=0, IBeam=1, Hand=2, CrossHair=3, ResizeNS=4,\n"
        "/// ResizeEW=5, ResizeAll=6, NotAllowed=7.\n"
        "pub static ZERYTH_CURSOR_SHAPE: std::sync::atomic::AtomicI32 =\n"
        "    std::sync::atomic::AtomicI32::new(0);\n\n"
        "pub fn set_zeryth_cursor_shape(shape: i32) {\n"
        "    ZERYTH_CURSOR_SHAPE.store(shape.clamp(0, 7), std::sync::atomic::Ordering::Relaxed);\n"
        "}\n\n"
        "pub fn zeryth_cursor_shape() -> i32 {\n"
        "    ZERYTH_CURSOR_SHAPE.load(std::sync::atomic::Ordering::Relaxed)\n"
        "}\n\n"
    )
    _starling_android_rs.write_text(
        _android_text.replace(_anchor, _cursor_fns + _anchor, 1),
        encoding="utf-8",
    )
    print(f"patch: {_starling_android_rs.relative_to(ROOT)}: cursor shape state inserted")

_starling_pc_rs = CRATES / "sunrise-client-gameplay/src/game/interface/pointer_capture.rs"
_starling_pc_text = _starling_pc_rs.read_text(encoding="utf-8")
if "set_zeryth_cursor_shape(match effective" not in _starling_pc_text:
    _pc_old = (
        "        let effective = if self.client.settings.allow_cursor_changes && !self.key_focus_driving() {\n"
        "            wanted\n"
        "        } else {\n"
        "            Cursor::Arrow\n"
        "        };\n"
        "        if effective == self.client.cursor_icon {\n"
    )
    _pc_new = (
        "        let effective = if self.client.settings.allow_cursor_changes && !self.key_focus_driving() {\n"
        "            wanted\n"
        "        } else {\n"
        "            Cursor::Arrow\n"
        "        };\n"
        "        // Zeryth: mirror the cursor the frame's widgets requested to the\n"
        "        // launcher's virtual mouse overlay (same shapes the Java instance\n"
        "        // exposes through GLFW cursor callbacks).\n"
        "        sunrise_client::android::set_zeryth_cursor_shape(match effective {\n"
        "            Cursor::Arrow => 0,\n"
        "            Cursor::Ibeam => 1,\n"
        "            Cursor::PointingHand => 2,\n"
        "            Cursor::ResizeNs => 4,\n"
        "            Cursor::ResizeEw => 5,\n"
        "            Cursor::NotAllowed => 7,\n"
        "        });\n"
        "        if effective == self.client.cursor_icon {\n"
    )
    if _starling_pc_text.count(_pc_old) != 1:
        raise SystemExit(f"patch: cursor shape apply anchor not unique/found in {_starling_pc_rs} (pin drift?)")
    _starling_pc_rs.write_text(_starling_pc_text.replace(_pc_old, _pc_new, 1), encoding="utf-8")
    print(f"patch: {_starling_pc_rs.relative_to(ROOT)}: cursor shape mirror inserted")

_android_lib_text = _android_lib.read_text(encoding="utf-8")
if "nativeZerythCursorShape" not in _android_lib_text:
    _ball_anchor = (
        "#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeZerythBallVisible(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        "    visible: jni::sys::jboolean,\n"
        ") {\n"
        "    sunrise_client::android_controls::set_zeryth_ball(visible != 0);\n"
        "}"
    )
    if _android_lib_text.count(_ball_anchor) != 1:
        raise SystemExit(f"patch: cursor shape JNI anchor not unique/found in {_android_lib} (pin drift?)")
    _cursor_jni = (
        "\n\n#[unsafe(no_mangle)]\n"
        "extern \"system\" fn Java_io_github_juanluci_starling_StarlingActivity_nativeZerythCursorShape(\n"
        "    _env: jni::JNIEnv,\n"
        "    _class: jni::objects::JClass,\n"
        ") -> jni::sys::jint {\n"
        "    sunrise_client::android::zeryth_cursor_shape()\n"
        "}"
    )
    _android_lib.write_text(_android_lib_text.replace(_ball_anchor, _ball_anchor + _cursor_jni, 1), encoding="utf-8")
    print(f"patch: {_android_lib.relative_to(ROOT)}: nativeZerythCursorShape inserted")

print("patch: done")
