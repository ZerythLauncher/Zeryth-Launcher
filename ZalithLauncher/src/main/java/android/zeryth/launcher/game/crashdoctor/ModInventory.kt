package android.zeryth.launcher.game.crashdoctor

import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.mod.AllModReader
import android.zeryth.launcher.game.version.mod.DISABLED_MOD_SUFFIX
import android.zeryth.launcher.game.version.mod.LocalMod
import android.zeryth.launcher.game.version.mod.isDisabled
import android.zeryth.launcher.game.version.mod.isEnabled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 将本地模组映射为引擎无关的摘要
 */
fun LocalMod.toModSummary(): ModSummary = ModSummary(
    id = id,
    name = name,
    version = version,
    loaderLabel = loader.displayName,
    filePath = file.absolutePath,
    enabled = file.isEnabled(),
)

fun List<LocalMod>.toModSummaries(): List<ModSummary> = map { it.toModSummary() }

/**
 * 禁用指定模组 ID 的第一个已启用模组，按调用后的实际状态判定结果
 * （LocalMod.disable() 的返回值不足以区分成功改名、失败与同内容合并）
 */
suspend fun disableModByFinding(version: Version, modId: String): DisableModOutcome =
    withContext(Dispatchers.IO) {
        try {
            val mods = AllModReader(VersionFolders.MOD.getDir(version.getGameDir())).readAllLocals()
            val mod = mods.firstOrNull { it.id == modId && it.file.isEnabled() }
                ?: return@withContext DisableModOutcome.NoChange

            val wasEnabled = mod.file.isEnabled()
            val returned = mod.disable()
            val current = mod.file

            when {
                current.isDisabled() && current.exists() ->
                    DisableModOutcome.Disabled(current.absolutePath)

                returned != null && !returned.exists() -> {
                    // 同内容合并：当前文件被删除，已存在的 .disabled 副本保留
                    val twin = File("${returned.absolutePath}$DISABLED_MOD_SUFFIX")
                    if (twin.exists()) {
                        DisableModOutcome.Disabled(twin.absolutePath)
                    } else {
                        DisableModOutcome.Failed("merged file missing")
                    }
                }

                current.isEnabled() ->
                    if (!wasEnabled) DisableModOutcome.NoChange
                    else DisableModOutcome.Failed("rename failed")

                else -> DisableModOutcome.Failed("disable did not change mod file")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DisableModOutcome.Failed(e.message ?: e::class.java.simpleName)
        }
    }
