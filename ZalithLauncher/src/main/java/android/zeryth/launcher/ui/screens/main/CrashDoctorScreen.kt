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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.crashdoctor.CrashCause
import android.zeryth.launcher.game.crashdoctor.CrashDoctorState
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.crashdoctor.CrashFix
import android.zeryth.launcher.game.crashdoctor.DisableModOutcome
import android.zeryth.launcher.ui.components.AppAlertDialog
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.theme.backgroundColor
import android.zeryth.launcher.ui.theme.onBackgroundColor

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
 * 启动前的 Crash Doctor 对话框
 *
 * @param findings 检测到的问题
 * @param fixResults 禁用模组的执行结果
 * @param inventoryAvailable 是否读取到了模组列表
 * @param onDisableMod 禁用指定 ID 的模组
 * @param onLaunchAnyway 忽略问题并继续启动
 * @param onDismiss 取消启动
 */
@Composable
fun CrashDoctorPreflightDialog(
    findings: List<CrashFinding>,
    fixResults: Map<String, DisableModOutcome>,
    inventoryAvailable: Boolean,
    onDisableMod: (String) -> Unit,
    onLaunchAnyway: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.crash_doctor_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            CrashDoctorBody(
                state = CrashDoctorState.Findings(
                    findings = findings,
                    inventoryAvailable = inventoryAvailable,
                    fixResults = fixResults
                ),
                onDisableMod = onDisableMod,
                onLaunchAnyway = onLaunchAnyway,
                onShareLogs = {},
                showLaunchAnyway = false,
                showShareLogs = false
            )
        },
        confirmButton = {
            Button(onClick = onLaunchAnyway) {
                MarqueeText(text = stringResource(R.string.crash_doctor_launch_anyway))
            }
        },
        dismissButton = {
            FilledTonalButton(onClick = onDismiss) {
                MarqueeText(text = stringResource(R.string.generic_cancel))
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
                        onDisableMod = onDisableMod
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
    onDisableMod: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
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
            ScalingActionButton(
                onClick = { onDisableMod(fix.modId) },
                modifier = Modifier.fillMaxWidth()
            ) {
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
