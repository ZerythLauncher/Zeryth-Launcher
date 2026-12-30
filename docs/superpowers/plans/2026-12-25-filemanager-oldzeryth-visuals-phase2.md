# Old-Zeryth File-Manager Full Layout (Phase 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the Phase 1 hybrid chrome (top app bar + bottom bar/nav rail + portrait-only sidebar) with the full Old-Zeryth layout: a dense `CardTitleLayout` bar for normal and selection modes, sidebar in both orientations, global outlined icons, trailing card actions with a 1-column item menu, and a clipboard preview dialog — while preserving every current File Manager function.

**Architecture:** All changes stay in `android.zeryth.launcher.filemanager`. New `FmDenseBar` replaces `FmAppBar` + `FmBottomBar` + `FmNavRail` usage inside `FmMainPage`; `FmSidebar` is hosted in both orientations; `FmIcons` loses its chip branch and gains outlined glyphs; `FmEntryItem` gains trailing info/more buttons and a 1-column menu; new `FmClipboardPreviewDialog` + `FileManagerViewModel.clearClipboard()` (delegating to existing `FmStateStore.setClipboard(null)`) complete clipboard UX. No other VM/state/logic changes; no new dependencies.

**Tech Stack:** Kotlin, Jetpack Compose / Material3 (existing), `CardTitleLayout` / `SimpleTextInputField` / `IconTextButton` (existing components), NIO `Path`, Android `StatFs`, existing `fm_*`/`generic_*` strings, JUnit4 (existing tests unchanged).

**Spec:** `docs/superpowers/specs/2026-12-25-filemanager-oldzeryth-visuals-design.md` (including the "Builder-check settlements (2026-12-25)" section and the "Phase 2 addendum (2026-12-25, user-approved)" section — binding).

## Global Constraints

