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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import android.zeryth.launcher.R
import android.zeryth.launcher.game.crashdoctor.ConfigFix
import android.zeryth.launcher.game.crashdoctor.CrashCause
import android.zeryth.launcher.game.crashdoctor.CrashDoctorState
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.crashdoctor.CrashFix
import android.zeryth.launcher.game.crashdoctor.DisableModOutcome
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.components.AppDialog
import android.zeryth.launcher.ui.components.BackgroundCard
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.rememberDialogMaxHeight
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.theme.backgroundColor
import android.zeryth.launcher.ui.theme.cardColor
import android.zeryth.launcher.ui.theme.itemColor
import android.zeryth.launcher.ui.theme.onBackgroundColor
import android.zeryth.launcher.ui.theme.onCardColor
import android.zeryth.launcher.ui.theme.onItemColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/**
 * Java Crash Doctor 独立页面
 *
 * @param state 当前诊断状态
 * @param onDisableMod 禁用指定 ID 的模组
 * @param onLaunchAnyway 忽略问题并继续启动
 * @param onShareLogs 分享日志
 * @param onBack 返回
 * @param showLaunchAnyway 是否在底部展示“仍然启动”按钮
 * @param subtitle 标题下方的副标题（如退出码说明），为 null 时不显示
 * @param showDisableAllMods 是否展示“禁用所有模组”按钮
 * @param showEnableAllMods 是否展示“重新启用所有模组”按钮
 * @param onDisableAllMods 禁用全部模组
 * @param onEnableAllMods 重新启用全部模组
 * @param bulkMessage 批量操作后的结果提示，为 null 时不显示
 */
@Composable
fun CrashDoctorScreen(
    state: CrashDoctorState,
    onDisableMod: (String) -> Unit,
    onLaunchAnyway: () -> Unit = {},
    onShareLogs: () -> Unit = {},
    onBack: () -> Unit = {},
    showLaunchAnyway: Boolean = false,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showDisableAllMods: Boolean = false,
    showEnableAllMods: Boolean = false,
    onDisableAllMods: () -> Unit = {},
    onEnableAllMods: () -> Unit = {},
    bulkMessage: String? = null
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = backgroundColor(),
        contentColor = onBackgroundColor()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeContent)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack
                ) {
                    Icon(
                        modifier = Modifier.size(24.dp),
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.generic_back)
                    )
                }
                Text(
                    text = stringResource(R.string.crash_doctor_title),
                    style = MaterialTheme.typography.titleLarge
                )
            }

            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            CrashDoctorBody(
                state = state,
                onDisableMod = onDisableMod,
                onLaunchAnyway = onLaunchAnyway,
                onShareLogs = onShareLogs,
                showLaunchAnyway = showLaunchAnyway,
                showShareLogs = true,
                showDisableAllMods = showDisableAllMods,
                showEnableAllMods = showEnableAllMods,
                onDisableAllMods = onDisableAllMods,
                onEnableAllMods = onEnableAllMods,
                bulkMessage = bulkMessage,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}

/**
 * Crash Analyzer 弹窗
 *
 * 崩溃页诊断与启动前预检共用的唯一弹窗实现。
 * 点击“Fix Issues”后先规划实例配置修正；存在配置修正时展示确认弹窗（列明变更前后值），
 * 确认后由 [onApplyFixes] 依次应用配置修正与全部待禁用模组，随后关闭弹窗；
 * 无配置修正时直接应用模组禁用并关闭。
 *
 * @param state 当前诊断状态
 * @param onLaunchAnyway 忽略问题并继续启动/关闭
 * @param onDismiss 关闭弹窗（放弃并取消）
 * @param onPlanConfigFixes 根据当前问题规划可应用的实例配置修正
 * @param onApplyFixes 应用配置修正与全部待禁用的模组 ID
 */
