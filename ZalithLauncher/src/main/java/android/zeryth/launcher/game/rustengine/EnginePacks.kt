package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.game.download.engine.BatchDownloader
import android.zeryth.launcher.game.download.engine.DownloadRequest
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.network.fetchStringFromUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

private const val TAG = "EnginePacks"

/**
 * Zeryth on-demand Rust engines: the APK carries only the small NativeActivity
 * bootstraps; the Starling and Horizon engine closures download into
 * filesDir/engine-packs/<engine>/packs/<sha256>/ on first use.
 *
 * The download manifest is published as a release asset by CI and carries the
 * SHA-256 and size of every engine/resource pack for each ABI. Packs are
 * versioned by that SHA-256, verified before extraction, extracted through a
 * zip-slip-safe path, and never written over a running pack.
 */
object EnginePacks {
    const val MANIFEST_URL =
        "https://github.com/ZerythLauncher/Zeryth-Launcher/releases/download/engine-packs-manifest/manifest.json"

    private const val ENGINE_PACKS_DIR = "engine-packs"
    private const val MANIFEST_CACHE = "manifest.json"
    private const val CURRENT_FILE = "current"
    private const val LOAD_ORDER = "load-order.txt"

    private val SHA256_RE = Regex("^[0-9a-f]{64}$")
    private val loadedLibraries = mutableSetOf<String>()

    data class PackArtifact(
        val url: String,
        val size: Long,
        val sha256: String,
        val libraries: List<String>
    )

    data class ResourceArtifact(
        val url: String,
        val size: Long,
        val sha256: String,
        val build: String,
        val source: String,
        val license: String,
        val assetIndexSha1: String
    )

    data class EngineManifest(
        val build: String,
        val source: String,
        val license: String,
        val abis: Map<String, PackArtifact>,
        val resources: Map<String, ResourceArtifact>
    )

    data class Manifest(
        val starling: EngineManifest?,
        val horizon: EngineManifest?
    ) {
        fun engine(name: String): EngineManifest? = when (name) {
            "starling" -> starling
            "horizon" -> horizon
            else -> null
        }
    }

    internal fun parseManifest(text: String): Manifest {
        val root = JSONObject(text)
        val schema = root.optInt("schema", 1)
        require(schema == 1) { "Unsupported engine manifest schema $schema" }
        val engines = root.optJSONObject("engines") ?: JSONObject()
        return Manifest(
            starling = parseEngine(engines.optJSONObject("starling"), "starling"),
            horizon = parseEngine(engines.optJSONObject("horizon"), "horizon")
        )
    }

    private fun parseEngine(json: JSONObject?, engine: String): EngineManifest? {
        if (json == null) return null
        val build = json.optString("build", "")
        val source = json.optString("source", "")
        val license = json.optString("license", "")
        val abis = LinkedHashMap<String, PackArtifact>()
        json.optJSONObject("abis")?.let { obj ->
            for (abi in obj.keys()) {
                val item = obj.optJSONObject(abi) ?: continue
                abis[abi] = parsePack(item, "$engine/$abi")
            }
        }
        val resources = LinkedHashMap<String, ResourceArtifact>()
        json.optJSONObject("resources")?.let { obj ->
            for (version in obj.keys()) {
                val item = obj.optJSONObject(version) ?: continue
                resources[version] = parseResource(item, "$engine/resources/$version", build, source, license)
            }
        }
        return EngineManifest(build, source, license, abis, resources)
    }

    private fun parsePack(json: JSONObject, label: String): PackArtifact {
        val url = json.optString("url", "").trim()
        require(url.startsWith("https://")) { "Manifest $label has no https URL" }
        val size = json.optLong("size", -1L)
        require(size > 0L) { "Manifest $label has invalid size" }
        val sha = json.optString("sha256", "").lowercase()
        require(SHA256_RE.matches(sha)) { "Manifest $label has invalid SHA-256" }
        val array = json.optJSONArray("libraries") ?: throw IllegalStateException("Manifest $label has no libraries")
        val libraries = (0 until array.length()).mapNotNull { array.optString(it).takeIf { name -> name.isNotBlank() } }
        require(libraries.isNotEmpty()) { "Manifest $label has an empty library list" }
        require(libraries.all { isSafeLibraryName(it) }) { "Manifest $label has an unsafe library name" }
        require(libraries.size == libraries.toSet().size) { "Manifest $label repeats a library" }
        return PackArtifact(url, size, sha, libraries)
    }

    private fun parseResource(
        json: JSONObject,
        label: String,
        build: String,
        source: String,
        license: String
    ): ResourceArtifact {
        val url = json.optString("url", "").trim()
        require(url.startsWith("https://")) { "Manifest $label has no https URL" }
        val size = json.optLong("size", -1L)
        require(size > 0L) { "Manifest $label has invalid size" }
        val sha = json.optString("sha256", "").lowercase()
        require(SHA256_RE.matches(sha)) { "Manifest $label has invalid SHA-256" }
        val indexSha1 = json.optString("assetIndexSha1", "").lowercase()
        require(indexSha1.isEmpty() || Regex("^[0-9a-f]{40}$").matches(indexSha1)) {
            "Manifest $label has invalid assetIndexSha1"
        }
        return ResourceArtifact(
            url = url,
            size = size,
            sha256 = sha,
            build = json.optString("build", build),
            source = json.optString("source", source),
            license = json.optString("license", license),
            assetIndexSha1 = indexSha1
        )
    }

