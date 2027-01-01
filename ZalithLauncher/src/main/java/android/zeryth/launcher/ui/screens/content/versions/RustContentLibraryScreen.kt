package android.zeryth.launcher.ui.screens.content.versions

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModLoader
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.setting.MiscSettings
import android.zeryth.launcher.ui.AndroidStringText
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.EdgeDirection
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.LittleTextLabel
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.TooltipIconButton
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.marquee
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.elements.SortByDropdownMenu
import android.zeryth.launcher.ui.screens.content.elements.SortByEnum
import android.zeryth.launcher.ui.screens.content.versions.elements.ByteArrayIcon
import android.zeryth.launcher.ui.screens.content.versions.elements.ModStateFilter
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.ui.theme.itemColor
import android.zeryth.launcher.ui.theme.onItemColor
import android.zeryth.launcher.utils.animation.getAnimateTween
import android.zeryth.launcher.utils.file.formatFileSize
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.string.isNotEmptyOrBlank
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val TAG = "RustContentLibrary"

private data class LibraryEntry(
    val file: File,
    val modId: String,
    val label: String,
    val summary: String,
    val description: String,
    val version: String,
    val authors: List<String>,
    val license: String,
    val source: String,
    val nativeSource: Boolean,
    val enabled: Boolean,
    val iconBytes: ByteArray?,
    val fileSize: Long,
    val modified: Long
)

