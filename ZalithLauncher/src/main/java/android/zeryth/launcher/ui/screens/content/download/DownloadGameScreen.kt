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

package android.zeryth.launcher.ui.screens.content.download

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import com.google.gson.JsonSyntaxException
import android.zeryth.launcher.R
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.game.account.AccountsManager
import android.zeryth.launcher.game.account.auth_server.AuthServerHelper
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.game.account.isNoLoginRequired
import android.zeryth.launcher.game.account.isReloginRequired
import android.zeryth.launcher.game.account.microsoft.validateAccessToken
import android.zeryth.launcher.game.account.refreshMicrosoft
import android.zeryth.launcher.game.download.game.GameDownloadInfo
import android.zeryth.launcher.game.download.game.GameInstaller
import android.zeryth.launcher.game.download.game.optifine.CantFetchingOptiFineUrlException
import android.zeryth.launcher.game.download.game.optifine.OptiFineForge17IncompatibleException
import android.zeryth.launcher.game.download.jvm_server.JvmCrashException
import android.zeryth.launcher.game.download.jvm_server.isProcessStartRefused
import android.zeryth.launcher.game.version.download.DownloadFailedException
import android.zeryth.launcher.game.version.installed.VersionsManager
import android.zeryth.launcher.notification.NotificationManager
import android.zeryth.launcher.ui.components.AppAlertDialog
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.NotificationCheck
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.ui.components.verticalScrollWithBar
import android.zeryth.launcher.ui.screens.NestedNavDisplay
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.download.game.DownloadGameWithAddonScreen
import android.zeryth.launcher.ui.screens.content.download.game.SelectGameVersionHost
import android.zeryth.launcher.ui.screens.content.download.game.SelectGameVersionScreen
import android.zeryth.launcher.ui.screens.content.elements.TitleTaskFlowDialog
import android.zeryth.launcher.ui.screens.navigateTo
import android.zeryth.launcher.ui.screens.onBack
import android.zeryth.launcher.ui.screens.rememberTransitionSpec
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.network.isUsingMobileData
import android.zeryth.launcher.viewmodel.EventViewModel
import android.zeryth.launcher.viewmodel.sendKeepScreen
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.SerializationException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.util.concurrent.TimeoutException

/** 游戏安装状态操作 */
private sealed interface GameInstallOperation {
    data object None : GameInstallOperation
    /** 开始安装 */
    data object Install : GameInstallOperation
    /** 警告通知权限，可以无视，并直接开始安装 */
    data class WarningForNotification(val info: GameDownloadInfo) : GameInstallOperation
    /** 警告正在使用流量 */
    data class WarningForMobileData(val info: GameDownloadInfo) : GameInstallOperation
    /** 游戏安装出现异常 */
    data class Error(val th: Throwable) : GameInstallOperation
    /** 游戏已成功安装 */
    data object Success : GameInstallOperation
}

private class GameDownloadViewModel: ViewModel() {
    /**
     * 用于刷新游戏下载页面版本名称的检查
     */
    var versionNameErrorCheck by mutableStateOf(false)
    var installOperation by mutableStateOf<GameInstallOperation>(GameInstallOperation.None)

    /**
     * 游戏安装器
     */
    var installer by mutableStateOf<GameInstaller?>(null)

    /**
     * 刷新游戏下载页面内的版本名称检查
     */
    private fun refreshVersionNameCheck() {
        versionNameErrorCheck = !versionNameErrorCheck
    }

    fun install(
        context: Context,
        info: GameDownloadInfo,
        onStart: () -> Unit = {},
        onStop: () -> Unit = {},
    ) {
        installOperation = GameInstallOperation.Install
        installer = GameInstaller(context, info, viewModelScope).also {
            it.installGame(
                onInstalled = { version ->
                    installer = null
                    VersionsManager.refresh("[DownloadGame] GameInstaller.onInstalled", version)
                    installOperation = GameInstallOperation.Success
                    refreshVersionNameCheck()
                    onStop()
                    if (info.rustEngine) {
                        launchRustEngine(context, info, version)
                    }
                },
                onError = { th ->
                    installer = null
                    installOperation = GameInstallOperation.Error(th)
                    refreshVersionNameCheck()
                    onStop()
                },
                onGameAlreadyInstalled = {
                    //很有可能发生在刚安装完成，再次点击安装按钮时
                    //重置状态，避免无法发起新的安装的问题
                    installOperation = GameInstallOperation.None
                    //保险起见，再次刷新版本名称错误检查
                    refreshVersionNameCheck()
                    onStop()
                }
            )
        }
        onStart()
    }

