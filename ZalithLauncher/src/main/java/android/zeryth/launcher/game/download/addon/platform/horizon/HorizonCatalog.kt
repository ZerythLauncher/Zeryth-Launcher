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

import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.path.PathManager
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader

data class HorizonCatalog(
    val projects: List<HorizonProject>,
    val revokedShas: Set<String>,
    val revokedIds: Set<String>
) {
    private val projectsById: Map<String, HorizonProject> = projects.associateBy { it.id }

    private val projectsByKind: Map<String, List<HorizonProject>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        projects.groupBy { project -> project.kind }
    }

    private val projectsByClasses: Map<PlatformClasses, List<HorizonProject>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        mapOf(
            PlatformClasses.MOD to
                (projectsByKind["mod"].orEmpty() + projectsByKind["native-mod"].orEmpty()),
            PlatformClasses.MOD_PACK to projectsByKind["modpack"].orEmpty(),
            PlatformClasses.RESOURCE_PACK to projectsByKind["resourcepack"].orEmpty(),
            PlatformClasses.SHADERS to projectsByKind["shader"].orEmpty(),
            PlatformClasses.SAVES to emptyList<HorizonProject>()
        )
    }

    private val usableVersionsById: Map<String, List<HorizonVersion>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        projects.associate { project ->
            project.id to if (isRevoked(project)) {
                emptyList()
            } else {
                project.versions.filter { version -> !isRevoked(version) }
            }
        }
    }

    /** Distinct game versions present in the catalog, newest first. */
    val gameVersions: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        projects.asSequence()
            .flatMap { project -> project.versions.asSequence() }
            .map { version -> version.game }
            .filter { it.isNotBlank() }
            .distinct()
            .sortedDescending()
            .toList()
    }

    fun project(id: String): HorizonProject? = projectsById[id]

    /** Projects shown for a Download screen category (pre-indexed by kind). */
    fun projectsFor(classes: PlatformClasses): List<HorizonProject> =
        projectsByClasses[classes].orEmpty()

    fun isRevoked(project: HorizonProject): Boolean = project.id in revokedIds

    fun isRevoked(version: HorizonVersion): Boolean =
        version.file.sha256 in revokedShas

    /**
     * Usable catalog versions (the registry index lists all reviews for Horizon;
     * the chosen engine build resolves them at install time). Revoked entries are
     * excluded so they cannot be searched, opened, or installed.
     */
    fun supportedVersions(project: HorizonProject): List<HorizonVersion> =
        usableVersionsById[project.id].orEmpty()
}

data class HorizonProject(
    val id: String,
    val kind: String,
    val name: String,
    val summary: String,
    val description: String,
    val authors: List<String>,
    val owners: List<String>,
    val license: String,
    val source: String,
    val icon: String?,
    val categories: List<String>,
    val tags: List<String>,
    val downloads: Long,
    val stars: Long?,
    val screenshots: List<String>,
    val versions: List<HorizonVersion>
)

data class HorizonVersion(
    val version: String,
    val published: String,
    val changelog: String,
    val api: String,
    val game: String,
    val side: String?,
    val hasWasm: Boolean,
    val wasmSdk: String?,
    val file: HorizonFile,
    val dependencies: List<HorizonDependency>,
    val requires: List<HorizonDependency>
) {
    fun loader(kind: String): android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModLoader =
        android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModLoader.forVersion(kind, hasWasm)
}

data class HorizonFile(
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String
)

data class HorizonDependency(
    val id: String,
    val version: String,
    val sha256: String
)

class HorizonSnapshot(
    val catalog: HorizonCatalog,
    val rawBytes: ByteArray
) {
    /** Parsed only when a native install or modpack needs the legacy registry shape. */
    val registry: RustContentStore.RegistryIndex by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        RustContentStore.parseHorizonCatalog(rawBytes)
    }
}

private const val HORIZON_CATALOG_BASE = "https://horizon-rust.github.io/horizon-mods/"
private const val HORIZON_CATALOG_CACHE_TTL_MS = 60_000L
private const val HORIZON_CATALOG_RETRY_MS = 15_000L

private fun horizonAbsolutize(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://") ||
        trimmed.startsWith("https://") ||
        trimmed.startsWith("data:")
    ) {
        return trimmed
    }
    return "$HORIZON_CATALOG_BASE${trimmed.removePrefix("/")}"
}

private fun isLowerHex(text: String, length: Int): Boolean =
    text.length == length && text.all { it in '0'..'9' || it in 'a'..'f' }

private fun JsonReader.skipNullable() {
    if (peek() == JsonToken.NULL) nextNull() else skipValue()
}

private fun JsonReader.nextStringOrNull(): String? =
    if (peek() == JsonToken.NULL) {
        nextNull()
        null
    } else {
        nextString()
    }

