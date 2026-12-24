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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import android.zeryth.launcher.game.crashdoctor.CrashCause
import android.zeryth.launcher.game.crashdoctor.CrashDoctorState
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.crashdoctor.CrashFix
import android.zeryth.launcher.game.crashdoctor.DisableModOutcome
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.components.AppDialog
import android.zeryth.launcher.ui.components.BackgroundCard
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.rememberDialogMaxHeight
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.theme.backgroundColor
import android.zeryth.launcher.ui.theme.cardColor
import android.zeryth.launcher.ui.theme.onBackgroundColor
import android.zeryth.launcher.ui.theme.onCardColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
 * 点击单张卡片上的“Disable Mod”只在弹窗内切换待处理选择，不会立即修改文件；
 * 点击“Fix Issues”后由 [onApplyFixes] 按顺序应用全部待处理禁用，随后关闭弹窗。
 *
 * @param state 当前诊断状态
 * @param pendingDisableIds 已选中待处理的模组 ID 集合
 * @param onTogglePendingDisable 切换某个模组 ID 的待处理选择
 * @param onLaunchAnyway 忽略问题并继续启动/关闭
 * @param onDismiss 关闭弹窗（放弃待处理选择并取消）
 * @param onApplyFixes 顺序应用全部待处理的禁用操作
 */
@Composable
fun CrashAnalyzerDialog(
    state: CrashDoctorState,
    pendingDisableIds: Set<String>,
    onTogglePendingDisable: (String) -> Unit,
    onLaunchAnyway: () -> Unit,
    onDismiss: () -> Unit,
    onApplyFixes: suspend () -> Unit
) {
    val configuration = LocalConfiguration.current
    val widthFraction = if (configuration.screenWidthDp >= 600) 0.6f else 0.92f
    val scope = rememberCoroutineScope()
    var applyingFixes by remember { mutableStateOf(false) }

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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, top = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            modifier = Modifier.weight(1f),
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

                    CrashDoctorBody(
                        state = state,
                        onDisableMod = {},
                        onLaunchAnyway = onLaunchAnyway,
                        onShareLogs = {},
                        showLaunchAnyway = false,
                        showShareLogs = false,
                        pendingDisableIds = pendingDisableIds,
                        onTogglePendingDisable = if (applyingFixes) null else onTogglePendingDisable,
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
                                    if (pendingDisableIds.isEmpty()) {
                                        onDismiss()
                                    } else {
                                        applyingFixes = true
                                        scope.launch {
                                            try {
                                                onApplyFixes()
                                                onDismiss()
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                onDismiss()
                                            } finally {
                                                applyingFixes = false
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
    var pendingDisableIds by remember(controller) { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(controller) {
        controller.load()
    }

    CrashAnalyzerDialog(
        state = controller.state,
        pendingDisableIds = pendingDisableIds,
        onTogglePendingDisable = { modId ->
            pendingDisableIds = if (modId in pendingDisableIds) {
                pendingDisableIds - modId
            } else {
                pendingDisableIds + modId
            }
        },
        onLaunchAnyway = {
            pendingDisableIds = emptySet()
            onDismiss()
        },
        onDismiss = {
            pendingDisableIds = emptySet()
            onDismiss()
        },
        onApplyFixes = {
            val ids = pendingDisableIds.toList()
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
    pendingDisableIds: Set<String> = emptySet(),
    onTogglePendingDisable: ((String) -> Unit)? = null,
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
                        pendingDisableIds = pendingDisableIds,
                        onTogglePendingDisable = onTogglePendingDisable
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
    pendingDisableIds: Set<String> = emptySet(),
    onTogglePendingDisable: ((String) -> Unit)? = null
) {
    BackgroundCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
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
            for (line in finding.evidence) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            val fix = finding.fix
            if (fix is CrashFix.DisableMod) {
                val pending = fix.modId in pendingDisableIds
                ScalingActionButton(
                    onClick = {
                        val toggle = onTogglePendingDisable
                        if (toggle != null) {
                            toggle(fix.modId)
                        } else {
                            onDisableMod(fix.modId)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (pending) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    if (pending) {
                        Icon(
                            modifier = Modifier.size(18.dp),
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    MarqueeText(text = stringResource(R.string.crash_doctor_fix_disable_mod))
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
