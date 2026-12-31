package android.zeryth.launcher.ui.screens.content.versions

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustManagerItemRow
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "RustContentLibrary"

private enum class LibraryKind { MOD, PACK, SHADER }

private data class LibraryEntry(
    val file: File,
    val kind: LibraryKind,
    val label: String,
    val subtitle: String = "",
    val modId: String? = null,
    val modEnabled: Boolean = false,
    val iconBytes: ByteArray? = null
)

/**
 * The Sunrise launcher's "Installed" page (Content Library), built on the
 * exact same elements as the Java managers (see ResourcePackManageScreen):
 * VersionChunkBackground container, CardTitleLayout header with
 * SimpleTextInputField, PullToRefreshLayout + LazyColumn rows, ScalingLabel
 * empty state. Unified search/filter/sort over the instance's mods, packs
 * and shaders; mod toggles write `sunrise-mods.txt`; imports route by file
 * extension.
 */
@Composable
fun RustContentLibraryScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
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
    var sortBySize by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<LibraryEntry?>(null) }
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
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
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
                        }
                        staged
                    } else {
                        RustContentStore.enableModFile(libraryHome, dest, horizon = isHorizon)
                        null
                    }
                }
            }
            result.onSuccess { staged ->
                if (staged != null) startHorizonImportedBuild(staged) else reloadCounter++
            }.onFailure { submitFailure(it) }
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
        Triple(NormalNavKey.Versions.ContentLibrary, versionsScreenKey, false)
    ) { isVisible ->
        val entries = remember(reloadCounter, libraryHome, isHorizon) {
            val mods = if (isHorizon) {
                RustContentStore.listInstalledHorizonMods(libraryHome)
            } else {
                RustContentStore.listInstalledMods(libraryHome)
            }
            val list = mutableListOf<LibraryEntry>()
            mods.forEach { mod ->
                val meta = mod.metadata
                val label = meta?.name?.takeIf { it.isNotBlank() } ?: mod.name
                val summary = meta?.summary?.takeIf { it.isNotBlank() }
                val detail = buildList {
                    val version = meta?.version?.takeIf { it.isNotBlank() } ?: mod.version
                    if (version.isNotBlank()) add("v$version")
                    val authors = meta?.authors.orEmpty()
                    if (authors.isNotEmpty()) add(authors.joinToString(", "))
                    if (mod.id.isNotBlank()) add(mod.id)
                    if (isHorizon && mod.nativeSource) add("native")
                }.joinToString(" · ")
                val subtitle = buildList {
                    add(summary ?: mod.file.name)
                    if (detail.isNotBlank()) add(detail)
                }.joinToString("\n")
                list += LibraryEntry(
                    file = mod.file,
                    kind = LibraryKind.MOD,
                    label = label,
                    subtitle = subtitle,
                    modId = mod.id,
                    modEnabled = mod.enabled,
                    iconBytes = mod.iconBytes ?: meta?.iconBytes
                )
            }
            list
        }
        val filtered = remember(entries, searchQuery, sortBySize) {
            val q = searchQuery.trim().lowercase()
            val base = entries.filter { e ->
                q.isEmpty() || e.label.lowercase().contains(q) ||
                    e.subtitle.lowercase().contains(q) || e.file.name.lowercase().contains(q)
            }
            if (sortBySize) base.sortedByDescending { it.file.length() }
            else base.sortedBy { it.label.lowercase() }
        }
        // Dedicated mod manager only: packs/shaders have their own tabs.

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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { sortBySize = !sortBySize }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_sort),
                                contentDescription = stringResource(
                                    if (sortBySize) R.string.rust_library_sort_size
                                    else R.string.rust_library_sort_name
                                )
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
                                    text = stringResource(R.string.rust_library_search_hint),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            singleLine = true
                        )
                        IconTextButton(
                            onClick = { importLauncher.launch(arrayOf("*/*")) },
                            painter = painterResource(R.drawable.ic_add),
                            text = stringResource(R.string.rust_library_import_mod)
                        )
                        IconButton(
                            onClick = {
                                eventViewModel.sendEvent(
                                    EventViewModel.Event.OpenFileManager(
                                        rootPath = libraryHome.absolutePath,
                                        currentPath = libraryHome.absolutePath
                                    )
                                )
                            }
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder_outlined),
                                contentDescription = stringResource(R.string.rust_library_file_manager)
                            )
                        }
                        IconButton(onClick = { reloadCounter++ }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.generic_refresh)
                            )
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
                    onRefresh = { reloadCounter++ },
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
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            state = scrollState
                        ) {
                            items(items = filtered, key = { it.file.absolutePath }) { entry ->
                                RustManagerItemRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    title = entry.label,
                                    subtitle = entry.subtitle,
                                    iconBytes = entry.iconBytes,
                                    trailing = {
                                        if (entry.kind == LibraryKind.MOD && entry.modId != null) {
                                            Switch(
                                                checked = entry.modEnabled,
                                                onCheckedChange = { checked ->
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            runCatching {
                                                                if (isHorizon) {
                                                                    RustContentStore.writeHorizonModEnabled(
                                                                        libraryHome, entry.modId, checked
                                                                    )
                                                                } else {
                                                                    RustContentStore.writeModEnabled(
                                                                        libraryHome, entry.modId, checked
                                                                    )
                                                                }
                                                            }.onFailure { submitFailure(it) }
                                                        }
                                                        reloadCounter++
                                                    }
                                                }
                                            )
                                        }
                                        IconButton(onClick = { pendingDelete = entry }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_delete_outlined),
                                                contentDescription = stringResource(R.string.generic_delete)
                                            )
                                        }
                                    }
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
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                text = {
                    Text(
                        text = stringResource(R.string.rust_mods_delete_confirm, entry.file.name)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            val target = entry
                            val modId = target.modId
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (isHorizon && modId != null) {
                                            RustContentStore.deleteHorizonMod(libraryHome, modId, context)
                                        } else {
                                            target.file.delete()
                                            if (modId != null) {
                                                RustContentStore.deleteInstalledModMetadata(libraryHome, modId)
                                            }
                                        }
                                    }.onFailure { submitFailure(it) }
                                }
                                reloadCounter++
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.generic_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(text = stringResource(R.string.generic_cancel))
                    }
                }
            )
        }
    }
}
