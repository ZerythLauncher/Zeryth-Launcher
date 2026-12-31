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

package android.zeryth.launcher.game.launch

import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.coroutine.TaskFlowExecutor
import android.zeryth.launcher.coroutine.TitledTask
import android.zeryth.launcher.coroutine.addTask
import android.zeryth.launcher.coroutine.buildPhase
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.game.account.AccountsManager
import android.zeryth.launcher.game.account.auth_server.AuthServerHelper
import android.zeryth.launcher.game.account.authServerName
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.game.account.isReloginRequired
import android.zeryth.launcher.game.account.microsoft.validateAccessToken
import android.zeryth.launcher.game.account.refreshMicrosoft
import android.zeryth.launcher.game.crashdoctor.CrashFinding
import android.zeryth.launcher.game.crashdoctor.JavaLogAnalyser
import android.zeryth.launcher.game.crashdoctor.crashDoctorInstanceConfig
import android.zeryth.launcher.game.crashdoctor.crashDoctorLoaderLabel
import android.zeryth.launcher.game.crashdoctor.crashDoctorMinecraftVersion
import android.zeryth.launcher.game.crashdoctor.toModSummariesWithMetadata
import android.zeryth.launcher.game.download.game.GameLibDownloader
import android.zeryth.launcher.game.renderer.RendererInterface
import android.zeryth.launcher.game.renderer.Renderers
import android.zeryth.launcher.game.renderer.detectFpeEmulatorMods
import android.zeryth.launcher.game.renderer.isSfpewConfiguredFor
import android.zeryth.launcher.game.renderer.loadRenderer
import android.zeryth.launcher.game.rustengine.HorizonEngineLauncher
import android.zeryth.launcher.game.rustengine.HorizonModJars
import android.zeryth.launcher.game.rustengine.RustEngineKind
import android.zeryth.launcher.game.rustengine.RustEngineLauncher
import android.zeryth.launcher.game.support.lwjgl3ify.patchLwjgl3ifyIfNeeded
import android.zeryth.launcher.game.version.download.BaseMinecraftDownloader
import android.zeryth.launcher.game.version.download.DownloadMode
import android.zeryth.launcher.game.version.download.MinecraftDownloader
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.game.version.installed.VersionFolders
import android.zeryth.launcher.game.version.installed.VersionInfoParser
import android.zeryth.launcher.game.version.installed.hasVulkanBackend
import android.zeryth.launcher.game.version.installed.utils.isBiggerVer
import android.zeryth.launcher.game.version.installed.utils.isLowerVer
import android.zeryth.launcher.game.version.mod.AllModReader
import android.zeryth.launcher.game.version.mod.LocalMod
import android.zeryth.launcher.game.version.mod.isEnabled
import android.zeryth.launcher.game.versioninfo.models.GameManifest
import android.zeryth.launcher.ui.activities.runGame
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.GSON
import android.zeryth.launcher.utils.device.VulkanCheckRequest
import android.zeryth.launcher.utils.network.isNetworkAvailable
import android.zeryth.launcher.utils.string.getMessageOrToString
import android.zeryth.launcher.viewmodel.ErrorViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow

/** 账号凭据已被服务端拒绝 */
private class LaunchReloginRequired(
    val account: Account
) : RuntimeException()

/** 账号校验或刷新失败时抛出 */
private class LaunchCheckFailed(
    val account: Account,
    cause: Throwable
) : RuntimeException(cause)

/** 用户在渲染器不兼容确认框选择取消时抛出 */
private class LaunchRendererDeclined : RuntimeException("Launch declined at renderer compatibility check")

/** 用户在崩溃医生预检提示中选择取消时抛出 */
private class LaunchCrashDoctorDeclined : RuntimeException("Launch declined at crash doctor pre-flight")

/** 用户在 Horizon 模组依赖 jar 下载确认框选择取消时抛出 */
private class LaunchHorizonJarsDeclined : RuntimeException("Launch declined at Horizon mod jar download")


/**
 * 游戏启动器
 */
class GameLaunchFlow(scope: CoroutineScope) {
    private val taskExecutor = TaskFlowExecutor(scope)
    val tasksFlow: StateFlow<List<TitledTask>> = taskExecutor.tasksFlow

