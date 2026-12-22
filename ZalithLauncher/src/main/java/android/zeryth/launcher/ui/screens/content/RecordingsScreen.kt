/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.ui.screens.content

import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.video.videoFrameMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.zeryth.launcher.R
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.AppAlertDialog
import android.zeryth.launcher.ui.components.BackgroundCard
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.RecordingPlayerOverlay
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.theme.itemColor
import android.zeryth.launcher.ui.theme.onItemColor
import android.zeryth.launcher.utils.file.formatFileSize
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.string.getMessageOrToString
import android.zeryth.launcher.viewmodel.ScreenBackStackViewModel

private const val TAG = "RecordingsScreen"

/** 每次从 MediaStore 读取的录像数量 */
private const val PAGE_SIZE = 50

/** 录像写入的相对目录名，查询时按子串匹配 */
private const val RECORDINGS_DIR_MATCH = "%Zeryth Recordings%"

/** 录像文件的 MIME 类型 */
private const val RECORDINGS_MIME = "video/mp4"

// ────────────────────────────────────────────────────── Data model ──────────

/**
 * 一条录像记录，来自 MediaStore 的视频集合
 */
data class RecordingEntry(
    val uri: Uri,
    val id: Long,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
    /** 仅 Android 9 及以下使用，Android 10 起该列已废弃 */
    val dataPath: String?
) {
    val title: String get() = displayName.removeSuffixIgnoringCase(".mp4")
}

private fun String.removeSuffixIgnoringCase(suffix: String): String =
    if (endsWith(suffix, ignoreCase = true)) dropLast(suffix.length) else this

/** 录像列表的排序方式 */
private enum class RecordingSort(@StringRes val textRes: Int) {
    Newest(R.string.recordings_sort_newest),
    Oldest(R.string.recordings_sort_oldest),
    Size(R.string.recordings_sort_size),
    Duration(R.string.recordings_sort_duration),
    Name(R.string.recordings_sort_name)
}

// ────────────────────────────────────────────────────── Browser state ───────

/**
 * 录像浏览器的分页状态。
 *
 * 每次排序、搜索或刷新都会递增 [generation]，旧查询返回后因为代次不符而丢弃，
 * 避免慢查询覆盖新结果。
 */
@Stable
private class RecordingsBrowserState(
    private val context: Context,
    private val scope: kotlinx.coroutines.CoroutineScope
) {
    var sort by mutableStateOf(RecordingSort.Newest)
        private set
    var search by mutableStateOf("")
        private set
    var entries by mutableStateOf<List<RecordingEntry>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var totalCount by mutableIntStateOf(0)
        private set
    var totalSize by mutableLongStateOf(0L)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var generation = 0
    private var loadedOffset = 0
    private var pageJob: Job? = null

    fun updateSort(value: RecordingSort) {
        if (sort == value) return
        sort = value
        reload()
    }

    fun updateSearch(value: String) {
        val trimmed = value.trim()
        if (search == trimmed) return
        search = trimmed
        reload()
    }

    fun refresh() = reload()

    fun reload() {
        generation++
        pageJob?.cancel()
        entries = emptyList()
        hasMore = false
        loading = true
        errorMessage = null
        loadedOffset = 0

        val gen = generation
        val currentSort = sort
        val currentSearch = search
        pageJob = scope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    queryRecordingsSummary(context, currentSearch)
                }
                if (gen != generation) return@launch
                totalCount = summary.first
                totalSize = summary.second

                val page = withContext(Dispatchers.IO) {
                    queryRecordingsPage(context, currentSort, currentSearch, 0, PAGE_SIZE)
                }
                if (gen != generation) return@launch
                entries = page.entries
                loadedOffset = page.entries.size
                hasMore = !page.isComplete && page.entries.size == PAGE_SIZE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    Logger.error(TAG, "Failed to query recordings", e)
                    errorMessage = e.getMessageOrToString()
                }
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    fun loadMore() {
        if (loading || !hasMore) return

        val gen = generation
        val currentSort = sort
        val currentSearch = search
        val offset = loadedOffset
        loading = true
        pageJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    queryRecordingsPage(context, currentSort, currentSearch, offset, PAGE_SIZE)
                }
                if (gen != generation) return@launch
                val existing = entries.mapTo(HashSet()) { it.id }
                val newEntries = page.entries.filterNot { it.id in existing }
                entries = entries + newEntries
                loadedOffset += page.entries.size
                // 若 provider 忽略了 OFFSET 而返回重复页，停止继续加载，避免死循环
                hasMore = !page.isComplete &&
                        page.entries.size == PAGE_SIZE &&
                        newEntries.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    Logger.error(TAG, "Failed to load more recordings", e)
                    errorMessage = e.getMessageOrToString()
                    // 避免滚动监听反复触发同一个失败请求
                    hasMore = false
                }
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    fun onEntryDeleted(entry: RecordingEntry) {
        if (entries.none { it.id == entry.id }) return
        entries = entries.filterNot { it.id == entry.id }
        loadedOffset = (loadedOffset - 1).coerceAtLeast(0)
        totalCount = (totalCount - 1).coerceAtLeast(0)
        totalSize = (totalSize - entry.sizeBytes).coerceAtLeast(0L)
    }

    fun onEntryRenamed(entry: RecordingEntry, newName: String) {
        entries = entries.map {
            if (it.id != entry.id) {
                it
            } else {
                it.copy(
                    displayName = newName,
                    // Android 9 及以下后续操作仍需要新的文件路径
                    dataPath = it.dataPath?.let { old ->
                        File(File(old).parentFile, newName).absolutePath
                    }
                )
            }
        }
    }
}

