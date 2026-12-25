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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.ui.screens.main

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.zeryth.launcher.game.crashdoctor.ConfigFix
import android.zeryth.launcher.game.crashdoctor.ConfigFixOutcome
import android.zeryth.launcher.game.crashdoctor.CrashDoctorState
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.crashdoctor.DisableModOutcome
import android.zeryth.launcher.game.crashdoctor.JavaLogAnalyser
import android.zeryth.launcher.game.crashdoctor.LogTailReader
import android.zeryth.launcher.game.crashdoctor.applyCrashDoctorConfigFixes
import android.zeryth.launcher.game.crashdoctor.crashDoctorInstanceConfig
import android.zeryth.launcher.game.crashdoctor.crashDoctorLoaderLabel
import android.zeryth.launcher.game.crashdoctor.crashDoctorMinecraftVersion
import android.zeryth.launcher.game.crashdoctor.disableModByFinding
import android.zeryth.launcher.game.crashdoctor.planCrashDoctorConfigFixes
import android.zeryth.launcher.game.crashdoctor.readExtraCrashLogLines
import android.zeryth.launcher.game.crashdoctor.toModSummariesWithMetadata
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.mod.AllModReader
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Crash Doctor 的运行模式
 */
enum class CrashDoctorMode {
    /**
     * 分析崩溃日志（崩溃页诊断弹窗与独立诊断页共用）
     */
    CrashLog,

    /**
     * 启动前预检：直接使用已有问题列表，禁用模组后仅重查模组列表
     */
    Preflight
}

/**
 * Crash Doctor 共享控制器
 *
 * 统一负责日志读取、问题分析和禁用模组后的状态重算，
 * 供崩溃页诊断弹窗、启动前预检弹窗以及独立诊断页共用。
 *
 * @param context Android 上下文
 * @param version 当前实例，为 null 时仅分析日志
 * @param mode 运行模式
 * @param logPath 崩溃日志路径（[CrashDoctorMode.CrashLog] 模式必需）
 * @param initialFindings 预检模式的初始问题列表
 */
