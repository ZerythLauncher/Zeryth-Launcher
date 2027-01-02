@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package android.zeryth.launcher.ui.screens.content.versions

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.TaskSystem
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.content.elements.ImportMultipleFileButton
import android.zeryth.launcher.ui.screens.content.elements.rememberMultipleUriImportTaskBuilder
import android.zeryth.launcher.ui.screens.content.versions.elements.WarningItem
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustManagerItemRow
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private const val TAG = "SunriseModsManager"

/**
 * How long a non-settled `failed` poll is treated as a transient in-progress state before it is
 * surfaced as Broken. The build worker reports a freshly uploaded request as `failed, settled=false`
 * while GitHub's download URL is still propagating (and a lost job the same way); a short window
 * avoids flashing Broken seconds into a healthy build while still letting a truly stuck job be
 * retried after the worker itself has given up.
 */
internal const val LAB_TRANSIENT_FAILURE_GRACE_MS = 30_000L

/** Registry icons currently loading: a small bound avoids burst-throttling the catalog host. */
private val registryIconSemaphore = Semaphore(6)

/** Icon bytes kept in memory (bounded) for the process so scrolling/back never flashes the placeholder. */
private val registryIconMemory = object : android.util.LruCache<String, ByteArray>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ByteArray): Int = value.size
}

