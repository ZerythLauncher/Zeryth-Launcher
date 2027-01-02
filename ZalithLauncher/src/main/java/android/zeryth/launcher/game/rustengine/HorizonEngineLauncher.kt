package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.content.Intent
import android.os.Build
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.network.getSystemDnsServerAddresses
import kotlinx.coroutines.CancellationException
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

    sealed interface LaunchOutcome {
        data object Launched : LaunchOutcome
        data object Cancelled : LaunchOutcome
        data class Failed(val message: String) : LaunchOutcome
    }

    /**
     * Stage files and launch the Horizon engine activity.
     */
    suspend fun prepareAndLaunch(
        context: Context,
        gameHome: File,
        versionDir: File,
        versionName: String,
        vanillaId: String,
        account: Account?,
        task: Task? = null,
        confirmJarDownloads: suspend (List<HorizonModJars.MissingJar>) -> Boolean = { true }
    ): LaunchOutcome = withContext(Dispatchers.IO) {
        if (!RustEngineSupport.supports(RustEngineKind.HORIZON, vanillaId)) {
            return@withContext LaunchOutcome.Failed("Horizon Engine is not available for Minecraft $vanillaId")
        }
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull()
        if (primaryAbi != "arm64-v8a") {
            return@withContext LaunchOutcome.Failed("Horizon Engine is only available on arm64-v8a devices (detected: ${primaryAbi ?: "unknown"})")
        }
        Logger.info(TAG, "Launching Horizon engine (spike)")
        val result = runCatching {
            val manifest = EnginePacks.fetchManifest(context)
            val enginePackDir = EnginePacks.ensureEnginePack(context, manifest, "horizon", primaryAbi, task)
            val wasmStd = File(enginePackDir, "horizon-wasm-std.wasm")
            if (!wasmStd.isFile) {
                throw IllegalStateException("Horizon engine pack is missing horizon-wasm-std.wasm")
            }
            val resourcesDir = File(File(context.filesDir, "horizon-resources"), vanillaId)
            HorizonDownloads.ensureResources(context, manifest, vanillaId, task)
            HorizonDownloads.ensureAudio(context, resourcesDir, task)
            val engineHome = RustEngineLauncher.resolveEngineHome(gameHome, versionDir)
            RustEngineLauncher.stageVanillaLayout(gameHome, engineHome, versionDir, versionName, vanillaId)

            val privateDir = context.filesDir
            // 私有 home（prompt 建议的 filesDir/horizon_home；resolveEngineHome 无子目录参数）。
            val horizonHome = File(privateDir, "horizon_home").apply { mkdirs() }
            // Android has no game executable beside horizon-wasm-std.wasm
            // (current_exe() is app_process); stage the pack's shared std
            // member into --home, where horizon-mod-wasm reads it.
            wasmStd.copyTo(File(horizonHome, wasmStd.name), overwrite = true)
            // Android has no /etc/resolv.conf; write the active network's DNS servers
            // (plus public fallbacks) where the engine's SRV resolver reads them, so
            // servers behind `_minecraft._tcp` SRV records resolve and connect.
            writeResolvConf(horizonHome)

            // Original Java jars ([[jar]] in mod manifests) live under --home/jars.
            // The engine never downloads them and a missing jar for a native mod
            // aborts startup, so fetch them before launching.
            val missingJars = HorizonModJars.findMissing(engineHome, horizonHome)
            if (missingJars.isNotEmpty()) {
                if (!confirmJarDownloads(missingJars)) {
                    return@withContext LaunchOutcome.Cancelled
                }
                val failures = HorizonModJars.downloadAll(horizonHome, missingJars, task)
                val fatal = failures.firstOrNull { it.first.native }
                if (fatal != null) {
                    val (jar, error) = fatal
                    throw IllegalStateException(
                        "Could not download Java jar ${jar.id} ${jar.version} required by " +
                            jar.owners.joinToString(", ") + ": " +
                            (error.message ?: error::class.simpleName)
                    )
                }
                failures.forEach { (jar, error) ->
                    Logger.warning(
                        TAG,
                        "Horizon mod jar ${jar.id} ${jar.version} failed; content-only mods may be refused",
                        error
                    )
                }
            }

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
        }
        val failure = result.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) {
            Logger.error(TAG, "Failed to launch Horizon engine", failure)
            return@withContext LaunchOutcome.Failed(
                failure.message ?: "Failed to launch Horizon Engine"
            )
        }
        LaunchOutcome.Launched
    }

    /**
     * Writes `<home>/resolv.conf` for the Horizon engine's SRV resolver. Android has no
     * /etc/resolv.conf; the engine reads this file (HORIZON_RESOLV_CONF) on Android.
     * Mirrors the Java launcher's resolv.conf: the active network's DNS servers plus
     * public fallbacks, keeping link-local addresses out.
     */
    private fun writeResolvConf(home: File) {
        runCatching {
            val servers = LinkedHashSet<String>()
            getSystemDnsServerAddresses()
                ?.filterNot {
                    it.startsWith("fe80:", ignoreCase = true) ||
                        it.startsWith("fec0:", ignoreCase = true) ||
                        it.startsWith("169.254.")
                }
                ?.let { servers.addAll(it) }
            if (java.util.Locale.getDefault().displayName != java.util.Locale.CHINA.displayName) {
                servers.add("1.1.1.1")
                servers.add("1.0.0.1")
            } else {
                servers.add("223.5.5.5")
                servers.add("119.29.29.29")
            }
            val text = servers.joinToString(separator = "\n") { "nameserver $it" } + "\n"
            val file = File(home, "resolv.conf")
            if (!file.exists() || file.readText() != text) {
                file.writeText(text)
            }
        }.onFailure {
            Logger.warning(TAG, "Failed to write Horizon resolv.conf", it)
        }
    }

}
