# Updating the pinned Starling/Sunrise engine

How to move Zeryth's embedded Rust engine to a new Starling release without
breaking our patches, the native-mod build identity, or the jniLibs cache.
Current pin: **Starling v0.9.3**, rustc **1.99.1**.

The engine is **not forked**: CI checks out pristine upstream
(`starling-client/starling` @ pinned tag) and applies
`.github/scripts/patch_starling_display_name.py` at build time. Launcher-side
Java/Kotlin (shell activity, overlays, hub/catalog screens, content store)
lives in this repo and is unaffected by engine updates except where it calls
the patched JNI surface below.

## Our changes on top of upstream (all in the patch script)

| Area | What | Anchors it depends on |
|---|---|---|
| Display rebrand | “Starling” → “Zeryth” in display literals + lang values only | exact literals; fails loudly if one vanishes |
| Routed storage | `onStorage` JNI also calls `backend::initialize(routed folder)` (theme/config root-cause fix) | `android_lib.rs` onStorage body |
| Catalog hand-off | `open_zeryth_catalog()` → Java `openZerythCatalog()`; sets hub-open flag | `android.rs` `finish_and_exit` anchor; `mod_catalog.rs` `open_catalog_on` signature |
| Hub hand-off | `open_zeryth_hub()` → Java `openZerythHub()`; hub button redirected in `android_control_ui.rs`; sets hub-open flag | `android.rs` anchor; hub toggle snippet |
| Hub state flags (android.rs) | `TOUCH_RELOAD_REQUESTED`, `EDITOR_REQUESTED`, `HUB_OPEN`, custom-input queue + accessors | same `finish_and_exit` anchor |
| JNI (android_lib.rs) | `nativeReloadTouch`, `nativeOpenHubEditor`, `nativeSetZerythHubOpen`, `nativeSendCustomInput` | onStorage anchor chain |
| Request consumption | touch reload (+ graphics reload), editor open, custom-input dispatch — at the touch-event site **and** per-frame at `mobile_frame` start | `mobile_controls/mod.rs` `hub_before` line; `mobile_frame` signature + `mobile_init()` call |
| First-run card | Choice card (Launcher/Game) removed; pending onboarding completed with open_directly=true | `onboarding.rs` `Self { onboarding: pending.then_some(...)` construction |
| No-pause while hub open | `pause_if_inactive` gains `&& !zeryth_hub_open()`; flag cleared in the `Focused(true)` handler (atomic with `focus_lost=None`) | `pointer_capture.rs` `pauseOnLostFocus` line; `game_client.rs` `focus_lost` assignment |

Launcher-side counterparts (in this repo, review on update):
`StarlingActivity.java` (`openZerythHub`/`openZerythCatalog`,
`setZerythHubOpen`, reload/editor/custom-input statics), `GameActivity.java`,
`RustHubOverlayActivity.kt` (clears nothing — engine clears on focus regain),
`RustCatalogOverlayActivity.kt`, `RustHubContent.kt`, `RustModStoreContent.kt`,
`RustContentStore.kt`.

## Where everything is pinned

| What | Where |
|---|---|
| Engine source ref | `Checkout Starling engine source` step (`ref: v0.9.3`) in `.github/workflows/build.yml` |
| Official APK URL + SHA-256 (data assets + fallback libs) | `Download pinned official Starling APK` step in `build.yml` |
| Rust toolchain for the engine build | `Setup pinned Rust toolchain for Starling engine` step + `RUSTUP_TOOLCHAIN` env on the build step (`1.99.1`) |
| Android NDK for Starling | `Install pinned Android NDK for Starling` step |
| Engine patches | `.github/scripts/patch_starling_display_name.py` (presence-guarded; see table above) |
| Engine-libs cache key prefix | `engine-libs-starling-v0.9.3-…` in `Cache patched Sunrise engine libs` (also hashes `build.yml`, the patch script, and `collect_engine_dylibs.py`) |
| Starling target-dir cache key | `starling-v0.9.3-…-v4` in `Cache Starling Rust target` |

## Steps

1. **Get the new release APK and its SHA-256.**
   Download `starling-<ver>-arm64-v8a.apk` from the new GitHub release and
   record `sha256sum`. Update the URL and hash in `build.yml` together.

