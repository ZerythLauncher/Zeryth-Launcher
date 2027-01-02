package android.zeryth.launcher.game.rustengine

import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

private const val TAG = "HorizonModJars"
private const val MODRINTH_VERSION_FILES = "https://api.modrinth.com/v2/version_files"
private const val MODRINTH_CDN_HOST = "cdn.modrinth.com"
private const val USER_AGENT = "ZerythLauncher (github.com/ZerythLauncher/Zeryth-Launcher)"
private const val MAX_JAR_BYTES = 512L * 1024L * 1024L
private const val MAX_REDIRECTS = 8
private const val TRANSFER_TIMEOUT_NS = 15L * 60L * 1_000_000_000L

/**
 * Original Java jars (`[[jar]]` in `horizon-mod.toml`) are passive asset/data layers for
 * Horizon content and native mods. The engine never downloads them: it expects the exact
 * file at `<--home>/jars/<sha512>.jar` and refuses a native mod's startup when it is missing.
 * The launcher supplies them the same way the desktop launcher does: pinned `url` when the
 * manifest names one, otherwise Modrinth's SHA-512 lookup, written atomically only after the
 * SHA-512 matches.
 */
object HorizonModJars {

    data class JarRef(
        val id: String,
        val version: String,
        val sha512: String,
        val url: String?
    )

    data class MissingJar(
        val id: String,
        val version: String,
        val sha512: String,
        val url: String?,
        val owners: List<String>,
        val native: Boolean,
        val dest: File
    )

    private class RequirementBuilder(
        val id: String,
        val version: String,
        val sha512: String,
        var url: String?,
        val owners: MutableSet<String>,
        var native: Boolean
    )

    /** Jars required by installed Horizon mods that are not present (or invalid) in `<home>/jars`. */
    fun findMissing(gameHome: File, horizonHome: File): List<MissingJar> {
        val bySha = linkedMapOf<String, RequirementBuilder>()
        val mods = runCatching { RustContentStore.listInstalledHorizonMods(gameHome) }
            .getOrDefault(emptyList())
        for (mod in mods) {
            val manifest = if (mod.nativeSource) {
                val file = File(mod.file, "horizon-mod.toml")
                if (file.isFile) runCatching { file.readText() }.getOrNull() else null
            } else {
                if (!mod.enabled) continue
                readZipEntry(mod.file, "horizon-mod.toml")
            } ?: continue
            for (ref in parseJarRefs(manifest)) {
                val existing = bySha[ref.sha512]
                if (existing == null) {
                    bySha[ref.sha512] = RequirementBuilder(
                        id = ref.id,
                        version = ref.version,
                        sha512 = ref.sha512,
                        url = ref.url,
                        owners = linkedSetOf(mod.id),
                        native = mod.nativeSource
                    )
                } else {
                    existing.owners += mod.id
                    if (existing.url == null && ref.url != null) existing.url = ref.url
                    if (mod.nativeSource) existing.native = true
                }
            }
        }
        val jarDir = File(horizonHome, "jars")
        val missing = mutableListOf<MissingJar>()
        for (req in bySha.values) {
            val dest = File(jarDir, "${req.sha512}.jar")
            if (fileMatches(dest, req.sha512)) continue
            if (dest.exists()) runCatching { dest.delete() }
            missing += MissingJar(
                id = req.id,
                version = req.version,
                sha512 = req.sha512,
                url = req.url,
                owners = req.owners.toList(),
                native = req.native,
                dest = dest
            )
        }
        return missing
    }

