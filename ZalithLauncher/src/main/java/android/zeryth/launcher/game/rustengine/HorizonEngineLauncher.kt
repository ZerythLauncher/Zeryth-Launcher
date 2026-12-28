package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.content.Intent
import android.os.Build
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "HorizonEngineLauncher"

/**
 * Horizon 引擎启动桩（spike）：准备最小启动参数并拉起 libhorizon.so 的 NativeActivity。
 *
 * 与 Starling 的 `RustEngineLauncher.prepareAndLaunch` 对应，但本批 spike 有意省略：
 * 皮肤 staging、原生模组构建应用、launcher-config 修复、native-libs 目录等。
 * 参数文件写入 `<engineHome>/horizon-args.txt`，每行一个 argv token：
 * `--game-dir <home>`、`--resources <filesDir>/horizon-resources/26.4.1`，
 * 有可用 token 的账号时 `--session-file <path>`，否则 `--name <username|Steve>`。
 */
object HorizonEngineLauncher {

    /** Intent extra: horizon-args.txt 参数文件路径。 */
    const val EXTRA_HORIZON_ARGS_FILE = "horizon_args_file"

    /** Intent extra: 游戏目录（共享给 Java/Starling 的版本游戏目录）。 */
    const val EXTRA_HORIZON_GAME_DIR = "horizon_game_dir"

    /** Intent extra: Horizon 私有 home 目录（预留给后续 JNI 使用）。 */
    const val EXTRA_HORIZON_ENGINE_HOME = "horizon_engine_home"

    /** Zeryth H10b: the account username this game was launched with (hub status display). */
    const val EXTRA_HORIZON_ACCOUNT = "horizon_account"

    /** 清单中声明的 Horizon NativeActivity 子类（仅沉浸式全屏，无游戏逻辑）。 */
    private const val HORIZON_ACTIVITY_CLASS = "android.zeryth.launcher.engine.HorizonActivity"

    private const val ARGS_FILE_NAME = "horizon-args.txt"

