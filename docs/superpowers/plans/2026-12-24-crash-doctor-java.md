# Java Crash Doctor Implementation Plan
> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an engine-neutral Java Crash Doctor that diagnoses a crashed JVM launch from a tail-bounded game log plus the installed-mod inventory, surfaces one-tap snapshotted repairs (disable a mod, launch anyway, share logs), and can run both from the crash screen's own route and as a launch pre-flight check.
**Architecture:** A new pure-Kotlin `game/crashdoctor` package (plain `CrashFinding`/`ModSummary` model, pure `JavaLogAnalyser` rules, tail-bounded `LogTailReader`) holds all logic and is shared by a standalone `CrashDoctorActivity` + `CrashDoctorScreen` (Approach B route) and by a pre-flight hook threaded through `GameLaunchFlow.launch` → `LaunchGameViewModel` continuation → a `LaunchGameOperation` dialog branch. Existing `ErrorActivity`/`ErrorScreen` only gain one additive Diagnose entry (in the existing `body` slot) and additive `version` forwarding; `LocalMod` is touched only via a thin mapper/disable adapter.
**Tech Stack:** Kotlin, Jetpack Compose (existing), JUnit4 unit tests, existing activities (no NavHost)
**Spec:** User-approved Approach B decision 2026-12-24 (no separate spec file exists; the decisions below ARE the spec — do not invent a spec link)

## Global Constraints (verbatim decisions, one line each)
- Java/JVM engine only now; Rust analyser later fills the SAME CrashFinding model — model and UI must be engine-neutral (no android.*, Compose, Context, RendererInterface, LocalMod types in the shared model/rules).
- Approach B: doctor is its OWN route (new CrashDoctorActivity + CrashDoctorScreen), reached from ErrorActivity and from launch pre-flight. Existing ErrorActivity/ErrorScreen body stays untouched except ONE additive Diagnose entry.
- Changes allowed but only little ones: prefer additive params/callbacks; no redesigns, reuse ZL2 UI elements verbatim.
- Repairs: suggest + one-tap snapshotted actions only (disable mod via existing LocalMod.disable()); never auto-disable on a guess, never delete user files.
- Pre-flight rules are log-text + mod-inventory ONLY. LocalMod has NO dependency field (Fabric meta lacks `depends`, Quilt unmapped, Forge deps only used in analyzeLoader) — do NOT plan a dependency-graph solver; note reader extension as explicit future work.
- Game log is latest_game.log under versions/<name>/<LAUNCHER_IDENTIFIER>/, unbounded — analyser must read tail-bounded, never readText() the whole file.
- CI runs only assembleRelease (.github/workflows/build.yml:308-309); unit tests are local-only verification — plan must say so honestly, not claim CI runs them.

## Review Focus (5 lines, most-likely-bug first; each gets a test/step in its owning task)
1. Unbounded/multi-session log -> false findings or OOM: `LogTailReader` reads only the trailing N lines and caps per-line length; pinned by an oversized synthetic log test in Task 1 (old-session error marker outside the tail yields zero findings).
2. Pre-flight false positive blocks a good launch: the continuation default is default-true `{ _, _ -> true }` (mirroring `onRendererUnsupported`) and the dialog's "Launch anyway" always confirms; pinned by Task 3 (default-true signature + unchanged launch when the callback is absent) and Task 7/9 manual launch-anyway check.
3. Version identity missing on old crash intents (today `showExitMessage` carries only code/isSignal/logPath; `JvmCrash` is private): doctor degrades to log-only findings, inventory rules skipped when `Version` is null; pinned by analyser test with `mods = emptyList()` in Task 2 and the null-Version mapping in Task 5/6.
4. Disable-mod collision: `LocalMod.disable()`/`toggleTo` merges/deletes on identical SHA1 or renames " (n)" — the fix action detects the outcome by post-state (`mod.file` disabled+exists, or returned file gone with `.disabled` twin remaining for the merge case) and never assumes rename success; pinned by `ModInventory.disableModByFinding` outcome mapping in Task 3 and the outcome UI in Task 4/5/9.
5. Settings off: `crashDoctorEnabled=false` disables pre-flight interruption but a user-tapped Diagnose still works; pinned by the settings gate in Task 7 and the Task 9 manual check (Task 5/6 never consult the setting).