/**
 * Sunrise/Starling launcher "Mods" store page on the exact Java-manager
 * scaffold (see ResourcePackManageScreen/ModsManagerScreen): rounded
 * container, CardTitleLayout header (SimpleTextInputField search,
 * ImportMultipleFileButton import, download-from-link, folder, refresh),
 * PullToRefresh + LazyColumn of item rows, WarningItem for registry errors,
 * ScalingLabel empty states. Installed `.smod`/`.hmod` toggles live in
 * `sunrise-mods.txt`; registry installs are size/SHA-256 verified and
 * refused when revoked.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RustModStoreContent(
    gameHome: File,
    eventViewModel: EventViewModel?,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    onClose: (() -> Unit)? = null,
    /** In-game overlay mode: fullscreen container + kind selector. */
    embedded: Boolean = false,
    /**
     * Zeryth H10b: which engine launched the catalog ("starling" when absent,
     * "horizon" from HorizonBridge.openCatalog). Horizon has no Starling-ABI
     * mods or native Mod Lab: those sections are hidden with a note, while
     * resource packs and shaders install into the shared game dir as usual.
     */
    engineKind: String = "starling",
    /**
     * Zeryth H10b: the Horizon engine's `--game-dir`, where every Horizon
     * install (native mods, content mods, packs, shaders) goes. Ignored for
     * Starling (which always uses [gameHome]).
     */
    engineHome: File = gameHome
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isHorizon = engineKind == "horizon"
    val installHome = if (isHorizon) engineHome else gameHome
    var reloadCounter by remember { mutableIntStateOf(0) }
    var registryReload by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var registry by remember { mutableStateOf<RustContentStore.RegistryIndex?>(null) }
    var registryError by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var detailProject by remember { mutableStateOf<RustContentStore.RegistryProject?>(null) }
    var kindFilter by remember { mutableStateOf("mods") }
    var kindMenuExpanded by remember { mutableStateOf(false) }
    var debouncedQuery by remember { mutableStateOf("") }
    var modrinthProjects by remember { mutableStateOf<List<RustContentStore.ModrinthProject>>(emptyList()) }
    var modrinthLoading by remember { mutableStateOf(false) }
    var modrinthError by remember { mutableStateOf<String?>(null) }
    var modrinthDetail by remember { mutableStateOf<RustContentStore.ModrinthProject?>(null) }
    var modrinthVersions by remember { mutableStateOf<List<RustContentStore.ModrinthFile>>(emptyList()) }
    var modrinthDetailLoading by remember { mutableStateOf(false) }

    // Live Mod Lab state (native registry mods). Backend follows the Engine
    // Settings "Mod compiler" choice (`mod_build_server`) for Starling; Horizon
    // has its own Zeryth build service and engine build. Build id is the pinned
    // engine commit; storage indexes/libraries are keyed by ABI.
    val labBackend = remember(registryReload, isHorizon) {
        if (isHorizon) RustContentStore.horizonModLabBackend()
        else RustContentStore.modLabBackend(gameHome)
    }
    val labBuild = if (isHorizon) {
        RustContentStore.HORIZON_ENGINE_BUILD_ID
    } else {
        RustContentStore.ENGINE_BUILD_ID
    }
    val labAbi = remember(isHorizon) {
        if (isHorizon) RustContentStore.horizonModLabAbi() else RustContentStore.modLabAbi()
    }
    var labIndex by remember { mutableStateOf<RustContentStore.ModLabIndex?>(null) }
    var labJobIds by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var labJobs by remember {
        mutableStateOf<Map<String, RustContentStore.ModLabJobState>>(emptyMap())
    }
    // Local timing for the catalog's build progress line: when each job was first seen (or
    // requested), the worker's last reported build seconds anchored to the local clock, and when
    // a non-settled failure first appeared. The progress line ticks its own timer from these.
    var labJobSeen by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var labJobClock by remember { mutableStateOf<Map<String, Pair<Long, Long>>>(emptyMap()) }
    var labFailedSince by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var labRequesting by remember { mutableStateOf<Set<String>>(emptySet()) }
    var labBrokenDetail by remember {
        mutableStateOf<RustContentStore.ModLabStatus.Broken?>(null)
    }
    // Requested builds install automatically once Ready (and enable the mod),
    // then show a dialog so the user knows it finished.
    var labAutoInstallShas by remember { mutableStateOf<Set<String>>(emptySet()) }
    var labAutoInstalling by remember { mutableStateOf<Set<String>>(emptySet()) }
    var labAutoInstallFailed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var labInstalledNotices by remember { mutableStateOf<List<String>>(emptyList()) }
    // Imported native .hmod packages wait in private staging until their Mod Lab build
    // finishes, then install automatically (local source replaces the catalog package).
    var horizonImports by remember {
        mutableStateOf<Map<String, RustContentStore.HorizonImportedMod>>(emptyMap())
    }
    var horizonImporting by remember { mutableStateOf<Set<String>>(emptySet()) }
    var horizonFailedReported by remember { mutableStateOf<Set<String>>(emptySet()) }
    var horizonInstallFailed by remember { mutableStateOf<Set<String>>(emptySet()) }
    // One-time trust confirmation before the first Horizon native-mod compile
    // or install (native mods are Rust code running with the game's access).
    var trustAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var trustCancelAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun withHorizonTrust(action: () -> Unit) {
        if (!isHorizon || RustContentStore.horizonNativeTrusted(context)) {
            action()
        } else {
            trustCancelAction = null
            trustAction = action
        }
    }

    fun submitFailure(e: Throwable) {
        Logger.warning(TAG, "Mod operation failed", e)
        submitError(
            ErrorViewModel.ThrowableMessage(
                title = androidText(R.string.rust_mods_install_failed),
                message = androidText(e.message ?: "")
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
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.requestHorizonImportedModBuild(
                            context = context,
                            build = labBuild,
                            abi = labAbi,
                            imported = staged,
                            registry = registry,
                            gameHome = engineHome
                        )
                    }
                }
                val loadedJobs = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.modLabJobs(context, labBackend.id, labBuild, labAbi)
                    }.getOrDefault(emptyMap())
                }
                val loadedTimes = withContext(Dispatchers.IO) {
                    runCatching {
                        RustContentStore.modLabJobTimes(context, labBackend.id, labBuild, labAbi)
                    }.getOrDefault(emptyMap())
                }
                horizonImporting = horizonImporting - staged.sha256
                result.onSuccess {
                    labJobIds = loadedJobs
                    val newJobId = loadedJobs[staged.sha256]
                    if (newJobId != null) {
                        labJobs = labJobs - newJobId
                        labFailedSince = labFailedSince - newJobId
                        labJobClock = labJobClock - newJobId
                        labJobSeen = labJobSeen + (
                            newJobId to (loadedTimes[staged.sha256] ?: System.currentTimeMillis())
                            )
                    }
                    reloadCounter++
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

    LaunchedEffect(registryReload, isHorizon) {
        if (isHorizon) {
            // Horizon catalog (horizon-rust.github.io/horizon-mods): same
            // cache-first pattern as the Starling registry below.
            val cache = RustContentStore.horizonCatalogCacheFile(context.filesDir).apply {
                parentFile?.mkdirs()
            }
            if (registry == null && cache.isFile) {
                withContext(Dispatchers.IO) {
                    runCatching { RustContentStore.parseHorizonCatalog(cache.readBytes()) }
                }.onSuccess {
                    registry = it
                    registryError = null
                }
            }
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = RustContentStore.fetchBytes(
                        RustContentStore.HORIZON_CATALOG_URL,
                        32L * 1024 * 1024
                    ).also { cache.writeBytes(it) }
                    RustContentStore.parseHorizonCatalog(bytes)
                }
            }
            loaded.onSuccess {
                registry = it
                registryError = null
            }.onFailure {
                // Keep a cached list usable offline; only report when nothing
                // could be shown.
                if (registry == null) registryError = it.message
            }
            return@LaunchedEffect
        }
        val cacheDir = File(context.filesDir, "mod-browser").apply { mkdirs() }
        val cache = File(cacheDir, "sunrise-index.json")
        // Cache-first: show the last index immediately instead of holding the
        // spinner for the whole network download. The fetch below still runs
        // on every open/refresh, so updates and the refresh button behave as
        // before and a stale cache is replaced in place.
        if (registry == null && cache.isFile) {
            withContext(Dispatchers.IO) {
                runCatching { RustContentStore.parseRegistryIndex(cache.readBytes()) }
            }.onSuccess {
                registry = it
                registryError = null
            }
        }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = RustContentStore.fetchBytes(RustContentStore.REGISTRY_INDEX_URL)
                    .also { cache.writeBytes(it) }
                RustContentStore.parseRegistryIndex(bytes)
            }
        }
        loaded.onSuccess {
            registry = it
            registryError = null
        }.onFailure {
            // Keep a cached list usable offline; only report when nothing
            // could be shown.
            if (registry == null) registryError = it.message
        }
    }

    LaunchedEffect(searchQuery) {
        delay(600)
        debouncedQuery = searchQuery
    }

    val modrinthKind = when (kindFilter) {
        "packs" -> "resourcepack"
        "shaders" -> "shader"
        else -> "mod"
    }
    val isModrinthMode = embedded && kindFilter != "mods"

    LaunchedEffect(isModrinthMode, modrinthKind, page, debouncedQuery, registryReload) {
        if (!isModrinthMode) return@LaunchedEffect
        modrinthLoading = true
        modrinthError = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.fetchModrinthSearch(modrinthKind, debouncedQuery, page * 20)
            }
        }
        modrinthLoading = false
        result.onSuccess { modrinthProjects = it }
            .onFailure { modrinthError = it.message }
    }

    fun installModrinthFile(projectSlug: String, file: RustContentStore.ModrinthFile) {
        if (installingId != null) return
        installingId = "modrinth:$projectSlug@${file.version}"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = RustContentStore.destForKind(installHome, modrinthKind, file.fileName)
                    RustContentStore.downloadVerified512(file.url, file.size, file.sha512, dest)
                    RustContentStore.enableModFile(installHome, dest, horizon = isHorizon)
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    fun installModrinthLatest(project: RustContentStore.ModrinthProject) {
        if (installingId != null) return
        installingId = "modrinth-latest:${project.slug}"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val versions = RustContentStore.fetchModrinthVersions(project.slug)
                    val file = versions.firstOrNull() ?: error("No files for this project")
                    val dest = RustContentStore.destForKind(installHome, modrinthKind, file.fileName)
                    RustContentStore.downloadVerified512(file.url, file.size, file.sha512, dest)
                    RustContentStore.enableModFile(installHome, dest, horizon = isHorizon)
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    fun openModrinthDetail(project: RustContentStore.ModrinthProject) {
        modrinthDetail = project
        modrinthVersions = emptyList()
        modrinthDetailLoading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { RustContentStore.fetchModrinthVersions(project.slug) }
            }
            modrinthDetailLoading = false
            result.onSuccess { modrinthVersions = it }
                .onFailure { submitFailure(it) }
        }
    }

    fun installFromLink(url: String) {
        val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "linked.smod" }
        if (installingId != null) return
        installingId = "link"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = if (isHorizon && name.lowercase().endsWith(".hmod")) {
                        File(
                            File(installHome, RustContentStore.HORIZON_MODS_DIR).apply { mkdirs() },
                            name
                        )
                    } else {
                        RustContentStore.destForName(installHome, name)
                    }
                    RustContentStore.downloadVerified(url, 0L, "", dest)
                    if (isHorizon && name.lowercase().endsWith(".hmod")) {
                        val staged = RustContentStore.stageHorizonImportedMod(context, dest)
                        if (staged == null) {
                            // Content/wasm mod stays in horizon-mods; enable it now.
                            RustContentStore.enableModFile(installHome, dest, horizon = true)
                        }
                        staged
                    } else {
                        RustContentStore.enableModFile(installHome, dest, horizon = isHorizon)
                        null
                    }
                }
            }
            installingId = null
            result.onSuccess { staged ->
                if (staged != null) startHorizonImportedBuild(staged) else reloadCounter++
            }.onFailure { submitFailure(it) }
        }
    }

    // Mod Lab: store index + persisted job ids for the selected backend/build/ABI.
    LaunchedEffect(registryReload, labBackend.id, isHorizon) {
        val backend = labBackend
        val filesDir = context.filesDir
        labIndex = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.readCachedModLabIndex(filesDir, backend, labBuild, labAbi)
            }.getOrNull()
        }
        val loadedJobs = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabJobs(context, backend.id, labBuild, labAbi)
            }.getOrDefault(emptyMap())
        }
        labJobIds = loadedJobs
        val loadedAuto = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabAutoInstall(context, backend.id, labBuild, labAbi)
            }.getOrDefault(emptySet())
        }
        if (loadedAuto.isNotEmpty()) labAutoInstallShas = labAutoInstallShas + loadedAuto
        val loadedTimes = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabJobTimes(context, backend.id, labBuild, labAbi)
            }.getOrDefault(emptyMap())
        }
        if (isHorizon) {
            horizonImports = withContext(Dispatchers.IO) {
                val loaded = runCatching {
                    RustContentStore.horizonImportedMods(context)
                }.getOrDefault(emptyMap()).toMutableMap()
                if (RustContentStore.horizonNativeTrusted(context)) {
                    runCatching {
                        RustContentStore.migrateHorizonNativeImports(context, installHome)
                    }.getOrDefault(emptyList()).forEach { loaded[it.sha256] = it }
                }
                loaded
            }
        }
        if (loadedTimes.isNotEmpty()) {
            val seen = loadedJobs.entries.mapNotNull { (sha, jobId) ->
                loadedTimes[sha]?.let { jobId to it }
            }.toMap()
            if (seen.isNotEmpty()) labJobSeen = labJobSeen + seen
        }
        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.fetchModLabIndex(
                    filesDir,
                    backend,
                    labBuild,
                    labAbi,
                    indexUrl = if (isHorizon) {
                        RustContentStore.horizonModLabIndexUrl(labBuild)
                    } else {
                        RustContentStore.modLabIndexUrl(backend, labBuild)
                    }
                )
            }
        }
        fetched.onSuccess { labIndex = it }
        // On failure keep the cached/last index (statuses stay as they were;
        // only with no index at all does the UI resolve Unknown).
    }

    fun labJobIdFor(file: RustContentStore.RegistryFile): String? =
        labJobIds[file.sha256.lowercase()]

    fun labStatusFor(
        project: RustContentStore.RegistryProject,
        file: RustContentStore.RegistryFile?
    ): RustContentStore.ModLabStatus {
        if (file == null) return RustContentStore.ModLabStatus.Unknown()
        val jobId = labJobIdFor(file)
        return RustContentStore.resolveModLabStatus(
            index = labIndex,
            projectId = project.id,
            file = file,
            abi = labAbi,
            jobId = jobId,
            jobState = jobId?.let { labJobs[it] }
        )
    }

    fun requestLabBuild(
        project: RustContentStore.RegistryProject,
        file: RustContentStore.RegistryFile?
    ) {
        val target = file ?: return
        val key = target.sha256.lowercase()
        val start: () -> Unit = {
            if (key !in labRequesting && installingId == null) {
                labRequesting = labRequesting + key
                val backend = labBackend
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            if (isHorizon) {
                                RustContentStore.requestHorizonModLabBuild(
                                    context = context,
                                    build = labBuild,
                                    abi = labAbi,
                                    file = target,
                                    projectId = project.id,
                                    registry = registry,
                                    gameHome = engineHome
                                )
                            } else {
                                RustContentStore.requestModLabBuild(
                                    context = context,
                                    backend = backend,
                                    build = labBuild,
                                    abi = labAbi,
                                    file = target
                                )
                            }
                        }
                    }
                    labRequesting = labRequesting - key
                    result.onSuccess { jobId ->
                        if (isHorizon) {
                            val jobs = withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.modLabJobs(context, backend.id, labBuild, labAbi)
                                }.getOrDefault(emptyMap())
                            }
                            labJobIds = jobs
                            val times = withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.modLabJobTimes(context, backend.id, labBuild, labAbi)
                                }.getOrDefault(emptyMap())
                            }
                            val seen = jobs.entries.mapNotNull { (sha, id) ->
                                times[sha]?.let { id to it }
                            }.toMap()
                            if (seen.isNotEmpty()) labJobSeen = labJobSeen + seen
                        } else {
                            labJobIds = labJobIds + (key to jobId)
                        }
                        labJobs = labJobs - jobId
                        labFailedSince = labFailedSince - jobId
                        labJobClock = labJobClock - jobId
                        labJobSeen = labJobSeen + (jobId to System.currentTimeMillis())
                        withContext(Dispatchers.IO) {
                            runCatching {
                                RustContentStore.setModLabAutoInstall(
                                    context, backend.id, labBuild, labAbi, key, true
                                )
                            }
                        }
                        labAutoInstallShas = labAutoInstallShas + key
                        labAutoInstallFailed = labAutoInstallFailed - key
                    }.onFailure { submitFailure(it) }
                }
            }
        }
        if (isHorizon) withHorizonTrust(start) else start()
    }

    fun installReadyLabMod(
        project: RustContentStore.RegistryProject,
        file: RustContentStore.RegistryFile,
        library: RustContentStore.ModLabLibrary,
        onFinished: (Result<Unit>) -> Unit = {}
    ) {
        if (installingId != null) return
        installingId = project.id + "@" + file.version
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (isHorizon) {
                        val idx = registry ?: error("Registry not loaded")
                        if (RustContentStore.isRevoked(idx, file) ||
                            RustContentStore.isRevoked(idx, project)
                        ) {
                            error("This version was taken down by the registry")
                        }
                        val packages = RustContentStore.horizonNativeInstallPackages(
                            context = context,
                            build = labBuild,
                            abi = labAbi,
                            library = library,
                            registry = idx,
                            projectId = project.id,
                            file = file,
                            index = labIndex
                        )
                        RustContentStore.installHorizonNativeModBundle(
                            context = context,
                            gameHome = engineHome,
                            build = labBuild,
                            library = library,
                            packages = packages
                        )
                        RustContentStore.cacheInstalledModMetadata(context, engineHome, project, file.version)
                    } else {
                        val idx = registry ?: error("Registry not loaded")
                        if (RustContentStore.isRevoked(idx, file)) {
                            error("This version was taken down by the registry")
                        }
                        val fileName = file.url.substringAfterLast('/')
                        val dest = RustContentStore.destForKind(gameHome, project.kind, fileName)
                        RustContentStore.downloadVerified(file.url, file.size, file.sha256, dest)
                        RustContentStore.enableModFile(gameHome, dest, horizon = false)
                        RustContentStore.cacheInstalledModMetadata(context, gameHome, project, file.version)
                    }
                }
            }
            installingId = null
            onFinished(result)
        }
    }

    fun installProject(
        project: RustContentStore.RegistryProject,
        fileOverride: RustContentStore.RegistryFile? = null
    ) {
        if (isHorizon) {
            val file = fileOverride ?: project.latest ?: return
            if (project.kind == "native-mod") {
                // Native mods: once the Mod Lab has compiled one (Ready), verify
                // its trust gate and install the library + unpacked package;
                // otherwise start the build instead of copying the .hmod.
                val status = labStatusFor(project, file)
                if (status is RustContentStore.ModLabStatus.Ready) {
                    val library = status.library
                    withHorizonTrust {
                        installReadyLabMod(project, file, library) { result ->
                            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
                        }
                    }
                } else {
                    requestLabBuild(project, file)
                }
                return
            }
            if (installingId != null) return
            installingId = project.id + "@" + file.version
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val idx = registry ?: error("Registry not loaded")
                        if (RustContentStore.isRevoked(idx, file) ||
                            RustContentStore.isRevoked(idx, project)
                        ) {
                            error("This version was taken down by the registry")
                        }
                        val fileName = file.url.substringAfterLast('/')
                        val dest = if (project.kind == "mod") {
                            // Content/wasm mod: `<engineHome>/horizon-mods/<file>`.
                            File(
                                File(engineHome, RustContentStore.HORIZON_MODS_DIR)
                                    .apply { mkdirs() },
                                fileName
                            )
                        } else {
                            RustContentStore.destForKind(engineHome, project.kind, fileName)
                        }
                        RustContentStore.downloadVerified(file.url, file.size, file.sha256, dest)
                        RustContentStore.enableModFile(engineHome, dest, horizon = true)
                        RustContentStore.cacheInstalledModMetadata(context, engineHome, project, file.version)
                        dest
                    }
                }
                installingId = null
                result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
            }
            return
        }
        val file = fileOverride ?: project.latest ?: return
        if (installingId != null) return
        installingId = project.id + "@" + file.version
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val idx = registry ?: error("Registry not loaded")
                    if (RustContentStore.isRevoked(idx, file)) {
                        error("This version was taken down by the registry")
                    }
                    val fileName = file.url.substringAfterLast('/')
                    val dest = RustContentStore.destForKind(gameHome, project.kind, fileName)
                    RustContentStore.downloadVerified(file.url, file.size, file.sha256, dest)
                    RustContentStore.enableModFile(gameHome, dest, horizon = false)
                    RustContentStore.cacheInstalledModMetadata(context, gameHome, project, file.version)
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    val isVisible = true
        val installed = remember(reloadCounter, isHorizon) {
            if (isHorizon) RustContentStore.listInstalledHorizonMods(engineHome)
            else RustContentStore.listInstalledMods(gameHome)
        }
        val filteredProjects = remember(registry, searchQuery, kindFilter, embedded, isHorizon) {
            val all = registry?.projects ?: emptyList()
            val q = searchQuery.trim().lowercase()
            // Version-manager tab is store-only (mods). The in-game overlay
            // is multi-kind: mods, resource packs, shader packs.
            val byKind = all.filter { p ->
                if (!embedded) {
                    p.kind == "mod" || p.kind == "native-mod"
                } else when (kindFilter) {
                    "packs" -> p.kind == "resourcepack"
                    "shaders" -> p.kind == "shader" || p.kind == "shaderpack"
                    else -> p.kind == "mod" || p.kind == "native-mod"
                }
            }
            if (q.isEmpty()) byKind else byKind.filter {
                it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
                    it.summary.lowercase().contains(q)
            }
        }
        val pageSize = 20
        val pageCount = maxOf(1, (filteredProjects.size + pageSize - 1) / pageSize)
        // Registry mode only: in Modrinth modes page is the API offset and
        // must not clamp against the (near-empty) registry filtered list.
        if (!isModrinthMode && page >= pageCount) page = pageCount - 1
        val pageProjects = filteredProjects.drop(page * pageSize).take(pageSize)
        val queryIsLink = searchQuery.trim().startsWith("https://")

        // Catalog packages by SHA-256: lets the progress line and polling follow
        // every build the user requested, even when its row is not on the
        // visible page (search changed, another page, or after reopening).
        val labFilesBySha: Map<String, Pair<RustContentStore.RegistryProject, RustContentStore.RegistryFile>> =
            remember(registry) {
                val map = HashMap<String, Pair<RustContentStore.RegistryProject, RustContentStore.RegistryFile>>()
                registry?.projects?.forEach { p ->
                    if (p.kind == "native-mod") {
                        p.versions.forEach { f -> map[f.sha256.lowercase()] = p to f }
                    }
                }
                map
            }

        // Mod Lab polling: one coroutine (single-flight per job) keyed by the
        // user's active job ids, every ~5 s. Stops when none remain. A
        // non-settled `failed` is not terminal (the worker returns it while a
        // fresh request's download URL is still propagating); it keeps polling.
        val labActiveJobIds: Set<String> = remember(
            labJobIds, labJobs, labIndex, labFilesBySha, labAbi
        ) {
            val ids = mutableSetOf<String>()
            for ((sha, jobId) in labJobIds) {
                val entry = labFilesBySha[sha]
                val status = if (entry != null) {
                    RustContentStore.resolveModLabStatus(
                        index = labIndex,
                        projectId = entry.first.id,
                        file = entry.second,
                        abi = labAbi,
                        jobId = jobId,
                        jobState = labJobs[jobId]
                    )
                } else {
                    fallbackLabStatus(labIndex, sha, labAbi, jobId, labJobs[jobId])
                }
                when (status) {
                    is RustContentStore.ModLabStatus.Building,
                    is RustContentStore.ModLabStatus.Unknown -> ids += jobId
                    else -> Unit
                }
            }
            ids
        }

        // Compact progress viewer for the user's ongoing builds (replaces the
        // old explanatory subtext at the top of the Horizon catalog).
        val labProgressJobs: List<LabProgressJob> = remember(
            labJobIds, labJobs, labIndex, labFilesBySha, labAbi, labJobSeen, horizonImports
        ) {
            val out = mutableListOf<LabProgressJob>()
            val seenJobIds = mutableSetOf<String>()
            for ((sha, jobId) in labJobIds) {
                if (jobId in seenJobIds) continue
                val entry = labFilesBySha[sha]
                val status = if (entry != null) {
                    RustContentStore.resolveModLabStatus(
                        index = labIndex,
                        projectId = entry.first.id,
                        file = entry.second,
                        abi = labAbi,
                        jobId = jobId,
                        jobState = labJobs[jobId]
                    )
                } else {
                    fallbackLabStatus(labIndex, sha, labAbi, jobId, labJobs[jobId])
                }
                val building = when (status) {
                    is RustContentStore.ModLabStatus.Building -> status
                    else -> continue
                }
                seenJobIds += jobId
                val name = entry?.first?.name?.takeIf { it.isNotBlank() }
                    ?: horizonImports[sha]?.name?.takeIf { it.isNotBlank() }
                    ?: sha.take(8)
                out += LabProgressJob(jobId = jobId, name = name, status = building)
            }
            out.sortedBy { labJobSeen[it.jobId] ?: Long.MAX_VALUE }
        }

        LaunchedEffect(labBackend.id, labBuild, labAbi, labActiveJobIds) {
            if (labActiveJobIds.isEmpty()) return@LaunchedEffect
            val backend = labBackend
            val filesDir = context.filesDir
            while (true) {
                var anyActive = false
                for (jobId in labActiveJobIds) {
                    val polled = withContext(Dispatchers.IO) {
                        runCatching {
                            RustContentStore.pollModLabJob(
                                backend, labBuild, jobId,
                                route = if (isHorizon) "h2" else "v2"
                            )
                        }
                    }
                    val state = polled.getOrNull()
                    if (state != null) {
                        val now = System.currentTimeMillis()
                        labJobs = labJobs + (jobId to state)
                        if (labJobSeen[jobId] == null) {
                            labJobSeen = labJobSeen + (jobId to now)
                        }
                        state.seconds?.let { seconds ->
                            labJobClock = labJobClock + (jobId to (seconds to now))
                        }
                        when (state.state) {
                            "failed" -> {
                                if (state.settled || state.at != null) {
                                    // A published failure (compile error, or a run that failed and
                                    // wrote .failed.json): terminal at once, never a lingering
                                    // "Queued/Building" progress row.
                                    labFailedSince = labFailedSince - jobId
                                } else {
                                    val since = labFailedSince[jobId]
                                    if (since == null) {
                                        labFailedSince = labFailedSince + (jobId to now)
                                        anyActive = true
                                    } else if (now - since < LAB_TRANSIENT_FAILURE_GRACE_MS) {
                                        anyActive = true
                                    } else {
                                        // Stuck transient failure: mark settled so
                                        // the row becomes Broken with a retry path.
                                        labJobs = labJobs + (jobId to state.copy(settled = true))
                                        labFailedSince = labFailedSince - jobId
                                    }
                                }
                            }
                            "done" -> {
                                labFailedSince = labFailedSince - jobId
                                // Done on the worker: re-fetch the store index;
                                // Ready comes from the index row, not the poll.
                                val refreshed = withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.fetchModLabIndex(
                                            filesDir, backend, labBuild, labAbi,
                                            indexUrl = if (isHorizon) {
                                                RustContentStore.horizonModLabIndexUrl(labBuild)
                                            } else {
                                                RustContentStore.modLabIndexUrl(backend, labBuild)
                                            }
                                        )
                                    }
                                }
                                refreshed.onSuccess { labIndex = it }
                                val ready = refreshed.getOrNull()
                                    ?.mods?.any { it.job == jobId } == true
                                if (!ready) anyActive = true
                            }
                            else -> {
                                labFailedSince = labFailedSince - jobId
                                anyActive = true
                            }
                        }
                    } else {
                        // Network failure: keep the last known badge and retry
                        // while the screen stays open.
                        val failedSettled = labJobs[jobId]?.let {
                            it.state == "failed" && (it.settled || it.at != null)
                        } == true
                        if (!failedSettled) anyActive = true
                    }
                }
                if (!anyActive) break
                delay(5000)
            }
        }

        // An imported native .hmod is installed automatically as soon as its Mod Lab build is
        // Ready (and a published compile failure is shown once instead of lingering silently).
        LaunchedEffect(
            isHorizon, labIndex, labJobs, labJobIds, horizonImports, labAbi, labBuild,
            registry, installingId, horizonImporting, horizonInstallFailed
        ) {
            if (!isHorizon || horizonImports.isEmpty()) return@LaunchedEffect
            for (imported in horizonImports.values.toList()) {
                val sha = imported.sha256
                if (imported.installed || sha in horizonImporting) continue
                val jobId = labJobIds[sha]
                if (jobId == null) {
                    // Recover an import staged just before the app/screen closed, or a second
                    // file from one batch whose trust prompt was replaced by the next file.
                    if (sha !in horizonInstallFailed &&
                        RustContentStore.horizonNativeTrusted(context)
                    ) {
                        startHorizonImportedBuild(imported)
                    }
                    continue
                }
                val jobState = labJobs[jobId]
                when (val status = fallbackLabStatus(labIndex, sha, labAbi, jobId, jobState)) {
                    is RustContentStore.ModLabStatus.Ready -> {
                        if (installingId == null && horizonImporting.isEmpty() &&
                            sha !in horizonInstallFailed
                        ) {
                            val library = status.library
                            val indexNow = labIndex
                            val registryNow = registry
                            val gameHome = engineHome
                            horizonImporting = horizonImporting + sha
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.installHorizonImportedNativeMod(
                                            context = context,
                                            gameHome = gameHome,
                                            build = labBuild,
                                            abi = labAbi,
                                            library = library,
                                            imported = imported,
                                            registry = registryNow,
                                            index = indexNow
                                        )
                                    }
                                }
                                horizonImporting = horizonImporting - sha
                                result.onSuccess {
                                    horizonImports = withContext(Dispatchers.IO) {
                                        runCatching {
                                            RustContentStore.horizonImportedMods(context)
                                        }.getOrDefault(emptyMap())
                                    }
                                    val project = registryNow?.projects?.firstOrNull {
                                        it.id == imported.id
                                    } ?: RustContentStore.cachedHorizonCatalogRegistry(context)
                                        ?.projects?.firstOrNull { it.id == imported.id }
                                    if (project != null) {
                                        withContext(Dispatchers.IO) {
                                            runCatching {
                                                RustContentStore.cacheInstalledModMetadata(
                                                    context, engineHome, project, imported.version
                                                )
                                            }
                                        }
                                    }
                                    labInstalledNotices = labInstalledNotices +
                                        imported.name.ifBlank { imported.id }
                                    reloadCounter++
                                }.onFailure {
                                    horizonInstallFailed = horizonInstallFailed + sha
                                    submitFailure(it)
                                }
                            }
                        }
                    }
                    is RustContentStore.ModLabStatus.Broken -> {
                        if (sha !in horizonFailedReported) {
                            horizonFailedReported = horizonFailedReported + sha
                            labBrokenDetail = status
                            horizonImports = horizonImports - sha
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.removeHorizonImportedMod(context, sha)
                                    }
                                }
                                reloadCounter++
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }

        // Catalog native mods requested from this screen are installed and enabled
        // automatically once their Mod Lab build is Ready, then announced with a dialog.
        LaunchedEffect(
            labAutoInstallShas, labIndex, labJobs, labJobIds, labFilesBySha, labAbi, labBuild,
            installingId, labAutoInstalling, labAutoInstallFailed
        ) {
            if (labAutoInstallShas.isEmpty() || installingId != null) return@LaunchedEffect
            for (sha in labAutoInstallShas) {
                if (sha in labAutoInstalling || sha in labAutoInstallFailed) continue
                val entry = labFilesBySha[sha] ?: continue
                val jobId = labJobIds[sha] ?: continue
                val (project, file) = entry
                val status = RustContentStore.resolveModLabStatus(
                    index = labIndex,
                    projectId = project.id,
                    file = file,
                    abi = labAbi,
                    jobId = jobId,
                    jobState = labJobs[jobId]
                )
                when (status) {
                    is RustContentStore.ModLabStatus.Ready -> {
                        if (isHorizon && !RustContentStore.horizonNativeTrusted(context)) {
                            return@LaunchedEffect
                        }
                        val library = status.library
                        labAutoInstalling = labAutoInstalling + sha
                        installReadyLabMod(project, file, library) { result ->
                            labAutoInstalling = labAutoInstalling - sha
                            result.onSuccess {
                                labAutoInstallShas = labAutoInstallShas - sha
                                labAutoInstallFailed = labAutoInstallFailed - sha
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            RustContentStore.setModLabAutoInstall(
                                                context, labBackend.id, labBuild, labAbi, sha, false
                                            )
                                        }
                                    }
                                }
                                labInstalledNotices = labInstalledNotices + project.name
                                reloadCounter++
                            }.onFailure {
                                labAutoInstallFailed = labAutoInstallFailed + sha
                                submitFailure(it)
                            }
                        }
                        break
                    }
                    is RustContentStore.ModLabStatus.Broken -> {
                        labAutoInstallShas = labAutoInstallShas - sha
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    RustContentStore.setModLabAutoInstall(
                                        context, labBackend.id, labBuild, labAbi, sha, false
                                    )
                                }
                            }
                        }
                        break
                    }
                    else -> Unit
                }
            }
        }

        val ctx = rememberAnimatedContext(isVisible = isVisible)

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
        VersionChunkBackground(
            modifier = if (embedded) {
                Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxHeight(0.92f)
                    .animated(ctx)
            } else {
                Modifier
                    .fillMaxSize()
                    .padding(all = 12.dp)
                    .animated(ctx)
            },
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
                        SimpleTextInputField(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 4.dp),
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                page = 0
                            },
                            hint = {
                                Text(
                                    text = stringResource(R.string.rust_mods_search_hint),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            singleLine = true
                        )
                        if (queryIsLink) {
                            IconTextButton(
                                onClick = { installFromLink(searchQuery.trim()) },
                                painter = painterResource(R.drawable.ic_download_2_filled),
                                text = stringResource(R.string.rust_mods_install_from_link),
                                enabled = installingId == null
                            )
                        }
                        val importDir = File(
                            installHome,
                            when (kindFilter) {
                                "packs" -> "resourcepacks"
                                "shaders" -> "shaderpacks"
                                else -> if (isHorizon) {
                                    RustContentStore.HORIZON_MODS_DIR
                                } else {
                                    RustContentStore.MODS_DIR
                                }
                            }
                        )
                        val importExtensions = when (kindFilter) {
                            "packs" -> listOf("zip")
                            "shaders" -> listOf("zip", "sshader", "hshader")
                            else -> listOf(if (isHorizon) "hmod" else "smod", "hmod", "jar")
                        }
                        val taskBuilder = rememberMultipleUriImportTaskBuilder(
                            id = "RustMods.Import.$kindFilter",
                            targetDir = importDir,
                            checkExtension = importExtensions,
                            submitError = submitError,
                            onFileCopied = { task, file ->
                                if (isHorizon && file.extension.lowercase() == "hmod") {
                                    val staged = withContext(Dispatchers.IO) {
                                        RustContentStore.stageHorizonImportedMod(context, file)
                                    }
                                    if (staged != null) {
                                        withContext(Dispatchers.Main.immediate) {
                                            startHorizonImportedBuild(staged)
                                        }
                                    }
                                }
                            },
                            onImported = { reloadCounter++ }
                        )
                        if (embedded) {
                            Box {
                                IconTextButton(
                                    onClick = { kindMenuExpanded = true },
                                    painter = painterResource(R.drawable.ic_arrow_drop_down_rounded),
                                    text = stringResource(
                                        when (kindFilter) {
                                            "packs" -> R.string.rust_store_filter_packs
                                            "shaders" -> R.string.rust_store_filter_shaders
                                            else -> R.string.rust_store_filter_mods
                                        }
                                    )
                                )
                                DropdownMenu(
                                    expanded = kindMenuExpanded,
                                    onDismissRequest = { kindMenuExpanded = false }
                                ) {
                                    listOf(
                                        "mods" to R.string.rust_store_filter_mods,
                                        "packs" to R.string.rust_store_filter_packs,
                                        "shaders" to R.string.rust_store_filter_shaders
                                    ).forEach { (value, labelRes) ->
                                        DropdownMenuItem(
                                            text = { Text(text = stringResource(labelRes)) },
                                            onClick = {
                                                kindFilter = value
                                                page = 0
                                                kindMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        } else {
                        ImportMultipleFileButton(
                            extension = when {
                                kindFilter == "shaders" -> "*"
                                kindFilter != "mods" -> "zip"
                                isHorizon -> "hmod"
                                else -> "smod"
                            },
                            progressUris = { uris ->
                                TaskSystem.submitTask(taskBuilder(uris))
                            }
                        )
                        IconButton(
                            onClick = {
                                if (eventViewModel != null) {
                                    eventViewModel.sendEvent(
                                        EventViewModel.Event.OpenFileManager(
                                            rootPath = installHome.absolutePath,
                                            currentPath = importDir.absolutePath
                                        )
                                    )
                                } else {
                                    // Overlay host has no shared EventViewModel:
                                    // launch the file manager directly.
                                    android.zeryth.launcher.filemanager.FileManagerLauncher.launch(
                                        context = context,
                                        rootPath = installHome.absolutePath,
                                        currentPath = importDir.absolutePath
                                    )
                                }
                            }
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder_outlined),
                                contentDescription = stringResource(R.string.rust_mods_open_folder)
                            )
                        }
                        IconButton(onClick = {
                            registryReload++
                            reloadCounter++
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.generic_refresh)
                            )
                        }
                        }
                        if (onClose != null) {
                            IconButton(onClick = onClose) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.generic_close)
                                )
                            }
                        }
                    }
                }

                PullToRefreshLayout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    isRefreshing = false,
                    enabled = true,
                    onRefresh = {
                        registryReload++
                        reloadCounter++
                    },
                ) {
                    val scrollState = rememberLazyListState()
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        state = scrollState
                    ) {
                        if (isHorizon && labProgressJobs.isNotEmpty()) {
                            item(key = "horizon_mod_lab_progress") {
                                ModLabProgressLine(
                                    jobs = labProgressJobs,
                                    seenAt = labJobSeen,
                                    clock = labJobClock,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                )
                            }
                        }
                        if ((!isModrinthMode && registry == null && registryError == null) ||
                            (isModrinthMode && modrinthLoading)
                        ) {
                            item(key = "registry_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 260.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.LoadingIndicator()
                                }
                            }
                        }
                        if (registryError != null) {
                            item(key = "warning_registry") {
                                WarningItem(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    onClick = { registryReload++ }
                                ) {
                                    Text(
                                        text = registryError ?: "",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                            }
                        }

                        if ((!isModrinthMode && registry != null && pageProjects.isEmpty()) ||
                            (isModrinthMode && !modrinthLoading && modrinthProjects.isEmpty())
                        ) {
                            item(key = "browse_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ScalingLabel(text = stringResource(R.string.rust_mods_no_results))
                                }
                            }
                        }
                        if (!isModrinthMode) {
                        items(items = pageProjects, key = { "project_" + it.id }) { project ->
                            val fileName = project.latest?.url?.substringAfterLast('/') ?: ""
                            // Horizon native mods install as dirs and content mods as
                            // .hmod files under engineHome; use the installed scan there.
                            val isInstalled = if (isHorizon) {
                                installed.any { it.id == project.id }
                            } else {
                                RustContentStore.destForKind(gameHome, project.kind, fileName)
                                    .isFile
                            }
                            val installedVersion = installed.firstOrNull { it.id == project.id }?.version
                            val updateAvailable = isInstalled && !installedVersion.isNullOrBlank() &&
                                project.latest != null && installedVersion != project.latest.version
                            val iconBytes = project.icon?.let { rememberRegistryBytes(it) }
                            val labLatestSha = project.latest?.sha256?.lowercase()
                            RustManagerItemRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                title = project.name,
                                subtitle = listOfNotNull(
                                    project.summary.takeIf { it.isNotBlank() },
                                    project.id +
                                        if (project.kind == "native-mod") " · " +
                                            stringResource(R.string.rust_mods_native_source) else ""
                                ).joinToString("\n"),
                                iconBytes = iconBytes,
                                trailing = {
                                    val labStatus = if (project.kind == "native-mod") {
                                        labStatusFor(project, project.latest)
                                    } else null
                                    if (labStatus == null) {
                                        IconTextButton(
                                            onClick = { installProject(project) },
                                            painter = painterResource(
                                                if (isInstalled && !updateAvailable) R.drawable.ic_check
                                                else R.drawable.ic_download_2_filled
                                            ),
                                            text = stringResource(
                                                when {
                                                    updateAvailable -> R.string.rust_mods_update
                                                    isInstalled -> R.string.rust_mods_installed_mark
                                                    else -> R.string.generic_download
                                                }
                                            ),
                                            enabled = (!isInstalled || updateAvailable) &&
                                                installingId != project.id + "@" + (project.latest?.version ?: "")
                                        )
                                    } else {
                                        Column(horizontalAlignment = Alignment.End) {
                                            ModLabStatusChip(
                                                status = labStatus,
                                                onClick = if (labStatus is RustContentStore.ModLabStatus.Broken) {
                                                    { labBrokenDetail = labStatus }
                                                } else null
                                            )
                                            when (labStatus) {
                                                is RustContentStore.ModLabStatus.Ready,
                                                is RustContentStore.ModLabStatus.Unknown,
                                                is RustContentStore.ModLabStatus.Broken -> {
                                                    // Ready, offline/unknown, and broken all keep
                                                    // the existing verified install flow as-is.
                                                    IconTextButton(
                                                        onClick = { installProject(project) },
                                                        painter = painterResource(
                                                            if (isInstalled && !updateAvailable) R.drawable.ic_check
                                                            else R.drawable.ic_download_2_filled
                                                        ),
                                                        text = stringResource(
                                                            when {
                                                                updateAvailable -> R.string.rust_mods_update
                                                                isInstalled -> R.string.rust_mods_installed_mark
                                                                else -> R.string.generic_download
                                                            }
                                                        ),
                                                        enabled = (!isInstalled || updateAvailable) &&
                                                            installingId != project.id + "@" +
                                                            (project.latest?.version ?: "")
                                                    )
                                                }
                                                is RustContentStore.ModLabStatus.NotBuilt -> {
                                                    IconTextButton(
                                                        onClick = { requestLabBuild(project, project.latest) },
                                                        painter = painterResource(R.drawable.ic_build_filled),
                                                        text = stringResource(R.string.rust_mod_lab_request_build),
                                                        enabled = labLatestSha != null &&
                                                            labLatestSha !in labRequesting &&
                                                            installingId == null
                                                    )
                                                }
                                                is RustContentStore.ModLabStatus.Building -> {
                                                    IconTextButton(
                                                        onClick = {},
                                                        painter = painterResource(R.drawable.ic_build_outlined),
                                                        text = labBuildingLabel(labStatus),
                                                        enabled = false
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    IconButton(onClick = { detailProject = project }) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_info_outlined),
                                            contentDescription = stringResource(R.string.rust_mods_details)
                                        )
                                    }
                                }
                            )
                        }
                        } else {
                            items(items = modrinthProjects, key = { "modrinth_" + it.slug }) { project ->
                                val iconBytes = project.icon?.let { rememberRegistryBytes(it) }
                                RustManagerItemRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    title = project.title,
                                    subtitle = listOfNotNull(
                                        project.summary.takeIf { it.isNotBlank() },
                                        if (project.downloads > 0) {
                                            stringResource(R.string.rust_mods_modrinth_title) +
                                                " · ${project.downloads} downloads"
                                        } else {
                                            null
                                        }
                                    ).joinToString("\n"),
                                    iconBytes = iconBytes,
                                    trailing = {
                                        IconTextButton(
                                            onClick = { installModrinthLatest(project) },
                                            painter = painterResource(R.drawable.ic_download_2_filled),
                                            text = stringResource(R.string.generic_download),
                                            enabled = installingId != "modrinth-latest:${project.slug}"
                                        )
                                        IconButton(onClick = { openModrinthDetail(project) }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_info_outlined),
                                                contentDescription = stringResource(R.string.rust_mods_details)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        if ((!isModrinthMode && filteredProjects.isNotEmpty()) ||
                            (isModrinthMode && modrinthProjects.isNotEmpty())
                        ) {
                            item(key = "pagination") {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    ScalingActionButton(
                                        modifier = Modifier.padding(end = 12.dp),
                                        enabled = page > 0,
                                        onClick = { page-- }
                                    ) {
                                        Text(text = stringResource(R.string.generic_previous_page))
                                    }
                                    ScalingActionButton(
                                        enabled = if (isModrinthMode) {
                                            modrinthProjects.size >= 20
                                        } else {
                                            page < pageCount - 1
                                        },
                                        onClick = { page++ }
                                    ) {
                                        Text(text = stringResource(R.string.generic_next_page))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        } // centering Box (embedded)

        detailProject?.let { project ->
            AlertDialog(
                onDismissRequest = { detailProject = null },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        project.icon?.let { iconUrl ->
                            RegistryImage(
                                url = iconUrl,
                                modifier = Modifier.size(72.dp)
                            )
                        }
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = project.id + " · " + project.kind +
                                (project.latest?.let { " · v" + it.version } ?: ""),
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (project.kind == "native-mod" && project.latest != null) {
                            val latestStatus = labStatusFor(project, project.latest)
                            ModLabStatusChip(
                                status = latestStatus,
                                modifier = Modifier.padding(top = 4.dp),
                                onClick = if (latestStatus is RustContentStore.ModLabStatus.Broken) {
                                    { labBrokenDetail = latestStatus }
                                } else null
                            )
                        }
                        val body = project.description.ifBlank { project.summary }
                        if (body.isNotBlank()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = body,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (project.authors.isNotEmpty()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = stringResource(R.string.rust_mods_authors) + ": " +
                                    project.authors.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (project.license.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.rust_mods_license) + ": " + project.license,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (project.source.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(project.source))
                                        )
                                    }
                                }
                            ) {
                                Text(text = stringResource(R.string.rust_mods_source))
                            }
                        }
                        if (project.screenshots.isNotEmpty()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = stringResource(R.string.rust_mods_screenshots),
                                style = MaterialTheme.typography.titleSmall
                            )
                            FlowRow(modifier = Modifier.padding(top = 4.dp)) {
                                project.screenshots.take(6).forEach { shot ->
                                    RegistryImage(
                                        url = shot,
                                        modifier = Modifier
                                            .padding(end = 8.dp, bottom = 8.dp)
                                            .size(120.dp)
                                            .clickable {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(shot))
                                                    )
                                                }
                                            }
                                    )
                                }
                            }
                        }
                        Text(
                            modifier = Modifier.padding(top = 8.dp),
                            text = stringResource(R.string.rust_mods_versions),
                            style = MaterialTheme.typography.titleSmall
                        )
                        project.versions.forEach { file ->
                            val revoked = registry?.let { RustContentStore.isRevoked(it, file) } ?: false
                            val versionInstalled = if (isHorizon) {
                                installed.any { it.id == project.id }
                            } else {
                                RustContentStore.destForKind(
                                    gameHome, project.kind, file.url.substringAfterLast('/')
                                ).isFile
                            }
                            FlowRow(
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(end = 12.dp),
                                    text = "v" + file.version + " · " + formatBytes(file.size) +
                                        if (revoked) " · " + stringResource(R.string.rust_mods_revoked) else "",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (project.kind != "native-mod") {
                                    OutlinedButton(
                                        enabled = !revoked && installingId != project.id + "@" + file.version,
                                        onClick = { installProject(project, file) }
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (versionInstalled) R.string.rust_mods_installed_mark
                                                else R.string.generic_download
                                            )
                                        )
                                    }
                                } else {
                                    val labStatus = labStatusFor(project, file)
                                    val fileSha = file.sha256.lowercase()
                                    ModLabStatusChip(
                                        status = labStatus,
                                        modifier = Modifier.padding(end = 8.dp),
                                        onClick = if (labStatus is RustContentStore.ModLabStatus.Broken) {
                                            { labBrokenDetail = labStatus }
                                        } else null
                                    )
                                    when (labStatus) {
                                        is RustContentStore.ModLabStatus.Ready,
                                        is RustContentStore.ModLabStatus.Unknown,
                                        is RustContentStore.ModLabStatus.Broken -> {
                                            OutlinedButton(
                                                enabled = !revoked &&
                                                    installingId != project.id + "@" + file.version,
                                                onClick = { installProject(project, file) }
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (versionInstalled) R.string.rust_mods_installed_mark
                                                        else R.string.generic_download
                                                    )
                                                )
                                            }
                                        }
                                        is RustContentStore.ModLabStatus.NotBuilt -> {
                                            OutlinedButton(
                                                enabled = !revoked && fileSha !in labRequesting &&
                                                    installingId == null,
                                                onClick = { requestLabBuild(project, file) }
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        R.string.rust_mod_lab_request_build
                                                    )
                                                )
                                            }
                                        }
                                        is RustContentStore.ModLabStatus.Building -> {
                                            OutlinedButton(
                                                enabled = false,
                                                onClick = {}
                                            ) {
                                                Text(text = labBuildingLabel(labStatus))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { detailProject = null }) {
                        Text(text = stringResource(R.string.generic_close))
                    }
                }
            )
        }

        labBrokenDetail?.let { broken ->
            AlertDialog(
                onDismissRequest = { labBrokenDetail = null },
                title = {
                    Text(text = stringResource(R.string.rust_mod_lab_build_failed))
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = stringResource(R.string.rust_mod_lab_job) + ": " + broken.jobId,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = stringResource(R.string.rust_mod_lab_state) + ": " + broken.state,
                            style = MaterialTheme.typography.bodySmall
                        )
                        broken.error?.takeIf { it.isNotBlank() }?.let { rawError ->
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = rawError,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { labBrokenDetail = null }) {
                        Text(text = stringResource(R.string.generic_close))
                    }
                }
            )
        }

        if (labInstalledNotices.isNotEmpty()) {
            val notice = labInstalledNotices.first()
            AlertDialog(
                onDismissRequest = { labInstalledNotices = labInstalledNotices.drop(1) },
                title = {
                    Text(text = stringResource(R.string.rust_mod_lab_installed_title))
                },
                text = {
                    Text(text = stringResource(R.string.rust_mod_lab_installed_message, notice))
                },
                confirmButton = {
                    TextButton(onClick = { labInstalledNotices = labInstalledNotices.drop(1) }) {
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

        modrinthDetail?.let { project ->
            AlertDialog(
                onDismissRequest = { modrinthDetail = null },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        project.icon?.let { iconUrl ->
                            RegistryImage(
                                url = iconUrl,
                                modifier = Modifier.size(72.dp)
                            )
                        }
                        Text(
                            text = project.title,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = project.slug +
                                if (project.downloads > 0) " · ${project.downloads} downloads" else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (project.summary.isNotBlank()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = project.summary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Text(
                            modifier = Modifier.padding(top = 8.dp),
                            text = stringResource(R.string.rust_mods_versions),
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (modrinthDetailLoading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.material3.LoadingIndicator()
                            }
                        } else {
                            modrinthVersions.forEach { file ->
                                val dest = RustContentStore.destForKind(
                                    installHome, modrinthKind, file.fileName
                                )
                                val versionInstalled = dest.isFile
                                FlowRow(
                                    modifier = Modifier.padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        modifier = Modifier.padding(end = 12.dp),
                                        text = "v" + file.version + " · " + formatBytes(file.size),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    OutlinedButton(
                                        enabled = installingId !=
                                            "modrinth:${project.slug}@${file.version}",
                                        onClick = { installModrinthFile(project.slug, file) }
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (versionInstalled) R.string.rust_mods_installed_mark
                                                else R.string.generic_download
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { modrinthDetail = null }) {
                        Text(text = stringResource(R.string.generic_close))
                    }
                }
            )
        }

    }

/** Mod Lab status chip (Ready / Not built / Building / Broken / Unknown). */
@Composable
private fun ModLabStatusChip(
    status: RustContentStore.ModLabStatus,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val clickHandler = onClick?.takeIf { status is RustContentStore.ModLabStatus.Broken }
    val detailsLabel = if (clickHandler != null) {
        stringResource(R.string.rust_mod_lab_details)
    } else ""
    val label = when (status) {
        is RustContentStore.ModLabStatus.Ready -> stringResource(R.string.rust_mod_lab_ready)
        is RustContentStore.ModLabStatus.NotBuilt -> stringResource(R.string.rust_mod_lab_not_built)
        is RustContentStore.ModLabStatus.Building -> labBuildingLabel(status)
        is RustContentStore.ModLabStatus.Broken -> stringResource(R.string.rust_mod_lab_broken)
        is RustContentStore.ModLabStatus.Unknown -> stringResource(R.string.rust_mod_lab_unknown)
    }
    val container = when (status) {
        is RustContentStore.ModLabStatus.Ready -> MaterialTheme.colorScheme.primaryContainer
        is RustContentStore.ModLabStatus.NotBuilt -> MaterialTheme.colorScheme.surfaceVariant
        is RustContentStore.ModLabStatus.Building -> MaterialTheme.colorScheme.secondaryContainer
        is RustContentStore.ModLabStatus.Broken -> MaterialTheme.colorScheme.errorContainer
        is RustContentStore.ModLabStatus.Unknown -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when (status) {
        is RustContentStore.ModLabStatus.Ready -> MaterialTheme.colorScheme.onPrimaryContainer
        is RustContentStore.ModLabStatus.NotBuilt -> MaterialTheme.colorScheme.onSurfaceVariant
        is RustContentStore.ModLabStatus.Building -> MaterialTheme.colorScheme.onSecondaryContainer
        is RustContentStore.ModLabStatus.Broken -> MaterialTheme.colorScheme.onErrorContainer
        is RustContentStore.ModLabStatus.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = if (clickHandler != null) {
            modifier
                .clickable(
                    onClickLabel = detailsLabel.ifEmpty { null },
                    role = Role.Button,
                    onClick = clickHandler
                )
                .semantics { contentDescription = label + ", " + detailsLabel }
        } else modifier,
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            text = label,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

/** Button/chip text for a build in progress: the worker's state, no invented reasons. */
@Composable
private fun labBuildingLabel(status: RustContentStore.ModLabStatus.Building): String =
    when (status.state) {
        "queued" -> stringResource(R.string.rust_mod_lab_queued)
        "done" -> stringResource(R.string.rust_mod_lab_finishing)
        else -> stringResource(R.string.rust_mod_lab_building)
    }

/** One in-progress Mod Lab build shown in the catalog's compact progress line. */
internal data class LabProgressJob(
    val jobId: String,
    val name: String,
    val status: RustContentStore.ModLabStatus.Building
)

/**
 * Fallback status when the catalog project for a persisted job is not loaded: the store index and
 * the worker poll state still decide Ready/Broken/in-progress without a RegistryFile.
 */
internal fun fallbackLabStatus(
    index: RustContentStore.ModLabIndex?,
    sha: String,
    abi: String,
    jobId: String,
    state: RustContentStore.ModLabJobState?
): RustContentStore.ModLabStatus {
    if (index != null) {
        index.readyFor(sha, abi)?.let { return RustContentStore.ModLabStatus.Ready(it) }
        index.failed.firstOrNull { it.job == jobId && it.settled }?.let {
            return RustContentStore.ModLabStatus.Broken(
                jobId = it.job,
                state = "failed",
                error = it.error.takeIf { e -> e.isNotBlank() },
                settled = true
            )
        }
        index.failed.firstOrNull { it.source == sha && it.abi == abi && it.settled }?.let {
            return RustContentStore.ModLabStatus.Broken(
                jobId = it.job,
                state = "failed",
                error = it.error.takeIf { e -> e.isNotBlank() },
                settled = true
            )
        }
    }
    if (state == null) {
        return if (index == null) {
            RustContentStore.ModLabStatus.Unknown()
        } else {
            RustContentStore.ModLabStatus.Building(jobId, "queued")
        }
    }
    return when (state.state) {
        "failed" -> if (state.settled || state.at != null) {
            RustContentStore.ModLabStatus.Broken(jobId, "failed", state.error, true)
        } else {
            RustContentStore.ModLabStatus.Building(jobId, "queued", state.ahead, state.seconds)
        }
        "done" -> RustContentStore.ModLabStatus.Building(jobId, "done", state.ahead, state.seconds)
        "queued", "building" -> RustContentStore.ModLabStatus.Building(jobId, state.state, state.ahead, state.seconds)
        else -> RustContentStore.ModLabStatus.Unknown(state.state.takeIf { it.isNotBlank() })
    }
}

/** `mm:ss` / `h:mm:ss` elapsed-time label for a running build. */
private fun formatLabElapsed(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(java.util.Locale.US, h, m, s)
    } else {
        "%d:%02d".format(java.util.Locale.US, m, s)
    }
}

/**
 * Compact one-line progress viewer for the user's ongoing builds: mod names, state, elapsed timer
 * and queue position when queued. Kept to a single `labelMedium` line (the same vertical padding the
 * old explanatory note used, but never taller than it) and horizontally scrollable when several
 * builds run at once.
 */
@Composable
internal fun ModLabProgressLine(
    jobs: List<LabProgressJob>,
    seenAt: Map<String, Long>,
    clock: Map<String, Pair<Long, Long>>,
    modifier: Modifier = Modifier
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(jobs.isNotEmpty()) {
        if (jobs.isEmpty()) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }
    if (jobs.isEmpty()) return
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.rust_mod_lab_progress_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1
        )
        jobs.forEach { job ->
            val stateLabel = when (job.status.state) {
                "queued" -> stringResource(R.string.rust_mod_lab_queued)
                "done" -> stringResource(R.string.rust_mod_lab_finishing)
                else -> stringResource(R.string.rust_mod_lab_building)
            }
            val clockBase = clock[job.jobId]
            val elapsed = if (clockBase != null) {
                clockBase.first + ((nowMs - clockBase.second) / 1000L).coerceAtLeast(0L)
            } else {
                ((nowMs - (seenAt[job.jobId] ?: nowMs)) / 1000L).coerceAtLeast(0L)
            }
            val aheadText = job.status.ahead
                ?.takeIf { job.status.state == "queued" && it > 0 }
                ?.let { stringResource(R.string.rust_mod_lab_progress_ahead, it) }
            val details = listOfNotNull(
                stateLabel,
                formatLabElapsed(elapsed),
                aheadText
            ).joinToString(" · ")
            Text(
                modifier = Modifier.padding(start = 10.dp),
                text = "${job.name} · $details",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}

/** Cached registry image bytes (`mod-browser/icons/`), best-effort. */
@Composable
private fun rememberRegistryBytes(url: String): ByteArray? {
    val context = LocalContext.current
    var bytes by remember(url) { mutableStateOf(registryIconMemory.get(url)) }
    LaunchedEffect(url) {
        if (bytes != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            registryIconMemory.get(url)?.let { return@withContext it }
            val dir = File(context.filesDir, "mod-browser/icons").apply { mkdirs() }
            val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val cache = File(dir, "$key.img")
            fun decodes(data: ByteArray): Boolean {
                if (data.isEmpty()) return false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                return bounds.outWidth > 0 && bounds.outHeight > 0
            }
            // A cached file is only trusted when it still decodes: a partial
            // or poisoned cache entry used to hide the icon forever.
            val cached = if (cache.isFile) cache.readBytes() else null
            if (cached != null && decodes(cached)) {
                registryIconMemory.put(url, cached)
                return@withContext cached
            }
            if (cached != null) cache.delete()
            // The catalog host can throttle a burst of icon requests or drop a
            // single connection: retry transient failures and bound parallelism
            // so real icons do not stay as the placeholder for good.
            var fetched: ByteArray? = null
            var lastError: Throwable? = null
            for (attempt in 0 until 3) {
                if (attempt > 0) delay(600L * attempt)
                val result = runCatching {
                    registryIconSemaphore.withPermit {
                        RustContentStore.fetchBytes(
                            url,
                            4L * 1024 * 1024,
                            connectTimeoutMs = 10_000,
                            readTimeoutMs = 15_000
                        )
                    }
                }
                val data = result.getOrNull()
                if (data == null) {
                    lastError = result.exceptionOrNull()
                    continue
                }
                if (!decodes(data)) {
                    android.util.Log.w("SunriseModsManager", "registry icon is not an image: $url")
                    break
                }
                fetched = data
                break
            }
            val data = fetched ?: run {
                lastError?.let {
                    android.util.Log.w("SunriseModsManager", "registry icon fetch failed: $url", it)
                }
                return@withContext null
            }
            // Atomic-ish replace: never leave a half-written cache.
            val part = File(dir, "$key.tmp")
            part.writeBytes(data)
            if (!part.renameTo(cache)) {
                part.copyTo(cache, overwrite = true)
                part.delete()
            }
            registryIconMemory.put(url, data)
            data
        }
        bytes = loaded
    }
    return bytes
}

/** Registry icon/screenshot bitmap, disk-cached (best-effort). */
@Composable
private fun RegistryImage(url: String, modifier: Modifier = Modifier) {
    val bytes = rememberRegistryBytes(url)
    val bitmap: Bitmap? = remember(bytes) {
        bytes?.let { b ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(b, 0, b.size, opts)
        }
    }
    bitmap?.let { bmp ->
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier
        )
    }
}

private fun formatBytes(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024.0)
    size < 1024 * 1024 * 1024 -> "%.1f MB".format(size / (1024.0 * 1024.0))
    else -> "%.2f GB".format(size / (1024.0 * 1024.0 * 1024.0))
}
