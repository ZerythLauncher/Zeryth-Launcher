# Design: Old-Zeryth file-manager visual port (Phase 1 = hybrid milestone)

Date: 2026-12-25 · Branch: `feat/filemanager-oldzeryth-visuals` · Status: approved approach ("Hybrid first, then full")
Base: `origin/Zeryth-Main` @ `168a99b3a49ac6f22b08aef1703809ffe14a7396`
Reference: `origin/Old-Zeryth` — `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/BuiltInFileManager.kt` (1650 lines)

## 1. Intent

Port the Old-Zeryth built-in file-manager **visual layer** — layout chrome (sidebar,
breadcrumb, app-bar reconciliation, empty/loading states), card styling and icon
treatment — onto the current Zeryth-Main file manager, **keeping every current
feature intact**:

- NIO `Path` browsing + `AccessScope` sandbox (`logic/AccessScope.kt:29`), IO-dispatcher listing
- `FileManagerViewModel` / `FileManagerUiState` single source of truth
- Trash, text editor, compress/extract/share, import via SAF, jump-to-path
- Landscape adaptive grid + nav rail, swipe-range-select, pull-to-refresh
- Recursive search, MMKV `FmConfig`, locate-highlight, back/forward history

This is a **visual-layer port only**. Every Old-Zeryth visual element is re-bound to
`FileManagerUiState` / `FileManagerViewModel` methods. No Old-Zeryth `remember { File(...) }`
blocks, `listFiles()` calls, or main-thread file walks are copied — Old-Zeryth's own
`BuiltInFileManager.kt:223-250` lists files on `Dispatchers.IO` per directory into local
state, and its mutations (`renameTo`, `copyRecursively`, `walkTopDown`) are main-thread /
naive; none of that comes across.

## 2. Approved approach and alternatives

User-approved direction: **"Hybrid first, then full."**

Phase 1 (this milestone) is a hybrid: the highest-impact Old-Zeryth visuals (card/item
restyle, empty state, breadcrumb, sidebar) are delivered now, re-bound to the current VM.
Phase 2 ports the remaining dense Old-Zeryth action chrome after Phase 1 has shipped and
been device-verified.

Alternatives considered:

1. **Full faithful 23-item port in one pass** — rejected for now: too large a diff on
   shared components in a single pass, harder to device-verify without a local JDK; kept
   as Phase 2.
2. **Wholesale replace FM UI with Old-Zeryth code** — rejected: loses current features
   (trash, editor, compress/extract/share, swipe-range-select, recursive search,
   pull-to-refresh, landscape grid, MMKV config), and reintroduces `java.io.File` +
   main-thread listing against `AccessScope`.
3. **Reduced cards-only** — rejected: cards alone without sidebar/breadcrumb leaves the
   Old-Zeryth "shell" identity unrealized; breadcrumb + sidebar are the visible signature
   of the Old-Zeryth layout.
4. **Hybrid first, then full (chosen)** — Phase 1 now; explicit deferred list in §4.

### Phase 2 deferred items (explicit)

- Dense `CardTitleLayout` action row (cut/copy/delete/rename/info/select-all/deselect in
  selection mode, sort + inline search + selection-mode entry + paste-here + new
  folder/file/import/refresh in normal mode) — Old `BuiltInFileManager.kt:470-680`.
- Inline search field in the main list (replaces/appends to the dialog-based search).
  The current recursive-search dialog flow (`showSearchDialog()`) stays fully functional
  in Phase 1.
- 1-column dropdown menu formalisation (dense Old-Zeryth item menu shape) vs current
  mixed row/column `FmEntryMenu` (`FmEntryItem.kt:243-302`).
- Trailing info / more `IconButton`s on card rows (Old `BuiltInFileManager.kt:1458+`),
  replacing/duplicating the long-press menu entry point.
- Global bare-icon swap in trash and search-result rows (`FmTrashScreen.kt:441`,
  `FmSearchDialog.kt:258` still use the chip variant in Phase 1).
- Subtitle date-drop decision: Old shows only folder/size as subtitle
  (`BuiltInFileManager.kt:1438-1450`); current shows size + modified date
  (`FmEntryItem.kt:203-232`). Phase 1 keeps date; dropping it is deferred.
- Landscape sidebar-vs-nav-rail revisit: Phase 1 keeps `FmNavRail` in landscape and hides
  the sidebar there; whether landscape should show a rail-aware sidebar is deferred.
- `FmClipboardPreviewDialog` (clear-clipboard UX) — deferred; see §5 and §6/Batch 3.

## 3. Approved defaults (verbatim user decisions)

- **Sidebar portrait-only**; collapsed by default on small phones (`< 600dp`); hidden in
  landscape (the existing `FmNavRail` stays). On tablets (`>= 600dp`) portrait, sidebar
  expanded by default.
- **Breadcrumb owns the path.** `FmAppBar` title drops the full path text but keeps the
  folder name / counts; its title click still opens `FmJumpDialog`.
- **Cards use the Old-Zeryth `itemColor()` surface**: add **additive**
  `fmItemColor()` / `fmOnItemColor()` in `FmPalette.kt`; `fmCardColor()` remains unchanged
  for trash / editor / search / nav bars.
- **16dp horizontal / 12dp vertical** card content padding (Old `FileItemLayout`,
  `BuiltInFileManager.kt:1424`). Current is 12dp / 10dp (`FmEntryItem.kt:137`).
- **Bare 32dp icons in the MAIN list only**; the chip variant stays untouched for
  trash/search.
- **Selection hybrid**: checkbox appears in multi-select mode **plus** the existing row
  tint is retained for swipe-drag feedback.
- **Strings**: reuse existing `fm_*` strings; add new `fm_*` English strings only where
  genuinely missing, following the existing naming/locale pattern (English in
  `values/strings.xml`; translations are added separately, same as the existing 151 `fm_*`
  strings which exist in `values`, `values-in`, `values-pt-rBR`, `values-zh-rCN`,
  `values-zh-rTW`).