    /**
     * Stage files and launch the Horizon engine activity.
     * @return null on success, otherwise a user-presentable error message.
     */
    suspend fun prepareAndLaunch(
        context: Context,
        gameHome: File,
        versionDir: File,
        versionName: String,
        vanillaId: String,
        account: Account?
    ): String? = withContext(Dispatchers.IO) {
        if (!RustEngineSupport.supports(RustEngineKind.HORIZON, vanillaId)) {
            return@withContext "Horizon Engine is not available for Minecraft $vanillaId"
        }
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull()
        if (primaryAbi != "arm64-v8a") {
            return@withContext "Horizon Engine is only available on arm64-v8a devices (detected: ${primaryAbi ?: "unknown"})"
        }
        Logger.info(TAG, "Launching Horizon engine (spike)")
        val resourcesDir = File(File(context.filesDir, "horizon-resources"), vanillaId)
        ensurePreparedResources(context, vanillaId, resourcesDir)?.let { error ->
            return@withContext error
        }
        runCatching {
            val engineHome = RustEngineLauncher.resolveEngineHome(gameHome, versionDir)
            RustEngineLauncher.stageVanillaLayout(gameHome, engineHome, versionDir, versionName, vanillaId)

            val privateDir = context.filesDir
            // 私有 home（prompt 建议的 filesDir/horizon_home；resolveEngineHome 无子目录参数）。
            val horizonHome = File(privateDir, "horizon_home").apply { mkdirs() }

            // 每行一个 argv token（与 Starling 的 sunrise-args.txt 约定一致）。
            // --home：日志/崩溃报告目录（Horizon 的 Launch API 默认取
            // HORIZON_HOME 或平台数据目录，Android 上不可靠，必须显式传入）。
            val args = mutableListOf(
                "--game-dir", engineHome.absolutePath,
                "--home", horizonHome.absolutePath,
                "--resources", resourcesDir.absolutePath
            )
            val session = RustEngineLauncher.writeSessionFile(privateDir, account)
            if (session != null) {
                args += "--session-file"
                args += session.absolutePath
            } else {
                args += "--name"
                args += account?.username ?: "Steve"
            }
            val argsText = args.joinToString("\n") + "\n"
            engineHome.mkdirs()
            val argsFile = File(engineHome, ARGS_FILE_NAME)
            argsFile.writeText(argsText)
            // 私有副本：libhorizon 的 android_main 无法安全读 intent extra
            // （horizon-client 禁用 unsafe），按 filesDir 回退路径读取。
            File(privateDir, ARGS_FILE_NAME).writeText(argsText)

            val intent = Intent().apply {
                setClassName(context.packageName, HORIZON_ACTIVITY_CLASS)
                putExtra(EXTRA_HORIZON_ARGS_FILE, argsFile.absolutePath)
                putExtra(EXTRA_HORIZON_GAME_DIR, engineHome.absolutePath)
                putExtra(EXTRA_HORIZON_ENGINE_HOME, horizonHome.absolutePath)
                putExtra(EXTRA_HORIZON_ACCOUNT, account?.username ?: "Steve")
                // The controls overlay resolves the per-version layout override
                // from this extra (same as StarlingActivity's launch intent).
                putExtra(RustEngineLauncher.EXTRA_VERSION_DIR, versionDir.absolutePath)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            null
        }.exceptionOrNull()?.also {
            Logger.error(TAG, "Failed to launch Horizon engine", it)
        }?.let { it.message ?: "Failed to launch Horizon Engine" }
    }

    /**
     * Ensure the prepared Horizon resources tree exists in filesDir from the APK
     * assets (`assets/horizon-resources/<vanillaId>/` tree). The tree is baked by CI
     * (horizon-prepare) and extracted on first launch; existing files are kept
     * (cheap resume). Returns an error message on failure (launch must not
     * continue without resources), null on success.
     */
    private fun ensurePreparedResources(
        context: Context,
        vanillaId: String,
        targetDir: File
    ): String? {
        // Zeryth H14: the exact MCPE touch texture overlay (the bedrock pack
        // under assets/minecraft/textures/gui/bedrock) is installed first and
        // checked on every launch. Existing installs from before the overlay
        // already have horizon-resources.json, so the old early return below
        // skipped it and upgrades kept the H13 fallback art. Only the small
        // overlay subtree is walked: missing files are copied (resumable,
        // existing files kept, resources and user data untouched) and the
        // overlay's version marker decides whether a pass is needed. An
        // absent or incomplete overlay fails the launch loudly instead of
        // silently rendering without textures.
        val overlayAsset = "horizon-resources/$vanillaId/$TOUCH_OVERLAY_ASSET_DIR"
        val overlayDest = File(targetDir, TOUCH_OVERLAY_ASSET_DIR)
        val overlayVersion = runCatching {
            context.assets.open("$overlayAsset/$TOUCH_OVERLAY_MARKER")
                .bufferedReader().use { it.readText().trim() }
        }.getOrNull()
        if (overlayVersion.isNullOrEmpty()) {
            return "Touch texture overlay missing from APK assets ($overlayAsset/$TOUCH_OVERLAY_MARKER)"
        }
        val expected = countAssetLeaves(context, overlayAsset)
        val installedMarker = File(overlayDest, TOUCH_OVERLAY_MARKER)
            .takeIf { it.isFile }?.readText()?.trim()
        val have = countFiles(overlayDest)
        if (installedMarker != overlayVersion || have < expected) {
            val started = System.currentTimeMillis()
            // Zeryth H16: a new overlay version replaces the files it ships;
            // only a short count with the same version resumes around them.
            val copied = extractAssetTree(
                context,
                overlayAsset,
                overlayDest,
                overwrite = installedMarker != overlayVersion
            )
            File(overlayDest, TOUCH_OVERLAY_MARKER).writeText(overlayVersion + "\n")
            Logger.info(
                TAG,
                "Installed Horizon touch textures $vanillaId: copied=$copied before=$have expected=$expected " +
                    "in ${System.currentTimeMillis() - started}ms -> ${overlayDest.absolutePath}"
            )
        }
        val after = countFiles(overlayDest)
        if (after < expected ||
            !File(overlayDest, "ui/attack.png").isFile ||
            !File(overlayDest, "gui.png").isFile
        ) {
            return "Touch texture overlay incomplete ($after/$expected files in ${overlayDest.absolutePath})"
        }
        // Zeryth H16: horizon-data.bin caches prepared assets by name and does
        // not fall back to disk for assets/ paths missing from it. Builds
        // upgraded from before H14 wrote it before the touch overlay PNGs were
        // extracted, so the HUD atlas could not read gui/bedrock sprites.
        // Tie the cache to the installed overlay version: delete the stale bin
        // once per overlay version and leave the engine to rewrite it.
        val touchCacheStamp = File(targetDir, TOUCH_CACHE_STAMP)
        val stamp = touchCacheStamp.takeIf { it.isFile }?.readText()?.trim()
        if (stamp != overlayVersion) {
            val bin = File(targetDir, "horizon-data.bin")
            val deleted = bin.isFile && bin.delete()
            // Record the overlay version only once the stale bin is gone, so a
            // failed delete is retried on the next launch.
            if (!bin.isFile) {
                touchCacheStamp.parentFile?.mkdirs()
                touchCacheStamp.writeText(overlayVersion + "\n")
            }
            Logger.info(
                TAG,
                "Invalidated Horizon prepared cache for overlay $overlayVersion " +
                    "(stamp=${stamp ?: "none"}, deleted horizon-data.bin=$deleted)"
            )
        }
        val manifest = File(targetDir, "horizon-resources.json")
        if (manifest.isFile) {
            return null
        }
        return runCatching {
            val started = System.currentTimeMillis()
            val existing = countFiles(targetDir)
            targetDir.mkdirs()
            val copied = extractAssetTree(context, "horizon-resources/$vanillaId", targetDir)
            if (!manifest.isFile) {
                throw IllegalStateException(
                    "horizon-resources.json missing after extracting assets/horizon-resources/$vanillaId (copied=$copied)"
                )
            }
            val total = countFiles(targetDir)
            Logger.info(
                TAG,
                "Extracted Horizon resources $vanillaId: copied=$copied before=$existing total=$total " +
                    "in ${System.currentTimeMillis() - started}ms -> ${targetDir.absolutePath}"
            )
            null
        }.exceptionOrNull()?.also {
            Logger.error(TAG, "Failed to extract Horizon resources for $vanillaId", it)
        }?.let { "Failed to extract Horizon resources for Minecraft $vanillaId: ${it.message ?: it::class.simpleName}" }
    }

    /** Recursively copies an APK asset folder tree; returns the number of files written. */
    private fun extractAssetTree(
        context: Context,
        assetPath: String,
        destDir: File,
        overwrite: Boolean = false
    ): Int {
        val assets = context.assets
        val entries = assets.list(assetPath) ?: return 0
        destDir.mkdirs()
        var written = 0
        for (name in entries) {
            val childAsset = "$assetPath/$name"
            val childDest = File(destDir, name)
            val nested = assets.list(childAsset)
            if (!nested.isNullOrEmpty()) {
                written += extractAssetTree(context, childAsset, childDest, overwrite)
                continue
            }
            val stream = runCatching { assets.open(childAsset) }.getOrNull()
            if (stream == null) {
                // Empty directory (or no children): create it and move on.
                childDest.mkdirs()
                continue
            }
            stream.use { input ->
                // Cheap resume: an existing file is kept, except when the
                // overlay version changed and its files must be replaced.
                if (overwrite || !childDest.isFile) {
                    childDest.parentFile?.mkdirs()
                    val part = File(childDest.parentFile, childDest.name + ".part")
                    part.outputStream().buffered().use { output -> input.copyTo(output) }
                    if (!part.renameTo(childDest)) {
                        part.copyTo(childDest, overwrite = true)
                        part.delete()
                    }
                    written++
                }
            }
        }
        return written
    }

    private fun countFiles(dir: File): Int =
        if (dir.isDirectory) dir.walkTopDown().count { it.isFile } else 0

    /** Counts leaf assets under an APK asset folder (recursive). */
    private fun countAssetLeaves(context: Context, assetPath: String): Int {
        val entries = context.assets.list(assetPath) ?: return 0
        var count = 0
        for (name in entries) {
            val child = "$assetPath/$name"
            val nested = context.assets.list(child)
            if (!nested.isNullOrEmpty()) {
                count += countAssetLeaves(context, child)
            } else {
                count++
            }
        }
        return count
    }

    /** Zeryth H14: touch overlay root inside the prepared resources tree
     *  (assets/minecraft/textures/gui/bedrock -> HUD sprites under gui/bedrock). */
    private const val TOUCH_OVERLAY_ASSET_DIR = "assets/minecraft/textures/gui/bedrock"

    /** Version marker written into the overlay by the CI fetch script. */
    private const val TOUCH_OVERLAY_MARKER = "zeryth-touch-overlay.txt"

    /** Zeryth H16: stamp tying horizon-data.bin to the installed overlay version. */
    private const val TOUCH_CACHE_STAMP = "zeryth-touch-cache.txt"
}