/**
 * Rust-engine installed mods manager, using the same layout and controls as
 * the Java Mods manager (filter, sort, search, selection actions, import,
 * download, refresh, enable/disable, info, delete). Mod toggles write the
 * engine's mod list (`horizon-mods.txt` / `sunrise-mods.txt`), and Horizon
 * imports stage native `.hmod` packages for Mod Lab compilation.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RustContentLibraryScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    swapToDownload: () -> Unit = {},
    screenKey: TitledNavKey = NormalNavKey.Versions.ContentLibrary
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gameHome = remember(version) { version.getGameDir() }
    val versionDir = remember(version) { version.getVersionPath() }
    val horizonHome = remember(version, gameHome, versionDir) {
        RustContentStore.horizonEngineHomeFor(version)
    }
    val isHorizon = horizonHome != null
    val libraryHome = horizonHome ?: gameHome
    var reloadCounter by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var stateFilter by remember { mutableStateOf(ModStateFilter.All) }
    var selectedFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<LibraryEntry?>(null) }
    var pendingDeleteAll by remember { mutableStateOf(false) }
    var deleteAllSuccess by remember { mutableStateOf(false) }
    var horizonImports by remember {
        mutableStateOf<Map<String, RustContentStore.HorizonImportedMod>>(emptyMap())
    }
    var horizonJobIds by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var horizonJobs by remember {
        mutableStateOf<Map<String, RustContentStore.ModLabJobState>>(emptyMap())
    }
    var horizonIndex by remember { mutableStateOf<RustContentStore.ModLabIndex?>(null) }
    var horizonJobSeen by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var horizonJobClock by remember { mutableStateOf<Map<String, Pair<Long, Long>>>(emptyMap()) }
    var horizonImporting by remember { mutableStateOf<Set<String>>(emptySet()) }
    var horizonFailedReported by remember { mutableStateOf<Set<String>>(emptySet()) }
    var horizonInstallFailed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var trustAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var trustCancelAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var installedNotices by remember { mutableStateOf<List<String>>(emptyList()) }

    fun submitFailure(e: Throwable) {
        Logger.warning(TAG, "Content library operation failed", e)
        submitError(
            ErrorViewModel.ThrowableMessage(
                title = androidText(R.string.rust_mods_install_failed),
                message = androidText(e.message ?: "")
            )
        )
    }

    fun submitBuildFailure(error: String?) {
        submitError(
            ErrorViewModel.ThrowableMessage(
                title = androidText(R.string.rust_mod_lab_build_failed),
                message = androidText(error?.takeIf { it.isNotBlank() } ?: "")
            )
        )
    }

    fun refreshLibrary() {
        reloadCounter++
        scope.launch {
            val enriched = withContext(Dispatchers.IO) {
                runCatching {
                    RustContentStore.enrichInstalledModMetadata(context, libraryHome, isHorizon)
                }.getOrDefault(false)
            }
            if (enriched) reloadCounter++
        }
    }

    suspend fun deleteEntry(entry: LibraryEntry) {
        withContext(Dispatchers.IO) {
            if (isHorizon && entry.modId.isNotBlank()) {
                RustContentStore.deleteHorizonMod(libraryHome, entry.modId, context)
            } else {
                if (entry.file.isDirectory) entry.file.deleteRecursively()
                else if (entry.file.exists()) entry.file.delete()
                if (entry.modId.isNotBlank()) {
                    RustContentStore.deleteInstalledModMetadata(libraryHome, entry.modId)
                }
            }
        }
    }

    fun startHorizonImportedBuild(staged: RustContentStore.HorizonImportedMod) {
        horizonImports = horizonImports + (staged.sha256 to staged)
        horizonFailedReported = horizonFailedReported - staged.sha256
        horizonInstallFailed = horizonInstallFailed - staged.sha256
        val start: () -> Unit = {
            horizonImporting = horizonImporting + staged.sha256
            scope.launch {
                val backend = RustContentStore.horizonModLabBackend()
                val build = RustContentStore.HORIZON_ENGINE_BUILD_ID
                val abi = RustContentStore.horizonModLabAbi()
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.requestHorizonImportedModBuild(
                            context = context,
                            build = build,
                            abi = abi,
                            imported = staged,
                            registry = RustContentStore.cachedHorizonCatalogRegistry(context),
                            gameHome = libraryHome
                        )
                    }
                }
                val loadedJobs = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.modLabJobs(context, backend.id, build, abi)
                    }.getOrDefault(emptyMap())
                }
                val loadedTimes = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.modLabJobTimes(context, backend.id, build, abi)
                    }.getOrDefault(emptyMap())
                }
                horizonImporting = horizonImporting - staged.sha256
                result.onSuccess {
                    horizonJobIds = loadedJobs
                    val newJobId = loadedJobs[staged.sha256]
                    if (newJobId != null) {
                        horizonJobs = horizonJobs - newJobId
                        horizonJobClock = horizonJobClock - newJobId
                        horizonJobSeen = horizonJobSeen + (
                            newJobId to (loadedTimes[staged.sha256] ?: System.currentTimeMillis())
                            )
                    }
                }.onFailure {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            RustContentStore.removeHorizonImportedMod(context, staged.sha256)
                        }
                    }
                    horizonImports = horizonImports - staged.sha256
                    submitFailure(it)
                }
            }
        }
        if (RustContentStore.horizonNativeTrusted(context)) {
            start()
        } else {
            trustAction = start
            trustCancelAction = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            RustContentStore.removeHorizonImportedMod(context, staged.sha256)
                        }
                    }
                    horizonImports = horizonImports - staged.sha256
                    reloadCounter++
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var needReload = false
            val stagedMods = mutableListOf<RustContentStore.HorizonImportedMod>()
            for (uri in uris) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = context.contentResolver.query(uri, null, null, null, null)
                            ?.use { cursor ->
                                val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (cursor.moveToFirst() && col >= 0) cursor.getString(col) else null
                            }?.let { File(it).name } ?: "imported.zip"
                        val dest = if (isHorizon && name.lowercase().endsWith(".hmod")) {
                            File(
                                File(libraryHome, RustContentStore.HORIZON_MODS_DIR).apply { mkdirs() },
                                name
                            )
                        } else {
                            RustContentStore.destForName(libraryHome, name)
                        }
                        dest.parentFile?.mkdirs()
                        val part = File(dest.parentFile, "$name.part")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            part.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("Could not read the selected file")
                        if (!part.renameTo(dest)) {
                            part.copyTo(dest, overwrite = true)
                            part.delete()
                        }
                        if (isHorizon && name.lowercase().endsWith(".hmod")) {
                            val staged = RustContentStore.stageHorizonImportedMod(context, dest)
                            if (staged == null) {
                                RustContentStore.enableModFile(libraryHome, dest, horizon = true)
                                needReload = true
                            }
                            staged
                        } else {
                            RustContentStore.enableModFile(libraryHome, dest, horizon = isHorizon)
                            needReload = true
                            null
                        }
                    }
                }
                result.onSuccess { staged ->
                    if (staged != null) stagedMods += staged
                }.onFailure { submitFailure(it) }
            }
            stagedMods.forEach { startHorizonImportedBuild(it) }
            if (needReload) reloadCounter++
        }
    }

    LaunchedEffect(isHorizon, libraryHome) {
        val enriched = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.enrichInstalledModMetadata(context, libraryHome, isHorizon)
            }.getOrDefault(false)
        }
        if (enriched) reloadCounter++
        if (!isHorizon) return@LaunchedEffect
        val backend = RustContentStore.horizonModLabBackend()
        val build = RustContentStore.HORIZON_ENGINE_BUILD_ID
        val abi = RustContentStore.horizonModLabAbi()
        val loadedImports = withContext(Dispatchers.IO) {
            val loaded = runCatching {
                RustContentStore.horizonImportedMods(context)
            }.getOrDefault(emptyMap()).toMutableMap()
            if (RustContentStore.horizonNativeTrusted(context)) {
                runCatching {
                    RustContentStore.migrateHorizonNativeImports(context, libraryHome)
                }.getOrDefault(emptyList()).forEach { loaded[it.sha256] = it }
            }
            loaded
        }
        val loadedJobs = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabJobs(context, backend.id, build, abi)
            }.getOrDefault(emptyMap())
        }
        val loadedTimes = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabJobTimes(context, backend.id, build, abi)
            }.getOrDefault(emptyMap())
        }
        horizonImports = loadedImports
        horizonJobIds = loadedJobs
        val seen = loadedJobs.entries.mapNotNull { (sha, jobId) ->
            loadedTimes[sha]?.let { jobId to it }
        }.toMap()
        if (seen.isNotEmpty()) horizonJobSeen = horizonJobSeen + seen
        horizonIndex = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.readCachedModLabIndex(context.filesDir, backend, build, abi)
            }.getOrNull()
        }
    }

    val pendingImportShas = remember(isHorizon, horizonImports) {
        if (!isHorizon) emptyList()
        else horizonImports.values.filter { !it.installed }.map { it.sha256 }.sorted()
    }

    LaunchedEffect(isHorizon, pendingImportShas, libraryHome) {
        if (!isHorizon || pendingImportShas.isEmpty()) return@LaunchedEffect
        val backend = RustContentStore.horizonModLabBackend()
        val build = RustContentStore.HORIZON_ENGINE_BUILD_ID
        val abi = RustContentStore.horizonModLabAbi()
        val failedSince = mutableMapOf<String, Long>()
        while (true) {
            var anyPending = false
            for (sha in pendingImportShas) {
                val imported = horizonImports[sha] ?: continue
                if (imported.installed) continue
                if (sha in horizonInstallFailed) continue
                anyPending = true
                if (sha in horizonImporting) continue
                var jobId = horizonJobIds[sha] ?: withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.modLabJobId(context, backend.id, build, abi, sha)
                    }.getOrNull()
                }
                if (jobId == null) {
                    if (RustContentStore.horizonNativeTrusted(context)) {
                        horizonImporting = horizonImporting + sha
                        val req = withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.requestHorizonImportedModBuild(
                                    context = context,
                                    build = build,
                                    abi = abi,
                                    imported = imported,
                                    registry = RustContentStore.cachedHorizonCatalogRegistry(context),
                                    gameHome = libraryHome
                                )
                            }
                        }
                        val jobs = withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.modLabJobs(context, backend.id, build, abi)
                            }.getOrDefault(emptyMap())
                        }
                        val times = withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.modLabJobTimes(context, backend.id, build, abi)
                            }.getOrDefault(emptyMap())
                        }
                        horizonImporting = horizonImporting - sha
                        if (req.isSuccess) {
                            horizonJobIds = jobs
                            jobId = jobs[sha]
                            if (jobId != null) {
                                horizonJobs = horizonJobs - jobId
                                horizonJobClock = horizonJobClock - jobId
                                horizonJobSeen = horizonJobSeen + (
                                    jobId to (times[sha] ?: System.currentTimeMillis())
                                )
                            }
                        } else {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.removeHorizonImportedMod(context, sha)
                                }
                            }
                            horizonImports = horizonImports - sha
                            submitFailure(req.exceptionOrNull()!!)
                            continue
                        }
                    }
                }
                if (jobId == null) continue
                val polled = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.pollModLabJob(backend, build, jobId, route = "h2")
                    }
                }
                val state = polled.getOrNull()
                if (state == null) continue
                val now = System.currentTimeMillis()
                horizonJobs = horizonJobs + (jobId to state)
                if (horizonJobSeen[jobId] == null) {
                    horizonJobSeen = horizonJobSeen + (jobId to now)
                }
                state.seconds?.let { seconds ->
                    horizonJobClock = horizonJobClock + (jobId to (seconds to now))
                }
                if (state.state == "failed" && !state.settled && state.at == null) {
                    val since = failedSince.getOrPut(sha) { now }
                    if (now - since < LAB_TRANSIENT_FAILURE_GRACE_MS) continue
                    if (sha !in horizonFailedReported) {
                        horizonFailedReported = horizonFailedReported + sha
                        submitBuildFailure(state.error)
                        withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.removeHorizonImportedMod(context, sha)
                            }
                        }
                        horizonImports = horizonImports - sha
                        reloadCounter++
                    }
                    continue
                }
                failedSince.remove(sha)
                var idx = horizonIndex
                if (state.state == "done") {
                    val fetched = withContext(Dispatchers.IO) {
                        runCatching {
                            RustContentStore.fetchModLabIndex(
                                context.filesDir, backend, build, abi,
                                indexUrl = RustContentStore.horizonModLabIndexUrl(build)
                            )
                        }
                    }
                    fetched.onSuccess {
                        horizonIndex = it
                        idx = it
                    }
                }
                when (val status = fallbackLabStatus(idx, sha, abi, jobId, state)) {
                    is RustContentStore.ModLabStatus.Ready -> {
                        val library = status.library
                        val indexNow = idx
                        horizonImporting = horizonImporting + sha
                        val installed = withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.installHorizonImportedNativeMod(
                                    context = context,
                                    gameHome = libraryHome,
                                    build = build,
                                    abi = abi,
                                    library = library,
                                    imported = imported,
                                    registry = null,
                                    index = indexNow
                                )
                            }
                        }
                        horizonImporting = horizonImporting - sha
                        installed.onSuccess {
                            horizonImports = withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.horizonImportedMods(context)
                                }.getOrDefault(emptyMap())
                            }
                            val project = RustContentStore.cachedHorizonCatalogRegistry(context)
                                ?.projects?.firstOrNull { it.id == imported.id }
                            if (project != null) {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.cacheInstalledModMetadata(
                                            context, libraryHome, project, imported.version
                                        )
                                    }
                                }
                            }
                            installedNotices = installedNotices +
                                imported.name.ifBlank { imported.id }
                            reloadCounter++
                        }.onFailure {
                            horizonInstallFailed = horizonInstallFailed + sha
                            submitFailure(it)
                        }
                    }
                    is RustContentStore.ModLabStatus.Broken -> {
                        if (sha !in horizonFailedReported) {
                            horizonFailedReported = horizonFailedReported + sha
                            submitBuildFailure(status.error)
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.removeHorizonImportedMod(context, sha)
                                }
                            }
                            horizonImports = horizonImports - sha
                            reloadCounter++
                        }
                    }
                    else -> Unit
                }
            }
            if (!anyPending) break
            if (pendingImportShas.none { horizonImports[it]?.installed == false }) break
            delay(5000)
        }
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(screenKey, versionsScreenKey, false)
    ) { isVisible ->
        val sortBy = MiscSettings.modsSortBy.state
        val ascending = MiscSettings.modsSortAscending.state
        val entries = remember(reloadCounter, libraryHome, isHorizon) {
            val mods = if (isHorizon) {
                RustContentStore.listInstalledHorizonMods(libraryHome)
            } else {
                RustContentStore.listInstalledMods(libraryHome)
            }
            mods.map { mod ->
                val meta = mod.metadata
                val label = meta?.name?.takeIf { it.isNotBlank() }
                    ?: mod.name.takeIf { it.isNotBlank() }
                    ?: mod.id
                val fileSize = runCatching {
                    if (mod.file.isFile) mod.file.length()
                    else mod.file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                }.getOrDefault(0L)
                LibraryEntry(
                    file = mod.file,
                    modId = mod.id,
                    label = label,
                    summary = meta?.summary.orEmpty(),
                    description = meta?.description.orEmpty(),
                    version = meta?.version?.takeIf { it.isNotBlank() } ?: mod.version,
                    authors = meta?.authors.orEmpty(),
                    license = meta?.license.orEmpty(),
                    source = meta?.source.orEmpty(),
                    nativeSource = mod.nativeSource,
                    enabled = mod.enabled,
                    iconBytes = mod.iconBytes ?: meta?.iconBytes,
                    fileSize = fileSize,
                    modified = mod.file.lastModified()
                )
            }
        }
        LaunchedEffect(entries) {
            val alive = entries.mapTo(HashSet()) { it.file.absolutePath }
            selectedFiles = selectedFiles.filterTo(mutableSetOf()) { it in alive }
        }
        val filtered = remember(entries, searchQuery, stateFilter, sortBy, ascending) {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val base = entries.filter { entry ->
                val stateOk = when (stateFilter) {
                    ModStateFilter.All -> true
                    ModStateFilter.Enabled -> entry.enabled
                    ModStateFilter.Disabled -> !entry.enabled
                }
                stateOk && (
                    q.isEmpty() ||
                        entry.label.lowercase(Locale.ROOT).contains(q) ||
                        entry.summary.lowercase(Locale.ROOT).contains(q) ||
                        entry.modId.lowercase(Locale.ROOT).contains(q) ||
                        entry.file.name.lowercase(Locale.ROOT).contains(q)
                    )
            }
            val comparator: Comparator<LibraryEntry> = when (sortBy) {
                SortByEnum.FileModifiedTime -> compareBy { -it.modified }
                else -> compareBy(
                    { it.file.name.lowercase(Locale.ROOT) },
                    { it.file.name }
                )
            }
            base.sortedWith(if (ascending) comparator else comparator.reversed())
        }
        val selectedEntries = entries.filter { it.file.absolutePath in selectedFiles }
        val enabledCount = entries.count { it.enabled }
        val disabledCount = entries.size - enabledCount

        val horizonProgressJobs = remember(
            isHorizon, horizonImports, horizonJobIds, horizonJobs, horizonIndex, horizonJobSeen
        ) {
            if (!isHorizon) emptyList() else {
                val abi = RustContentStore.horizonModLabAbi()
                val out = mutableListOf<LabProgressJob>()
                for ((sha, imported) in horizonImports) {
                    if (imported.installed) continue
                    val jobId = horizonJobIds[sha] ?: continue
                    val status = fallbackLabStatus(horizonIndex, sha, abi, jobId, horizonJobs[jobId])
                    if (status is RustContentStore.ModLabStatus.Building) {
                        out += LabProgressJob(
                            jobId = jobId,
                            name = imported.name.ifBlank { sha.take(8) },
                            status = status
                        )
                    }
                }
                out.sortedBy { horizonJobSeen[it.jobId] ?: Long.MAX_VALUE }
            }
        }

        val ctx = rememberAnimatedContext(isVisible = isVisible)

        VersionChunkBackground(
            modifier = Modifier
                .fillMaxSize()
                .padding(all = 12.dp)
                .animated(ctx),
            paddingValues = PaddingValues()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                CardTitleLayout(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .padding(top = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                var expanded by remember { mutableStateOf(false) }
                                IconButton(onClick = { expanded = !expanded }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_filter_alt_outlined),
                                        contentDescription = stringResource(R.string.mods_update_task_filter)
                                    )
                                }
                                DropdownMenu(
                                    expanded = expanded,
                                    onDismissRequest = { expanded = false },
                                    shape = MaterialTheme.shapes.large
                                ) {
                                    ModStateFilter.entries.forEach { filter ->
                                        val count = when (filter) {
                                            ModStateFilter.Enabled -> enabledCount
                                            ModStateFilter.Disabled -> disabledCount
                                            else -> entries.size
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(text = stringResource(filter.textRes))
                                                    Text(text = "($count)")
                                                }
                                            },
                                            onClick = {
                                                stateFilter = filter
                                                expanded = false
                                            },
                                            trailingIcon = if (filter == stateFilter) {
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

                            Box {
                                var expanded by remember { mutableStateOf(false) }
                                IconButton(onClick = { expanded = !expanded }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_sort),
                                        contentDescription = stringResource(R.string.sort_by)
                                    )
                                }
                                SortByDropdownMenu(
                                    expanded = expanded,
                                    onClose = { expanded = false },
                                    enums = listOf(SortByEnum.FileName, SortByEnum.FileModifiedTime),
                                    currentEnum = sortBy,
                                    onEnumChanged = { MiscSettings.modsSortBy.save(it) },
                                    isAscending = ascending,
                                    onToggleSortOrder = {
                                        MiscSettings.modsSortAscending.save(!ascending)
                                    }
                                )
                            }

                            SimpleTextInputField(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 4.dp),
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                hint = {
                                    Text(
                                        text = stringResource(R.string.generic_search),
                                        style = TextStyle(color = LocalContentColor.current)
                                            .copy(fontSize = 12.sp)
                                    )
                                },
                                color = itemColor(),
                                contentColor = onItemColor(),
                                singleLine = true
                            )

                            AnimatedVisibility(
                                modifier = Modifier.height(IntrinsicSize.Min),
                                visible = selectedEntries.isNotEmpty()
                            ) {
                                Row {
                                    IconButton(onClick = { pendingDeleteAll = true }) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete_outlined),
                                            contentDescription = stringResource(R.string.generic_delete)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            selectedFiles = selectedFiles +
                                                filtered.mapTo(mutableSetOf()) { it.file.absolutePath }
                                        }
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_select_all),
                                            contentDescription = null
                                        )
                                    }
                                    IconButton(onClick = { selectedFiles = emptySet() }) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_deselect),
                                            contentDescription = null
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    VerticalDivider(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            val scrollState = rememberScrollState()
                            LaunchedEffect(Unit) {
                                scrollState.scrollTo(scrollState.maxValue)
                            }
                            Row(
                                modifier = Modifier
                                    .fadeEdge(
                                        state = scrollState,
                                        length = 32.dp,
                                        direction = EdgeDirection.Horizontal
                                    )
                                    .widthIn(max = this@BoxWithConstraints.maxWidth / 2)
                                    .horizontalScroll(scrollState),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconTextButton(
                                    onClick = { importLauncher.launch("*/*") },
                                    painter = painterResource(R.drawable.ic_add),
                                    text = stringResource(R.string.generic_import)
                                )
                                IconTextButton(
                                    onClick = swapToDownload,
                                    painter = painterResource(R.drawable.ic_download_2_filled),
                                    text = stringResource(R.string.generic_download)
                                )
                                IconButton(onClick = { refreshLibrary() }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_refresh),
                                        contentDescription = stringResource(R.string.generic_refresh)
                                    )
                                }
                            }
                        }
                    }
                }

                if (isHorizon && horizonProgressJobs.isNotEmpty()) {
                    ModLabProgressLine(
                        jobs = horizonProgressJobs,
                        seenAt = horizonJobSeen,
                        clock = horizonJobClock,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    )
                }

                PullToRefreshLayout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    isRefreshing = false,
                    enabled = true,
                    onRefresh = { refreshLibrary() },
                ) {
                    if (filtered.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ScalingLabel(
                                modifier = Modifier.align(Alignment.Center),
                                text = stringResource(
                                    if (entries.isEmpty()) R.string.rust_library_no_mods
                                    else R.string.generic_no_matching_items
                                )
                            )
                        }
                    } else {
                        val scrollState = rememberLazyListState()
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .nonInteractiveScrollbar(
                                    state = scrollState.scrollIndicatorState!!,
                                    orientation = Orientation.Vertical
                                ),
                            contentPadding = PaddingValues(all = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            state = scrollState
                        ) {
                            items(items = filtered, key = { it.file.absolutePath }) { entry ->
                                val selected = entry.file.absolutePath in selectedFiles
                                InstalledRustModItemLayout(
                                    modifier = Modifier.fillMaxWidth(),
                                    entry = entry,
                                    selected = selected,
                                    onClick = {
                                        selectedFiles = if (selected) {
                                            selectedFiles - entry.file.absolutePath
                                        } else {
                                            selectedFiles + entry.file.absolutePath
                                        }
                                    },
                                    onRefresh = { refreshLibrary() },
                                    onEnable = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    if (isHorizon) {
                                                        RustContentStore.writeHorizonModEnabled(
                                                            libraryHome, entry.modId, true
                                                        )
                                                    } else {
                                                        RustContentStore.writeModEnabled(
                                                            libraryHome, entry.modId, true
                                                        )
                                                    }
                                                }.onFailure { submitFailure(it) }
                                            }
                                            reloadCounter++
                                        }
                                    },
                                    onDisable = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    if (isHorizon) {
                                                        RustContentStore.writeHorizonModEnabled(
                                                            libraryHome, entry.modId, false
                                                        )
                                                    } else {
                                                        RustContentStore.writeModEnabled(
                                                            libraryHome, entry.modId, false
                                                        )
                                                    }
                                                }.onFailure { submitFailure(it) }
                                            }
                                            reloadCounter++
                                        }
                                    },
                                    onDelete = { pendingDelete = entry }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (installedNotices.isNotEmpty()) {
            val notice = installedNotices.first()
            AlertDialog(
                onDismissRequest = { installedNotices = installedNotices.drop(1) },
                title = {
                    Text(text = stringResource(R.string.rust_mod_lab_installed_title))
                },
                text = {
                    Text(text = stringResource(R.string.rust_mod_lab_installed_message, notice))
                },
                confirmButton = {
                    TextButton(onClick = { installedNotices = installedNotices.drop(1) }) {
                        Text(text = stringResource(R.string.generic_close))
                    }
                }
            )
        }

        val pendingTrust = trustAction
        if (pendingTrust != null) {
            AlertDialog(
                onDismissRequest = {
                    val cancel = trustCancelAction
                    trustAction = null
                    trustCancelAction = null
                    cancel?.invoke()
                },
                title = {
                    Text(text = stringResource(R.string.rust_mod_lab_horizon_trust_title))
                },
                text = {
                    Text(text = stringResource(R.string.rust_mod_lab_horizon_trust_message))
                },
                confirmButton = {
                    TextButton(onClick = {
                        RustContentStore.setHorizonNativeTrusted(context, true)
                        val action = trustAction
                        trustAction = null
                        trustCancelAction = null
                        action?.invoke()
                    }) {
                        Text(text = stringResource(R.string.rust_mod_lab_horizon_trust_accept))
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        val cancel = trustCancelAction
                        trustAction = null
                        trustCancelAction = null
                        cancel?.invoke()
                    }) {
                        Text(text = stringResource(R.string.rust_mod_lab_horizon_trust_cancel))
                    }
                }
            )
        }

        pendingDelete?.let { entry ->
            SimpleAlertDialog(
                title = stringResource(R.string.generic_warning),
                text = stringResource(R.string.mods_manage_delete_warning, entry.label),
                confirmText = stringResource(R.string.generic_delete),
                onDismiss = { pendingDelete = null },
                onConfirm = {
                    pendingDelete = null
                    val target = entry
                    selectedFiles = selectedFiles - target.file.absolutePath
                    scope.launch {
                        runCatching { deleteEntry(target) }.onFailure { submitFailure(it) }
                        reloadCounter++
                    }
                }
            )
        }

        if (pendingDeleteAll) {
            SimpleAlertDialog(
                title = stringResource(R.string.manage_delete_all),
                text = stringResource(R.string.manage_delete_all_message),
                confirmText = stringResource(R.string.generic_delete),
                onDismiss = { pendingDeleteAll = false },
                onConfirm = {
                    pendingDeleteAll = false
                    val targets = selectedEntries
                    if (targets.isNotEmpty()) {
                        scope.launch {
                            var failed: Throwable? = null
                            for (entry in targets) {
                                runCatching { deleteEntry(entry) }.onFailure { failed = it }
                            }
                            selectedFiles = emptySet()
                            reloadCounter++
                            val error = failed
                            if (error != null) {
                                submitFailure(error)
                            } else {
                                deleteAllSuccess = true
                            }
                        }
                    }
                }
            )
        }

        if (deleteAllSuccess) {
            SimpleAlertDialog(
                title = stringResource(R.string.manage_delete_all),
                text = stringResource(R.string.manage_delete_all_success),
                onDismiss = { deleteAllSuccess = false }
            )
        }
    }
}