- **Dark + light both supported.**
- **No new dependencies.**
- **Package**: `android.zeryth.launcher` (all FM files live under
  `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/`).

## 4. Phase 1 scope

In scope:

1. Palette tokens: additive `fmItemColor()` / `fmOnItemColor()` in `FmPalette.kt`.
2. `FmEntryItem` card restyle: `fmItemColor()` surface, 16/12dp padding, bare 32dp main-list
   icon, multi-select checkbox branch, keep existing selection tint + swipe state + keep
   size/date subtitle.
3. Empty / loading states: Old-Zeryth-style empty box (folder icon + title + hint) and
   loading spinner sizing; optional `VersionChunkBackground` plate if low-risk (call below).
4. `FmBreadcrumb`: new component rendering `rootDir ▸ segment ▸ … ▸ current`, back-step
   button, auto-scroll to end; tap segment → `vm.navigateTo(...)`.
5. `FmAppBar` reconciliation: title becomes current folder name + counts only; title click
   still `onJump`; add sidebar toggle icon button (portrait only); keep all existing
   actions (paste, orientation, overflow menu).
6. `FmSidebar`: new component in `FmMainPage` (portrait only) with:
   - top chip card showing current folder or clipboard state (from `uiState.clipboard`)
   - collapsible sections: Game root + shortcuts (mods / resourcepacks / screenshots when
     they resolve inside `rootDir` and exist) — see §5 shortcut rule
   - storage footer (StatFs partition summary) — see §5 storage source
   - sidebar toggle + slide in/out animation.
7. New `fm_*` English strings for sidebar sections, shortcuts, clipboard chip, storage
   footer, empty-state hint where missing.
8. Device-verify checklist in §8.

Explicitly out of scope (Phase 2): full `CardTitleLayout` action row, inline search,
1-column menu, trailing info/more buttons, global bare-icon swap in trash/search,
subtitle date-drop, landscape sidebar-vs-rail, clipboard preview/clear dialog.

### Flagged in-doc calls

- **`VersionChunkBackground` plate in Batch 1**: **YES, low-risk, include as a slim
  pass-through.** `VersionChunkBackground` is already in current tree
  (`ui/screens/content/versions/layouts/VersionChunkBackground.kt:34`) and is a thin
  `BackgroundCard` + padded `Column`. Use it only as the container plate around the
  breadcrumb/list content in portrait if it composes cleanly with `Scaffold` padding;
  fall back to plain content if it clashes with the existing `PullToRefreshLayout` /
  edge-to-edge layout. Decision recorded at Batch 1 review.
- **`FmClipboardPreviewDialog` in Batch 3**: **NO — defer to Phase 2.** There is no
  `clearClipboard()` VM API today (only `FmStateStore` internal write,
  `FmStateStore.kt:131`, and `PasteController.requestPaste()`,
  `PasteController.kt:45`). Batch 3 shows clipboard state in the sidebar chip; tapping the
  chip invokes the existing `vm.requestPaste()` flow (with existing conflict dialogs), so
  no new VM mutation is needed in Phase 1. A preview/clear dialog would add new VM API
  and belongs in Phase 2.

## 5. Verified grounding facts (inspected in worktree @ 168a99b3)

### 5.1 State and VM surface

- `RawList` (`viewmodel/FileManagerUiState.kt:103-118`) carries `currentDir: Path` (:104),
  `rootDir: Path` (:105), `ancestors: List<Path>` (:106), `entries`, `hasSubdirectory`,
  `writable`. `FileManagerUiState` exposes `currentDir` (:60), `rawList` (:81),
  `folderCount` (:82), `fileCount` (:83), `selection: Set<String>` (:84),
  `multiSelect` (:85), `clipboard: FmClipboard?` (:86), `sortConfig` (:87),
  `showHidden` (:88), `refreshing` (:79), and `canBack` (`rawList.currentDir != rootDir`,
  :99).
- `ancestors` is built by `FileManagerLogic.buildAncestors(root, current)`
  (`logic/FileManagerLogic.kt:484-492`): empty at root; otherwise `[root, root/seg1, …,
  parent-of-current]` — root included, current excluded. **So breadcrumb can be derived
  purely from `rawList.ancestors + rawList.currentDir`** with no file-system access:
  segments = root label + relative path segments, each ancestor is its own clickable
  target, current is the trailing bold label.
- VM ops used by Phase 1 visuals (all already public, no VM changes expected):
  `navigateTo(path)` (:183), `enterDirectory(entry)` (:184), `back()` (:185),
  `forward()` (:186), `goParent()` (:187), `submitJump(targetInput)` (:188),
  `setSortConfig(...)` (:190), `toggleSelection(entry)` (:194),
  `swipeRangeSelect(entry)` (:195), `selectAll()` (:196), `clearSelection()` (:197),
  `showSearchDialog()` (:222), `requestPaste()` (:234), `refresh()` (:180),
  `stageSingleDelete(entry)` (:298), `deleteSelected(toTrash)` (:300),
  `submitCreate(...)` (:302), `submitRename(...)` (:303), `compressEntry`, `showExtract`,
  `showShare`, `copyEntry`, `cutEntry`. All referenced by the existing `FmMainPage`
  (`ui/FmMainPage.kt:160-181`, `418-438`).

### 5.2 `rootDir` per launcher caller — SHORTCUT QUESTION

`FileManagerLauncher.launch(context, rootPath, currentPath, logsDir)`
(`FileManagerLauncher.kt:48-64`) passes `EXTRA_ROOT_PATH` (:32, :59). Actual callers:

