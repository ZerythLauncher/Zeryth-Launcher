package android.zeryth.launcher.game.crashdoctor

import android.content.Context
import android.zeryth.launcher.components.jre.Jre
import android.zeryth.launcher.game.addons.modloader.ModLoader
import android.zeryth.launcher.game.multirt.RuntimesManager
import android.zeryth.launcher.game.renderer.Renderers
import android.zeryth.launcher.game.renderer.loadRenderer
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.installed.VersionInfoParser
import android.zeryth.launcher.game.version.installed.hasVulkanBackend
import android.zeryth.launcher.game.version.mod.AllModReader
import android.zeryth.launcher.game.version.mod.DISABLED_MOD_SUFFIX
import android.zeryth.launcher.game.version.mod.LocalMod
import android.zeryth.launcher.game.version.mod.enabledMod
import android.zeryth.launcher.game.version.mod.isDisabled
import android.zeryth.launcher.game.version.mod.isEnabled
import android.zeryth.launcher.game.versioninfo.models.GameManifest
import android.zeryth.launcher.setting.GameSettings
import android.zeryth.launcher.setting.RendererSettings
import android.zeryth.launcher.setting.unit.getOrMin
import android.zeryth.launcher.ui.screens.content.versions.elements.StatefulVersionConfig
import android.zeryth.launcher.utils.GSON
import android.zeryth.launcher.utils.device.normalizeMcVersion
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.platform.getMaxMemoryForSettings
import android.zeryth.launcher.viewmodel.VulkanCheckCache
import com.google.gson.JsonParser
import com.moandjiezana.toml.Toml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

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

            disableLocalMod(mod)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DisableModOutcome.Failed(e.message ?: e::class.java.simpleName)
        }
    }

/**
 * 按禁用后的实际文件状态判定结果（调用方需保证已处于 IO 线程）
 * （LocalMod.disable() 的返回值不足以区分成功改名、失败与同内容合并）
 */
private suspend fun disableLocalMod(mod: LocalMod): DisableModOutcome {
    return try {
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

/**
 * 按启用后的实际文件状态判定是否成功（调用方需保证已处于 IO 线程）
 */
private suspend fun enableLocalMod(mod: LocalMod): Boolean {
    return try {
        val returned = mod.enable()
        when {
            mod.file.isEnabled() && mod.file.exists() -> true

            returned != null && !returned.exists() -> {
                // 同内容合并：当前（禁用）文件被删除，已存在的启用副本保留
                enabledMod(returned).exists()
            }

            else -> false
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }
}

/**
 * 禁用实例中所有已启用的本地模组
 */
suspend fun disableAllMods(version: Version): BulkModToggleResult =
    withContext(Dispatchers.IO) {
        val mods = AllModReader(VersionFolders.MOD.getDir(version.getGameDir())).readAllLocals()
        var succeeded = 0
        var failed = 0
        for (mod in mods.filter { it.file.isEnabled() }) {
            when (disableLocalMod(mod)) {
                is DisableModOutcome.Disabled -> succeeded++
                is DisableModOutcome.Failed -> failed++
                DisableModOutcome.NoChange -> Unit
            }
        }
        BulkModToggleResult(succeeded, failed)
    }

/**
 * 重新启用实例中所有已禁用的本地模组
 */
suspend fun enableAllMods(version: Version): BulkModToggleResult =
    withContext(Dispatchers.IO) {
        val mods = AllModReader(VersionFolders.MOD.getDir(version.getGameDir())).readAllLocals()
        var succeeded = 0
        var failed = 0
        for (mod in mods.filter { it.file.isDisabled() }) {
            if (enableLocalMod(mod)) succeeded++ else failed++
        }
        BulkModToggleResult(succeeded, failed)
    }

/**
 * 提取实例的 Minecraft 版本号（仅接受纯版本号，如 1.20.1）
 */
fun Version.crashDoctorMinecraftVersion(): String? {
    val candidate = getVersionInfo()?.minecraftVersion ?: getVersionName()
    val trimmed = candidate.trim()
    return trimmed.takeIf { Regex("""^\d+\.\d+(\.\d+)?$""").matches(it) }
}

/**
 * 提取实例的主加载器显示名称
 */
fun Version.crashDoctorLoaderLabel(): String? =
    getVersionInfo()?.primaryLoader?.loader?.displayName?.takeIf { it.isNotBlank() }

/**
 * 在 IO 线程将本地模组映射为摘要，并读取 jar 内的 Minecraft 依赖与支持加载器
 */
suspend fun List<LocalMod>.toModSummariesWithMetadata(): List<ModSummary> =
    withContext(Dispatchers.IO) {
        map { it.toModSummary().withJarMetadata() }
    }

/**
 * 从模组 jar 的元数据文件中读取 Minecraft 依赖版本与支持的加载器
 */
private fun ModSummary.withJarMetadata(): ModSummary {
    val file = File(filePath)
    if (!file.isFile) return this
    val loaders = mutableSetOf<String>()
    var minecraftDepends: String? = null
    runCatching {
        ZipFile(file).use { zip ->
            fun entryText(name: String): String? {
                val entry = zip.getEntry(name) ?: return null
                if (entry.size > 1_048_576) return null
                return zip.getInputStream(entry).bufferedReader().use { it.readText() }
            }

            if (zip.getEntry("fabric.mod.json") != null) {
                loaders += "Fabric"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("fabric.mod.json")?.let { parseFabricMinecraft(it) }
                    }.getOrNull()
                }
            }
            if (zip.getEntry("quilt.mod.json") != null) {
                loaders += "Quilt"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("quilt.mod.json")?.let { parseQuiltMinecraft(it) }
                    }.getOrNull()
                }
            }
            if (zip.getEntry("META-INF/mods.toml") != null) {
                loaders += "Forge"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("META-INF/mods.toml")?.let { parseTomlMinecraft(it, id) }
                    }.getOrNull()
                }
            }
            if (zip.getEntry("META-INF/neoforge.mods.toml") != null) {
                loaders += "NeoForge"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("META-INF/neoforge.mods.toml")?.let { parseTomlMinecraft(it, id) }
                    }.getOrNull()
                }
            }
            if (zip.getEntry("mcmod.info") != null) {
                loaders += "Forge"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("mcmod.info")?.let { parseMcmodInfo(it) }
                    }.getOrNull()
                }
            }
            if (zip.getEntry("litemod.json") != null) {
                loaders += "LiteLoader"
                if (minecraftDepends == null) {
                    minecraftDepends = runCatching {
                        entryText("litemod.json")?.let { parseLitemod(it) }
                    }.getOrNull()
                }
            }
        }
    }
    return copy(
        minecraftDepends = minecraftDepends,
        supportedLoaders = loaders.toList(),
    )
}