- No new dependencies; no new drawables.
- Package `android.zeryth.launcher` (files under `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/`).
- Bar/rail removal is scoped to `FmMainPage` usage only — components shared with trash/other screens must not be deleted or broken; verify callers before deleting any component file/function.
- NO ViewModel/state/logic changes except the single `FileManagerViewModel.clearClipboard()` addition (Task 7), delegating to the existing `FmStateStore.setClipboard(null)`.
- Delete `FmAppBar.kt` only if zero remaining callers after migration; delete `FmNavBars.kt` / `FmBulkActionsDialog` only if zero callers remain (verify by grep; `FmBulkConflictDialogs.kt`'s conflict dialog stays).
- Every removed UI element's function must have a mapped new home — Task 6 includes the authoritative mapping table; Task 8 re-greps each mapped callback.
- Inline search filters rendered entries locally in the UI layer only (never mutates `uiState.visibleEntries` or VM state).
- Additive strings: reuse existing `fm_*` / `generic_*`; new keys English-only in `ZalithLauncher/src/main/res/values/strings.xml`; no locale files.
- Keep grouped `FmCardPosition` geometry; keep size+date subtitle; keep swipe-range-select, pull-to-refresh, landscape grid, recursive search dialog, trash/editor/compress/extract/share/hidden/orientation functions.
- Dark + light via tokens only; no hardcoded ARGB colors.
- Avoid `/*` sequences in KDoc/comments (Kotlin nested-comment gotcha).
- Verification is CI-only (no local JDK in the proot environment): static audits per task + Build CI `assembleRelease` (`build.yml:309`) and crashdoctor unit tests (`build.yml:312`) must stay green.
- Git identity `Rami1l <johnrenonasuncion@gmail.com>` via `-c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com`; commits on `feat/filemanager-oldzeryth-visuals`; no force-push; no amend; no PR creation (push updates existing PR #117).

## Review Focus

1. **Function-loss audit.** Every `FmAppBar` / `FmBottomBar` / `FmNavRail` / `FmBulkActionsDialog` action must be reachable from the dense bar, overflow, item menu, trailing buttons, breadcrumb, or sidebar; the mapping table in Task 6 is checked by Task 8's re-grep of each VM callback and operation.
2. **`FmMainPage` restructure compile risk.** Removing `Scaffold` `bottomBar`, the landscape `FmNavRail` branch, `FmAppBar`, `FmBottomBar`, and `FmOperation.BulkActions` while keeping pickers (`safDirLauncher`, `safFilesLauncher`), dialogs, and `version`-style operation dispatch intact — Task 6 static audit + Task 8 CI compile gate.
3. **Landscape grid + sidebar width interplay.** Sidebar is now hosted in landscape too (grid loses 180dp); `FmEntryItem` hides trailing buttons in grid mode and grid columns recompute from `maxWidth`; Task 6 grid-flag step + Task 8 device check.
4. **Selection-mode completeness.** All bulk operations (Cut, Copy, Delete-confirm, Compress, Rename(single), Properties(single), Select-all, Deselect, Range-select help) reachable in selection mode, with the existing `FmOperation.DeleteConfirm` flow intact — Task 6 selection-bar step + Task 8 grep of `FmOperation.DeleteConfirm` / `vm.deleteSelected`.
5. **Shared-component ripple.** `FmIcons` callers in trash (`FmTrashScreen.kt:441`) and search (`FmSearchDialog.kt:258`), and `FmBulkConflictDialogs.kt` conflict dialogs, must stay correct after removing the chip branch / `FmBulkActionsDialog` — Task 5 caller audit + Task 8 diff/name-list audit.

## File structure

Create:
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmDenseBar.kt` — dense `CardTitleLayout` bar: normal mode (sidebar toggle, back/forward, sort menu, inline filter field, selection-mode toggle, paste, New Folder, New File, Import, refresh, orientation toggle, overflow) and selection mode (sidebar toggle, close, selected count, Cut, Copy, Delete, Select-all, Deselect, overflow: Rename/Properties/Compress/Range-select help).
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmClipboardPreviewDialog.kt` — clipboard preview with Paste / Clear / Cancel.

Modify:
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt` — outlined glyph map; remove chip branch + `bare` param.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt` — trailing info/more buttons (list mode only), 1-column item menu with all ops.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt` — unified dense-bar layout, sidebar in both orientations, inline filter query, local selection mode, clipboard dialog operation, remove bottom bar/rail/app bar usage.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt` — optional trailing counts text.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmSidebar.kt` — clipboard chip callback unchanged (caller routes to dialog); no signature change expected.
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmBulkConflictDialogs.kt` — remove `FmBulkActionsDialog` + `FmBulkActionItem` (keep `FmConflictDialog` and the rest).
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/viewmodel/FileManagerViewModel.kt` — add `clearClipboard()` only.
- `ZalithLauncher/src/main/res/values/strings.xml` — new `fm_*` English keys.

Delete (only after zero-caller proof):
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt` (Task 6).
- `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmNavBars.kt` (Task 6; callers verified: only `FmMainPage.kt`).

Docs (separate commit already landed before code work): Phase 2 addendum in the spec + this plan.

## Verified current signatures (for all tasks)

- `CardTitleLayout` (`ui/components/BackgroundCard.kt:127-155`):
  `@Composable fun CardTitleLayout(modifier: Modifier = Modifier, influencedByBackground: Boolean = true, alpha: Float = 0.5f, color: Color = influencedByBackgroundColor(color = cardTitleColor(alpha), enabled = influencedByBackground), contentColor: Color = onCardColor(), blur: Int = LauncherSettings.backgroundBlur.state, showDivider: Boolean = true, content: @Composable @UiComposable ColumnScope.() -> Unit)`. In FM (standalone solid-surface activity) call with `influencedByBackground = false`.
- `SimpleTextInputField` (`ui/components/InputFields.kt:76-92`):
  `@Composable fun SimpleTextInputField(modifier: Modifier = Modifier, value: String, onValueChange: (String) -> Unit, hint: (@Composable () -> Unit)? = null, influencedByBackground: Boolean = true, color: Color = cardColor(influencedByBackground), contentColor: Color = onCardColor(), shape: Shape = RoundedCornerShape(percent = 50), blur: Int = LauncherSettings.backgroundBlur.state, contextPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp), textStyle: TextStyle = TextStyle(color = contentColor).copy(fontSize = 12.sp), cursorBrush: Brush = SolidColor(LocalTextSelectionColors.current.handleColor), singleLine: Boolean = false, imePanEnabled: Boolean = true, enabled: Boolean = true)`. Call with `influencedByBackground = false`, `color = fmItemColor()`, `contentColor = fmOnItemColor()`, `singleLine = true`.
- `IconTextButton` (`ui/components/Buttons.kt:153-184`):
  `@Composable fun IconTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.large, iconSize: Dp = 24.dp, painter: Painter, text: String, contentDescription: String? = text, style: TextStyle = MaterialTheme.typography.labelMedium, enabled: Boolean = true, onLongClick: () -> Unit = {})`.
- `FmIcons.FmFileIcon` (`ui/components/FmIcons.kt:43-52`): private enum entries `DIRECTORY(ic_folder_filled)`, `ARCHIVE(ic_folder_zip_filled)`, `JAR(ic_coffee_filled)`, `APK(ic_android_filled)`, `CODE(ic_code)`, `TEXT(ic_text_snippet_filled)`, `IMAGE(ic_image_filled)`, `AUDIO(ic_audio_file_filled)`, `VIDEO(ic_movie_filled)`, `UNKNOWN(ic_draft_filled)`; `of(name)` at :53-71. Current `IconFor(name, isDirectory, modifier, bare = false)`; callers: `FmEntryItem.kt:163` (`bare = true`), `FmTrashScreen.kt:441` (no modifier), `ui/dialogs/FmSearchDialog.kt:258` (no modifier).
- `FmEntryItem` (`ui/components/FmEntryItem.kt:71-88`): `FmEntryItem(entry: FmEntry, multiSelect: Boolean, selected: Boolean, cutMarked: Boolean, highlighted: Boolean = false, position: FmCardPosition = FmCardPosition.Single, modifier: Modifier = Modifier, onClick: () -> Unit = {}, onLongClick: () -> Unit = {}, onSwipeTrigger: () -> Unit = {}, onEdit: () -> Unit = {}, onRename: () -> Unit = {}, onProperty: () -> Unit = {}, onExtract: () -> Unit = {}, onShare: () -> Unit = {}, onCompress: () -> Unit = {}, onCopy: () -> Unit = {}, onCut: () -> Unit = {}, onDelete: () -> Unit = {})`. Current `FmEntryMenu` (:247-302) ops: Edit (files, non-archive), Rename, Compress, Extract (archives), Copy, Cut, Delete, Property, Share.
- `FmAppBar` (`ui/components/FmAppBar.kt:60-84`, to be deleted): params `title`, `folderCount`, `fileCount`, `selectedCount`, `multiSelect`, `clipboardPresent`, `showHidden`, `sidebarVisible: Boolean? = null`, `onToggleSidebar`, `onJump`, `onPaste`, `onRefresh`, `onImportFile`, `onImportDir`, `onBrowseExternal`, `onSearch`, `searchEnabled`, `onSortChange`, `sortConfig`, `onToggleHidden`, `onOpenTrash`, `onExit`, `onToggleOrientation`. Title click → Jump; actions: sidebar toggle, paste (clipboardPresent), orientation toggle (`ic_fullscreen_exit` landscape / `ic_mobile_rotate_filled` portrait), overflow (`ic_more_vert`): Refresh, Import File, Import Directory, Browse external, Search (disabled `searchEnabled = !searchUi.running`), Sort submenu (Name/Size/Modified + ascending + folder-first checkboxes), Show Hidden checkbox, Trash, Exit.
- `FmBottomBar` / `FmNavRail` (`ui/components/FmNavBars.kt:47-136`, to be deleted; only callers `FmMainPage.kt:208,235`): params `multiSelect`, `canBack: Boolean`, `canForward: Boolean`, `canParent: Boolean`, `onBack`, `onForward`, `onNew`, `onParent`, `onSelectAll`, `onClearSelection`, `onRangeSelectHelp`, `modifier`. Normal mode shows Back (`uiState.canNavigateBack`), Forward (`canNavigateForward`), New (Create dialog), Parent (`uiState.canBack`); multi-select shows Select All, Clear Selection, Range Select Help (`ic_swipe`).
- `FmBulkActionsDialog` (`ui/dialogs/FmBulkConflictDialogs.kt:60-131`; only caller `FmMainPage.kt:828` via `FmOperation.BulkActions`): params `selectedCount`, `onDismiss`, `onCopy`, `onCut`, `onDelete`, `onCompress`. Ops: Copy, Cut, Delete, Compress.
- `FmOperation` (`ui/FmMainPage.kt:121-131`): `None`, `Create`, `Jump(currentPath: String)`, `Rename(entry: FmEntry)`, `Property(entry: FmEntry)`, `DeleteConfirm(count: Int)`, `EditConfirm(entry: FmEntry)`, `BulkActions`, `RangeSelectHelp`.
- VM ops (`viewmodel/FileManagerViewModel.kt`): `refresh()` (:180), `navigateTo(path: Path)` (:183), `enterDirectory(entry: FmEntry)` (:184), `back(): Boolean` (:185), `forward(): Boolean` (:186), `goParent(): Boolean` (:187), `submitJump(targetInput: String): Boolean` (:188), `setSortConfig(config: SortConfig)` (:190), `toggleHidden()` (:191), `toggleSelection(entry: FmEntry)` (:194), `swipeRangeSelect(entry: FmEntry)` (:195), `selectAll()` (:196), `clearSelection()` (:197), `showSearchDialog()` (:222), `copyEntry(entry)` (:228), `cutEntry(entry)` (:231), `requestPaste()` (:234), `bulkCopy()` (:238), `bulkCut()` (:245), `bulkCompress()` (:255), `compressEntry(entry)` (:256), `showExtract(entry)` (:267), `showImportFilesDialog()` (:278), `showImportDirDialog()` (:284), `stageSingleDelete(entry)` (:298), `cancelStagedDelete()` (:299), `deleteSelected(toTrash: Boolean)` (:300), `submitCreate(name, isFolder, onDone)` (:302), `submitRename(entry, newName, onSuccess)` (:303), `validateRename(entry, newName)` (:304), `showShare(entry)` (:305), `browseInExternalManager()` (:345).
- `FileManagerUiState` (`viewmodel/FileManagerUiState.kt`): `currentDir: Path?` (:60), `refreshing` (:79), `visibleEntries` (:80, VM-maintained — do NOT filter through it), `rawList: RawList?` (:81), `folderCount` (:82), `fileCount` (:83), `selection: Set<String>` (:84), `multiSelect` (:85), `clipboard: FmClipboard?` (:86), `sortConfig` (:87), `showHidden` (:88), `canBack` (:99), `canNavigateBack` (:96), `canNavigateForward` (:97).
- `FmClipboard` (`viewmodel/FmClipboard.kt`): `data class FmClipboard(val sources: List<Path>, val isCut: Boolean)`.
- Clipboard internals: `FmStateStore.clipboard: FmClipboard?` private setter (:50), `fun setClipboard(cb: FmClipboard?)` (:130, already public) — `PasteController` calls `store.setClipboard(null)` after a cut paste (PasteController.kt:128). **`clearClipboard()` will delegate to `store.setClipboard(null)`.**
- `EntryList` (`ui/FmMainPage.kt:440+`): computes `visible = remember(state, uiState.sortConfig, uiState.showHidden) { applyVisibility(state.entries, ...) }` (:383-385); `isLandscape` at :451; grid (`LazyVerticalGrid` :530-540) and list (`LazyColumn` :544-552) both call `itemContent(entry, FmCardPosition.of(...))`; `itemContent` builds `FmEntryItem(...)` at :500-525. `FmOperation` migration for `DeleteConfirm`: `vm.stageSingleDelete(entry); updateOperation(FmOperation.DeleteConfirm(1))`; bulk: `updateOperation(FmOperation.DeleteConfirm(uiState.selection.size))` → `vm.deleteSelected(toTrash)`.
- `FmSidebar` signature (Phase 1, unchanged): `FmSidebar(uiState, onNavigate: (Path) -> Unit, onJump: () -> Unit, onPaste: () -> Unit, modifier: Modifier = Modifier)`; `FmBreadcrumb(rawList, canBack, onNavigate, onGoParent, modifier)`.
- Existing strings inventory: reuse `fm_nav_back`, `fm_nav_forward`, `fm_nav_parent`, `fm_sidebar_show`, `fm_sidebar_hide`, `fm_sidebar_root_folder`, `fm_sidebar_current_folder`, `fm_sidebar_clipboard`, `fm_sidebar_section_game/content/media`, `fm_shortcut_*`, `fm_sidebar_storage`, `fm_jump_to`, `fm_import_file`, `fm_import_dir`, `fm_browse_external`, `fm_show_hidden`, `fm_trash`, `fm_exit`, `fm_sort_name/size/modified/ascending/folder_first`, `generic_refresh`, `generic_search`, `generic_paste`, `generic_more`, `generic_copy`, `generic_delete`, `generic_rename`, `generic_edit`, `generic_share`, `generic_close`, `generic_clear`, `generic_cancel`, `fm_cut`, `fm_archive`, `fm_extract`, `fm_property`, `fm_select_all`, `fm_clear_selection`, `fm_range_select_help`, `fm_count_folders`, `fm_count_files`, `fm_count_selected`, `fm_empty_dir`, `fm_empty_dir_hint`. Missing keys to add (Task 5/6/7): `fm_sort` ("Sort"), `fm_toggle_orientation` ("Switch orientation"), `fm_selection_mode` ("Select items"), `fm_close_selection` ("Exit selection"), `fm_new_folder` ("New Folder"), `fm_new_file_action` ("New File"), `fm_import` ("Import"), `fm_filter_hint` ("Search files"), `fm_clipboard_title_cut` ("Cut clipboard"), `fm_clipboard_title_copy` ("Copied clipboard"), `fm_clipboard_more` ("…and %d more"), `fm_clipboard_destination` ("Destination: %s"), `fm_clipboard_clear` ("Clear clipboard"), `fm_clipboard_paste_here` ("Paste here").

## Shared names (used identically in every task)

- `FmIcons.IconFor(name: String, isDirectory: Boolean, modifier: Modifier = Modifier)` — always bare 32dp `Icon`, `tint = fmOnItemColor()`.
- `FmEntryItem(..., showTrailingActions: Boolean = true, ...)` — trailing info/more buttons only when `!multiSelect && showTrailingActions`.
- `FmDenseBar(...)` — exact signature in Task 6 Interfaces.
- `FmBreadcrumb(..., trailingCounts: String? = null, ...)`.
- `FmClipboardPreviewDialog(clipboard: FmClipboard, destinationName: String, onPaste: () -> Unit, onClear: () -> Unit, onDismiss: () -> Unit)`.
- `FileManagerViewModel.clearClipboard()` — `store.setClipboard(null)`.

---

### Task 5 (Batch 4): Global outlined icons, trailing actions, 1-column item menu

**Files:**
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt` (pass `showTrailingActions` from EntryList only)
- Modify: `ZalithLauncher/src/main/res/values/strings.xml` (only if a menu/description key is missing — audit first; existing keys cover this task)

**Interfaces:**
- Consumes: verified signatures above (`FmFileIcon`/`IconFor`, `FmEntryItem`, `FmEntryMenu`, `EntryList`).
- Produces:
  - `FmIcons.FmFileIcon` outlined mapping (exact):
    | enum | current | Phase 2 | note |
    |---|---|---|---|
    | DIRECTORY | `ic_folder_filled` | `ic_folder_outlined` | exists |
    | ARCHIVE | `ic_folder_zip_filled` | `ic_folder_zip_outlined` | exists |
    | JAR | `ic_coffee_filled` | `ic_java` | exists; matches Old-Zeryth jar glyph |
    | APK | `ic_android_filled` | `ic_android_filled` | **gap**: no outlined android drawable — keep current |
    | CODE | `ic_code` | `ic_code` | already line-style |
    | TEXT | `ic_text_snippet_filled` | `ic_article_outlined` | exists; matches Old `txt` |
    | IMAGE | `ic_image_filled` | `ic_image_outlined` | exists |
    | AUDIO | `ic_audio_file_filled` | `ic_audio_file_filled` | **gap**: no outlined audio drawable — keep current |
    | VIDEO | `ic_movie_filled` | `ic_movie_filled` | **gap**: no outlined movie drawable (`ic_videocam_outlined` is a camera, not film) — keep current |
    | UNKNOWN | `ic_draft_filled` | `ic_description_outlined` | exists; matches Old default |
  - Enum drops `tone90`/`tone30` fields (`private enum class FmFileIcon(@DrawableRes val iconRes: Int)`).
  - `@Composable fun IconFor(name: String, isDirectory: Boolean, modifier: Modifier = Modifier)` — single bare branch; `bare` param deleted.
  - `FmEntryItem(..., showTrailingActions: Boolean = true, ...)` (new param, inserted after `position`; all other params unchanged).
  - `EntryList` passes `showTrailingActions = !isLandscape` to the `itemContent` lambda / `FmEntryItem` call.
  - `FmEntryMenu` stays private in `FmEntryItem.kt`, single-column `DropdownMenu(shape = MaterialTheme.shapes.large)` with all ops.

- [ ] **Step 1: Swap `FmIcons.kt` to outlined glyphs and delete the chip branch**

Rewrite `FmFileIcon` with the mapping table above (no colors). Rewrite `IconFor` as:
```kotlin
@Composable
fun IconFor(
    name: String,
    isDirectory: Boolean,
    modifier: Modifier = Modifier,
) {
    val style = if (isDirectory) FmFileIcon.DIRECTORY else FmFileIcon.of(name)
    Icon(
        modifier = modifier.size(32.dp),
        painter = painterResource(style.iconRes),
        contentDescription = null,
        tint = fmOnItemColor()
    )
}
```
Remove now-unused imports (`background`, `Box`, `CircleShape`, `Alignment`, `clip`, `Color`, `luminance`, `MaterialTheme`). Keep `fmOnItemColor` import. Do not touch `FmFileIcon.of(name)` extension mapping.

- [ ] **Step 2: Update callers of `IconFor`**

- `FmEntryItem.kt`: remove `bare = true` argument (call becomes `IconFor(modifier = Modifier.alpha(contentAlpha), name = entry.name, isDirectory = entry.isDirectory)`).
- `FmTrashScreen.kt:441` and `ui/dialogs/FmSearchDialog.kt:258`: no change needed (they call `IconFor(name = ..., isDirectory = ...)` and now get the 32dp bare icon). Verify via grep that no `bare` argument remains anywhere.

- [ ] **Step 3: Add trailing info/more buttons to `FmEntryItem`**

Add `showTrailingActions: Boolean = true` to `FmEntryItem`'s params. In the Row, after the name/subtitle `Column` (give the column `Modifier.weight(1f)` so trailing buttons stay right-aligned), append:
```kotlin
AnimatedVisibility(
    visible = !multiSelect && showTrailingActions,
    enter = fadeIn(tween(180)),
    exit = fadeOut(tween(140))
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onProperty) {
            Icon(
                painter = painterResource(R.drawable.ic_info_outlined),
                contentDescription = stringResource(R.string.fm_property)
            )
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.generic_more)
                )
            }
            FmEntryMenu(
                expanded = menuExpanded,
                onDismiss = { menuExpanded = false },
                entry = entry,
                onEdit = onEdit,
                onRename = onRename,
                onProperty = onProperty,
                onExtract = onExtract,
                onShare = onShare,
                onCompress = onCompress,
                onCopy = onCopy,
                onCut = onCut,
                onDelete = onDelete
            )
        }
    }
}
```
Remove the old `FmEntryMenu` anchor from inside the name `Column` (the `Row { if (!multiSelect) FmEntryMenu(...) ; Column(...) }` wrapper is replaced by `Column(Modifier.weight(1f)) { name; subtitle }` + trailing row). Keep click/long-press behavior unchanged: in normal mode file click / long-press still sets `menuExpanded = true`, directory click enters; in multiSelect click = `onClick()`, long-press = `onLongClick()`. Ensure the `FmEntryItem` Row keeps `horizontalArrangement = Arrangement.spacedBy(12.dp)` unchanged, and keep `EntrySubtitle` (size + date) and the multiSelect read-only `Checkbox(checked = selected, onCheckedChange = null)` unchanged.

- [ ] **Step 4: Rewrite `FmEntryMenu` as a 1-column menu with all current ops**

Replace the mixed Row/Column body of `FmEntryMenu` with one `DropdownMenuItem` per op (all with `leadingIcon`, same callback/dismiss order). Exact order and conditions (matching current `FmEntryMenu`):
1. `generic_edit` — `ic_edit_outlined` — only when `entry.archiveType == null && entry.isFile` → `onEdit`
2. `generic_rename` — `ic_edit_outlined` → `onRename`
3. `fm_archive` — `ic_archive_filled` → `onCompress` (gap: no outlined archive drawable)
4. `fm_extract` — `ic_unarchive_outlined` — only when `entry.archiveType != null` → `onExtract`
5. `generic_copy` — `ic_copy_all_outlined` → `onCopy`
6. `fm_cut` — `ic_file_copy_filled` → `onCut` (gap: no outlined cut drawable)
7. `generic_delete` — `ic_delete_outlined` → `onDelete`
8. `fm_property` — `ic_info_outlined` → `onProperty`
9. `generic_share` — `ic_share_filled` → `onShare` (gap: no outlined share drawable)
Keep `DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large, shadowElevation = 3.dp)`. Add `IconButton`, `Box`, `stringResource`, `AnimatedVisibility`/`fadeIn`/`fadeOut`/`tween` imports as needed.

- [ ] **Step 5: Pass grid flag from `EntryList`**

In `FmMainPage.kt` `EntryList`: add `showTrailingActions: Boolean = !isLandscape` computed near `isLandscape` (:451) and pass `showTrailingActions = showTrailingActions` in the `FmEntryItem(...)` call inside `itemContent`. Grid mode therefore hides the trailing buttons (click/long-press menu still works — no function lost); list mode shows them.

- [ ] **Step 6: Static verification**

```bash
cd /tmp/opencode/zl-fm-visuals
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -rn "bare" $F || true                                   # expect no matches
grep -rn "IconFor(" -A4 $F/ui/components/FmEntryItem.kt $F/ui/FmTrashScreen.kt $F/ui/dialogs/FmSearchDialog.kt
grep -n "ic_folder_outlined\|ic_folder_zip_outlined\|ic_java\|ic_article_outlined\|ic_image_outlined\|ic_description_outlined\|ic_android_filled\|ic_audio_file_filled\|ic_movie_filled" $F/ui/components/FmIcons.kt
grep -n "showTrailingActions" $F/ui/components/FmEntryItem.kt $F/ui/FmMainPage.kt
grep -n "onCheckedChange\|Checkbox" $F/ui/components/FmEntryItem.kt      # checkbox still read-only indicator, onCheckedChange null
git diff --check && git status --short
```
Expected: no `bare`; `FmIcons.kt` uses only the mapped resources; `showTrailingActions` wired; no `onCheckedChange` non-null; bracket/brace balance smoke passes (same python strip script as Phase 1). No local compile.

- [ ] **Step 7: Commit**

```bash
git add -- ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmIcons.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmEntryItem.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): global outlined icons, trailing actions and 1-column menu" -m "FmIcons outlined mapping (3 documented drawable gaps), chip branch and bare param removed, FmEntryItem trailing info/more (list mode only), single-column FmEntryMenu with all current ops." -- <same paths>
```

---

### Task 6 (Batch 5): Dense bar + unified layout (remove bottom bar, rail and app bar)

**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmDenseBar.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmBulkConflictDialogs.kt` (remove `FmBulkActionsDialog` + `FmBulkActionItem`)
- Modify: `ZalithLauncher/src/main/res/values/strings.xml`
- Delete: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt`
- Delete: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmNavBars.kt`

