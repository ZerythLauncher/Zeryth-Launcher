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
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineSupport
import com.moandjiezana.toml.Toml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

const val HORIZON_PACK_MANIFEST = "horizon-modpack.toml"
private const val HORIZON_PACK_FORMAT = 1L
private const val HORIZON_PACK_OVERRIDES = "overrides/"
private const val HORIZON_PACK_MAX_OVERRIDE = 64L * 1024 * 1024
private const val HORIZON_PACK_MAX_OVERRIDES = 256L * 1024 * 1024
private val HORIZON_PACK_SETTINGS = setOf(
    "options.txt",
    "horizon-graphics.txt",
    "horizon-extras.txt"
)

fun horizonPackGameVersion(manifest: HorizonPackManifest): String {
    if (RustEngineSupport.supports(RustEngineKind.HORIZON, manifest.game)) return manifest.game
    return RustEngineSupport.versionsFor(RustEngineKind.HORIZON).maxOrNull()
        ?: error("Horizon Engine is not available")
}

data class HorizonPackMod(
    val id: String,
    val version: String,
    val sha256: String,
    val on: Boolean = true
)

data class HorizonPackManifest(
    val format: Int,
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val authors: List<String>,
    val game: String,
    val mods: List<HorizonPackMod>
)

private fun isValidPackId(id: String): Boolean =
    id.length in 1..64 && id.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }

private fun isValidSha256(sha: String): Boolean =
    sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }

private fun validOverridePart(part: String): Boolean =
    part.isNotEmpty() && !part.startsWith('.') &&
        part.all { c ->
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "._-+ "
        }

private fun isValidOverridePath(path: String, manifest: HorizonPackManifest): Boolean {
    val parts = path.split('/')
    return when {
        parts.size == 1 -> parts[0] in HORIZON_PACK_SETTINGS
        parts.size == 2 && parts[0] == "resourcepacks" ->
            validOverridePart(parts[1]) && parts[1].endsWith(".zip")
        parts.size >= 4 && parts[0] == "horizon-mods" && parts[1] == ".horizon-mod-data" ->
            manifest.mods.any { it.id == parts[2] } && parts.drop(3).all(::validOverridePart)
        else -> false
    }
}

object HorizonPackManifestParser {
    fun parse(text: String): HorizonPackManifest {
        val toml = Toml().read(text)
        val format = toml.getLong("format")?.toInt()
            ?: error("$HORIZON_PACK_MANIFEST: format is missing")
        if (format.toLong() != HORIZON_PACK_FORMAT) {
            error("$HORIZON_PACK_MANIFEST: format $format; this Horizon reads $HORIZON_PACK_FORMAT")
        }
        val id = toml.getString("id")?.trim().orEmpty()
        if (!isValidPackId(id)) {
            error("$HORIZON_PACK_MANIFEST: id \"$id\" is not [a-z0-9_]{1,64}")
        }
        val name = toml.getString("name")?.takeIf { it.isNotBlank() } ?: id
        val version = toml.getString("version")?.trim().orEmpty()
        if (version.isBlank()) error("$HORIZON_PACK_MANIFEST: version is missing")
        val game = toml.getString("game")?.trim().orEmpty()
        if (game.isBlank()) error("$HORIZON_PACK_MANIFEST: game is missing")
        val description = toml.getString("description")?.orEmpty() ?: ""
        val authors = runCatching {
            toml.getList<Any>("authors")
                ?.mapNotNull { it?.toString() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
        }.getOrDefault(emptyList())
        val seen = mutableSetOf<String>()
        val mods = toml.getTables("mods").orEmpty().mapIndexed { index, table ->
            val modId = table.getString("id")?.trim().orEmpty()
            val modVersion = table.getString("version")?.trim().orEmpty()
            val sha = table.getString("sha256")?.trim()?.lowercase().orEmpty()
            if (!isValidPackId(modId) || modVersion.isBlank() || !isValidSha256(sha)) {
                error("$HORIZON_PACK_MANIFEST: mod #${index + 1} needs an id, a version and a lowercase hex sha256")
            }
            if (!seen.add(modId)) {
                error("$HORIZON_PACK_MANIFEST: mod $modId is listed twice")
            }
            HorizonPackMod(
                id = modId,
                version = modVersion,
                sha256 = sha,
                on = table.getBoolean("on") ?: true
            )
        }
        return HorizonPackManifest(
            format = format,
            id = id,
            name = name,
            version = version,
            description = description,
            authors = authors,
            game = game,
            mods = mods
        )
    }

    fun read(root: File): HorizonPackManifest {
        val file = File(root, HORIZON_PACK_MANIFEST)
        if (!file.isFile) error("$HORIZON_PACK_MANIFEST: missing")
        if (file.length() > 1024 * 1024) error("$HORIZON_PACK_MANIFEST is too large")
        return parse(file.readText())
    }

    fun readZip(zipFile: File): HorizonPackManifest {
        ZipFile(zipFile).use { zip ->
            val entry = zip.getEntry(HORIZON_PACK_MANIFEST)
                ?: error("$HORIZON_PACK_MANIFEST: missing")
            if (entry.size > 1024 * 1024) error("$HORIZON_PACK_MANIFEST is too large")
            val bytes = zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > 1024 * 1024) error("$HORIZON_PACK_MANIFEST is too large")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            return parse(bytes.decodeToString())
        }
    }
}