@Composable
fun CrashAnalyzerDialog(
    state: CrashDoctorState,
    onLaunchAnyway: () -> Unit,
    onDismiss: () -> Unit,
    onPlanConfigFixes: suspend () -> List<ConfigFix>,
    onApplyFixes: suspend (List<String>, List<ConfigFix>) -> Unit
) {
    val configuration = LocalConfiguration.current
    val widthFraction = if (configuration.screenWidthDp >= 600) 0.6f else 0.92f
    val scope = rememberCoroutineScope()
    var applyingFixes by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<PendingFixApply?>(null) }

    val canClose = !applyingFixes
    val dismiss = { if (canClose) onDismiss() }

    AppDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .padding(all = 16.dp)
                .heightIn(max = rememberDialogMaxHeight())
                .fillMaxHeight()
                .fillMaxWidth(widthFraction),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .padding(all = 6.dp)
                    .fillMaxWidth()
                    .heightIn(max = (maxHeight - 12.dp).coerceAtMost(rememberDialogMaxHeight())),
                shape = MaterialTheme.shapes.extraLarge,
                color = cardColor(false),
                contentColor = onCardColor(),
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CardTitleLayout(influencedByBackground = false) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .padding(top = 4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 4.dp),
                                    text = stringResource(R.string.crash_analyzer_title),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                IconButton(
                                    onClick = dismiss
                                ) {
                                    Icon(
                                        modifier = Modifier.size(24.dp),
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.generic_close)
                                    )
                                }
                            }
                        }
                    }

                    CrashDoctorBody(
                        state = state,
                        onDisableMod = {},
                        onLaunchAnyway = onLaunchAnyway,
                        onShareLogs = {},
                        showLaunchAnyway = false,
                        showShareLogs = false,
                        popupMode = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .padding(horizontal = 12.dp)
                            .padding(top = 8.dp, bottom = 12.dp)
                    )

                    if (state is CrashDoctorState.Clean || state is CrashDoctorState.Findings) {
                        Row(
                            modifier = Modifier
                                .padding(bottom = 8.dp)
                                .padding(horizontal = 12.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                modifier = Modifier.weight(0.5f),
                                enabled = !applyingFixes,
                                onClick = onLaunchAnyway
                            ) {
                                MarqueeText(text = stringResource(R.string.crash_doctor_launch_anyway))
                            }

                            Button(
                                modifier = Modifier.weight(0.5f),
                                enabled = !applyingFixes,
                                onClick = {
                                    if (!applyingFixes) {
                                        val ids = (state as? CrashDoctorState.Findings)
                                            ?.findings
                                            ?.mapNotNull { (it.fix as? CrashFix.DisableMod)?.modId }
                                            ?.distinct()
                                            .orEmpty()
                                        val hasFindings = state is CrashDoctorState.Findings
                                        applyingFixes = true
                                        scope.launch {
                                            var keepGuard = false
                                            try {
                                                val configFixes = if (hasFindings) {
                                                    onPlanConfigFixes()
                                                } else {
                                                    emptyList()
                                                }
                                                if (configFixes.isNotEmpty()) {
                                                    pendingConfirm = PendingFixApply(ids, configFixes)
                                                    keepGuard = true
                                                } else {
                                                    onApplyFixes(ids, emptyList())
                                                    onDismiss()
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                onDismiss()
                                            } finally {
                                                if (!keepGuard) applyingFixes = false
                                            }
                                        }
                                    }
                                }
                            ) {
                                MarqueeText(text = stringResource(R.string.crash_doctor_fix_issues))
                            }
                        }
                    }
                }
            }
        }
    }

    pendingConfirm?.let { pending ->
        val lines = pending.configFixes.map { describeConfigFix(it) }
        SimpleAlertDialog(
            title = stringResource(R.string.crash_doctor_config_fix_title),
            text = lines.joinToString("\n"),
            confirmText = stringResource(R.string.crash_doctor_fix_issues),
            onConfirm = {
                pendingConfirm = null
                if (!applyingFixes) {
                    applyingFixes = true
                }
                scope.launch {
                    try {
                        onApplyFixes(pending.modIds, pending.configFixes)
                        onDismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        onDismiss()
                    } finally {
                        applyingFixes = false
                    }
                }
            },
            onDismiss = {
                pendingConfirm = null
                applyingFixes = false
            }
        )
    }
}

