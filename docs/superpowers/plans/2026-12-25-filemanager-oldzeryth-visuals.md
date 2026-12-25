# Old-Zeryth File-Manager Visual Port (Phase 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Apply the Old-Zeryth file-manager visual layer (palette/cards, bare icons, empty/loading states, breadcrumb, folder-name app bar, portrait sidebar) to the current Zeryth-Main file manager while keeping all existing functionality and state flow untouched.

**Architecture:** Visual-only changes in `android.zeryth.launcher.filemanager`: additive palette tokens + opt-in bare-icon mode in shared components (defaults unchanged so trash/editor/search are byte-identical in behavior), restyled `FmEntryItem` bound to `FileManagerUiState`, new stateless `FmBreadcrumb` + `FmSidebar` composables driven by `rawList`/`currentDir`/`clipboard` and existing `FileManagerViewModel` ops, hosted by `FmMainPage`. No ViewModel/state logic changes, no new dependencies.

**Tech Stack:** Kotlin, Jetpack Compose / Material3 (existing), NIO `Path`, Android `StatFs`, existing `fm_*` string resources, JUnit4 (pure helper only, optional).

**Spec:** `docs/superpowers/specs/2026-12-25-filemanager-oldzeryth-visuals-design.md` (including the "Builder-check settlements (2026-12-25)" section — binding).

## Global Constraints

- No new dependencies (no `material3-window-size-class`, no new libraries).
- Package `android.zeryth.launcher` (files under `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/`).
- Additive `fmItemColor()` / `fmOnItemColor()` in `FmPalette.kt` only; `fmCardColor()` untouched for trash / editor / search / nav bars.
- Reuse existing `fm_*` / `generic_*` strings; new keys are English-only in `ZalithLauncher/src/main/res/values/strings.xml` (do not touch locale folders).
- Keep grouped `FmCardPosition` geometry (`FmCardPosition` / `rememberFmCardShape`) — do not switch to 12dp standalone cards.
- Keep subtree size + date in `FmEntryItem` subtitle.
- NO `FileManagerViewModel` / `FileManagerUiState` / `FileManagerLogic` API changes in Phase 1.
- Sidebar: portrait-only, hidden in landscape; default via `!smallPhone` where `smallPhone = LocalWindowInfo.current.containerDpSize.width < 600.dp`; width `180.dp`.
- Dark + light supported via tokens only — no hardcoded ARGB colors in new/modified FM code.
- Avoid `/*` sequences in KDoc/comments (Kotlin nests block comments; a stray `/*` inside KDoc breaks the build).
- Verification is CI-only: no local JDK in the proot environment; Build CI `assembleRelease` (`build.yml:309`) + crashdoctor unit tests (`build.yml:312`) must stay green.
- Git identity `Rami1l <johnrenonasuncion@gmail.com>` via `-c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com`; commits on `feat/filemanager-oldzeryth-visuals`; no force-push.

## Review Focus

1. **Launch-scope variance (`rootDir`).** `rootDir` may be game home, `DIR_FILES_EXTERNAL`, or the logs dir depending on launcher caller; shortcuts must be existence-gated children of `rootDir` and the Game-root section always renders (Task 3).
2. **First-load null state.** Before the first browse completes `rawList`/`currentDir` are null; app-bar title must never blank/crash and breadcrumb must render empty/hidden safely (Task 2).
3. **Rotation / landscape.** Landscape hides sidebar and passes `sidebarVisible = null` (no toggle); returning to portrait restores the saved toggle and does not re-derive from width (Task 3).
4. **Selection semantics.** Checkbox is a read-only indicator (`onCheckedChange = null`), row click is the single toggle; swipe-range-select and selection tint feedback stay intact (Task 1).
5. **Shared-screen ripple + CI test filter.** Trash/editor/search must be behaviorally byte-unchanged (chip icons, `fmCardColor`); and the new pure title-fallback unit test is NOT run by current CI because `build.yml:312` filters `android.zeryth.launcher.game.crashdoctor.*` — including FM tests needs a workflow-filter change (flagged, not done in this plan) (Task 1/2 static audits; Task 4 report).

## File structure

Create:
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt` — path bar composable + pure segment helper.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmSidebar.kt` — sidebar shell, chip card, sections, nav item, storage footer.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmTitleFallback.kt` — pure `fmAppBarTitle(...)` helper.
- `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmTitleFallbackTest.kt` — JUnit4 test for the pure title helper.

Modify:
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/theme/FmPalette.kt` — add `fmItemColor()`, `fmOnItemColor()`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt` — opt-in `bare` mode on `IconFor`.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt` — card restyle, bare icon, read-only checkbox.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt` — accepts `title`, nullable `sidebarVisible` toggle.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt` — empty/loading states, `VersionChunkBackground` wrap, breadcrumb + sidebar hosting, app-bar wiring.
- `ZalithLauncher/src/main/res/values/strings.xml` — new `fm_*` English keys.

Untouched by design (Task 4 audits): `FmTrashScreen.kt`, `FmEditorScreen.kt`, `FmSearchDialog.kt`, `FmNavBars.kt`, `FmDialogs.kt`, every `viewmodel/*` and `logic/*` file.