    /**
     * Downloads every missing jar. Returns the failures instead of throwing so the caller can
     * abort only when a native mod (whose missing jar stops the game) failed; a content-only
     * mod whose jar cannot be fetched is left for the engine's Mods-screen refusal.
     */
    fun downloadAll(
        horizonHome: File,
        missing: List<MissingJar>,
        task: Task? = null
    ): List<Pair<MissingJar, Throwable>> {
        if (missing.isEmpty()) return emptyList()
        File(horizonHome, "jars").mkdirs()
        val failures = mutableListOf<Pair<MissingJar, Throwable>>()
        for ((index, req) in missing.withIndex()) {
            try {
                task?.updateProgress(index.toFloat() / missing.size)
                task?.updateMessage(androidText(R.string.download_horizon_mod_jar, req.id, req.version))
                val (url, allowedHost) = resolveUrl(req)
                downloadVerified(url, allowedHost, req.sha512, req.dest, task, index, missing.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.warning(
                    TAG,
                    "Could not download Horizon mod jar ${req.id} ${req.version} " +
                        "for ${req.owners.joinToString(", ")}",
                    e
                )
                failures += req to e
            }
        }
        task?.updateProgress(1f)
        return failures
    }

    internal fun parseJarRefs(text: String): List<JarRef> {
        val out = mutableListOf<JarRef>()
        var inJar = false
        var id: String? = null
        var version: String? = null
        var sha512: String? = null
        var url: String? = null
        fun flush() {
            val jarId = id
            val jarVersion = version
            val hash = sha512?.lowercase(Locale.US)
            if (jarId != null && jarVersion != null && hash != null && isSha512(hash)) {
                out += JarRef(jarId, jarVersion, hash, url?.takeIf { it.isNotBlank() })
            }
            id = null
            version = null
            sha512 = null
            url = null
        }
        for (raw in text.lineSequence()) {
            val line = stripTomlComment(raw).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[[") && line.endsWith("]]")) {
                if (inJar) flush()
                inJar = line == "[[jar]]"
                continue
            }
            if (line.startsWith("[")) {
                if (inJar) flush()
                inJar = false
                continue
            }
            if (!inJar) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = tomlString(line.substring(eq + 1).trim()) ?: continue
            when (key) {
                "id" -> id = value
                "version" -> version = value
                "sha512" -> sha512 = value
                "url" -> url = value
            }
        }
        if (inJar) flush()
        return out
    }

    private fun stripTomlComment(line: String): String {
        var quote: Char? = null
        var escaped = false
        for (i in line.indices) {
            val c = line[i]
            if (quote != null) {
                if (quote == '"' && escaped) {
                    escaped = false
                } else if (quote == '"' && c == '\\') {
                    escaped = true
                } else if (c == quote) {
                    quote = null
                }
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '#') {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun tomlString(raw: String): String? {
        val t = raw.trim()
        if (t.length >= 2 && t.first() == '"' && t.last() == '"') {
            val body = t.substring(1, t.length - 1)
            val out = StringBuilder(body.length)
            var i = 0
            while (i < body.length) {
                val c = body[i++]
                if (c == '\\' && i < body.length) {
                    when (val next = body[i++]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        else -> out.append('\\').append(next)
                    }
                } else {
                    out.append(c)
                }
            }
            return out.toString()
        }
        if (t.length >= 2 && t.first() == '\'' && t.last() == '\'') {
            return t.substring(1, t.length - 1)
        }
        return null
    }

    private fun isSha512(text: String): Boolean =
        text.length == 128 && text.all { it in '0'..'9' || it in 'a'..'f' }

    private fun readZipEntry(file: File, name: String): String? = runCatching {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(name) ?: return@use null
            zip.getInputStream(entry).use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 2 * 1024 * 1024) null else bytes.decodeToString()
            }
        }
    }.getOrNull()

