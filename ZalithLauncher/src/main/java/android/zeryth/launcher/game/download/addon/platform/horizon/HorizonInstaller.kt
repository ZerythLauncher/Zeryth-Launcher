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

package android.zeryth.launcher.game.download.addon.platform.horizon

import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.game.rustengine.RustContentStore
import io.ktor.server.plugins.NotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** Build state forwarded from the Mod Lab poll to the task menu's ticking progress line. */
data class HorizonBuildProgress(
    val name: String,
    val state: String,
    val ahead: Int? = null,
    val seconds: Long? = null,
    val projectId: String? = null
)

private fun HorizonVersion.toRegistryFile(): RustContentStore.RegistryFile =
    RustContentStore.RegistryFile(
        version = version,
        url = file.url,
        size = file.size,
        sha256 = file.sha256.lowercase()
    )

private fun HorizonProject.toRegistryProject(
    supportedVersions: List<HorizonVersion>
): RustContentStore.RegistryProject {
    val files = supportedVersions.map { it.toRegistryFile() }
    return RustContentStore.RegistryProject(
        id = id,
        kind = kind,
        name = name,
        summary = summary,
        icon = icon,
        latest = files.firstOrNull(),
        versions = files,
        description = description,
        authors = authors,
        license = license,
        source = source,
        screenshots = screenshots
    )
}

