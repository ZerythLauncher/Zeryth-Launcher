package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.game.download.engine.BatchDownloader
import android.zeryth.launcher.game.download.engine.DownloadRequest
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

private const val TAG = "HorizonDownloads"
private const val RESOURCES_STAMP = ".zeryth-horizon-resources-pack"
private const val AUDIO_MARKER = ".zeryth-horizon-audio.json"
private const val TOUCH_OVERLAY_DIR = "assets/minecraft/textures/gui/bedrock"
private const val TOUCH_OVERLAY_MARKER = "zeryth-touch-overlay.txt"
private const val TOUCH_CACHE_STAMP = "zeryth-touch-cache.txt"
// Starling's drawn utility-button sprites added in the +starling-touch-v2 overlay.
private const val TOUCH_OVERLAY_GENERATION = "starling-touch-v2"
private val TOUCH_UTILITY_FILES = listOf(
    "zeryth/pause.png",
    "zeryth/pause_pressed.png",
    "zeryth/inventory.png",
    "zeryth/inventory_pressed.png",
    "zeryth/settings.png",
    "zeryth/settings_pressed.png",
)
private const val AUDIO_ROOT = "https://resources.download.minecraft.net"
private const val BMCLAPI_ASSETS_ROOT = "https://bmclapi2.bangbang93.com/assets"

internal data class HorizonAudioObject(
    val key: String,
    val hash: String,
    val size: Long,
    val target: File
)

/**
 * Horizon's prepared resources and mandatory Minecraft sounds/music downloads.
 * Both are downloaded on first launch with visible progress, SHA verified, and
 * installed under filesDir/horizon-resources/<vanillaId>/.
 */
object HorizonDownloads {