2. **Find which rustc upstream used for this release.**
   ```sh
   unzip -l starling-<ver>-arm64-v8a.apk | grep '\.so$'
   # extract one lib and look for embedded toolchain paths:
   strings libsunrise_android.so | grep -m1 toolchains/
   ```
   The path embeds e.g. `toolchains/1.99.1-x86_64-unknown-linux-gnu`.
   Pin that exact version in the `Setup pinned Rust toolchain` step and
   `RUSTUP_TOOLCHAIN`. This is what keeps the native-mod identity
   (commit + rustc release, checked by `sunrise-mod-host`) matching the
   store’s prebuilt native libraries.

3. **Bump the engine refs.**
   - `ref: vX.Y.Z` in the Starling checkout step.
   - Cache key prefixes: `engine-libs-starling-vX.Y.Z-…` and
     `starling-vX.Y.Z-<arch>-v<N>` (bump `<N>`). The `hashFiles(...)` part
     already invalidates on patch/workflow changes; the prefix bump is
     belt-and-braces so an old pin’s libs can never be restored by mistake.
   - Check upstream’s `android.yml` / `rust-toolchain.toml` for changed
     NDK versions or profile flags and mirror them in the pinned-NDK and
     build steps.

4. **Re-validate every patch against the new source.**
   ```sh
   git clone --depth 1 --branch vX.Y.Z https://github.com/starling-client/starling /tmp/starling-new
   python3 .github/scripts/patch_starling_display_name.py /tmp/starling-new
   git -C /tmp/starling-new diff
   ```
   Check the diff by eye:
   - The script must fail loudly (non-zero) if any anchor moved/vanished —
     fix the script’s patterns to the new upstream code, don’t silence it.
     Anchors to re-check first if it fails: `finish_and_exit` (android.rs),
     onStorage chain (android_lib.rs), hub toggle snippet
     (android_control_ui.rs), `open_catalog_on` signature (mod_catalog.rs),
     `hub_before` (mobile_controls/mod.rs), `mobile_frame` signature,
     `pauseOnLostFocus` line (pointer_capture.rs), `focus_lost` assignment
     (game_client.rs).
   - No filename, folder, JNI symbol, URL, user-agent, or log-prefix
     changes from the rebrand (`StarlingVisuals.zip`,
     `/storage/...Starling`, `Java_...StarlingActivity_...`,
     `starling-compile...workers.dev` must be untouched).
   - New “Starling” display strings? `grep -rn --include="*.rs" '"[^"]*Starling' crates/`
     and add exact-literal replacements for user-visible ones only.
   - Internal APIs our hand-offs call still exist with the same semantics:
     `controls.open_editor()`, `Settings::load_from(...)`,
     `Graphics::load(...)`, `android_custom_token_tap`, `hub_state()`.
   - Run the script a second time: it must be idempotent (each new block
     appears exactly once).
   - Lang files: values rebranded, keys (`starling.*`) and credits lines
     unchanged.

5. **Build via CI and watch the first (full) run.** It takes ~30 min (no
   cache hit for the new key), then saves the patched libs to the cache;
   later runs should be ~8 min with `Cache patched Sunrise engine libs`
   reporting a hit and the source steps skipped.

6. **Verify the artifact.**
   - APK contains `lib/arm64-v8a/libsunrise_android.so` (+ `libemutls.so`,
     java loaders, hooks) — sizes at least sane vs. the official APK.
   - `libsunrise_android.so` exports our JNI: `nativeSetZerythHubOpen`,
     `nativeSendCustomInput` (+ reload/editor).
   - DEX strings still contain `sunrise-mods.txt`, `android-launcher.json`,
     `RustHubOverlayActivity`, `openZerythHub`.

7. **Device checks.**
   - Loading splash wordmark no longer says “Starling”.
   - In-game Control Hub title no longer says “Starling”.
   - Hub opens from the bubble, edits a touch setting, and closing applies
     it live **without** landing on the Pause menu.
   - “Customize Controls” in the hub opens the Rust layout editor
     immediately (no extra tap needed).
   - Send Custom Input picker dispatches the chosen key.
   - In-game Catalog opens over the game.
   - A store native mod still loads (logcat/mod list shows it active, no
     “incompatible build identity” refusal) — this validates the rustc pin.
   - A content mod installs/enables from the store tab; game launches
     straight in (no launcher screen) with a Microsoft/Ely account.

## New upstream content/settings in surfaces we replaced

Our Compose hub/catalog/settings mirror upstream UI by hand, so new
upstream content ports in three different ways:

