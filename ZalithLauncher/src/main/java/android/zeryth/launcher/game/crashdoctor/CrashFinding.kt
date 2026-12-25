package android.zeryth.launcher.game.crashdoctor

enum class CrashCause {
    MIXIN_FAILURE,
    NO_SUCH_METHOD,
    NO_CLASS_DEF_FOUND,
    MISSING_DEPENDENCY,
    WRONG_JAVA_VERSION,
    OUT_OF_MEMORY,
    DUPLICATE_MOD_ID,
    WRONG_MINECRAFT_VERSION,
    WRONG_MOD_LOADER,
    RENDERER_INCOMPATIBLE,
    JAVA_VERSION_MISMATCH,
    LOW_MEMORY_ALLOCATION,
    RENDERER_FAILURE,
    INVALID_JVM_ARGUMENTS,
    UNKNOWN_CRASH,
    VULKAN_UNSUPPORTED,
}

sealed interface CrashFix {
    data class DisableMod(val modId: String) : CrashFix
    data object LaunchAnyway : CrashFix
    data object ShareLogs : CrashFix
    data object None : CrashFix
}

data class CrashFinding(
    val cause: CrashCause,
    val subject: String,
    val evidence: List<String>,
    val fix: CrashFix = CrashFix.None,
)

data class ModSummary(
    val id: String,
    val name: String,
    val version: String?,
    val loaderLabel: String,
    val filePath: String,
    val enabled: Boolean,
    val minecraftDepends: String? = null,
    val supportedLoaders: List<String> = emptyList(),
)

data class InstanceConfig(
    val rendererLabel: String? = null,
    val rendererMinMinecraft: String? = null,
    val rendererMaxMinecraft: String? = null,
    val javaMajorVersion: Int? = null,
    val memoryMb: Int? = null,
    val vulkanSupported: Boolean? = null,
    val needsVulkan: Boolean = false,
)

sealed interface DisableModOutcome {
    data class Disabled(val resultingPath: String) : DisableModOutcome
    data object NoChange : DisableModOutcome
    data class Failed(val reason: String) : DisableModOutcome
}

sealed interface ConfigFixOutcome {
    data object Applied : ConfigFixOutcome
    data class Failed(val reason: String) : ConfigFixOutcome
}

/**
 * 批量禁用/启用模组的结果计数
 */
data class BulkModToggleResult(
    val succeeded: Int,
    val failed: Int,
)

sealed interface CrashDoctorState {
    data object Loading : CrashDoctorState
    data object Clean : CrashDoctorState
    data class Findings(
        val findings: List<CrashFinding>,
        val inventoryAvailable: Boolean = true,
        val fixResults: Map<String, DisableModOutcome> = emptyMap(),
    ) : CrashDoctorState
    data class Error(val message: String) : CrashDoctorState
}