**Interfaces:**
- Consumes: verified `CardTitleLayout`, `SimpleTextInputField`, `IconTextButton`, VM ops and `FileManagerUiState` fields listed above; Phase 1 `FmSidebar`, `FmBreadcrumb`; `FmOperation` sealed interface.
- Produces:
  - `FmDenseBar` (exact):
    ```kotlin
    @Composable
    fun FmDenseBar(
        uiState: FileManagerUiState,
        searchEnabled: Boolean,
        filterQuery: String,
        onFilterQueryChange: (String) -> Unit,
        selectionMode: Boolean,
        sidebarVisible: Boolean,
        onToggleSidebar: () -> Unit,
        onBack: () -> Unit,
        onForward: () -> Unit,
        onSortChange: (SortConfig) -> Unit,
        onToggleSelectionMode: () -> Unit,
        onCloseSelectionMode: () -> Unit,
        onPaste: () -> Unit,
        onNewFolder: () -> Unit,
        onNewFile: () -> Unit,
        onImport: () -> Unit,
        onImportDir: () -> Unit,
        onRefresh: () -> Unit,
        onToggleOrientation: () -> Unit,
        onJump: () -> Unit,
        onSearch: () -> Unit,
        onToggleHidden: () -> Unit,
        onOpenTrash: () -> Unit,
        onBrowseExternal: () -> Unit,
        onExit: () -> Unit,
        onCut: () -> Unit,
        onCopy: () -> Unit,
        onDelete: () -> Unit,
        onSelectAll: () -> Unit,
        onDeselect: () -> Unit,
        onCompress: () -> Unit,
        onRangeSelectHelp: () -> Unit,
        onRenameSelected: () -> Unit,
        onPropertySelected: () -> Unit,
        modifier: Modifier = Modifier
    )
    ```
  - `FmBreadcrumb(rawList: RawList?, canBack: Boolean, onNavigate: (Path) -> Unit, onGoParent: () -> Unit, modifier: Modifier = Modifier, trailingCounts: String? = null)` — when `trailingCounts != null`, render it at the end of the outer Row (outside the scrollable Row) as `Text(style = labelSmall, color = fmSecondaryTextColor(), maxLines = 1)`.
  - `FmOperation` gains no new variants this task; loses `BulkActions`.
  - Deleted symbols: `FmAppBar`, `FmBottomBar`, `FmNavRail`, `FmBulkActionsDialog`, `FmBulkActionItem`, `FmOperation.BulkActions`.

  **Function-loss mapping table (authoritative — Task 8 re-verifies):**

  | Removed element / action | Current callback | New home |
  |---|---|---|
  | AppBar title click → Jump | `FmOperation.Jump(currentDir)` | Dense bar overflow item `fm_jump_to` → `onJump` → `FmOperation.Jump(uiState.currentDir?.toString() ?: "")` |
  | AppBar paste | `vm.requestPaste()` | Dense bar normal mode paste icon, shown when `uiState.clipboard != null` |
  | AppBar orientation toggle | `onToggleOrientation` | Dense bar normal mode orientation icon (same drawable choice as old `FmAppBar`: `ic_fullscreen_exit` landscape / `ic_mobile_rotate_filled` portrait; always shown) |
  | AppBar Refresh | `vm.refresh()` | Dense bar normal mode `generic_refresh` icon |
  | AppBar Import File | `vm.showImportFilesDialog()` | Dense bar normal mode Import (`fm_import`) |
  | AppBar Import Directory | `vm.showImportDirDialog()` | Dense bar overflow `fm_import_dir` |
  | AppBar Browse external | `vm.browseInExternalManager()` | Dense bar overflow `fm_browse_external` |
  | AppBar Search (recursive) | `vm.showSearchDialog()`, enabled `!searchUi.running` | Dense bar overflow `generic_search`, `enabled = searchEnabled` |
  | AppBar Sort submenu | `vm.setSortConfig(it)` | Dense bar normal mode sort icon (`ic_sort`, `fm_sort`) opening the existing sort submenu (moved into `FmDenseBar.kt` verbatim: Name/Size/Modified + ascending + folder-first) |
  | AppBar Show Hidden | `vm.toggleHidden()` | Dense bar overflow `fm_show_hidden` with trailing Checkbox(checked = uiState.showHidden) |
  | AppBar Trash | `onOpenTrash()` | Dense bar overflow `fm_trash` |
  | AppBar Exit | `onExit()` | Dense bar overflow `fm_exit` |
  | AppBar sidebar toggle | `onToggleSidebar` | Dense bar (both modes), always rendered (`sidebarVisible` non-null, orientation-agnostic) |
  | AppBar counts subtitle | folder/file/selected counts | `FmBreadcrumb.trailingCounts` (pinned: trailing labelSmall in breadcrumb row, outside scroll); selection-mode bar also shows `fm_count_selected` |
  | BottomBar/Rail Back (history) | `vm.back()`, enabled `uiState.canNavigateBack` | Dense bar normal mode back icon |
  | BottomBar/Rail Forward (history) | `vm.forward()`, enabled `uiState.canNavigateForward` | Dense bar normal mode forward icon |
  | BottomBar/Rail New | `FmOperation.Create` | Dense bar normal mode New Folder + New File (both open existing `FmOperation.Create` → `FmCreateDialog`, which supports both; micro-adjustment) |
  | BottomBar/Rail Parent | `vm.goParent()`, enabled `uiState.canBack` | Existing `FmBreadcrumb` back-step button (`vm.goParent()`, shown iff `uiState.canBack`) — already present since Phase 1; no duplicate |
  | BottomBar/Rail Select All | `vm.selectAll()` | Dense bar selection mode select-all icon (`ic_select_all`, `fm_select_all`) |
  | BottomBar/Rail Clear Selection | `vm.clearSelection()` | Dense bar selection mode deselect icon (`ic_deselect`, `fm_clear_selection`) |
  | BottomBar/Rail Range Select Help | `FmOperation.RangeSelectHelp` | Dense bar selection-mode overflow item `fm_range_select_help`; selection entry via dense bar selection-mode toggle |
  | Bulk sheet Copy | `vm.bulkCopy()` | Dense bar selection mode copy icon (`ic_copy_all_outlined`) |
  | Bulk sheet Cut | `vm.bulkCut()` | Dense bar selection mode cut icon (`ic_file_copy_filled` / gap) |
  | Bulk sheet Delete | `FmOperation.DeleteConfirm(selection.size)` then `vm.deleteSelected(toTrash)` flow | Dense bar selection mode delete icon (`ic_delete_outlined`, error tint) |
  | Bulk sheet Compress | `vm.bulkCompress()` | Dense bar selection-mode overflow item `fm_archive` |
  | Selection-mode Rename | (none in bulk sheet; per-item Rename) | Dense bar selection-mode overflow item `generic_rename`, enabled when `selection.size == 1`, resolves entry from `uiState.rawList?.entries` by `entryPathKey` match → `FmOperation.Rename(entry)` |
  | Selection-mode Properties | (none in bulk sheet; per-item Property) | Dense bar selection-mode overflow item `fm_property`, enabled when `selection.size == 1` → `FmOperation.Property(entry)` (single-entry dialog preserved) |
  | Item menu ops | Edit/Rename/Compress/Extract/Copy/Cut/Delete/Property/Share | 1-column item menu + trailing info/more (Task 5) |
  | Inline search | (did not exist) | Dense bar normal mode `SimpleTextInputField` local filter; recursive `SearchDialog` preserved in overflow |

  Notes: no bulk Share or bulk Rename/Properties VM APIs exist (single-entry only) — mapped to per-item menu + single-selection gated overflow items; **nothing else dropped**.