- **Automatic (data-driven, no port needed):** Sunrise mod-store registry
  entries and Modrinth packs/shaders are fetched at runtime — new drops
  appear on their own. Engine data assets (default touch layouts/presets,
  themes) come with the pinned release APK. The Rust layout editor is still
  engine code (“Customize Controls” delegates to it), so editor features
  arrive with the engine pin bump.
- **Preserved but not exposed (safe, no data loss):** `options.txt` /
  `sunrise-graphics.txt` round-trip as whole key maps, and
  `sunrise-touch.json` / `android-launcher.json` round-trip as whole
  JSON (clone-on-write), so new upstream keys survive our screens untouched.
  Preset apply is whole-file JSON with a small preserved-keys list, so new
  fields inside preset files also survive.
- **Manual port (new UI surface):** a new hub tab/option, touch-settings
  field, options/graphics key, or catalog shelf in upstream does **not**
  appear in our Compose screens until ported. On each pin bump, diff the
  surface-defining files between tags:
  - `crates/sunrise-client/src/android_control_ui.rs` +
    `android_control_theme.rs` (hub tabs/actions),
  - `crates/sunrise-client-render/src/android_controls*` (touch-settings
    schema for `sunrise-touch.json`),
  - `crates/sunrise-level/src/options_file.rs` (options defaults) and the
    `sunrise-graphics.txt` defaults,
  - `crates/sunrise-client-gameplay/src/game/starling/mod_catalog.rs`
    (catalog shelves/kinds — consumed via `open_catalog_on`).
  For each new field: add the accessor in `RustContentStore.kt` (same file,
  same key/format), add the Compose card in `RustHubContent.kt` /
  `RustSettingsScreen.kt` in the existing card pattern, and add strings.
  If upstream renamed/retyped an existing key, migrate in the store layer
  (old → new) in the same commit as the anchor fixes from step 4.

## When upstream changes conflict with our fixes

Every fix is a presence-guarded patch block, so conflicts fail loudly
(`SystemExit: … (pin drift?)`, red CI) instead of silently mis-patching.
Three cases, decided per fix:

- **Anchor drift (code moved/renamed):** the script stops at the exact
  file+anchor. Re-read the new upstream code, re-anchor, and confirm the
  surrounding semantics are unchanged (not just that the text matches
  somewhere). Anchors: display literals, `finish_and_exit`, onStorage
  chain, hub toggle snippet, `open_catalog_on` signature, `hub_before`,
  `mobile_frame`, `pauseOnLostFocus` line, `focus_lost` assignment.
- **Upstream fixed the same bug:** drop that patch block instead of
  keeping a redundant one (double `backend::initialize`, double
  consumption, etc. are worse than useless). Candidates: routed-folder
  theme init, focus/pause handling. Verify with the matching device
  check from step 7 that the stock behavior is now correct.
- **Upstream changed semantics/APIs our fix relies on:** rework the
  patch to the new API. Watch: hub internals (`hub_state`, hub toggle,
  `open_editor`), catalog `Shelf`/`open_catalog_on`, touch-settings
  load path (`Settings::load_from`, `Graphics::load`), focus events.
  Each fix has a dedicated device check in step 7 (theme stays default,
  hub close doesn't land on Pause, editor opens immediately, custom
  input dispatches, catalog opens) — all must pass after rework.

## Rollback

Set `build_engine_source: false` when dispatching (or revert the pin
commits): CI then extracts the SHA-256-verified official libs + data
assets from the pinned release APK. Note the fallback path has **no** hub/
catalog hand-off, rebrand, or no-pause patch — it is a degraded engine,
only for emergencies. The patched-libs cache is not read in that mode.

## Notes / known limits

- The rebrand renames *display texts only*. Lang keys (`starling.*`),
  file names (`sunrise-args.txt`, `StarlingVisuals.zip`), package/JNI
  names, and log prefixes (`Starling: …`) intentionally stay — changing
  any of those would break formats or the mod-host identity.
- Credits lines in lang files keep their original attribution.
- If a future upstream release changes its rustc, step 2 must be redone
  before enabling the source build, or store native-mod libraries will
  be refused on identity mismatch (content mods are unaffected).
- Our patches depend on upstream-internal anchors/APIs listed in the
  table above. A refactor there is the main update risk; the script is
  designed to fail loudly (not silently mis-patch) so CI catches it
  before anything ships.
- Staging widens `pub(super)` → `pub` in `mod_catalog.rs` and restores
  pristine files between patch passes; keep the presence/signature-guard
  pattern for any new patch.
