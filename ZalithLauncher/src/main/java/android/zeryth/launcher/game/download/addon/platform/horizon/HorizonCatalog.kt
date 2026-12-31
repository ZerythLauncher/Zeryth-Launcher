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

import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineSupport
import android.zeryth.launcher.path.PathManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HorizonCatalog(
    val projects: List<HorizonProject>,
    val revokedShas: Set<String>,
    val revokedIds: Set<String>
) {
    fun project(id: String): HorizonProject? = projects.firstOrNull { it.id == id }

    fun isRevoked(project: HorizonProject): Boolean = project.id in revokedIds

    fun isRevoked(version: HorizonVersion): Boolean =
        version.file.sha256.lowercase() in revokedShas

    /**
     * Versions that can actually be used by the Horizon engine bundled in this
     * launcher. The engine is pinned to a single game build (26.4.1 today), so
     * versions targeting other builds are kept out of the download screen.
     */
    fun supportedVersions(project: HorizonProject): List<HorizonVersion> {
        if (isRevoked(project)) return emptyList()
        val supportedGames = RustEngineSupport.versionsFor(RustEngineKind.HORIZON)
        return project.versions.filter { version ->
            version.game in supportedGames && !isRevoked(version)
        }
    }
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

data class HorizonSnapshot(
    val catalog: HorizonCatalog,
    val registry: RustContentStore.RegistryIndex
)

private const val HORIZON_CATALOG_BASE = "https://horizon-rust.github.io/horizon-mods/"
private const val HORIZON_CATALOG_CACHE_TTL_MS = 60_000L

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

private fun JSONObject.stringArray(key: String): List<String> {
    val arr = optJSONArray(key) ?: return emptyList()
    return (0 until arr.length()).mapNotNull { index ->
        arr.optString(index).takeIf { it.isNotBlank() }
    }
}

private fun parseHorizonDependencies(array: JSONArray?): List<HorizonDependency> {
    if (array == null) return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val obj = array.optJSONObject(index) ?: return@mapNotNull null
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        HorizonDependency(
            id = id,
            version = obj.optString("version"),
            sha256 = obj.optString("sha256").lowercase()
        )
    }
}

