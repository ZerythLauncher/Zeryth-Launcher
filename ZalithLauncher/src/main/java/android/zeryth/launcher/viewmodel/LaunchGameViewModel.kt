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

package android.zeryth.launcher.viewmodel

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.launch.GameLaunchFlow
import android.zeryth.launcher.game.renderer.RendererInterface
import android.zeryth.launcher.game.rustengine.HorizonModJars
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionsManager
import android.zeryth.launcher.setting.MiscSettings
import android.zeryth.launcher.ui.screens.content.elements.LaunchGameOperation
import android.zeryth.launcher.ui.screens.content.elements.QuickPlay
import android.zeryth.launcher.utils.device.VulkanCheckRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume

class LaunchGameViewModel : ViewModel() {
    private val _launchFlow = MutableStateFlow<GameLaunchFlow?>(null)
    /**
     * 游戏启动流程
     */
    val launchFlow = _launchFlow.asStateFlow()

    private val _launchGameOperation = MutableStateFlow<LaunchGameOperation>(LaunchGameOperation.None)
    /**
     * 启动游戏操作状态
     */
    val launchGameOperation = _launchGameOperation.asStateFlow()

    /** 渲染器不兼容确认框的挂起续接 */
    private var rendererUnsupportedCont: Continuation<Boolean>? = null

    /** 启动前崩溃医生预检的挂起续接 */
    private var crashDoctorCont: Continuation<Boolean>? = null

    /** Horizon 模组依赖 jar 下载确认框的挂起续接 */
    private var horizonJarDownloadsCont: Continuation<Boolean>? = null

    fun start(
        activity: Activity,
        version: Version,
        exitActivity: () -> Unit,
        submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
        quickPlay: QuickPlay?,
        skipAccountRefresh: Boolean,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean = { _, _ -> true }
    ) {
        _launchFlow.update {
            GameLaunchFlow(viewModelScope).also {
                it.launch(
                    context = activity,
                    version = version,
                    exitActivity = exitActivity,
                    ensureVulkanSupported = ensureVulkanSupported,
                    onRendererUnsupported = ::waitForRendererConfirmation,
                    onRendererDeclined = ::cancel,
                    onCrashDoctorProblems = if (MiscSettings.crashDoctorEnabled.getValue()) ::waitForCrashDoctorConfirmation else { _, _ -> true },
                    onCrashDoctorDeclined = ::cancel,
                    onHorizonJarDownloads = ::waitForHorizonJarDownloadsConfirmation,
                    onHorizonJarDownloadsDeclined = ::cancel,
                    onError = { message ->
                        submitError(message)
                        cancel()
                    },
                    onReloginRequired = { account ->
                        activity.runOnUiThread {
                            updateOperation(
                                LaunchGameOperation.AccountRelogin(account, version, quickPlay)
                            )
                        }
                        cancel()
                    },
                    onRefreshFailed = { account, th ->
                        activity.runOnUiThread {
                            updateOperation(
                                LaunchGameOperation.AccountRefreshFailed(account, th, version, quickPlay)
                            )
                        }
                        cancel()
                    },
                    onComplete = {
                        _launchFlow.update { null }
                    },
                    skipAccountRefresh = skipAccountRefresh
                )
            }
        }
    }

    fun cancel() {
        _launchFlow.value?.cancel()
        _launchFlow.update { null }
    }

    /**
     * 尝试启动游戏
     */
    fun tryLaunch(
        version: Version? = null
    ) {
        if (launchGameOperation.value == LaunchGameOperation.None && _launchFlow.value == null) {
            updateOperation(
                LaunchGameOperation.TryLaunch(
                    version ?: VersionsManager.currentVersion.value
                )
            )
        }
    }

    /**
     * 快速启动（通过存档管理快速游玩存档）
     * @param saveName 存档文件名称
     */
    fun quickPlaySave(
        version: Version,
        saveName: String
    ) {
        if (launchGameOperation.value == LaunchGameOperation.None && _launchFlow.value == null) {
            updateOperation(
                LaunchGameOperation.TryLaunch(
                    version = version,
                    quickPlay = QuickPlay.Save(saveName),
                )
            )
        }
    }