- [ ] **Step 1: Add dense-bar strings**

In `values/strings.xml` add with comments: `fm_sort`="Sort", `fm_toggle_orientation`="Switch orientation", `fm_selection_mode`="Select items", `fm_close_selection`="Exit selection", `fm_new_folder`="New Folder", `fm_new_file_action`="New File", `fm_import`="Import", `fm_filter_hint`="Search files". Do NOT duplicate Phase 1 keys (`fm_sidebar_*`, `fm_shortcut_*`, etc.).

- [ ] **Step 2: Create `FmDenseBar.kt`**

Structure: `CardTitleLayout(modifier = modifier.fillMaxWidth(), influencedByBackground = false) { if (selectionMode) SelectionRow(...) else NormalRow(...) }` (private composables in the same file; exact params = `FmDenseBar` params).
- **Normal mode** row (`padding(horizontal = 8.dp).padding(top = 4.dp)`), in this order:
  1. sidebar toggle `IconButton` (`ic_menu_open` if `sidebarVisible` else `ic_menu`, description `fm_sidebar_hide`/`fm_sidebar_show`)
  2. back `IconButton` (`ic_keyboard_arrow_left`, `fm_nav_back`, `enabled = uiState.canNavigateBack`)
  3. forward `IconButton` (`ic_keyboard_arrow_right` — verified in tree; no `ic_arrow_forward` drawable exists; description `fm_nav_forward`, `enabled = uiState.canNavigateForward`)
  4. sort: `Box { IconButton(ic_sort, fm_sort) ; SortByDropdownMenu }` — moved from `FmAppBar.kt`'s `SortSubmenu` + `SortMenuItem` (keep `SortConfig`/`FmConfig.SortField` logic byte-identical)
  5. inline filter: `SimpleTextInputField(modifier = Modifier.weight(1f).padding(start = 4.dp), value = filterQuery, onValueChange = onFilterQueryChange, hint = { Text(stringResource(R.string.fm_filter_hint), style = TextStyle(fontSize = 12.sp)) }, color = fmItemColor(), contentColor = fmOnItemColor(), influencedByBackground = false, singleLine = true)`
  6. selection-mode toggle `IconButton` (`ic_select_all`, `fm_selection_mode`) → `onToggleSelectionMode`
  7. if `uiState.clipboard != null`: paste `TextButton`/`IconButton` (`generic_paste`, `ic_assignment_filled`) → `onPaste`
  8. `IconTextButton(onClick = onNewFolder, painter = painterResource(R.drawable.ic_folder_outlined), text = stringResource(R.string.fm_new_folder))`
  9. `IconTextButton(onClick = onNewFile, painter = painterResource(R.drawable.ic_article_outlined), text = stringResource(R.string.fm_new_file_action))`
  10. `IconTextButton(onClick = onImport, painter = painterResource(R.drawable.ic_upload), text = stringResource(R.string.fm_import))`
  11. refresh `IconButton` (`ic_refresh`, `generic_refresh`) → `onRefresh`
  12. orientation `IconButton` → `onToggleOrientation` (`LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE` → `ic_fullscreen_exit` else `ic_mobile_rotate_filled`, description `fm_toggle_orientation` — replaces the old `null` description)
  13. overflow: `Box { IconButton(ic_more_vert, generic_more) ; DropdownMenu(shape = MaterialTheme.shapes.large, shadowElevation = 3.dp) }` items in order: `fm_jump_to` (`ic_folder_outlined`) → `onJump`; `fm_import_dir` (`ic_create_new_folder_filled`) → `onImportDir`; `fm_browse_external` (`ic_document_search_filled`) → `onBrowseExternal`; `generic_search` (`ic_search`, `enabled = searchEnabled`) → `onSearch`; `fm_show_hidden` with trailing `Checkbox(checked = uiState.showHidden, onCheckedChange = { onToggleHidden() })` → `onToggleHidden`; `fm_trash` (`ic_delete_filled`) → `onOpenTrash`; `fm_exit` (`ic_exit_to_app`) → `onExit`.
  Wrap the normal row in `horizontalScroll(rememberScrollState())` Row so narrow phones can still reach every button (dense-bar adjustment; note Old dense bar relied on wide tablets).
