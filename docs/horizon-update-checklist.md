# Updating the pinned Horizon engine

How to move Zeryth's embedded Horizon engine to a new Horizon release without
breaking our Android patches, native-mod builds, Mod Lab integration, touch
controls, overlays, or the on-demand engine packs.

Current pin: **Horizon commit `766fbfb08e1ba9ccee5f9847661ff71e85dd708a`** (Jan 1),
release label **`0.2.179`**, Minecraft **26.4.1**, rustc **1.99.1**, NDK
**28.2.13676358**. The label must always match the release represented by the
pinned commit; do not list old versions in the download cards.

> **Horizon engine updates also require updating
> [`ZerythLauncher/mod-builds`](https://github.com/ZerythLauncher/mod-builds).**
> The app builds and downloads Horizon native mods for the exact engine commit
> (`horizon-mods-<build>` and the `/h2` worker). If `mod-builds` has no base and
> catalog index for the new commit, native mod requests fail and cards cannot
> show Ready status. See [Update mod-builds](#4-update-mod-builds-mandatory).

## What must keep working

These are the features the Horizon patches and launcher integration provide;
every pin bump must be checked against them.

| Area | What must keep working | Main code / patch anchors |
|---|---|---|
| NativeActivity entry | `libhorizon.so` loads as a NativeActivity, reads `horizon-args.txt`, launches with `--game-dir`, `--home`, `--resources`, session/name args | `.github/scripts/patch_horizon_android.py` (`android_main.rs`, `entry.rs`, event-loop sites), `HorizonEngineLauncher.kt`, `zeryth_bootstrap_horizon.c`, `HorizonActivity.kt` |
| Engine packs | On-demand pack contains `libhorizon.so`, `horizon-wasm-std.wasm`, full DT_NEEDED closure, load order and `$ORIGIN` RUNPATH; arm64-v8a only | `.github/workflows/build.yml` Horizon job, `.github/scripts/horizon_android_sdk.py`, `.github/scripts/engine_pack.py`, `EnginePacks.kt` |
| Resources/audio | Prepared 26.4.1 resources + `horizon-resources.json` + `asset-index.json`; mandatory sound/music downloaded and verified; touch texture overlay valid | `horizon-prepare` step, `.github/scripts/fetch_horizon_touch_textures.py`, `HorizonDownloads.kt` |
| MCPE touch controls | Horizon touch controls active in play, hotbar/buttons/tap-and-hold semantics, look sensitivity, `horizon-touch.json` save/load | Patch blocks C1, C2, H9; `HorizonActivity.kt` overlay/input bridges |
| Controls overlay / hub | Zeryth controls overlay suppresses the in-engine MCPE controls; bubble opens Zeryth hub via JNI; Hub Customize opens the Rust touch editor; no double controls/touches | Patch blocks C3, C4, C5, H9, H10, H12, H17; `HorizonActivity.kt`, `HorizonHubOverlayActivity.kt`, `RustHubOverlayActivity.kt`, `HorizonTextMirror.java` |
| JNI bridge | All `HorizonActivity` externals resolve: touch, look, custom input/state, playing, FPS, cursor shape, hub-open, ball-visible, touch reload, hub editor, touch settings, mirror edit/action/key, IME height; `jni register natives ok` in bootlog | Patch C3/H12 exported `Java_android_zeryth_launcher_engine_HorizonActivity_native*`; `HorizonActivity.kt` |
| IME | Hidden `EditText` mirror (port of Starling's `TextMirror`) mirrors the focused field and applies whole-text edits, with Starling's triggers (typing screens auto-open, tap-to-open/close, Back dismiss, keyboard-only overlay toggle, chat lift, action keys); unreadable fields keep incremental edits | Patch H17 / `game/interface/text_mirror.rs`, `nativeMirrorEdit/Action/Key`, `nativeImeHeight`; `HorizonTextMirror.java`, `HorizonActivity.kt` |
| Diagnostics | Boot milestones written to `horizon-boot.log` in external/internal/`--game-dir`; panic hook does not kill the process abruptly | Patch H2-diag, H4; `HorizonEngineLauncher.kt` |
| Download screens | Horizon target locked when opening Mod download from Horizon installed viewer; Shader/ResourcePack/Modpack tabs map to catalog `kind`; Horizon mod cards show wrench for unbuilt native mods, gray while building, and "May be incompatible" for mismatched game version; Java mod install disables Rust-engine cards | `RustContentStore.kt`, `HorizonInstaller.kt`, `HorizonModpack.kt`, `HorizonBuildAvailability.kt`, `_Download.Quick.kt`, `_Download.Single.kt`, `_Search.Result.kt` |
| Engine download cards | Two addon-style cards labelled **Horizon** and **Starling**, each with only its single current release and supplied icons; version names and preview icon update; engine choice remains mutually exclusive with Java loaders | `DownloadGameModLoaderLists.kt` (`HorizonList`, `StarlingList`), `RustEngineSupport.kt`, `img_loader_horizon.png`, `img_loader_starling.png` |
| Installed mods | Horizon sidebar has only **Mods** (installed viewer), with enable/disable, info, delete/delete-all, import, refresh, download navigation and Mod Lab progress/timer; imported `.hmod`s compile then install automatically; `horizon-mods.txt`, `native-mods.json` and metadata are cleaned on delete | `VersionSettingsScreen.kt`, `RustContentLibraryScreen.kt`, `RustContentStore.kt` |
| Mod Lab / native mods | Trust confirmation, build request/queue timer, Mod Lab index keyed by exact build commit, panel build/ready/broken states, auto-install on Ready, imported `.hmod` staging, mixin sets, native and content tags | `HorizonInstaller.kt`, `RustContentStore.kt`, `HorizonBuildAvailability.kt`, `MainScreen.kt` task menu |
| Horizon modpacks | `.hpack` only import; online `.hpack` install creates isolated Horizon instance; mods/overrides installed; `.hpack` trust prompt; verified SHA-256 catalog entries | `HorizonModpack.kt`, `HorizonPack.kt`, `ModPackInstaller.kt`, `ModpackImporter.kt`, `SearchModPackScreen.kt` |

## Where everything is pinned

| What | Where |
|---|---|
| Horizon source commit | `Checkout Horizon engine source` step in `.github/workflows/build.yml` (`ref: <40-char commit>`) |
| Engine build ID for stage/build/pack | `HORIZON_GAME_BUILD_ID` env in stage/build steps; `engine_pack.py pack` and `resources` `--build`/`--source-offer` arguments in `build.yml` |
| App Mod Lab / content build ID | `RustContentStore.HORIZON_ENGINE_BUILD_ID` |
| Download card release label | `RustEngineSupport.HORIZON_RELEASE_VERSION` (single value only) |
| Supported Minecraft version | `RustEngineSupport.versionsFor(RustEngineKind.HORIZON)` and `RustEngineSupport.supports(...)` |
| Rust toolchain | `Check Horizon toolchain pin` check (expects upstream `tools/ci/rust-version`), `Setup pinned Rust toolchain`, `RUSTUP_TOOLCHAIN` and `dtolnay/rust-toolchain` version (`1.99.1`) |
| Android NDK / SDK | `Install pinned Android NDK for Horizon` step and `NDK_PIN`/`MIN_SDK` in `.github/scripts/horizon_android_sdk.py` (`28.2.13676358`, API 26) |
| Engine Android patches | `.github/scripts/patch_horizon_android.py` (anchored, idempotent; fails loudly on pin drift) |
| Horizon SDK / native mod builder | `.github/scripts/horizon_android_sdk.py` (`stage`, `prepare`, `build`, `mods`) |
| Prepared resources | Horizon prepare steps in `build.yml`: Mojang version `26.4.1`, client/server SHA-1 pins, resource cache keys, `horizon-prepared/26.4.1` |
| Engine-libs / target caches | `horizon-engine-26.4.1-<hash>` and `horizon-766fbfb-arm64-<hash>` in `build.yml` (update short commit prefix on bump) |
| Mod-builds Horizon base | `ZerythLauncher/mod-builds` workflow `horizon-store-base.yml`, `scripts/horizon_store_base.sh` (copies our patch/SDK scripts from the launcher ref), cache `horizon-store9-<build>-arm64-v8a-fast`, `horizon-store/builds.json` |
| Mod-builds Horizon index | `horizon-mods-<build>/index.json` release produced by `horizon-store-base.yml`/`horizon-catalog.yml`/`horizon-mod.yml`; worker `/h2/...` uses the same `<build>` |

## Steps

### 1. Pick the release and verify the commit

- Identify the release tag/name and resolve its **full 40-character commit** in
  `horizon-rust/horizon` (usable by `actions/checkout` with `ref`). Horizon
  publishes frequently; use a stable release commit, not a moving `main`.
- Record the matching release version number (currently `launcher@0.2.179` ->
  `0.2.179`).
- Check the release notes for changes to Android support, GCC/NDK/Rust
  requirements, args, resource layout, mod API, or startup flow.

### 2. Validate upstream compatibility before touching the app

```sh
git clone --depth 1 https://github.com/horizon-rust/horizon /tmp/horizon-new
git -C /tmp/horizon-new fetch --depth 1 origin <full-commit>
git -C /tmp/horizon-new checkout FETCH_HEAD

# Apply our Android patch; it must succeed with no anchor drift.
python3 .github/scripts/patch_horizon_android.py /tmp/horizon-new
git -C /tmp/horizon-new diff --stat

# Idempotency: a second run must change nothing.
python3 .github/scripts/patch_horizon_android.py /tmp/horizon-new
git -C /tmp/horizon-new diff --stat
```

Review the patch result carefully:

- **Anchors**: the script deliberately fails with `pin drift?` when upstream
  text moves or duplicates. Fix patterns to the new upstream code; do not
  weaken or silence anchors. Re-check the main patch areas: `android_main.rs`,
  `entry.rs`/event-loop sites, `horizon-game` cdylib export, `game.rs` touch
  routing, `touch.rs` suppression, MCPE options/touch settings, touch editor,
  JNI bridge (`zeryth_*` queues), `options.rs`, and `native_mod_entry.rs`
  template/host registrations.
- **Toolchain**: read `tools/ci/rust-version` in the new checkout. If it is not
  `1.99.1`, update the workflow check, `dtolnay/rust-toolchain`, and every
  `RUSTUP_TOOLCHAIN`/build env pin together. Native-mod build identity includes
  the rustc release; mod-builds must build against the same toolchain.
- **NDK/SDK**: check upstream Android build files for a changed NDK, min SDK,
  page-size/TLS flags, or API closure. Mirror changes in
  `.github/scripts/horizon_android_sdk.py` and the workflow; keep
  `NDK_PIN` aligned.
- **Mod API**: confirm `API_ROOTS`, `DYLIB_EXTRAS`, `ENTRY`, `ANCHOR`,
  `native_mod_entry.rs.template` and mod crate layout still exist. Update
  `horizon_android_sdk.py` and the mod-builds base path if renamed.
- **Game version**: if Horizon moved to a different Minecraft version, update
  `RustEngineSupport.versionsFor(HORIZON)`, all Horizon prepare/resource
  version pins and cache keys, and verify vanilla layout/resource download.

### 3. Bump this repository's pins

Update every occurrence together:

- `.github/workflows/build.yml`:
  - `Checkout Horizon engine source` `ref` (full commit).
  - The step name/label that mentions the old short commit.
  - `HORIZON_GAME_BUILD_ID` in both stage and build steps.
  - `engine_pack.py pack` and `resources` `--build` and `--source-offer`.
  - `horizon-766fbfb-arm64-` target-cache key/restore prefix -> new short
    commit. (The engine-output cache key hashes the workflow and scripts, so it
    invalidates automatically when the workflow changes; bump the prefix too if
    the Minecraft version changes.)
  - If Minecraft version changes, update prepare-input cache key, resource
    version directories, `--version`, and Mojang pins.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/rustengine/RustContentStore.kt`:
  `HORIZON_ENGINE_BUILD_ID = "<full commit>"`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/rustengine/RustEngineSupport.kt`:
  `HORIZON_RELEASE_VERSION = "<release number>"` (replace the old value; never
  keep old entries in the card list).
- Update comments/docs that state the current Horizon pin.

### 4. Update mod-builds (mandatory)

The app requests native mod builds with `HORIZON_ENGINE_BUILD_ID` and reads
`horizon-mods-<build>/index.json`. The worker's `/h2` build only works when the
commit is registered in `mod-builds` (`horizon-store/builds.json`) and its base
cache exists. Without this step, native mod downloads/requests fail and search
cards show unbuilt/unknown.

Push the launcher changes first (mod-builds copies
`.github/scripts/patch_horizon_android.py` and `.github/scripts/horizon_android_sdk.py`
from the launcher branch, default `feat/horizon-engine-spike`; pass a different
`launcher` input if needed).

1. **Register the new build and build its base** in
   `ZerythLauncher/mod-builds`:
   ```sh
   gh workflow run horizon-store-base.yml --repo ZerythLauncher/mod-builds \
     -f build=<full-horizon-commit> \
     -f abi=arm64-v8a \
     -f profile=fast \
     -f game=26.4.1 \
     -f launcher=feat/horizon-engine-spike
   ```
   If a Nightly/APK for the build is available, pass `nightly`/`apk` so the
   base libraries are ABI-checked against the APK. Verify the run succeeds and
   the new commit appears in `horizon-store/builds.json`.

2. **Prebuild the native catalog for the new build**:
   ```sh
   gh workflow run horizon-catalog.yml --repo ZerythLauncher/mod-builds \
     -f build=<full-horizon-commit> \
     -f abi=arm64-v8a
   ```
   Wait for it to finish and verify `horizon-mods-<full-commit>/index.json`
   exists and lists the catalog native mods. Use `rebuild` if a specific mod
   needs recompilation.

3. **On-demand and imported builds** then go through `horizon-mod.yml` via the
   Compile service worker. Confirm a new `.hmod` request or an installed-viewer
   import reaches queued/building and then Ready, and that the task-menu timer
   and installed card state update.

4. Old `horizon-mods-<old commit>` releases remain immutable in mod-builds; the
   app only looks at the new build ID. Old entries can be cleaned up later if
   desired, but do not delete the old build while old app releases may still
   request it.

### 5. Build, publish and inspect artifacts

Push the bumped pins and watch the Build CI run:

- The Horizon job must pass `patch_horizon_android.py`, `horizon_android_sdk.py
  stage/prepare/build`, and produce `libhorizon.so`,
  `horizon-wasm-std.wasm`, and `libraries.txt` in the engine pack.
- Check `Verify Horizon engine libs` output:
  - `libhorizon.so` exports `android_main`, `JNI_OnLoad`, and all
    `Java_android_zeryth_launcher_engine_HorizonActivity_native*` symbols
    (touch, look, custom input/state, playing, FPS, cursor shape, hub open,
    ball visible, touch reload, hub editor, touch settings, mirror
    edit/action/key, IME height).
  - `horizon-wasm-std.wasm` is non-empty and present in the pack.
- Check the published `engine-packs-manifest` release:
  - `engines.horizon.build` equals the new commit; source/license/source-offer
    point to the new commit.
  - Horizon pack and `horizon-resources-26.4.1.zip` sidecars have valid
    SHA-256/size and load order includes the entry library.
  - Starling engine entry is still present and unchanged.
- Run the APK/Crash Doctor unit tests and keep the first full Horizon build
  log as the reference if diagnostics are needed.

### 6. Device acceptance checks

Test on an arm64-v8a device, preferably both fresh install and upgrade over a
previous build:

- **Launch/engine**: first launch downloads Horizon engine pack/resources/audio
  with progress; no black screen; `horizon-boot.log` shows startup milestones
  and `jni register natives ok`.
- **Touch/controls**: MCPE touch controls appear in play, look/hotbar/tap/
  hold/custom buttons work; Zeryth overlay marker suppresses in-engine controls
  correctly (no double controls); hub bubble opens Zeryth hub; Customize
  Controls opens the Rust editor immediately; editing/saving/presets/undo/redo
  and IME text entry work; closing hub does not trigger pause.
- **JNI/overlay**: custom input picker dispatches keys; touch reload reloads
  layout; FPS/cursor/play state/ball visibility update; touch settings page
  works.
- **Keyboard**: chat, sign, book and command block open the keyboard with the
  screen; other text fields open it on a tap on the field, a tap beside it or
  the system Back key hides it, and a tap on an unchanged field reopens it;
  action keys send/save/close as in Starling; the chat lifts above the
  keyboard; the controls overlay's IME button toggles a keyboard-only mirror
  whose edits never reach the engine; unreadable fields (options, world
  options, block editor, dialogs, layout editor, mod fields) still type and
  backspace.
- **Native and content mods**:
  - Content/wasm mod installs/enables and appears in installed viewer.
  - Native catalog mod card shows wrench when unbuilt; requesting build shows
    trust prompt (first time), task-menu timer/queue, card grays out while
    building, then becomes installable/Ready and installs/enables after build.
  - Imported `.hmod` from installed viewer enters staging, compiles via Mod
    Lab, installs and shows the installed notice; deleting it removes `.so`,
    native records, metadata and `horizon-mods.txt` entries.
  - Existing native mods compiled for the **old** build are tested on upgrade:
    if the engine rejects their old build identity, the user must be able to
    delete/reinstall or trigger a rebuild for the new build without a crash or
    black screen. Verify this flow before release.
  - Mixin/mod sets and `.hpack` modpack installs (online and imported `.hpack`)
    create an isolated Horizon instance and install registry mods/overrides.
- **Download screens**: Horizon-only platform lock from installed mods viewer;
  mod/shader/resourcepack/modpack catalog tabs load; compatibility warning for
  mismatched Horizon version; Rust cards disabled for Java mods; Horizon and
  Starling download cards list only their single current versions (`0.2.179`
  / `0.9.3`) with the supplied icons; choosing one clears Java loaders and
  disables them until cleared.
- **Diagnostics**: on any failure capture `horizon-boot.log`, `logcat`, and the
  engine pack manifest/build commit; check `horizon-boot.log` for missing args,
  resources, or JNI registration errors.

### 7. Rollback

- Revert the launcher pin commit (commit ref, build IDs, release label, cache
  prefixes) and push; CI republishes the engine pack/manifest from the old
  source. Do not hand-edit the manifest.
- Old Horizon engine pack releases remain published; the manifest points at the
  latest published pack, so a rollback requires the rebuild/revert so the
  manifest points back to the old pack.
- `mod-builds` keeps old `horizon-mods-<old build>` releases and
  `builds.json` entries, so the reverted app works with its original build ID.
  Keep the old build's base cache/index available until no released app uses it.

## Common failures and fixes

| Symptom | Cause / fix |
|---|---|
| Patch script exits `pin drift?` | Upstream code moved; re-anchor the specific `replace_once` block in `patch_horizon_android.py`, verify semantics, keep idempotent. |
| CI `Check Horizon toolchain pin` fails | New upstream `tools/ci/rust-version`; update workflow check, toolchain pin(s), and ensure mod-builds uses the same rustc. |
| Horizon engine build fails on a missing crate/template | Update `horizon_android_sdk.py` crate/API roots/dylib list or mod template to the new upstream layout. |
| Black screen after launch | Check `horizon-boot.log` milestones, args file (`horizon-args.txt`), engine pack `horizon-wasm-std.wasm`, resources dir and `libhorizon.so` pack load order/RUNPATH. |
| `UnsatisfiedLinkError` / missing JNI method | Check pack `load-order.txt`, `jni register natives ok` bootlog, and that the patch exported/registered all 15 `HorizonActivity` natives. |
| Touch controls missing or doubled | Check MCPE touch patch blocks (C1/C2/C4), `zeryth-controls.json` marker, overlay suppression transition logs, and `horizon-touch.json` save/load. |
| Hub/editor/IME not opening | Check JNI `openHubFromNative`, `nativeRequestHubEditor`, `nativeRequestTouchSettings`, IME hooks, and overlay activity host in manifest. |
| Native mod request fails immediately | `mod-builds` missing `builds.json` entry or base cache: run `horizon-store-base.yml` for the new commit before testing. |
| Native mod cards never ready / no index | Run `horizon-catalog.yml` (and store-base) for the new commit; verify `horizon-mods-<build>/index.json` exists. |
| Native mods rejected with build identity mismatch | Mod was built for an older engine commit/rustc; rebuild it for the new build (catalog workflow or on-demand) and verify upgrade handling. |
| Java/Rust engine cards or platform lock regress | Verify `RustEngineSupport.releaseVersion`, `RustEngineSupport.versionsFor`, `DownloadGameModLoaderLists` card wiring and `isVersionSelectableForPlatform`. |