    /**
     * 尝试启动游戏快速游玩服务器
     * @param address 服务器地址
     */
    fun tryPlayServer(address: String) {
        val version = VersionsManager.currentVersion.value ?: return
        quickPlayServer(version, address)
    }

    /**
     * 通过服务器列表快速游玩服务器
     * @param address 服务器地址
     */
    fun quickPlayServer(
        version: Version,
        address: String
    ) {
        if (launchGameOperation.value == LaunchGameOperation.None && _launchFlow.value == null) {
            updateOperation(
                LaunchGameOperation.TryLaunch(
                    version = version,
                    quickPlay = QuickPlay.Server(address),
                )
            )
        }
    }

    fun updateOperation(operation: LaunchGameOperation) {
        this._launchGameOperation.update { operation }
    }

    /**
     * 挂起展示渲染器不兼容确认框，等待用户选择
     * @return 用户选择忽略风险继续启动时为 `true`
     */
    suspend fun waitForRendererConfirmation(renderer: RendererInterface, version: Version): Boolean {
        return suspendCancellableCoroutine { continuation ->
            rendererUnsupportedCont = continuation
            updateOperation(LaunchGameOperation.UnsupportedRenderer(renderer, version))

            continuation.invokeOnCancellation {
                rendererUnsupportedCont = null
                updateOperation(LaunchGameOperation.None)
            }
        }
    }

    /**
     * 挂起展示启动前崩溃医生预检结果，等待用户选择
     * @return 用户选择继续启动时为 `true`
     */
    suspend fun waitForCrashDoctorConfirmation(findings: List<CrashFinding>, version: Version): Boolean {
        return suspendCancellableCoroutine { continuation ->
            crashDoctorCont = continuation
            updateOperation(LaunchGameOperation.CrashDoctorProblems(findings, version))

            continuation.invokeOnCancellation {
                crashDoctorCont = null
                updateOperation(LaunchGameOperation.None)
            }
        }
    }

    /** 用户在渲染器不兼容确认框选择忽略风险，继续启动 */
    fun confirmUnsupportedRenderer() = resumeRendererUnsupported(true)

    /** 用户在渲染器不兼容确认框选择取消，中止启动 */
    fun dismissUnsupportedRenderer() = resumeRendererUnsupported(false)

    private fun resumeRendererUnsupported(result: Boolean) {
        rendererUnsupportedCont?.resume(result)
        rendererUnsupportedCont = null
        updateOperation(LaunchGameOperation.None)
    }

    /** 用户在崩溃医生预检中选择仍然启动 */
    fun continueAnywayAfterCrashDoctor() = resumeCrashDoctor(true)

    /** 用户在崩溃医生预检中选择取消，中止启动 */
    fun dismissCrashDoctorProblems() = resumeCrashDoctor(false)

    private fun resumeCrashDoctor(result: Boolean) {
        crashDoctorCont?.resume(result)
        crashDoctorCont = null
        updateOperation(LaunchGameOperation.None)
    }

    /**
     * 挂起展示 Horizon 模组依赖 jar 下载确认框，等待用户选择
     * @return 用户选择下载时为 `true`
     */
    suspend fun waitForHorizonJarDownloadsConfirmation(
        missing: List<HorizonModJars.MissingJar>,
        version: Version
    ): Boolean {
        return suspendCancellableCoroutine { continuation ->
            horizonJarDownloadsCont = continuation
            updateOperation(LaunchGameOperation.HorizonJarDownloads(missing, version))

            continuation.invokeOnCancellation {
                horizonJarDownloadsCont = null
                updateOperation(LaunchGameOperation.None)
            }
        }
    }

    /** 用户确认下载 Horizon 模组依赖 jar */
    fun confirmHorizonJarDownloads() = resumeHorizonJarDownloads(true)

    /** 用户取消 Horizon 模组依赖 jar 下载，中止启动 */
    fun dismissHorizonJarDownloads() = resumeHorizonJarDownloads(false)

    private fun resumeHorizonJarDownloads(result: Boolean) {
        horizonJarDownloadsCont?.resume(result)
        horizonJarDownloadsCont = null
        updateOperation(LaunchGameOperation.None)
    }
}