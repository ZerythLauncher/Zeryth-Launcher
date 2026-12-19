package android.zeryth.launcher.game.rustengine

import android.zeryth.launcher.utils.logging.Logger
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
    const val APPEARANCE_FILE = "sunrise-appearance.json"

    const val REGISTRY_INDEX_URL = "https://sunrise-org.github.io/sunrise-mods/v2/index.json"

    data class InstalledRustMod(
        val file: File,
        val id: String,
        val name: String,
        val version: String,
        val nativeSource: Boolean,
        val enabled: Boolean,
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
                        t.contains("[native]")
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
                    InstalledRustMod(file, id, name, version, isNative, enabled, readPackIconBytes(file))
                } ?: emptyList()
        }
        return collect(File(gameHome, MODS_DIR), false) +
            collect(File(gameHome, NATIVE_MODS_DIR), true)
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

    /** Mirrors the engine's `Library::prepare_game`: writes `sunrise-appearance.json`. */
    fun stageAppearance(gameHome: File, accountKey: String) {
        val root = wardrobeRoot(gameHome)
        val selection = loadWardrobeSelection(gameHome, accountKey)
        val descriptor = JSONObject().put("schema", 1)
        fun imagePath(id: String?) = id?.let { File(root, "images/$it.png") }?.takeIf { it.isFile }
        val skin = imagePath(selection.skin)
        val cape = if (selection.hideCape) null else imagePath(selection.cape)
        if (skin == null && cape == null && !selection.hideCape) {
            File(gameHome, APPEARANCE_FILE).delete()
            return
        }
        if (skin != null) descriptor.put("skin", skin.absolutePath) else descriptor.put("skin", JSONObject.NULL)
        if (cape != null) descriptor.put("cape", cape.absolutePath) else descriptor.put("cape", JSONObject.NULL)
        descriptor.put("slim", selection.slim)
        descriptor.put("hide_cape", selection.hideCape)
        runCatching { File(gameHome, APPEARANCE_FILE).writeText(descriptor.toString()) }
            .onFailure { Logger.warning(TAG, "Staging appearance failed", it) }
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

    fun fetchBytes(url: String, maxBytes: Long = 16L * 1024 * 1024): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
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
    fun applyHubPreset(gameHome: File, style: String, presetId: String): JSONObject {
        val clean = sanitizePresetId(presetId)
        val dir = hubPresetsDir(gameHome, style)
        val current = readTouchConfig(gameHome)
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
        writeTouchConfig(gameHome, result)
        return result
    }

    /** Saves the current touch config as a new preset and makes it active. */
    fun copyHubPreset(
        gameHome: File,
        style: String,
        currentTouch: JSONObject,
        name: String,
        description: String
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
        writeTouchConfig(gameHome, copy)
        return HubPreset(id, displayName, desc, isDefault = false)
    }

    fun updateHubPresetMeta(
        gameHome: File,
        style: String,
        presetId: String,
        name: String,
        description: String
    ) {
        val clean = sanitizePresetId(presetId)
        if (clean == "default") return
        val file = File(hubPresetsDir(gameHome, style), "$clean.json")
        if (!file.isFile) return
        val json = JSONObject(file.readText())
        json.put("preset_name", name.trim().take(44))
        json.put("preset_description", description.trim().take(120))
        file.writeText(json.toString(2))
        val touch = readTouchConfig(gameHome)
        if (touch.optString("preset_id") == clean) {
            touch.put("preset_name", name.trim().take(44))
            touch.put("preset_description", description.trim().take(120))
            writeTouchConfig(gameHome, touch)
        }
    }

    fun deleteHubPreset(gameHome: File, style: String, presetId: String) {
        val clean = sanitizePresetId(presetId)
        if (clean == "default") return
        File(hubPresetsDir(gameHome, style), "$clean.json").delete()
        val touch = readTouchConfig(gameHome)
        var changed = false
        if (activeHubPresetId(touch, style) == clean) {
            touch.put(activePresetKey(style), "default")
            changed = true
        }
        if (touch.optString("control_style", style) == style &&
            sanitizePresetId(touch.optString("preset_id", "default")) == clean
        ) {
            // Active preset deleted: fall back to Default (preserving prefs).
            applyHubPreset(gameHome, style, "default")
            return
        }
        if (changed) writeTouchConfig(gameHome, touch)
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
    fun applyStandardVisibility(gameHome: File): JSONObject {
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
            lower.endsWith(".sshader") -> File(File(gameHome, "shaderpacks"), fileName)
            lower.endsWith(".zip") -> File(File(gameHome, "resourcepacks"), fileName)
            else -> File(File(gameHome, MODS_DIR), fileName)
        }
    }

    fun isModFileName(name: String): Boolean {
        val l = name.lowercase()
        return l.endsWith(".smod") || l.endsWith(".hmod") || l.endsWith(".jar")
    }

    fun isShaderFileName(name: String): Boolean {
        val l = name.lowercase()
        return l.endsWith(".zip") || l.endsWith(".sshader")
    }
}