- **Selection mode** row: derive `val hasSelection = uiState.selection.isNotEmpty()` and `val singleSelection = uiState.selection.size == 1`; then sidebar toggle; close `IconButton` (`ic_close`, `fm_close_selection`) → `onCloseSelectionMode`; `Text(stringResource(R.string.fm_count_selected, uiState.selection.size), style = titleSmall, modifier = Modifier.weight(1f), maxLines = 1)`; Cut `IconButton` (`ic_file_copy_filled`, `fm_cut`, `enabled = hasSelection`) → `onCut`; Copy `IconButton` (`ic_copy_all_outlined`, `generic_copy`, enabled `hasSelection`) → `onCopy`; Delete `IconButton` (`ic_delete_outlined`, error tint when enabled, `generic_delete`, enabled `hasSelection`) → `onDelete`; Select-all `IconButton` (`ic_select_all`, `fm_select_all`) → `onSelectAll`; Deselect `IconButton` (`ic_deselect`, `fm_clear_selection`, enabled `hasSelection`) → `onDeselect`; overflow `IconButton(ic_more_vert, generic_more)` with: `generic_rename` (`ic_edit_outlined`, `enabled = singleSelection`) → `onRenameSelected`; `fm_property` (`ic_info_outlined`, `enabled = singleSelection`) → `onPropertySelected`; `fm_archive` (`ic_archive_filled`, enabled `hasSelection`) → `onCompress`; `fm_range_select_help` (`ic_swipe`) → `onRangeSelectHelp`.
  Selection-mode select-all/deselect are direct icons calling `onSelectAll` / `onDeselect` (declared in the exact `FmDenseBar` signature above); `onToggleSelectionMode` is only used in normal mode.

- [ ] **Step 3: Wire `FmMainPage` — unified layout, inline filter, local selection mode, pickers/ops**