// ────────────────────────────────────────────────────── Screen ─────────────

@Composable
fun RecordingsScreen(backStackViewModel: ScreenBackStackViewModel) {
    BaseScreen(
        screenKey = NormalNavKey.Recordings,
        currentKey = backStackViewModel.mainScreen.currentKey
    ) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val browser = remember {
            RecordingsBrowserState(context.applicationContext, scope)
        }

        var searchInput by remember { mutableStateOf("") }
        var renameTarget by remember { mutableStateOf<RecordingEntry?>(null) }
        var deleteTarget by remember { mutableStateOf<RecordingEntry?>(null) }
        var playingEntry by remember { mutableStateOf<RecordingEntry?>(null) }

        LaunchedEffect(Unit) { browser.refresh() }

        // 搜索输入防抖，真正查询在 RecordingsBrowserState 中重置分页
        LaunchedEffect(searchInput) {
            delay(300)
            browser.updateSearch(searchInput)
        }

        val listState = rememberLazyListState()
        LaunchedEffect(browser.sort, browser.search) {
            // 排序或搜索变化后回到列表顶部
            if (listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
        }
        LaunchedEffect(listState, browser.hasMore, browser.loading, browser.entries.size) {
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            }
                .distinctUntilChanged()
                .collect { lastVisible ->
                    if (browser.hasMore &&
                        !browser.loading &&
                        lastVisible >= browser.entries.size - 4
                    ) {
                        browser.loadMore()
                    }
                }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(all = 12.dp)
        ) {
            BackgroundCard(
                modifier = Modifier.fillMaxSize(),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                RecordingsHeader(
                    browser = browser,
                    searchInput = searchInput,
                    onSearchInputChange = { searchInput = it }
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val error = browser.errorMessage
                    when {
                        error != null && browser.entries.isEmpty() -> {
                            RecordingsError(
                                message = error,
                                onRetry = { browser.refresh() }
                            )
                        }
                        browser.entries.isEmpty() && browser.loading -> {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        browser.entries.isEmpty() -> {
                            RecordingsEmpty(
                                isSearching = browser.search.isNotEmpty(),
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        else -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = 4.dp,
                                    bottom = 8.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(
                                    items = browser.entries,
                                    key = { it.id }
                                ) { entry ->
                                    RecordingCard(
                                        entry = entry,
                                        onPlay = { playingEntry = entry },
                                        onShare = { shareRecording(context, entry) },
                                        onRename = { renameTarget = entry },
                                        onReveal = { revealRecording(context, entry) },
                                        onDelete = { deleteTarget = entry }
                                    )
                                }

                                if (browser.hasMore) {
                                    item(key = "load_more") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (browser.loading) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(28.dp)
                                                )
                                            } else {
                                                TextButton(onClick = { browser.loadMore() }) {
                                                    Text(stringResource(R.string.recordings_load_more))
                                                }
                                            }
                                        }
                                    }
                                }

                                browser.errorMessage?.let { message ->
                                    item(key = "error") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = message,
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            TextButton(onClick = { browser.refresh() }) {
                                                Text(stringResource(R.string.generic_retry))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ── Rename dialog ─────────────────────────────────────────────────────
        renameTarget?.let { entry ->
            var name by remember(entry.id) { mutableStateOf(entry.title) }
            var renaming by remember(entry.id) { mutableStateOf(false) }

            AppAlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text(stringResource(R.string.recordings_rename)) },
                text = {
                    Column {
                        Text(
                            text = stringResource(R.string.recordings_rename_hint),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SimpleTextInputField(
                            modifier = Modifier.fillMaxWidth(),
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !renaming,
                        onClick = {
                            val target = sanitizeRecordingName(name)
                            if (target == null) {
                                Toast.makeText(
                                    context,
                                    R.string.recordings_rename_invalid,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                renaming = true
                                scope.launch(Dispatchers.IO) {
                                    val result = runCatching {
                                        renameRecording(context, entry, target)
                                    }.getOrDefault(RenameResult.Failed)
                                    withContext(Dispatchers.Main) {
                                        renaming = false
                                        when (result) {
                                            RenameResult.Success -> {
                                                browser.onEntryRenamed(entry, target)
                                                renameTarget = null
                                                Toast.makeText(
                                                    context,
                                                    R.string.recordings_rename_success,
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            RenameResult.Exists -> Toast.makeText(
                                                context,
                                                R.string.recordings_rename_exists,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            RenameResult.Failed -> Toast.makeText(
                                                context,
                                                R.string.recordings_rename_failed,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.generic_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { renameTarget = null }) {
                        Text(stringResource(R.string.generic_cancel))
                    }
                }
            )
        }

        // ── Delete dialog ─────────────────────────────────────────────────────
        deleteTarget?.let { entry ->
            AppAlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text(stringResource(R.string.recordings_delete_title)) },
                text = {
                    Text(stringResource(R.string.recordings_delete_message, entry.displayName))
                },
                confirmButton = {
                    Button(
                        onClick = {
                            deleteTarget = null
                            scope.launch(Dispatchers.IO) {
                                val deleted = deleteRecording(context, entry)
                                withContext(Dispatchers.Main) {
                                    if (deleted) {
                                        browser.onEntryDeleted(entry)
                                        Toast.makeText(
                                            context,
                                            R.string.recordings_delete_success,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.recordings_delete_failed,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.generic_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) {
                        Text(stringResource(R.string.generic_cancel))
                    }
                }
            )
        }

        // ── Player overlay ────────────────────────────────────────────────────
        playingEntry?.let { entry ->
            RecordingPlayerOverlay(
                uri = entry.uri,
                title = entry.title,
                mediaId = entry.id,
                onDismiss = { playingEntry = null },
                onShare = { shareRecording(context, entry) },
                onDelete = {
                    playingEntry = null
                    deleteTarget = entry
                }
            )
        }
    }
}

// ────────────────────────────────────────────────────── Header ─────────────

@Composable
private fun RecordingsHeader(
    browser: RecordingsBrowserState,
    searchInput: String,
    onSearchInputChange: (String) -> Unit
) {
    CardTitleLayout {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    var expanded by remember { mutableStateOf(false) }
                    IconButton(onClick = { expanded = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_sort),
                            contentDescription = stringResource(R.string.sort_by)
                        )
                    }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        RecordingSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(stringResource(option.textRes)) },
                                onClick = {
                                    expanded = false
                                    browser.updateSort(option)
                                },
                                trailingIcon = if (option == browser.sort) {
                                    {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check),
                                            contentDescription = null
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }

                SimpleTextInputField(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp),
                    value = searchInput,
                    onValueChange = onSearchInputChange,
                    hint = {
                        Text(
                            text = stringResource(R.string.generic_search),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    singleLine = true
                )

                IconButton(onClick = { browser.refresh() }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.generic_refresh)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.recordings_library_summary,
                        browser.totalCount,
                        formatFileSize(browser.totalSize)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ────────────────────────────────────────────────────── Card ────────────────

@Composable
private fun RecordingCard(
    entry: RecordingEntry,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onReveal: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onPlay,
                onLongClick = { menuExpanded = true }
            ),
        shape = MaterialTheme.shapes.large,
        color = itemColor(),
        contentColor = onItemColor()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RecordingThumbnail(
                entry = entry,
                modifier = Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 9f)
                    .clip(MaterialTheme.shapes.small)
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildMetadataText(entry),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = null
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recordings_play)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_play_arrow_filled),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onPlay()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recordings_share)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_share_filled),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recordings_rename)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_outlined),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recordings_reveal)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder_outlined),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onReveal()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.generic_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete_outlined),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordingThumbnail(
    entry: RecordingEntry,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val request = remember(entry.id, entry.dateAddedSec, entry.sizeBytes) {
        ImageRequest.Builder(context)
            .data(entry.uri)
            // 1 秒处的画面通常比首帧更有辨识度
            .videoFrameMillis(1_000L)
            // 只解码缩略图尺寸；同时避免把整段视频写进 Coil 的磁盘缓存
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_videocam_outlined),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(28.dp)
        )
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

// ────────────────────────────────────────────────────── States ─────────────

@Composable
private fun RecordingsEmpty(
    isSearching: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_videocam_outlined),
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = if (isSearching) {
                stringResource(R.string.generic_no_matching_items)
            } else {
                stringResource(R.string.recordings_empty)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RecordingsError(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.recordings_query_failed),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.generic_retry))
        }
    }
}

// ────────────────────────────────────────────────────── MediaStore ─────────

private data class RecordingsSelection(
    val selection: String,
    val args: Array<String>
)

/**
 * Android 10 起使用 RELATIVE_PATH 与 IS_PENDING；
 * Android 9 及以下没有这两列，退回使用 DATA 路径过滤。
 */
@Suppress("DEPRECATION")
private fun recordingsSelection(search: String): RecordingsSelection {
    val parts = mutableListOf<String>()
    val args = mutableListOf<String>()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        parts += "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        args += RECORDINGS_DIR_MATCH
        parts += "${MediaStore.Video.Media.IS_PENDING} = 0"
    } else {
        parts += "${MediaStore.Video.Media.DATA} LIKE ?"
        args += RECORDINGS_DIR_MATCH
    }

    val query = search.trim()
    if (query.isNotEmpty()) {
        parts += "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ? ESCAPE '\\'"
        args += "%${escapeLike(query)}%"
    }

    return RecordingsSelection(
        selection = parts.joinToString(" AND "),
        args = args.toTypedArray()
    )
}

private fun escapeLike(value: String): String = buildString {
    for (char in value) {
        if (char == '\\' || char == '%' || char == '_') append('\\')
        append(char)
    }
}

@Suppress("DEPRECATION")
private fun recordingsProjection(): Array<String> = buildList {
    add(MediaStore.Video.Media._ID)
    add(MediaStore.Video.Media.DISPLAY_NAME)
    add(MediaStore.Video.Media.DURATION)
    add(MediaStore.Video.Media.SIZE)
    add(MediaStore.Video.Media.DATE_ADDED)
    add(MediaStore.Video.Media.WIDTH)
    add(MediaStore.Video.Media.HEIGHT)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        add(MediaStore.Video.Media.DATA)
    }
}.toTypedArray()

private fun recordingsSortOrder(sort: RecordingSort): String {
    val id = MediaStore.Video.Media._ID
    return when (sort) {
        RecordingSort.Newest ->
            "${MediaStore.Video.Media.DATE_ADDED} DESC, $id DESC"
        RecordingSort.Oldest ->
            "${MediaStore.Video.Media.DATE_ADDED} ASC, $id ASC"
        RecordingSort.Size ->
            "${MediaStore.Video.Media.SIZE} DESC, $id DESC"
        RecordingSort.Duration ->
            "${MediaStore.Video.Media.DURATION} DESC, $id DESC"
        RecordingSort.Name ->
            "${MediaStore.Video.Media.DISPLAY_NAME} ASC, $id ASC"
    }
}

/**
 * 分页查询结果
 * @param isComplete 是否已经取得全部结果（旧版 provider 不支持分页时为 true）
 */
private data class RecordingsPage(
    val entries: List<RecordingEntry>,
    val isComplete: Boolean
)

/**
 * 分页查询录像。
 *
 * 使用 API 26 起的 Bundle 查询参数传递 LIMIT/OFFSET，
 * ContentProvider 的默认实现会把它们附加到 SQL 语句上。
 */
@Suppress("DEPRECATION")
private fun queryRecordingsPage(
    context: Context,
    sort: RecordingSort,
    search: String,
    offset: Int,
    limit: Int
): RecordingsPage {
    val selection = recordingsSelection(search)
    val queryArgs = Bundle().apply {
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection.selection)
        putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selection.args)
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, recordingsSortOrder(sort))
        putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
        putInt(android.content.ContentResolver.QUERY_ARG_OFFSET, offset)
    }

    val result = mutableListOf<RecordingEntry>()
    val resolver = context.contentResolver
    val contentUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val projection = recordingsProjection()
    var usedFallback = false
    val cursor = try {
        resolver.query(contentUri, projection, queryArgs, null)
    } catch (e: Exception) {
        // 个别旧版 MediaProvider 不支持 Bundle 查询参数；第一页退回无分页查询
        if (offset == 0) {
            Logger.warning(TAG, "Bundle query failed, falling back to unpaged query", e)
            usedFallback = true
            resolver.query(
                contentUri,
                projection,
                selection.selection,
                selection.args,
                recordingsSortOrder(sort)
            )
        } else {
            throw e
        }
    }
    cursor?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
        val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
        val dateCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
        val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
        val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
        @Suppress("DEPRECATION")
        val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            result += RecordingEntry(
                uri = ContentUris.withAppendedId(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    id
                ),
                id = id,
                displayName = cursor.getString(nameCol) ?: "recording.mp4",
                durationMs = durationCol.takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L,
                sizeBytes = sizeCol.takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L,
                dateAddedSec = dateCol.takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L,
                width = widthCol.takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: 0,
                height = heightCol.takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: 0,
                dataPath = dataCol.takeIf { it >= 0 }?.let { cursor.getString(it) }
            )
        }
    }
    return RecordingsPage(
        entries = result,
        isComplete = usedFallback
    )
}

