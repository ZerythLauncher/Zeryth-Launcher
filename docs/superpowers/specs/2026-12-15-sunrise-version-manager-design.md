# Sunrise/Starling launcher tabs in the Rust-instance version manager

## Intent
The standalone Starling launcher (sidebar: Play, Mods, Resource Pack, Shaders,
Installed, Settings, Skins) is stripped in Zeryth; its areas must live in the
Rust Engine instance's version manager, styled with ZL2 components, fully
functional against the engine's own files.

## Approach
- Reuse ZL2 Java screens where folders/formats are already shared with the
  engine: Resource Packs (`resourcepacks/`) and Shaders (`shaderpacks/`, extend
  listing to `.sshader`) — un-hide for Rust instances in `VersionSettingsScreen`.
- New ZL2-style screens where Sunrise differs:
  - **Mods** (`SunriseModsScreen`): installed `.smod`/`.hmod` in
    `sunrise-mods/` + `sunrise-native-mods/`; enable state in `sunrise-mods.txt`
    (content mods off until `mod.<id>:true`; native mods on unless
    `mod.<id>:false`); import by file or HTTPS link; registry browse from the
    Sunrise v2 index `https://sunrise-org.github.io/sunrise-mods/v2/index.json`
    (size/SHA-256/revocation verified per file — minisign verification of the
    signed index deferred, as before) installing by kind.
  - **Installed / Content Library** (`RustContentLibraryScreen`): unified
    search + All/Mods/Packs/Shaders filters + counts + sort over mods, packs
    and shaders; import routing by extension; enable toggles and delete;
    File Manager button via the existing `OpenFileManager` event.
  - **Settings** (`RustSettingsScreen`): overview cards mirroring the engine
    (Video, Launcher, Controls, Experimental, Diagnostics, Account) with
    pages editing `options.txt` (video/controls keys, other lines preserved)
    and `android-launcher.json` (renderer kebab-case, orientation,
    theme preset/appearance, ui scale, perf/experimental toggles — unknown
    keys preserved). Diagnostics shows device/Vulkan info and game-dir file
    sizes with File Manager links. Account shows the federated engine profile
    status.
  - **Skins & Capes** (`RustSkinsScreen`): game-home `wardrobe/wardrobe.json`
    (schema 1) + `images/<sha256>.png`; import skin/cape PNG, select, arm
    model (classic/slim), hide-cape, clear-to-cloud; selection key = engine
    account key (microsoft uuid / `ely<uuid>` / `offline:<name>`).
    `RustEngineLauncher` stages `sunrise-appearance.json` at launch from the
    selection (mirrors the engine's `prepare_game`), since Zeryth launches
    straight into the game.

## Non-goals
- 3D skin preview / HUD touch-layout editor (in-game surfaces; settings page
  exposes the underlying files/toggles instead).
- Minisign verification of the registry index (per-file checks only).
- Modrinth/CurseForge mod browsing for `.smod` (registry is the source).

## Wiring
New nav keys `ContentLibrary`, `RustSettings`, `RustSkins` under
`NormalNavKey.Versions`; Java instances hide them plus `NativeModsManager`;
Rust instances hide only Java-only `Config`/`ModifyVersion` and route
`ModsManager` to `SunriseModsScreen`.
