package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.os.Build
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile

private const val TAG = "RustContentStore"

/**
 * The Sunrise/Starling engine's own content files, as Zeryth's version
 * manager reads and writes them (the engine is the authority; these helpers
 * only mirror its formats):
 * - mods: `<gameHome>/sunrise-mods/` (content `.smod`/`.hmod`) and
 *   `<gameHome>/sunrise-native-mods/` (native `.smod`), toggles in
 *   `sunrise-mods.txt` (`mod.<id>:true|false` lines; content mods are off
 *   until turned on, native mods on until turned off).
 * - settings: `<gameHome>/options.txt` (video/controls keys) and
 *   `<gameHome>/android-launcher.json` (launcher/theme/experimental config,
 *   engine `catalog::Config`; unknown keys are preserved).
 * - skins: `<gameHome>/wardrobe/wardrobe.json` (schema 1) + `images/`.
 * - registry: the Sunrise v2 index (`v2/index.json` next to the signed copy
 *   the engine verifies; per-file size/SHA-256/revocation checks here).
 */
object RustContentStore {

    const val MODS_DIR = "sunrise-mods"
    const val NATIVE_MODS_DIR = "sunrise-native-mods"
    const val MOD_LIST_FILE = "sunrise-mods.txt"
    const val OPTIONS_FILE = "options.txt"
    const val GRAPHICS_FILE = "sunrise-graphics.txt"
    const val TOUCH_FILE = "sunrise-touch.json"
    const val LAUNCHER_CONFIG_FILE = "android-launcher.json"
    const val WARDROBE_DIR = "wardrobe"
    const val SKINS_DIR = "skins"
    const val SKINS_PROFILES_FILE = "sunrise-skins.json"

    // Horizon engine build and on-device layout (see the Horizon native-mod
    // helpers at the end of this file).
    const val HORIZON_ENGINE_BUILD_ID = "766fbfb08e1ba9ccee5f9847661ff71e85dd708a"
    const val HORIZON_CATALOG_URL = "https://horizon-rust.github.io/horizon-mods/index.json"
    const val HORIZON_MODS_DIR = "horizon-mods"
    const val HORIZON_NATIVE_MODS_DIR = "horizon-native-mods"
    const val HORIZON_MOD_LIST_FILE = "horizon-mods.txt"
    const val HORIZON_NATIVE_RECORD = "native-mods.json"
    private const val HORIZON_IMPORT_PREFS = "horizon_imported_mods"
    private const val HORIZON_IMPORT_DIR = "horizon-imported-mods"

    const val REGISTRY_INDEX_URL = "https://sunrise-org.github.io/sunrise-mods/v2/index.json"

    data class InstalledRustMod(
        val file: File,
        val id: String,
        val name: String,
        val version: String,
        val nativeSource: Boolean,
        val enabled: Boolean,
        val iconBytes: ByteArray? = null,
        val metadata: InstalledModMetadata? = null
    )

    /** Catalog metadata cached with an installed mod for the Installed viewer. */
    data class InstalledModMetadata(
        val id: String,
        val name: String,
        val summary: String = "",
        val description: String = "",
        val version: String = "",
        val authors: List<String> = emptyList(),
        val license: String = "",
        val source: String = "",
        val iconBytes: ByteArray? = null
    )

    data class RegistryFile(val version: String, val url: String, val size: Long, val sha256: String)

    data class RegistryProject(
        val id: String,
        val kind: String,
        val name: String,
        val summary: String,
        val icon: String?,
        val latest: RegistryFile?,
        val versions: List<RegistryFile> = emptyList(),
        val description: String = "",
        val authors: List<String> = emptyList(),
        val license: String = "",
        val source: String = "",
        val screenshots: List<String> = emptyList()
    )

    data class RegistryIndex(
        val projects: List<RegistryProject>,
        val revokedShas: Set<String>,
        val revokedIds: Set<String>
    )

    // ------------------------------------------------------------------ mods

    fun modListStates(gameHome: File): Map<String, Boolean> {
        val file = File(gameHome, MOD_LIST_FILE)
        if (!file.isFile) return emptyMap()
        val states = mutableMapOf<String, Boolean>()
        runCatching { file.readLines() }.getOrDefault(emptyList()).forEach { line ->
            val m = Regex("""^mod\.([^:\s]+):(true|false)$""").find(line.trim()) ?: return@forEach
            states[m.groupValues[1]] = m.groupValues[2] == "true"
        }
        return states
    }

    fun writeModEnabled(gameHome: File, id: String, enabled: Boolean) {
        val file = File(gameHome, MOD_LIST_FILE)
        val lines = (if (file.isFile) runCatching { file.readLines() }.getOrDefault(emptyList()) else emptyList())
            .toMutableList()
        val prefix = "mod.$id:"
        val at = lines.indexOfFirst { it.trim().startsWith(prefix) }
        val line = "mod.$id:${if (enabled) "true" else "false"}"
        if (at >= 0) lines[at] = line else lines += line
        file.writeText(lines.joinToString("\n") + "\n")
    }

    /** Manifest (`sunrise-mod.toml`) id/name/version + whether `[native]` is present. */
    fun parseModManifest(entry: File): Triple<Triple<String, String, String>, Boolean, Boolean> {
        fun tomlField(text: String, key: String): String? =
            Regex("""(?m)^\s*$key\s*=\s*["']([^"']+)["']""").find(text)?.groupValues?.get(1)

        val fromZip = runCatching {
            ZipFile(entry).use { zip ->
                val names = listOf("sunrise-mod.toml", "horizon-mod.toml", "mod.toml")
                val text = names.firstNotNullOfOrNull { name ->
                    zip.getEntry(name)?.let { e -> zip.getInputStream(e).readBytes().decodeToString() }
                } ?: zip.getEntry("manifest.json")?.let { e ->
                    zip.getInputStream(e).readBytes().decodeToString()
                }
                text?.let { t ->
                    val json = runCatching { JSONObject(t) }.getOrNull()
                    val id = json?.optString("id")?.takeIf { it.isNotBlank() } ?: tomlField(t, "id")
                    val name = json?.optString("name")?.takeIf { it.isNotBlank() } ?: tomlField(t, "name")
                    val version = json?.optString("version")?.takeIf { it.isNotBlank() } ?: tomlField(t, "version") ?: ""
                    Pair(
                        Triple(id ?: "", name ?: "", version),
                        horizonManifestIsNative(t)
                    )
                }
            }
        }.getOrNull()
        val stem = entry.name.substringBeforeLast('.', entry.name)
        val (fields, native) = if (fromZip != null) fromZip else Pair(Triple("", "", ""), false)
        val (id, name, version) = fields
        return Triple(
            Triple(id.ifBlank { stem }, name.ifBlank { id.ifBlank { stem } }, version),
            native,
            fromZip != null
        )
    }

    /** `icon.png` inside a `.smod`/`.hmod` package (capped), for manager rows. */
    fun readPackIconBytes(entry: File): ByteArray? = runCatching {
        ZipFile(entry).use { zip ->
            val icon = zip.getEntry("icon.png") ?: zip.getEntry("pack.png") ?: return@use null
            val bytes = zip.getInputStream(icon).readBytes()
            bytes.takeIf { it.size in 1..512 * 1024 }
        }
    }.getOrNull()