private data class PendingFixApply(
    val modIds: List<String>,
    val configFixes: List<ConfigFix>,
)

@Composable
private fun describeConfigFix(fix: ConfigFix): String {
    val followGlobal = stringResource(R.string.generic_follow_global)
    return when (fix) {
        is ConfigFix.SetJavaRuntime -> {
            val previous = if (fix.previousConfigValue.isEmpty()) {
                stringResource(
                    R.string.crash_doctor_config_fix_follow_global,
                    followGlobal,
                    fix.previousEffectiveName
                )
            } else {
                fix.previousEffectiveName
            }
            stringResource(
                R.string.crash_doctor_config_fix_java,
                previous,
                fix.runtimeName
            )
        }

        is ConfigFix.RaiseMemory -> {
            val previous = if (fix.previousRamAllocation < 0) {
                stringResource(
                    R.string.crash_doctor_config_fix_follow_global,
                    followGlobal,
                    stringResource(
                        R.string.crash_doctor_config_fix_memory_value,
                        fix.previousEffectiveMb
                    )
                )
            } else {
                stringResource(
                    R.string.crash_doctor_config_fix_memory_value,
                    fix.previousRamAllocation
                )
            }
            stringResource(
                R.string.crash_doctor_config_fix_memory,
                previous,
                fix.memoryMb
            )
        }

        is ConfigFix.ChangeRenderer -> {
            val previousLabel = fix.previousEffectiveLabel ?: fix.previousConfigValue
            val previous = if (fix.previousConfigValue.isEmpty()) {
                stringResource(
                    R.string.crash_doctor_config_fix_follow_global,
                    followGlobal,
                    previousLabel
                )
            } else {
                previousLabel
            }
            stringResource(
                R.string.crash_doctor_config_fix_renderer,
                previous,
                fix.targetLabel
            )
        }
    }
}

/**
 * 崩溃页上的 Crash Analyzer 弹窗宿主
 *
 * 与独立诊断页共用 [CrashDoctorController] 完成日志读取、分析与重算。
 *
 * @param logPath 崩溃日志路径
 * @param version 崩溃实例
 * @param onDismiss 关闭弹窗
 */
@Composable
fun CrashAnalyzerCrashDialog(
    logPath: String,
    version: Version?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val controller = remember(logPath, version) {
        CrashDoctorController(
            context = context,
            version = version,
            mode = CrashDoctorMode.CrashLog,
            logPath = logPath
        )
    }
    LaunchedEffect(controller) {
        controller.load()
    }

    CrashAnalyzerDialog(
        state = controller.state,
        onLaunchAnyway = onDismiss,
        onDismiss = onDismiss,
        onPlanConfigFixes = { controller.planConfigFixes() },
        onApplyFixes = { ids, configFixes ->
            if (configFixes.isNotEmpty()) {
                controller.applyConfigFixes(configFixes)
            }
            for (id in ids) {
                controller.disableMod(id)
            }
        }
    )
}

/**
 * 页面与对话框共用的诊断内容
 */