class CrashDoctorController(
    private val context: Context,
    private val version: Version?,
    private val mode: CrashDoctorMode,
    private val logPath: String? = null,
    initialFindings: List<CrashFinding> = emptyList()
) {
    var state by mutableStateOf<CrashDoctorState>(
        if (mode == CrashDoctorMode.Preflight) {
            CrashDoctorState.Findings(
                findings = initialFindings,
                inventoryAvailable = true
            )
        } else {
            CrashDoctorState.Loading
        }
    )
        private set

    private var loadedLines: List<String> = emptyList()

    /**
     * 读取崩溃日志并执行一次完整分析（仅 [CrashDoctorMode.CrashLog] 模式有效）
     */
    suspend fun load() {
        if (mode != CrashDoctorMode.CrashLog) return
        try {
            val path = logPath ?: return
            val lines = LogTailReader.readTail(File(path)) +
                    (version?.readExtraCrashLogLines() ?: emptyList())
            loadedLines = lines
            val mods = version?.let { v ->
                AllModReader(VersionFolders.MOD.getDir(v.getGameDir()))
                    .readAllLocals()
                    .toModSummariesWithMetadata()
            } ?: emptyList()
            val findings = JavaLogAnalyser.analyse(
                lines,
                mods,
                version?.crashDoctorMinecraftVersion(),
                version?.crashDoctorLoaderLabel(),
                instanceConfig = version?.let {
                    it.crashDoctorInstanceConfig(
                        context,
                        includeRendererRange = true,
                        includeVulkan = true
                    )
                }
            )
            state = if (findings.isEmpty()) {
                CrashDoctorState.Clean
            } else {
                CrashDoctorState.Findings(
                    findings = findings,
                    inventoryAvailable = version != null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state = CrashDoctorState.Error(e.message ?: e::class.java.simpleName)
        }
    }

    /**
     * 禁用指定 ID 的模组并刷新诊断状态
     */
    suspend fun disableMod(modId: String) {
        val cur = state as? CrashDoctorState.Findings
        val v = version
        if (v == null) {
            if (cur != null) {
                state = cur.copy(
                    fixResults = cur.fixResults +
                            (modId to DisableModOutcome.Failed("version unavailable"))
                )
            }
            return
        }
        val outcome = disableModByFinding(v, modId)
        val newResults = (cur?.fixResults ?: emptyMap()) + (modId to outcome)
        if (outcome is DisableModOutcome.Disabled) {
            val newFindings = analyseAfterModChange(v)
            state = if (newFindings.isEmpty()) {
                CrashDoctorState.Clean
            } else {
                CrashDoctorState.Findings(
                    findings = newFindings,
                    inventoryAvailable = true,
                    fixResults = newResults
                )
            }
        } else if (cur != null) {
            state = cur.copy(fixResults = newResults)
        }
    }

    /**
     * 根据当前问题列表规划可应用的实例配置修正（不写入设置）
     */
    suspend fun planConfigFixes(): List<ConfigFix> {
        val v = version ?: return emptyList()
        if (v.isRustEngine()) return emptyList()
        val cur = state as? CrashDoctorState.Findings ?: return emptyList()
        if (cur.findings.isEmpty()) return emptyList()
        return v.planCrashDoctorConfigFixes(context, cur.findings)
    }

    /**
     * 应用配置修正并在有修正写入后重算诊断状态
     */
    suspend fun applyConfigFixes(
        fixes: List<ConfigFix>
    ): List<Pair<ConfigFix, ConfigFixOutcome>> {
        val v = version ?: return emptyList()
        if (v.isRustEngine()) return emptyList()
        if (fixes.isEmpty()) return emptyList()
        val outcomes = applyCrashDoctorConfigFixes(v, fixes)
        if (outcomes.any { it.second is ConfigFixOutcome.Applied }) {
            val cur = state as? CrashDoctorState.Findings
            val newFindings = analyseAfterModChange(v)
            state = if (newFindings.isEmpty()) {
                CrashDoctorState.Clean
            } else {
                CrashDoctorState.Findings(
                    findings = newFindings,
                    inventoryAvailable = true,
                    fixResults = cur?.fixResults ?: emptyMap()
                )
            }
        }
        return outcomes
    }

    /**
     * 模组文件被批量修改后重新计算诊断状态
     */

    suspend fun recompute() {
        val v = version ?: return
        val cur = state as? CrashDoctorState.Findings
        val newFindings = analyseAfterModChange(v)
        state = if (newFindings.isEmpty()) {
            CrashDoctorState.Clean
        } else {
            CrashDoctorState.Findings(
                findings = newFindings,
                inventoryAvailable = true,
                fixResults = cur?.fixResults ?: emptyMap()
            )
        }
    }

    private suspend fun analyseAfterModChange(v: Version): List<CrashFinding> {
        val mods = AllModReader(VersionFolders.MOD.getDir(v.getGameDir()))
            .readAllLocals()
            .toModSummariesWithMetadata()
        return when (mode) {
            CrashDoctorMode.Preflight -> JavaLogAnalyser.analyseInventory(
                mods,
                v.crashDoctorMinecraftVersion(),
                v.crashDoctorLoaderLabel(),
                // 渲染器校验由启动流程的 checkRendererSupport 负责，诊断不重复解析渲染器
                instanceConfig = v.crashDoctorInstanceConfig(
                    context,
                    includeRendererRange = false
                )
            )
            CrashDoctorMode.CrashLog -> JavaLogAnalyser.analyse(
                loadedLines,
                mods,
                v.crashDoctorMinecraftVersion(),
                v.crashDoctorLoaderLabel(),
                instanceConfig = v.crashDoctorInstanceConfig(
                    context,
                    includeRendererRange = true,
                    includeVulkan = true
                )
            )
        }
    }
}