| Caller | `rootPath` (= `AccessScope.root` → `RawList.rootDir`) | `currentPath` |
|---|---|---|
| `MainActivity.kt:322-327` (event `OpenFileManager`) | forwarded `event.rootPath` | `event.currentPath` |
| `MainScreen.kt:212-217` → event | `PathManager.DIR_FILES_EXTERNAL` = `context.getExternalFilesDir(null)` (`path/PathManager.kt:117-118`) | null (root) |
| `RustHubContent.kt:897-901` | `PathManager.getLauncherLogsDir(context)` = `DIR_FILES_EXTERNAL/logs` (`path/PathManager.kt:130-132`) | same logs dir |
| `RustModStoreContent.kt:602-611` (event and direct overlay path) | `gameHome.absolutePath` (`game/path/GamePathHome.kt:26` → `GamePathManager.currentPath.value`) | `importDir` |
| `NoteWeaverViewModel.kt:172-177` | `PathManager.DIR_FILES_EXTERNAL` | `libraryDirectory` |

Consequences for the Old-Zeryth sidebar:

- Old-Zeryth's sidebar assumed a single root = `getGameHome()` and three child folders
  `mods`, `resourcepacks`, `screenshots` (`BuiltInFileManager.kt:203-218`, `387-450`).
- In Zeryth-Main, **`rootDir` is not always game home**: it may be app external files,
  the logs folder, or game home depending on entry point. And `AccessScope` hard-confines
  all navigation to `rootAbs` (`logic/AccessScope.kt:40-61`, `FileManagerLogic.kt:91-96`,
  `:152-158` `resolveInitialCurrent`), so a shortcut outside `rootDir` would be rejected.
- **Chosen shortcut rule (Phase 1):** candidate shortcut paths are the Old trio resolved
  relative to the *game home* only when that path is inside the current `rootDir`:

  ```
  root = rawList.rootDir
  candidates = ["mods", "resourcepacks", "screenshots"]
      .map { root.resolve(it).normalize() }        // direct children of rootDir
  show candidate only if Files.isDirectory(candidate)   (checked off main thread)
  ```

  Because `rootDir` may be logs/`DIR_FILES_EXTERNAL`, shortcuts are rooted at `rootDir`
  (not blindly at `getGameHome()`); on a game-home launch they coincide with the Old
  trio, on other launches non-existent children are simply hidden. The section is hidden
  when no shortcut is visible. **Existence checks and the list live off the main thread**
  (one `withContext(Dispatchers.IO)` in a `LaunchedEffect(rootDir)`, no per-recomposition
  walk). Empty directories are not auto-created in Phase 1 (Old created them via
  `mkdirs()`; current FM keeps root contents VM-driven — creating is Phase 2 at most).
  Shortcut click → `vm.navigateTo(candidate)` (validated against scope by VM).
- **Selected state** for sidebar items: compute from `rawList.currentDir` via path prefix
  check against each candidate (pure, no IO), mirroring Old's `inModsSubtree`
  (`BuiltInFileManager.kt:203-218`).

### 5.3 Storage footer data source — StatFs, not StorageUtils

- Inspected `utils/StorageUtils.kt`: it only has storage **permission** helpers
  (`checkStoragePermissions`, `hasStoragePermissions`, `getPermissionSettingsAndroid11AndAbove`)
  and `getExternalSDCardPaths` (:190+). **No free/used space API.**
- Repo-wide grep: no existing `StatFs` usage in the codebase; Old-Zeryth used
  `rootDirectory.totalSpace` / `usableSpace` (`BuiltInFileManager.kt:1301-1307`), i.e.
  `File.totalSpace/usableSpace` which are backed by `StatFs` on Android.
- **Chosen approach (Phase 1):** use `android.os.StatFs(rootDir.toString())` (or
  `rootDir.toFile().totalSpace/usableSpace` — prefer `StatFs` explicitly) **inside
  `withContext(Dispatchers.IO)`**, keyed on `rootDir` and refreshed on pull-to-refresh;
  state held in `remember(rootDir)`-scoped `mutableLongStateOf`s (or a small
  `produceState`). **No `walkTopDown()` / recursive size of the root** (Old's game-dir
  size scan `BuiltInFileManager.kt:1301` is explicitly NOT ported: on real game
  homes it is a deep tree walk and violates the main-thread/no-tree-walk rule). Footer
  shows only: root path (tail-ellipsized), partition used/total, progress bar. Optionally
  omitting the "game data size" row entirely in Phase 1 is acceptable; if desired it must
  be a scope-local lazy count, deferred to Phase 2.