private fun safeZipTarget(root: File, name: String): File {
    if (name.isBlank() || name.startsWith("/") || name.startsWith("\\") ||
        name.contains("\\") || name.contains("..") || name.contains(":")
    ) {
        error("Unsafe path in Horizon modpack: $name")
    }
    val target = File(root, name)
    val rootPath = root.canonicalPath + File.separator
    if (!target.canonicalPath.startsWith(rootPath)) {
        error("Unsafe path in Horizon modpack: $name")
    }
    return target
}

/**
 * Unpacks a downloaded `.hpack` into [root], keeping only its manifest and
 * validated overrides. The manifest must be valid before overrides are copied.
 */
fun extractHorizonPack(archive: File, root: File) {
    val manifest = HorizonPackManifestParser.readZip(archive)
    root.deleteRecursively()
    root.mkdirs()
    val seen = mutableSetOf<String>()
    var total = 0L
    ZipFile(archive).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            val name = entry.name
            if (name == HORIZON_PACK_MANIFEST) {
                val target = safeZipTarget(root, name)
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                continue
            }
            if (!name.startsWith(HORIZON_PACK_OVERRIDES)) {
                error("$name: a Horizon modpack holds only $HORIZON_PACK_MANIFEST and overrides/")
            }
            val relative = name.removePrefix(HORIZON_PACK_OVERRIDES)
            if (!isValidOverridePath(relative, manifest)) {
                error("overrides/$relative: not an allowed Horizon modpack override")
            }
            val normalized = relative.lowercase()
            if (!seen.add(normalized)) {
                error("overrides/$relative: listed twice")
            }
            if (entry.size > HORIZON_PACK_MAX_OVERRIDE) {
                error("$name is over ${HORIZON_PACK_MAX_OVERRIDE / (1024 * 1024)} MiB")
            }
            val target = safeZipTarget(root, name)
            target.parentFile?.mkdirs()
            var written = 0L
            zip.getInputStream(entry).use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        total += read
                        if (written > HORIZON_PACK_MAX_OVERRIDE) {
                            error("$name is over ${HORIZON_PACK_MAX_OVERRIDE / (1024 * 1024)} MiB")
                        }
                        if (total > HORIZON_PACK_MAX_OVERRIDES) {
                            error("overrides are over ${HORIZON_PACK_MAX_OVERRIDES / (1024 * 1024)} MiB")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
    }
}

/**
 * Copies the pack's overrides from [root]/overrides into [home], validating
 * every path against the Horizon `.hpack` rules.
 */
