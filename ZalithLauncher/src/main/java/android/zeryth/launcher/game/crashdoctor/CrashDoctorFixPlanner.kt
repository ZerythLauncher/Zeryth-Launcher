/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.game.crashdoctor

/**
 * 纯函数规划出的实例配置修正（不依赖 Android API）
 */
sealed interface ConfigFix {
    /** 将实例 Java 运行时设为指定运行环境名称 */
    data class SetJavaRuntime(
        val runtimeName: String,
        /** VersionConfig.javaRuntime 原值（空字符串表示跟随全局） */
        val previousConfigValue: String,
        /** 当前生效的运行时名称（用于变更前展示） */
        val previousEffectiveName: String,
    ) : ConfigFix

    /** 将实例内存分配显式设置为指定 MB 数（不写 -1） */
    data class RaiseMemory(
        val memoryMb: Int,
        /** VersionConfig.ramAllocation 原值（-1 表示跟随全局） */
        val previousRamAllocation: Int,
        /** 当前生效的内存值（MB） */
        val previousEffectiveMb: Int,
        val globalMemoryMb: Int,
    ) : ConfigFix

    /** 将实例渲染器切换为指定唯一标识 */
    data class ChangeRenderer(
        val rendererId: String,
        val targetLabel: String,
        /** VersionConfig.renderer 原值（空字符串表示跟随全局） */
        val previousConfigValue: String,
        val previousEffectiveLabel: String?,
    ) : ConfigFix
}

/** 运行时快照，供纯规划器选择 Java 运行时 */
data class RuntimeSnapshot(
    val name: String,
    val javaVersion: Int,
    val isCompatible: Boolean,
)

/** 渲染器快照，按注册顺序提供，供纯规划器选择渲染器 */
data class RendererSnapshot(
    val id: String,
    val label: String,
    val minMcVersion: String?,
    val maxMcVersion: String?,
)

/** 实例原始配置快照（跟随全局时保持原始空值/-1） */
data class ConfigSnapshot(
    val javaRuntime: String = "",
    val renderer: String = "",
    val ramAllocation: Int = -1,
)

/** 全局设置快照 */
data class ConfigGlobals(
    val javaRuntimeName: String,
    val memoryMb: Int,
    val rendererId: String,
    val rendererLabel: String? = null,
)

/**
 * Crash Doctor 配置修正纯规划器
 *
 * 仅根据实际存在的问题推导修正，绝不写入任何设置；
 * 所有边界比较均为静态区间比较（null 表示无界）。
 */
object CrashDoctorFixPlanner {
    const val RECOMMENDED_MEMORY_MB = 2048
    const val MIN_MEMORY_FIX_MB = 1024

    fun plan(
        findings: List<CrashFinding>,
        instanceConfig: InstanceConfig,
        mcVersion: String?,
        config: ConfigSnapshot,
        effectiveJavaRuntimeName: String,
        effectiveRendererId: String,
        runtimes: List<RuntimeSnapshot>,
        renderers: List<RendererSnapshot>,
        globals: ConfigGlobals,
        deviceCapMb: Int,
    ): List<ConfigFix> {
        if (findings.isEmpty()) return emptyList()
        val causes = findings.map { it.cause }.toSet()
        val fixes = mutableListOf<ConfigFix>()

        if (CrashCause.JAVA_VERSION_MISMATCH in causes) {
            planJavaFix(
                mcVersion = mcVersion,
                config = config,
                effectiveJavaRuntimeName = effectiveJavaRuntimeName,
                runtimes = runtimes,
            )?.let { fixes += it }
        }

        if (CrashCause.LOW_MEMORY_ALLOCATION in causes) {
            planMemoryFix(
                instanceConfig = instanceConfig,
                config = config,
                globals = globals,
                deviceCapMb = deviceCapMb,
            )?.let { fixes += it }
        }

        if (CrashCause.RENDERER_INCOMPATIBLE in causes) {
            planRendererFix(
                mcVersion = mcVersion,
                instanceConfig = instanceConfig,
                config = config,
                effectiveRendererId = effectiveRendererId,
                renderers = renderers,
            )?.let { fixes += it }
        }

        return fixes
    }