/** 解析 fabric.mod.json 的 depends.minecraft */
private fun parseFabricMinecraft(text: String): String? = runCatching {
    val root = JsonParser.parseString(text).asJsonObject
    val depends = root.get("depends")?.takeIf { it.isJsonObject }?.asJsonObject
        ?: return@runCatching null
    val minecraft = depends.get("minecraft") ?: return@runCatching null
    when {
        minecraft.isJsonPrimitive -> minecraft.asString
        minecraft.isJsonArray -> minecraft.asJsonArray
            .firstOrNull { it.isJsonPrimitive }?.asString
        else -> null
    }
}.getOrNull()

/** 解析 quilt.mod.json 的 quilt_loader.depends 中的 minecraft 版本 */
private fun parseQuiltMinecraft(text: String): String? = runCatching {
    val root = JsonParser.parseString(text).asJsonObject
    val depends = root.get("quilt_loader")?.takeIf { it.isJsonObject }?.asJsonObject
        ?.get("depends") ?: return@runCatching null
    if (depends.isJsonArray) {
        val mc = depends.asJsonArray.firstOrNull { element ->
            element.isJsonObject &&
                element.asJsonObject.get("id")?.takeIf { it.isJsonPrimitive }?.asString == "minecraft"
        }?.asJsonObject ?: return@runCatching null
        val versions = mc.get("versions") ?: mc.get("value")
        when {
            versions == null -> null
            versions.isJsonPrimitive -> versions.asString
            versions.isJsonArray -> versions.asJsonArray
                .firstOrNull { it.isJsonPrimitive }?.asString
            else -> null
        }
    } else if (depends.isJsonObject) {
        val minecraft = depends.asJsonObject.get("minecraft") ?: return@runCatching null
        when {
            minecraft.isJsonPrimitive -> minecraft.asString
            minecraft.isJsonObject -> {
                val versions = minecraft.asJsonObject.get("versions")
                when {
                    versions == null -> null
                    versions.isJsonPrimitive -> versions.asString
                    versions.isJsonArray -> versions.asJsonArray
                        .firstOrNull { it.isJsonPrimitive }?.asString
                    else -> null
                }
            }
            else -> null
        }
    } else {
        null
    }
}.getOrNull()