/**
 * 统计当前匹配的录像总数与总大小。
 *
 * 只查询 SIZE 一列，再在内存里聚合：部分 MediaStore 实现会拒绝 SUM() 这类投影表达式，
 * 单列查询在各版本上都稳定。
 */
private fun queryRecordingsSummary(context: Context, search: String): Pair<Int, Long> {
    val selection = recordingsSelection(search)
    var count = 0
    var size = 0L

    context.contentResolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Video.Media.SIZE),
        selection.selection,
        selection.args,
        null
    )?.use { cursor ->
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
        while (cursor.moveToNext()) {
            count++
            size += cursor.getLong(sizeCol)
        }
    }
    return count to size
}

// ────────────────────────────────────────────────────── Actions ────────────

private sealed interface RenameResult {
    data object Success : RenameResult
    data object Exists : RenameResult
    data object Failed : RenameResult
}

/**
 * 校验并规范化用户输入的文件名。
 * @return 合法的 "name.mp4"，非法时返回 null
 */
private fun sanitizeRecordingName(raw: String): String? {
    var base = raw.trim()
    while (base.endsWith(".mp4", ignoreCase = true)) {
        base = base.dropLast(4).trim()
    }
    if (base.isEmpty() || base == "." || base == "..") return null
    if (base.any { it in "/\\:*?\"<>|" || it == '\u0000' }) return null
    return "$base.mp4"
}

