package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.system.Os
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.game.version.installed.VersionConfig
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

private const val TAG = "RustEngineLauncher"

/**
 * Bridges a Zeryth install to the Starling/Sunrise Rust engine activity.
 *
 * Engine contract (v0.8.0):
 * - The Java shell passes a game folder via `StarlingActivity.onStorage`;
 *   the engine uses it as cwd/HORIZON_HOME and game dir. We pass the
 *   version's own game dir (isolation/custom-path aware, mirroring
 *   `Version.getGameDir()`) through the `zeryth_rust_home` intent extra, so
 *   saves/resourcepacks/shaderpacks/screenshots/options.txt are shared
 *   with the Java engine instead of living in a Starling-only folder.
 *   `versions/`, `libraries/` and `assets/` are created as real folders
 *   in the game dir when it differs (symlinks cannot be created on
 *   shared storage; the v0.8.0 preparer downloads official files into
 *   the private dir and does not read this layout).
 * - Launch args come from `sunrise-args.txt` in the *private* dir
 *   (filesDir): one argv token per line (`--name` and its value are
 *   separate lines; a line like `--name Steve` is a single unknown
 *   token and the engine exits with a usage error), or `NAME=value`
 *   env lines.
 * - Account: `--session-file PATH` to a JSON
 *   {name, uuid, access_token, user_type: "msa"|"ely", xuid?} that must be
 *   owner-only (0600) and fresh; `--name` alone plays offline.
 * - Prepared resources live under the private dir (`--resources` default);
 *   the engine's own first-run flow prepares them from the vanilla layout
 *   at the game home (versions/<id>/<id>.{json,jar}, libraries/, assets/),
 *   which our installer already produces — we only stage the 26.3 links.
 */
object RustEngineLauncher {

    /** Intent extra carrying the game home; keep in sync with StarlingActivity. */
    const val EXTRA_HOME = "zeryth_rust_home"

    private const val VULKAN_1_3_FEATURE = "android.hardware.vulkan.version"
    private const val VULKAN_1_3_VERSION = 0x400003

    fun supportsVulkan(context: Context): Boolean =
        context.packageManager.hasSystemFeature(VULKAN_1_3_FEATURE, VULKAN_1_3_VERSION)

    /**
     * Stage files and launch the engine activity.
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
        if (!RustEngineSupport.supports(vanillaId)) {
            return@withContext "Rust Engine is not available for Minecraft $vanillaId"
        }
        // No hard Vulkan gate: the engine's Auto backend order tries Vulkan
        // first and falls back to OpenGL/GLES when no Vulkan adapter opens,
        // so launching is always attempted and fails gracefully in-engine.
        Logger.info(TAG, "Launching Rust engine (Vulkan 1.3 present: ${supportsVulkan(context)})")
        runCatching {
            val engineHome = resolveEngineHome(gameHome, versionDir)
            stageVanillaLayout(gameHome, engineHome, versionDir, versionName, vanillaId)

            val privateDir = context.filesDir
            // Native-mods folder the engine loads compiled libraries from.
            File(privateDir, "native-libs").mkdirs()
            // One argv token per line: "--name Steve" on a single line is
            // one unknown token to the engine, which then exits at once.
            val args = mutableListOf("--name", account?.username ?: "Steve")
            writeSessionFile(privateDir, account)?.let { session ->
                args += "--session-file"
                args += session.absolutePath
            }
            File(privateDir, "sunrise-args.txt").writeText(args.joinToString("\n") + "\n")
            // Per-instance native mod build: stage the engine's global choice
            // (files/native/current) from this version's config. The shell's
            // NativeMods.chosen still validates stamp/version/crash-count, so a
            // stale selection falls back to the embedded library on its own.
            val nativeModBuild = VersionConfig.parseConfig(versionDir).nativeModBuild
            if (nativeModBuild.isNotBlank()) {
                val nativeDir = File(privateDir, "native")
                runCatching {
                    nativeDir.mkdirs()
                    File(nativeDir, "current").writeText(nativeModBuild)
                    // An explicit selection resets the crash counter/set-aside notice.
                    File(nativeDir, "starts").delete()
                    File(nativeDir, "notice").delete()
                    Logger.info(TAG, "Staged native mod build: $nativeModBuild")
                }.onFailure {
                    Logger.warning(TAG, "Could not stage native mod build $nativeModBuild", it)
                }
            }
            // Recorded for non-Activity callers (the engine's documents
            // provider runs in its own process and cannot see the intent
            // extra): StarlingActivity.sharedFolder falls back to this file.
            runCatching { File(privateDir, "zeryth-engine-home.txt").writeText(engineHome.absolutePath) }

            val intent = Intent(context, io.github.juanluci.starling.GameActivity::class.java).apply {
                putExtra(EXTRA_HOME, engineHome.absolutePath)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            null
        }.exceptionOrNull()?.also {
            Logger.error(TAG, "Failed to launch Rust engine", it)
        }?.let { it.message ?: "Failed to launch Rust Engine" }
    }

    /**
     * The version's game dir, mirroring `Version.getGameDir()`: version
     * folder when isolated, custom path when set, else the game home.
     * This is what makes saves/packs/shaders/screenshots shared with Java.
     */
    fun resolveEngineHome(gameHome: File, versionDir: File): File {
        val config = VersionConfig.parseConfig(versionDir)
        return when {
            config.isIsolation() -> versionDir
            config.customPath.isNotEmpty() -> File(config.customPath)
            else -> gameHome
        }
    }