/** 解析 mods.toml 的 dependencies 中 modId 为 minecraft 的 versionRange */
private fun parseTomlMinecraft(text: String, modId: String): String? = runCatching {
    val toml = Toml().read(text)
    val flatDependencies = runCatching {
        toml.getTables("dependencies")?.mapNotNull {
            runCatching { it.toMap() }.getOrNull()
        }.orEmpty()
    }.getOrNull().orEmpty()
    val nestedDependencies = runCatching {
        toml.getTable("dependencies")?.getTables(modId)?.mapNotNull {
            runCatching { it.toMap() }.getOrNull()
        }.orEmpty()
    }.getOrNull().orEmpty()
    (flatDependencies + nestedDependencies)
        .firstOrNull { it["modId"] == "minecraft" }
        ?.get("versionRange") as? String
}.getOrNull()

/** 解析 mcmod.info 的 modList[0].mcversion */
private fun parseMcmodInfo(text: String): String? = runCatching {
    val root = JsonParser.parseString(text).asJsonObject
    val modList = root.get("modList")?.takeIf { it.isJsonArray }?.asJsonArray
        ?: return@runCatching null
    val first = modList.firstOrNull { it.isJsonObject }?.asJsonObject
        ?: return@runCatching null
    first.get("mcversion")?.takeIf { it.isJsonPrimitive }?.asString
        ?.takeIf { it.isNotBlank() }
}.getOrNull()

/** 解析 litemod.json 的 mcversion */
private fun parseLitemod(text: String): String? = runCatching {
    JsonParser.parseString(text).asJsonObject
        .get("mcversion")?.takeIf { it.isJsonPrimitive }?.asString
        ?.takeIf { it.isNotBlank() }
}.getOrNull()

/**
 * 解析崩溃诊断所需的实例配置（渲染器名称及 Minecraft 版本范围、Java 大版本、内存分配）。
 * @param includeRendererRange 为 false 时完全跳过渲染器解析：
 * 启动流程的 checkRendererSupport 已在启动前负责渲染器校验，诊断流程不应重复执行或重复弹窗。
 * @param includeVulkan 为 true 时读取缓存的 Vulkan 检测记录，用于提示“需要 Vulkan 但设备不支持”；
 * 绝不实时探测（缓存缺失时 VulkanCheckerViewModel.ensureSupported 会拉起检测 UI）。
 */
suspend fun Version.crashDoctorInstanceConfig(
    context: Context,
    includeRendererRange: Boolean,
    includeVulkan: Boolean = false,
): InstanceConfig = withContext(Dispatchers.IO) {
    var rendererLabel: String? = null
    var minMc: String? = null
    var maxMc: String? = null

    if (includeRendererRange) {
        // 镜像启动流程的渲染器解析：Renderers.setCurrentRenderer + LoadedRenderer 版本范围
        // （参见 GameLaunchFlow.checkRendererSupport）；
        // SFPEW 兼容层开启时隐藏最低版本要求（对 fpeProvided 的近似处理）
        runCatching {
            val renderer = Renderers.setCurrentRenderer(getRenderer())
            val loaded = loadRenderer(renderer, this@crashDoctorInstanceConfig)
            Triple(
                renderer.getRendererName().takeIf { it.isNotBlank() },
                if (loaded.sfpewLayerEnabled == true) null else loaded.getMinMCVersion(),
                loaded.getMaxMCVersion(),
            )
        }.getOrNull()?.let { (label, minVersion, maxVersion) ->
            rendererLabel = label
            minMc = minVersion
            maxMc = maxVersion
        }
    }

    val javaMajor = resolveCrashDoctorJavaMajor()
    val memoryMb = runCatching { getRamAllocation(context) }.getOrNull()

    var vulkanSupported: Boolean? = null
    var needsVulkan = false
    if (includeVulkan) {
        // 仅读取缓存的 Vulkan 检测记录，绝不实时探测（实时探测会弹出检测 UI）。
        // 驱动变更/失效校验由 VulkanCheckerViewModel 负责；诊断只给出保守提示。
        val record = runCatching { VulkanCheckCache.read() }.getOrNull()
        if (record != null) {
            needsVulkan = runCatching { hasVulkanBackend() }.getOrDefault(false)
            if (needsVulkan) {
                // 镜像 VulkanCheckerViewModel.ensureSupported：先用 normalizeMcVersion 归一化
                val mcForVulkan = normalizeMcVersion(
                    crashDoctorMinecraftVersion() ?: getVersionName()
                )
                vulkanSupported = runCatching { record.isSupported(mcForVulkan) }.getOrNull()
            }
        }
    }

    InstanceConfig(
        rendererLabel = rendererLabel,
        rendererMinMinecraft = minMc,
        rendererMaxMinecraft = maxMc,
        javaMajorVersion = javaMajor,
        memoryMb = memoryMb,
        vulkanSupported = vulkanSupported,
        needsVulkan = needsVulkan,
    )
}

