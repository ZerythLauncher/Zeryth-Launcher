package android.zeryth.launcher.viewmodel

import android.zeryth.launcher.setting.launcherMMKV
import android.zeryth.launcher.utils.GSON
import android.zeryth.launcher.utils.logging.Logger

private const val TAG = "VulkanCheckCache"

// 与 VulkanCheckerViewModel 中的 KEY_VULKAN_CHECK_RECORD 保持一致
private const val KEY = "vulkanCheckRecord"

/**
 * 只读镜像 VulkanCheckerViewModel 缓存的 Vulkan 检测记录。
 * 解码逻辑刻意与 VulkanCheckerViewModel.loadRecord 保持一致（不做重构，降低风险），
 * 修改 MMKV key 或记录格式时需同步更新两边。
 */
object VulkanCheckCache {
    fun read(): VulkanCheckRecord? {
        val json = launcherMMKV().getString(KEY, null) ?: return null
        return runCatching {
            GSON.fromJson(json, VulkanCheckRecord::class.java)
        }.onFailure { e ->
            Logger.warning(TAG, "Failed to read vulkan check record", e)
        }.getOrNull()
    }
}