    /**
     * 启动游戏
     * @param version 指定版本
     * @param skipAccountRefresh 跳过启动前的账号校验，直接使用现有凭据
     * @param ensureVulkanSupported 校验设备 Vulkan 能力，不满足时挂起展示检测流程
     * @param onRendererUnsupported 挂起展示渲染器不兼容确认框，返回是否忽略风险继续启动
     * @param onRendererDeclined 用户在渲染器不兼容确认框选择取消
     * @param onCrashDoctorProblems 挂起展示崩溃医生预检结果，返回是否继续启动
     * @param onCrashDoctorDeclined 用户在崩溃医生预检中选择取消
     */
    fun launch(
        context: Context,
        version: Version,
        skipAccountRefresh: Boolean = false,
        exitActivity: () -> Unit,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean = { _, _ -> true },
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean = { _, _ -> true },
        onRendererDeclined: () -> Unit = {},
        onCrashDoctorProblems: suspend (List<CrashFinding>, Version) -> Boolean = { _, _ -> true },
        onCrashDoctorDeclined: () -> Unit = {},
        onHorizonJarDownloads: suspend (List<HorizonModJars.MissingJar>, Version) -> Boolean = { _, _ -> true },
        onHorizonJarDownloadsDeclined: () -> Unit = {},
        onReloginRequired: (Account) -> Unit = {},
        onRefreshFailed: (Account, Throwable) -> Unit = { _, _ -> },
        isRunning: () -> Unit = {},
        onComplete: () -> Unit,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit,
    ) {
        if (taskExecutor.isRunning()) {
            //正在启动中，阻止这次启动请求
            isRunning()
            return
        }

        val account = AccountsManager.currentAccountFlow.value ?: return
        var errorReported = false
        val handleError: (ErrorViewModel.ThrowableMessage) -> Unit = { message ->
            if (!errorReported) {
                errorReported = true
                onError(message)
            }
        }

        taskExecutor.executePhasesAsync(
            onStart = {
                taskExecutor.addPhases(
                    listOf(
                        buildLaunchPhases(
                            context = context,
                            version = version,
                            account = account,
                            skipAccountRefresh = skipAccountRefresh,
                            exitActivity = exitActivity,
                            ensureVulkanSupported = ensureVulkanSupported,
                            onRendererUnsupported = onRendererUnsupported,
                            onCrashDoctorProblems = onCrashDoctorProblems,
                            onHorizonJarDownloads = onHorizonJarDownloads,
                            onError = handleError
                        )
                    )
                )
            },
            onComplete = onComplete,
            onError = { th ->
                when (th) {
                    is LaunchReloginRequired -> onReloginRequired(th.account)
                    is LaunchCheckFailed -> onRefreshFailed(th.account, th.cause ?: th)
                    is LaunchRendererDeclined -> onRendererDeclined()
                    is LaunchCrashDoctorDeclined -> onCrashDoctorDeclined()
                    is LaunchHorizonJarsDeclined -> onHorizonJarDownloadsDeclined()
                    else -> handleError(
                        ErrorViewModel.ThrowableMessage(
                            title = androidText(R.string.generic_error),
                            message = androidText(th.getMessageOrToString())
                        )
                    )
                }
            },
        )
    }

    /**
     * 取消当前的启动流程
     */
    fun cancel() {
        taskExecutor.cancel()
    }