private fun JsonReader.nextLongOrNull(): Long? = when (peek()) {
    JsonToken.NULL -> {
        nextNull()
        null
    }
    JsonToken.NUMBER -> nextLong()
    JsonToken.STRING -> nextString().toLongOrNull()
    else -> {
        skipValue()
        null
    }
}

private fun JsonReader.nextBooleanOrNull(): Boolean? = when (peek()) {
    JsonToken.NULL -> {
        nextNull()
        null
    }
    JsonToken.BOOLEAN -> nextBoolean()
    JsonToken.STRING -> nextString().toBooleanStrictOrNull()
    else -> {
        skipValue()
        null
    }
}

private fun JsonReader.parseStringArray(): List<String> {
    if (peek() == JsonToken.NULL) {
        nextNull()
        return emptyList()
    }
    val out = mutableListOf<String>()
    beginArray()
    while (hasNext()) {
        if (peek() == JsonToken.NULL) {
            nextNull()
        } else {
            val value = nextString()
            if (value.isNotBlank()) out += value
        }
    }
    endArray()
    return out
}

private fun JsonReader.parseDependencies(): List<HorizonDependency> {
    if (peek() == JsonToken.NULL) {
        nextNull()
        return emptyList()
    }
    val out = mutableListOf<HorizonDependency>()
    beginArray()
    while (hasNext()) {
        if (peek() == JsonToken.NULL) {
            nextNull()
            continue
        }
        beginObject()
        var id = ""
        var version = ""
        var sha256 = ""
        while (hasNext()) {
            when (nextName()) {
                "id" -> id = nextStringOrNull().orEmpty()
                "version" -> version = nextStringOrNull().orEmpty()
                "sha256" -> sha256 = nextStringOrNull().orEmpty().lowercase()
                else -> skipValue()
            }
        }
        endObject()
        if (id.isNotBlank()) {
            out += HorizonDependency(id, version, sha256)
        }
    }
    endArray()
    return out
}

private fun JsonReader.parseFile(): HorizonFile {
    beginObject()
    var name = ""
    var url = ""
    var size = 0L
    var sha256 = ""
    while (hasNext()) {
        when (nextName()) {
            "name" -> name = nextStringOrNull().orEmpty()
            "url" -> url = nextStringOrNull().orEmpty()
            "size" -> size = nextLongOrNull() ?: 0L
            "sha256" -> sha256 = nextStringOrNull().orEmpty().lowercase()
            else -> skipValue()
        }
    }
    endObject()
    if (name.isBlank()) name = url.substringAfterLast('/')
    return HorizonFile(name, url, size, sha256)
}

private fun JsonReader.parseVersion(): HorizonVersion? {
    beginObject()
    var versionValue = ""
    var published = ""
    var api = ""
    var game = ""
    var side: String? = null
    var hasWasm = false
    var wasmSdk: String? = null
    var fileAsset: HorizonFile? = null
    var dependencyList = emptyList<HorizonDependency>()
    var requireList = emptyList<HorizonDependency>()
    while (hasNext()) {
        when (nextName()) {
            "version" -> versionValue = nextStringOrNull().orEmpty()
            "published" -> published = nextStringOrNull().orEmpty()
            "changelog" -> skipNullable()
            "api" -> api = nextStringOrNull().orEmpty()
            "game" -> game = nextStringOrNull().orEmpty()
            "side" -> side = nextStringOrNull()?.takeIf { it.isNotBlank() }
            "wasm" -> {
                if (peek() == JsonToken.NULL) {
                    nextNull()
                } else {
                    hasWasm = true
                    if (peek() == JsonToken.BEGIN_OBJECT) {
                        beginObject()
                        while (hasNext()) {
                            when (nextName()) {
                                "sdk" -> wasmSdk = nextStringOrNull()?.takeIf { it.isNotBlank() }
                                else -> skipValue()
                            }
                        }
                        endObject()
                    } else {
                        skipValue()
                    }
                }
            }
            "file" -> {
                if (peek() == JsonToken.NULL) nextNull() else fileAsset = parseFile()
            }
            "dependencies" -> dependencyList = parseDependencies()
            "requires" -> requireList = parseDependencies()
            else -> skipValue()
        }
    }
    endObject()
    if (versionValue.isBlank()) return null
    val f = fileAsset ?: return null
    if (!f.url.startsWith("https://") || !isLowerHex(f.sha256, 64) || f.size <= 0L || f.name.isBlank()) {
        return null
    }
    return HorizonVersion(
        version = versionValue,
        published = published,
        changelog = "",
        api = api,
        game = game,
        side = side,
        hasWasm = hasWasm,
        wasmSdk = wasmSdk,
        file = f,
        dependencies = dependencyList,
        requires = requireList
    )
}