    /**
     * Alias the installed (possibly renamed) version files to the plain
     * vanilla id at the game home: `versions/<id>/<id>.json` + `<id>.jar`
     * (link, copy only as fallback — shared storage denies symlinks).
     * When the engine home differs (isolated/custom), create real
     * versions/libraries/assets folders there; the v0.8.0 preparer
     * downloads official files into the private dir regardless.
     */
    private fun stageVanillaLayout(
        gameHome: File,
        engineHome: File,
        versionDir: File,
        versionName: String,
        vanillaId: String
    ) {
        val targetDir = File(gameHome, "versions/$vanillaId")
        for (ext in listOf("json", "jar")) {
            val src = File(versionDir, "$versionName.$ext")
            val dst = File(targetDir, "$vanillaId.$ext")
            if (!src.isFile || dst.exists()) continue
            dst.parentFile?.mkdirs()
            runCatching {
                Files.createSymbolicLink(dst.toPath(), src.toPath())
            }.onFailure {
                src.inputStream().use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                }
            }
            Logger.info(TAG, "Staged $dst")
        }

        if (engineHome.absolutePath != gameHome.absolutePath) {
            // Symlinking the trees from the game home cannot work on
            // shared storage (FUSE denies symlink creation), and the
            // v0.8.0 preparer does not read a game-home layout: it
            // downloads the official files into the private dir. Create
            // real folders so the game dir has the vanilla shape, and
            // let the engine populate what it needs itself.
            for (name in listOf("versions", "libraries", "assets")) {
                File(engineHome, name).mkdirs()
            }
        }

        // Shared content folders (vanilla names): created here so both
        // engines see the same saves/packs/shaders/screenshots immediately.
        for (name in listOf("saves", "resourcepacks", "shaderpacks", "screenshots")) {
            File(engineHome, name).mkdirs()
        }
    }

    /**
     * Writes the engine session file for real accounts (Microsoft or Ely.by).
     * Local/offline accounts and unknown auth servers play offline via --name:
     * for local accounts that still syncs identity, since both engines derive
     * the vanilla offline UUID from the name (MD5 "OfflinePlayer:<name>").
     * Other auth servers cannot sync a session — the engine's join only
     * speaks the Microsoft and Ely.by endpoints. The engine refuses
     * group/world-readable or stale (>120s) session files, and deletes the
     * file after reading it, so it is rewritten on every launch.
     */
    private fun writeSessionFile(privateDir: File, account: Account?): File? {
        if (account == null || account.isLocalAccount()) return null
        val token = account.accessToken
        if (token.isBlank() || token == "0") return null

        val userType = when {
            account.isMicrosoftAccount() -> "msa"
            account.otherBaseUrl?.contains("ely.by") == true -> "ely"
            else -> return null
        }

        val session = JSONObject().apply {
            put("name", account.username)
            put("uuid", account.profileId)
            put("access_token", token)
            put("user_type", userType)
            account.xUid?.takeIf { it.isNotBlank() && it != "0" }?.let { put("xuid", it) }
        }

        val file = File(privateDir, "zeryth-session.json")
        file.writeText(session.toString())
        runCatching { Os.chmod(file.absolutePath, 384) } // 0600
        return file
    }
}