## Shared names (used identically in every task)

- `@Composable fun fmItemColor(): Color` — `if (isLauncherInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)` (no background-alpha influence).
- `@Composable fun fmOnItemColor(): Color` — `MaterialTheme.colorScheme.onSurface`.
- `FmIcons.IconFor(name: String, isDirectory: Boolean, modifier: Modifier = Modifier, bare: Boolean = false)` — `bare = false` keeps the current 40dp circular chip; `bare = true` renders a 32dp `Icon` with `tint = fmOnItemColor()`, no circle.
- `FmAppBar(..., title: String, ..., sidebarVisible: Boolean? = null, onToggleSidebar: () -> Unit = {}, ...)` — `sidebarVisible == null` renders no toggle.
- `FmBreadcrumb(rawList: RawList?, canBack: Boolean, onNavigate: (Path) -> Unit, onGoParent: () -> Unit, modifier: Modifier = Modifier)`.
- `FmSidebar(uiState: FileManagerUiState, onNavigate: (Path) -> Unit, onJump: () -> Unit, onPaste: () -> Unit, modifier: Modifier = Modifier)`.
- `fun fmAppBarTitle(currentDir: Path?, rootDir: Path?, rootLabel: String): String` in `FmTitleFallback.kt` — `currentDir?.fileName?.toString() ?: rootDir?.fileName?.toString() ?: rootLabel`.

---

### Task 1: Palette tokens, bare icon opt-in, card restyle, empty/loading states

**Files:**
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/theme/FmPalette.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt`
- Modify: `ZalithLauncher/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes (existing, verified @ 168a99b3):
  - `FmPalette.kt:28-44`: `fmBackgroundColor()`, `fmOnBackgroundColor()`, `fmCardColor()`, `fmOnCardColor()`, `fmSecondaryTextColor()`, `fmErrorColor()`, `fmSelectionColor()` (all `@Composable fun ...: Color`); `setting/enums/DarkMode.kt:45` `@Composable fun isLauncherInDarkTheme(): Boolean`.
  - `FmIcons.kt:81` `@Composable fun IconFor(name: String, isDirectory: Boolean, modifier: Modifier = Modifier)`. Callers: `FmEntryItem.kt:140`, `FmTrashScreen.kt:441` (`name = item.name, isDirectory = item.isFolder`), `ui/dialogs/FmSearchDialog.kt:258` (`name = hit.name, isDirectory = hit.isDirectory`).
  - `FmEntryItem.kt:62-81` current signature: `FmEntryItem(entry: FmEntry, multiSelect: Boolean, selected: Boolean, cutMarked: Boolean, highlighted: Boolean = false, position: FmCardPosition = FmCardPosition.Single, modifier: Modifier = Modifier, onClick/onLongClick/onSwipeTrigger/onEdit/onRename/onProperty/onExtract/onShare/onCompress/onCopy/onCut/onDelete: () -> Unit = {})`. Existing internals: `rememberFmSwipeTriggerState()` (:86), `fmSelectionColor()` tint (:87-96), `Surface(color = fmCardColor())` (:111), `combinedClickable` (:118), padding 12/10 (:137), `EntrySubtitle` size+date (:203-232).
  - `FmMainPage.kt:314` `CircularProgressIndicator()`, `:323` `EmptyBox(stringResource(R.string.fm_empty_dir))`, `:790-801` `private fun EmptyBox(text: String)`, `:418` `FmEntryItem(...)` call, `:448-466` grid/list.
  - `res/values/strings.xml`: `fm_empty_dir` = "Empty directory"; `fm_empty_dir_hint` does not exist.
- Produces (exact declarations):
  - `FmPalette.kt`: `@Composable fun fmItemColor(): Color`, `@Composable fun fmOnItemColor(): Color`.
  - `FmIcons.kt`: `@Composable fun IconFor(name: String, isDirectory: Boolean, modifier: Modifier = Modifier, bare: Boolean = false)`.
  - `FmEntryItem` public signature unchanged.
  - `strings.xml`: `<string name="fm_empty_dir_hint">Import files or create a folder to get started</string>`.

- [ ] **Step 1: Add palette tokens in `FmPalette.kt`**

Append after `fmSelectionColor()` (`FmPalette.kt:44`), importing `androidx.compose.material3.surfaceColorAtElevation` and `android.zeryth.launcher.setting.enums.isLauncherInDarkTheme`:
```kotlin
@Composable
fun fmItemColor(): Color =
    if (isLauncherInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant
    else MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)

@Composable
fun fmOnItemColor(): Color = MaterialTheme.colorScheme.onSurface
```
`fmCardColor()` and every other existing token stay untouched (trash/editor/search depend on them).

- [ ] **Step 2: Add opt-in `bare` mode to `FmIcons.IconFor`**

