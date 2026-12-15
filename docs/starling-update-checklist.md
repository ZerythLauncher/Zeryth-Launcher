# Updating the pinned Starling/Sunrise engine

How to move Zeryth's embedded Rust engine to a new Starling release without
breaking the display-name patch, the native-mod build identity, or the
jniLibs cache. Current pin: **Starling v0.9.2**, rustc **1.99.1**,
patched display name “Starling” → “Zeryth” (texts only).

## Where everything is pinned

| What | Where |
|---|---|
| Engine source ref | `Checkout Starling engine source` step (`ref: v0.9.2`) in `.github/workflows/build.yml` |
| Official APK URL + SHA-256 (data assets + fallback libs) | `Download pinned official Starling APK` step in `build.yml` |
| Rust toolchain for the engine build | `Setup pinned Rust toolchain for Starling engine` step + `RUSTUP_TOOLCHAIN` env on the build step (`1.99.1`) |
| Android NDK for Starling | `Install pinned Android NDK for Starling` step |
| Display-name patch | `.github/scripts/patch_starling_display_name.py` |
| Engine-libs cache key prefix | `engine-libs-starling-v0.9.2-…` in `Cache patched Sunrise engine libs` (also hashes `build.yml`, the patch script, and `collect_engine_dylibs.py`) |
| Starling target-dir cache key | `starling-v0.9.2-…-v3` in `Cache Starling Rust target` |

## Steps

1. **Get the new release APK and its SHA-256.**
   Download `starling-<ver>-arm64-v8a.apk` from the new GitHub release and
   record `sha256sum`. Update the URL and hash in `build.yml` together.

2. **Find which rustc upstream used for this release.**
   ```sh
   unzip -p starling-<ver>-arm64-v8a.apk 'lib/arm64-v8a/*.so' >/dev/null # care: -l lists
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

4. **Re-validate the display-name patch against the new source.**
   ```sh
   git clone --depth 1 --branch vX.Y.Z https://github.com/starling-client/starling /tmp/starling-new
   python3 .github/scripts/patch_starling_display_name.py /tmp/starling-new
   git -C /tmp/starling-new diff
   ```
   Check the diff by eye:
   - It must fail loudly (non-zero) if a required literal moved/vanished —
     fix the script’s patterns, don’t silence it.
   - No filename, folder, JNI symbol, URL, user-agent, or log-prefix
     changes (`StarlingVisuals.zip`, `/storage/...Starling`, `Java_...StarlingActivity_...`,
     `starling-compile...workers.dev` must be untouched).
   - New “Starling” display strings? `grep -rn --include="*.rs" '"[^"]*Starling' crates/`
     and add exact-literal replacements for user-visible ones only.
   - Run the script a second time: it must be idempotent.
   - Lang files: values rebranded, keys (`starling.*`) and credits lines
     unchanged.

5. **Build via CI and watch the first (full) run.** It takes ~30 min (no
   cache hit for the new key), then saves the patched libs to the cache;
   later runs should be ~8 min with `Cache patched Sunrise engine libs`
   reporting a hit and the source steps skipped.

6. **Verify the artifact.**
   - APK contains `lib/arm64-v8a/libsunrise_android.so` (+ `libemutls.so`,
     java loaders, hooks) — sizes at least sane vs. the official APK.
   - DEX strings still contain `sunrise-mods.txt`, `android-launcher.json`.

7. **Device checks.**
   - Loading splash wordmark no longer says “Starling”.
   - In-game Control Hub title no longer says “Starling”.
   - A store native mod still loads (logcat/mod list shows it active, no
     “incompatible build identity” refusal) — this validates the rustc pin.
   - A content mod installs/enables from the store tab; game launches
     straight in (no launcher screen) with a Microsoft/Ely account.

## Rollback

Set `build_engine_source: false` when dispatching (or revert the pin
commits): CI then extracts the SHA-256-verified official libs + data
assets from the pinned release APK, exactly as before the rebrand. The
patched-libs cache is simply not read in that mode.

## Notes / known limits

- The patch renames *display texts only*. Lang keys (`starling.*`),
  file names (`sunrise-args.txt`, `StarlingVisuals.zip`), package/JNI
  names, and log prefixes (`Starling: …`) intentionally stay — changing
  any of those would break formats or the mod-host identity.
- Credits lines in lang files keep their original attribution.
- If a future upstream release changes its rustc, step 2 must be redone
  before enabling the source build, or store native-mod libraries will
  be refused on identity mismatch (content mods are unaffected).