    private fun buildLaunchPhases(
        context: Context,
        version: Version,
        account: Account,
        skipAccountRefresh: Boolean,
        exitActivity: () -> Unit,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean,
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean,
        onCrashDoctorProblems: suspend (List<CrashFinding>, Version) -> Boolean,
        onHorizonJarDownloads: suspend (List<HorizonModJars.MissingJar>, Version) -> Boolean,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit
    ): TaskFlowExecutor.TaskPhase {
        //检查是否联网，根据这个条件决定是否校验账号
        //以及，没有联网时，让微软账号、外置账号作为离线账号登录
        val hasNetwork = isNetworkAvailable(context)
        if (!hasNetwork && !account.isLocalAccount()) {
            version.offlineAccountLogin = true
        }

        // Rust Engine 版本: 仅校验账号, 跳过 Java 专属的环境/渲染器/完整性流程,
        // 最后按引擎种类交给 RustEngineLauncher / HorizonEngineLauncher。
        // 旧配置推断（legacy heal）：仅当 rustEngine=true 且 rustEngineKind 缺失
        // （旧 JSON，或曾因 R8/Gson 丢失字段的已安装版本）时用 vanillaId 推断，
        // 26.4.1 这类仅 Horizon 支持的版本 → HORIZON；Java 路径不受影响。
        val config = version.getVersionConfig()
        val rustEngineKind = config.effectiveRustEngineKind(
            if (config.rustEngine && config.rustEngineKind == null) {
                version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
            } else {
                null
            }
        )
        if (rustEngineKind != null) {
            return buildPhase {
                if (hasNetwork && !skipAccountRefresh && AccountsManager.isLaunchCheckNeeded(account)) {
                    addTask(
                        icon = R.drawable.ic_login,
                        title = androidText(R.string.account_logging_in, account.username),
                        dispatcher = Dispatchers.IO
                    ) { task ->
                        try {
                            if (account.isMicrosoftAccount()) {
                                checkMicrosoftAccount(task, account)
                            } else {
                                checkOtherAccount(task, context, account)
                            }
                            AccountsManager.markSessionValidated(account)
                            AccountsManager.suspendSaveAccount(account)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (e.isReloginRequired()) throw LaunchReloginRequired(account)
                            throw LaunchCheckFailed(account, e)
                        }
                    }
                }

                addTask(
                    icon = R.drawable.ic_rocket_launch_filled,
                    title = androidText(R.string.main_launch_game)
                ) { task ->
                    val vanillaId = version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
                    val error = when (rustEngineKind) {
                        RustEngineKind.STARLING -> RustEngineLauncher.prepareAndLaunch(
                            context = context,
                            gameHome = java.io.File(version.getGameHome()),
                            versionDir = version.getVersionPath(),
                            versionName = version.getVersionName(),
                            vanillaId = vanillaId,
                            account = account,
                            task = task
                        )
                        RustEngineKind.HORIZON -> when (
                            val outcome = HorizonEngineLauncher.prepareAndLaunch(
                                context = context,
                                gameHome = java.io.File(version.getGameHome()),
                                versionDir = version.getVersionPath(),
                                versionName = version.getVersionName(),
                                vanillaId = vanillaId,
                                account = account,
                                task = task,
                                confirmJarDownloads = { missing ->
                                    onHorizonJarDownloads(missing, version)
                                }
                            )
                        ) {
                            HorizonEngineLauncher.LaunchOutcome.Launched -> null
                            HorizonEngineLauncher.LaunchOutcome.Cancelled -> throw LaunchHorizonJarsDeclined()
                            is HorizonEngineLauncher.LaunchOutcome.Failed -> outcome.message
                        }
                    }
                    if (error != null) throw IllegalStateException(error)
                    exitActivity()
                }
            }
        }

        return buildPhase {
            var launchManifest: GameManifest? = null

            if (hasNetwork && !skipAccountRefresh && AccountsManager.isLaunchCheckNeeded(account)) {
                //账号管理页正在刷新该账号时，直接使用现有凭据启动
                addTask(
                    icon = R.drawable.ic_login,
                    title = androidText(R.string.account_logging_in, account.username),
                    dispatcher = Dispatchers.IO
                ) { task ->
                    try {
                        if (account.isMicrosoftAccount()) {
                            checkMicrosoftAccount(task, account)
                        } else {
                            checkOtherAccount(task, context, account)
                        }
                        AccountsManager.markSessionValidated(account)
                        AccountsManager.suspendSaveAccount(account)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (e.isReloginRequired()) throw LaunchReloginRequired(account)
                        throw LaunchCheckFailed(account, e)
                    }
                }
            }

            // 检查游戏环境
            // 扫描模组列表，开启对应功能，并检查渲染器兼容性
            addTask(
                icon = R.drawable.ic_extension_outlined,
                title = androidText(R.string.launch_check_environment),
                dispatcher = Dispatchers.IO
            ) { task ->
                val (patchedManifest, mods) = checkMods(version)
                // 崩溃医生预检仅基于模组清单（不读取可能陈旧的 latest_game.log）；Rust 引擎版本走上方 isRustEngine 分支，不经过此处
                val findings = JavaLogAnalyser.analyseInventory(
                    mods.toModSummariesWithMetadata(),
                    version.crashDoctorMinecraftVersion(),
                    version.crashDoctorLoaderLabel(),
                    // 渲染器校验由下方的 checkRendererSupport 负责，诊断不重复解析渲染器
                    instanceConfig = version.crashDoctorInstanceConfig(context, includeRendererRange = false)
                )
                if (findings.isNotEmpty() && !onCrashDoctorProblems(findings, version)) {
                    throw LaunchCrashDoctorDeclined()
                }
                checkRendererSupport(
                    version = version,
                    ensureVulkanSupported = ensureVulkanSupported,
                    onRendererUnsupported = onRendererUnsupported
                )

                val manifest = patchedManifest ?: VersionInfoParser(version)
                    .setInheriting(skipIfNotExists = true)
                    .build()
                val manifestString = GSON.toJson(manifest)

                launchManifest = manifest
                version.launchManifest = manifestString

                // 如果打了补丁，此处需要重新检索一下依赖库并下载
                patchedManifest?.let {
                    val libDownloader = GameLibDownloader(
                        downloader = BaseMinecraftDownloader(version.getGameHome()),
                        gameJson = manifestString
                    )
                    libDownloader.schedule(task)
                    libDownloader.download(task)
                }
            }

            if (!version.skipGameIntegrityCheck()) {
                //校验并修复游戏文件
                addTask(
                    icon = R.drawable.ic_assignment_filled,
                    title = androidText(R.string.minecraft_download_stat_verify_task),
                    task = createGameDownloadTask(
                        context = context,
                        version = version,
                        jnaManifestProvider = {
                            checkNotNull(launchManifest) { "Launch manifest is not available" }
                        },
                        onError = onError
                    )
                )
            }

            //启动游戏
            addTask(
                icon = R.drawable.ic_rocket_launch_filled,
                title = androidText(R.string.main_launch_game)
            ) { _ ->
                launchManifest?.let { manifest ->
                    version.launchManifest = GSON.toJson(
                        VersionInfoParser(version)
                            .setManifest(manifest)
                            .setInheriting()
                            .build()
                    )
                }
                runGame(context, version, account)
                exitActivity()
            }
        }
    }