    fun listInstalledMods(gameHome: File): List<InstalledRustMod> {
        val states = modListStates(gameHome)
        fun collect(dir: File, nativeSources: Boolean): List<InstalledRustMod> {
            if (!dir.isDirectory) return emptyList()
            return dir.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() in setOf("smod", "hmod", "jar") }
                ?.sortedBy { it.name.lowercase() }
                ?.map { file ->
                    val parsed = parseModManifest(file)
                    val (id, name, version) = parsed.first
                    val native = parsed.second
                    val isNative = nativeSources || native
                    val enabled = states[id] ?: isNative
                    val metadata = loadInstalledModMetadata(gameHome, id)
                    val iconBytes = readPackIconBytes(file) ?: metadata?.iconBytes
                    InstalledRustMod(file, id, name, version, isNative, enabled, iconBytes, metadata)
                } ?: emptyList()
        }
        return collect(File(gameHome, MODS_DIR), false) +
            collect(File(gameHome, NATIVE_MODS_DIR), true)
    }

    private const val MOD_META_DIR = ".zeryth-mod-meta"

    private fun modMetaDir(gameHome: File): File = File(gameHome, MOD_META_DIR)

    private fun modMetaJson(gameHome: File, id: String): File =
        File(modMetaDir(gameHome), "$id.json")

    private fun modMetaIcon(gameHome: File, id: String): File =
        File(modMetaDir(gameHome), "$id.png")

    private fun writeBytesAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val part = File(file.parentFile, "${file.name}.part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    private fun isImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        fun at(i: Int): Int = bytes[i].toInt() and 0xff
        val png = at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4e && at(3) == 0x47
        val jpeg = at(0) == 0xff && at(1) == 0xd8
        val gif = at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x38
        val webp = bytes.size >= 12 &&
            at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
        return png || jpeg || gif || webp
    }

    private const val ICON_CACHE_DIR = "mod-browser/icons"

    private fun iconCacheFile(context: Context, url: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, ICON_CACHE_DIR).apply { mkdirs() }, "$key.img")
    }

    /** Image bytes already cached on disk (shared by the catalog and installed metadata). */
    fun cachedIconBytes(context: Context, url: String): ByteArray? {
        val file = iconCacheFile(context, url)
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null || bytes.isEmpty() || !isImageBytes(bytes)) {
            runCatching { file.delete() }
            return null
        }
        return bytes
    }

    /**
     * Fetches an icon once and keeps it in the shared disk cache. Catalog rows and
     * installed-mod metadata use the same cache, so installing a mod does not
     * download its icon again.
     */
    fun fetchCachedIconBytes(context: Context, url: String, maxBytes: Long = 512L * 1024): ByteArray? {
        cachedIconBytes(context, url)?.let { return it }
        val bytes = if (url.startsWith("data:image/")) {
            val comma = url.indexOf(',')
            if (comma < 0) return null
            val meta = url.substring(0, comma)
            val payload = url.substring(comma + 1)
            if (meta.contains(";base64", ignoreCase = true)) {
                runCatching { android.util.Base64.decode(payload, android.util.Base64.DEFAULT) }.getOrNull()
            } else {
                runCatching { java.net.URLDecoder.decode(payload, "UTF-8").toByteArray() }.getOrNull()
            }
        } else if (url.startsWith("https://")) {
            runCatching {
                fetchBytes(
                    url,
                    maxBytes,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 15_000
                )
            }.getOrNull()
        } else {
            null
        }
        if (bytes == null || bytes.isEmpty() || bytes.size.toLong() > maxBytes || !isImageBytes(bytes)) return null
        runCatching { writeBytesAtomically(iconCacheFile(context, url), bytes) }
        return bytes
    }

    /** Caches the catalog project's display metadata and icon beside an installed mod. */
    fun cacheInstalledModMetadata(
        context: Context,
        gameHome: File,
        project: RegistryProject,
        version: String = ""
    ) {
        if (!isSafeRelativePath(project.id)) return
        val iconBytes = project.icon?.takeIf { it.isNotBlank() }
            ?.let { fetchCachedIconBytes(context, it) }
        val json = JSONObject()
            .put("id", project.id)
            .put("name", project.name)
            .put("summary", project.summary)
            .put("description", project.description)
            .put("version", version.ifBlank { project.latest?.version ?: "" })
            .put("authors", JSONArray(project.authors))
            .put("license", project.license)
            .put("source", project.source)
        runCatching {
            writeBytesAtomically(
                modMetaJson(gameHome, project.id),
                json.toString().toByteArray()
            )
        }
        if (iconBytes != null) {
            runCatching { writeBytesAtomically(modMetaIcon(gameHome, project.id), iconBytes) }
            // Also make the icon visible to the engine's own Mods screen for
            // native packages unpacked as directories.
            val nativeDir = File(File(gameHome, HORIZON_NATIVE_MODS_DIR), project.id)
            if (nativeDir.isDirectory) {
                runCatching { writeBytesAtomically(File(nativeDir, "icon.png"), iconBytes) }
            }
        }
    }

    fun loadInstalledModMetadata(gameHome: File, id: String): InstalledModMetadata? {
        if (!isSafeRelativePath(id)) return null
        val jsonFile = modMetaJson(gameHome, id)
        if (!jsonFile.isFile) return null
        val row = runCatching { JSONObject(jsonFile.readText()) }.getOrNull() ?: return null
        val authors = mutableListOf<String>()
        row.optJSONArray("authors")?.let { arr ->
            for (i in 0 until arr.length()) {
                val author = arr.optString(i)
                if (author.isNotBlank()) authors += author
            }
        }
        val iconFile = modMetaIcon(gameHome, id)
        val iconBytes = iconFile.takeIf { it.isFile && it.length() in 1..512 * 1024 }
            ?.let { runCatching { it.readBytes() }.getOrNull() }
        return InstalledModMetadata(
            id = row.optString("id").ifBlank { id },
            name = row.optString("name").ifBlank { id },
            summary = row.optString("summary"),
            description = row.optString("description"),
            version = row.optString("version"),
            authors = authors,
            license = row.optString("license"),
            source = row.optString("source"),
            iconBytes = iconBytes
        )
    }

    fun deleteInstalledModMetadata(gameHome: File, id: String) {
        if (!isSafeRelativePath(id)) return
        runCatching { modMetaJson(gameHome, id).takeIf { it.isFile }?.delete() }
        runCatching { modMetaIcon(gameHome, id).takeIf { it.isFile }?.delete() }
    }

    /** Last cached Sunrise registry index (no network), for enriching installed mod metadata. */
    fun cachedRegistryIndex(context: Context): RegistryIndex? = runCatching {
        val cache = File(File(context.filesDir, "mod-browser"), "sunrise-index.json")
        if (cache.isFile) parseRegistryIndex(cache.readBytes()) else null
    }.getOrNull()

    /**
     * Caches catalog metadata/icons for installed mods that lack it (existing
     * installs from before metadata caching, or files imported by hand). Returns
     * true when anything was written so the caller can refresh its list.
     */
    suspend fun enrichInstalledModMetadata(context: Context, gameHome: File, horizon: Boolean): Boolean =
        coroutineScope {
            val installed = if (horizon) listInstalledHorizonMods(gameHome) else listInstalledMods(gameHome)
            val missing = installed.filter { loadInstalledModMetadata(gameHome, it.id) == null }
            if (missing.isEmpty()) return@coroutineScope false
            val registry = (if (horizon) cachedHorizonCatalogRegistry(context) else cachedRegistryIndex(context))
                ?: return@coroutineScope false
            val todo = missing.mapNotNull { mod ->
                registry.projects.firstOrNull { it.id == mod.id }?.let { mod to it }
            }
            if (todo.isEmpty()) return@coroutineScope false
            for (chunk in todo.chunked(6)) {
                chunk.map { (mod, project) ->
                    async(Dispatchers.IO) {
                        cacheInstalledModMetadata(context, gameHome, project, mod.version)
                    }
                }.awaitAll()
            }
            true
        }

    // ------------------------------------------------------------- options.txt

    fun readOptions(gameHome: File): LinkedHashMap<String, String> {
        val file = File(gameHome, OPTIONS_FILE)
        val map = LinkedHashMap<String, String>()
        if (file.isFile) {
            runCatching { file.readLines() }.getOrDefault(emptyList()).forEach { line ->
                val at = line.indexOf(':')
                if (at > 0) map[line.substring(0, at).trim()] = line.substring(at + 1).trim()
            }
        }
        return map
    }

    fun writeOptions(gameHome: File, options: Map<String, String>) {
        File(gameHome, OPTIONS_FILE).writeText(
            options.entries.joinToString("\n") { "${it.key}:${it.value}" } + "\n"
        )
    }

    /** `sunrise-graphics.txt`, same `key:value` lines as options.txt. */
    fun readGraphics(gameHome: File): LinkedHashMap<String, String> {
        val file = File(gameHome, GRAPHICS_FILE)
        val map = LinkedHashMap<String, String>()
        if (file.isFile) {
            runCatching { file.readLines() }.getOrDefault(emptyList()).forEach { line ->
                val at = line.indexOf(':')
                if (at > 0) map[line.substring(0, at).trim()] = line.substring(at + 1).trim()
            }
        }
        return map
    }

    fun writeGraphics(gameHome: File, graphics: Map<String, String>) {
        File(gameHome, GRAPHICS_FILE).writeText(
            graphics.entries.joinToString("\n") { "${it.key}:${it.value}" } + "\n"
        )
    }

    /** `sunrise-touch.json` (android_controls Settings), unknown keys preserved. */
    fun readTouchConfig(gameHome: File): JSONObject {
        val file = File(gameHome, TOUCH_FILE)
        if (!file.isFile) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    }

    fun writeTouchConfig(gameHome: File, config: JSONObject) {
        val file = File(gameHome, TOUCH_FILE)
        val part = File(gameHome, "$TOUCH_FILE.tmp")
        part.writeText(config.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    // ------------------------------- Zeryth H10b: Horizon hub touch adapter
    // The hub edits Starling's sunrise-touch.json; the Horizon engine reads its
    // own vendored layout (`horizon-touch.json`, touch::Settings). These helpers
    // translate between the hub's key names and Horizon's Settings JSON so the
    // hub's scheme, sensitivity, mode and button switches act on Horizon too.

    /** Horizon engine's touch layout file (beside options.txt). */
    const val HORIZON_TOUCH_FILE = "horizon-touch.json"

    /** Hub keys shared 1:1 with Horizon's touch::Settings. */
    private val HORIZON_TOUCH_SHARED = listOf(
        "mode", "split_controls", "left_handed", "sprint_button", "offhand_button",
        "shield_button", "sensitivity", "sensitivity_horizontal", "sensitivity_vertical",
        "attack_button_look", "crosshair_gestures", "contextual_interact", "dynamic_joystick",
        "button_scale", "circle_size"
    )

    /** Reads the hub's touch JSON from the running engine's file. */
    fun readHubTouchConfig(gameHome: File, horizon: Boolean): JSONObject {
        if (!horizon) return readTouchConfig(gameHome)
        val file = File(gameHome, HORIZON_TOUCH_FILE)
        if (!file.isFile) return JSONObject()
        val raw = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        val out = JSONObject()
        for (key in HORIZON_TOUCH_SHARED) if (raw.has(key)) out.put(key, raw.opt(key))
        if (raw.has("sprint_toggle")) out.put("toggle_sprint", raw.optBoolean("sprint_toggle", false))
        if (raw.has("more_button")) out.put("show_control_hub", raw.optBoolean("more_button", true))
        out.put(
            "joystick_style",
            JSONObject().put(
                "move_area",
                if (raw.optBoolean("dynamic_joystick", false)) "follow-finger" else "absolute-fixed"
            )
        )
        return out
    }

    /** Writes the hub's touch JSON into the running engine's file. */
    fun writeHubTouchConfig(gameHome: File, horizon: Boolean, config: JSONObject) {
        if (!horizon) {
            writeTouchConfig(gameHome, config)
            return
        }
        val file = File(gameHome, HORIZON_TOUCH_FILE)
        val raw = if (file.isFile) {
            runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        } else {
            JSONObject()
        }
        for (key in HORIZON_TOUCH_SHARED) if (config.has(key)) raw.put(key, config.opt(key))
        val mode = config.optString("mode", raw.optString("mode", "crosshair"))
        if (mode == "crosshair" || mode == "tap" || mode == "dpad") raw.put("mode", mode)
        if (config.has("toggle_sprint")) {
            raw.put("sprint_toggle", config.optBoolean("toggle_sprint", false))
        }
        if (config.has("show_control_hub")) {
            raw.put("more_button", config.optBoolean("show_control_hub", true))
        }
        val moveArea = config.optJSONObject("joystick_style")?.optString("move_area")
        if (moveArea != null) {
            raw.put("dynamic_joystick", moveArea == "follow-finger")
        } else if (config.has("dynamic_joystick")) {
            raw.put("dynamic_joystick", config.optBoolean("dynamic_joystick", false))
        }
        val part = File(gameHome, "$HORIZON_TOUCH_FILE.tmp")
        part.writeText(raw.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    // ------------------------------------------------------ launcher config

    fun readLauncherConfig(gameHome: File): JSONObject {
        val file = File(gameHome, LAUNCHER_CONFIG_FILE)
        if (!file.isFile) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    }

    fun writeLauncherConfig(gameHome: File, config: JSONObject) {
        val file = File(gameHome, LAUNCHER_CONFIG_FILE)
        val part = File(gameHome, "$LAUNCHER_CONFIG_FILE.tmp")
        part.writeText(config.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    // ---------------------------------------------------------------- wardrobe

    data class WardrobeEntry(val id: String, val title: String, val kind: String)

    data class WardrobeSelection(
        var skin: String? = null,
        var cape: String? = null,
        var slim: Boolean = false,
        var hideCape: Boolean = false
    )

    fun wardrobeRoot(gameHome: File) = File(gameHome, WARDROBE_DIR)

    fun loadWardrobeEntries(gameHome: File): Pair<List<WardrobeEntry>, JSONObject> {
        val root = wardrobeRoot(gameHome)
        val file = File(root, "wardrobe.json")
        if (!file.isFile) return emptyList<WardrobeEntry>() to JSONObject()
        val json = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        val entries = mutableListOf<WardrobeEntry>()
        json.optJSONArray("entries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                entries += WardrobeEntry(
                    e.optString("id"),
                    e.optString("title").ifBlank { e.optString("id") },
                    e.optString("kind", "skin")
                )
            }
        }
        return entries to json
    }

    fun loadWardrobeSelection(gameHome: File, key: String): WardrobeSelection {
        val (_, json) = loadWardrobeEntries(gameHome)
        val sel = json.optJSONObject("selections")?.optJSONObject(key) ?: return WardrobeSelection()
        return WardrobeSelection(
            skin = sel.optString("skin").takeIf { it.isNotBlank() },
            cape = sel.optString("cape").takeIf { it.isNotBlank() },
            slim = sel.optString("model") == "slim",
            hideCape = sel.optBoolean("hide_cape", false)
        )
    }

    fun saveWardrobeSelection(gameHome: File, key: String, selection: WardrobeSelection) {
        val root = wardrobeRoot(gameHome).apply { mkdirs() }
        val file = File(root, "wardrobe.json")
        val json = if (file.isFile) {
            runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        } else {
            JSONObject()
        }
        if (!json.has("schema")) json.put("schema", 1)
        if (!json.has("entries")) json.put("entries", JSONArray())
        val selections = json.optJSONObject("selections") ?: JSONObject().also { json.put("selections", it) }
        val sel = JSONObject()
        selection.skin?.let { sel.put("skin", it) }
        selection.cape?.let { sel.put("cape", it) }
        sel.put("model", if (selection.slim) "slim" else "classic")
        sel.put("hide_cape", selection.hideCape)
        selections.put(key, sel)
        val part = File(root, "wardrobe.json.tmp")
        part.writeText(json.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    fun saveWardrobeEntry(gameHome: File, entry: WardrobeEntry) {
        val root = wardrobeRoot(gameHome).apply { mkdirs() }
        val file = File(root, "wardrobe.json")
        val json = if (file.isFile) {
            runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        } else {
            JSONObject()
        }
        if (!json.has("schema")) json.put("schema", 1)
        val entries = json.optJSONArray("entries") ?: JSONArray().also { json.put("entries", it) }
        val exists = (0 until entries.length()).any { i ->
            val e = entries.optJSONObject(i)
            e != null && e.optString("id") == entry.id && e.optString("kind") == entry.kind
        }
        if (!exists) {
            entries.put(JSONObject().put("id", entry.id).put("title", entry.title).put("kind", entry.kind))
        }
        val part = File(root, "wardrobe.json.tmp")
        part.writeText(json.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    fun removeWardrobeEntry(gameHome: File, entry: WardrobeEntry) {
        val root = wardrobeRoot(gameHome)
        val file = File(root, "wardrobe.json")
        File(root, "images/${entry.id}.png").delete()
        if (!file.isFile) return
        val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        val entries = json.optJSONArray("entries") ?: return
        val kept = JSONArray()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            if (e.optString("id") == entry.id && e.optString("kind") == entry.kind) continue
            kept.put(e)
        }
        json.put("entries", kept)
        json.optJSONObject("selections")?.let { selections ->
            val keys = selections.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val sel = selections.optJSONObject(k) ?: continue
                if (entry.kind == "skin" && sel.optString("skin") == entry.id) sel.remove("skin")
                if (entry.kind == "cape" && sel.optString("cape") == entry.id) sel.remove("cape")
            }
        }
        val part = File(root, "wardrobe.json.tmp")
        part.writeText(json.toString(2))
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }

    /**
     * The engine account key the wardrobe selections are keyed by: the sealed
     * store's `selected` key (microsoft uuid / `ely<uuid>`), else the offline
     * form for the fallback name (mirrors the engine's `Wardrobe::open`).
     */
    fun resolveWardrobeKey(filesDir: File, fallbackName: String): String {
        val index = File(filesDir, "accounts/accounts.json")
        if (index.isFile) {
            val selected = runCatching { JSONObject(index.readText()).optString("selected") }
                .getOrDefault("")
            if (selected.isNotBlank()) return selected
        }
        return "offline:${fallbackName.lowercase()}"
    }

    // ---------------------------------------------------------------- registry

    fun parseRegistryIndex(bytes: ByteArray): RegistryIndex {
        val json = JSONObject(bytes.decodeToString())
        val projects = mutableListOf<RegistryProject>()
        val slots = mutableSetOf<String>()
        val arr = json.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val slot = p.optString("mod").ifBlank { p.optString("id") }
            if (slot.isBlank() || !slots.add(slot)) continue
            val kind = p.optString("kind")
            val versions = mutableListOf<RegistryFile>()
            val releases = p.optJSONArray("releases") ?: JSONArray()
            for (j in 0 until releases.length()) {
                val r = releases.optJSONObject(j) ?: continue
                val f = r.optJSONObject("file") ?: continue
                val url = f.optString("url")
                val sha = f.optString("sha256").lowercase()
                val size = f.optLong("size", 0L)
                if (!url.startsWith("https://") || sha.length != 64 || size <= 0L) continue
                versions += RegistryFile(r.optString("version"), url, size, sha)
            }
            if (versions.isEmpty()) continue
            val sorted = versions.sortedWith { a, b -> compareVersions(b.version, a.version) }
            fun absolutize(path: String): String = resolveRegistryUrl(path)
            fun texts(key: String): List<String> {
                val a = p.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            val screenshots = mutableListOf<String>()
            p.optJSONArray("screenshots")?.let { shots ->
                for (i in 0 until shots.length()) {
                    val path = shots.optJSONObject(i)?.optString("path")
                        ?: shots.optString(i).takeIf { it.isNotBlank() }
                        ?: continue
                    screenshots += absolutize(path)
                }
            }
            val source = listOf(p.optString("source"), p.optString("homepage"))
                .firstOrNull { it.startsWith("https://") } ?: ""
            projects += RegistryProject(
                id = slot,
                kind = kind,
                name = p.optString("name").ifBlank { slot },
                summary = p.optString("summary"),
                icon = p.optString("icon").takeIf { it.isNotBlank() }?.let { absolutize(it) },
                latest = sorted.firstOrNull(),
                versions = sorted,
                description = p.optString("description"),
                authors = texts("authors"),
                license = p.optString("license"),
                source = source,
                screenshots = screenshots
            )
        }
        val revokedShas = mutableSetOf<String>()
        val revokedIds = mutableSetOf<String>()
        val revoked = json.optJSONArray("revoked") ?: JSONArray()
        for (i in 0 until revoked.length()) {
            val r = revoked.optJSONObject(i) ?: continue
            r.optString("sha256").takeIf { it.isNotBlank() }?.let { revokedShas += it.lowercase() }
            // v2 revocations name the project id; map back through slots when possible.
            r.optString("project").takeIf { it.isNotBlank() }?.let { revokedIds += it }
        }
        return RegistryIndex(projects, revokedShas, revokedIds)
    }

    /**
     * Registry paths are relative to the index's directory
     * (`.../sunrise-mods/v2/`), e.g. `pages/<id>/<sha>.png`. Absolute URLs
     * (http/https/data) pass through unchanged; blank stays blank.
     */
    internal fun resolveRegistryUrl(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://") ||
            trimmed.startsWith("https://") ||
            trimmed.startsWith("data:")
        ) {
            return trimmed
        }
        val base = REGISTRY_INDEX_URL.substringBeforeLast('/')
        return "$base/${trimmed.removePrefix("/")}"
    }

    private fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.split('-', '+')[0].split('.').map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = (pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return a.compareTo(b)
    }

    fun isRevoked(index: RegistryIndex, project: RegistryProject): Boolean =
        project.latest?.sha256?.lowercase() in index.revokedShas

    fun isRevoked(index: RegistryIndex, file: RegistryFile): Boolean =
        file.sha256.lowercase() in index.revokedShas

    /**
     * Downloads [url] to [dest] (via a `.part` sibling), verifying size and
     * SHA-256 against the registry entry. Throws IllegalStateException with a
     * user-presentable message on any mismatch.
     */
    fun downloadVerified(url: String, size: Long, sha256: String, dest: File) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 300_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZerythLauncher")
        }
        if (conn.responseCode !in 200..299) {
            error("HTTP ${conn.responseCode} downloading ${dest.name}")
        }
        conn.inputStream.use { input -> part.outputStream().use { out -> input.copyTo(out) } }
        if (size > 0 && part.length() != size) {
            part.delete()
            error("Size mismatch for ${dest.name} (download damaged)")
        }
        val hex = MessageDigest.getInstance("SHA-256").digest(part.readBytes())
            .joinToString("") { "%02x".format(it) }
        if (sha256.isNotBlank() && hex != sha256.lowercase()) {
            part.delete()
            error("SHA-256 mismatch for ${dest.name} (download damaged)")
        }
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    fun fetchBytes(
        url: String,
        maxBytes: Long = 16L * 1024 * 1024,
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 60_000
    ): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZerythLauncher")
        }
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        return conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) error("Response too large")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    /** Where an installed file of [kind] (registry) or [fileName] belongs. */
    // ------------------------------------------------------------- Modrinth
    // Resource-pack and shader-pack catalogs (the sources the engine's own
    // Resource Pack/Shaders pages use); the Sunrise registry above is the
    // mods source. Installs verify size + SHA-512 from the version file.

    data class ModrinthProject(
        val slug: String,
        val title: String,
        val summary: String,
        val icon: String?,
        val downloads: Long
    )

    data class ModrinthFile(
        val version: String,
        val url: String,
        val size: Long,
        val sha512: String,
        val fileName: String
    )

    fun fetchModrinthSearch(kind: String, query: String, offset: Int): List<ModrinthProject> {
        val facet = java.net.URLEncoder.encode("[[\"project_type:$kind\"]]", "UTF-8")
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val url = "https://api.modrinth.com/v2/search?query=$q&facets=$facet&limit=20&offset=$offset"
        val json = JSONObject(fetchBytes(url, 4L * 1024 * 1024).decodeToString())
        val hits = json.optJSONArray("hits") ?: return emptyList()
        return (0 until hits.length()).mapNotNull { i ->
            val h = hits.optJSONObject(i) ?: return@mapNotNull null
            ModrinthProject(
                slug = h.optString("slug"),
                title = h.optString("title"),
                summary = h.optString("description"),
                icon = h.optString("icon_url").takeIf { it.isNotBlank() },
                downloads = h.optLong("downloads", 0L)
            ).takeIf { it.slug.isNotBlank() }
        }
    }

    fun fetchModrinthVersions(slug: String): List<ModrinthFile> {
        val url = "https://api.modrinth.com/v2/project/$slug/version"
        val arr = JSONArray(fetchBytes(url, 8L * 1024 * 1024).decodeToString())
        val out = mutableListOf<ModrinthFile>()
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            val files = v.optJSONArray("files") ?: continue
            var chosen: JSONObject? = null
            for (j in 0 until files.length()) {
                val f = files.optJSONObject(j) ?: continue
                if (f.optBoolean("primary", false) || chosen == null) chosen = f
                if (f.optBoolean("primary", false)) break
            }
            val f = chosen ?: continue
            val hashes = f.optJSONObject("hashes")
            out += ModrinthFile(
                version = v.optString("version_number"),
                url = f.optString("url"),
                size = f.optLong("size", 0L),
                sha512 = hashes?.optString("sha512")?.lowercase() ?: "",
                fileName = f.optString("filename")
            )
        }
        return out
    }

    fun downloadVerified512(url: String, size: Long, sha512: String, dest: File) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 300_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZerythLauncher (github.com/ZerythLauncher/Zeryth-Launcher)")
        }
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode} downloading ${dest.name}")
        conn.inputStream.use { input -> part.outputStream().use { out -> input.copyTo(out) } }
        if (size > 0 && part.length() != size) {
            part.delete()
            error("Size mismatch for ${dest.name} (download damaged)")
        }
        if (sha512.isNotBlank()) {
            val hex = MessageDigest.getInstance("SHA-512").digest(part.readBytes())
                .joinToString("") { "%02x".format(it) }
            if (hex != sha512.lowercase()) {
                part.delete()
                error("SHA-512 mismatch for ${dest.name} (download damaged)")
            }
        }
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    // ------------------------------------------------------------ hub presets
    // Touch presets live in controls/<style>/<id>.json (full settings JSON),
    // mirroring android_controls::Settings preset operations.

    data class HubPreset(
        val id: String,
        val name: String,
        val description: String,
        val isDefault: Boolean
    )

    private val PRESERVED_ON_APPLY = listOf(
        "floating_menu_pos", "invert_y", "virtual_mouse_enabled", "keyboard_button",
        "avoid_cutout", "virtual_mouse_sensitivity", "virtual_mouse_pointer_scale",
        "vibrate", "ui_vibrate", "show_control_hub", "auto_jump"
    )

    fun sanitizePresetId(name: String): String {
        val cleaned = name.trim().map { c ->
            if (c.isLetterOrDigit() && c.code < 128 || c == '-' || c == '_') {
                c.lowercaseChar()
            } else {
                '-'
            }
        }.joinToString("").trim('-')
        return if (cleaned.isEmpty()) "default" else cleaned.take(40)
    }

    fun hubPresetsDir(gameHome: File, style: String): File =
        File(gameHome, if (style == "goy-control") "controls/goycontrol" else "controls/mcpe")

    fun listHubPresets(gameHome: File, style: String): List<HubPreset> {
        val dir = hubPresetsDir(gameHome, style)
        dir.mkdirs()
        val defaultDesc = if (style == "goy-control") {
            "Custom layout with more options"
        } else {
            "Vanilla touch controls"
        }
        val out = mutableListOf(
            HubPreset("default", "Default", defaultDesc, isDefault = true)
        )
        val seen = mutableSetOf("default")
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { file ->
                val clean = sanitizePresetId(file.name.removeSuffix(".json"))
                if (clean == "default" || !seen.add(clean)) return@forEach
                val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@forEach
                val name = json.optString("preset_name").trim()
                    .takeIf { it.isNotEmpty() && it != "Default" } ?: clean
                val desc = json.optString("preset_description").trim()
                    .ifEmpty { "Custom $style preset" }
                out += HubPreset(clean, name, desc, isDefault = false)
            }
        return out
    }

    private fun activePresetKey(style: String): String =
        if (style == "goy-control") "active_goy_preset" else "active_mcpe_preset"

    fun activeHubPresetId(touch: JSONObject, style: String): String =
        sanitizePresetId(touch.optString(activePresetKey(style), "default").ifBlank { "default" })

    /**
     * Applies a preset: loads its JSON (factory default file for "default"
     * when present; minimal reset otherwise), preserves the preference
     * fields the engine preserves across applies, remembers it active for
     * the style, and writes sunrise-touch.json. Returns the new touch JSON.
     */
    fun applyHubPreset(
        gameHome: File,
        style: String,
        presetId: String,
        horizon: Boolean = false
    ): JSONObject {
        val clean = sanitizePresetId(presetId)
        val dir = hubPresetsDir(gameHome, style)
        val current = readHubTouchConfig(gameHome, horizon)
        val loaded: JSONObject = when {
            clean == "default" && File(dir, "default.json").isFile ->
                runCatching { JSONObject(File(dir, "default.json").readText()) }
                    .getOrDefault(JSONObject())

            clean == "default" -> JSONObject()

            else -> runCatching { JSONObject(File(dir, "$clean.json").readText()) }
                .getOrDefault(JSONObject())
        }
        val result = JSONObject(loaded.toString())
        for (key in PRESERVED_ON_APPLY) {
            if (current.has(key)) result.put(key, current.opt(key))
        }
        result.put("control_style", style)
        result.put("preset_id", clean)
        result.put("active_profile", clean)
        if (result.optString("preset_name").isBlank() || result.optString("preset_name") == "Default") {
            result.put("preset_name", if (clean == "default") "Default" else clean)
        }
        result.put(activePresetKey(style), clean)
        writeHubTouchConfig(gameHome, horizon, result)
        return result
    }

    /** Saves the current touch config as a new preset and makes it active. */
    fun copyHubPreset(
        gameHome: File,
        style: String,
        currentTouch: JSONObject,
        name: String,
        description: String,
        horizon: Boolean = false
    ): HubPreset {
        require(name.trim().isNotEmpty()) { "Preset name cannot be empty" }
        require(!name.trim().equals("default", ignoreCase = true)) { "Cannot name a preset Default" }
        val dir = hubPresetsDir(gameHome, style).apply { mkdirs() }
        var base = sanitizePresetId(name)
        if (base == "default") base = "custom-preset"
        var id = base
        var n = 2
        while (File(dir, "$id.json").exists() && n <= 999) {
            id = "$base-$n"
            n++
        }
        val shown = name.trim().take(44)
        val takenNames = listHubPresets(gameHome, style).map { it.name.lowercase() }
        var displayName = shown
        var suffix = 2
        while (displayName.lowercase() in takenNames && suffix <= 999) {
            displayName = "$shown $suffix"
            suffix++
        }
        val desc = description.trim().take(120)
            .ifEmpty { "Custom $style preset" }
        val copy = JSONObject(currentTouch.toString())
        copy.put("control_style", style)
        copy.put("preset_id", id)
        copy.put("active_profile", id)
        copy.put("preset_name", displayName)
        copy.put("preset_description", desc)
        copy.put(activePresetKey(style), id)
        File(dir, "$id.json").writeText(copy.toString(2))
        writeHubTouchConfig(gameHome, horizon, copy)
        return HubPreset(id, displayName, desc, isDefault = false)
    }

    fun updateHubPresetMeta(
        gameHome: File,
        style: String,
        presetId: String,
        name: String,
        description: String,
        horizon: Boolean = false
    ) {
        val clean = sanitizePresetId(presetId)
        if (clean == "default") return
        val file = File(hubPresetsDir(gameHome, style), "$clean.json")
        if (!file.isFile) return
        val json = JSONObject(file.readText())
        json.put("preset_name", name.trim().take(44))
        json.put("preset_description", description.trim().take(120))
        file.writeText(json.toString(2))
        val touch = readHubTouchConfig(gameHome, horizon)
        if (touch.optString("preset_id") == clean) {
            touch.put("preset_name", name.trim().take(44))
            touch.put("preset_description", description.trim().take(120))
            writeHubTouchConfig(gameHome, horizon, touch)
        }
    }

    fun deleteHubPreset(
        gameHome: File,
        style: String,
        presetId: String,
        horizon: Boolean = false
    ) {
        val clean = sanitizePresetId(presetId)
        if (clean == "default") return
        File(hubPresetsDir(gameHome, style), "$clean.json").delete()
        val touch = readHubTouchConfig(gameHome, horizon)
        var changed = false
        if (activeHubPresetId(touch, style) == clean) {
            touch.put(activePresetKey(style), "default")
            changed = true
        }
        if (touch.optString("control_style", style) == style &&
            sanitizePresetId(touch.optString("preset_id", "default")) == clean
        ) {
            // Active preset deleted: fall back to Default (preserving prefs).
            applyHubPreset(gameHome, style, "default", horizon)
            return
        }
        if (changed) writeHubTouchConfig(gameHome, horizon, touch)
    }

    fun exportHubPreset(
        filesDir: File,
        gameHome: File,
        style: String,
        presetId: String,
        currentTouch: JSONObject
    ): File {
        val clean = sanitizePresetId(presetId)
        val source: JSONObject = if (clean == "default") {
            currentTouch
        } else {
            runCatching {
                JSONObject(File(hubPresetsDir(gameHome, style), "$clean.json").readText())
            }.getOrDefault(currentTouch)
        }
        val reports = File(filesDir, "performance").apply { mkdirs() }
        val exported = File(reports, "sunrise-controls-$clean.json")
        exported.writeText(source.toString(2))
        return exported
    }

    /**
     * Mirrors Settings::apply_visibility_preset_all: every built-in control
     * visible in game; MCPE hides all in menu, GoyControl hides movement
     * controls in menu. Custom buttons follow by label/key classification.
     */
    fun applyStandardVisibility(gameHome: File, horizon: Boolean = false): JSONObject {
        if (horizon) {
            // Zeryth H10b: Horizon has one visibility model (button_visibility:
            // 0 follow scheme, 1 shown, 2 hidden); "standard" shows every
            // built-in control (Move..More = 15 entries).
            val file = File(gameHome, HORIZON_TOUCH_FILE)
            val raw = if (file.isFile) {
                runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
            } else {
                JSONObject()
            }
            val visibility = JSONArray()
            repeat(15) { visibility.put(1) }
            raw.put("button_visibility", visibility)
            val part = File(gameHome, "$HORIZON_TOUCH_FILE.tmp")
            part.writeText(raw.toString(2))
            if (!part.renameTo(file)) {
                part.copyTo(file, overwrite = true)
                part.delete()
            }
            return readHubTouchConfig(gameHome, true)
        }
        val touch = readTouchConfig(gameHome)
        val isMcpe = touch.optString("control_style", "mcpe") != "goy-control"
        // Control order: Move0 Sprint1 Jump2 Sneak3 Attack4 Use5 Chat6 Pause7
        // Settings8 Inventory9 Debug10 Perspective11 Offhand12 Shield13
        val goyMenuHidden = setOf(0, 1, 2, 3, 12, 13)
        touch.optJSONArray("layouts")?.let { layouts ->
            for (r in 0 until layouts.length()) {
                val row = layouts.optJSONArray(r) ?: continue
                for (c in 0 until row.length()) {
                    val placement = row.optJSONObject(c) ?: continue
                    placement.put("visible_in_game", true)
                    placement.put(
                        "visible_in_menu",
                        if (isMcpe) false else c !in goyMenuHidden
                    )
                }
            }
        }
        val movementLabels = setOf(
            "JUMP", "SNEAK", "SPRINT", "SWAP", "DROP", "DEBUG", "3RD", "CHAT", "TAB"
        )
        val movementKeys = setOf(
            "key.keyboard.space", "action:key.jump", "key.keyboard.left.shift",
            "action:key.sneak", "key.keyboard.left.control", "action:key.sprint",
            "key.keyboard.q", "action:key.drop", "key.keyboard.f", "action:key.swapOffhand"
        )
        touch.optJSONArray("custom_buttons")?.let { buttons ->
            for (i in 0 until buttons.length()) {
                val btn = buttons.optJSONObject(i) ?: continue
                val label = btn.optString("custom_label").trim().uppercase()
                val movementOnly = label in movementLabels ||
                    btn.optString("key") in movementKeys
                btn.optJSONArray("layouts")?.let { layouts ->
                    for (j in 0 until layouts.length()) {
                        val placement = layouts.optJSONObject(j) ?: continue
                        placement.put("visible_in_game", true)
                        placement.put("visible_in_menu", !movementOnly)
                    }
                }
                btn.put("always_visible", !movementOnly)
            }
        }
        writeTouchConfig(gameHome, touch)
        return touch
    }

    fun destForKind(gameHome: File, kind: String, fileName: String): File = when (kind) {
        "native-mod" -> File(File(gameHome, NATIVE_MODS_DIR), fileName)
        "resourcepack" -> File(File(gameHome, "resourcepacks"), fileName)
        "shader", "shaderpack" -> File(File(gameHome, "shaderpacks"), fileName)
        else -> File(File(gameHome, MODS_DIR), fileName)
    }

    fun destForName(gameHome: File, fileName: String): File {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".sshader") || lower.endsWith(".hshader") ->
                File(File(gameHome, "shaderpacks"), fileName)
            lower.endsWith(".zip") -> File(File(gameHome, "resourcepacks"), fileName)
            else -> File(File(gameHome, MODS_DIR), fileName)
        }
    }

    fun isModFileName(name: String): Boolean {
        val l = name.lowercase()
        return l.endsWith(".smod") || l.endsWith(".hmod") || l.endsWith(".jar")
    }

    /**
     * Enables a downloaded mod package in the engine's mod list: Horizon uses
     * `horizon-mods.txt`, Starling `sunrise-mods.txt`. Content mods are off by default
     * in both engines, so installs/downloads turn the package on immediately.
     */
    fun enableModFile(gameHome: File, file: File, horizon: Boolean) {
        if (!isModFileName(file.name)) return
        val id = parseModManifest(file).first.first
        if (id.isBlank() || !isSafeRelativePath(id)) return
        if (horizon) writeHorizonModEnabled(gameHome, id, true)
        else writeModEnabled(gameHome, id, true)
    }

    fun isShaderFileName(name: String): Boolean {
        val l = name.lowercase()
        return l.endsWith(".zip") || l.endsWith(".sshader") || l.endsWith(".hshader")
    }

    // ------------------------------------------------------------ mod lab
    // Live Mod Lab: per-mod compile status against the store index and the
    // Compile v2 service, for the pinned engine build.
    //
    // - Store index: `https://github.com/<repo>/releases/download/mods-<build>/index.json`
    //   (mod-builds `scripts/store.py` INDEX, read by the engine's
    //   `crates/sunrise-client/src/starling_store.rs`).
    // - Compile v2 job: `POST <worker>/v2/mod?build=<build>&abi=<abi>` with the
    //   `.smod`/`.hmod` bytes -> `{job, repo, tag}`; `GET <worker>/v2/mod/<build>/<job>`
    //   -> queued/building/done/failed (mod-builds `worker/src/index.js`).
    // - Backends (Engine Settings > Mod compiler, `mod_build_server` in
    //   android-launcher.json): "starling" = upstream starling-client/mod-builds
    //   + upstream worker (STARLING_BUILD_SERVER); "zeryth" = ZerythLauncher/mod-builds
    //   + ZERYTH_BUILD_SERVER (same constant RustEngineLauncher.applyModBuildServer writes).

    /** Pinned Starling/Sunrise engine commit (v0.9.3; mod-builds versions.json + store/builds.json). */
    const val ENGINE_BUILD_ID = "e8f7d1528fd3384287110e52b62f770e0bae0df6"
    const val STARLING_STORE_REPO = "starling-client/mod-builds"
    const val ZERYTH_STORE_REPO = "ZerythLauncher/mod-builds"
    /** Upstream Compile service (packaging/android/build-server.txt in pinned Starling v0.9.3). */
    const val STARLING_BUILD_SERVER = "https://starling-compile.starling-client.workers.dev"

    data class ModLabBackend(val id: String, val repo: String, val workerBaseUrl: String)

    /** Backend for the persisted mod compiler choice ("starling" unless set to "zeryth"). */
    fun modLabBackend(gameHome: File): ModLabBackend {
        val choice = readLauncherConfig(gameHome).optString("mod_build_server", "starling")
        return if (choice == "zeryth") {
            ModLabBackend("zeryth", ZERYTH_STORE_REPO, ZERYTH_BUILD_SERVER)
        } else {
            ModLabBackend("starling", STARLING_STORE_REPO, STARLING_BUILD_SERVER)
        }
    }

    private val MOD_LAB_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    /** Device ABI as the store/worker spell it; arm64-v8a when unknown. */
    fun modLabAbi(): String {
        val supported = runCatching {
            Build.SUPPORTED_ABIS?.map { it.lowercase() } ?: emptyList()
        }.getOrDefault(emptyList())
        return supported.firstOrNull { it in MOD_LAB_ABIS } ?: "arm64-v8a"
    }

    data class ModLabLibrary(
        val id: String,
        val version: String,
        val source: String,
        val abi: String,
        val job: String,
        val file: String,
        val library: String,
        val sha256: String,
        val size: Long,
        val release: String,
        /** "&lt;build&gt; &lt;id&gt; &lt;version&gt; &lt;rustc release&gt;", as the engine's loader reads it. */
        val identity: String = "",
        /** Member mod ids for a mixin set (`mixins`) or a library that links native dependencies. */
        val mods: List<String> = emptyList()
    )

    data class ModLabFailure(
        val job: String,
        val id: String,
        val source: String,
        val abi: String,
        val error: String,
        val settled: Boolean
    )

    data class ModLabIndex(
        val build: String,
        val mods: List<ModLabLibrary>,
        val failed: List<ModLabFailure>
    ) {
        fun readyFor(source: String, abi: String): ModLabLibrary? =
            mods.firstOrNull { it.source == source && it.abi == abi }

        fun readyForJob(job: String, abi: String): ModLabLibrary? =
            mods.firstOrNull { it.job == job && it.abi == abi }

        fun failureFor(projectId: String, source: String, abi: String): ModLabFailure? =
            failed.firstOrNull { it.source == source && it.abi == abi }
                ?: failed.firstOrNull { it.source.isBlank() && it.id == projectId }

        fun failureForJob(job: String): ModLabFailure? =
            failed.firstOrNull { it.job == job }
    }

    data class ModLabJobState(
        val jobId: String,
        val state: String,
        val error: String? = null,
        val settled: Boolean = false,
        val ahead: Int? = null,
        val seconds: Long? = null,
        /** When the worker read a published `.failed.json` (Unix seconds); null for the transient fallback. */
        val at: Long? = null
    )

    data class HorizonPackage(
        val id: String,
        val version: String,
        val url: String,
        val size: Long,
        val sha256: String,
        /** Local `.hmod` staging file for an imported mod (empty for catalog packages). */
        val localFile: String = ""
    )

    /** A native `.hmod` imported by hand and staged for the Horizon Mod Lab. */
    data class HorizonImportedMod(
        val sha256: String,
        val id: String,
        val name: String,
        val version: String,
        val fileName: String,
        val installed: Boolean = false
    )

    sealed class ModLabStatus {
        data class Ready(val library: ModLabLibrary) : ModLabStatus()
        object NotBuilt : ModLabStatus()
        data class Building(
            val jobId: String,
            val state: String? = null,
            val ahead: Int? = null,
            val seconds: Long? = null
        ) : ModLabStatus()

        data class Broken(
            val jobId: String,
            val state: String,
            val error: String? = null,
            val settled: Boolean = false
        ) : ModLabStatus()

        data class Unknown(val reason: String? = null) : ModLabStatus()
    }

    fun modLabIndexUrl(backend: ModLabBackend, build: String): String =
        "https://github.com/${backend.repo}/releases/download/mods-$build/index.json"

    // Horizon's own Mod Lab: the Zeryth build service compiles Horizon native
    // mods (`POST /h2/mod?build=&abi=`, `GET /h2/mod/<build>/<job>`) and the
    // ZerythLauncher/mod-builds `horizon-mods-<build>` release holds the index.
    fun horizonModLabBackend(): ModLabBackend =
        ModLabBackend("zeryth-horizon", ZERYTH_STORE_REPO, ZERYTH_BUILD_SERVER)

    fun horizonModLabIndexUrl(build: String): String =
        "https://github.com/$ZERYTH_STORE_REPO/releases/download/horizon-mods-$build/index.json"

    fun horizonModLabAbi(): String = "arm64-v8a"

    private fun isLowerHex(text: String, length: Int): Boolean =
        text.length == length && text.all { it in '0'..'9' || it in 'a'..'f' }

    /**
     * `mods-<build>/index.json`: `{schema, build, mods: [...], failed: [...]}`.
     * Rows are accepted only when the engine's store client would load them
     * (starling_store.rs `Library::plain`: source/job/abi/file/library/identity).
     */
    fun parseModLabIndex(bytes: ByteArray, build: String): ModLabIndex {
        val json = JSONObject(bytes.decodeToString())
        if (json.optInt("schema", 0) != 1) error("Unsupported store index schema")
        if (json.optString("build") != build) error("Store index is for another build")
        val mods = mutableListOf<ModLabLibrary>()
        json.optJSONArray("mods")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optString("state") != "done") continue
                val source = r.optString("source").lowercase()
                val abi = r.optString("abi")
                val job = r.optString("job")
                val file = r.optString("file")
                val library = r.optString("library")
                val sha = r.optString("sha256").lowercase()
                val size = r.optLong("size", 0L)
                val identity = r.optString("identity")
                if (abi.isBlank() || !isLowerHex(source, 64) || !isLowerHex(sha, 64) || size <= 0L) continue
                if (job != "${source.take(32)}.$abi") continue
                if (file != "$job.so") continue
                if (!library.startsWith("lib") || !library.endsWith(".so")) continue
                if (identity.substringBefore(' ') != build) continue
                val members = mutableListOf<String>()
                r.optJSONArray("mods")?.let { arr ->
                    for (k in 0 until arr.length()) {
                        val member = arr.optString(k)
                        if (member.isNotBlank()) members += member
                    }
                }
                mods += ModLabLibrary(
                    id = r.optString("id"),
                    version = r.optString("version"),
                    source = source,
                    abi = abi,
                    job = job,
                    file = file,
                    library = library,
                    sha256 = sha,
                    size = size,
                    release = r.optString("release"),
                    identity = identity,
                    mods = members
                )
            }
        }
        val failed = mutableListOf<ModLabFailure>()
        json.optJSONArray("failed")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optString("state") != "failed") continue
                val source = r.optString("source").lowercase()
                val abi = r.optString("abi")
                val job = r.optString("job")
                val id = r.optString("id")
                if (source.isNotEmpty() || abi.isNotEmpty()) {
                    if (abi.isBlank() || !isLowerHex(source, 64)) continue
                    if (job != "${source.take(32)}.$abi") continue
                } else if (job.isBlank() && id.isBlank()) {
                    continue
                }
                failed += ModLabFailure(
                    job = job,
                    id = id,
                    source = source,
                    abi = abi,
                    error = r.optString("error"),
                    settled = r.optBoolean("settled", false)
                )
            }
        }
        return ModLabIndex(build, mods, failed)
    }

    private val modLabMemoryIndex = java.util.concurrent.ConcurrentHashMap<String, ModLabIndex>()

    private fun modLabIndexKey(backend: ModLabBackend, build: String, abi: String): String =
        "${backend.id}|$build|$abi"

    private fun modLabIndexCacheFile(filesDir: File, backend: ModLabBackend, build: String, abi: String): File =
        File(File(filesDir, "mod-browser"), "mod-lab-${backend.id}-$build-$abi.json")

    /** Last store index from memory or the on-disk cache (no network); null when none yet. */
    fun readCachedModLabIndex(filesDir: File, backend: ModLabBackend, build: String, abi: String): ModLabIndex? {
        val key = modLabIndexKey(backend, build, abi)
        modLabMemoryIndex[key]?.let { return it }
        val cache = modLabIndexCacheFile(filesDir, backend, build, abi)
        if (!cache.isFile) return null
        val parsed = runCatching { parseModLabIndex(cache.readBytes(), build) }.getOrNull() ?: return null
        modLabMemoryIndex[key] = parsed
        return parsed
    }

    /**
     * Fetches and parses the store index for (build, abi), caching bytes in
     * `mod-browser/` (the catalog's cache folder). On a network failure the last
     * cached index is returned when one exists, so Ready stays Ready; with no
     * cache at all the error is thrown and the UI shows Unknown.
     */
    fun fetchModLabIndex(
        filesDir: File,
        backend: ModLabBackend,
        build: String,
        abi: String,
        indexUrl: String = modLabIndexUrl(backend, build)
    ): ModLabIndex {
        val key = modLabIndexKey(backend, build, abi)
        return try {
            val bytes = fetchBytes(indexUrl, 32L * 1024 * 1024)
            val parsed = parseModLabIndex(bytes, build)
            modLabMemoryIndex[key] = parsed
            runCatching {
                val dir = File(filesDir, "mod-browser").apply { mkdirs() }
                val cache = modLabIndexCacheFile(filesDir, backend, build, abi)
                val part = File(dir, cache.name + ".part")
                part.writeBytes(bytes)
                if (!part.renameTo(cache)) {
                    part.copyTo(cache, overwrite = true)
                    part.delete()
                }
            }
            parsed
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            modLabMemoryIndex[key]?.let { return it }
            readCachedModLabIndex(filesDir, backend, build, abi)?.let { return it }
            throw e
        }
    }

    private const val MOD_LAB_PREFS = "mod_lab_jobs"

    private fun modLabJobKey(backendId: String, build: String, abi: String, sha256: String): String =
        "$backendId|$build|$abi|${sha256.lowercase()}"

    /** Persisted build job ids for (backend, build, abi): package SHA-256 -> job id. */
    fun modLabJobs(context: Context, backendId: String, build: String, abi: String): Map<String, String> {
        val prefix = "$backendId|$build|$abi|"
        val all = context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).all
        val out = mutableMapOf<String, String>()
        for ((key, value) in all) {
            if (key.startsWith(prefix) && value is String && value.isNotBlank()) {
                val sha = key.removePrefix(prefix)
                if (isLowerHex(sha, 64)) out[sha] = value
            }
        }
        return out
    }

    fun modLabJobId(context: Context, backendId: String, build: String, abi: String, sha256: String): String? {
        val sha = sha256.lowercase()
        if (!isLowerHex(sha, 64)) return null
        return context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE)
            .getString(modLabJobKey(backendId, build, abi, sha), null)
            ?.takeIf { it.isNotBlank() }
    }

    private fun saveModLabJob(
        context: Context,
        backendId: String,
        build: String,
        abi: String,
        sha256: String,
        jobId: String
    ) {
        val key = modLabJobKey(backendId, build, abi, sha256)
        context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, jobId)
            .putLong("$key.at", System.currentTimeMillis())
            .commit()
    }

    private fun modLabAutoInstallKey(backendId: String, build: String, abi: String, sha256: String): String =
        "auto|$backendId|$build|$abi|${sha256.lowercase()}"

    /** Marks a requested build whose compiled mod should be installed automatically when ready. */
    fun setModLabAutoInstall(
        context: Context,
        backendId: String,
        build: String,
        abi: String,
        sha256: String,
        pending: Boolean
    ) {
        val sha = sha256.lowercase()
        if (!isLowerHex(sha, 64)) return
        val editor = context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).edit()
        val key = modLabAutoInstallKey(backendId, build, abi, sha)
        if (pending) editor.putBoolean(key, true) else editor.remove(key)
        editor.commit()
    }

    /** Package SHA-256s of requested builds still waiting for automatic install. */
    fun modLabAutoInstall(context: Context, backendId: String, build: String, abi: String): Set<String> {
        val prefix = "auto|$backendId|$build|$abi|"
        val all = context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).all
        val out = mutableSetOf<String>()
        for ((key, value) in all) {
            if (key.startsWith(prefix) && value == true) {
                val sha = key.removePrefix(prefix)
                if (isLowerHex(sha, 64)) out += sha
            }
        }
        return out
    }

    /** Persisted request times for (backend, build, abi): package SHA-256 -> epoch milliseconds. */
    fun modLabJobTimes(context: Context, backendId: String, build: String, abi: String): Map<String, Long> {
        val prefix = "$backendId|$build|$abi|"
        val all = context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).all
        val out = mutableMapOf<String, Long>()
        for ((key, value) in all) {
            if (key.startsWith(prefix) && key.endsWith(".at") && value is Long) {
                val sha = key.removePrefix(prefix).removeSuffix(".at")
                if (isLowerHex(sha, 64)) out[sha] = value
            }
        }
        return out
    }

    private fun horizonSetKey(build: String, abi: String, job: String): String =
        "setjob|$build|$abi|$job"

    private fun saveHorizonSetRequest(
        context: Context,
        build: String,
        abi: String,
        job: String,
        members: List<HorizonPackage>
    ) {
        val arr = JSONArray()
        for (member in members) {
            arr.put(
                JSONObject()
                    .put("id", member.id)
                    .put("version", member.version)
                    .put("url", member.url)
                    .put("size", member.size)
                    .put("sha256", member.sha256.lowercase())
                    .put("local", member.localFile)
            )
        }
        context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE).edit()
            .putString(horizonSetKey(build, abi, job), arr.toString())
            .commit()
    }

    fun horizonSetRequestForJob(
        context: Context,
        build: String,
        abi: String,
        job: String
    ): List<HorizonPackage>? {
        val text = context.getSharedPreferences(MOD_LAB_PREFS, Context.MODE_PRIVATE)
            .getString(horizonSetKey(build, abi, job), null) ?: return null
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return null
        val out = mutableListOf<HorizonPackage>()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val id = row.optString("id")
            val url = row.optString("url")
            val local = row.optString("local")
            val hasLocal = local.isNotBlank() && File(local).isFile
            val sha = row.optString("sha256").lowercase()
            val size = row.optLong("size", 0L)
            if (id.isBlank() || (!url.startsWith("https://") && !hasLocal)) continue
            if (!isLowerHex(sha, 64) || size <= 0L) continue
            out += HorizonPackage(id, row.optString("version"), url, size, sha, if (hasLocal) local else "")
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * Requests a build of [file]'s package through [backend]'s Compile v2 worker:
     * downloads the package through [downloadVerified] (the install path's own
     * verification), POSTs its bytes to `/v2/mod?build=&abi=`, and persists the
     * returned job id in `mod_lab_jobs` before returning it.
     */
    fun requestModLabBuild(
        context: Context,
        backend: ModLabBackend,
        build: String,
        abi: String,
        file: RegistryFile
    ): String = requestLabBuild(context, backend, build, abi, file, "v2")

    /**
     * Requests a build of [file]'s package for the Horizon engine. API-only mods use
     * `/h2/mod`; when the package has mixin/module/bridge rows and other enabled mixin
     * mods are installed, all of them are submitted together to `/h2/mods` so their
     * patched game-function copies merge into one library.
     */
    fun requestHorizonModLabBuild(
        context: Context,
        build: String,
        abi: String,
        file: RegistryFile,
        projectId: String = "",
        registry: RegistryIndex? = null,
        gameHome: File? = null
    ): String {
        val dir = File(context.cacheDir, "mod-lab").apply { mkdirs() }
        val pkg = File(dir, "${file.sha256.lowercase()}.pkg")
        downloadVerified(file.url, file.size, file.sha256, pkg)
        val bytes = pkg.readBytes()
        val manifest = readZipEntry(pkg, "horizon-mod.toml") ?: ""
        pkg.delete()
        val target = HorizonPackage(
            projectId,
            file.version,
            file.url,
            file.size,
            file.sha256.lowercase()
        )
        return requestHorizonModLabBuildPackages(
            context, build, abi, target, bytes, manifest, registry, gameHome
        )
    }

    /**
     * Requests a Horizon Mod Lab build for a native `.hmod` imported from the device.
     * Its source stays in private staging so installation can unpack the original
     * package, and mixin builds still combine with enabled installed mixin mods.
     */
    fun requestHorizonImportedModBuild(
        context: Context,
        build: String,
        abi: String,
        imported: HorizonImportedMod,
        registry: RegistryIndex? = null,
        gameHome: File? = null
    ): String {
        val source = horizonImportedSourceFile(context, imported.sha256)
        if (!source.isFile) error("The imported mod file is missing")
        val bytes = source.readBytes()
        if (sha256OfBytes(bytes) != imported.sha256.lowercase()) {
            error("The imported mod file changed")
        }
        val manifest = readZipEntry(source, "horizon-mod.toml") ?: ""
        val target = HorizonPackage(
            imported.id,
            imported.version,
            "",
            bytes.size.toLong(),
            imported.sha256.lowercase(),
            localFile = source.absolutePath
        )
        return requestHorizonModLabBuildPackages(
            context, build, abi, target, bytes, manifest, registry, gameHome
        )
    }

    private fun requestHorizonModLabBuildPackages(
        context: Context,
        build: String,
        abi: String,
        target: HorizonPackage,
        targetBytes: ByteArray,
        manifest: String,
        registry: RegistryIndex?,
        gameHome: File?
    ): String {
        val backend = horizonModLabBackend()
        val dir = File(context.cacheDir, "mod-lab").apply { mkdirs() }
        val members = mutableListOf(target)
        if (target.id.isNotBlank() && registry != null && gameHome != null &&
            horizonManifestHasMixins(manifest)
        ) {
            val installedNow = listInstalledHorizonMods(gameHome)
            for (mod in installedNow) {
                if (!mod.nativeSource || !mod.enabled || mod.id == target.id) continue
                val manifestFile = File(mod.file, "horizon-mod.toml")
                val text = runCatching { manifestFile.readText() }.getOrNull() ?: continue
                if (!horizonManifestHasMixins(text)) continue
                val pkg = horizonInstalledSourcePackage(context, registry, mod.id, mod.version)
                    ?: continue
                if (members.none { it.sha256 == pkg.sha256 || it.id == pkg.id }) {
                    members += pkg
                }
            }
        }
        if (members.size >= 2) {
            val sorted = members.sortedBy { it.sha256 }
            val out = java.io.ByteArrayOutputStream()
            for (member in sorted) {
                val body = if (member.sha256 == target.sha256) targetBytes else {
                    horizonPackageBytes(member, dir)
                }
                out.write(
                    byteArrayOf(
                        (body.size ushr 24).toByte(),
                        ((body.size ushr 16) and 0xff).toByte(),
                        ((body.size ushr 8) and 0xff).toByte(),
                        (body.size and 0xff).toByte()
                    )
                )
                out.write(body)
            }
            val jobId = postHorizonModSetBuild(backend, build, abi, out.toByteArray())
            for (member in members) {
                saveModLabJob(context, backend.id, build, abi, member.sha256, jobId)
            }
            saveHorizonSetRequest(context, build, abi, jobId, members)
            return jobId
        }
        val jobId = postModLabBuild(backend, build, abi, targetBytes, "h2")
        saveModLabJob(context, backend.id, build, abi, target.sha256, jobId)
        return jobId
    }

    /** Find the original package for an enabled installed native mixin mod (local or catalog). */
    private fun horizonInstalledSourcePackage(
        context: Context,
        registry: RegistryIndex,
        id: String,
        version: String
    ): HorizonPackage? {
        val imported = horizonImportedMods(context).values.firstOrNull {
            it.id == id && it.version == version &&
                horizonImportedSourceFile(context, it.sha256).isFile
        }
        if (imported != null) {
            val source = horizonImportedSourceFile(context, imported.sha256)
            return HorizonPackage(
                imported.id,
                imported.version,
                "",
                source.length(),
                imported.sha256,
                localFile = source.absolutePath
            )
        }
        val project = registry.projects.firstOrNull { it.id == id } ?: return null
        val file = project.versions.firstOrNull { it.version == version } ?: return null
        return HorizonPackage(
            id,
            file.version,
            file.url,
            file.size,
            file.sha256.lowercase()
        )
    }

    private fun horizonPackageBytes(pkg: HorizonPackage, dir: File): ByteArray {
        if (pkg.localFile.isNotBlank()) {
            val local = File(pkg.localFile)
            if (!local.isFile) error("Mod package ${pkg.id} is missing")
            if (pkg.size > 0 && local.length() != pkg.size) error("Mod package ${pkg.id} changed")
            val bytes = local.readBytes()
            if (sha256OfBytes(bytes) != pkg.sha256.lowercase()) error("Mod package ${pkg.id} changed")
            return bytes
        }
        val depPkg = File(dir, "${pkg.sha256.lowercase()}.pkg")
        try {
            downloadVerified(pkg.url, pkg.size, pkg.sha256, depPkg)
            return depPkg.readBytes()
        } finally {
            runCatching { depPkg.delete() }
        }
    }

    private fun postHorizonModSetBuild(
        backend: ModLabBackend,
        build: String,
        abi: String,
        packageBytes: ByteArray
    ): String {
        val buildParam = java.net.URLEncoder.encode(build, "UTF-8")
        val abiParam = java.net.URLEncoder.encode(abi, "UTF-8")
        val conn = (URL("${backend.workerBaseUrl}/h2/mods?build=$buildParam&abi=$abiParam")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZerythLauncher")
            setRequestProperty("Content-Type", "application/octet-stream")
            setFixedLengthStreamingMode(packageBytes.size)
        }
        conn.outputStream.use { it.write(packageBytes) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.use { it.readBytes() }
            ?.decodeToString()
            ?: ""
        conn.disconnect()
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code !in 200..299) {
            val message = json?.optString("error")?.takeIf { it.isNotBlank() }
            error(message ?: "HTTP $code from build server")
        }
        return json?.optString("job")?.takeIf { it.isNotBlank() }
            ?: error("Build server returned no job id")
    }

    private fun requestLabBuild(
        context: Context,
        backend: ModLabBackend,
        build: String,
        abi: String,
        file: RegistryFile,
        route: String
    ): String {
        val dir = File(context.cacheDir, "mod-lab").apply { mkdirs() }
        val pkg = File(dir, "${file.sha256.lowercase()}.pkg")
        downloadVerified(file.url, file.size, file.sha256, pkg)
        val bytes = try {
            pkg.readBytes()
        } finally {
            runCatching { pkg.delete() }
        }
        val jobId = postModLabBuild(backend, build, abi, bytes, route)
        saveModLabJob(context, backend.id, build, abi, file.sha256, jobId)
        return jobId
    }

    private fun postModLabBuild(
        backend: ModLabBackend,
        build: String,
        abi: String,
        packageBytes: ByteArray,
        route: String = "v2"
    ): String {
        val buildParam = java.net.URLEncoder.encode(build, "UTF-8")
        val abiParam = java.net.URLEncoder.encode(abi, "UTF-8")
        val conn = (URL("${backend.workerBaseUrl}/$route/mod?build=$buildParam&abi=$abiParam")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZerythLauncher")
            setRequestProperty("Content-Type", "application/octet-stream")
            setFixedLengthStreamingMode(packageBytes.size)
        }
        conn.outputStream.use { it.write(packageBytes) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.use { it.readBytes() }
            ?.decodeToString()
            ?: ""
        conn.disconnect()
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code !in 200..299) {
            val message = json?.optString("error")?.takeIf { it.isNotBlank() }
            error(message ?: "HTTP $code from build server")
        }
        return json?.optString("job")?.takeIf { it.isNotBlank() }
            ?: error("Build server returned no job id")
    }

    /** `GET /<route>/mod/<build>/<job>`: queued/building/done/failed with the raw error when failed. */
    fun pollModLabJob(backend: ModLabBackend, build: String, jobId: String, route: String = "v2"): ModLabJobState {
        val jobParam = java.net.URLEncoder.encode(jobId, "UTF-8")
        val json = JSONObject(
            fetchBytes("${backend.workerBaseUrl}/$route/mod/$build/$jobParam", 1024L * 1024).decodeToString()
        )
        val state = json.optString("state").ifBlank { error("No job state in response") }
        return ModLabJobState(
            jobId = jobId,
            state = state,
            error = json.optString("error").takeIf { it.isNotBlank() },
            settled = json.optBoolean("settled", false),
            ahead = if (json.has("ahead")) json.optInt("ahead") else null,
            seconds = if (json.has("seconds")) json.optLong("seconds") else null,
            at = if (json.has("at")) json.optLong("at") else null
        )
    }

    /**
     * Status of [file] for build [abi], in order:
     * 1. store index has a done library for the package SHA-256 -> Ready;
     * 2. store index lists it failed (by source+abi, or unplayable by mod id) -> Broken;
     * 3. a persisted job: queued/building -> Building, failed -> Broken,
     *    done -> Building(state="done") while the store index lags
     *    (Ready is picked up by step 1 once the index has the row);
     * 4. no job and a loaded index -> NotBuilt;
     * 5. no index at all (offline, never cached) -> Unknown.
     */
    fun resolveModLabStatus(
        index: ModLabIndex?,
        projectId: String,
        file: RegistryFile,
        abi: String,
        jobId: String?,
        jobState: ModLabJobState?
    ): ModLabStatus {
        val source = file.sha256.lowercase()
        if (index != null) {
            // A set/dependency job has its own library row (keyed by the job, not by
            // this member's package source), so it must win over an older single row.
            if (jobId != null) {
                index.readyForJob(jobId, abi)?.let { return ModLabStatus.Ready(it) }
            }
            index.readyFor(source, abi)?.let { return ModLabStatus.Ready(it) }
            index.failureFor(projectId, source, abi)?.let {
                // Only a settled failure is final. A non-settled row is a
                // transient/lost job the user can still retry or that may
                // already be building again; never turn it into Broken here.
                if (it.settled) {
                    return ModLabStatus.Broken(
                        jobId = it.job,
                        state = "failed",
                        error = it.error.takeIf { e -> e.isNotBlank() },
                        settled = true
                    )
                }
            }
            if (jobId != null) {
                index.failureForJob(jobId)?.let {
                    return ModLabStatus.Broken(
                        jobId = it.job,
                        state = "failed",
                        error = it.error.takeIf { e -> e.isNotBlank() },
                        settled = it.settled
                    )
                }
            }
        }
        if (jobId == null) {
            return if (index == null) ModLabStatus.Unknown() else ModLabStatus.NotBuilt
        }
        if (jobState == null) {
            return if (index == null) ModLabStatus.Unknown() else ModLabStatus.Building(jobId)
        }
        return when (jobState.state) {
            // The worker's `failed` with settled=false and no `at` is not a verdict: it is
            // also what a just-uploaded request looks like while GitHub's release download
            // is still propagating (or a job that may be asked again). A published failure
            // (`settled` or a `.failed.json` timestamp `at`) is final immediately.
            "failed" -> if (jobState.settled || jobState.at != null) {
                ModLabStatus.Broken(jobId, "failed", jobState.error, true)
            } else {
                ModLabStatus.Building(jobId, "queued", jobState.ahead, jobState.seconds)
            }
            "done" -> ModLabStatus.Building(jobId, "done", jobState.ahead, jobState.seconds)
            "queued", "building" -> ModLabStatus.Building(jobId, jobState.state, jobState.ahead, jobState.seconds)
            else -> ModLabStatus.Unknown(jobState.state.takeIf { it.isNotBlank() })
        }
    }

    // ------------------------------------------------------ Horizon catalog
    // https://horizon-rust.github.io/horizon-mods/index.json (schema 1):
    // projects with `kind` (native-mod/mod/shader/shaderpack/resourcepack/
    // datapack/modpack), `versions` newest-first ({version, file:{url, size,
    // sha256}}) and `revoked` ([{id, sha256?, reason}]). Parsed into the same
    // RegistryIndex/RegistryProject/RegistryFile shapes the store UI uses.

    private const val HORIZON_CATALOG_BASE = "https://horizon-rust.github.io/horizon-mods/"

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

    fun parseHorizonCatalog(bytes: ByteArray): RegistryIndex {
        val json = JSONObject(bytes.decodeToString())
        val projects = mutableListOf<RegistryProject>()
        val slots = mutableSetOf<String>()
        val arr = json.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optString("id")
            if (id.isBlank() || !slots.add(id)) continue
            val versions = mutableListOf<RegistryFile>()
            val entries = p.optJSONArray("versions") ?: JSONArray()
            for (j in 0 until entries.length()) {
                val v = entries.optJSONObject(j) ?: continue
                val f = v.optJSONObject("file") ?: continue
                val url = f.optString("url")
                val sha = f.optString("sha256").lowercase()
                val size = f.optLong("size", 0L)
                if (!url.startsWith("https://") || !isLowerHex(sha, 64) || size <= 0L) continue
                versions += RegistryFile(v.optString("version"), url, size, sha)
            }
            if (versions.isEmpty()) continue
            fun texts(key: String): List<String> {
                val a = p.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).mapNotNull { k ->
                    a.optString(k).takeIf { s -> s.isNotBlank() }
                }
            }
            val screenshots = mutableListOf<String>()
            p.optJSONArray("screenshots")?.let { shots ->
                for (k in 0 until shots.length()) {
                    val obj = shots.optJSONObject(k)
                    val path = if (obj != null) obj.optString("path") else shots.optString(k)
                    if (path.isBlank()) continue
                    val resolved = horizonAbsolutize(path)
                    if (resolved.isNotBlank()) screenshots += resolved
                }
            }
            val source = p.optString("source").takeIf { it.startsWith("https://") } ?: ""
            val icon = p.optString("icon")
                .takeIf { it.isNotBlank() }
                ?.let { horizonAbsolutize(it) }
                ?.takeIf { it.isNotBlank() }
            projects += RegistryProject(
                id = id,
                kind = p.optString("kind"),
                name = p.optString("name").ifBlank { id },
                summary = p.optString("summary"),
                icon = icon,
                latest = versions.first(),
                versions = versions,
                description = p.optString("description"),
                authors = texts("authors"),
                license = p.optString("license"),
                source = source,
                screenshots = screenshots
            )
        }
        val revokedShas = mutableSetOf<String>()
        val revokedIds = mutableSetOf<String>()
        val revoked = json.optJSONArray("revoked") ?: JSONArray()
        for (i in 0 until revoked.length()) {
            val r = revoked.optJSONObject(i) ?: continue
            val sha = r.optString("sha256").takeIf { it.isNotBlank() }
            if (sha != null) {
                // Revoking an artifact revokes by checksum, not by project id.
                revokedShas += sha.lowercase()
            } else {
                r.optString("id").takeIf { it.isNotBlank() }?.let { revokedIds += it }
            }
        }
        return RegistryIndex(projects, revokedShas, revokedIds)
    }

    /** On-disk cache for the Horizon catalog bytes (the UI mirrors the network fetch here). */
    fun horizonCatalogCacheFile(filesDir: File): File =
        File(File(filesDir, "mod-browser"), "horizon-index.json")

    // --------------------------------------------------- Horizon native mods
    // The Horizon engine reads, from its `--game-dir` (gameHome):
    // - native-mods.json  {"libraries":[{"file":"lib<id>.so","sha256":"<hex>",
    //   "kind":"mod","mod":"<id>","identity":"<build> <id> <version> <rustc>"}]}
    // - lib<id>.so beside it;
    // - horizon-native-mods/<id>/ (the unpacked .hmod source package);
    // - horizon-mods/*.hmod (content/wasm mods);
    // - horizon-mods.txt (`mod.<id>:true|false`; native mods on unless false,
    //   content mods off unless true).

    /**
     * True when a Horizon/Starling manifest declares native Rust code (`[native]` or a
     * `[native.*]`/`[[native.*]]` table). Content `.hmod` packages have no native table.
     */
    fun horizonManifestIsNative(manifestText: String): Boolean =
        Regex("""(?m)^\s*(?:\[native\]|\[\[?native\.[A-Za-z0-9_-]+\]\]?)\s*(?:#.*)?$""")
            .containsMatchIn(manifestText)

    /** True when a `.hmod` is a native source package (not a content/wasm mod). */
    fun horizonHmodIsNative(file: File): Boolean =
        readZipEntry(file, "horizon-mod.toml")?.let { horizonManifestIsNative(it) } ?: false

    private fun isSafeRelativePath(name: String): Boolean =
        name.isNotBlank() &&
            !name.startsWith("/") &&
            !name.startsWith("\\") &&
            !name.contains("..") &&
            !name.contains("\\") &&
            !name.contains(":")

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256OfBytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun horizonImportDir(context: Context): File =
        File(context.filesDir, HORIZON_IMPORT_DIR).apply { mkdirs() }

    private fun horizonImportedSourceFile(context: Context, sha256: String): File =
        File(horizonImportDir(context), "${sha256.lowercase()}.hmod")

    private fun saveHorizonImportedMod(context: Context, record: RustContentStore.HorizonImportedMod) {
        val json = JSONObject()
            .put("id", record.id)
            .put("name", record.name)
            .put("version", record.version)
            .put("fileName", record.fileName)
            .put("installed", record.installed)
        context.getSharedPreferences(HORIZON_IMPORT_PREFS, Context.MODE_PRIVATE).edit()
            .putString(record.sha256.lowercase(), json.toString())
            .commit()
    }

    /** Imported Horizon native mods, keyed by staging SHA-256. */
    fun horizonImportedMods(context: Context): Map<String, HorizonImportedMod> {
        val prefs = context.getSharedPreferences(HORIZON_IMPORT_PREFS, Context.MODE_PRIVATE)
        val out = linkedMapOf<String, HorizonImportedMod>()
        for ((key, value) in prefs.all) {
            if (value !is String || !isLowerHex(key, 64)) continue
            val row = runCatching { JSONObject(value) }.getOrNull() ?: continue
            val id = row.optString("id").takeIf { isSafeRelativePath(it) } ?: continue
            val name = row.optString("name").ifBlank { id }
            val version = row.optString("version")
            val fileName = row.optString("fileName").ifBlank { "$id.hmod" }
            out[key] = HorizonImportedMod(
                sha256 = key,
                id = id,
                name = name,
                version = version,
                fileName = fileName,
                installed = row.optBoolean("installed", false)
            )
        }
        return out
    }

    /**
     * Moves a user-imported Horizon `.hmod` into private staging when it is a native
     * source package; returns null for content/wasm `.hmod` packages (which stay in
     * `horizon-mods/` and are loaded by the engine directly).
     */
    fun stageHorizonImportedMod(context: Context, source: File): HorizonImportedMod? {
        if (!source.isFile || !horizonHmodIsNative(source)) return null
        val sha256 = sha256OfFile(source)
        val fields = parseModManifest(source).first
        val id = fields.first.takeIf { it.isNotBlank() && isSafeRelativePath(it) }
            ?: error("The mod package has no valid id")
        val name = fields.second.ifBlank { id }
        val version = fields.third
        if (version.isBlank()) error("The mod package has no version")
        val dest = horizonImportedSourceFile(context, sha256)
        if (source.canonicalFile != dest.canonicalFile) {
            run {
                val part = File(dest.parentFile, "${dest.name}.part")
                try {
                    source.copyTo(part, overwrite = true)
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, overwrite = true)
                        part.delete()
                    }
                } catch (e: Exception) {
                    runCatching { part.delete() }
                    throw e
                }
            }
            // The engine would try to load a native source package placed in horizon-mods;
            // only remove the copy after the staged file is safely in place.
            runCatching { source.delete() }
        }
        val record = HorizonImportedMod(
            sha256 = sha256,
            id = id,
            name = name,
            version = version,
            fileName = source.name,
            installed = false
        )
        saveHorizonImportedMod(context, record)
        return record
    }

    /**
     * Moves native `.hmod` files left in `horizon-mods/` by older imports into private
     * staging, so an already-imported native mod starts compiling after updating too.
     */
    fun migrateHorizonNativeImports(context: Context, gameHome: File): List<HorizonImportedMod> {
        val dir = File(gameHome, HORIZON_MODS_DIR)
        if (!dir.isDirectory) return emptyList()
        val out = mutableListOf<HorizonImportedMod>()
        dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() == "hmod" }
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { file ->
                runCatching { stageHorizonImportedMod(context, file) }
                    .getOrNull()
                    ?.let { out += it }
            }
        return out
    }

    fun markHorizonImportedModInstalled(context: Context, sha256: String) {
        val existing = horizonImportedMods(context)[sha256.lowercase()] ?: return
        saveHorizonImportedMod(context, existing.copy(installed = true))
    }

    fun removeHorizonImportedMod(context: Context, sha256: String) {
        val sha = sha256.lowercase()
        context.getSharedPreferences(HORIZON_IMPORT_PREFS, Context.MODE_PRIVATE).edit()
            .remove(sha)
            .commit()
        runCatching { horizonImportedSourceFile(context, sha).delete() }
    }

    /** Last cached Horizon catalog (no network), for local import builds that need mixin siblings. */
    fun cachedHorizonCatalogRegistry(context: Context): RegistryIndex? = runCatching {
        val cache = horizonCatalogCacheFile(context.filesDir)
        if (cache.isFile) parseHorizonCatalog(cache.readBytes()) else null
    }.getOrNull()

    /**
     * Installs a compiled Horizon native [library] for [build]: one library dylib,
     * its `.hmod` source package (or every member package of a set / dependency
     * library), the `native-mods.json` row and enabled entries in `horizon-mods.txt`.
     */
    fun installHorizonNativeMod(
        context: Context,
        gameHome: File,
        build: String,
        library: ModLabLibrary,
        hmodUrl: String,
        hmodSize: Long,
        hmodSha256: String
    ) {
        installHorizonNativeModBundle(
            context, gameHome, build, library,
            listOf(HorizonPackage(library.id, library.version, hmodUrl, hmodSize, hmodSha256))
        )
    }

    fun installHorizonNativeModBundle(
        context: Context,
        gameHome: File,
        build: String,
        library: ModLabLibrary,
        packages: List<HorizonPackage>
    ) {
        if (!isSafeRelativePath(library.id)) throw IllegalArgumentException("Unsafe mod id")
        if (!isSafeRelativePath(library.library)) throw IllegalArgumentException("Unsafe library name")
        if (packages.isEmpty()) throw IllegalArgumentException("No mod packages to install")
        val memberIds = packages.map { it.id }
        if (memberIds.distinct().size != memberIds.size) throw IllegalArgumentException("Duplicate mod package")
        for (pkgInfo in packages) {
            if (!isSafeRelativePath(pkgInfo.id)) throw IllegalArgumentException("Unsafe mod id")
        }
        val dir = File(context.cacheDir, "mod-lab").apply { mkdirs() }
        val libTmp = File(dir, "${library.sha256.lowercase()}.so")
        val libUrl = "https://github.com/$ZERYTH_STORE_REPO/releases/download/horizon-mods-$build/${library.file}"
        downloadVerified(libUrl, library.size, library.sha256, libTmp)
        val pkgFiles = mutableListOf<Pair<HorizonPackage, File>>()
        try {
            for (pkgInfo in packages) {
                val pkgName = pkgInfo.sha256.lowercase().ifBlank { pkgInfo.id }
                val depPkg = File(dir, "$pkgName.hmod")
                if (pkgInfo.localFile.isNotBlank()) {
                    val local = File(pkgInfo.localFile)
                    if (!local.isFile) error("The imported mod package is missing")
                    if (pkgInfo.size > 0 && local.length() != pkgInfo.size) {
                        error("The imported mod package changed")
                    }
                    if (sha256OfFile(local) != pkgInfo.sha256.lowercase()) {
                        error("The imported mod package changed")
                    }
                    local.copyTo(depPkg, overwrite = true)
                } else {
                    downloadVerified(pkgInfo.url, pkgInfo.size, pkgInfo.sha256, depPkg)
                }
                pkgFiles += pkgInfo to depPkg
            }
            gameHome.mkdirs()
            val libDest = File(gameHome, library.library)
            val libPart = File(gameHome, library.library + ".tmp")
            libTmp.copyTo(libPart, overwrite = true)
            if (!libPart.renameTo(libDest)) {
                libPart.copyTo(libDest, overwrite = true)
                libPart.delete()
            }
            for ((pkgInfo, pkgFile) in pkgFiles) {
                val targetRoot = File(File(gameHome, HORIZON_NATIVE_MODS_DIR), pkgInfo.id)
                if (targetRoot.exists()) targetRoot.deleteRecursively()
                targetRoot.mkdirs()
                try {
                    unpackHorizonZip(pkgFile, targetRoot)
                } catch (e: Exception) {
                    runCatching { targetRoot.deleteRecursively() }
                    throw e
                }
            }
            // native-mods.json: replace this library and any old member libraries (no duplicates).
            val recordFile = File(gameHome, HORIZON_NATIVE_RECORD)
            val root = if (recordFile.isFile) {
                runCatching { JSONObject(recordFile.readText()) }.getOrNull() ?: JSONObject()
            } else {
                JSONObject()
            }
            val old = root.optJSONArray("libraries") ?: JSONArray()
            val droppedFiles = mutableListOf<String>()
            val libraries = JSONArray()
            for (i in 0 until old.length()) {
                val row = old.optJSONObject(i) ?: continue
                val rowMod = row.optString("mod")
                val rowMods = mutableListOf<String>()
                row.optJSONArray("mods")?.let { arr ->
                    for (k in 0 until arr.length()) rowMods += arr.optString(k)
                }
                val drop = rowMod == library.id || rowMod in memberIds ||
                    rowMods.any { it in memberIds } || memberIds.any { it == rowMod }
                if (drop) {
                    val oldFile = row.optString("file")
                    if (oldFile.isNotBlank() && oldFile != library.library) droppedFiles += oldFile
                } else {
                    libraries.put(row)
                }
            }
            val newRow = JSONObject()
                .put("file", library.library)
                .put("sha256", library.sha256)
                .put("kind", "mod")
                .put("mod", library.id)
                .put("identity", library.identity)
            if (packages.size > 1) {
                val modsArr = JSONArray()
                for (id in memberIds.sorted()) modsArr.put(id)
                newRow.put("mods", modsArr)
            }
            libraries.put(newRow)
            root.put("libraries", libraries)
            val recordPart = File(gameHome, "$HORIZON_NATIVE_RECORD.tmp")
            recordPart.writeText(root.toString(2))
            if (!recordPart.renameTo(recordFile)) {
                recordPart.copyTo(recordFile, overwrite = true)
                recordPart.delete()
            }
            for (oldFile in droppedFiles) {
                if (!isSafeRelativePath(oldFile)) continue
                runCatching { File(gameHome, oldFile).takeIf { it.isFile }?.delete() }
            }
            // horizon-mods.txt: enable every installed mod id, replacing false.
            val listFile = File(gameHome, HORIZON_MOD_LIST_FILE)
            val original = if (listFile.isFile) {
                runCatching { listFile.readLines() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val enabled = memberIds.toSet()
            val handled = enabled.flatMap { listOf("mod.$it:true", "mod.$it:false") }.toSet()
            val resultLines = mutableListOf<String>()
            val seenEnabled = mutableSetOf<String>()
            for (line in original) {
                val trimmed = line.trim()
                if (trimmed in handled) {
                    val id = trimmed.removePrefix("mod.").substringBefore(':')
                    if (seenEnabled.add(id)) resultLines += "mod.$id:true"
                } else {
                    resultLines += line
                }
            }
            for (id in memberIds) {
                if (seenEnabled.add(id)) resultLines += "mod.$id:true"
            }
            listFile.writeText(resultLines.joinToString("\n") + "\n")
        } finally {
            runCatching { libTmp.delete() }
            for ((_, file) in pkgFiles) runCatching { file.delete() }
        }
    }

    private fun unpackHorizonZip(pkg: File, targetRoot: File) {
        val rootPath = targetRoot.canonicalPath + File.separator
        ZipFile(pkg).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                if (!isSafeRelativePath(name)) {
                    throw IllegalArgumentException("Unsafe path in mod package: $name")
                }
                val out = File(targetRoot, name)
                if (!out.canonicalPath.startsWith(rootPath)) {
                    throw IllegalArgumentException("Unsafe path in mod package: $name")
                }
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }

    private fun readZipEntry(file: File, name: String): String? = runCatching {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(name)
            if (entry == null) null else zip.getInputStream(entry).readBytes().decodeToString()
        }
    }.getOrNull()

    fun horizonManifestHasMixins(manifestText: String): Boolean =
        Regex("""(?m)^\s*\[\[native\.(?:mixin|module|bridge)\]\]""").containsMatchIn(manifestText)

    /**
     * Source packages needed alongside [library]: the members stored for a mixin set, or
     * the requested package plus the native-mod dependencies its library's `mods` row
     * lists. Dependencies pick the catalog package matching a built store row when one is
     * known, else the catalog's latest version.
     */
    fun horizonNativeInstallPackages(
        context: Context,
        build: String,
        abi: String,
        library: ModLabLibrary,
        registry: RegistryIndex,
        projectId: String,
        file: RegistryFile,
        index: ModLabIndex? = null
    ): List<HorizonPackage> {
        if (library.id == "mixins") {
            return horizonSetRequestForJob(context, build, abi, library.job)
                ?: error("This set build has no local package record; compile it again")
        }
        val target = HorizonPackage(
            projectId,
            file.version,
            file.url,
            file.size,
            file.sha256.lowercase()
        )
        val memberIds = library.mods.distinct()
        if (memberIds.size <= 1) return listOf(target)
        val out = mutableListOf(target)
        val seen = mutableSetOf(projectId)
        for (depId in memberIds) {
            if (!seen.add(depId)) continue
            val depProject = registry.projects.firstOrNull { it.id == depId }
                ?: error("Dependency $depId is not in the Horizon catalog")
            val builtSources = index?.mods
                ?.filter { it.id == depId }
                ?.map { it.source }
                ?.toSet()
                .orEmpty()
            val depFile = depProject.versions.firstOrNull {
                it.sha256.lowercase() in builtSources
            } ?: depProject.latest ?: error("Dependency $depId has no downloadable file")
            out += HorizonPackage(
                depId,
                depFile.version,
                depFile.url,
                depFile.size,
                depFile.sha256.lowercase()
            )
        }
        return out
    }

    /**
     * Source packages needed to install a compiled imported native mod: the local staged
     * `.hmod` itself plus any native dependencies recorded on the library row.
     */
    private fun horizonImportedInstallPackages(
        context: Context,
        build: String,
        abi: String,
        library: ModLabLibrary,
        imported: HorizonImportedMod,
        registry: RegistryIndex?,
        index: ModLabIndex?
    ): List<HorizonPackage> {
        if (library.id == "mixins") {
            return horizonSetRequestForJob(context, build, abi, library.job)
                ?: error("This set build has no local package record; compile it again")
        }
        val source = horizonImportedSourceFile(context, imported.sha256)
        if (!source.isFile) error("The imported mod package is missing")
        val target = HorizonPackage(
            imported.id,
            imported.version,
            "",
            source.length(),
            imported.sha256.lowercase(),
            localFile = source.absolutePath
        )
        val memberIds = library.mods.distinct()
        if (memberIds.size <= 1) return listOf(target)
        val effectiveRegistry = registry ?: runCatching {
            val cache = horizonCatalogCacheFile(context.filesDir)
            if (cache.isFile) parseHorizonCatalog(cache.readBytes()) else null
        }.getOrNull() ?: runCatching {
            parseHorizonCatalog(fetchBytes(HORIZON_CATALOG_URL, 32L * 1024 * 1024))
        }.getOrNull()
        val out = mutableListOf(target)
        val seen = mutableSetOf(imported.id)
        for (depId in memberIds) {
            if (!seen.add(depId)) continue
            val pkg = horizonDependencyPackage(context, effectiveRegistry, index, depId)
                ?: error("Dependency $depId is not available; compile it again")
            out += pkg
        }
        return out
    }

    private fun horizonDependencyPackage(
        context: Context,
        registry: RegistryIndex?,
        index: ModLabIndex?,
        depId: String
    ): HorizonPackage? {
        val builtSources = index?.mods
            ?.filter { it.id == depId }
            ?.map { it.source }
            ?.toSet()
            .orEmpty()
        val imports = horizonImportedMods(context).values.filter {
            it.id == depId && horizonImportedSourceFile(context, it.sha256).isFile
        }
        val local = imports.firstOrNull { it.sha256 in builtSources } ?: imports.firstOrNull()
        if (local != null) {
            val source = horizonImportedSourceFile(context, local.sha256)
            return HorizonPackage(
                local.id,
                local.version,
                "",
                source.length(),
                local.sha256,
                localFile = source.absolutePath
            )
        }
        val project = registry?.projects?.firstOrNull { it.id == depId } ?: return null
        val file = project.versions.firstOrNull { it.sha256.lowercase() in builtSources }
            ?: project.latest ?: return null
        return HorizonPackage(
            depId,
            file.version,
            file.url,
            file.size,
            file.sha256.lowercase()
        )
    }

    /** Installs a compiled imported native mod and marks its staged record installed. */
    fun installHorizonImportedNativeMod(
        context: Context,
        gameHome: File,
        build: String,
        abi: String,
        library: ModLabLibrary,
        imported: HorizonImportedMod,
        registry: RegistryIndex?,
        index: ModLabIndex?
    ) {
        val packages = horizonImportedInstallPackages(
            context, build, abi, library, imported, registry, index
        )
        installHorizonNativeModBundle(context, gameHome, build, library, packages)
        markHorizonImportedModInstalled(context, imported.sha256)
    }

    private fun horizonModListStates(gameHome: File): Map<String, Boolean> {
        val file = File(gameHome, HORIZON_MOD_LIST_FILE)
        if (!file.isFile) return emptyMap()
        val states = mutableMapOf<String, Boolean>()
        runCatching { file.readLines() }.getOrDefault(emptyList()).forEach { line ->
            val m = Regex("""^mod\.([^:\s]+):(true|false)$""").find(line.trim()) ?: return@forEach
            states[m.groupValues[1]] = m.groupValues[2] == "true"
        }
        return states
    }

    private fun horizonTomlField(text: String, key: String): String? =
        Regex("""(?m)^\s*$key\s*=\s*["']([^"']+)["']""").find(text)?.groupValues?.get(1)

    /**
     * The Horizon engine's `--game-dir` for [version], if it is a Horizon
     * version: the same resolution the catalog store uses
     * (`RustEngineLauncher.resolveEngineHome` over the version's game dir), so
     * catalog installs and the Installed viewer always read the directory the
     * engine actually launches with. Null for Starling versions.
     */
    fun horizonEngineHomeFor(version: android.zeryth.launcher.game.version.installed.Version): File? {
        val config = version.getVersionConfig()
        val kind = config.effectiveRustEngineKind(
            if (config.rustEngine && config.rustEngineKind == null) {
                version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
            } else {
                null
            }
        )
        if (kind != android.zeryth.launcher.game.rustengine.RustEngineKind.HORIZON) return null
        return RustEngineLauncher.resolveEngineHome(version.getGameDir(), version.getVersionPath())
    }

    /**
     * Installed Horizon mods for the manager's "Installed" marks: content mods
     * from `horizon-mods/<id>.hmod` and native mods from
     * `horizon-native-mods/<id>/horizon-mod.toml` directories.
     *
     * The folder scans are best-effort (a user can drop files in by hand), so
     * catalog-installed native mods are also seeded from `native-mods.json`
     * when their unpacked package folder is missing or unreadable — the engine
     * still refuses to start without it, but the viewer can then uninstall it
     * fully instead of stranding it.
     */
    fun listInstalledHorizonMods(gameHome: File): List<InstalledRustMod> {
        val states = horizonModListStates(gameHome)
        val content = mutableListOf<InstalledRustMod>()
        val contentDir = File(gameHome, HORIZON_MODS_DIR)
        if (contentDir.isDirectory) {
            contentDir.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() == "hmod" }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { file ->
                    val parsed = parseModManifest(file)
                    val (id, name, version) = parsed.first
                    val metadata = loadInstalledModMetadata(gameHome, id)
                    content += InstalledRustMod(
                        file = file,
                        id = id,
                        name = name,
                        version = version,
                        nativeSource = false,
                        enabled = states[id] == true,
                        iconBytes = readPackIconBytes(file) ?: metadata?.iconBytes,
                        metadata = metadata
                    )
                }
        }
        val native = mutableListOf<InstalledRustMod>()
        val nativeDir = File(gameHome, HORIZON_NATIVE_MODS_DIR)
        if (nativeDir.isDirectory) {
            nativeDir.listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { dir ->
                    val manifest = File(dir, "horizon-mod.toml")
                    if (!manifest.isFile) return@forEach
                    val text = runCatching { manifest.readText() }.getOrDefault("")
                    val id = horizonTomlField(text, "id")?.takeIf { it.isNotBlank() } ?: dir.name
                    val name = horizonTomlField(text, "name")?.takeIf { it.isNotBlank() } ?: id
                    val version = horizonTomlField(text, "version") ?: ""
                    val metadata = loadInstalledModMetadata(gameHome, id)
                    val icon = File(dir, "icon.png").takeIf { it.isFile }?.let { file ->
                        runCatching { file.readBytes() }.getOrNull()?.takeIf { it.size in 1..512 * 1024 }
                    } ?: metadata?.iconBytes
                    native += InstalledRustMod(
                        file = dir,
                        id = id,
                        name = name,
                        version = version,
                        nativeSource = true,
                        enabled = states[id] != false,
                        iconBytes = icon,
                        metadata = metadata
                    )
                }
        }
        // Seed catalog-installed natives whose package folder is missing or
        // unreadable from the build record the engine itself loads, so they
        // stay visible and removable instead of vanishing from the viewer
        // while still (unstartably) installed.
        val recordFile = File(gameHome, HORIZON_NATIVE_RECORD)
        if (recordFile.isFile) {
            val knownIds = native.map { it.id }.toSet()
            val root = runCatching { JSONObject(recordFile.readText()) }.getOrNull()
            val libraries = root?.optJSONArray("libraries")
            if (libraries != null) {
                for (i in 0 until libraries.length()) {
                    val row = libraries.optJSONObject(i) ?: continue
                    val id = row.optString("mod").takeIf { it.isNotBlank() } ?: continue
                    if (id in knownIds) continue
                    val identity = row.optString("identity")
                    val version = identity.split("\\s+".toRegex())
                        .getOrNull(2)?.takeIf { it.isNotBlank() } ?: ""
                    val libFile = row.optString("file")
                    val dir = File(nativeDir, id)
                    val metadata = loadInstalledModMetadata(gameHome, id)
                    val icon = File(dir, "icon.png").takeIf { it.isFile }?.let { file ->
                        runCatching { file.readBytes() }.getOrNull()?.takeIf { it.size in 1..512 * 1024 }
                    } ?: metadata?.iconBytes
                    native += InstalledRustMod(
                        file = dir,
                        id = id,
                        name = id,
                        version = version,
                        nativeSource = true,
                        enabled = states[id] != false,
                        iconBytes = icon,
                        metadata = metadata
                    )
                }
            }
        }
        return content + native
    }

    /**
     * Turns a Horizon mod on/off exactly as the engine reads it: `horizon-mods.txt`
     * `mod.<id>:true|false`, preserving every other line (key bindings, the wasm
     * memory cap) the engine owns. Native mods are on unless the line says
     * `false`; content mods are off unless it says `true` — a single line covers
     * both (the engine's `ModList::is_on` for natives is disabled-check first,
     * else enabled-check).
     */
    fun writeHorizonModEnabled(gameHome: File, id: String, enabled: Boolean) {
        if (!isSafeRelativePath(id)) throw IllegalArgumentException("Unsafe mod id")
        val file = File(gameHome, HORIZON_MOD_LIST_FILE)
        val lines = (if (file.isFile) {
            runCatching { file.readLines() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }).toMutableList()
        val line = "mod.$id:${if (enabled) "true" else "false"}"
        val at = lines.indexOfFirst { it.trim() == "mod.$id:true" || it.trim() == "mod.$id:false" }
        if (at >= 0) lines[at] = line else lines += line
        file.writeText(lines.joinToString("\n") + "\n")
    }

    /**
     * Removes every trace of a Horizon mod install so the engine no longer sees
     * it: the `.hmod` (content), the unpacked native package folder, the
     * `native-mods.json` library row + its `.so` beside it (leaving either would
     * make the engine refuse to start), and its `horizon-mods.txt` line.
     */
    fun deleteHorizonMod(gameHome: File, id: String, context: Context? = null) {
        if (!isSafeRelativePath(id)) throw IllegalArgumentException("Unsafe mod id")
        // Content mod file(s) in horizon-mods/<id>.hmod (by manifest id when
        // readable, else by file stem).
        val contentDir = File(gameHome, HORIZON_MODS_DIR)
        if (contentDir.isDirectory) {
            contentDir.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() == "hmod" }
                ?.forEach { file ->
                    val stem = file.name.substringBeforeLast('.', file.name)
                    val manifestId = parseModManifest(file).first.first
                    if (stem == id || manifestId == id) {
                        runCatching { file.delete() }
                    }
                }
        }
        // Unpacked native package folder.
        runCatching { File(File(gameHome, HORIZON_NATIVE_MODS_DIR), id).takeIf { it.isDirectory }?.deleteRecursively() }
        // native-mods.json row + library file, so the engine's native loader
        // no longer demands (and verifies) a .so that is no longer there.
        val recordFile = File(gameHome, HORIZON_NATIVE_RECORD)
        if (recordFile.isFile) {
            runCatching { JSONObject(recordFile.readText()) }.getOrNull()?.let { root ->
                val old = root.optJSONArray("libraries") ?: JSONArray()
                val libraries = JSONArray()
                val libraryFiles = mutableListOf<String>()
                for (i in 0 until old.length()) {
                    val row = old.optJSONObject(i) ?: continue
                    if (row.optString("mod") == id) {
                        row.optString("file").takeIf { it.isNotBlank() }?.let { libraryFiles += it }
                    } else {
                        libraries.put(row)
                    }
                }
                root.put("libraries", libraries)
                val part = File(gameHome, "$HORIZON_NATIVE_RECORD.tmp")
                part.writeText(root.toString(2))
                if (!part.renameTo(recordFile)) {
                    part.copyTo(recordFile, overwrite = true)
                    part.delete()
                }
                for (libraryFile in libraryFiles) {
                    if (!isSafeRelativePath(libraryFile)) continue
                    runCatching { File(gameHome, libraryFile).takeIf { it.isFile }?.delete() }
                }
            }
        }
        // Its toggle line (other mods' lines and key bindings stay).
        val listFile = File(gameHome, HORIZON_MOD_LIST_FILE)
        if (listFile.isFile) {
            val kept = runCatching { listFile.readLines() }.getOrDefault(emptyList())
                .filter { it.trim() != "mod.$id:true" && it.trim() != "mod.$id:false" }
            listFile.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n") + "\n")
        }
        deleteInstalledModMetadata(gameHome, id)
        if (context != null) {
            runCatching {
                for (imported in horizonImportedMods(context).values.filter { it.id == id }) {
                    removeHorizonImportedMod(context, imported.sha256)
                }
            }
        }
    }

    // ------------------------------------------------- Horizon native trust

    private const val HORIZON_MOD_LAB_PREFS = "horizon_mod_lab"
    private const val HORIZON_NATIVE_TRUSTED_KEY = "native_trusted"

    fun horizonNativeTrusted(context: Context): Boolean =
        context.getSharedPreferences(HORIZON_MOD_LAB_PREFS, Context.MODE_PRIVATE)
            .getBoolean(HORIZON_NATIVE_TRUSTED_KEY, false)

    fun setHorizonNativeTrusted(context: Context, trusted: Boolean) {
        context.getSharedPreferences(HORIZON_MOD_LAB_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(HORIZON_NATIVE_TRUSTED_KEY, trusted)
            .commit()
    }
}