## File structure
Create:
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/CrashFinding.kt` — plain model (no Android/Compose/LocalMod imports): `CrashCause`, `CrashFinding`, `CrashFix`, `ModSummary`, `DisableModOutcome`, `CrashDoctorState`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/JavaLogAnalyser.kt` — pure `analyse(lines, mods)` + `analyseInventory(mods)` rules over log text and mod inventory. No Android imports.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/LogTailReader.kt` — tail-bounded reader (last N lines, per-line cap, IO dispatcher) for the game log path. Pre-flight analysis is folded into `JavaLogAnalyser.analyseInventory`, so no separate PreflightAnalyser file is created.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/ModInventory.kt` — **extra helper, justified:** the only place that touches `LocalMod` (`toModSummary` mapper + `disableModByFinding` adapter returning `DisableModOutcome`), keeping `LocalMod` out of the model/rules files and avoiding duplicate mapping in `GameLaunchFlow` (Task 3), `CrashDoctorActivity` (Task 5) and the pre-flight dialog (Task 7).
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/CrashDoctorActivity.kt` — own `@Parcelize` payload (code, isSignal, logPath, version: Version?), `fun showCrashDoctor(context, ...)` mirroring `runGame`, loads log + mods off IO, renders `CrashDoctorScreen`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/main/CrashDoctorScreen.kt` — unified composable: Loading / Clean / Findings / Error, plus `CrashDoctorPreflightDialog` rendering the same findings body in a dialog.
- `ZalithLauncher/src/test/java/android/zeryth/launcher/game/crashdoctor/LogTailReaderTest.kt` — JUnit4 tail-bound tests (Task 1).
- `ZalithLauncher/src/test/java/android/zeryth/launcher/game/crashdoctor/CrashDoctorAnalyserTest.kt` — JUnit4 rule tests (Task 2).
Modify (additive only):
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/ErrorActivity.kt` — widen `showExitMessage` with `version: Version? = null`; add Diagnose button in the `body` slot (ErrorActivity.kt:170-179).
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/VMActivity.kt` — `onLauncherExit` (VMActivity.kt:717-731) passes Version read from the `INTENT_GAME_CONFIG` extra.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/game/launch/GameLaunchFlow.kt` — new callback + threading + invoke after `checkMods`; `isRustEngine` bypass noted.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/viewmodel/LaunchGameViewModel.kt` — `waitForCrashDoctorConfirmation` + resume helpers mirroring LaunchGameViewModel.kt:169-195.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/content/elements/LauncherElements.kt` — `LaunchGameOperation` sealed interface is declared **in this same file at line 123**; add one variant + one dialog branch mirroring the `SimpleAlertDialog` at LauncherElements.kt:246-259.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/setting/MiscSettings.kt` — `crashDoctorEnabled`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/content/settings/LauncherSettingsScreen.kt` — one `SwitchSettingsCard` for `crashDoctorEnabled` (Task 8, matches existing cards at LauncherSettingsScreen.kt:220-232).
- `ZalithLauncher/src/main/res/values/strings.xml` — `crash_doctor_*` keys.
- `ZalithLauncher/src/main/AndroidManifest.xml` — `CrashDoctorActivity` registration mirroring the `ErrorActivity` block at AndroidManifest.xml:141-143.

Shared names (used identically in every task):
- `CrashFinding(cause: CrashCause, subject: String, evidence: List<String>, fix: CrashFix = CrashFix.None)`
- `CrashFix`: `DisableMod(modId)`, `LaunchAnyway`, `ShareLogs`, `None`
- `ModSummary(id, name, version: String?, loaderLabel, filePath: String, enabled: Boolean)`
- `DisableModOutcome`: `Disabled(resultingPath: String)`, `NoChange`, `Failed(reason: String)`
- `CrashDoctorState`: `Loading`, `Clean`, `Findings(findings, inventoryAvailable = true, fixResults = emptyMap())`, `Error(message)`

---

### Task 1: Crash Doctor model + tail-bounded log reader (+ tail-bound test)
**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/CrashFinding.kt`
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/LogTailReader.kt`
- Create: `ZalithLauncher/src/test/java/android/zeryth/launcher/game/crashdoctor/LogTailReaderTest.kt`

**Interfaces:**
- Consumes: none.
- Produces (exact declarations in `CrashFinding.kt`):
  - `enum class CrashCause { MIXIN_FAILURE, NO_SUCH_METHOD, NO_CLASS_DEF_FOUND, MISSING_DEPENDENCY, WRONG_JAVA_VERSION, OUT_OF_MEMORY, DUPLICATE_MOD_ID }`
  - `sealed interface CrashFix { data class DisableMod(val modId: String) : CrashFix; data object LaunchAnyway : CrashFix; data object ShareLogs : CrashFix; data object None : CrashFix }`
  - `data class CrashFinding(val cause: CrashCause, val subject: String, val evidence: List<String>, val fix: CrashFix = CrashFix.None)`
  - `data class ModSummary(val id: String, val name: String, val version: String?, val loaderLabel: String, val filePath: String, val enabled: Boolean)`
  - `sealed interface DisableModOutcome { data class Disabled(val resultingPath: String) : DisableModOutcome; data object NoChange : DisableModOutcome; data class Failed(val reason: String) : DisableModOutcome }`
  - `sealed interface CrashDoctorState { data object Loading : CrashDoctorState; data object Clean : CrashDoctorState; data class Findings(val findings: List<CrashFinding>, val inventoryAvailable: Boolean = true, val fixResults: Map<String, DisableModOutcome> = emptyMap()) : CrashDoctorState; data class Error(val message: String) : CrashDoctorState }`
  - `object LogTailReader { const val DEFAULT_MAX_LINES = 4000; const val MAX_LINE_LENGTH = 4096; suspend fun readTail(file: File, maxLines: Int = DEFAULT_MAX_LINES): List<String> }`

**Steps:**
- [ ] 1. Write the test in `LogTailReaderTest.kt` first:
  - oversized synthetic log (e.g. 60_000 lines written to a JUnit temp file, first line contains a sentinel like `java.lang.OutOfMemoryError OLD_SESSION`): `readTail(file, maxLines = 500)` returns exactly 500 lines, `lines.size == 500`, and none contain `OLD_SESSION` (Review Focus 1);
  - file shorter than `maxLines` returns all lines in order;
  - a single 1 MB line is truncated to `MAX_LINE_LENGTH`;
  - missing file returns `emptyList()`.
  - Also create `CrashFinding.kt` with the exact model declarations from Interfaces above (the test needs `ModSummary` etc.) — `CrashFinding.kt` must import only Kotlin stdlib (no `android.*`, no Compose, no `LocalMod`). Do NOT create/implement `LogTailReader.kt` yet.
- [ ] 2. Run the test (expected FAIL: `LogTailReader`/`readTail` is undefined): `./gradlew ZalithLauncher:testDebugUnitTest --tests "android.zeryth.launcher.game.crashdoctor.LogTailReaderTest"`. Honesty note: the proot environment has no JDK/Android SDK, so this command only runs on a machine with a JDK; on-device/CI the compile gate is `assembleRelease` (CI does not run unit tests — `.github/workflows/build.yml:308-309`).
- [ ] 3. Implement `LogTailReader.readTail` minimally so the tests pass: `readTail` runs on `Dispatchers.IO`, returns `emptyList()` when the file is missing/unreadable, reads backwards from the end of the file in chunks (e.g. `RandomAccessFile`) until `maxLines` lines are collected or the file start is reached, never calls `readText()`/`readLines()` on the whole file, returns lines in original chronological order, and caps each retained line at `MAX_LINE_LENGTH` chars.
- [ ] 4. Re-run the test (expected pass): `./gradlew ZalithLauncher:testDebugUnitTest --tests "android.zeryth.launcher.game.crashdoctor.LogTailReaderTest"`.
- [ ] 5. Run `./gradlew ZalithLauncher:assembleRelease` if a toolchain is available (expected pass).
- [ ] 6. Commit: `git commit -m "feat(crashdoctor): add engine-neutral crash finding model and tail-bounded log reader"`

### Task 2: JavaLogAnalyser rules (+ per-rule unit tests)
**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/JavaLogAnalyser.kt`
- Create: `ZalithLauncher/src/test/java/android/zeryth/launcher/game/crashdoctor/CrashDoctorAnalyserTest.kt`