    internal fun isSafeLibraryName(name: String): Boolean {
        if (name.isEmpty() || name.startsWith(".") || name.length > 160) return false
        if (!name.endsWith(".so")) return false
        return name.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' || it == '+' }
    }

    /** A zip entry's path under root, or null when it could escape root. */
    internal fun safeZipPath(root: File, name: String): File? {
        if (name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) return null
        val parts = name.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        val rootPath = root.canonicalFile
        val target = File(rootPath, name)
        val targetPath = target.canonicalPath
        return if (targetPath.startsWith(rootPath.path + File.separator)) target else null
    }

    /** Fetch the published manifest, falling back to the last cached copy offline. */
    internal suspend fun fetchManifest(context: Context): Manifest = withContext(Dispatchers.IO) {
        val cache = File(context.filesDir, "$ENGINE_PACKS_DIR/$MANIFEST_CACHE")
        try {
            val text = fetchStringFromUrls(listOf(MANIFEST_URL))
            val manifest = parseManifest(text)
            writeAtomically(cache, text)
            manifest
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val cached = runCatching { cache.takeIf { it.isFile }?.readText() }.getOrNull()
            if (cached != null) {
                Logger.warning(TAG, "Could not refresh engine manifest; using cached copy", e)
                parseManifest(cached)
            } else {
                throw IllegalStateException(
                    "Could not download the engine pack manifest: ${e.message ?: e::class.simpleName}",
                    e
                )
            }
        }
    }

    /**
     * Make sure the engine pack for [engine] and [abi] is extracted and current,
     * downloading it (with progress on [task]) on first use or after an update.
     * Returns the pack directory containing the libraries and load-order.txt.
     */
    suspend fun ensureEnginePack(
        context: Context,
        manifest: Manifest,
        engine: String,
        abi: String,
        task: Task?
    ): File = withContext(Dispatchers.IO) {
        val spec = manifest.engine(engine)
            ?: throw IllegalStateException("The engine manifest has no $engine entry")
        val pack = spec.abis[abi]
            ?: throw IllegalStateException("The engine manifest has no $engine engine for $abi")
        val root = File(context.filesDir, "$ENGINE_PACKS_DIR/$engine")
        val sha = pack.sha256.lowercase()
        val dir = File(root, "packs/$sha")
        if (currentPack(root, engine) == sha && packInstalled(dir, pack)) {
            task?.updateProgress(1f)
            return@withContext dir
        }

        val label = context.getString(
            R.string.download_engine_pack,
            if (engine == "starling") "Starling" else "Horizon"
        )
        root.mkdirs()
        val archive = File(root, "download-$sha.zip")
        downloadVerifiedWithTask(
            task = task,
            urls = listOf(pack.url),
            target = archive,
            sha256 = sha,
            expectedSize = pack.size,
            label = label
        )
        extractEngineArchive(archive, dir, pack, root)
        archive.delete()
        Logger.info(TAG, "Installed $engine engine pack $sha for $abi at ${dir.absolutePath}")
        dir
    }

    private fun packInstalled(dir: File, pack: PackArtifact): Boolean {
        if (!dir.isDirectory || !File(dir, LOAD_ORDER).isFile) return false
        return pack.libraries.all { name -> File(dir, name).let { it.isFile && it.length() > 0L } }
    }