Keep the existing chip branch unchanged for `bare = false`. For `bare = true` return a 32dp icon with no circle:
```kotlin
Icon(
    modifier = modifier.size(32.dp),
    painter = painterResource(style.iconRes),
    contentDescription = null,
    tint = fmOnItemColor()
)
```
Glyph selection reuses `val style = if (isDirectory) FmFileIcon.DIRECTORY else FmFileIcon.of(name)`. Do not change the 40dp chip branch or its tone logic.

- [ ] **Step 3: Restyle `FmEntryItem`**

In `FmEntryItem.kt`:
- `Surface(...)`: `color = fmItemColor()`, add `contentColor = fmOnItemColor()`. Keep `shape = shape`, `shadowElevation = 6.dp * swipeState.dragFraction`, `zIndex`, `.fmSwipeTrigger(...)`, `.background(bg)` tint, `combinedClickable` exactly as-is.
- Row padding: `padding(horizontal = 16.dp, vertical = 12.dp)`.
- Insert before the icon, inside the Row:
```kotlin
AnimatedVisibility(
    visible = multiSelect,
    enter = fadeIn(tween(180)) + expandHorizontally(tween(220)),
    exit = fadeOut(tween(140)) + shrinkHorizontally(tween(180))
) {
    Checkbox(
        checked = selected,
        onCheckedChange = null
    )
}
```
(`onCheckedChange = null` = read-only visual; the row's `combinedClickable` remains the only toggle path — no double-fire.) Import `Checkbox` from `androidx.compose.material3` and the AnimatedVisibility enter/exit helpers.
- Bare icon call: `FmIcons.IconFor(modifier = Modifier.alpha(contentAlpha), name = entry.name, isDirectory = entry.isDirectory, bare = true)`.
- Keep `EntrySubtitle` (size + date), `FmEntryMenu`, cut alpha, locate-highlight tint, and `FmCardPosition` shape unchanged.

- [ ] **Step 4: Empty + loading states in `FmMainPage.kt`**

- Replace `EmptyBox` (`:790-801`) with:
```kotlin
@Composable
private fun EmptyBox(title: String, hint: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                painter = painterResource(R.drawable.ic_folder_outlined),
                contentDescription = null,
                modifier = Modifier.size(48.dp).alpha(0.35f),
                tint = fmOnBackgroundColor()
            )
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(text = hint, style = MaterialTheme.typography.bodySmall, color = fmSecondaryTextColor())
        }
    }
}
```
Update the call site (`:323`) to `EmptyBox(title = stringResource(R.string.fm_empty_dir), hint = stringResource(R.string.fm_empty_dir_hint))`.
- Loading spinner (`:314`): `CircularProgressIndicator(modifier = Modifier.size(36.dp))`.
- Add `fm_empty_dir_hint` to `values/strings.xml` next to `fm_empty_dir` with exact text `"Import files or create a folder to get started"`.

- [ ] **Step 5: Optional `VersionChunkBackground` plate around the list area**

In `MainContent` (`FmMainPage.kt:255+`), wrap only the list/empty content (not the app bar, bottom bar, breadcrumb or dialogs) with
`VersionChunkBackground(modifier = Modifier.fillMaxSize()) { Box(modifier = Modifier.fillMaxSize()) { EntryList(...) / EmptyBox(...) } }`
importing `android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground` (verified at `ui/screens/content/versions/layouts/VersionChunkBackground.kt:34`; signature `(modifier: Modifier = Modifier, paddingValues: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape: Shape = MaterialTheme.shapes.extraLarge, content: @Composable ColumnScope.() -> Unit)`).
(or an equivalent wrapper inside `PullToRefreshLayout` that keeps bounded height for `LazyColumn`/`LazyVerticalGrid`). If it conflicts with `PullToRefreshLayout` / `AnimatedContent` content metrics (list not scrolling, empty box clipped, pull gesture dead), **drop the wrapper** and record the drop in the commit message — the fallback is plain content, which is acceptable.

- [ ] **Step 6: Static verification (no local JDK)**

Run from `/tmp/opencode/zl-fm-visuals`:
```bash
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -rn "fmCardColor" $F --include=*.kt        # expect the same caller set as before (trash/editor/dialogs/navbars/mainpage imports unchanged; main list now uses fmItemColor)
grep -n "IconFor(" -A4 $F/ui/FmTrashScreen.kt $F/ui/dialogs/FmSearchDialog.kt $F/ui/components/FmEntryItem.kt   # trash/search show no `bare` arg; main list shows bare = true
grep -n "fm_empty_dir_hint" ZalithLauncher/src/main/res/values/strings.xml
grep -n '/\*' $F/ui/theme/FmPalette.kt $F/ui/components/FmIcons.kt $F/ui/components/FmEntryItem.kt $F/ui/FmMainPage.kt | grep -v '^.*:1:'   # no new nested-comment starts
grep -rn '<<<<<<<\|=======\|>>>>>>>' docs ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager || true   # no conflict markers
```
Expected: default chip callers untouched; only `FmEntryItem` passes `bare = true`; new string present; no conflict markers. Also manually verify brace balance of the 4 touched Kotlin files (count `{` vs `}` ignoring strings is acceptable as a smoke check; no local compile is possible — CI at Task 4 is the compile gate).

- [ ] **Step 7: Commit**

```bash
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com add -- \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/theme/FmPalette.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt \
  ZalithLauncher/src/main/res/values/strings.xml
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): Old-Zeryth card palette, bare icons and empty state" -m "Additive fmItemColor/fmOnItemColor, opt-in bare IconFor (chip default unchanged), FmEntryItem surface/padding/read-only checkbox, Old-style empty+loading states, fm_empty_dir_hint." -- <same paths>
```

---

### Task 2: FmBreadcrumb + folder-name app-bar title

**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt`
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmTitleFallback.kt`
- Create: `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmTitleFallbackTest.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt`
- Modify: `ZalithLauncher/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes:
  - `FileManagerUiState` (`viewmodel/FileManagerUiState.kt`): `currentDir: Path?` (:60), `rawList: RawList?` (:81), `folderCount: Int` (:82), `fileCount: Int` (:83), `selection: Set<String>` (:84), `multiSelect: Boolean` (:85), `canBack: Boolean` (:99, `rawList.currentDir != rawList.rootDir`).
  - `RawList` (`:103-118`): `currentDir: Path`, `rootDir: Path`, `ancestors: List<Path>` (`[root, …, parent-of-current]`; empty at root — `FileManagerLogic.buildAncestors`, `logic/FileManagerLogic.kt:484-492`).
  - VM ops: `fun navigateTo(path: Path)` (`FileManagerViewModel.kt:183`), `fun goParent(): Boolean` (:187). (There is no `migrateTo`; `navigateTo` is the navigation op.)
  - Current `FmAppBar` (`ui/components/FmAppBar.kt:60-82`): `currentPath: String, folderCount, fileCount, selectedCount, multiSelect, clipboardPresent, showHidden, onJump/onPaste/onRefresh/onImportFile/onImportDir/onBrowseExternal/onSearch, searchEnabled = true, onSortChange, sortConfig, onToggleHidden, onOpenTrash, onExit, onToggleOrientation`. Title block at :90-116 (`clickable { onJump() }`, `text = currentPath`).
  - `FmMainPage.kt:160-180` `FmAppBar(...)` call; `onJump = { updateOperation(FmOperation.Jump(uiState.currentDir?.toString() ?: "")) }`; `:203-250` Scaffold inner content (landscape Row with `FmNavRail` + `MainContent`, portrait `Box { MainContent }`).
  - `strings.xml`: `fm_jump_to`, `fm_nav_parent` exist. Task 2 adds its own new keys in Step 5 (`fm_sidebar_show`, `fm_sidebar_hide`, `fm_sidebar_root_folder`); Task 3 Step 1 skips keys already present.
- Produces:
  - `FmBreadcrumb.kt`:
    ```kotlin
    @Composable
    fun FmBreadcrumb(
        rawList: RawList?,
        canBack: Boolean,
        onNavigate: (Path) -> Unit,
        onGoParent: () -> Unit,
        modifier: Modifier = Modifier
    )
    ```
    plus pure helper `internal fun fmBreadcrumbTrail(rootDir: Path, ancestors: List<Path>, currentDir: Path): List<Path>` returning ancestors followed by `currentDir` (root first when deep; `[rootDir]` at root).
  - `FmTitleFallback.kt`: `fun fmAppBarTitle(currentDir: Path?, rootDir: Path?, rootLabel: String): String`.
  - `FmAppBar` new signature:
    ```kotlin
    @Composable
    fun FmAppBar(
        title: String,
        folderCount: Int,
        fileCount: Int,
        selectedCount: Int,
        multiSelect: Boolean,
        clipboardPresent: Boolean,
        showHidden: Boolean,
        sidebarVisible: Boolean? = null,
        onToggleSidebar: () -> Unit = {},
        onJump: () -> Unit,
        onPaste: () -> Unit,
        onRefresh: () -> Unit,
        onImportFile: () -> Unit,
        onImportDir: () -> Unit,
        onBrowseExternal: () -> Unit,
        onSearch: () -> Unit,
        searchEnabled: Boolean = true,
        onSortChange: (SortConfig) -> Unit,
        sortConfig: SortConfig,
        onToggleHidden: () -> Unit,
        onOpenTrash: () -> Unit,
        onExit: () -> Unit,
        onToggleOrientation: () -> Unit
    )
    ```
    (`currentPath` is replaced by `title`; only caller is `FmMainPage`.)

- [ ] **Step 1: Pure title helper + unit test**

Create `FmTitleFallback.kt`:
```kotlin
package android.zeryth.launcher.filemanager.ui

import java.nio.file.Path

fun fmAppBarTitle(currentDir: Path?, rootDir: Path?, rootLabel: String): String =
    currentDir?.fileName?.toString() ?: rootDir?.fileName?.toString() ?: rootLabel
```
Create `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmTitleFallbackTest.kt` (JUnit4) with four assertions: `fmAppBarTitle(Path.of("/a/b"), Path.of("/a"), "Root") == "b"`; `fmAppBarTitle(null, Path.of("/a"), "Root") == "a"`; `fmAppBarTitle(null, null, "Root") == "Root"`; `fmAppBarTitle(Path.of("/"), null, "Root") == "Root"` (root path has `fileName == null` → falls through).
Honesty note in the test file KDoc: CI currently runs only `--tests "android.zeryth.launcher.game.crashdoctor.*"` (`github/workflows/build.yml:312`), so this test is local-JDK-only unless the workflow filter is widened (not in this plan).

- [ ] **Step 2: Create `FmBreadcrumb.kt`**

Requirements, driven only by `rawList` + `canBack` (absent-safe when `rawList == null`: render nothing / `Spacer(Modifier.height(0.dp))`):
- Horizontal scroll Row (`rememberScrollState()`), `LaunchedEffect(rawList?.currentDir) { scrollState.animateScrollTo(Int.MAX_VALUE) }`.
- Leading back-step `AnimatedVisibility(visible = canBack)` with `IconButton(onClick = onGoParent)` using `ic_arrow_back` rotated 90° via `graphicsLayer { rotationZ = 90f }`, 36dp button / 18dp icon, `contentDescription = stringResource(R.string.fm_nav_parent)` (existing string).
- Root label: `rawList.rootDir.fileName?.toString() ?: stringResource(R.string.fm_sidebar_root_folder)` (resolved via helper parameter or branch in composable; value = `onNavigate(rawList.rootDir)`).
- Trail via `fmBreadcrumbTrail(rawList.rootDir, rawList.ancestors, rawList.currentDir)`: every item except the last is a `TextButton(onClick = { onNavigate(path) })`; last is plain `Text` with `fontWeight = FontWeight.SemiBold`; `" \u203A "` separators (`labelSmall`, `onSurfaceVariant` alpha 0.5f) between items. Styles: `labelMedium`, `maxLines = 1`, `softWrap = false`, contentPadding horizontal 8dp / vertical 2dp.
- No `File`, no IO; navigation is only via `onNavigate`/`onGoParent`.

- [ ] **Step 3: Reconcile `FmAppBar`**

- Replace param `currentPath: String` with `title: String`; title `Text(text = title, ...)` keeps `clickable { onJump() }`, counts row unchanged.
- Add `sidebarVisible: Boolean? = null` + `onToggleSidebar: () -> Unit = {}` (place with the other optional params before `onJump`).
- In `actions`, before the paste button: if `sidebarVisible != null`, render an `IconButton(onClick = onToggleSidebar)` with `ic_menu_open` when true / `ic_menu` when false and `contentDescription = stringResource(if (sidebarVisible) R.string.fm_sidebar_hide else R.string.fm_sidebar_show)`. (Those two strings are added in Task 3; if implementing Task 2 standalone before Task 3, add them in Task 2's strings step instead — see Step 5.) `FmAppBar` must NOT check landscape/orientation for this toggle; `null` renders nothing.

- [ ] **Step 4: Wire in `FmMainPage`**

- Compute `val rootLabel = stringResource(R.string.fm_sidebar_root_folder)` and
  `val appBarTitle = fmAppBarTitle(uiState.currentDir, uiState.rawList?.rootDir, rootLabel)`.
- `FmAppBar(title = appBarTitle, ..., onJump = { updateOperation(FmOperation.Jump(uiState.currentDir?.toString() ?: "")) }, ...)` — jump prefill unchanged.
- Render `FmBreadcrumb(rawList = uiState.rawList, canBack = uiState.canBack, onNavigate = { vm.navigateTo(it) }, onGoParent = { vm.goParent() })` directly below the app bar inside both content branches (portrait `Box` content as a `Column` above `MainContent`, landscape inside the weighted `Box` column above `MainContent`). Keep `FmNavRail`/`FmBottomBar`/`PullToRefreshLayout` untouched.
- Host `FmBottomBar` and `FmNavRail` history `back` untouched (`vm.back()`), only breadcrumb's back-step uses `vm.goParent()`.

- [ ] **Step 5: Strings**

Add to `values/strings.xml` (if not already added by Task 3): `fm_sidebar_show` = "Show sidebar", `fm_sidebar_hide` = "Hide sidebar", `fm_sidebar_root_folder` = "Root folder". No other new keys from this task.

- [ ] **Step 6: Static verification**

```bash
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -rn "FmAppBar(" $F --include=*.kt        # only FmMainPage
grep -rn "currentPath = " $F/ui/FmMainPage.kt # no leftover FmAppBar currentPath param
grep -n "goParent\|navigateTo" $F/ui/components/FmBreadcrumb.kt $F/ui/FmMainPage.kt
grep -rn "fmAppBarTitle" $F
grep -rn '<<<<<<<\|=======\|>>>>>>>' $F || true
```
Expected: both callsites compile-consistent (`title =` in FmMainPage, `title: String` in FmAppBar), breadcrumb uses only `onNavigate`/`onGoParent`, helper present in both source and test. No local compile; CI at Task 4.

- [ ] **Step 7: Commit**

```bash
git add ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmTitleFallback.kt \
  ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmTitleFallbackTest.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt \
  ZalithLauncher/src/main/res/values/strings.xml
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): breadcrumb path bar and folder-name app bar title" -m "New FmBreadcrumb bound to RawList ancestors, back-step goes to vm.goParent(), FmAppBar title switched to folder name via pure fmAppBarTitle helper, nullable sidebar toggle hook." -- <same paths>
```

---

### Task 3: Portrait Old-Zeryth sidebar (chip, sections, shortcuts, storage footer)

**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmSidebar.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt`
- Modify: `ZalithLauncher/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes:
  - `FileManagerUiState`: `currentDir: Path?` (:60), `rawList: RawList?` (:81), `clipboard: FmClipboard?` (:86), `refreshing: Boolean` (:79).
  - `FmClipboard` (`viewmodel/FmClipboard.kt`): `val sources: List<Path>`, `val isCut: Boolean`.
  - VM ops: `fun navigateTo(path: Path)` (:183), `fun requestPaste()` (:234).
  - `FmMainPage.kt:156-180` FmAppBar call (Task 2 params `sidebarVisible: Boolean?`, `onToggleSidebar`), `:203-250` content branches (`isLandscape` at `:152`).
  - From Task 2: `FmAppBar` nullable `sidebarVisible`/`onToggleSidebar`; `FmBreadcrumb` hosted above `MainContent`.
  - Existing drawables (verified present): `ic_menu`, `ic_menu_open`, `ic_folder_outlined`, `ic_extension_outlined`, `ic_folder_zip_outlined`, `ic_image_outlined`, `ic_file_copy_filled`, `ic_copy_all_outlined`, `ic_arrow_back`.
  - Existing util: `android.zeryth.launcher.utils.file.formatFileSize` (used in `FmEntryItem.kt:34`, `FmMainPage.kt` imports) — use it for footer bytes instead of adding a new formatter.
- Produces:
  - `FmSidebar.kt`:
    ```kotlin
    @Composable
    fun FmSidebar(
        uiState: FileManagerUiState,
        onNavigate: (Path) -> Unit,
        onJump: () -> Unit,
        onPaste: () -> Unit,
        modifier: Modifier = Modifier
    )
    ```
    private helpers: `CollapsibleSidebarSection(title: String, expanded: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit)`, `SidebarNavItem(icon: Int, label: String, selected: Boolean, onClick: () -> Unit)`, `SidebarStorageFooter(rootDir: Path, refreshKey: Boolean)`.
  - `strings.xml` new keys (English only): `fm_sidebar_current_folder`, `fm_sidebar_clipboard`, `fm_sidebar_section_game`, `fm_sidebar_section_content`, `fm_sidebar_section_media`, `fm_shortcut_mods`, `fm_shortcut_resourcepacks`, `fm_shortcut_screenshots`, `fm_storage_partition` (or reuse `fm_sidebar_storage` for footer).

- [ ] **Step 1: Strings**

Add to `values/strings.xml` (skip any already added in Task 2: `fm_sidebar_show`, `fm_sidebar_hide`, `fm_sidebar_root_folder`). Exact proposed English values: `fm_sidebar_current_folder`="Current folder", `fm_sidebar_clipboard`="Clipboard", `fm_sidebar_section_game`="GAME", `fm_sidebar_section_content`="CONTENT", `fm_sidebar_section_media`="MEDIA", `fm_shortcut_mods`="Mods", `fm_shortcut_resourcepacks`="Resource packs", `fm_shortcut_screenshots`="Screenshots", `fm_sidebar_storage`="Storage". Reuse for the rest: `fm_trash`/`fm_cut`/`generic_copied`/`fm_nav_parent`/existing `fm_*`.

- [ ] **Step 2: Create `FmSidebar.kt` — shell, chip, sections**

- Root of `FmSidebar` is `Column(modifier = modifier.width(SIDEBAR_WIDTH).fillMaxHeight())` with `private val SIDEBAR_WIDTH = 180.dp`; labels `maxLines = 1, overflow = TextOverflow.Ellipsis`.
- Root values: `val rootDir = uiState.rawList?.rootDir`; `val currentDir = uiState.rawList?.currentDir ?: uiState.currentDir`. If `rootDir == null`, render `Spacer(modifier.width(SIDEBAR_WIDTH))` or nothing (absent-safe first load).
- Chip card: `Card(shape = RoundedCornerShape(28.dp), elevation = CardDefaults.cardElevation(2.dp))` with `Crossfade(targetState = uiState.clipboard != null)`. Clipboard state: icon `ic_file_copy_filled` if `isCut` else `ic_copy_all_outlined`, title `fm_sidebar_clipboard`, subtitle `stringResource(if (isCut) R.string.fm_cut else R.string.generic_copied)`, tint `MaterialTheme.colorScheme.primary`, `onClick = onPaste`. No-clipboard state: `ic_folder_outlined`, title `fm_sidebar_current_folder`, subtitle `currentDir?.fileName?.toString() ?: rootDir.fileName?.toString() ?: stringResource(R.string.fm_sidebar_root_folder)`, `onClick = onJump`.
- Sections (`CollapsibleSidebarSection`, title style labelSmall letterSpacing 1sp, chevron `ic_arrow_back` rotated with `animateFloatAsState`: -90f expanded / 180f collapsed):
  - **Game** (ALWAYS renders; `gameSectionExpanded` default true): one `SidebarNavItem` icon `ic_folder_outlined`, label root folder name or `fm_sidebar_root_folder`, `selected = currentDir == rootDir`, `onClick = { onNavigate(rootDir) }`.
  - **Content** (`contentSectionExpanded` default false; renders only if `existingShortcuts` includes `"mods"` or `"resourcepacks"`): mods item (`ic_extension_outlined`, `fm_shortcut_mods`), resourcepacks item (`ic_folder_zip_outlined`, `fm_shortcut_resourcepacks`).
  - **Media** (`mediaSectionExpanded` default false; renders only if `"screenshots"` exists): screenshots item (`ic_image_outlined`, `fm_shortcut_screenshots`).
  - Shortcut existence: `val shortcutNames = listOf("mods", "resourcepacks", "screenshots")`; `var existingShortcuts by remember(rootDir) { mutableStateOf(emptySet<String>()) }`; `LaunchedEffect(rootDir) { existingShortcuts = withContext(Dispatchers.IO) { shortcutNames.filter { Files.isDirectory(rootDir.resolve(it)) }.toSet() } }`. Never create directories; sidebar body is never hidden because shortcuts are missing.
  - Shortcut `selected = currentDir != null && currentDir.normalize().toAbsolutePath().startsWith(rootDir.resolve(name).normalize().toAbsolutePath())`; click → `onNavigate(rootDir.resolve(name))`.
- `SidebarNavItem`: Row `.clip(MaterialTheme.shapes.large)`, animated bg `secondaryContainer.copy(alpha = 0.5f)` when selected, 3dp×20dp primary accent bar, 20dp icon, label bodyMedium (SemiBold when selected), vertical padding 10dp, `.combinedClickable(onClick = onClick)`.

- [ ] **Step 3: Storage footer**

`SidebarStorageFooter(rootDir: Path, refreshKey: Boolean)`:
- State: `var total by remember(rootDir) { mutableLongStateOf(1L) }`, `var free by remember(rootDir) { mutableLongStateOf(0L) }`.
- `LaunchedEffect(rootDir, refreshKey) { if (!refreshKey) withContext(Dispatchers.IO) { runCatching { StatFs(rootDir.toString()).let { s -> total = s.blockCountLong.coerceAtLeast(1L); free = s.availableBlocksLong } }.onFailure { total = 1L; free = 0L } } }` — `refreshKey` is `uiState.refreshing`, so data re-reads after each pull-to-refresh completes; **no directory walk**.
- `used = (total - free).coerceAtLeast(0L)`; progress `(used.toFloat() / total.toFloat()).coerceIn(0f, 1f)`.
- Layout: path text (`ic_folder_outlined` 11dp + tail-ellipsized rootDir path, onSurfaceVariant alpha 0.5f), row `fm_sidebar_storage` + `"${formatFileSize(used)} / ${formatFileSize(total)}"`, `LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))`. No fixed ARGB.

- [ ] **Step 4: Host sidebar in `FmMainPage`**

- Add:
  ```kotlin
  val smallPhone = LocalWindowInfo.current.containerDpSize.width < 600.dp
  var sidebarVisible by rememberSaveable { mutableStateOf(!smallPhone) }
  ```
  (plain `rememberSaveable`, no changing inputs — width changes never re-derive it; persisted across rotation/resize/process recreation).
- `FmAppBar(...)` wiring: `sidebarVisible = if (isLandscape) null else sidebarVisible`, `onToggleSidebar = { sidebarVisible = !sidebarVisible }`.
- Portrait branch: `Row(Modifier.fillMaxSize().padding(inner)) { AnimatedVisibility(visible = sidebarVisible, enter = slideInHorizontally { -it } + fadeIn(), exit = fadeOut() + slideOutHorizontally { -it }) { FmSidebar(uiState = uiState, onNavigate = { vm.navigateTo(it) }, onJump = { updateOperation(FmOperation.Jump(uiState.currentDir?.toString() ?: "")) }, onPaste = { vm.requestPaste() }, modifier = Modifier.fillMaxHeight()) }; Column(Modifier.weight(1f)) { FmBreadcrumb(...); Box(Modifier.weight(1f)) { MainContent(...) } } }`.
- Landscape branch: **unchanged** layout (`FmNavRail` + weighted `Box` with breadcrumb + `MainContent`); sidebar simply not composed there; toggle is `null`.
- Initial expanded section flags inside `FmSidebar` use `rememberSaveable`.

- [ ] **Step 5: Static verification**

```bash
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -n "LocalWindowInfo\|rememberSaveable\|smallPhone" $F/ui/FmMainPage.kt
grep -n "Dispatchers.IO\|StatFs\|walkTopDown\|listFiles" $F/ui/components/FmSidebar.kt   # IO only; no walkTopDown/listFiles
grep -n "fm_sidebar_\|fm_shortcut_" ZalithLauncher/src/main/res/values/strings.xml
grep -rn "Color(0x" $F/ui/components/FmSidebar.kt || true                                   # no hardcoded ARGB
grep -rn '<<<<<<<\|=======\|>>>>>>>' $F || true
```
Expected: `LocalWindowInfo` + `rememberSaveable` present, no tree walk/main-thread IO, new keys present only in `values/strings.xml`, no hardcoded colors. CI at Task 4.

- [ ] **Step 6: Commit**

```bash
git add ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmSidebar.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt \
  ZalithLauncher/src/main/res/values/strings.xml
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): portrait Old-Zeryth sidebar with shortcuts and storage footer" -m "180dp sidebar, clipboard/folder chip, Game section always shown, existence-gated mods/resourcepacks/screenshots via IO check, StatFs footer on Dispatchers.IO, portrait-only hosting with rememberSaveable toggle." -- <same paths>
```

---

### Task 4: Verification closure (static audits, push, Build CI, device checklist)

**Files:**
- No source changes expected. Fix-forward commits allowed on failure (never amend/force-push).

**Interfaces:**
- Consumes: all Task 1-3 outputs. Produces: pushed branch + green Build CI run.

- [ ] **Step 1: Static audits against base `168a99b3`**

```bash
cd /tmp/opencode/zl-fm-visuals
git diff --name-only 168a99b3..HEAD
git diff --check 168a99b3..HEAD                                                       # expect no whitespace errors/conflict markers
grep -rn "com.movtery" ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager || true   # expect no Old-Zeryth package leakage
grep -rn '<<<<<<<\|>>>>>>>' ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager docs || true
git diff 168a99b3..HEAD -- ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmTrashScreen.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmEditorScreen.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmSearchDialog.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmNavBars.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/viewmodel \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/logic | wc -l    # expect 0
grep -rn 'name="fm_' ZalithLauncher/src/main/res/values-*/strings.xml | grep -E 'fm_sidebar_|fm_shortcut_|fm_empty_dir_hint|fm_sidebar_storage' || true  # new keys en-only
```
Expected: changed-file list = only the files listed in Tasks 1-3 + the two docs files; trash/editor/search/viewmodel/logic diff is 0 lines; new `fm_*` keys only in `values/strings.xml`; no `com.movtery` references.

- [ ] **Step 2: Push branch (no force)**

```bash
git -C /sdcard/ZerythLauncher worktree list   # confirm /tmp/opencode/zl-fm-visuals branch still feat/filemanager-oldzeryth-visuals
cd /tmp/opencode/zl-fm-visuals && git push -u origin feat/filemanager-oldzeryth-visuals
```
No force-push, no PR creation required.

- [ ] **Step 3: Watch Build CI on the branch**

```bash
RUN=$(gh run list --branch feat/filemanager-oldzeryth-visuals --workflow build.yml --limit 1 --json databaseId -q '.[0].databaseId')
gh run watch "$RUN" --exit-status
```
Expected: `assembleRelease` (`build.yml:309`) and crashdoctor unit tests (`build.yml:312`) both green. If red, fix forward with a new commit (`fix(filemanager): ...`) and re-push; never amend/rewrite pushed history.

- [ ] **Step 4: Manual device-verify checklist (manual, not CI)**

Install the CI artifact/sideload on a device and verify:
- [ ] Portrait `<600dp` phone: sidebar collapsed on first open; toggle opens/closes with slide; `>=600dp`/tablet opens expanded; rotate to landscape and back → sidebar hidden in landscape, toggle gone, previous toggle restored in portrait.
- [ ] Dark and light themes: `fmItemColor()` cards, bare 32dp icons, sidebar chip and storage footer legible; trash/editor/search look unchanged.
- [ ] Multi-select: checkboxes appear, tapping row or checkbox toggles exactly once, swipe-range-select still tints/raises rows, bulk actions dialog reachable.
- [ ] Single-item click/long-press menu, rename/create/delete, compress/extract/share still work.
- [ ] Breadcrumb: root has no back button; deep path shows ancestor buttons; tapping ancestor navigates; back-step does go-parent (not history); auto-scrolls right; app-bar title shows folder name + counts; title tap opens jump dialog with current path prefilled.
- [ ] Sidebar shortcuts: on a game-home launch `mods`/`resourcepacks`/`screenshots` appear only if present; on a logs-`rootDir` launch they are hidden and Game section still renders; selected highlight follows navigation/back/forward/search hit.
- [ ] Sidebar clipboard chip appears after copy/cut with the right label and paste flow works.
- [ ] Storage footer shows used/total + progress, no initial jank; no crash on restricted root.
- [ ] Empty folder shows icon + "Empty directory" + "Import files or create a folder to get started".
- [ ] Pull-to-refresh works with sidebar open and updates footer; edge-back gesture still works.

- [ ] **Step 5: Record results**

Post the CI run URL + device checklist outcome in the task report. If a new pure helper test was added, report that CI only runs crashdoctor-filtered tests (`build.yml:312`) so `FmTitleFallbackTest` needs a workflow filter change to run in CI (not done here).