In `FmMainPage.kt`:
- Remove imports of `FmAppBar`, `FmBottomBar`, `FmNavRail`, `FmBulkActionsDialog`; import `FmDenseBar`, `fmOnItemColor` (if not present), `fmItemColor` (for filter field).
- State additions next to `sidebarVisible`:
  ```kotlin
  var filterQuery by rememberSaveable { mutableStateOf("") }
  var localSelectionMode by rememberSaveable { mutableStateOf(false) }
  val effectiveMultiSelect = uiState.multiSelect || localSelectionMode
  val hasClipboard = uiState.clipboard != null
  ```
  Reset `filterQuery = ""` on `LaunchedEffect(uiState.currentDir)` (navigating clears filter).
  Exit local mode when VM clears selection and mode requested false — pinned rule: `onCloseSelectionMode = { localSelectionMode = false; vm.clearSelection() }`; when `uiState.multiSelect` becomes false while `localSelectionMode` is true, keep `localSelectionMode` true only if the user entered selection mode via toggle; when selection drops to empty via deselect, `vm.clearSelection()` already sets `multiSelect=false`; dense bar remains in selection mode iff `effectiveMultiSelect` — so `onDeselect = { vm.clearSelection(); localSelectionMode = false }`, `onSelectAll = { vm.selectAll() }` (VM sets multiSelect=true). Entering: `onToggleSelectionMode = { localSelectionMode = true }`.
- Compute counts: `val countsText = listOfNotNull(stringResource(R.string.fm_count_folders, uiState.folderCount), stringResource(R.string.fm_count_files, uiState.fileCount), if (effectiveMultiSelect && uiState.selection.isNotEmpty()) stringResource(R.string.fm_count_selected, uiState.selection.size) else null).joinToString("  ")`.
- Replace the `Scaffold` with a `Column(Modifier.fillMaxSize().background(fmBackgroundColor()).padding(inner = window insets?))`: keep `Scaffold` ONLY if needed for `SnackbarHost` (recommended: keep `Scaffold(topBar = {}, snackbarHost = { SnackbarHost(snackHost) }, containerColor = fmBackgroundColor(), contentColor = fmOnBackgroundColor())` and put the new layout in its content, removing `topBar`/`bottomBar`). Pin exactly:
  ```kotlin
  Scaffold(
      modifier = Modifier.fillMaxSize(),
      snackbarHost = { SnackbarHost(snackHost) },
      containerColor = fmBackgroundColor(),
      contentColor = fmOnBackgroundColor(),
  ) { inner -> ... }
  ```
  (`topBar` and `bottomBar` parameters omitted entirely; the unified `Row` is the content.)
- Unified content (replaces both landscape and portrait branches):
  ```kotlin
  Row(modifier = Modifier.fillMaxSize().padding(inner)) {
      AnimatedVisibility(
          visible = sidebarVisible,
          enter = slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { -it } + fadeIn(tween(260, delayMillis = 80)),
          exit = fadeOut(tween(160)) + slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it }
      ) {
          FmSidebar(
              uiState = uiState,
              onNavigate = { vm.navigateTo(it) },
              onJump = { updateOperation(FmOperation.Jump(uiState.currentDir?.toString() ?: "")) },
              onPaste = { vm.requestPaste() },
              modifier = Modifier.fillMaxHeight()
          )
      }
      Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
          FmDenseBar(
              uiState = uiState,
              searchEnabled = !searchUi.running,
              filterQuery = filterQuery,
              onFilterQueryChange = { filterQuery = it },
              selectionMode = effectiveMultiSelect,
              sidebarVisible = sidebarVisible,
              onToggleSidebar = { sidebarVisible = !sidebarVisible },
              onBack = { vm.back() },
              onForward = { vm.forward() },
              onSortChange = { vm.setSortConfig(it) },
              onToggleSelectionMode = { localSelectionMode = true },
              onCloseSelectionMode = { localSelectionMode = false; vm.clearSelection() },
              onPaste = { vm.requestPaste() },
              onNewFolder = { updateOperation(FmOperation.Create) },
              onNewFile = { updateOperation(FmOperation.Create) },
              onImport = { vm.showImportFilesDialog() },
              onImportDir = { vm.showImportDirDialog() },
              onRefresh = { vm.refresh() },
              onToggleOrientation = onToggleOrientation,
              onJump = { updateOperation(FmOperation.Jump(uiState.currentDir?.toString() ?: "")) },
              onSearch = { vm.showSearchDialog() },
              onToggleHidden = { vm.toggleHidden() },
              onOpenTrash = onOpenTrash,
              onBrowseExternal = { vm.browseInExternalManager() },
              onExit = onExit,
              onCut = { vm.bulkCut() },
              onCopy = { vm.bulkCopy() },
              onDelete = { updateOperation(FmOperation.DeleteConfirm(uiState.selection.size)) },
              onSelectAll = { vm.selectAll() },
              onDeselect = { vm.clearSelection(); localSelectionMode = false },
              onCompress = { vm.bulkCompress() },
              onRangeSelectHelp = { updateOperation(FmOperation.RangeSelectHelp) },
              onRenameSelected = {
                  val selected = uiState.rawList?.entries?.firstOrNull { entryPathKey(it) in uiState.selection }
                  if (selected != null) updateOperation(FmOperation.Rename(selected))
              },
              onPropertySelected = {
                  val selected = uiState.rawList?.entries?.firstOrNull { entryPathKey(it) in uiState.selection }
                  if (selected != null) updateOperation(FmOperation.Property(selected))
              }
          )
          FmBreadcrumb(
              rawList = uiState.rawList,
              canBack = uiState.canBack,
              onNavigate = { vm.navigateTo(it) },
              onGoParent = { vm.goParent() },
              trailingCounts = countsText
          )
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
              MainContent(...unchanged...)
          }
      }
  }
  ```
  `entryPathKey` imported from `viewmodel/FmStateStore.kt` (`fun entryPathKey(entry: FmEntry): String`).
- Inline filter: add `filterQuery: String` to both `MainContent` and `EntryList` signatures (passed from `FmMainPage`; `EntryList` receives it via `itemContent` closure); compute `val visible = remember(state, uiState.sortConfig, uiState.showHidden, filterQuery) { applyVisibility(state.entries, uiState.sortConfig, uiState.showHidden).let { list -> if (filterQuery.isBlank()) list else list.filter { it.name.contains(filterQuery, ignoreCase = true) } } }`. Empty-state hint: when `filterQuery.isNotBlank()` and filtered list empty, show `EmptyBox(title = stringResource(R.string.generic_no_matching_items), hint = stringResource(R.string.fm_filter_hint))`; otherwise existing `fm_empty_dir` / `fm_empty_dir_hint`. Do NOT write the query into VM state or `visibleEntries`.
- Selection wiring: pass `effectiveMultiSelect` (not `uiState.multiSelect`) to `EntryList`/`FmEntryItem` (`multiSelect`), `EntryList`'s `onClick`/`onLongClick` predicates, and `EntryList`'s `onLongClick` in selection mode becomes a no-op (`{ _ -> }`, removing `updateOperation(FmOperation.BulkActions)`); `onClick` in selection mode keeps calling `vm.toggleSelection(entry)` (flips VM into multiSelect when needed).
- Dialogs: remove the `FmOperation.BulkActions -> FmBulkActionsDialog(...)` branch from `FmMainDialogs`; delete `BulkActions` from `FmOperation`; remove the `import ...FmBulkActionsDialog`.
- Delete `FmAppBar.kt` and `FmNavBars.kt` only after `grep -rn "FmAppBar\|FmBottomBar\|FmNavRail" $F` returns zero call sites.

- [ ] **Step 4: `FmBreadcrumb` trailing counts**

Add `trailingCounts: String? = null` as the last param before/after `modifier` (pin: after `modifier`). In the outer `Row`, after the scrollable `Row(weight(1f))`, if `trailingCounts != null` add:
```kotlin
Text(
    text = trailingCounts,
    style = MaterialTheme.typography.labelSmall,
    color = fmSecondaryTextColor(),
    maxLines = 1,
    modifier = Modifier.padding(end = 12.dp)
)
```
Import `fmSecondaryTextColor` from `ui.theme`.

- [ ] **Step 5: Remove `FmBulkActionsDialog` from `FmBulkConflictDialogs.kt`**