    private fun currentPack(root: File, engine: String): String? {
        val value = runCatching { File(root, CURRENT_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.trim() ?: return null
        if (!isSafeLibraryName("$value.so")) return null
        return value
    }

    private fun extractEngineArchive(archive: File, dir: File, pack: PackArtifact, root: File) {
        val packsDir = dir.parentFile ?: throw IllegalStateException("Invalid engine pack target")
        packsDir.mkdirs()
        val staging = File(packsDir, ".tmp-${dir.name}-${System.nanoTime()}")
        if (staging.exists()) staging.deleteRecursively()
        staging.mkdirs()
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val target = safeZipPath(staging, entry.name)
                        ?: throw IllegalStateException("Unsafe entry in engine pack: ${entry.name}")
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                }
            }
            val orderFile = File(staging, LOAD_ORDER)
            if (!orderFile.isFile) throw IllegalStateException("Engine pack is missing $LOAD_ORDER")
            val order = orderFile.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
            if (order.size != pack.libraries.size || order.toSet() != pack.libraries.toSet()) {
                throw IllegalStateException("Engine pack load-order.txt does not match the manifest")
            }
            if (order.any { !isSafeLibraryName(it) || !File(staging, it).isFile }) {
                throw IllegalStateException("Engine pack is missing a listed library")
            }
            if (dir.exists()) dir.deleteRecursively()
            if (!staging.renameTo(dir)) {
                staging.copyRecursively(dir, overwrite = true)
                staging.deleteRecursively()
            }
            writeAtomically(File(root, CURRENT_FILE), dir.name + "\n")
            pruneOldPacks(packsDir, dir.name)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun pruneOldPacks(packsDir: File, keep: String) {
        packsDir.listFiles()?.forEach { child ->
            if (child.name != keep) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    /** Load the downloaded Starling closure on the app classloader (call before super.onCreate). */
    @JvmStatic
    fun loadStarling(context: Context) {
        loadEngineLibraries(context, "starling")
    }

    /** Load the downloaded Horizon closure on the app classloader (call before super.onCreate). */
    @JvmStatic
    fun loadHorizon(context: Context) {
        loadEngineLibraries(context, "horizon")
    }

    /**
     * Loads the downloaded entry library (libsunrise_android.so / libhorizon.so).
     * Every pack library carries DT_RUNPATH=$ORIGIN (added by engine_pack.py), so
     * bionic resolves the whole DT_NEEDED closure from the same extracted pack
     * directory in one System.load; the entry's UND symbols (android_main in
     * libsunrise_mod_host/libhz_horizon_client) bind inside that group.
     */
    @Synchronized
    private fun loadEngineLibraries(context: Context, engine: String) {
        val root = File(context.filesDir, "$ENGINE_PACKS_DIR/$engine")
        val sha = currentPack(root, engine)
            ?: throw UnsatisfiedLinkError("The $engine engine has not been downloaded yet")
        val dir = File(root, "packs/$sha")
        val orderFile = File(dir, LOAD_ORDER)
        if (!orderFile.isFile) throw UnsatisfiedLinkError("The $engine engine pack is incomplete (missing $LOAD_ORDER)")
        val order = orderFile.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (order.isEmpty()) throw UnsatisfiedLinkError("The $engine engine pack has an empty load order")
        val entryName = when (engine) {
            "starling" -> "libsunrise_android.so"
            "horizon" -> "libhorizon.so"
            else -> throw UnsatisfiedLinkError("Unknown engine $engine")
        }
        if (entryName !in order) {
            throw UnsatisfiedLinkError("The $engine engine pack has no $entryName")
        }
        for (name in order) {
            if (!isSafeLibraryName(name)) {
                throw UnsatisfiedLinkError("The $engine engine pack has an unsafe library name: $name")
            }
            val library = File(dir, name)
            if (!library.isFile) {
                throw UnsatisfiedLinkError("The $engine engine pack is missing $name")
            }
        }
        val entry = File(dir, entryName).absolutePath
        if (entry in loadedLibraries) return
        try {
            System.load(entry)
            loadedLibraries += entry
        } catch (t: Throwable) {
            throw UnsatisfiedLinkError("Could not load $engine engine library $entryName: ${t.message}").apply {
                initCause(t)
            }
        }
        Logger.info(TAG, "Loaded $engine engine pack $sha ($entryName)")
    }

    internal suspend fun downloadVerifiedWithTask(
        task: Task?,
        urls: List<String>,
        target: File,
        sha256: String?,
        expectedSize: Long,
        label: String
    ) {
        if (target.isFile && (expectedSize <= 0L || target.length() == expectedSize) &&
            (sha256 == null || fileSha256(target).equals(sha256, ignoreCase = true))
        ) {
            task?.updateProgress(1f)
            return
        }
        task?.updateProgress(0f)
        task?.updateMessage(androidText(label))
        val batch = BatchDownloader(
            requests = listOf(
                DownloadRequest(
                    urls = urls,
                    targetFile = target,
                    expectedSize = expectedSize,
                    sha256 = sha256
                )
            ),
            maxConnections = 1,
            retryRounds = 1
        )
        batch.onUpdate = { snapshot ->
            val total = if (expectedSize > 0L) expectedSize else snapshot.totalBytes
            val progress = if (total > 0L) {
                (snapshot.downloadedBytes.toFloat() / total).coerceIn(0f, 1f)
            } else {
                -1f
            }
            task?.updateProgress(progress)
            if (progress >= 0f) {
                task?.updateMessage(androidText("$label ${(progress * 100).toInt()}%"))
            }
            task?.updateSpeed(snapshot.speedBytesPerSec)
        }
        try {
            batch.run()
            task?.updateProgress(1f)
            task?.updateMessage(androidText("$label 100%"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw IllegalStateException("$label failed: ${e.message ?: e::class.simpleName}", e)
        } finally {
            task?.clearSpeed()
        }
    }

    internal fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun fileSha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun writeAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val part = File(file.parentFile, "${file.name}.part-${System.nanoTime()}")
        part.writeText(text)
        if (!part.renameTo(file)) {
            part.copyTo(file, overwrite = true)
            part.delete()
        }
    }
}
