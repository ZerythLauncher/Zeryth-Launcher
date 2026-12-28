@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package android.zeryth.launcher.ui.screens.content.versions

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private const val TAG = "SunriseModsManager"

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
    var labRequesting by remember { mutableStateOf<Set<String>>(emptySet()) }
    var labBrokenDetail by remember {
        mutableStateOf<RustContentStore.ModLabStatus.Broken?>(null)
    }
    // One-time trust confirmation before the first Horizon native-mod compile
    // or install (native mods are Rust code running with the game's access).
    var trustAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun withHorizonTrust(action: () -> Unit) {
        if (!isHorizon || RustContentStore.horizonNativeTrusted(context)) {
            action()
        } else {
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
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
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
        labJobIds = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.modLabJobs(context, backend.id, labBuild, labAbi)
            }.getOrDefault(emptyMap())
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

    fun requestLabBuild(file: RustContentStore.RegistryFile?) {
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
                                    file = target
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
                        labJobIds = labJobIds + (key to jobId)
                        labJobs = labJobs - jobId
                    }.onFailure { submitFailure(it) }
                }
            }
        }
        if (isHorizon) withHorizonTrust(start) else start()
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
                        if (installingId != null) return@withHorizonTrust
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
                                    RustContentStore.installHorizonNativeMod(
                                        context = context,
                                        gameHome = engineHome,
                                        build = labBuild,
                                        library = library,
                                        hmodUrl = file.url,
                                        hmodSize = file.size,
                                        hmodSha256 = file.sha256
                                    )
                                }
                            }
                            installingId = null
                            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
                        }
                    }
                } else {
                    requestLabBuild(file)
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

        // Mod Lab polling: one coroutine (single-flight per job) keyed by the
        // active job ids on screen (native-mod latest files on the page and
        // versions in the open detail), every ~5 s. Stops when none remain.
        val labActiveJobIds: Set<String> = remember(
            pageProjects, detailProject, labJobIds, labIndex, labJobs, labAbi
        ) {
            val files = mutableListOf<RustContentStore.RegistryFile>()
            pageProjects.forEach { p ->
                if (p.kind == "native-mod") p.latest?.let { files += it }
            }
            detailProject?.let { d ->
                if (d.kind == "native-mod") files += d.versions
            }
            val ids = mutableSetOf<String>()
            for (file in files) {
                val sha = file.sha256.lowercase()
                val jobId = labJobIds[sha] ?: continue
                val idx = labIndex
                if (idx != null) {
                    if (idx.readyFor(sha, labAbi) != null) continue
                    if (idx.failed.any { it.job == jobId }) continue
                }
                when (labJobs[jobId]?.state) {
                    "failed" -> Unit
                    "done" -> if (idx == null || idx.mods.none { it.job == jobId }) ids += jobId
                    else -> ids += jobId
                }
            }
            ids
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
                        labJobs = labJobs + (jobId to state)
                        when (state.state) {
                            "failed" -> Unit
                            "done" -> {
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
                            else -> anyActive = true
                        }
                    } else {
                        // Network failure: keep the last known badge and retry
                        // while the screen stays open.
                        if (labJobs[jobId]?.state != "failed") anyActive = true
                    }
                }
                if (!anyActive) break
                delay(5000)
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
                            "shaders" -> listOf("zip", "sshader")
                            else -> listOf(if (isHorizon) "hmod" else "smod", "hmod", "jar")
                        }
                        val taskBuilder = rememberMultipleUriImportTaskBuilder(
                            id = "RustMods.Import.$kindFilter",
                            targetDir = importDir,
                            checkExtension = importExtensions,
                            submitError = submitError,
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
                        if (isHorizon) {
                            item(key = "horizon_mods_note") {
                                Text(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    text = stringResource(R.string.rust_store_horizon_mods_note),
                                    style = MaterialTheme.typography.labelMedium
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
                                                        onClick = { requestLabBuild(project.latest) },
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
                                                onClick = { requestLabBuild(file) }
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

        val pendingTrust = trustAction
        if (pendingTrust != null) {
            AlertDialog(
                onDismissRequest = { trustAction = null },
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
                        action?.invoke()
                    }) {
                        Text(text = stringResource(R.string.rust_mod_lab_horizon_trust_accept))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { trustAction = null }) {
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

/** Cached registry image bytes (`mod-browser/icons/`), best-effort. */
@Composable
private fun rememberRegistryBytes(url: String): ByteArray? {
    val context = LocalContext.current
    var bytes by remember(url) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(url) {
        bytes = withContext(Dispatchers.IO) {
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
                cached
            } else {
                if (cached != null) cache.delete()
                val fetched = runCatching {
                    RustContentStore.fetchBytes(url, 4L * 1024 * 1024)
                }.onFailure {
                    android.util.Log.w("SunriseModsManager", "registry icon fetch failed: $url", it)
                }.getOrNull()
                if (fetched != null && decodes(fetched)) {
                    // Atomic-ish replace: never leave a half-written cache.
                    val part = File(dir, "$key.tmp")
                    part.writeBytes(fetched)
                    if (!part.renameTo(cache)) {
                        part.copyTo(cache, overwrite = true)
                        part.delete()
                    }
                    fetched
                } else {
                    if (fetched != null) {
                        android.util.Log.w("SunriseModsManager", "registry icon is not an image: $url")
                    }
                    null
                }
            }
        }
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