/**
 * 解析实例的 Java 大版本，镜像 GameLauncher.getRuntime 的解析流程
 * （不调用其私有实现，以避免引入启动器 Activity 依赖）：
 * 版本独立运行环境 → 全局运行环境 → 内置 JRE 8 回退 → 自动选择。
 */
private fun Version.resolveCrashDoctorJavaMajor(): Int? = runCatching {
    val versionRuntime = getJavaRuntime()
    var runtime = versionRuntime.ifEmpty { GameSettings.javaRuntime.getValue() }

    if (!RuntimesManager.isRuntimeExists(runtime)) {
        // 与 getRuntime 一致：运行环境不存在时回退到内置 Internal-8，并继续执行下方的自动选择逻辑（不提前返回）
        runtime = Jre.JRE_8.jreName
    } else if (versionRuntime.isNotEmpty()) {
        // 与 getRuntime 一致：版本独立设置的运行环境有效时直接选用
        return@runCatching RuntimesManager.forceReload(runtime).javaVersion.takeIf { it > 0 }
    }

    val pickedRuntime = RuntimesManager.forceReload(runtime)
    if (GameSettings.autoPickJavaRuntime.getValue()) {
        val targetJavaVersion = when (getVersionInfo()?.primaryLoader?.loader) {
            ModLoader.BABRIC -> 17 // 与 getRuntime 一致：Babric 推荐使用 17
            else -> manifestMajorVersion()
                ?: JavaLogAnalyser.requiredJavaMajor(crashDoctorMinecraftVersion())
                ?: 8
        }
        if (pickedRuntime.javaVersion == 0 || pickedRuntime.javaVersion < targetJavaVersion) {
            RuntimesManager.getNearestJreName(targetJavaVersion)?.let { fallback ->
                return@runCatching RuntimesManager.forceReload(fallback).javaVersion.takeIf { it > 0 }
            }
        }
    }
    pickedRuntime.javaVersion.takeIf { it > 0 }
}.getOrNull()

/**
 * 从版本推导启动清单（GameManifest）声明的 Java 大版本。
 * 镜像 GameLauncher.launch 的清单解析路径：优先解析已携带的 launchManifest JSON，
 * 否则通过 VersionInfoParser 合并版本 JSON 与继承清单。
 */
private fun Version.manifestMajorVersion(): Int? = runCatching {
    val manifest = launchManifest?.let { json ->
        runCatching { GSON.fromJson(json, GameManifest::class.java) }.getOrNull()
    } ?: VersionInfoParser(this).setInheriting().build()
    manifest.javaVersion?.majorVersion
}.getOrNull()

/**
 * 规划指定问题列表对应的实例配置修正：
 * 在 IO 线程从运行环境、渲染器注册表与全局设置解析快照，再交给纯规划器计算。
 * Rust 引擎实例不产生配置修正。
 */