private fun renameRecording(
    context: Context,
    entry: RecordingEntry,
    newName: String
): RenameResult {
    if (newName == entry.displayName) return RenameResult.Success

    val resolver = context.contentResolver

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val relativePath = resolver.query(
            entry.uri,
            arrayOf(MediaStore.Video.Media.RELATIVE_PATH),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: return RenameResult.Failed

        if (recordingNameExists(resolver, newName, relativePath, entry.id)) {
            return RenameResult.Exists
        }

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, newName)
        }
        return if (resolver.update(entry.uri, values, null, null) > 0) {
            RenameResult.Success
        } else {
            RenameResult.Failed
        }
    }

    // Android 9 及以下：MediaStore 只提供 DATA 路径，需要直接重命名文件
    @Suppress("DEPRECATION")
    val oldPath = entry.dataPath ?: return RenameResult.Failed
    val oldFile = File(oldPath)
    val parent = oldFile.parentFile ?: return RenameResult.Failed
    val newFile = File(parent, newName)

    if (newFile.exists()) return RenameResult.Exists

    if (!oldFile.renameTo(newFile)) return RenameResult.Failed

    @Suppress("DEPRECATION")
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, newName)
        put(MediaStore.Video.Media.DATA, newFile.absolutePath)
    }
    val updated = runCatching { resolver.update(entry.uri, values, null, null) }
        .getOrDefault(0)
    if (updated <= 0) {
        // 行更新失败时删除指向旧路径的旧行，并让媒体库重新扫描新文件
        runCatching { resolver.delete(entry.uri, null, null) }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(newFile.absolutePath),
            arrayOf(RECORDINGS_MIME),
            null
        )
    }
    return RenameResult.Success
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun recordingNameExists(
    resolver: android.content.ContentResolver,
    name: String,
    relativePath: String,
    excludeId: Long
): Boolean {
    val selection = "${MediaStore.Video.Media.DISPLAY_NAME} = ? AND " +
            "${MediaStore.Video.Media.RELATIVE_PATH} = ? AND " +
            "${MediaStore.Video.Media._ID} != ?"

    return resolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Video.Media._ID),
        selection,
        arrayOf(name, relativePath, excludeId.toString()),
        null
    )?.use { it.count > 0 } ?: false
}