    /**
     * Launch the Rust engine (Starling/Horizon native activity) after a
     * Rust-selected install. Stages the vanilla layout + session/args for
     * the engine and starts it (Phase 2 routing); the version list refresh
     * is async, so this resolves folders directly instead of via Version.
     */
    private fun launchRustEngine(context: Context, info: GameDownloadInfo, versionName: String) {
        viewModelScope.launch {
            val account = android.zeryth.launcher.game.account.AccountsManager.currentAccountFlow.value
            // Same refresh the Play path (GameLaunchFlow) does before handing
            // the account to the engine, so the session file written by
            // prepareAndLaunch carries a fresh token instead of a stale one.
            if (!refreshRustAccount(context, account)) return@launch
            val error = android.zeryth.launcher.game.rustengine.RustEngineLauncher.prepareAndLaunch(
                context = context,
                gameHome = java.io.File(android.zeryth.launcher.game.path.getGameHome()),
                versionDir = java.io.File(android.zeryth.launcher.game.path.getVersionsHome(), versionName),
                versionName = versionName,
                vanillaId = info.gameVersion,
                account = account
            )
            if (error != null) {
                Logger.warning("DownloadGame", error)
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Refresh the current account exactly like the Play path
     * (GameLaunchFlow's Rust branch) so the engine receives a fresh
     * session. Returns false only when re-login is required: launching
     * with a dead token would strand the player offline in-engine.
     * Other failures are best-effort — log and launch with the existing
     * credentials, the engine falls back to offline if rejected.
     */
    private suspend fun refreshRustAccount(context: Context, account: Account?): Boolean {
        if (account == null || account.isNoLoginRequired()) return true
        if (!AccountsManager.isLaunchCheckNeeded(account)) return true
        try {
            if (account.isMicrosoftAccount()) {
                val expired = System.currentTimeMillis() > account.expiresAt - 5 * 60 * 1000
                if (expired || !validateAccessToken(account)) {
                    account.refreshMicrosoft(Task.runTask(task = {}))
                }
            } else {
                val helper = AuthServerHelper(
                    baseUrl = account.otherBaseUrl!!,
                    serverName = account.accountType!!,
                    email = account.otherAccount!!,
                    password = account.otherPassword!!
                )
                if (!helper.validateOrRefresh(context, account)) {
                    helper.passwordLogin(context, account)
                }
            }
            AccountsManager.markSessionValidated(account)
            AccountsManager.suspendSaveAccount(account)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Logger.warning("DownloadGame", "Rust launch account refresh failed: ${e.message}")
            if (e.isReloginRequired()) {
                Toast.makeText(context, e.message ?: "Session expired, please sign in again", Toast.LENGTH_LONG).show()
                return false
            }
            return true
        }
    }

    fun cancel() {
        installer?.cancelInstall()
        installer = null
        installOperation = GameInstallOperation.None
        refreshVersionNameCheck()
    }

    override fun onCleared() {
        cancel()
    }
}

@Composable
private fun rememberGameDownloadViewModel(
    key: NestedNavKey.DownloadGame
): GameDownloadViewModel {
    return viewModel(
        key = key.toString()
    ) {
        GameDownloadViewModel()
    }
}

@Composable
fun DownloadGameScreen(
    key: NestedNavKey.DownloadGame,
    mainScreenKey: TitledNavKey?,
    downloadScreenKey: TitledNavKey?,
    downloadGameScreenKey: TitledNavKey?,
    onCurrentKeyChange: (TitledNavKey?) -> Unit,
    eventViewModel: EventViewModel
) {
    val viewModel: GameDownloadViewModel = rememberGameDownloadViewModel(key)

    val context = LocalContext.current
    val backStack = key.backStack
    val stackTopKey = backStack.lastOrNull()
    LaunchedEffect(stackTopKey) {
        onCurrentKeyChange(stackTopKey)
    }

    GameInstallOperation(
        gameInstallOperation = viewModel.installOperation,
        updateOperation = { viewModel.installOperation = it },
        installer = viewModel.installer,
        onInstall = { info ->
            viewModel.install(
                context = context,
                info = info,
                onStart = {
                    eventViewModel.sendKeepScreen(true)
                },
                onStop = {
                    eventViewModel.sendKeepScreen(false)
                }
            )
        },
        onCancel = {
            viewModel.cancel()
            eventViewModel.sendKeepScreen(false)
        }
    )

    if (backStack.isNotEmpty()) {
        NestedNavDisplay(
            ownerKey = key,
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = {
                onBack(backStack)
            },
            extraDecorators = listOf(
                rememberViewModelStoreNavEntryDecorator()
            ),
            transitionSpec = rememberTransitionSpec(),
            popTransitionSpec = rememberTransitionSpec(),
            entryProvider = entryProvider {
                entry<NormalNavKey.DownloadGame.SelectGameVersion> {
                    SelectGameVersionScreen(
                        host = SelectGameVersionHost.Download(
                            mainScreenKey = mainScreenKey,
                            downloadScreenKey = downloadScreenKey,
                            downloadGameScreenKey = downloadGameScreenKey
                        ),
                        eventViewModel = eventViewModel,
                    ) { version ->
                        backStack.navigateTo(
                            NormalNavKey.DownloadGame.Addons(
                                gameVersion = version.version.id,
                                type = version.type,
                            )
                        )
                    }
                }
                entry<NormalNavKey.DownloadGame.Addons> { key ->
                    val context = LocalContext.current
                    DownloadGameWithAddonScreen(
                        mainScreenKey = mainScreenKey,
                        downloadScreenKey = downloadScreenKey,
                        downloadGameScreenKey = downloadGameScreenKey,
                        key = key,
                        refreshErrorCheck = viewModel.versionNameErrorCheck
                    ) { info ->
                        if (viewModel.installOperation !is GameInstallOperation.None) {
                            //不是待安装状态，拒绝此次安装
                            return@DownloadGameWithAddonScreen
                        }
                        if (!NotificationManager.checkNotificationEnabled(context)) {
                            //警告通知权限
                            viewModel.installOperation = GameInstallOperation.WarningForNotification(info)
                        } else {
                            if (isUsingMobileData(context)) {
                                //警告正在使用流量
                                viewModel.installOperation = GameInstallOperation.WarningForMobileData(info)
                            } else {
                                viewModel.install(
                                    context = context,
                                    info = info,
                                    onStart = {
                                        eventViewModel.sendKeepScreen(true)
                                    },
                                    onStop = {
                                        eventViewModel.sendKeepScreen(false)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        )
    } else {
        Box(Modifier.fillMaxSize())
    }
}

@Composable
private fun GameInstallOperation(
    gameInstallOperation: GameInstallOperation,
    updateOperation: (GameInstallOperation) -> Unit = {},
    installer: GameInstaller?,
    onInstall: (GameDownloadInfo) -> Unit,
    onCancel: () -> Unit
) {
    when (gameInstallOperation) {
        is GameInstallOperation.None -> {}
        is GameInstallOperation.WarningForNotification -> {
            NotificationCheck(
                text = stringResource(R.string.notification_data_jvm_service_message),
                onGranted = {
                    //权限被授予，开始安装
                    onInstall(gameInstallOperation.info)
                },
                onIgnore = {
                    //用户不想授权，但是支持继续进行安装
                    onInstall(gameInstallOperation.info)
                },
                onDismiss = {
                    updateOperation(GameInstallOperation.None)
                }
            )
        }
        is GameInstallOperation.WarningForMobileData -> {
            SimpleAlertDialog(
                title = stringResource(R.string.generic_warning),
                text = stringResource(R.string.download_install_warning_mobile_data),
                confirmText = stringResource(R.string.generic_anyway),
                onDismiss = {
                    updateOperation(GameInstallOperation.None)
                },
                onConfirm = {
                    //用户坚持使用移动网络
                    onInstall(gameInstallOperation.info)
                }
            )
        }
        is GameInstallOperation.Install -> {
            if (installer != null) {
                val installGame = installer.tasksFlow.collectAsStateWithLifecycle()
                val installLog = installer.logOutput.collectAsStateWithLifecycle()
                if (installGame.value.isNotEmpty()) {
                    //安装游戏流程对话框
                    TitleTaskFlowDialog(
                        title = stringResource(R.string.download_game_install_title),
                        tasks = installGame.value,
                        onCancel = {
                            onCancel()
                            updateOperation(GameInstallOperation.None)
                        },
                        logOutput = installLog.value
                    )
                }
            }
        }
        is GameInstallOperation.Error -> {
            val th = gameInstallOperation.th
            Logger.error("InstallGame", "Failed to download the game!", th)
            val message = when (th) {
                is HttpRequestTimeoutException, is SocketTimeoutException, is TimeoutException -> stringResource(R.string.error_timeout)
                is UnknownHostException, is UnresolvedAddressException -> stringResource(R.string.error_network_unreachable)
                is ConnectException -> stringResource(R.string.error_connection_failed)
                is SerializationException, is JsonSyntaxException -> stringResource(R.string.error_parse_failed)
                is CantFetchingOptiFineUrlException -> stringResource(R.string.download_install_error_cant_fetch_optifine_download_url)
                is OptiFineForge17IncompatibleException -> stringResource(R.string.download_install_error_optifine_forge17_incompatible, th.buildof)
                is JvmCrashException -> stringResource(R.string.download_install_error_jvm_crash, th.code)
                is DownloadFailedException -> stringResource(R.string.download_install_error_download_failed)
                else -> when {
                    th.isProcessStartRefused() -> stringResource(R.string.download_install_error_process_start)
                    else -> th.localizedMessage ?: th.message ?: th::class.qualifiedName ?: "Unknown error"
                }
            }
            val dismiss = {
                updateOperation(GameInstallOperation.None)
            }
            AppAlertDialog(
                onDismissRequest = dismiss,
                title = {
                    Text(text = stringResource(R.string.download_install_error_title))
                },
                text = {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fadeEdge(state = scrollState)
                            .verticalScrollWithBar(state = scrollState),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(text = stringResource(R.string.download_install_error_message))
                        Text(text = message)
                    }
                },
                confirmButton = {
                    Button(onClick = dismiss) {
                        MarqueeText(text = stringResource(R.string.generic_confirm))
                    }
                }
            )
        }
        is GameInstallOperation.Success -> {
            SimpleAlertDialog(
                title = stringResource(R.string.download_install_success_title),
                text = stringResource(R.string.download_install_success_message)
            ) {
                updateOperation(GameInstallOperation.None)
            }
        }
    }
}