**Interfaces:**
- Consumes: `CrashFinding`, `CrashCause`, `CrashFix`, `ModSummary` from Task 1.
- Produces:
  - `object JavaLogAnalyser { fun analyse(lines: List<String>, mods: List<ModSummary>): List<CrashFinding>; fun analyseInventory(mods: List<ModSummary>): List<CrashFinding> }`
  - `analyse(lines, mods) = log rules over lines + analyseInventory(mods)`.

**Rules (log text; evidence = matching line(s), subject = extracted mod/class/line subject):**
- `MIXIN_FAILURE`: lines containing mixin apply failure markers (`Mixin apply failed`, `MixinTransformerError`, `org.spongepowered.asm.mixin.transformer.throwables`); if a loaded mod's `id` appears in the evidence, `fix = CrashFix.DisableMod(modId)`, otherwise `CrashFix.None`.
- `NO_SUCH_METHOD`: lines containing `NoSuchMethodError`; `DisableMod(modId)` when a mod id in `mods` appears in the line, else `None`.
- `NO_CLASS_DEF_FOUND`: lines containing `NoClassDefFoundError`; same fix derivation as above.
- `MISSING_DEPENDENCY`: lines indicating a required mod is absent (e.g. `requires mod`, `Missing or unsupported mandatory dependencies`); `fix = CrashFix.None` (LocalMod has no dependency field — evidence only, no solver).
- `WRONG_JAVA_VERSION`: lines containing `UnsupportedClassVersionError` or `class file version`; `fix = CrashFix.None`.
- `OUT_OF_MEMORY`: lines containing `OutOfMemoryError`; `fix = CrashFix.None`.
- Inventory rule (`analyseInventory`, also run by `analyse`): `DUPLICATE_MOD_ID` when two or more **enabled** `ModSummary` share the same `id`; `subject = id`, `evidence = their filePath`s, `fix = CrashFix.DisableMod(id)` (disables the first enabled match; evidence lists the colliding paths).
- `LaunchAnyway`/`ShareLogs` are UI-context fixes and are never emitted by the analyser.
- No Android imports in this file.