suspend fun Version.planCrashDoctorConfigFixes(
    context: Context,
    findings: List<CrashFinding>,
): List<ConfigFix> = withContext(Dispatchers.IO) {
    if (isRustEngine()) return@withContext emptyList()
    if (findings.isEmpty()) return@withContext emptyList()

    val causes = findings.map { it.cause }.toSet()
    val needsJava = CrashCause.JAVA_VERSION_MISMATCH in causes
    val needsMemory = CrashCause.LOW_MEMORY_ALLOCATION in causes
    val needsRenderer = CrashCause.RENDERER_INCOMPATIBLE in causes
    if (!needsJava && !needsMemory && !needsRenderer) return@withContext emptyList()

    val mcVersion = crashDoctorMinecraftVersion()
    val config = getVersionConfig()

    val globalJavaRuntime = runCatching { GameSettings.javaRuntime.getValue() }.getOrDefault("")
    val globalMemoryMb = runCatching { GameSettings.ramAllocation.getOrMin() }.getOrDefault(0)
    val globalRendererId = runCatching { RendererSettings.renderer.getValue() }.getOrDefault("")

    val runtimes = if (needsJava) {
        runCatching {
            RuntimesManager.getRuntimes().map { runtime ->
                RuntimeSnapshot(
                    name = runtime.name,
                    javaVersion = runtime.javaVersion,
                    isCompatible = runtime.isCompatible(),
                )
            }
        }.getOrDefault(emptyList())
    } else {
        emptyList()
    }

    val renderers = if (needsRenderer) {
        Renderers.getRenderers().mapNotNull { renderer ->
            runCatching {
                val loaded = loadRenderer(renderer, this@planCrashDoctorConfigFixes)
                RendererSnapshot(
                    id = renderer.getUniqueIdentifier(),
                    label = renderer.getRendererName(),
                    minMcVersion = if (loaded.sfpewLayerEnabled == true) {
                        null
                    } else {
                        loaded.getMinMCVersion()
                    },
                    maxMcVersion = loaded.getMaxMCVersion(),
                )
            }.getOrNull()
        }
    } else {
        emptyList()
    }

    val deviceCapMb = if (needsMemory) {
        runCatching { getMaxMemoryForSettings(context) }.getOrDefault(0)
    } else {
        0
    }

    val instanceConfig = runCatching {
        crashDoctorInstanceConfig(
            context = context,
            includeRendererRange = needsRenderer,
            includeVulkan = false,
        )
    }.getOrNull() ?: InstanceConfig()

    val globalRendererLabel = renderers.firstOrNull { it.id == globalRendererId }?.label
    val effectiveRendererId = getRenderer()

    CrashDoctorFixPlanner.plan(
        findings = findings,
        instanceConfig = instanceConfig,
        mcVersion = mcVersion,
        config = ConfigSnapshot(
            javaRuntime = config.javaRuntime,
            renderer = config.renderer,
            ramAllocation = config.ramAllocation,
        ),
        effectiveJavaRuntimeName = config.javaRuntime.ifEmpty { globalJavaRuntime },
        effectiveRendererId = effectiveRendererId,
        runtimes = runtimes,
        renderers = renderers,
        globals = ConfigGlobals(
            javaRuntimeName = globalJavaRuntime,
            memoryMb = globalMemoryMb,
            rendererId = globalRendererId,
            rendererLabel = globalRendererLabel,
        ),
        deviceCapMb = deviceCapMb,
    )
}

/**
 * 在 IO 线程将配置修正写入实例的 version.config：
 * 通过 [StatefulVersionConfig] 修改字段、packInto 回原对象后 saveWithThrowable；
 * 保存失败时恢复原值并返回每条修正的失败原因。
 */
suspend fun applyCrashDoctorConfigFixes(
    version: Version,
    fixes: List<ConfigFix>,
): List<Pair<ConfigFix, ConfigFixOutcome>> = withContext(Dispatchers.IO) {
    if (fixes.isEmpty()) return@withContext emptyList()
    try {
        val config = version.getVersionConfig()
        val previousJavaRuntime = config.javaRuntime
        val previousRenderer = config.renderer
        val previousRamAllocation = config.ramAllocation

        val stateful = StatefulVersionConfig(config)
        for (fix in fixes) {
            when (fix) {
                is ConfigFix.SetJavaRuntime -> stateful.javaRuntime = fix.runtimeName
                is ConfigFix.RaiseMemory -> stateful.ramAllocation = fix.memoryMb
                is ConfigFix.ChangeRenderer -> stateful.renderer = fix.rendererId
            }
        }
        stateful.packInto(config)

        try {
            config.saveWithThrowable()
        } catch (e: Throwable) {
            config.javaRuntime = previousJavaRuntime
            config.renderer = previousRenderer
            config.ramAllocation = previousRamAllocation
            throw e
        }

        fixes.map { it to ConfigFixOutcome.Applied }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.error(TAG_CONFIG_FIX, "Failed to apply Crash Doctor config fixes", e)
        fixes.map { it to ConfigFixOutcome.Failed(e.message ?: e::class.java.simpleName) }
    }
}

private const val TAG_CONFIG_FIX = "CrashDoctorConfigFix"

/**
 * 读取最新原版崩溃报告（crash-reports 目录下最新的 .txt 文件）与游戏日志（logs/latest.log）的尾部内容，
 * 补充给 Crash Doctor 分析
 */
suspend fun Version.readExtraCrashLogLines(): List<String> = withContext(Dispatchers.IO) {
    val lines = mutableListOf<String>()
    runCatching {
        File(getGameDir(), "crash-reports").listFiles()
            ?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.maxByOrNull { it.lastModified() }
            ?.let { lines += LogTailReader.readTail(it) }
    }
    runCatching {
        val latestLog = File(getGameDir(), "logs/latest.log")
        if (latestLog.isFile) lines += LogTailReader.readTail(latestLog)
    }
    lines
}