private suspend fun fetchHorizonLabIndex(
    context: Context,
    backend: RustContentStore.ModLabBackend,
    build: String,
    abi: String
): RustContentStore.ModLabIndex? = withContext(Dispatchers.IO) {
    try {
        RustContentStore.fetchModLabIndex(
            context.filesDir,
            backend,
            build,
            abi,
            indexUrl = RustContentStore.horizonModLabIndexUrl(build)
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        RustContentStore.readCachedModLabIndex(context.filesDir, backend, build, abi)
    }
}

private suspend fun buildHorizonNativeLibrary(
    context: Context,
    project: HorizonProject,
    version: HorizonVersion,
    registry: RustContentStore.RegistryIndex,
    gameHome: File?,
    onMessage: suspend (String) -> Unit,
    onBuildProgress: suspend (HorizonBuildProgress?) -> Unit = {}
): Pair<RustContentStore.ModLabLibrary, RustContentStore.ModLabIndex?> {
    val build = RustContentStore.HORIZON_ENGINE_BUILD_ID
    val abi = RustContentStore.horizonModLabAbi()
    val backend = RustContentStore.horizonModLabBackend()
    val registryFile = version.toRegistryFile()
    val source = registryFile.sha256.lowercase()

    var index = fetchHorizonLabIndex(context, backend, build, abi)
    val savedJob = RustContentStore.modLabJobs(context, backend.id, build, abi)[source]
    var jobId = savedJob

    fun statusFor(
        currentIndex: RustContentStore.ModLabIndex?,
        id: String?,
        state: RustContentStore.ModLabJobState?
    ): RustContentStore.ModLabStatus = RustContentStore.resolveModLabStatus(
        index = currentIndex,
        projectId = project.id,
        file = registryFile,
        abi = abi,
        jobId = id,
        jobState = state
    )

    if (jobId != null) {
        val state = withContext(Dispatchers.IO) {
            runCatching {
                RustContentStore.pollModLabJob(backend, build, jobId, route = "h2")
            }.getOrNull()
        }
        when (val status = statusFor(index, jobId, state)) {
            is RustContentStore.ModLabStatus.Ready -> return status.library to index
            is RustContentStore.ModLabStatus.Broken -> if (status.settled) {
                error(status.error?.takeIf { it.isNotBlank() } ?: "Horizon mod build failed")
            } else {
                // Retry transient/lost jobs with a fresh build request below.
                jobId = null
            }
            else -> Unit
        }
    }

    if (jobId == null) {
        index?.readyFor(source, abi)?.let { return it to index }
        when (val status = statusFor(index, null, null)) {
            is RustContentStore.ModLabStatus.Ready -> return status.library to index
            is RustContentStore.ModLabStatus.Broken -> if (status.settled) {
                error(status.error?.takeIf { it.isNotBlank() } ?: "Horizon mod build failed")
            }
            else -> Unit
        }
        onMessage(context.getString(R.string.download_addon_horizon_building, project.name))
        onBuildProgress(
            HorizonBuildProgress(
                name = project.name,
                state = "queued",
                projectId = project.id
            )
        )
        jobId = try {
            withContext(Dispatchers.IO) {
                RustContentStore.requestHorizonModLabBuild(
                    context = context,
                    build = build,
                    abi = abi,
                    file = registryFile,
                    projectId = project.id,
                    registry = registry,
                    gameHome = gameHome
                )
            }
        } catch (t: Throwable) {
            onBuildProgress(null)
            throw t
        }
    } else {
        onBuildProgress(
            HorizonBuildProgress(
                name = project.name,
                state = "queued",
                projectId = project.id
            )
        )
    }

    val activeJob = jobId ?: run {
        onBuildProgress(null)
        error("Horizon build server returned no job id")
    }
    try {
        var attempts = 0
        while (true) {
            coroutineContext.ensureActive()
            if (attempts++ > 720) {
                error("Timed out waiting for the Horizon mod build")
            }
            val state = withContext(Dispatchers.IO) {
                runCatching {
                    RustContentStore.pollModLabJob(backend, build, activeJob, route = "h2")
                }.getOrNull()
            }
            if (state != null) {
                val progressState = if (
                    state.state == "failed" && !state.settled && state.at == null
                ) {
                    "queued"
                } else {
                    state.state
                }
                onBuildProgress(
                    HorizonBuildProgress(
                        name = project.name,
                        state = progressState,
                        ahead = state.ahead,
                        seconds = state.seconds,
                        projectId = project.id
                    )
                )
            }
            if (state?.state == "done" || attempts % 6 == 1 || index == null) {
                val refreshed = fetchHorizonLabIndex(context, backend, build, abi)
                if (refreshed != null) index = refreshed
            }
            index?.readyForJob(activeJob, abi)?.let { return it to index }
            index?.readyFor(source, abi)?.let { return it to index }

            val status = statusFor(index, activeJob, state)
            if (status is RustContentStore.ModLabStatus.Ready) {
                return status.library to index
            }
            if (status is RustContentStore.ModLabStatus.Broken && status.settled) {
                error(status.error?.takeIf { it.isNotBlank() } ?: "Horizon mod build failed")
            }
            if (state?.state == "failed" && (state.settled || state.at != null)) {
                error(state.error?.takeIf { it.isNotBlank() } ?: "Horizon mod build failed")
            }
            val buildingState = (status as? RustContentStore.ModLabStatus.Building)?.state
            val message = context.getString(
                when {
                    state?.state == "queued" || buildingState == "queued" ->
                        R.string.rust_mod_lab_queued
                    state?.state == "done" -> R.string.rust_mod_lab_finishing
                    else -> R.string.rust_mod_lab_building
                }
            )
            onMessage("${project.name}: $message")
            delay(5_000)
        }
    } finally {
        onBuildProgress(null)
    }
}

/**
 * Installs a Horizon catalog mod/version into every given Horizon engine home.
 * Content/wasm mods are downloaded and enabled directly; native mods are built
 * for the pinned engine through the Zeryth Mod Lab service and then installed
 * with their unpacked source packages.
 */
suspend fun installHorizonCatalogVersion(
    context: Context,
    projectId: String,
    versionValue: String,
    engineHomes: List<File>,
    expectedSha256: String? = null,
    onMessage: suspend (String) -> Unit = {},
    onBuildProgress: suspend (HorizonBuildProgress?) -> Unit = {}
) {
    val homes = engineHomes
        .map { it.canonicalFile }
        .distinctBy { it.path }
    if (homes.isEmpty()) {
        error(context.getString(R.string.download_addon_horizon_version_required))
    }
    val snapshot = HorizonCatalogRepository.snapshot()
    val catalog = snapshot.catalog
    val project = catalog.project(projectId)
        ?: throw NotFoundException("Horizon project not found: $projectId")
    val supported = catalog.supportedVersions(project)
    val version = supported.firstOrNull { candidate ->
        candidate.version == versionValue &&
            (expectedSha256.isNullOrBlank() ||
                candidate.file.sha256.equals(expectedSha256, ignoreCase = true))
    } ?: throw NotFoundException("Horizon version not found: $projectId@$versionValue")
    val registryProject = project.toRegistryProject(supported)

    when (project.kind) {
        "mod" -> {
            onMessage(context.getString(R.string.download_addon_horizon_downloading, version.file.name))
            for (home in homes) {
                val destDir = File(home, RustContentStore.HORIZON_MODS_DIR).apply { mkdirs() }
                val dest = File(destDir, version.file.name)
                withContext(Dispatchers.IO) {
                    RustContentStore.downloadVerified(
                        version.file.url,
                        version.file.size,
                        version.file.sha256,
                        dest
                    )
                    RustContentStore.enableModFile(home, dest, horizon = true)
                    RustContentStore.cacheInstalledModMetadata(
                        context,
                        home,
                        registryProject,
                        version.version
                    )
                }
            }
        }
        "native-mod" -> {
            if (!RustContentStore.horizonNativeTrusted(context)) {
                error(context.getString(R.string.download_addon_horizon_trust_required))
            }
            val (library, index) = buildHorizonNativeLibrary(
                context = context,
                project = project,
                version = version,
                registry = snapshot.registry,
                gameHome = homes.firstOrNull(),
                onMessage = onMessage,
                onBuildProgress = onBuildProgress
            )
            val registryFile = version.toRegistryFile()
            val packages = withContext(Dispatchers.IO) {
                RustContentStore.horizonNativeInstallPackages(
                    context = context,
                    build = RustContentStore.HORIZON_ENGINE_BUILD_ID,
                    abi = RustContentStore.horizonModLabAbi(),
                    library = library,
                    registry = snapshot.registry,
                    projectId = project.id,
                    file = registryFile,
                    index = index
                )
            }
            onMessage(context.getString(R.string.download_addon_horizon_downloading, version.file.name))
            for (home in homes) {
                withContext(Dispatchers.IO) {
                    RustContentStore.installHorizonNativeModBundle(
                        context = context,
                        gameHome = home,
                        build = RustContentStore.HORIZON_ENGINE_BUILD_ID,
                        library = library,
                        packages = packages
                    )
                    RustContentStore.cacheInstalledModMetadata(
                        context,
                        home,
                        registryProject,
                        version.version
                    )
                }
            }
        }
        "resourcepack" -> {
            onMessage(context.getString(R.string.download_addon_horizon_downloading, version.file.name))
            for (home in homes) {
                val dest = File(File(home, "resourcepacks").apply { mkdirs() }, version.file.name)
                withContext(Dispatchers.IO) {
                    RustContentStore.downloadVerified(
                        version.file.url,
                        version.file.size,
                        version.file.sha256,
                        dest
                    )
                    RustContentStore.cacheInstalledModMetadata(
                        context,
                        home,
                        registryProject,
                        version.version
                    )
                }
            }
        }
        "shader", "shaderpack" -> {
            onMessage(context.getString(R.string.download_addon_horizon_downloading, version.file.name))
            for (home in homes) {
                val dest = File(File(home, "shaderpacks").apply { mkdirs() }, version.file.name)
                withContext(Dispatchers.IO) {
                    RustContentStore.downloadVerified(
                        version.file.url,
                        version.file.size,
                        version.file.sha256,
                        dest
                    )
                    RustContentStore.cacheInstalledModMetadata(
                        context,
                        home,
                        registryProject,
                        version.version
                    )
                }
            }
        }
        else -> error("Unsupported Horizon addon kind: ${project.kind}")
    }
}
