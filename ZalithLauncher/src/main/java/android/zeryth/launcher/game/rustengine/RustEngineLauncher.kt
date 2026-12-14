package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.system.Os
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

private const val TAG = "RustEngineLauncher"

/**
 * Bridges a Zeryth install to the Starling/Horizon Rust engine activity.
 *
 * Engine contract (v0.8.0):
 * - The Java shell passes a game folder via `StarlingActivity.onStorage`;
 *   the engine uses it as cwd/HORIZON_HOME. We pass our game home through
 *   the `zeryth_rust_home` intent extra (read by the shell's sharedFolder).
 * - Launch args come from `horizon-args.txt` in the *private* dir
 *   (filesDir): one argument per line, or `NAME=value` env lines.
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
        if (!supportsVulkan(context)) {
            return@withContext "Rust Engine requires Vulkan 1.3 on this device"
        }
        runCatching {
            stageVanillaLayout(gameHome, versionDir, versionName, vanillaId)

            val privateDir = context.filesDir
            val args = mutableListOf("--name ${account?.username ?: "Steve"}")
            writeSessionFile(privateDir, account)?.let { session ->
                args += "--session-file ${session.absolutePath}"
            }
            File(privateDir, "horizon-args.txt").writeText(args.joinToString("\n") + "\n")

            val intent = Intent(context, io.github.juanluci.starling.GameActivity::class.java).apply {
                putExtra(EXTRA_HOME, gameHome.absolutePath)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            null
        }.exceptionOrNull()?.also {
            Logger.error(TAG, "Failed to launch Rust engine", it)
        }?.let { it.message ?: "Failed to launch Rust Engine" }
    }

    /**
     * The engine's preparer reads a vanilla launcher layout from the game
     * home: `versions/<id>/<id>.json` + `<id>.jar` (libraries/ and assets/
     * already live at the home root in our installs). Link the installed
     * (possibly renamed) version files into place; copy only as fallback.
     */
    private fun stageVanillaLayout(gameHome: File, versionDir: File, versionName: String, vanillaId: String) {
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
    }

    /**
     * Writes the engine session file for real accounts (Microsoft or Ely.by).
     * Local/offline accounts and unknown auth servers play offline via --name.
     * The engine refuses group/world-readable or stale session files.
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