**Steps:**
- [ ] 1. Write failing tests in `CrashDoctorAnalyserTest.kt` with synthetic log-line fixtures (plain `ModSummary` data, never `LocalMod` — `LocalMod` pulls Compose `mutableStateOf`):
  - one fixture per `CrashCause` asserting the cause is produced with non-empty evidence;
  - mixin failure line naming an installed mod id yields `CrashFix.DisableMod(id)`;
  - duplicate enabled mod id yields one `DUPLICATE_MOD_ID` finding with both paths as evidence; a duplicate where one file is disabled yields none;
  - `analyse(lines, emptyList())` produces log-only findings (pins Review Focus 3's analyser half — inventory rules skipped);
  - a clean log + clean mods yields `emptyList()`.
- [ ] 2. Run `./gradlew ZalithLauncher:testDebugUnitTest --tests "android.zeryth.launcher.game.crashdoctor.CrashDoctorAnalyserTest"` (expected fail). Same local-JDK caveat as Task 1.
- [ ] 3. Implement `JavaLogAnalyser` minimally (simple substring/regex scans; dedupe by `(cause, subject)`; cap evidence per finding to a few lines).
- [ ] 4. Re-run tests (expected pass). If no JDK is available locally, record that the tests were added but not executed locally and rely on the Task 9 compile gate; do not claim they passed.
- [ ] 5. Commit: `git commit -m "feat(crashdoctor): add pure Java log and mod inventory analyser rules with unit tests"`

### Task 3: LocalMod adapter + GameLaunchFlow pre-flight decision point
**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/game/crashdoctor/ModInventory.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/game/launch/GameLaunchFlow.kt`

**Interfaces:**
- Consumes: `ModSummary`, `DisableModOutcome`, `CrashFinding` (Task 1); `JavaLogAnalyser.analyseInventory` (Task 2); existing `LocalMod` fields (`id,name,version,loader,file`, `file.isEnabled()` at LocalMod.kt:169, `disable(): File?` at LocalMod.kt:76-91), `AllModReader(modsDir).readAllLocals()` (AllModReader.kt:44,70-72), `VersionFolders.MOD.getDir(version.getGameDir())`.
- Produces:
  - `ModInventory.kt`:
    - `fun LocalMod.toModSummary(): ModSummary` (loaderLabel from `ModLoader.displayName`, `filePath = file.absolutePath`, `enabled = file.isEnabled()`)
    - `fun List<LocalMod>.toModSummaries(): List<ModSummary>`
    - `suspend fun disableModByFinding(version: Version, modId: String): DisableModOutcome` — re-reads `AllModReader(VersionFolders.MOD.getDir(version.getGameDir())).readAllLocals()`, picks the first `enabled` mod with `id == modId` (none → `NoChange`), records `wasEnabled`, calls `disable(): File?`, and detects the outcome by **post-state**: if `mod.file.isDisabled() && mod.file.exists()` → `Disabled(mod.file.absolutePath)`; else if the returned `File != null && !returned.exists()` → same-content merge, twin `File("${returned.absolutePath}$DISABLED_MOD_SUFFIX")` exists → `Disabled(twin.absolutePath)` else `Failed("merged file missing")`; else if `mod.file.isEnabled()` → `NoChange` if `!wasEnabled` else `Failed("rename failed")`; exceptions → `Failed(message)` with `CancellationException` rethrown — never assumes the rename succeeded (Review Focus 4).
  - `GameLaunchFlow.kt` (additive only):
    - `launch(...)` (GameLaunchFlow.kt:99-112) gains two params after `onRendererUnsupported`/`onRendererDeclined`: `onCrashDoctorProblems: suspend (List<CrashFinding>, Version) -> Boolean = { _, _ -> true }`, `onCrashDoctorDeclined: () -> Unit = {}`.
    - `buildLaunchPhases(...)` (GameLaunchFlow.kt:169-178) gains the same two params, threaded from the `executePhasesAsync` call at GameLaunchFlow.kt:132-141.
    - `private class LaunchCrashDoctorDeclined : RuntimeException("Launch declined at crash doctor pre-flight")` near `LaunchRendererDeclined` (GameLaunchFlow.kt:81).
    - `onError` `when` (GameLaunchFlow.kt:150) adds `is LaunchCrashDoctorDeclined -> onCrashDoctorDeclined()`.
    - `checkMods(version)` (GameLaunchFlow.kt:381-392) return type widens from `GameManifest?` to `Pair<GameManifest?, List<LocalMod>>` (private function) so the env task (GameLaunchFlow.kt:261-271) can destructure `val (patchedManifest, mods) = checkMods(version)`; right after, runs `val findings = JavaLogAnalyser.analyseInventory(mods.toModSummaries())` and, when `findings.isNotEmpty() && !onCrashDoctorProblems(findings, version)`, throws `LaunchCrashDoctorDeclined()` before `checkRendererSupport` / any launch step.
    - Pre-flight uses inventory rules only (no log tail) so a stale `latest_game.log` from a previous session cannot cause a false positive; `isRustEngine` versions bypass `buildLaunchPhases` entirely (GameLaunchFlow.kt:188-230) — acceptable, Java-only scope, note in code comment.

**Steps:**
- [ ] 1. Add the `ModInventory.kt` helpers and test preparation: no JVM test is added for the coroutine-phase wiring itself (the duplicate-id rule is already pinned by Task 2's test; `disableModByFinding` maps the `File?` outcome only, no pure logic beyond mapping).
- [ ] 2. Confirm the default is default-true: `onCrashDoctorProblems` defaults to `{ _, _ -> true }` and `onCrashDoctorDeclined` defaults to `{}`; `LaunchGameViewModel.start` does not pass the callback yet, so Task 3 leaves existing launch behaviour byte-for-byte identical (Review Focus 2).
- [ ] 3. Modify `GameLaunchFlow.kt` as specified (threading + `checkMods` return widening + invocation after mods are read + decline exception + `onError` branch).
- [ ] 4. Verify compile: `./gradlew ZalithLauncher:assembleRelease` (compile-only gate; expect pass; if no local toolchain, defer to CI).
- [ ] 5. Commit: `git commit -m "feat(crashdoctor): add mod inventory adapter and pre-flight decision hook in GameLaunchFlow"`

### Task 4: CrashDoctorScreen composable + pre-flight dialog wrapper
**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/main/CrashDoctorScreen.kt`

**Interfaces:**
- Consumes: `CrashDoctorState`, `CrashFinding`, `CrashFix`, `DisableModOutcome` (Task 1); existing ZL2 components (`ScalingActionButton` at Buttons.kt:78, `MarqueeText`, `AppAlertDialog` / `SimpleAlertDialog` at Dialogs.kt:102-134, `verticalScrollWithBar`, theme colors).
- Produces:
  - `@Composable fun CrashDoctorScreen(state: CrashDoctorState, onDisableMod: (String) -> Unit, onLaunchAnyway: () -> Unit = {}, onShareLogs: () -> Unit = {}, onBack: () -> Unit = {}, showLaunchAnyway: Boolean = false, modifier: Modifier = Modifier)`
  - `@Composable fun CrashDoctorPreflightDialog(findings: List<CrashFinding>, fixResults: Map<String, DisableModOutcome>, inventoryAvailable: Boolean, onDisableMod: (String) -> Unit, onLaunchAnyway: () -> Unit, onDismiss: () -> Unit)`
  - Internal shared `@Composable` body used by both: renders Loading (`stringResource(R.string.crash_doctor_loading)`), Clean ("No problems found" title + message), Findings (each finding: cause label, subject, evidence lines, and per-finding action: `CrashFix.DisableMod` -> button labelled `crash_doctor_fix_disable_mod` invoking `onDisableMod(modId)` and showing its `DisableModOutcome` from `fixResults[modId]`; footer `crash_doctor_log_only_note` when `inventoryAvailable == false`; `Share logs` button when `onShareLogs` provided), Error (title + message).

**Steps:**
- [ ] 1. Implement `CrashDoctorScreen.kt` with the states above, reusing existing ZL2 components verbatim (no new design system, no new button styles); list content uses the same scroll pattern as `SimpleAlertDialog`'s text slot (`fadeEdge` + `verticalScrollWithBar`); `CrashDoctorPreflightDialog` wraps the same body in `AppAlertDialog` with `confirmButton` = `crash_doctor_launch_anyway` (`onLaunchAnyway`) and `dismissButton` = generic cancel (`onDismiss`), matching the `UnsupportedRenderer` dialog at LauncherElements.kt:246-259.
- [ ] 2. Ensure the DisableMod outcome text differentiates `Disabled(path)` / `NoChange` / `Failed(reason)` so a merged/removed/renamed file is visible to the user instead of silently assumed (Review Focus 4).
- [ ] 3. Verify compile: `./gradlew ZalithLauncher:assembleRelease` (UI-only task, no JVM unit test; compile + Task 9 manual check).
- [ ] 4. Commit: `git commit -m "feat(crashdoctor): add CrashDoctorScreen states and pre-flight dialog wrapper"`

### Task 5: CrashDoctorActivity + manifest + showCrashDoctor helper
**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/CrashDoctorActivity.kt`
- Modify: `ZalithLauncher/src/main/AndroidManifest.xml`

**Interfaces:**
- Consumes: `LogTailReader.readTail` (Task 1), `JavaLogAnalyser.analyse` (Task 2), `ModInventory` helpers (Task 3), `CrashDoctorScreen` (Task 4), `LocalMod`/`AllModReader`/`VersionFolders.MOD`, existing `shareFile` helper used by ErrorActivity, `BaseAppCompatActivity`.
- Produces:
  - `fun showCrashDoctor(context: Context, code: Int, isSignal: Boolean, logPath: String, version: Version? = null)` — explicit `Intent(context, CrashDoctorActivity::class.java)` + `putExtra(BUNDLE_CRASH_DOCTOR_PAYLOAD, CrashDoctorPayload(...))` + `startActivity`, mirroring `runGame` (VMActivity.kt:1311-1325) and `showExitMessage` (ErrorActivity.kt:60-73).
  - `@Parcelize private data class CrashDoctorPayload(val code: Int, val isSignal: Boolean, val logPath: String, val version: Version? = null) : Parcelable` (own parcelable inside `CrashDoctorActivity.kt`; `JvmCrash` in ErrorActivity stays private).
  - `class CrashDoctorActivity : BaseAppCompatActivity()` — reads payload with `getParcelableSafely` and `extras.classLoader = javaClass.classLoader` (mirroring ErrorActivity.onCreate, ErrorActivity.kt:88-100); state starts `CrashDoctorState.Loading`; loads off `Dispatchers.IO`: `LogTailReader.readTail(File(payload.logPath))`; when `payload.version != null`, `AllModReader(VersionFolders.MOD.getDir(version.getGameDir())).readAllLocals().toModSummaries()`, otherwise `emptyList()` (log-only degradation, Review Focus 3); then `JavaLogAnalyser.analyse(lines, mods)` -> `Clean` or `Findings(findings, inventoryAvailable = payload.version != null)`; failures -> `Error(message)`. `onDisableMod`: `disableModByFinding(version, modId)` (or `Failed` if version null), store outcome in `fixResults`, on `Disabled` re-read mods, recompute `analyse(lines, newMods)` and replace findings; `onShareLogs`: `shareFile(this, File(payload.logPath))` when the file exists; `onBack`: `finish()`; `showLaunchAnyway = false`. No `@AndroidEntryPoint` / Hilt viewmodel needed.
  - Manifest entry mirroring the `ErrorActivity` block (AndroidManifest.xml:141-143): `<activity android:name=".ui.activities.CrashDoctorActivity" android:configChanges="keyboardHidden|orientation|screenSize|smallestScreenSize|screenLayout|keyboard|navigation" android:screenOrientation="sensorLandscape" />`.

**Steps:**
- [ ] 1. Create `CrashDoctorActivity.kt` and register it in `AndroidManifest.xml` (verify the current ErrorActivity block before editing; mirror it).
- [ ] 2. Verify the null-Version path compiles without touching mods: `payload.version == null` -> `mods = emptyList()`, `inventoryAvailable = false`, log-only findings (analyser behaviour pinned by Task 2 test).
- [ ] 3. Verify compile: `./gradlew ZalithLauncher:assembleRelease` (activity task, no JVM unit test; compile + manual check in Task 9 once Task 6 wires an entry, plus a standalone check by temporarily starting the doctor from ErrorActivity during development is acceptable but must not remain).
- [ ] 4. Commit: `git commit -m "feat(crashdoctor): add CrashDoctorActivity route, parcel payload and manifest entry"`

### Task 6: Wire ErrorActivity Diagnose entry + VMActivity version forwarding
**Files:**
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/ErrorActivity.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/activities/VMActivity.kt`

**Interfaces:**
- Consumes: `showCrashDoctor` (Task 5); existing `showExitMessage(context, code, isSignal, logPath)` (ErrorActivity.kt:60-73, only caller VMActivity.kt:722); private `JvmCrash` (ErrorActivity.kt:75-80); private `ErrorMessage` (ErrorActivity.kt:184-190); `ErrorScreen` signature (ErrorScreen.kt:70-82 — unchanged); `LaunchConfig(version, account)` (GameLauncher.kt:81-84, `Version` is Parcelable) from `INTENT_GAME_CONFIG` (VMActivity.kt:178, :264, :1321-1324).
- Produces:
  - `fun showExitMessage(context: Context, code: Int, isSignal: Boolean, logPath: String, version: Version? = null)` — additive default; existing callers unchanged when `version == null`; `JvmCrash` gains `val version: Version? = null` and the intent extra carries it.
  - `ErrorActivity` EXIT_JVM branch reads `version` from `JvmCrash` and stores `jvmCrash` (or its fields) in private `ErrorMessage`; inside the existing `body` lambda (ErrorActivity.kt:170-179), after the two `Text(...)` calls, render one `ScalingActionButton` with `stringResource(R.string.crash_doctor_diagnose)` and `MarqueeText`, `onClick = { showCrashDoctor(this@ErrorActivity, code, isSignal, logPath, version) }`. Zero changes to `ErrorScreen.kt` (rejected alternative, one line: adding an optional `diagnose` slot callback to `ErrorScreen` would touch its landscape/portrait implementations for no benefit).
  - `VMActivity.onLauncherExit` (VMActivity.kt:717-731) passes `version = launchConfigVersion()`; new private helper `private fun launchConfigVersion(): Version?` reads `intent?.extras` with the same `getParcelableSafely(INTENT_GAME_CONFIG, LaunchConfig::class.java)?.version` pattern as VMActivity.kt:264 (sets `classLoader` if needed), returns null on any failure.

**Steps:**
- [ ] 1. Widen `showExitMessage`/`JvmCrash` additively and thread `version` into the private `ErrorMessage`.
- [ ] 2. Add the single `ScalingActionButton` Diagnose entry in the existing `body` slot content (ErrorActivity.kt:170-179); confirm no other line of `ErrorScreen.kt` is touched.
- [ ] 3. Add `launchConfigVersion()` in `VMActivity` and pass it from `onLauncherExit`; confirm the `EXIT_JVM` crash screen still behaves identically when `version == null` and the doctor still opens with it (Review Focus 5: this entry never consults `crashDoctorEnabled`).
- [ ] 4. Verify compile: `./gradlew ZalithLauncher:assembleRelease` (UI wiring, no JVM unit test; manual check in Task 9).
- [ ] 5. Commit: `git commit -m "feat(crashdoctor): add Diagnose entry to ErrorActivity and forward version from VMActivity"`

### Task 7: Pre-flight UI wiring (ViewModel continuation, LaunchGameOperation variant, dialog branch, settings gate)
**Files:**
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/viewmodel/LaunchGameViewModel.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/content/elements/LauncherElements.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/setting/MiscSettings.kt`

**Interfaces:**
- Consumes: `GameLaunchFlow.launch` new params (Task 3); `CrashDoctorPreflightDialog` (Task 4); `CrashFinding` (Task 1); `ModInventory.disableModByFinding`/`toModSummaries` (Task 3); existing continuation pattern `waitForRendererConfirmation` + `rendererUnsupportedCont` + `resumeRendererUnsupported` (LaunchGameViewModel.kt:169-195); existing `LaunchGameOperation.UnsupportedRenderer` branch (LauncherElements.kt:245-259); `SimpleAlertDialog` convention; `boolSetting` (SettingsRegistry.kt:45-46), `BooleanSettingUnit.getValue()` (synchronous).
- Produces:
  - `LaunchGameViewModel`:
    - `private var crashDoctorCont: Continuation<Boolean>? = null`
    - `suspend fun waitForCrashDoctorConfirmation(findings: List<CrashFinding>, version: Version): Boolean` (suspendCancellableCoroutine; sets `crashDoctorCont`; `updateOperation(LaunchGameOperation.CrashDoctorProblems(findings, version))`; `invokeOnCancellation` clears and sets `None`)
    - `fun continueAnywayAfterCrashDoctor()` and `fun dismissCrashDoctorProblems()` -> private `resumeCrashDoctor(result: Boolean)` resuming `crashDoctorCont`, clearing it, setting `None`
    - `start(...)` (LaunchGameViewModel.kt:55-86) passes `onCrashDoctorProblems = if (MiscSettings.crashDoctorEnabled.getValue()) ::waitForCrashDoctorConfirmation else { _, _ -> true }` and `onCrashDoctorDeclined = ::cancel` (Review Focus 5: setting off disables pre-flight interruption only).
  - `LauncherElements.kt` (**`LaunchGameOperation` is declared in this same file at line 123**):
    - new variant `data class CrashDoctorProblems(val findings: List<CrashFinding>, val version: Version) : LaunchGameOperation`
    - new `when` branch after `UnsupportedRenderer` rendering `CrashDoctorPreflightDialog(findings = operation.findings, fixResults = localFixResults, inventoryAvailable = true, onDisableMod = { ... disableModByFinding(operation.version, it) ... }, onLaunchAnyway = { launchGameViewModel.continueAnywayAfterCrashDoctor() }, onDismiss = { launchGameViewModel.dismissCrashDoctorProblems() })`; local `remember { mutableStateMapOf<String, DisableModOutcome>() }` + `rememberCoroutineScope()` for the disable action, updating findings via `AllModReader(...).readAllLocals().toModSummaries()` + `JavaLogAnalyser.analyseInventory` after a `Disabled` outcome (Launch anyway remains default-true continuation).
  - `MiscSettings.kt`: `val crashDoctorEnabled = boolSetting("crashDoctorEnabled", true)` placed next to `enableTerracotta` (MiscSettings.kt:49).

**Steps:**
- [ ] 1. Add the setting in `MiscSettings.kt`.
- [ ] 2. Add continuation state/helpers in `LaunchGameViewModel` mirroring LaunchGameViewModel.kt:169-195 and pass both callbacks in `start()` with the `crashDoctorEnabled` gate.
- [ ] 3. Add the `CrashDoctorProblems` variant and dialog branch in `LauncherElements.kt` (verified: enum sealed interface at line 123; mirror the `UnsupportedRenderer` branch at 245-259).
- [ ] 4. Verify compile: `./gradlew ZalithLauncher:assembleRelease` (UI wiring, no JVM unit test; verify by inspection that `onCrashDoctorProblems` default `{ _, _ -> true }` still exists and the dialog's Launch-anyway path calls `continueAnywayAfterCrashDoctor()`, Review Focus 2 and 5).
- [ ] 5. Commit: `git commit -m "feat(crashdoctor): add pre-flight dialog wiring, viewmodel continuation and crashDoctorEnabled gate"`

### Task 8: Strings + settings toggle final pass
**Files:**
- Modify: `ZalithLauncher/src/main/res/values/strings.xml`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/ui/screens/content/settings/LauncherSettingsScreen.kt`

**Interfaces:**
- Consumes: `MiscSettings.crashDoctorEnabled` (Task 7); `SwitchSettingsCard` pattern (LauncherSettingsScreen.kt:220-232); existing crash_* block (strings.xml:155-189, 18 keys; existing typo `crash_singnal_message` is intentionally left untouched).
- Produces: keys in `res/values/strings.xml` only (15 locale files exist; non-base locales fall back to English — base `values/` only, state this in the commit):
  - `crash_doctor_diagnose`, `crash_doctor_title`, `crash_doctor_loading`, `crash_doctor_clean_title`, `crash_doctor_clean_message`, `crash_doctor_error_title`, `crash_doctor_back`, `crash_doctor_fix_disable_mod`, `crash_doctor_disable_ok` (`%s`), `crash_doctor_disable_no_change`, `crash_doctor_disable_failed` (`%s`), `crash_doctor_launch_anyway`, `crash_doctor_share_logs`, `crash_doctor_cause_mixin_failure`, `crash_doctor_cause_no_such_method`, `crash_doctor_cause_no_class_def_found`, `crash_doctor_cause_missing_dependency`, `crash_doctor_cause_wrong_java_version`, `crash_doctor_cause_out_of_memory`, `crash_doctor_cause_duplicate_mod_id`, `crash_doctor_evidence_title`, `crash_doctor_log_only_note`, `crash_doctor_settings_title`, `crash_doctor_settings_summary`.
  - `LauncherSettingsScreen.kt`: one `SwitchSettingsCard` (position matching its neighbours after `launcherFullScreen`, LauncherSettingsScreen.kt:226-232) with `unit = MiscSettings.crashDoctorEnabled`, title/summary from `crash_doctor_settings_title`/`crash_doctor_settings_summary`.

**Steps:**
- [ ] 1. Add all `crash_doctor_*` keys to `res/values/strings.xml` right after the existing `crash_*` block; do not rename or "fix" `crash_singnal_message`.
- [ ] 2. Add the `SwitchSettingsCard` in `LauncherSettingsScreen.kt`.
- [ ] 3. Cross-check every `R.string.crash_doctor_*` referenced in Tasks 4-7 exists in `strings.xml` (grep both ways); verify compile with `./gradlew ZalithLauncher:assembleRelease`.
- [ ] 4. Commit: `git commit -m "feat(crashdoctor): add crash_doctor strings and crashDoctorEnabled settings toggle"`

### Task 9: Verification
**Files:** none (verification only).
**Interfaces:** consumes everything above.
**Steps:**
- [ ] 1. Local unit tests (only possible where a JDK/Android SDK is available; the proot environment here has no JDK, and this is NOT run by CI — `.github/workflows/build.yml:308-309` only runs `assembleRelease`): `./gradlew ZalithLauncher:testDebugUnitTest --tests "android.zeryth.launcher.game.crashdoctor.*"` — expect `LogTailReaderTest` (incl. oversized-log/old-session test, Review Focus 1) and `CrashDoctorAnalyserTest` (per-rule + duplicate-id + empty-mods log-only test, Review Focus 3) to pass. If no JDK is available, say so explicitly in the report instead of claiming a pass.
- [ ] 2. Compile gate: `./gradlew ZalithLauncher:assembleRelease` (the only CI-enforced check), on both CI arch variants as applicable.
- [ ] 3. Manual device checklist:
  - bad-log crash: trigger a JVM crash with an error in the log -> ErrorActivity -> tap Diagnose -> CrashDoctorActivity lists findings/evidence (Task 6).
  - duplicate mod ids: install two enabled copies with the same mod id -> start launch -> pre-flight dialog appears -> tap Launch anyway -> game launches (Review Focus 2, Task 3/7).
  - disable fix: tap Disable mod on a finding -> outcome shown (`Disabled(path)` / `NoChange` / `Failed(reason)`) and file is renamed `.disabled`; relaunch -> duplicate finding gone (Review Focus 4, Task 4/5/7).
  - settings off: set `crashDoctorEnabled=false` -> duplicate-mod launch starts with NO pre-flight interruption -> trigger crash -> Diagnose button still opens CrashDoctorActivity (Review Focus 5).
  - null version: crash produced without a forwarded `Version` (e.g. simulate old-intent path) -> doctor shows log-only findings and the `crash_doctor_log_only_note` footer, no inventory findings (Review Focus 3).
  - oversized/multi-session log: append a large old session containing an error before normal lines -> doctor shows Clean (tail bounded, Review Focus 1).
- [ ] 4. Report results; no code commit required for this task.

---

## Future: Rust analyser
- The Rust engine (which bypasses `buildLaunchPhases` at GameLaunchFlow.kt:188-230) will later feed the same `CrashFinding`/`ModSummary` model: a `RustLogAnalyser` stub is a future note only — no code task in this plan. The model and `CrashDoctorScreen`/`CrashDoctorActivity` are already engine-neutral (no `RendererInterface`, `LocalMod`, Android or Compose types in `CrashFinding.kt`/`JavaLogAnalyser.kt`).
- `ModSummary` intentionally carries no dependency data: a dependency-graph pre-flight needs an extended mod-metadata reader (Fabric `depends`, Quilt metadata, Forge dependency resolution beyond `analyzeLoader`) — explicit future work, not planned here.
- Rust engine pre-flight and Rust log ingestion can reuse `CrashDoctorScreen` states unchanged; only the analyser implementation is added later.

## Addendum (2026-12-24, device-test fix): Minecraft-version + loader mismatch

- Device testing found a mod built for a higher Minecraft version and the wrong loader went undetected: `LocalMod` drops `depends` metadata, and the Crash Doctor had no instance MC-version/loader context.
- Fix-1: `ModSummary` gains trailing `minecraftDepends` + `supportedLoaders` (filled by jar inspection in `ModInventory` — wired next in Fix-2); `JavaLogAnalyser` gains pure Minecraft version-range and loader-compatibility rules that take instance MC version and loader label as parameters.
- The caller (Fix-2) derives the instance Minecraft version and loader label from `Version.getVersionInfo()`; hybrid jars are detected via their per-loader `supportedLoaders` set rather than the singleton `loaderLabel`.
- New `CrashCause` values `WRONG_MINECRAFT_VERSION` and `WRONG_MOD_LOADER` (with `DisableMod` fixes and evidence), plus log markers (`Incompatible mod set detected` / `which is incompatible!` + `requires version ... minecraft`, and `missing mods.toml` / `missing fabric.mod.json` / `missing quilt.mod.json`) and their strings/label mappings.

## Addendum 2 (2026-12-24): instance configuration in the doctor

- The doctor now also receives renderer (+ supported Minecraft range), the resolved Java major version, and memory in MB via a new pure `InstanceConfig` data class in `CrashFinding.kt`.
- Adapters resolve these values the same way launch does (`Version.getRenderer` / `Version.getRamAllocation`, `LoadedRenderer` supported-MC ranges, and a mirror of `GameLauncher.getRuntime` for the Java major).
- New findings: `RENDERER_INCOMPATIBLE` (crash path only — pre-flight already has `checkRendererSupport`), `JAVA_VERSION_MISMATCH` (conservative Mojang brackets, needed because no MC→Java table exists in code), and `LOW_MEMORY_ALLOCATION` (<1024 MB on MC >= 1.17).
- New log rules: `RENDERER_FAILURE` and `INVALID_JVM_ARGUMENTS` (no mod attachment; the log line is the evidence).
- No live Vulkan probe: no offline boolean exists, so a cache miss simply shows the UI.

## Addendum 3 (2026-12-24): never-dead-end fallback, crash reports, safe mode, Vulkan cache, CI tests

Improvement-list items mapped to batch order:
- Batch 1 — item #1: pure `UNKNOWN_CRASH` fallback in `JavaLogAnalyser.analyse()` when no known rule or inventory finding applies (last exception-like line becomes the finding; never dead-ends on a clean-looking log or an unrecognised crash).
- Batch 2 — item #3: UI subtitle + extra log sources (crash reports and additional log files fed into the analyser).
- Batch 3 — item #4: disable-all/enable-all batch mod actions safe mode.
- Batch 4 — item #5: cached Vulkan availability probe (replace the "no live probe" gap in Addendum 2 with a cached check).
- Batch 5 — item #6: CI test step so unit tests (including these) compile and run in GitHub Actions.