Delete `FmBulkActionsDialog` and its private `FmBulkActionItem` (lines ~60-165 of `ui/dialogs/FmBulkConflictDialogs.kt`) and any imports used only by them (`ModalBottomSheet`, `rememberBottomSheetState`, `SheetValue`, `ListItem`, `ListItemDefaults`, `ListItemColors`, `Painter`, `clickable` — verify each still used by `FmConflictDialog` before removing). Keep `FmConflictDialog` and all conflict dialogs untouched.

- [ ] **Step 6: Static verification**

```bash
cd /tmp/opencode/zl-fm-visuals
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -rn "FmAppBar\|FmBottomBar\|FmNavRail\|FmBulkActionsDialog\|FmOperation.BulkActions" $F || true   # expect no matches
test ! -f $F/ui/components/FmAppBar.kt && test ! -f $F/ui/components/FmNavBars.kt && echo deleted
grep -n "FmDenseBar(\|onImportDir\|onBrowseExternal\|onOpenTrash\|onExit\|onToggleOrientation\|onSearch\|onJump\|onPaste\|onRefresh\|onToggleHidden\|onSortChange" $F/ui/FmMainPage.kt
grep -n "vm\.\(back\|forward\|selectAll\|clearSelection\|bulkCopy\|bulkCut\|bulkCompress\|deleteSelected\|requestPaste\|refresh\|showSearchDialog\|toggleHidden\|setSortConfig\|goParent\)" $F/ui/FmMainPage.kt
grep -rn "FmConflictDialog" $F | head -5
grep -rn "FmSidebar(" $F/ui/FmMainPage.kt | wc -l    # exactly 1 (both orientations unified)
grep -rn "FmBreadcrumb(" $F/ui/FmMainPage.kt | wc -l # exactly 1
grep -n "fm_sort\|fm_toggle_orientation\|fm_selection_mode\|fm_close_selection\|fm_new_folder\|fm_new_file_action\|fm_import\"\|fm_filter_hint" ZalithLauncher/src/main/res/values/strings.xml
git diff --check
```
Expected: zero references to removed components; no `bottomBar`/`topBar` in `FmMainPage`; single sidebar/breadcrumb hosts; pickers (`safDirLauncher`, `safFilesLauncher`, `LaunchedEffect(intent)`) untouched; bracket/brace balance smoke on `FmDenseBar.kt`, `FmMainPage.kt`, `FmBreadcrumb.kt`, `FmBulkConflictDialogs.kt`. No local compile.

- [ ] **Step 7: Commit**

```bash
git add -A -- ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmDenseBar.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmAppBar.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmNavBars.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmBreadcrumb.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmBulkConflictDialogs.kt \
  ZalithLauncher/src/main/res/values/strings.xml
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): full Old-Zeryth dense bar layout, remove bottom bar and rail" -m "New FmDenseBar (normal + selection modes, inline filter, overflow with all old actions), unified sidebar-in-both-orientations layout, breadcrumb trailing counts, remove FmAppBar/FmNavBars/FmBulkActionsDialog." -- <same paths>
```

---

### Task 7 (Batch 6): Clipboard preview dialog

**Files:**
- Create: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmClipboardPreviewDialog.kt`
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/viewmodel/FileManagerViewModel.kt` (add `clearClipboard()` only)
- Modify: `ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt` (wire chip tap → dialog)
- Modify: `ZalithLauncher/src/main/res/values/strings.xml` (clipboard dialog keys)

**Interfaces:**
- Consumes: `FmClipboard(sources: List<Path>, isCut: Boolean)`; `FileManagerViewModel.requestPaste()` (:234); `FmStateStore.setClipboard(cb: FmClipboard?)` (`FmStateStore.kt:130`); `FmSidebar(..., onJump, onPaste, ...)` (unchanged); `FmOperation` sealed interface.
- Produces:
  - In `FileManagerViewModel` (next to `cutEntry`, ~line 233):
    ```kotlin
    fun clearClipboard() {
        store.setClipboard(null)
    }
    ```
  - `@Composable fun FmClipboardPreviewDialog(clipboard: FmClipboard, destinationName: String, onPaste: () -> Unit, onClear: () -> Unit, onDismiss: () -> Unit)` in `ui/dialogs/FmClipboardPreviewDialog.kt`.
  - `FmOperation` gains `data object ClipboardPreview : FmOperation`.

- [ ] **Step 1: Add clipboard strings**

In `values/strings.xml`: `fm_clipboard_title_cut`="Cut clipboard", `fm_clipboard_title_copy`="Copied clipboard", `fm_clipboard_more`="…and %d more", `fm_clipboard_destination`="Destination: %s", `fm_clipboard_clear`="Clear clipboard", `fm_clipboard_paste_here`="Paste here". Reuse `generic_paste`, `generic_cancel`, `generic_close`, `fm_cut`, `generic_copied`.

- [ ] **Step 2: Add `FileManagerViewModel.clearClipboard()`**

Exact one-function addition as above (no other VM/state/logic edits).

- [ ] **Step 3: Create `FmClipboardPreviewDialog.kt`**

Follow Old `BuiltInFileManager.kt:1085-1170` adapted to the current model (Path list, no `File`):
- Material3 `AlertDialog(onDismissRequest = onDismiss, ...)`:
  - `icon`: `Icon(if (clipboard.isCut) R.drawable.ic_file_copy_filled else R.drawable.ic_copy_all_outlined, contentDescription = null, tint = MaterialTheme.colorScheme.primary)`.
  - `title`: `stringResource(if (clipboard.isCut) R.string.fm_clipboard_title_cut else R.string.fm_clipboard_title_copy)`.
  - `text`: `Column(verticalArrangement = Arrangement.spacedBy(4.dp))`:
    - metadata line: `Text(stringResource(R.string.fm_count_selected, clipboard.sources.size), style = bodySmall, color = onSurfaceVariant)`
    - `clipboard.sources.take(5).forEach { path -> Row(...) { Icon(painterResource(R.drawable.ic_description_outlined), null, Modifier.size(16.dp), tint = LocalContentColor.current.copy(alpha = 0.7f)); Text(text = path.fileName?.toString() ?: path.toString(), style = bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)) } }` — fixed glyph, **no filesystem access** in the dialog.
    - if `clipboard.sources.size > 5`: `Text(stringResource(R.string.fm_clipboard_more, clipboard.sources.size - 5), style = bodySmall, color = onSurfaceVariant.copy(alpha = 0.6f))`
    - destination line: `Text(stringResource(R.string.fm_clipboard_destination, destinationName), style = bodySmall, color = onSurfaceVariant)`
  - `confirmButton`: `TextButton(onClick = { onPaste() }) { Text(stringResource(R.string.fm_clipboard_paste_here)) }`
  - `dismissButton`: `Row { TextButton(onClick = { onClear() }) { Text(stringResource(R.string.fm_clipboard_clear)) }; TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.generic_cancel)) } }`

- [ ] **Step 4: Wire chip tap and dialog in `FmMainPage`**

- Add `data object ClipboardPreview : FmOperation` to the sealed interface.
- In the unified layout, `FmSidebar(... onPaste = { updateOperation(FmOperation.ClipboardPreview) } ...)` (idle chip tap stays `onJump` → Jump dialog; sidebar signature unchanged).
- In `FmMainDialogs`' `when (operation)` add:
  ```kotlin
  FmOperation.ClipboardPreview -> {
      val cb = uiState.clipboard
      if (cb == null) {
          updateOperation(FmOperation.None)
      } else {
          FmClipboardPreviewDialog(
              clipboard = cb,
              destinationName = uiState.currentDir?.fileName?.toString() ?: rootLabel,
              onPaste = {
                  updateOperation(FmOperation.None)
                  vm.requestPaste()
              },
              onClear = {
                  vm.clearClipboard()
                  updateOperation(FmOperation.None)
              },
              onDismiss = { updateOperation(FmOperation.None) }
          )
      }
  }
  ```
  (`rootLabel` must be computed in `FmMainPage` and passed to `FmMainDialogs` or fallback inline `stringResource(R.string.fm_sidebar_root_folder)` inside the branch — pin: fallback inline in the branch since `FmMainDialogs` already is composable.)

- [ ] **Step 5: Static verification**