- Footer must tolerate failures (`runCatching` with `total = 1L`, `free = 0L`,
  matching Old's defensive defaults) and never block first frame.

### 5.4 FmIcons API and bare-icon feasibility

- `FmIcons.IconFor(name, isDirectory, modifier)` (`ui/components/FmIcons.kt:81-102`) is a
  `@Composable` that renders a 40dp circular chip (`.size(40.dp)` :90, `.clip(CircleShape)`
  :91) with a 24dp tinted glyph, colors from private enum `FmFileIcon` (:36-72) with
  dark/light swap via `MaterialTheme.colorScheme.background.luminance() < 0.5f` (:86).
- Callers: `FmEntryItem.kt:140` (main list), `FmTrashScreen.kt:441`, and
  `FmSearchDialog.kt:258`.
- **Feasible without touching trash/search:** add an **additive opt-in parameter** to
  `IconFor` (e.g. `bare: Boolean = false` or a `style: FmIconStyle = FmIconStyle.Chip`
  enum), defaulting to the current chip. Main list passes `bare = true`: renders a 32dp
  `Icon` with `tint = fmOnItemColor()` (or `LocalContentColor`) and no circle background,
  using the same `FmFileIcon.of(name)` glyph selection. The private enum's glyph set is
  reusable directly inside `FmIcons.kt`; trash/search keep the default and are untouched.
  Exact Old glyph mapping is in `BuiltInFileManager.kt:1622-1650` (`getFileIcon`); the
  current enum already covers directory/archive/jar/apk/code/text/image/audio/video/unknown,
  so no new drawables are needed for the main list.

### 5.5 FmEntryItem selection / tint / swipe states

- Current `FmEntryItem` (`ui/components/FmEntryItem.kt`):
  - `swipeState = rememberFmSwipeTriggerState()` (:86); `isDragging` is a property of that
    state (`ui/components/FmSwipeTrigger.kt:53`, set :80/:94/:100) and drives `zIndex`
    (:102) and `shadowElevation = 6.dp * swipeState.dragFraction` (:112).
  - Selection tint: `selectionColor = fmSelectionColor()` (:87), animated
    `bg = if (selected || highlighted) selectionColor else transparent` (:88-96) applied
    as `.background(bg)` on the Row (:118-120 region).
  - Card: `Surface(color = fmCardColor())` (:100, :111); padding 12dp/10dp (:137).
  - `combinedClickable` (:118): in multi-select, click = `onClick()` → VM toggle; in
    normal mode file click/long-click opens the per-item `FmEntryMenu`, directory click
    enters (:121-133).
  - **There is no checkbox anywhere today**, and no separate UI-observable "swipe drag"
    flag beyond `swipeState.isDragging` (which is local to `FmEntryItem`/swipe state and
    true only while dragging).
- **Where the checkbox branch goes:** inside the card `Row`, before the icon, gated by
  `AnimatedVisibility(visible = multiSelect)` exactly like Old
  (`BuiltInFileManager.kt:1432-1443`), with `checked = selected` and
  `onCheckedChange = { onClick() }` (reuse existing toggle callback; do not add new VM
  API). Keep the existing `bg` tint on the Row for `selected || highlighted` so
  swipe-drag feedback and locate highlight are unchanged. The "hybrid" selection state is
  therefore: multi-select → checkbox + tint; swipe-drag → tint/`shadowElevation`/`zIndex`
  unchanged; locate-highlight → tint unchanged. No attempt to distinguish "swipe-drag
  selected" vs "tap selected" (no such state exists, and none is needed).

### 5.6 FmAppBar wiring

- Current `FmAppBar` (`ui/components/FmAppBar.kt:60-83`) params: `currentPath`,
  `folderCount`, `fileCount`, `selectedCount`, `multiSelect`, `clipboardPresent`,
  `showHidden`, callbacks (`onJump`, `onPaste`, `onRefresh`, `onImportFile`, `onImportDir`,
  `onBrowseExternal`, `onSearch`, `onSortChange`, `onToggleHidden`, `onOpenTrash`,
  `onExit`, `onToggleOrientation`), `searchEnabled`, `sortConfig`.
- Title: `Column.clickable { onJump() }` (:90-93) showing `currentPath` (:95) + counts
  (`fm_count_folders` / `fm_count_files` / `fm_count_selected`, :103-116).
- Actions (:115-140): paste (when `clipboardPresent`, :116), orientation toggle (:124),
  overflow (`ic_more_vert`, :137) whose `DropdownMenu` (:147-299) holds refresh, import
  file/dir, browse external, search, sort submenu, show hidden, trash, exit.
- **Phase 1 change:** title text becomes the folder basename (derived from
  `rawList.currentDir` / `currentDir`; root shows the root folder name or a localized
  root label); counts row unchanged; click still calls `onJump()`. Add optional
  `sidebarVisible: Boolean?` + `onToggleSidebar: () -> Unit` (null = no toggle, e.g.
  landscape) placed before the existing actions; icon `ic_menu` / `ic_menu_open`
  (both drawables exist, see §5.8) with proper `contentDescription` strings.

### 5.7 Empty / loading states

- Current `EmptyBox` (`ui/FmMainPage.kt:790-801`): centered `Text` only, fed
  `stringResource(R.string.fm_empty_dir)` at :323. Loading is a bare
  `CircularProgressIndicator()` at :314 — Old used a 36dp spinner
  (`BuiltInFileManager.kt:839`) and an empty state with 48dp `ic_folder_outlined` icon +
  title + hint (`:831-843`).
- Available `fm_*` strings for empty state: only `fm_empty_dir` ("Empty directory"), plus
  `fm_search_empty` (search results) and generic `generic_no_matching_items`. **Missing**
  Old labels: import-files hint / try-different-search hint → add `fm_empty_dir_hint`
  (single en string; keep it optional in the empty box).
- No loading-specific new string needed (spinner has no text).

### 5.8 Strings and drawable parity

- `values/strings.xml` has 151 `fm_*` entries; translations exist in `values-zh-rCN`,
  `values-zh-rTW`, `values-pt-rBR`, `values-in` (151 each), partial in `values-ar` (8),
  `values-es` (13), `values-vi` (63). Pattern to follow: add new `fm_*` to
  `values/strings.xml` only (English), leaving locale files to the normal translation pass.
- **New `fm_*` strings genuinely missing (proposed, Batch 1/3):**
  `fm_sidebar_current_folder`, `fm_sidebar_clipboard`, `fm_sidebar_show`, `fm_sidebar_hide`,
  `fm_sidebar_section_game`, `fm_sidebar_section_content`, `fm_sidebar_section_media`,
  `fm_shortcut_mods`, `fm_shortcut_resourcepacks`, `fm_shortcut_screenshots`,
  `fm_sidebar_storage`, `fm_sidebar_root_folder`, `fm_empty_dir_hint`,
  `fm_clipboard_item_count` (if used; otherwise reuse `fm_count_selected` /
  `generic_copied`). Reuse existing: `generic_edit`/`generic_copy`/`generic_paste`/
  `fm_cut`/`fm_trash`/`fm_jump_to`/`fm_count_folders`/`fm_count_files`/`fm_count_selected`
  /`generic_more`/`generic_search`/`fm_select_all`/`fm_clear_selection`.
- **Drawable parity verified:** every `R.drawable.*` referenced in the 1650-line Old
  `BuiltInFileManager.kt` (25 unique names) exists in current
  `ZalithLauncher/src/main/res/drawable/`. Spot-checked: `ic_folder_outlined.xml`,
  `ic_extension_outlined.xml`, `ic_folder_zip_outlined.xml`, `ic_image_outlined.xml`,
  `ic_menu.xml`, `ic_menu_open.xml`, `ic_close.xml`, `ic_select_all.xml`,
  `ic_deselect.xml`, `ic_sort.xml`, `ic_arrow_back.xml`, `ic_info_outlined.xml`,
  `ic_edit_outlined.xml`, `ic_delete_outlined.xml`, `ic_copy_all_outlined.xml`,
  `ic_file_copy_filled.xml`, `ic_article_outlined.xml`, `ic_upload.xml`,
  `ic_refresh.xml`, `ic_arrow_drop_down_rounded.xml` — all present. No new drawables
  required for Phase 1.

### 5.9 Existing FM unit tests

- **None.** `find ZalithLauncher/src/test -iname '*fm*' -o -iname '*filemanager*'` returns
  nothing (96 test files total, none FM-related). If Batch 2 extracts pure breadcrumb
  segment-building logic (e.g. `FmBreadcrumbModel.build(rootDir, currentDir, ancestors)`
  returning ordered `(label, path)` pairs without Compose/IO), add a small pure unit test
  under `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/` so CI's
  `testDebugUnitTest` covers it.

### 5.10 Layout / breakpoint mechanism

- FM activity: `FileManagerActivity.kt:89-98` wraps `FileManagerRootScreen` in
  `ZalithLauncherTheme` (light+dark from settings), and `FileManagerRootScreen.kt:157-161`
  supplies `fmBackgroundColor()` surface. Landscape detection in FM UI uses
  `LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE`
  (`FmMainPage.kt:152`, `:369`; `FmAppBar.kt:124+`).
- **Breakpoint pick: `LocalWindowInfo.current.containerDpSize.width < 600.dp`.** This is
  already the established pattern nearby:
  `ui/screens/content/account/WardrobeSkinEditorDialog.kt:92`
  (`LocalWindowInfo.current.containerDpSize.width < 600.dp`), and `LocalWindowInfo` is
  used in `Dialogs.kt:83`, `MouseLayout.kt:138`, `_Algorithm.kt:34`. Do **not** add
  `material3-window-size-class` (no new deps, and it isn't used in the repo). Use the same
  `LocalWindowInfo` check inside `FmMainPage` to choose default sidebar state
  (`rememberSaveable { mutableStateOf(!smallPhone) }`) and in `FmAppBar` only if needed.
- `ZalithLauncherTheme` / `fmItemColor` note: current `ui/theme/Palette.kt:64-73`
  `itemColor(influencedByBackground: Boolean = true, isDark: Boolean = isLauncherInDarkTheme())`
  already exists and uses `influencedByBackgroundColor` (which applies launcher background
  opacity, `ui/components/Colors.kt:42-51`). The FM is a standalone activity with a solid
  `fmBackgroundColor()` surface and no launcher background image, so **`fmPalette`'s new
  `fmItemColor()` must NOT use background-opacity influence**: define in
  `filemanager/ui/theme/FmPalette.kt`:

  ```kotlin
  @Composable fun fmItemColor(): Color =
      if (isLauncherInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant
      else MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)
  @Composable fun fmOnItemColor(): Color = MaterialTheme.colorScheme.onSurface
  ```

  (formula identical to `Palette.kt:itemColor` minus `influencedByBackgroundColor`, so
  cards stay opaque over the FM scaffold in both themes). `fmCardColor()` stays
  `surfaceBright` (`FmPalette.kt:33`) for trash/editor/search/nav-bars.

### 5.11 Card geometry that stays

- `FmCardPosition` (`ui/components/FmCardPosition.kt:24-78`) + `rememberFmCardShape`
  (`:87-99`, outer 28dp / inner 4dp) drive grouped card corners in both list and grid.
  Phase 1 keeps grouped cards (`LazyColumn` spacing 2dp at `FmMainPage.kt:465-466`;
  grid spacing 2dp at :448-456); Old used 12dp-spaced standalone `shapes.large` cards
  (`BuiltInFileManager.kt:868`, `:1417`). Restyling to standalone 12dp cards is a
  Phase 2 decision — Phase 1 keeps `FmCardPosition` geometry but swaps surface color and
  padding. (Recorded so implementers do not accidentally delete `FmCardPosition`.)

## 6. Batch sequencing (implementation)

### Batch 1 — palette tokens + card restyle + states

Goal: Old-Zeryth item/card look on the current list with zero behavior change.

Files touched:
- `filemanager/ui/theme/FmPalette.kt` — add `fmItemColor()`, `fmOnItemColor()` (+ import
  `isLauncherInDarkTheme`, `surfaceColorAtElevation`).
- `filemanager/ui/components/FmIcons.kt` — additive `bare` variant of `IconFor`
  (default chip unchanged).
- `filemanager/ui/components/FmEntryItem.kt` — `Surface(color = fmItemColor(),
  contentColor = fmOnItemColor())`, `padding(horizontal = 16.dp, vertical = 12.dp)`, bare
  32dp icon (main list), `AnimatedVisibility(multiSelect)` checkbox bound to
  `selected` / `onClick`, keep selection `bg` tint, swipe state, subtitle size+date.
- `filemanager/ui/FmMainPage.kt` — empty state (`EmptyBox` icon + `fm_empty_dir` +
  `fm_empty_dir_hint`), 36dp loading spinner, optional `VersionChunkBackground` plate
  (low-risk pass-through around content; fallback plain).
- `res/values/strings.xml` — `fm_empty_dir_hint` (+ any Batch 3 strings added here).

Acceptance:
- Main list rows use `fmItemColor()` in dark and light; trash/search rows unchanged
  (still `fmCardColor()` + chip icons) — verified by grep for `fmCardColor` callers and
  `IconFor` default.
- Multi-select shows checkboxes and toggling via checkbox/row both go through
  `vm.toggleSelection`; swipe-range-select still works and shows tint/drag elevation.
- Empty folder shows Old-style empty state; loading shows 36dp spinner.
- No compile-time callers broken (`IconFor` default parameter; `FmEntryItem` signature
  unchanged or new params defaulted).

### Batch 2 — FmBreadcrumb + FmAppBar reconciliation

Goal: breadcrumb owns the path; app bar title is folder name + counts; jump still works.

Files touched:
- new `filemanager/ui/components/FmBreadcrumb.kt` — horizontal scroll Row with root label
  button, `›` separators, intermediate ancestor `TextButton`s → `vm.navigateTo(path)`,
  last segment bold (non-clickable), animated back-up icon button when
  `uiState.canBack` (i.e. current != root), `LaunchedEffect(currentDir)` scroll to
  end. Data from `rawList.ancestors` + `rawList.currentDir` (no IO). Optional pure helper
  `buildBreadcrumb(root, ancestors, current)` for unit testing.
- `filemanager/ui/components/FmAppBar.kt` — replace `currentPath` title text with folder
  name; add sidebar toggle params (`sidebarVisible`, `onToggleSidebar`, nullable for
  landscape); keep `onJump` on title click and all existing actions/menu.
- `filemanager/ui/FmMainPage.kt` — render `FmBreadcrumb` above `MainContent` (portrait and
  landscape), pass folder name + toggle to `FmAppBar`.
- optional `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmBreadcrumbTest.kt`
  if pure helper extracted.
- `res/values/strings.xml` — sidebar toggle/root-label strings.

Acceptance:
- At root: no back-up button; only root label + bold current segment (or root label bold).
- Tapping any ancestor segment navigates via `vm.navigateTo` and list refreshes; matches
  `rawList.ancestors`.
- App bar title no longer shows full path; click opens `FmJumpDialog`; counts still
  update; overflow menu unchanged.
- Works in portrait and landscape; breadcrumb auto-scrolls to current on deep paths.

### Batch 3 — FmSidebar + toggle + clipboard chip + storage footer

Goal: Old-Zeryth sidebar shell, portrait-only, bound to VM state.

Files touched:
- new `filemanager/ui/components/FmSidebar.kt` — `CollapsibleSidebarSection`,
  `SidebarNavItem` (selection accent bar + secondaryContainer bg), top chip card
  (current-folder state via `uiState.currentDir`; clipboard state via `uiState.clipboard`
  → `FmClipboard.sources`/`isCut`; chip click when clipboard present → `vm.requestPaste()`,
  else → `onJump`/jump dialog), sections:
  - Game section: root item → `vm.navigateTo(rootDir)`, selected when `currentDir == rootDir`.
  - Content/Media sections: shortcut candidates from §5.2 (off-main-thread existence check
    in `LaunchedEffect(rootDir)`; hidden if none exist; selected by path prefix vs
    `currentDir`; click → `vm.navigateTo`).
  - Storage footer: `StatFs(rootDir)` on `Dispatchers.IO` (§5.3), refreshed on
    `rootDir`/pull-to-refresh, no tree walk.
- `filemanager/ui/FmMainPage.kt` — sidebar state
  `rememberSaveable { mutableStateOf(!smallPhone) }` with
  `LocalWindowInfo.current.containerDpSize.width < 600.dp`; `AnimatedVisibility` slide
  + fade in portrait when sidebar visible; hidden entirely in landscape (`FmNavRail`
  untouched); sidebar toggle passed to `FmAppBar`.
- `res/values/strings.xml` — sidebar strings (§5.8).
- **Not included:** `FmClipboardPreviewDialog` (deferred, §4/§6 call above).

Acceptance:
- Portrait: sidebar collapsed by default on `<600dp` width, expanded by default on
  `>=600dp`; toggle button in app bar shows/hides it with animation; state survives
  rotation/process recreation via `rememberSaveable` where appropriate.
- Landscape: no sidebar, `FmNavRail` behaves exactly as before.
- Sidebar root item and existing shortcut folders navigate correctly; shortcuts that
  don't exist or are outside `rootDir` are not shown; selected highlight tracks
  `currentDir` (including after search-hit navigation/back/forward).
- Chip shows clipboard label when `uiState.clipboard != null`, tap invokes paste flow;
  cut-vs-copy icon reflects `clipboard.isCut`.
- Storage footer shows partition used/total + progress bar, computed off main thread,
  never crashes if `StatFs` throws.
- All new icon buttons have content descriptions from `fm_*`/`generic_*` strings.

## 7. Risks and mitigations

1. **Shared card/palette ripple to trash/editor/search.** `fmCardColor` is used by
   `FmTrashScreen.kt:419,786`, `FmEditorScreen.kt:671`, `FmDialogs.kt:101`, `FmNavBars.kt:63`;
   `FmIcons.IconFor` is used by `FmTrashScreen.kt:441` and `FmSearchDialog.kt:258`.
   *Mitigation:* additive-only rule — new `fmItemColor`/`fmOnItemColor` and opt-in bare
   icon flag; never change `fmCardColor`, `fmSelectionColor`, `IconFor` defaults.
2. **`<600dp` breakpoint source divergence.** Repo mixes `LocalConfiguration` orientation
   checks (FM uses it) with `LocalWindowInfo` width checks. *Mitigation:* pick
   `LocalWindowInfo.current.containerDpSize.width < 600.dp` alone (grounded in
   `WardrobeSkinEditorDialog.kt:92`), do not introduce `WindowWidthSizeClass` dependency.
3. **Accessibility.** New sidebar items/toggle/chip/icon buttons must carry meaningful
   `contentDescription` or `semantics`; Old-Zeryth passes `contentDescription = null` on
   several icons (e.g. `BuiltInFileManager.kt:328`, `848`). *Mitigation:* add new
   `fm_*` labels and set content descriptions on all interactive controls; decorative
   icons may stay null.
4. **Storage footer recomposition / main-thread IO.** Old did `walkTopDown()` +
   `totalSpace` in `LaunchedEffect` (`BuiltInFileManager.kt:1301-1307`). *Mitigation:*
   `StatFs` only, on `Dispatchers.IO`, `produceState`/mutableLongState keyed on rootDir,
   no tree walk; optionally refresh on pull-to-refresh.
5. **Dark-mode token correctness.** `isLauncherInDarkTheme()` follows launcher DarkMode
   setting (`setting/enums/DarkMode.kt:45`), matching `ZalithLauncherTheme`; custom chip
   icon colors in `FmIcons.kt:86` use theme background luminance. *Mitigation:* verify
   both `fmItemColor()` branches and bare icon tint (`fmOnItemColor()`) in dark and light;
   avoid hardcoded colors for card surfaces.
6. **Sidebar slide vs edge-back gesture.** `FileManagerRootScreen` implements edge
   back-swipe alpha on the main page and `FmEntryItem` has horizontal swipe-range-select;
   a portrait sidebar panel must not swallow the back-swipe zone or swipe-select drags.
   *Mitigation:* sidebar sits outside the list/card swipe area and does not intercept
   pointer input beyond its own bounds; verify edge-swipe still works with sidebar open.
7. **Sidebar width in landscape/compact phones.** Old sidebar is 180dp
   (`BuiltInFileManager.kt:115`) over a full-screen layout with 16dp outer padding; on
   narrow phones 180dp + content may be cramped. *Mitigation:* portrait-only, collapsed by
   default <600dp; verify content width at 320dp-class screens.
8. **String/localization drift.** Adding English-only `fm_*` strings is the established
   pattern (existing 151 `fm_*` only in 5 locales). *Mitigation:* use `fm_*` prefix and
   descriptive names; do not rename existing keys.
9. **Accidentally porting Old mutable state.** Risk of copying `remember { currentDirectory }
   / selectedPaths / clipboardFiles / files` blocks. *Mitigation:* explicit review rule —
   all reads from `FileManagerUiState`, all mutations through `FileManagerViewModel`;
   breadcrumb derived from `RawList`, sidebar selection from `currentDir`, checkbox from
   `selection`/`multiSelect`, clipboard chip from `clipboard`.

## 8. Verification

No local JDK in the work environment — verification is **CI-only** plus manual device
checks.

CI gates (`.github/workflows/build.yml`):
- Build CI `assembleRelease` (`build.yml:309`: `./gradlew ZalithLauncher:assemble${{ inputs.variant }}`)
  must stay green.
- Crashdoctor unit tests (`build.yml:312`:
  `./gradlew ZalithLauncher:testDebugUnitTest --tests "android.zeryth.launcher.game.crashdoctor.*"`)
  must stay green.
- No FM unit tests exist today; if Batch 2 extracts the pure breadcrumb builder, add
  `ZalithLauncher/src/test/java/android/zeryth/launcher/filemanager/FmBreadcrumbTest.kt`
  (pure logic only: root case, single level, nested, root label, back-up visibility), and
  ensure it is included in the normal `testDebugUnitTest` run in CI (or run explicitly in
  a dev environment with JDK).

Device-verify checklist (all Phase 1 batches):
- [ ] Portrait: sidebar collapsed by default on `<600dp` phone; toggle opens/closes with
      slide animation; tablet/`>=600dp` opens by default.
- [ ] Landscape: no sidebar, nav rail present and usable; grid still renders; orientation
      toggle in app bar works.
- [ ] Dark and light themes: `fmItemColor()` cards, bare icons, sidebar chip/footer
      legible and opaque; trash/editor/search surfaces unchanged.
- [ ] Multi-select mode: checkboxes appear, row tap + checkbox toggle selection, swipe
      range-select still tints/raises rows, bulk actions dialog still reachable.
- [ ] Single-item long-press/click menu, rename/create/delete-to-trash, compress/extract/
      share still work from the restyled cards.
- [ ] Breadcrumb: root shows no back-up button; deep path shows ancestors; tapping an
      ancestor/back-up navigates; auto-scrolls right on deep path; app bar title shows
      folder name + counts; title click opens jump dialog.
- [ ] Sidebar shortcuts: show only existing `mods`/`resourcepacks`/`screenshots` under
      `rootDir` (test via game-home launch and via logs/`DIR_FILES_EXTERNAL` launch);
      hidden when none; selected highlight follows navigation, search-hit navigation,
      back/forward.
- [ ] Sidebar clipboard chip: appears after copy/cut, reflects cut vs copy, tap triggers
      existing paste flow with conflict handling.
- [ ] Storage footer: used/total + progress shown without initial frame jank; no crash on
      restricted roots; no tree walk.
- [ ] Empty folder: Old-style empty box with icon + title + hint; no-matching hidden items
      case behaves correctly.
- [ ] Pull-to-refresh still works with sidebar open/closed and refreshes footer.
- [ ] Edge back-swipe gesture, locate-highlight scroll, search dialog flow regressions
      pass.

## Builder-check settlements (2026-12-25)

Rulings recorded during plan review; these are binding for implementation and
supersede any looser wording above.

- **Toggle ownership.** `FmMainPage` computes portrait (it already has
  `isLandscape`, `FmMainPage.kt:152`) and passes a nullable `sidebarVisible: Boolean?`
  to `FmAppBar`; `null` = no toggle rendered (landscape). `FmAppBar` does NOT
  re-check orientation for the toggle.
- **Sidebar default.** Plain `rememberSaveable` (no changing inputs), initial value
  `!smallPhone` where `smallPhone = LocalWindowInfo.current.containerDpSize.width < 600.dp`.
  The user's toggle persists across rotation / resize / process recreation; width
  changes never re-derive it. In landscape the sidebar is simply not hosted (flag
  ignored), and returning to portrait restores the saved toggle.
- **Sidebar sections.** The Game-root section ALWAYS renders (root item). Shortcut
  sub-sections hide individually when their dir (`rootDir.resolve(name)`) does not
  exist; existence is checked on `Dispatchers.IO`. The sidebar body is never hidden
  because shortcuts are missing.
- **Breadcrumb back-step button.** Action = `vm.goParent()`; shown when
  `uiState.canBack` is true (`currentDir != rootDir`). NOT `vm.back()` history
  semantics (bottom bar / nav rail keep history back unchanged).
- **App-bar title fallback.** `currentDir?.fileName ?: rootDir?.fileName ?: <localized root label string>`;
  never crash or blank during first load (`rawList`/`currentDir` null). `FmJumpDialog`
  prefill remains `uiState.currentDir?.toString() ?: ""` unchanged; title click still
  opens it.
- **Checkbox.** Material3 `Checkbox(checked = selected, onCheckedChange = null)` as a
  read-only visual indicator inside the row; the row's existing `combinedClickable`
  remains the single toggle path (exactly one toggle per tap, no double-fire).
  Existing row tint retained (swipe-drag feedback).
- **Bare icon tint.** Explicitly `fmOnItemColor()` passed to the icon; `FmEntryItem`
  `Surface` sets `contentColor = fmOnItemColor()`. Not "or LocalContentColor".
- **Minor settlements.**
  - `fm_empty_dir_hint` = `"Import files or create a folder to get started"` (en only).
  - Storage footer shows partition used/total + progress only (no game-data tree
    walk); `runCatching` defaults `total = 1L`, `free = 0L`.
  - Clipboard chip label reuses `generic_copied` / `fm_cut` strings; no new count string.
  - `VersionChunkBackground` wraps only the list area; dropped if it conflicts with
    `PullToRefreshLayout` content metrics.
  - Breadcrumb root label = `rootDir.fileName` else localized root label.
  - Sidebar width `180.dp` (Old fidelity, labels ellipsize) — overrides the builder's
    200dp suggestion.

## Phase 2 addendum (2026-12-25, user-approved)

Phase 1 shipped the hybrid visual port. The user approved going to **FULL
Old-Zeryth layout** for Phase 2. This addendum supersedes Phase 1's Phase 2
deferral list and the landscape/rail/sidebar-visibility defaults below.

### User decision

- **Full Old-Zeryth layout.** A dense `CardTitleLayout`-style top bar hosts
  everything (normal mode and selection mode). The bottom bar and landscape nav
  rail are **removed from `FmMainPage`**. The sidebar is hosted in **both
  orientations** and replaces the rail in landscape.
- **Kept as functions** (nothing lost): landscape grid, swipe-range-select,
  pull-to-refresh, trash, text editor, recursive search dialog, compress,
  extract, share, show-hidden toggle, orientation toggle, all existing entry
  operations, import (files + directory), external manager browse, jump-to-path,
  history back/forward, select-all/deselect, range-select help.
- **Governing principle (user, in substance):** use the functions of the
  current File Manager; micro differences and adjustments are allowed where a
  current feature has no element in the old layout, or where a function is not
  linked to an existing old UI element. Necessary adjustments are allowed —
  **nothing current may be lost**.

### Settled Phase 2 calls

- **Outlined icons everywhere.** `FmIcons.FmFileIcon` switches to outlined
  drawables; the circular-chip branch is deleted; `IconFor` always renders a
  bare 32dp icon tinted `fmOnItemColor()`. The `bare` parameter is removed and
  all callers (`FmEntryItem`, `FmTrashScreen`, `FmSearchDialog`) use the single
  form. Entries with no outlined counterpart in the current drawable set keep
  their current glyph and are recorded as gaps.
- **Main-list trailing actions.** Each list-mode card gets trailing info
  (Property) and more (menu anchor) `IconButton`s; the 1-column item menu
  contains **all** current entry operations (Edit, Rename, Compress, Extract,
  Copy, Cut, Delete, Property, Share where applicable, with the same callbacks).
  Grid mode keeps the existing click/long-press menu and hides the trailing
  buttons (width adjustment).
- **Inline search + recursive search both kept.** The dense bar carries an inline
  filter field that filters the current folder's rendered entries locally in the
  UI layer (Old behavior, no IO/VM change). The existing recursive `SearchDialog`
  entry is preserved in the dense bar overflow.
- **Subtitle keeps size + date.** The Phase 1 deferral of date-drop is settled
  as "keep date".
- **Clipboard preview dialog with Paste + Clear.** Sidebar clipboard chip opens
  `FmClipboardPreviewDialog` (5-entry preview + metadata + Paste / Clear /
  Cancel). A small `FileManagerViewModel.clearClipboard()` is allowed — **the
  only planned ViewModel change in Phase 2**.
- **Sidebar toggle always rendered.** With the rail/bottom bar gone, the dense
  bar's sidebar toggle is always present; visibility state is orientation-
  agnostic, still seeded `!smallPhone` by `LocalWindowInfo` width (<600dp) and
  persisted with plain `rememberSaveable` (no re-derive on width changes).
- **Constraints carried forward:** grouped `FmCardPosition` geometry kept; no
  new dependencies; new strings English-only in `values/strings.xml`; shared
  components (`FmNavBars`, `FmNavBars` callers, `FmBulkConflictDialogs` conflict
  dialogs) must not be deleted/broken unless zero callers remain; every removed
  UI element's function must have a mapped new home (mapping table in the Phase
  2 plan).