@Composable
private fun InstalledRustModItemLayout(
    modifier: Modifier = Modifier,
    entry: LibraryEntry,
    selected: Boolean,
    onClick: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onDelete: () -> Unit,
    itemColor: Color = itemColor(),
    itemContentColor: Color = onItemColor(),
    borderColor: Color = MaterialTheme.colorScheme.primary,
    shape: Shape = MaterialTheme.shapes.large,
) {
    val borderWidth by animateDpAsState(
        if (selected) 2.dp
        else (-1).dp
    )

    val scale = remember { Animatable(initialValue = 0.95f) }
    LaunchedEffect(Unit) {
        scale.animateTo(targetValue = 1f, animationSpec = getAnimateTween())
    }

    Surface(
        modifier = modifier
            .graphicsLayer(scaleY = scale.value, scaleX = scale.value)
            .border(
                width = borderWidth,
                color = borderColor,
                shape = shape
            ),
        onClick = onClick,
        shape = shape,
        color = itemColor,
        contentColor = itemContentColor,
    ) {
        Row(
            modifier = Modifier.padding(all = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.align(Alignment.CenterVertically)
            ) {
                val colorMatrix = remember(entry.file, entry.enabled) {
                    ColorMatrix().apply {
                        setToSaturation(if (entry.enabled) 1f else 0f)
                    }
                }
                ByteArrayIcon(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(shape = RoundedCornerShape(10.dp)),
                    triggerRefresh = entry.file,
                    icon = entry.iconBytes,
                    colorFilter = ColorFilter.colorMatrix(colorMatrix)
                )
            }

            val titleDecoration = if (!entry.enabled) TextDecoration.LineThrough else null
            val titleStyle = if (!entry.enabled) FontStyle.Italic else null
            val titleAlpha = if (entry.enabled) 1f else 0.8f

            Column(
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.height(IntrinsicSize.Max),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarqueeText(
                        modifier = Modifier
                            .alpha(titleAlpha)
                            .weight(1f, fill = false)
                            .animateContentSize(),
                        text = entry.label,
                        style = MaterialTheme.typography.titleSmall,
                        textDecoration = titleDecoration,
                        fontStyle = titleStyle,
                    )
                    Row(
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .marquee()
                            .animateContentSize(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val loader = if (entry.nativeSource) {
                            HorizonModLoader.NATIVE
                        } else {
                            HorizonModLoader.CONTENT
                        }
                        LittleTextLabel(
                            text = loader.getDisplayName(),
                            shape = MaterialTheme.shapes.small
                        )
                    }
                }

                MarqueeText(
                    modifier = Modifier.alpha(0.7f),
                    text = stringResource(R.string.generic_file_name, entry.file.name),
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    modifier = Modifier.size(38.dp),
                    onClick = onRefresh
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.generic_refresh)
                    )
                }

                Checkbox(
                    checked = entry.enabled,
                    onCheckedChange = { checked ->
                        if (checked) onEnable() else onDisable()
                    }
                )

                RustModInfoTooltip(entry)

                IconButton(
                    modifier = Modifier.size(38.dp),
                    onClick = onDelete
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_outlined),
                        contentDescription = stringResource(R.string.generic_delete)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RustModInfoTooltip(entry: LibraryEntry) {
    TooltipIconButton(
        modifier = Modifier.size(38.dp),
        tooltip = {
            RichTooltip(
                modifier = Modifier.padding(all = 3.dp),
                title = { Text(text = stringResource(R.string.mods_manage_info)) },
                shadowElevation = 3.dp
            ) {
                Column {
                    Text(
                        text = stringResource(
                            R.string.generic_file_size,
                            formatFileSize(entry.fileSize)
                        )
                    )
                    if (entry.version.isNotBlank()) {
                        Text(
                            text = stringResource(
                                R.string.mods_manage_version,
                                entry.version
                            )
                        )
                    }
                    if (entry.authors.isNotEmpty()) {
                        Row {
                            Text(text = stringResource(R.string.mods_manage_authors))
                            FlowRow(
                                modifier = Modifier.weight(1f, fill = false),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                entry.authors.forEach { author ->
                                    Text(text = author)
                                }
                            }
                        }
                    }
                    if (entry.license.isNotBlank()) {
                        Row {
                            Text(text = stringResource(R.string.rust_mods_license) + ": ")
                            Text(
                                modifier = Modifier.weight(1f, fill = false),
                                text = entry.license
                            )
                        }
                    }
                    if (entry.source.isNotBlank()) {
                        Row {
                            Text(text = stringResource(R.string.rust_mods_source) + ": ")
                            Text(
                                modifier = Modifier.weight(1f, fill = false),
                                text = entry.source
                            )
                        }
                    }
                    val description = entry.description.takeIf { it.isNotEmptyOrBlank() }
                        ?: entry.summary
                    if (description.isNotEmptyOrBlank()) {
                        Row {
                            Text(text = stringResource(R.string.mods_manage_description))
                            Text(
                                modifier = Modifier.weight(1f, fill = false),
                                text = description
                            )
                        }
                    }
                }
            }
        }
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_info_outlined),
            contentDescription = stringResource(R.string.mods_manage_info)
        )
    }
}