    /**
     * 微软账号：向服务端校验缓存的凭据，被拒绝或已临近过期时静默刷新
     */
    private suspend fun checkMicrosoftAccount(task: Task, account: Account) {
        val expired = System.currentTimeMillis() > account.expiresAt - 5 * 60 * 1000
        if (expired || !validateAccessToken(account)) {
            account.refreshMicrosoft(task)
        }
    }

    /**
     * 外置账号：依次尝试 validate 与 refresh，均被服务端拒绝时再用账号密码重新登录
     */
    private suspend fun checkOtherAccount(task: Task, context: Context, account: Account) {
        task.updateMessage(androidText(R.string.account_logging_in, account.username))
        val helper = AuthServerHelper(
            baseUrl = account.otherBaseUrl!!,
            serverName = account.authServerName!!,
            email = account.otherAccount!!,
            password = account.otherPassword!!
        )
        if (!helper.validateOrRefresh(context, account)) {
            helper.passwordLogin(context, account)
        }
    }

    private fun createGameDownloadTask(
        context: Context,
        version: Version,
        jnaManifestProvider: () -> GameManifest,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit
    ): Task {
        return MinecraftDownloader(
            context = context,
            version = version.getVersionInfo()?.minecraftVersion ?: version.getVersionName(),
            customName = version.getVersionName(),
            gameHome = version.getGameHome(),
            mode = DownloadMode.VERIFY_AND_REPAIR,
            jnaManifestProvider = jnaManifestProvider,
            onError = { message ->
                onError(
                    ErrorViewModel.ThrowableMessage(
                        title = androidText(R.string.minecraft_download_failed),
                        message = androidText(message)
                    )
                )
            }
        ).getDownloadTask()
    }

    /**
     * 扫描模组列表并开启对应功能
     * @return 经过补丁的游戏清单（为 null 则表示没什么补丁）与扫描到的本地模组列表
     */
    private suspend fun checkMods(version: Version): Pair<GameManifest?, List<LocalMod>> {
        val modsDir = VersionFolders.MOD.getDir(version.getGameDir())
        val mods = AllModReader(modsDir).readAllLocals()
        version.fpeEmulatorModDetected = detectFpeEmulatorMods(mods)

        if (mods.any { it.id == "touchcontroller" && it.file.isEnabled() }) {
            version.enableTouchProxy = true
        }

        val patched = patchLwjgl3ifyIfNeeded(version, mods)
        return patched to mods
    }

    /**
     * 渲染器兼容性检查
     */
    private suspend fun checkRendererSupport(
        version: Version,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean,
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean
    ) {
        val renderer = Renderers.setCurrentRenderer(version.getRenderer())
        val minecraftVersion = version.getVersionInfo()?.minecraftVersion
        val mcVer = minecraftVersion ?: version.getVersionName()

        // 设备完全支持 Vulkan 时，游戏走 Vulkan 后端渲染，跳过渲染器的版本支持检查
        if (version.hasVulkanBackend()) {
            val request = VulkanCheckRequest(
                driverId = version.getDriver(),
                useCustomDriver = !version.isZinkPreferSystemDriverEnabled()
            )
            if (ensureVulkanSupported(minecraftVersion, request)) return
        }

        val loaded = loadRenderer(renderer, version)
        // FPE 支持可来自 SFPEW 兼容层，也可来自检测到的 FPE 模拟模组
        val fpeProvided = version.fpeEmulatorModDetected ||
                (loaded.sfpewLayerEnabled ?: isSfpewConfiguredFor(renderer, version))
        val unsupportedMin = loaded.getMinMCVersion()?.let { !fpeProvided && mcVer.isLowerVer(it) } ?: false
        val unsupportedMax = loaded.getMaxMCVersion()?.let { mcVer.isBiggerVer(it) } ?: false

        if ((unsupportedMin || unsupportedMax) && !onRendererUnsupported(renderer, version)) {
            throw LaunchRendererDeclined()
        }
    }
}