    /**
     * 选择满足目标 Java 大版本的最低兼容运行时：
     * 先取所有兼容且 javaVersion >= target 中版本最低者，再回退到恰好等于 target 的兼容运行时。
     */
    fun selectJavaRuntimeName(
        mcVersion: String?,
        runtimes: List<RuntimeSnapshot>,
    ): String? {
        val target = JavaLogAnalyser.requiredJavaMajor(mcVersion) ?: return null
        return runtimes.asSequence()
            .filter { it.isCompatible && it.javaVersion >= target }
            .minByOrNull { it.javaVersion }
            ?.name
            ?: runtimes.firstOrNull { it.isCompatible && it.javaVersion == target }?.name
    }

    private fun planJavaFix(
        mcVersion: String?,
        config: ConfigSnapshot,
        effectiveJavaRuntimeName: String,
        runtimes: List<RuntimeSnapshot>,
    ): ConfigFix.SetJavaRuntime? {
        val target = JavaLogAnalyser.requiredJavaMajor(mcVersion) ?: return null
        val candidate = runtimes.asSequence()
            .filter { it.isCompatible && it.javaVersion >= target }
            .minByOrNull { it.javaVersion }
            ?.name
            ?: runtimes.firstOrNull { it.isCompatible && it.javaVersion == target }?.name
            ?: return null
        if (candidate == effectiveJavaRuntimeName) return null
        return ConfigFix.SetJavaRuntime(
            runtimeName = candidate,
            previousConfigValue = config.javaRuntime,
            previousEffectiveName = effectiveJavaRuntimeName,
        )
    }

    private fun planMemoryFix(
        instanceConfig: InstanceConfig,
        config: ConfigSnapshot,
        globals: ConfigGlobals,
        deviceCapMb: Int,
    ): ConfigFix.RaiseMemory? {
        val base = instanceConfig.memoryMb ?: 0
        val target = maxOf(base, RECOMMENDED_MEMORY_MB).coerceAtMost(deviceCapMb)
        if (target < MIN_MEMORY_FIX_MB) return null
        val previousEffective = instanceConfig.memoryMb ?: globals.memoryMb
        return ConfigFix.RaiseMemory(
            memoryMb = target,
            previousRamAllocation = config.ramAllocation,
            previousEffectiveMb = previousEffective,
            globalMemoryMb = globals.memoryMb,
        )
    }

    private fun planRendererFix(
        mcVersion: String?,
        instanceConfig: InstanceConfig,
        config: ConfigSnapshot,
        effectiveRendererId: String,
        renderers: List<RendererSnapshot>,
    ): ConfigFix.ChangeRenderer? {
        if (mcVersion == null) return null
        val candidate = renderers.firstOrNull { renderer ->
            renderer.id != effectiveRendererId &&
                isWithinRange(mcVersion, renderer.minMcVersion, renderer.maxMcVersion)
        } ?: return null
        val previousLabel = instanceConfig.rendererLabel?.takeIf { it.isNotBlank() }
            ?: renderers.firstOrNull { it.id == effectiveRendererId }?.label
        return ConfigFix.ChangeRenderer(
            rendererId = candidate.id,
            targetLabel = candidate.label,
            previousConfigValue = config.renderer,
            previousEffectiveLabel = previousLabel,
        )
    }

    private fun isWithinRange(
        mcVersion: String,
        minVersion: String?,
        maxVersion: String?,
    ): Boolean {
        if (minVersion != null && compareVersions(mcVersion, minVersion) < 0) return false
        if (maxVersion != null && compareVersions(mcVersion, maxVersion) > 0) return false
        return true
    }

    private fun parseSegments(version: String): List<Int> =
        version.trim().split(".").map { seg ->
            val digits = seg.takeWhile { it.isDigit() }
            digits.toIntOrNull() ?: 0
        }

    private fun compareVersions(a: String, b: String): Int {
        val sa = parseSegments(a)
        val sb = parseSegments(b)
        val count = maxOf(sa.size, sb.size)
        for (i in 0 until count) {
            val x = sa.getOrElse(i) { 0 }
            val y = sb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