object HorizonCatalogParser {
    fun parse(bytes: ByteArray): HorizonCatalog {
        val json = JSONObject(bytes.decodeToString())
        val projects = mutableListOf<HorizonProject>()
        val seenIds = mutableSetOf<String>()
        val projectArray = json.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until projectArray.length()) {
            val p = projectArray.optJSONObject(i) ?: continue
            val id = p.optString("id").takeIf { it.isNotBlank() } ?: continue
            if (!seenIds.add(id)) continue
            val versions = mutableListOf<HorizonVersion>()
            val versionArray = p.optJSONArray("versions") ?: JSONArray()
            for (j in 0 until versionArray.length()) {
                val v = versionArray.optJSONObject(j) ?: continue
                val f = v.optJSONObject("file") ?: continue
                val url = f.optString("url")
                val sha = f.optString("sha256").lowercase()
                val size = f.optLong("size", 0L)
                if (!url.startsWith("https://") || !isLowerHex(sha, 64) || size <= 0L) continue
                val fileName = f.optString("name").takeIf { it.isNotBlank() }
                    ?: url.substringAfterLast('/').takeIf { it.isNotBlank() }
                    ?: continue
                val versionValue = v.optString("version").takeIf { it.isNotBlank() } ?: continue
                val wasm = v.optJSONObject("wasm")
                versions += HorizonVersion(
                    version = versionValue,
                    published = v.optString("published"),
                    changelog = v.optString("changelog"),
                    api = v.optString("api"),
                    game = v.optString("game"),
                    side = v.optString("side").takeIf { it.isNotBlank() },
                    hasWasm = v.has("wasm") && !v.isNull("wasm"),
                    wasmSdk = wasm?.optString("sdk")?.takeIf { it.isNotBlank() },
                    file = HorizonFile(fileName, url, size, sha),
                    dependencies = parseHorizonDependencies(v.optJSONArray("dependencies")),
                    requires = parseHorizonDependencies(v.optJSONArray("requires"))
                )
            }
            val screenshots = mutableListOf<String>()
            p.optJSONArray("screenshots")?.let { shots ->
                for (k in 0 until shots.length()) {
                    val obj = shots.optJSONObject(k)
                    val path = if (obj != null) {
                        obj.optString("path").ifBlank { obj.optString("url") }
                    } else {
                        shots.optString(k)
                    }
                    if (path.isBlank()) continue
                    val resolved = horizonAbsolutize(path)
                    if (resolved.isNotBlank()) screenshots += resolved
                }
            }
            val icon = p.optString("icon")
                .takeIf { it.isNotBlank() }
                ?.let(::horizonAbsolutize)
                ?.takeIf { it.isNotBlank() }
            val source = p.optString("source").takeIf { it.startsWith("https://") } ?: ""
            val stars = if (p.has("stars") && !p.isNull("stars")) p.optLong("stars") else null
            projects += HorizonProject(
                id = id,
                kind = p.optString("kind"),
                name = p.optString("name").ifBlank { id },
                summary = p.optString("summary"),
                description = p.optString("description"),
                authors = p.stringArray("authors"),
                owners = p.stringArray("owners"),
                license = p.optString("license"),
                source = source,
                icon = icon,
                categories = p.stringArray("categories"),
                tags = p.stringArray("tags"),
                downloads = p.optLong("downloads", 0L),
                stars = stars,
                screenshots = screenshots,
                versions = versions
            )
        }
        val revokedShas = mutableSetOf<String>()
        val revokedIds = mutableSetOf<String>()
        val revoked = json.optJSONArray("revoked") ?: JSONArray()
        for (i in 0 until revoked.length()) {
            val r = revoked.optJSONObject(i) ?: continue
            val sha = r.optString("sha256").takeIf { it.isNotBlank() }
            if (sha != null) {
                revokedShas += sha.lowercase()
            } else {
                r.optString("id").takeIf { it.isNotBlank() }?.let { revokedIds += it }
            }
        }
        return HorizonCatalog(projects, revokedShas, revokedIds)
    }
}

object HorizonCatalogRepository {
    @Volatile
    private var snapshot: HorizonSnapshot? = null

    @Volatile
    private var fetchedAt: Long = 0L

    private val mutex = Mutex()

    private fun cacheFile(): File? = runCatching {
        RustContentStore.horizonCatalogCacheFile(PathManager.DIR_FILES_PRIVATE)
    }.getOrNull()

    private fun parseSnapshot(bytes: ByteArray): HorizonSnapshot {
        val catalog = HorizonCatalogParser.parse(bytes)
        val registry = RustContentStore.parseHorizonCatalog(bytes)
        return HorizonSnapshot(catalog, registry)
    }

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

    private fun readCache(): HorizonSnapshot? {
        val cache = cacheFile()?.takeIf { it.isFile } ?: return null
        return runCatching { parseSnapshot(cache.readBytes()) }.getOrNull()
    }

    suspend fun snapshot(force: Boolean = false): HorizonSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val current = snapshot
        if (!force && current != null && now - fetchedAt < HORIZON_CATALOG_CACHE_TTL_MS) {
            return@withContext current
        }
        mutex.withLock {
            val lockedCurrent = snapshot
            if (!force && lockedCurrent != null &&
                System.currentTimeMillis() - fetchedAt < HORIZON_CATALOG_CACHE_TTL_MS
            ) {
                return@withLock lockedCurrent
            }
            try {
                val bytes = RustContentStore.fetchBytes(
                    RustContentStore.HORIZON_CATALOG_URL,
                    32L * 1024 * 1024
                )
                val parsed = parseSnapshot(bytes)
                writeCache(bytes)
                snapshot = parsed
                fetchedAt = System.currentTimeMillis()
                parsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snapshot?.let { return@withLock it }
                val cached = readCache()
                if (cached != null) {
                    snapshot = cached
                    fetchedAt = 0L
                    cached
                } else {
                    throw e
                }
            }
        }
    }

    suspend fun catalog(force: Boolean = false): HorizonCatalog = snapshot(force).catalog
}