```bash
cd /tmp/opencode/zl-fm-visuals
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -n "fun clearClipboard\|setClipboard(null)" $F/viewmodel/FileManagerViewModel.kt
git diff -- $F/viewmodel/FileManagerViewModel.kt | head -40            # expect only clearClipboard addition
grep -n "ClipboardPreview\|FmClipboardPreviewDialog" $F/ui/FmMainPage.kt
grep -rn "Files\.\|File(" $F/ui/dialogs/FmClipboardPreviewDialog.kt || true   # expect no FS access
grep -n "fm_clipboard_" ZalithLauncher/src/main/res/values/strings.xml
git diff --check
```
Expected: VM diff one function; dialog has no filesystem calls; new keys present in `values/strings.xml` only; bracket/brace balance smoke passes on both touched/new files.

- [ ] **Step 6: Commit**

```bash
git add -- ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmClipboardPreviewDialog.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/viewmodel/FileManagerViewModel.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmMainPage.kt \
  ZalithLauncher/src/main/res/values/strings.xml
git -c user.name=Rami1l -c user.email=johnrenonasuncion@gmail.com commit -m "feat(filemanager): clipboard preview dialog" -m "FmClipboardPreviewDialog with 5-item preview, destination, Paste/Clear/Cancel; VM clearClipboard() delegates to FmStateStore.setClipboard(null); sidebar clipboard chip opens dialog." -- <same paths>
```

---

### Task 8 (Batch 7): Verification closure

**Files:**
- No source changes expected. Fix-forward commits allowed on failure (never amend/force-push; max 2 fix rounds).

**Interfaces:**
- Consumes: Tasks 5-7 outputs. Produces: pushed branch (updates PR #117) + green Build CI run.

- [ ] **Step 1: Full-branch static audits**

Phase 2 diff vs `7f25ad9c0`:
```bash
cd /tmp/opencode/zl-fm-visuals
git diff --name-status 7f25ad9c0..HEAD
```
Expected Phase 2 paths only: `FmIcons.kt`, `FmEntryItem.kt`, `FmDenseBar.kt` (new), `FmMainPage.kt`, `FmBreadcrumb.kt`, `FmBulkConflictDialogs.kt`, `FmClipboardPreviewDialog.kt` (new), `FmSidebar.kt` (only if touched), `FileManagerViewModel.kt` (clearClipboard only), `FmAppBar.kt` (deleted), `FmNavBars.kt` (deleted), `res/values/strings.xml`, plus the 2 docs. FAIL if any `.github/`, locale strings, `logic/`, other `viewmodel/` files, `FmTrashScreen.kt`, `FmEditorScreen.kt`, `FmSearchDialog.kt`, `FmCardPosition.kt`, or Gradle file appears.

Whole branch vs `origin/Zeryth-Main`:
```bash
git diff --name-only origin/Zeryth-Main..HEAD
git diff --check origin/Zeryth-Main..HEAD
grep -rn "com.movtery" ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager || true
grep -rn "<<<<<<<\|>>>>>>>" ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager || true
git diff 7f25ad9c0..HEAD --stat -- ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmTrashScreen.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/FmEditorScreen.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/dialogs/FmSearchDialog.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/ui/components/FmNavBars.kt \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/viewmodel \
  ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager/logic
  # expected: ONLY FileManagerViewModel.kt (clearClipboard) + FmNavBars.kt (deleted file); trash/editor/search/logic must not appear
```
Zero-reference proofs for deleted symbols:
```bash
F=ZalithLauncher/src/main/java/android/zeryth/launcher/filemanager
grep -rn "FmAppBar\|FmBottomBar\|FmNavRail\|FmBulkActionsDialog\|FmOperation.BulkActions" $F || echo "zero refs"
test ! -f $F/ui/components/FmAppBar.kt && test ! -f $F/ui/components/FmNavBars.kt && echo "deleted files absent"
grep -rn "FmConflictDialog\|FmTrashRestoreConflict" $F/ui/dialogs/FmBulkConflictDialogs.kt | head -3   # conflict dialogs intact
grep -rn "FmIcons.IconFor" $F --include=*.kt                                                         # FmEntryItem, FmTrashScreen, FmSearchDialog only
```
Function-loss re-grep (mapping table homes all reachable):
```bash
grep -n "onImportDir\|onBrowseExternal\|onOpenTrash\|onExit\|onSearch\|onJump\|onPaste\|onRefresh\|onToggleHidden\|onToggleOrientation\|onSortChange\|onNewFolder\|onNewFile\|onImport\b" $F/ui/FmMainPage.kt $F/ui/components/FmDenseBar.kt | wc -l
grep -n "vm\.\(back\|forward\|selectAll\|clearSelection\|bulkCopy\|bulkCut\|bulkCompress\|requestPaste\|refresh\|showSearchDialog\|toggleHidden\|setSortConfig\|showImportFilesDialog\|showImportDirDialog\|browseInExternalManager\|clearClipboard\)" $F/ui/FmMainPage.kt
grep -n "FmOperation\.\(DeleteConfirm\|Rename\|Property\|Row\|RangeSelectHelp\|Create\|Jump\|ClipboardPreview\|EditConfirm\)" $F/ui/FmMainPage.kt
grep -n "onProperty\|onDelete\|onRename\|onShare\|onExtract\|onCompress\|onCopy\|onCut\|onEdit" $F/ui/components/FmEntryItem.kt
```
Expected: every mapped callback/func appears reachable; `FmOperation.DeleteConfirm` still connects to `vm.deleteSelected`; bracket/brace balance smoke on all Phase 2 touched/new `.kt`.

- [ ] **Step 2: Push (updates PR #117; no force)**

```bash
cd /tmp/opencode/zl-fm-visuals && git push origin feat/filemanager-oldzeryth-visuals
```

- [ ] **Step 3: Watch Build CI**

```bash
RUN=$(gh run list -R ZerythLauncher/Zeryth-Launcher --branch feat/filemanager-oldzeryth-visuals --workflow push_ci.yml --limit 1 --json databaseId -q '.[0].databaseId')
gh run watch "$RUN" -R ZerythLauncher/Zeryth-Launcher --exit-status
```
(Use `-R ZerythLauncher/Zeryth-Launcher` explicitly — `gh` otherwise resolves the upstream `ZalithLauncher/ZalithLauncher2`.) Expected: `assembleRelease` + crashdoctor tests green. If red: fix forward with a new commit (`fix(filemanager): ...`), push, re-watch; max 2 rounds, then stop and report run ids/urls, failing step, and error lines. Do not edit workflow files (crashdoctor-filter caveat stands: `FmTitleFallbackTest` is not run by CI).

- [ ] **Step 4: Manual device-verify checklist (manual, NOT CI)**

- [ ] Dense bar normal mode: sidebar toggle, back/forward disabled states, sort menu, inline filter narrows list locally and clears on navigation, selection-mode toggle, paste when clipboard present, New Folder, New File, Import, refresh, orientation toggle, overflow items (Jump, Import Directory, Browse external, Search recursive, Show hidden, Trash, Exit).
- [ ] Dense bar selection mode: close exits, count text, Cut/Copy/Delete (confirm dialog → trash/permanent choice works), Select-all, Deselect, overflow Rename/Properties (single selection only)/Compress/Range-select help.
- [ ] No bottom bar / nav rail anywhere; landscape shows sidebar (toggle works) + dense bar + breadcrumb + grid; narrow landscape grid columns recompute with 180dp sidebar.
- [ ] Sidebar both orientations: toggle state persists across rotation; `<600dp` default collapsed; shortcuts and storage footer behave as Phase 1.
- [ ] Cards: outlined icons everywhere (documented gaps: APK/audio/video), trailing info opens Property, trailing more opens 1-column menu with all ops (list mode); grid mode hides trailing buttons but click/long-press menu still opens.
- [ ] Inline filter + recursive SearchDialog both work; filtered-empty shows "no matching items" state.
- [ ] Clipboard chip opens preview dialog, Paste runs existing paste/conflict flow, Clear empties clipboard and chip returns to Current folder.
- [ ] Breadcrumb counts shown trailing; breadcrumb navigation/back-step unchanged.
- [ ] Dark/light: dense bar, cards, sidebar legible; trash/editor/search unchanged (bare 32dp icons).
- [ ] Pull-to-refresh, swipe-range-select, edge-back gesture, locate-highlight still work.

- [ ] **Step 5: Record results**

Post CI run URL, green steps (arm64 assembleRelease + Crash Doctor unit tests), fix commits if any, and the device checklist outcome in the task report.