fun copyHorizonPackOverrides(root: File, manifest: HorizonPackManifest, home: File) {
    val overridesDir = File(root, "overrides")
    if (!overridesDir.isDirectory) return
    val homePath = home.canonicalFile
    val homePrefix = homePath.path + File.separator
    overridesDir.walkTopDown().forEach { file ->
        if (!file.isFile) return@forEach
        val relative = file.relativeTo(overridesDir).path
            .replace(File.separatorChar, '/')
        if (!isValidOverridePath(relative, manifest)) {
            error("overrides/$relative: not an allowed Horizon modpack override")
        }
        val target = File(home, relative)
        if (!target.canonicalPath.startsWith(homePrefix)) {
            error("Unsafe override path in Horizon modpack: $relative")
        }
        target.parentFile?.mkdirs()
        file.copyTo(target, overwrite = true)
    }
}

/**
 * Installs every registry mod listed by [manifest] into [engineHome]. Each
 * package is verified against the registry entry's exact version and SHA-256;
 * native mods go through the Mod Lab build flow.
 */
suspend fun installHorizonModpackMods(
    context: Context,
    engineHome: File,
    manifest: HorizonPackManifest,
    onMessage: suspend (String) -> Unit = {},
    onBuildProgress: suspend (HorizonBuildProgress?) -> Unit = {}
) {
    val snapshot = HorizonCatalogRepository.snapshot()
    val catalog = snapshot.catalog
    val projects = mutableMapOf<String, HorizonProject>()
    for (mod in manifest.mods) {
        val project = catalog.project(mod.id)
            ?: error("${manifest.name} needs ${mod.id} ${mod.version}, which isn't in the Horizon registry.")
        if (catalog.isRevoked(project)) {
            error("${manifest.name} needs ${mod.id}, which was taken down by the registry.")
        }
        val matched = catalog.supportedVersions(project).firstOrNull { version ->
            version.version == mod.version && version.file.sha256.equals(mod.sha256, ignoreCase = true)
        } ?: error(
            "${manifest.name} needs ${mod.id} ${mod.version} (${mod.sha256.take(12)}…), " +
                "which isn't in the Horizon registry."
        )
        if (catalog.isRevoked(matched)) {
            error("${manifest.name} needs ${mod.id} ${mod.version}, which was taken down by the registry.")
        }
        projects[mod.id] = project
    }

    val hasNative = manifest.mods.any { projects[it.id]?.kind == "native-mod" }
    if (hasNative && !RustContentStore.horizonNativeTrusted(context)) {
        error(context.getString(R.string.download_addon_horizon_trust_required))
    }

    for ((index, mod) in manifest.mods.withIndex()) {
        onMessage("${manifest.name}: ${mod.id} (${index + 1}/${manifest.mods.size})")
        installHorizonCatalogVersion(
            context = context,
            projectId = mod.id,
            versionValue = mod.version,
            engineHomes = listOf(engineHome),
            onMessage = onMessage,
            onBuildProgress = onBuildProgress,
            expectedSha256 = mod.sha256
        )
        val kind = projects[mod.id]?.kind
        if (!mod.on && (kind == "mod" || kind == "native-mod")) {
            withContext(Dispatchers.IO) {
                RustContentStore.writeHorizonModEnabled(engineHome, mod.id, false)
            }
        }
    }
}

/**
 * Installs a Horizon modpack into [engineHome]: first its registry mods, then
 * its validated overrides.
 */
suspend fun installHorizonModpack(
    context: Context,
    engineHome: File,
    root: File,
    manifest: HorizonPackManifest,
    onMessage: suspend (String) -> Unit = {},
    onBuildProgress: suspend (HorizonBuildProgress?) -> Unit = {}
) {
    installHorizonModpackMods(context, engineHome, manifest, onMessage, onBuildProgress)
    onMessage(manifest.name)
    withContext(Dispatchers.IO) {
        copyHorizonPackOverrides(root, manifest, engineHome)
    }
}