private fun JsonReader.parseScreenshots(): List<String> {
    if (peek() == JsonToken.NULL) {
        nextNull()
        return emptyList()
    }
    val out = mutableListOf<String>()
    beginArray()
    while (hasNext()) {
        val path = when (peek()) {
            JsonToken.NULL -> {
                nextNull()
                ""
            }
            JsonToken.BEGIN_OBJECT -> {
                beginObject()
                var pathValue = ""
                var urlValue = ""
                while (hasNext()) {
                    when (nextName()) {
                        "path" -> pathValue = nextStringOrNull().orEmpty()
                        "url" -> urlValue = nextStringOrNull().orEmpty()
                        else -> skipValue()
                    }
                }
                endObject()
                pathValue.ifBlank { urlValue }
            }
            else -> nextString()
        }
        if (path.isBlank()) continue
        val resolved = horizonAbsolutize(path)
        if (resolved.isNotBlank()) out += resolved
    }
    endArray()
    return out
}

private fun JsonReader.parseProject(seenIds: MutableSet<String>): HorizonProject? {
    beginObject()
    var id = ""
    var kind = ""
    var name = ""
    var summary = ""
    var description = ""
    var authors = emptyList<String>()
    var owners = emptyList<String>()
    var license = ""
    var source = ""
    var icon: String? = null
    var categories = emptyList<String>()
    var tags = emptyList<String>()
    var downloads = 0L
    var stars: Long? = null
    var screenshotList = emptyList<String>()
    var versions = emptyList<HorizonVersion>()
    while (hasNext()) {
        when (nextName()) {
            "id" -> id = nextStringOrNull().orEmpty()
            "kind" -> kind = nextStringOrNull().orEmpty()
            "name" -> name = nextStringOrNull().orEmpty()
            "summary" -> summary = nextStringOrNull().orEmpty()
            "description" -> skipNullable()
            "authors" -> authors = parseStringArray()
            "owners" -> owners = parseStringArray()
            "license" -> license = nextStringOrNull().orEmpty()
            "source" -> source = nextStringOrNull().orEmpty()
            "icon" -> icon = nextStringOrNull()?.takeIf { it.isNotBlank() }
            "categories" -> categories = parseStringArray()
            "tags" -> tags = parseStringArray()
            "downloads" -> downloads = nextLongOrNull() ?: 0L
            "stars" -> stars = nextLongOrNull()
            "screenshots" -> screenshotList = parseScreenshots()
            "versions" -> {
                if (peek() == JsonToken.NULL) {
                    nextNull()
                } else {
                    val list = mutableListOf<HorizonVersion>()
                    beginArray()
                    while (hasNext()) {
                        if (peek() == JsonToken.NULL) nextNull() else parseVersion()?.let(list::add)
                    }
                    endArray()
                    versions = list
                }
            }
            else -> skipValue()
        }
    }
    endObject()
    if (id.isBlank() || !seenIds.add(id)) return null
    val resolvedSource = source.takeIf { it.startsWith("https://") } ?: ""
    val resolvedIcon = icon?.let(::horizonAbsolutize)?.takeIf { it.isNotBlank() }
    return HorizonProject(
        id = id,
        kind = kind,
        name = name.ifBlank { id },
        summary = summary,
        description = description,
        authors = authors,
        owners = owners,
        license = license,
        source = resolvedSource,
        icon = resolvedIcon,
        categories = categories,
        tags = tags,
        downloads = downloads,
        stars = stars,
        screenshots = screenshotList,
        versions = versions
    )
}

private fun JsonReader.parseRevoked(outShas: MutableSet<String>, outIds: MutableSet<String>) {
    if (peek() == JsonToken.NULL) {
        nextNull()
        return
    }
    beginArray()
    while (hasNext()) {
        if (peek() == JsonToken.NULL) {
            nextNull()
            continue
        }
        beginObject()
        var sha256 = ""
        var id = ""
        while (hasNext()) {
            when (nextName()) {
                "sha256" -> sha256 = nextStringOrNull().orEmpty()
                "id" -> id = nextStringOrNull().orEmpty()
                else -> skipValue()
            }
        }
        endObject()
        if (sha256.isNotBlank()) {
            outShas += sha256.lowercase()
        } else if (id.isNotBlank()) {
            outIds += id
        }
    }
    endArray()
}

object HorizonCatalogParser {
    fun parse(bytes: ByteArray): HorizonCatalog {
        val reader = JsonReader(InputStreamReader(ByteArrayInputStream(bytes), Charsets.UTF_8))
        reader.isLenient = true
        val projects = mutableListOf<HorizonProject>()
        val seenIds = mutableSetOf<String>()
        val revokedShas = mutableSetOf<String>()
        val revokedIds = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "projects" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.NULL) {
                                reader.nextNull()
                            } else {
                                reader.parseProject(seenIds)?.let(projects::add)
                            }
                        }
                        reader.endArray()
                    }
                }
                "revoked" -> reader.parseRevoked(revokedShas, revokedIds)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return HorizonCatalog(projects, revokedShas, revokedIds)
    }
}

object HorizonCatalogRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var snapshot: HorizonSnapshot? = null

    @Volatile
    private var fetchedAt: Long = 0L

    @Volatile
    private var diskChecked: Boolean = false

    @Volatile
    private var refreshJob: Job? = null

    private val mutex = Mutex()

    private fun cacheFile(): File? = runCatching {
        RustContentStore.horizonCatalogCacheFile(PathManager.DIR_FILES_PRIVATE)
    }.getOrNull()

    private fun parseSnapshot(bytes: ByteArray): HorizonSnapshot =
        HorizonSnapshot(HorizonCatalogParser.parse(bytes), bytes)

    private fun writeCache(bytes: ByteArray) {
        val cache = cacheFile() ?: return
        runCatching {
            cache.parentFile?.mkdirs()
            val part = File(cache.parentFile, cache.name + ".part")
            part.writeBytes(bytes)
            if (!part.renameTo(cache)) {
                part.copyTo(cache, overwrite = true)
                part.delete()
            }
        }
    }

    private fun readDiskCache(): ByteArray? {
        val cache = cacheFile()?.takeIf { it.isFile } ?: return null
        return runCatching { cache.readBytes() }.getOrNull()
    }

    @Synchronized
    private fun loadDiskSnapshotIfNeeded(): HorizonSnapshot? {
        snapshot?.let { return it }
        if (diskChecked) return null
        diskChecked = true
        val bytes = readDiskCache() ?: return null
        val parsed = runCatching { parseSnapshot(bytes) }.getOrNull() ?: return null
        snapshot = parsed
        fetchedAt = 0L
        return parsed
    }

    private fun isStale(): Boolean =
        System.currentTimeMillis() - fetchedAt >= HORIZON_CATALOG_CACHE_TTL_MS

    /**
     * Stale-while-revalidate: disk/memory data is returned immediately and a
     * single background refresh updates it for the next screen/search.
     */
    @Synchronized
    private fun triggerBackgroundRefresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            try {
                mutex.withLock {
                    if (!isStale()) return@withLock
                    try {
                        val bytes = RustContentStore.fetchBytes(
                            RustContentStore.HORIZON_CATALOG_URL,
                            32L * 1024 * 1024
                        )
                        val current = snapshot
                        if (current != null && bytes.contentEquals(current.rawBytes)) {
                            fetchedAt = System.currentTimeMillis()
                        } else {
                            val parsed = parseSnapshot(bytes)
                            writeCache(bytes)
                            snapshot = parsed
                            fetchedAt = System.currentTimeMillis()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Don't hammer the network for every search while offline.
                        fetchedAt = System.currentTimeMillis() -
                            HORIZON_CATALOG_CACHE_TTL_MS + HORIZON_CATALOG_RETRY_MS
                    }
                }
            } finally {
                refreshJob = null
            }
        }
    }

    /** Warm the cached catalog in the background before Horizon is selected. */
    fun preload() {
        if (snapshot == null) {
            scope.launch { loadDiskSnapshotIfNeeded() }
        } else if (isStale()) {
            triggerBackgroundRefresh()
        }
    }

    suspend fun snapshot(force: Boolean = false): HorizonSnapshot = withContext(Dispatchers.IO) {
        val current = loadDiskSnapshotIfNeeded()
        if (current != null) {
            if (force) {
                return@withContext mutex.withLock {
                    val existing = snapshot ?: current
                    try {
                        val bytes = RustContentStore.fetchBytes(
                            RustContentStore.HORIZON_CATALOG_URL,
                            32L * 1024 * 1024
                        )
                        if (bytes.contentEquals(existing.rawBytes)) {
                            fetchedAt = System.currentTimeMillis()
                            existing
                        } else {
                            val parsed = parseSnapshot(bytes)
                            writeCache(bytes)
                            snapshot = parsed
                            fetchedAt = System.currentTimeMillis()
                            parsed
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        existing
                    }
                }
            }
            if (isStale()) triggerBackgroundRefresh()
            return@withContext current
        }
        mutex.withLock {
            snapshot?.let { return@withLock it }
            val bytes = RustContentStore.fetchBytes(
                RustContentStore.HORIZON_CATALOG_URL,
                32L * 1024 * 1024
            )
            val parsed = parseSnapshot(bytes)
            writeCache(bytes)
            snapshot = parsed
            fetchedAt = System.currentTimeMillis()
            parsed
        }
    }

    suspend fun catalog(force: Boolean = false): HorizonCatalog = snapshot(force).catalog
}