private fun deleteRecording(context: Context, entry: RecordingEntry): Boolean =
    runCatching {
        context.contentResolver.delete(entry.uri, null, null) > 0
    }.getOrDefault(false)

private fun recordingMimeType(context: Context, entry: RecordingEntry): String =
    runCatching { context.contentResolver.getType(entry.uri) }.getOrNull() ?: RECORDINGS_MIME

private fun shareRecording(context: Context, entry: RecordingEntry) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = recordingMimeType(context, entry)
        putExtra(Intent.EXTRA_STREAM, entry.uri)
        clipData = ClipData.newUri(context.contentResolver, entry.displayName, entry.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, null))
    }.onFailure {
        Toast.makeText(context, R.string.recordings_share_failed, Toast.LENGTH_SHORT).show()
    }
}

private fun revealRecording(context: Context, entry: RecordingEntry) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(entry.uri, recordingMimeType(context, entry))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, R.string.recordings_reveal_failed, Toast.LENGTH_SHORT).show()
    }
}

private fun buildMetadataText(entry: RecordingEntry): String {
    val parts = buildList {
        formatDuration(entry.durationMs).takeIf { it.isNotEmpty() }?.let { add(it) }
        if (entry.sizeBytes > 0) add(formatFileSize(entry.sizeBytes))
        if (entry.width > 0 && entry.height > 0) add("${entry.width}×${entry.height}")
        if (entry.dateAddedSec > 0) {
            add(
                SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    .format(Date(entry.dateAddedSec * 1000L))
            )
        }
    }
    return parts.joinToString(" · ")
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return ""
    val sec = ms / 1000L
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