@Composable
private fun CrashDoctorBody(
    state: CrashDoctorState,
    onDisableMod: (String) -> Unit,
    onLaunchAnyway: () -> Unit,
    onShareLogs: () -> Unit,
    showLaunchAnyway: Boolean,
    showShareLogs: Boolean,
    showDisableAllMods: Boolean = false,
    showEnableAllMods: Boolean = false,
    onDisableAllMods: () -> Unit = {},
    onEnableAllMods: () -> Unit = {},
    bulkMessage: String? = null,
    popupMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    when (state) {
        CrashDoctorState.Loading -> {
            Column(
                modifier = modifier.padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.crash_doctor_loading),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        CrashDoctorState.Clean -> {
            val scrollState = rememberScrollState()
            Column(
                modifier = modifier
                    .fadeEdge(state = scrollState)
                    .verticalScrollWithBar(state = scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.crash_doctor_clean_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.crash_doctor_clean_message),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (bulkMessage != null) {
                    Text(
                        text = bulkMessage,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (showEnableAllMods) {
                    ScalingActionButton(
                        onClick = onEnableAllMods,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MarqueeText(text = stringResource(R.string.crash_doctor_enable_all_mods))
                    }
                }
            }
        }

        is CrashDoctorState.Findings -> {
            val scrollState = rememberScrollState()
            Column(
                modifier = modifier
                    .fadeEdge(state = scrollState)
                    .verticalScrollWithBar(state = scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                for (finding in state.findings) {
                    CrashFindingItem(
                        finding = finding,
                        fixResults = state.fixResults,
                        onDisableMod = onDisableMod,
                        popupMode = popupMode
                    )
                }

                if (bulkMessage != null) {
                    Text(
                        text = bulkMessage,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (showDisableAllMods) {
                    ScalingActionButton(
                        onClick = onDisableAllMods,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MarqueeText(text = stringResource(R.string.crash_doctor_disable_all_mods))
                    }
                }

                if (showShareLogs) {
                    ScalingActionButton(
                        onClick = onShareLogs,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MarqueeText(text = stringResource(R.string.crash_doctor_share_logs))
                    }
                }

                if (showLaunchAnyway) {
                    ScalingActionButton(
                        onClick = onLaunchAnyway,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MarqueeText(text = stringResource(R.string.crash_doctor_launch_anyway))
                    }
                }

                if (!state.inventoryAvailable) {
                    Text(
                        text = stringResource(R.string.crash_doctor_log_only_note),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        is CrashDoctorState.Error -> {
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.crash_doctor_error_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/**
 * 单条问题及其修复入口
 */
@Composable
private fun CrashFindingItem(
    finding: CrashFinding,
    fixResults: Map<String, DisableModOutcome>,
    onDisableMod: (String) -> Unit,
    popupMode: Boolean = false
) {
    BackgroundCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = itemColor(),
            contentColor = onItemColor()
        ),
        influencedByBackground = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(finding.cause.labelRes()),
                style = MaterialTheme.typography.titleMedium
            )
            MarqueeText(
                text = finding.subject,
                style = MaterialTheme.typography.bodyMedium
            )
            val evidence = if (popupMode) condenseEvidence(finding) else finding.evidence
            for (line in evidence) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            val fix = finding.fix
            if (fix is CrashFix.DisableMod) {
                if (!popupMode) {
                    ScalingActionButton(
                        onClick = { onDisableMod(fix.modId) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MarqueeText(text = stringResource(R.string.crash_doctor_fix_disable_mod))
                    }
                }

                when (val outcome = fixResults[fix.modId]) {
                    is DisableModOutcome.Disabled -> {
                        Text(
                            text = stringResource(R.string.crash_doctor_disable_ok, outcome.resultingPath),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    DisableModOutcome.NoChange -> {
                        Text(
                            text = stringResource(R.string.crash_doctor_disable_no_change),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    is DisableModOutcome.Failed -> {
                        Text(
                            text = stringResource(R.string.crash_doctor_disable_failed, outcome.reason),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    null -> Unit
                }
            }
        }
    }
}

private const val MAX_CONDENSED_EVIDENCE_LINES = 3
private const val MAX_JOINED_EVIDENCE_CHARS = 56

private fun isPathEvidence(line: String): Boolean =
    line.startsWith("/") && (line.endsWith(".jar") || line.endsWith(".jar.disabled"))

private fun basenameEvidence(line: String): String =
    if (isPathEvidence(line)) File(line).name else line

private fun isInventoryEvidenceLine(line: String): Boolean =
    isPathEvidence(line) ||
        line.startsWith("Requires Minecraft: ") ||
        line.startsWith("Built for loader: ") ||
        line.startsWith("Instance Java: ") ||
        line.startsWith("Instance loader: ") ||
        line.startsWith("Instance Minecraft: ") ||
        line.startsWith("Supports Minecraft ") ||
        line.startsWith("Renderer: ") ||
        line.startsWith("Instance memory: ") ||
        line.startsWith("Instance requires a Vulkan backend") ||
        line.startsWith("Device Vulkan check: ")

private fun shouldJoinEvidence(current: String, next: String): Boolean {
    if (current.startsWith("Requires Minecraft: ")) {
        return next.startsWith("Instance Minecraft: ")
    }
    if (current.startsWith("Built for loader: ")) {
        return next.startsWith("Instance loader: ")
    }
    if (current.startsWith("Instance Java: ")) {
        return next.contains("needs Java ") || next.contains("may not run on Java ")
    }
    if (current.startsWith("Supports Minecraft ")) {
        return next.startsWith("Instance Minecraft: ")
    }
    if (current.startsWith("Renderer: ")) {
        return next.isNotBlank()
    }
    return false
}

/**
 * 弹窗模式下的证据精简：仅压缩清单类证据，不改写版本/加载器/内存字面量；
 * 日志行与 UNKNOWN_CRASH 保持原样。
 */
private fun condenseEvidence(finding: CrashFinding): List<String> {
    val evidence = finding.evidence
    if (evidence.isEmpty()) return evidence
    if (finding.cause == CrashCause.UNKNOWN_CRASH) return evidence

    if (finding.cause == CrashCause.DUPLICATE_MOD_ID) {
        val names = evidence.map(::basenameEvidence)
        return if (names.size <= 2) {
            names
        } else {
            listOf(names[0], names[1], "+${names.size - 2} more")
        }
    }

    // 日志衍生的问题保持原始文本，不进行合并或截断
    if (evidence.none(::isInventoryEvidenceLine)) return evidence

    val normalized = evidence.map(::basenameEvidence)
    val condensed = mutableListOf<String>()
    var index = 0
    while (index < normalized.size) {
        val current = normalized[index]
        val next = normalized.getOrNull(index + 1)
        val joined = if (next != null && shouldJoinEvidence(current, next)) {
            "$current · $next"
        } else {
            null
        }
        if (joined != null && joined.length <= MAX_JOINED_EVIDENCE_CHARS) {
            condensed += joined
            index += 2
        } else {
            condensed += current
            index += 1
        }
    }

    if (condensed.size <= MAX_CONDENSED_EVIDENCE_LINES) return condensed
    return listOf(condensed.first()) + condensed.drop(1).take(MAX_CONDENSED_EVIDENCE_LINES - 1)
}

private fun CrashCause.labelRes(): Int = when (this) {
    CrashCause.MIXIN_FAILURE -> R.string.crash_doctor_cause_mixin_failure
    CrashCause.NO_SUCH_METHOD -> R.string.crash_doctor_cause_no_such_method
    CrashCause.NO_CLASS_DEF_FOUND -> R.string.crash_doctor_cause_no_class_def_found
    CrashCause.MISSING_DEPENDENCY -> R.string.crash_doctor_cause_missing_dependency
    CrashCause.WRONG_JAVA_VERSION -> R.string.crash_doctor_cause_wrong_java_version
    CrashCause.OUT_OF_MEMORY -> R.string.crash_doctor_cause_out_of_memory
    CrashCause.DUPLICATE_MOD_ID -> R.string.crash_doctor_cause_duplicate_mod_id
    CrashCause.WRONG_MINECRAFT_VERSION -> R.string.crash_doctor_cause_wrong_minecraft_version
    CrashCause.WRONG_MOD_LOADER -> R.string.crash_doctor_cause_wrong_mod_loader
    CrashCause.RENDERER_INCOMPATIBLE -> R.string.crash_doctor_cause_renderer_incompatible
    CrashCause.JAVA_VERSION_MISMATCH -> R.string.crash_doctor_cause_java_version_mismatch
    CrashCause.LOW_MEMORY_ALLOCATION -> R.string.crash_doctor_cause_low_memory_allocation
    CrashCause.VULKAN_UNSUPPORTED -> R.string.crash_doctor_cause_vulkan_unsupported
    CrashCause.RENDERER_FAILURE -> R.string.crash_doctor_cause_renderer_failure
    CrashCause.INVALID_JVM_ARGUMENTS -> R.string.crash_doctor_cause_invalid_jvm_arguments
    CrashCause.UNKNOWN_CRASH -> R.string.crash_doctor_cause_unknown_crash
}