    /** Download/extract Horizon's prepared resource pack and verify the touch overlay. */
    suspend fun ensureResources(
        context: Context,
        manifest: EnginePacks.Manifest,
        vanillaId: String,
        task: Task?
    ): File = withContext(Dispatchers.IO) {
        val spec = manifest.horizon?.resources?.get(vanillaId)
            ?: throw IllegalStateException("The engine manifest has no Horizon resources for $vanillaId")
        val root = File(context.filesDir, "horizon-resources")
        val targetDir = File(root, vanillaId)
        val stampFile = File(targetDir, RESOURCES_STAMP)
        val stamp = runCatching { stampFile.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        if (stamp == spec.sha256 && resourcesReady(targetDir, spec)) {
            validateTouchOverlay(targetDir)?.let { throw IllegalStateException(it) }
            task?.updateProgress(1f)
            return@withContext targetDir
        }
        // Existing installs from the APK-bundled resources have the same prepared
        // tree (including asset-index.json) but no download stamp: reuse them.
        if (resourcesReady(targetDir, spec)) {
            EnginePacks.writeAtomically(stampFile, "${spec.sha256}\n${spec.build}\n")
            validateTouchOverlay(targetDir)?.let { throw IllegalStateException(it) }
            task?.updateProgress(1f)
            Logger.info(TAG, "Reusing existing Horizon resources at ${targetDir.absolutePath}")
            return@withContext targetDir
        }

        root.mkdirs()
        val archive = File(root, "download-$vanillaId-${spec.sha256}.zip")
        EnginePacks.downloadVerifiedWithTask(
            task = task,
            urls = listOf(spec.url),
            target = archive,
            sha256 = spec.sha256,
            expectedSize = spec.size,
            label = context.getString(R.string.download_horizon_resources)
        )
        val staging = File(root, ".tmp-$vanillaId-${System.nanoTime()}")
        if (staging.exists()) staging.deleteRecursively()
        staging.mkdirs()
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val dest = EnginePacks.safeZipPath(staging, entry.name)
                        ?: throw IllegalStateException("Unsafe entry in Horizon resources pack: ${entry.name}")
                    dest.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        dest.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                }
            }
            if (!resourcesReady(staging, spec)) {
                throw IllegalStateException("Horizon resources pack is incomplete (missing horizon-resources.json or asset-index.json)")
            }
            val backup = File(root, ".old-$vanillaId-${System.nanoTime()}")
            if (targetDir.exists() && !targetDir.renameTo(backup)) {
                targetDir.deleteRecursively()
            }
            // The mandatory audio lives under the same resources tree but is not
            // part of the resources pack: carry it across a resource-pack update
            // so an update never forces re-downloading hundreds of MB of sounds.
            if (backup.isDirectory) {
                val oldAudio = File(backup, "assets/minecraft/sounds")
                val newAudio = File(staging, "assets/minecraft/sounds")
                if (oldAudio.isDirectory && !newAudio.exists()) {
                    File(staging, "assets/minecraft").mkdirs()
                    if (!oldAudio.renameTo(newAudio)) {
                        oldAudio.copyRecursively(newAudio, overwrite = true)
                    }
                    val oldSoundsJson = File(backup, "assets/minecraft/sounds.json")
                    val newSoundsJson = File(staging, "assets/minecraft/sounds.json")
                    if (oldSoundsJson.isFile && !newSoundsJson.exists()) {
                        if (!oldSoundsJson.renameTo(newSoundsJson)) {
                            oldSoundsJson.copyTo(newSoundsJson, overwrite = true)
                        }
                    }
                    val oldAudioMarker = File(backup, AUDIO_MARKER)
                    val newAudioMarker = File(staging, AUDIO_MARKER)
                    if (oldAudioMarker.isFile && !newAudioMarker.exists()) {
                        if (!oldAudioMarker.renameTo(newAudioMarker)) {
                            oldAudioMarker.copyTo(newAudioMarker, overwrite = true)
                        }
                    }
                }
            }
            if (!staging.renameTo(targetDir)) {
                staging.copyRecursively(targetDir, overwrite = true)
                staging.deleteRecursively()
            }
            if (backup.exists()) backup.deleteRecursively()
            EnginePacks.writeAtomically(File(targetDir, RESOURCES_STAMP), "${spec.sha256}\n${spec.build}\n")
            archive.delete()
            validateTouchOverlay(targetDir)?.let { throw IllegalStateException(it) }
            Logger.info(TAG, "Installed Horizon resources $vanillaId (${spec.sha256}) at ${targetDir.absolutePath}")
            task?.updateProgress(1f)
            targetDir
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun resourcesReady(dir: File, spec: EnginePacks.ResourceArtifact): Boolean {
        if (!dir.isDirectory) return false
        if (!File(dir, "horizon-resources.json").isFile) return false
        val index = File(dir, "asset-index.json")
        if (!index.isFile) return false
        if (spec.assetIndexSha1.isNotBlank() &&
            !EnginePacks.fileSha1(index).equals(spec.assetIndexSha1, ignoreCase = true)
        ) {
            return false
        }
        val overlay = File(dir, TOUCH_OVERLAY_DIR)
        val marker = File(overlay, TOUCH_OVERLAY_MARKER)
        val generation = runCatching { marker.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        return generation != null &&
            generation.contains(TOUCH_OVERLAY_GENERATION) &&
            File(overlay, "ui/attack.png").isFile &&
            File(overlay, "gui.png").isFile &&
            TOUCH_UTILITY_FILES.all { File(overlay, it).isFile }
    }

    /**
     * Verify the downloaded MCPE touch overlay and invalidate horizon-data.bin
     * once per overlay version (H14/H16 behavior, now against the downloaded pack).
     * Returns an error message when the overlay is missing/incomplete, else null.
     */
    internal fun validateTouchOverlay(targetDir: File): String? {
        val overlayDir = File(targetDir, TOUCH_OVERLAY_DIR)
        val marker = File(overlayDir, TOUCH_OVERLAY_MARKER)
        val version = runCatching { marker.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        if (version.isNullOrEmpty()) {
            return "Touch texture overlay missing ($TOUCH_OVERLAY_DIR/$TOUCH_OVERLAY_MARKER)"
        }
        if (!File(overlayDir, "ui/attack.png").isFile || !File(overlayDir, "gui.png").isFile ||
            TOUCH_UTILITY_FILES.any { !File(overlayDir, it).isFile }
        ) {
            return "Touch texture overlay incomplete ($overlayDir)"
        }
        val cacheStamp = File(targetDir, TOUCH_CACHE_STAMP)
        val stamp = runCatching { cacheStamp.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        if (stamp != version) {
            val bin = File(targetDir, "horizon-data.bin")
            val deleted = bin.isFile && bin.delete()
            if (!bin.isFile) {
                EnginePacks.writeAtomically(cacheStamp, "$version\n")
            }
            Logger.info(
                TAG,
                "Invalidated Horizon prepared cache for overlay $version " +
                    "(stamp=${stamp ?: "none"}, deleted horizon-data.bin=$deleted)"
            )
        }
        return null
    }

    /**
     * `horizon-data.bin` is a snapshot of the prepared resources' small files
     * (sounds.json is included; .ogg files are read from disk). If it was written
     * before the audio was installed, its reader treats sounds.json as absent and
     * the engine starts silent. Drop a snapshot older than the audio marker or
     * sounds.json; the engine rewrites it with sounds.json included on next start.
     */
    private fun invalidateStalePreparedData(resourcesDir: File, force: Boolean = false) {
        val bin = File(resourcesDir, "horizon-data.bin")
        if (!bin.isFile) return
        val marker = File(resourcesDir, AUDIO_MARKER)
        val soundsJson = File(resourcesDir, "assets/minecraft/sounds.json")
        val stale = force ||
            (marker.isFile && bin.lastModified() < marker.lastModified()) ||
            (soundsJson.isFile && bin.lastModified() < soundsJson.lastModified())
        if (!stale) return
        val deleted = bin.delete()
        Logger.info(TAG, "Invalidated stale horizon-data.bin (deleted=$deleted, force=$force)")
    }

    /**
     * Mandatory full Minecraft audio for Horizon: every object under
     * minecraft/sounds.json and minecraft/sounds/ in asset-index.json is
     * downloaded from Mojang (with BMCLAPI mirror fallback), SHA-1 verified,
     * and written under assets/minecraft/. There is no skip option.
     */
    suspend fun ensureAudio(context: Context, resourcesDir: File, task: Task?): File = withContext(Dispatchers.IO) {
        val indexFile = File(resourcesDir, "asset-index.json")
        if (!indexFile.isFile) {
            throw IllegalStateException("Horizon resources are missing asset-index.json")
        }
        val indexSha1 = EnginePacks.fileSha1(indexFile)
        val objects = parseAudioObjects(resourcesDir, indexFile)
        if (objects.isEmpty()) {
            throw IllegalStateException("Horizon asset-index.json has no Minecraft sound objects")
        }
        val totalBytes = objects.sumOf { maxOf(it.size, 0L) }
        val marker = File(resourcesDir, AUDIO_MARKER)
        if (markerMatches(marker, indexSha1, objects.size, totalBytes) && sizesComplete(objects)) {
            invalidateStalePreparedData(resourcesDir)
            task?.updateProgress(1f)
            return@withContext resourcesDir
        }

        val label = context.getString(R.string.download_horizon_audio)
        task?.updateMessage(androidText(label))
        task?.updateProgress(0f)
        if (marker.isFile) marker.delete()

        val reusable = findReusable(objects)
        val reusableBytes = reusable.sumOf { maxOf(it.size, 0L) }
        if (reusable.isNotEmpty()) {
            val base = if (totalBytes > 0L) (reusableBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
            task?.updateProgress(base)
            task?.updateMessage(androidText("$label ${reusable.size}/${objects.size}"))
        }
        Logger.info(
            TAG,
            "Horizon audio: ${objects.size} files ($totalBytes bytes), " +
                "reusable=${reusable.size}, pending=${objects.size - reusable.size}"
        )

        val reusableKeys = reusable.mapTo(HashSet()) { it.key }
        val pending = objects.filter { obj -> obj.key !in reusableKeys }
        if (pending.isNotEmpty()) {
            val batch = BatchDownloader(
                requests = pending.map { obj ->
                    DownloadRequest(
                        urls = audioUrls(obj.hash),
                        targetFile = obj.target,
                        sha1 = obj.hash,
                        expectedSize = obj.size,
                        tag = obj.key
                    )
                },
                maxConnections = 6,
                retryRounds = 1
            )
            reusable.forEach { obj ->
                batch.stats.registerFile(obj.size)
                batch.stats.markFileFinished()
                batch.stats.addBytes(maxOf(obj.size, 0L))
            }
            if (reusable.isNotEmpty()) batch.stats.resetSpeedBaseline()
            batch.onUpdate = { snapshot ->
                val total = if (totalBytes > 0L) totalBytes else snapshot.totalBytes
                val progress = if (total > 0L) {
                    (snapshot.downloadedBytes.toFloat() / total).coerceIn(0f, 1f)
                } else {
                    -1f
                }
                task?.updateProgress(progress)
                task?.updateSpeed(snapshot.speedBytesPerSec)
                task?.updateMessage(
                    androidText("$label ${snapshot.downloadedFiles}/${snapshot.totalFiles}")
                )
            }
            try {
                batch.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw IllegalStateException("$label failed: ${e.message ?: e::class.simpleName}", e)
            } finally {
                task?.clearSpeed()
            }
        }
        if (!sizesComplete(objects)) {
            throw IllegalStateException("$label incomplete: some sound files are missing or have the wrong size")
        }
        val markerJson = JSONObject()
            .put("schema", 1)
            .put("indexSha1", indexSha1)
            .put("files", objects.size)
            .put("bytes", totalBytes)
            .toString() + "\n"
        EnginePacks.writeAtomically(marker, markerJson)
        invalidateStalePreparedData(resourcesDir, force = true)
        task?.updateProgress(1f)
        task?.updateMessage(androidText("$label ${objects.size}/${objects.size}"))
        Logger.info(TAG, "Horizon audio complete: ${objects.size} files, $totalBytes bytes")
        resourcesDir
    }

    private fun parseAudioObjects(resourcesDir: File, indexFile: File): List<HorizonAudioObject> {
        val root = JSONObject(indexFile.readText())
        val objects = root.optJSONObject("objects")
            ?: throw IllegalStateException("Horizon asset-index.json has no objects")
        val assetsRoot = File(resourcesDir, "assets")
        val result = mutableListOf<HorizonAudioObject>()
        for (key in objects.keys()) {
            if (key != "minecraft/sounds.json" && !key.startsWith("minecraft/sounds/")) continue
            val entry = objects.optJSONObject(key) ?: continue
            val hash = entry.optString("hash", "").lowercase()
            val size = entry.optLong("size", -1L)
            if (!Regex("^[0-9a-f]{40}$").matches(hash) || size < 0L) {
                throw IllegalStateException("Invalid sound object in asset-index.json: $key")
            }
            val target = EnginePacks.safeZipPath(assetsRoot, key)
                ?: throw IllegalStateException("Unsafe sound object path in asset-index.json: $key")
            result += HorizonAudioObject(key, hash, size, target)
        }
        return result
    }

    private fun audioUrls(hash: String): List<String> {
        val suffix = "${hash.substring(0, 2)}/$hash"
        return listOf("$AUDIO_ROOT/$suffix", "$BMCLAPI_ASSETS_ROOT/$suffix")
    }

    private fun markerMatches(marker: File, indexSha1: String, files: Int, bytes: Long): Boolean {
        if (!marker.isFile) return false
        return runCatching {
            val json = JSONObject(marker.readText())
            json.optInt("schema", 0) == 1 &&
                json.optString("indexSha1", "").equals(indexSha1, ignoreCase = true) &&
                json.optInt("files", -1) == files &&
                json.optLong("bytes", -1L) == bytes
        }.getOrDefault(false)
    }

    private fun sizesComplete(objects: List<HorizonAudioObject>): Boolean =
        objects.all { obj ->
            obj.target.isFile && (obj.size <= 0L || obj.target.length() == obj.size)
        }

    private suspend fun findReusable(objects: List<HorizonAudioObject>): List<HorizonAudioObject> =
        withContext(Dispatchers.IO.limitedParallelism(6)) {
            coroutineScope {
                objects.map { obj ->
                    async {
                        val file = obj.target
                        val sizeOk = file.isFile && (obj.size <= 0L || file.length() == obj.size)
                        if (sizeOk && EnginePacks.fileSha1(file).equals(obj.hash, ignoreCase = true)) {
                            obj
                        } else {
                            null
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }
}
