# Design: account federation + native mod management for Rust Engine instances

Date: 2026-12-14 · Branch: `feat/rust-engine-ui` · Status: approved direction ("integrate 2 and 6")

## Intent

Two integrations between Zeryth Launcher and the embedded Starling/Sunrise engine:

1. **Account federation (#6)** — engine-side sign-ins (Microsoft / Ely.by done inside the
   engine's Accounts screen) become visible in Zeryth's account manager, with token
   rotation reconciliation, instead of staying stranded in the engine's sealed store.
2. **Native mod management (#2)** — launcher-side visibility and per-instance activation
   of compiled native mod builds (`.smod` libraries the engine downloads/compiles),
   instead of builds being opaque files the launcher cannot show or select per instance.

## Current state (verified against Starling v0.9.2 source and Zeryth HEAD)

- Accounts flow one way today: both Rust launch paths refresh in Zeryth, then
  `RustEngineLauncher.writeSessionFile` hands the engine a fresh access-token session
  (MS/Ely only; engine refuses files >120 s old and deletes after read).
- Engine profiles: `filesDir/accounts/accounts.json`
  (`{accounts:[{provider,uuid,name,skin,cape}], selected, offline, offline_selected}`)
  plus `filesDir/accounts/<key>.sealed` where key = uuid (MS) or `ely<uuid>` (Ely).
  Sealed content is JSON `Secrets{provider, refresh_token, minecraft_token,
  minecraft_expires_at (epoch s), xuid?}` encrypted AES-256-GCM, Android Keystore alias
  `starling-account`, format `[ivLen:1][iv][ct+tag]` (shell `sealSecret`/`openSecret`).
  For Ely, `refresh_token` holds the authlib **client token**; renewal is
  `POST {base}/auth/refresh {accessToken, clientToken, selectedProfile}` — no password.
- Local accounts need nothing: both engines derive the vanilla offline UUID from the
  name (`MD5 "OfflinePlayer:<name>"` v3), so `--name` already syncs identity.
- Native builds: `filesDir/native/<key>/` contains `libsunrise_android.so`, `build.json`
  (`mods:[{id, permissions[]…}]`), `for` (app versionName), `apk` (install stamp =
  `lastUpdateTime`), `sent.sha256`, optional `server`. Pointer files:
  `native/current` (chosen key), `native/starts` (pre-first-frame failure counter;
  ≥2 ⇒ set aside with `native/notice`), `native/build-server`. The engine's own Mods
  page compiles/downloads builds via the build service; `.smod` files arrive through
  the import inbox (`filesDir/import-inbox/`, `.part` → rename). Shell `NativeMods.chosen`
  remains the loading authority (lib exists + `for` matches + stamp matches + count < 2).

## Approach

### #6 Account federation (phase 1+2 of the clarified plan)

- New `AccountFederation` (parse + decrypt engine accounts; pure, no DB access).
- `AccountsManager` imports once per process at the end of `suspendReloadAccounts()`:
  - MS profile → Zeryth Microsoft account (`refreshToken`, `accessToken`,
    `expiresAt = minecraft_expires_at*1000`, `xUid`, dashed `profileId`).
  - Ely profile → Zeryth auth-server account (`otherBaseUrl=https://authserver.ely.by`,
    `accessToken=minecraft_token`, `clientToken=refresh_token`).
  - Merge policy: unknown (type, profileId) → insert. Known → update tokens only when the
    engine copy is at least as fresh (`expiresAt` >= existing); never touch the current
    selection; never delete Zeryth accounts. All failures logged and swallowed
    (degrade to today's one-way seeding).
- Phase 3 (write-through into engine profiles) explicitly out of scope for now.

### #2 Native mod management (phases 1–2: visibility + per-instance activation)

- `VersionConfig.nativeModBuild: String?` (per-instance selected build key; null = leave
  the engine's global `current` untouched).
- `RustEngineLauncher.prepareAndLaunch` stages activation: when set, write
  `filesDir/native/current` = key and clear `starts`/`notice` (explicit user selection
  resets the crash counter). The shell's own `chosen()` validation still gates loading.
- New "Native Mods" sidebar entry (Rust instances only) + `NativeModsManagerScreen`:
  list builds with mods/permissions/compatibility (`for` + stamp vs current install),
  active/instance-selected markers, set/clear per-instance selection, reset crash
  counter, delete build, import `.smod` via SAF into the engine import inbox.
- Catalog browsing/compiling stays in the engine's own Mods page (phase 3, deferred).

## Constraints / risks

- Engine storage formats are version-locked: any schema change must degrade gracefully
  (try/catch everywhere; federation is additive only).
- Secrets handling: never log token material; decryption in-process only.
- Sunrise license: engine-derived code/data stays under its terms; no engine
  sign-in/update/telemetry services are used by the new launcher-side code.
- No local compile available (Termux/proot has no JDK): CI (`Build CI`, arm64) is the
  compile check; monitor to completion per standing instruction.

## Verification

- CI green for both commits; downloaded artifact inspected (DEX strings for new
  screens, engine libs unchanged).
- On-device (user): sign in inside the engine → reopen Zeryth accounts (imported);
  Rust instance Native Mods screen lists builds, selection persists per instance and
  survives restart set-aside handling.