    private fun fileMatches(file: File, sha512: String): Boolean {
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_JAR_BYTES) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-512")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) } == sha512
        }.getOrDefault(false)
    }

    private fun resolveUrl(req: MissingJar): Pair<URL, String> {
        val pinned = req.url?.takeIf { it.isNotBlank() }
        val raw = pinned ?: lookupModrinth(req.sha512)
        val url = validateUrl(raw)
        val allowedHost = if (pinned == null) MODRINTH_CDN_HOST else url.host
        if (!url.host.equals(allowedHost, ignoreCase = true)) {
            error("Jar ${req.id} ${req.version} URL is not on ${allowedHost}: ${url.host}")
        }
        return url to allowedHost
    }

    private fun validateUrl(raw: String): URL {
        val uri = runCatching { URI(raw) }.getOrElse { throw IllegalArgumentException("Invalid jar URL: $raw") }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw IllegalArgumentException("Jar URL must be https: $raw")
        }
        if (uri.userInfo != null) {
            throw IllegalArgumentException("Jar URL must not contain user info: $raw")
        }
        if (uri.port != -1) {
            throw IllegalArgumentException("Jar URL must not name a port: $raw")
        }
        uri.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Jar URL has no host: $raw")
        return uri.toURL()
    }

    private fun lookupModrinth(sha512: String): String {
        val body = JSONObject()
            .put("hashes", JSONArray().put(sha512))
            .put("algorithm", "sha512")
            .toString()
        val conn = (URL(MODRINTH_VERSION_FILES).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/json")
        }
        val text = try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 4 * 1024 * 1024) error("Modrinth lookup response too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray().decodeToString()
            } ?: ""
            if (code !in 200..299) error("Modrinth lookup failed: HTTP $code")
            response
        } finally {
            conn.disconnect()
        }
        val root = JSONObject(text)
        var version: JSONObject? = root.optJSONObject(sha512)
        if (version == null) {
            for (key in root.keys()) {
                if (key.equals(sha512, ignoreCase = true)) {
                    version = root.optJSONObject(key)
                    break
                }
            }
        }
        val row = version ?: error("Jar not found on Modrinth: $sha512")
        val files = row.optJSONArray("files") ?: error("Modrinth lookup returned no files")
        for (i in 0 until files.length()) {
            val file = files.optJSONObject(i) ?: continue
            val hash = file.optJSONObject("hashes")?.optString("sha512")?.lowercase(Locale.US)
            if (hash == sha512) {
                val url = file.optString("url")
                if (url.isNotBlank()) return url
            }
        }
        error("Modrinth has no file with SHA-512 $sha512")
    }

    private fun downloadVerified(
        startUrl: URL,
        allowedHost: String,
        expectedSha512: String,
        dest: File,
        task: Task?,
        index: Int,
        total: Int
    ) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, ".${dest.name}.part")
        if (part.exists()) part.delete()
        var connection: HttpURLConnection? = null
        try {
            var current = startUrl
            var redirects = 0
            while (true) {
                val candidate = current.openConnection() as HttpURLConnection
                candidate.instanceFollowRedirects = false
                candidate.connectTimeout = 20_000
                candidate.readTimeout = 60_000
                candidate.setRequestProperty("User-Agent", USER_AGENT)
                val code = candidate.responseCode
                if (code in 300..399 && code != 304) {
                    val location = candidate.getHeaderField("Location")
                        ?: error("Redirect without Location")
                    candidate.disconnect()
                    if (++redirects > MAX_REDIRECTS) error("Too many redirects")
                    val next = validateUrl(URL(current, location).toString())
                    if (!next.host.equals(allowedHost, ignoreCase = true)) {
                        error("Redirect to another host: ${next.host}")
                    }
                    current = next
                    continue
                }
                if (code !in 200..299) {
                    candidate.disconnect()
                    error("HTTP $code downloading ${dest.name}")
                }
                connection = candidate
                break
            }
            val conn = connection
            val expectedSize = conn.getHeaderFieldLong("Content-Length", -1L)
            val digest = MessageDigest.getInstance("SHA-512")
            val started = System.nanoTime()
            var readTotal = 0L
            conn.inputStream.use { input ->
                part.outputStream().buffered().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (System.nanoTime() - started > TRANSFER_TIMEOUT_NS) {
                            error("Jar download took longer than 15 minutes")
                        }
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        readTotal += n
                        if (readTotal > MAX_JAR_BYTES) error("Jar exceeds 512 MiB")
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        if (expectedSize > 0L) {
                            val fileProgress = (readTotal.toFloat() / expectedSize).coerceIn(0f, 1f)
                            task?.updateProgress(((index + fileProgress) / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            if (!got.equals(expectedSha512, ignoreCase = true)) {
                error("SHA-512 mismatch for ${dest.name}")
            }
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
        } catch (e: Throwable) {
            runCatching { part.delete() }
            throw e
        } finally {
            connection?.disconnect()
        }
    }
}
