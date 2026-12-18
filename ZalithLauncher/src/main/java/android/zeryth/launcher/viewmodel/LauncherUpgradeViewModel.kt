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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.zeryth.launcher.BuildConfig
import android.zeryth.launcher.R
import android.zeryth.launcher.projectInfoSources
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.SimpleListDialog
import android.zeryth.launcher.ui.screens.content.elements.DisabledAlpha
import android.zeryth.launcher.ui.upgrade.UpgradeDialog
import android.zeryth.launcher.ui.upgrade.UpgradeFilesDialog
import android.zeryth.launcher.upgrade.RemoteData
import android.zeryth.launcher.upgrade.TooFrequentOperationException
import android.zeryth.launcher.upgrade.UpgradePrefs
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.utils.network.fetchJsonFromSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val TAG = "LauncherUpgradeVM"

sealed interface LauncherUpgradeOperation {
    data object None : LauncherUpgradeOperation
    /** 已检查到启动器存在新版本，展示更新信息 */
    data class Upgrade(val data: RemoteData) : LauncherUpgradeOperation
    /** 选择要安装的安装包文件 */
    data class SelectApk(val data: RemoteData) : LauncherUpgradeOperation
    /** 打开网盘分享 */
    data class OpenCloudDrive(val cloudDrive: RemoteData.CloudDrive) : LauncherUpgradeOperation
}

/**
 * 用于记录启动器更新 ViewModel
 */
class LauncherUpgradeViewModel: ViewModel() {
    var operation by mutableStateOf<LauncherUpgradeOperation>(LauncherUpgradeOperation.None)

    private val checkMutex = Mutex()

    /**
     * 检查是否在限频时间内
     * @param time 限频时间（毫秒）
     * @param lastCheckTime 上次检查的时间戳
     */
    private fun isWithinRateLimit(
        time: Long,
        lastCheckTime: Long
    ): Boolean {
        val currentTime = System.currentTimeMillis()
        if (lastCheckTime > currentTime) {
            //用户调整到了未来的时间，无法正常判断
            //直接允许进行检查
            return false
        }
        return currentTime - lastCheckTime < time
    }

    /**
     * 更新最后一次检查的时间
     */
    private fun updateLastCheckTime() {
        UpgradePrefs.lastUpgradeCheck = System.currentTimeMillis()
    }

    /**
     * 在启动时，快速完成所有的检查
     */
    fun checkOnAppStart(
        onIsLatest: suspend () -> Unit = {}
    ) {
        viewModelScope.launch {
            if (
                isWithinRateLimit(
                    time = TimeUnit.HOURS.toMillis(1L),
                    lastCheckTime = UpgradePrefs.lastUpgradeCheck
                )
            ) {
                Logger.info(TAG, "App start check: Within rate limit, skipping")
                return@launch
            }

            val data = fetchRemoteData()
            if (data != null) {
                checkForUpgrade(
                    data = data,
                    lastIgnored = UpgradePrefs.lastIgnoredVersion,
                    ignoreDismissedVersions = true, //启动时检查忽略用户已忽略的版本
                    onUpgrade = { data ->
                        operation = LauncherUpgradeOperation.Upgrade(data)
                    },
                    onIsLatest = onIsLatest
                )
            }
            updateLastCheckTime()
        }
    }

    /**
     * 用户在设置内手动点击检查更新
     * @param onInProgress 准备检查更新
     * @param onIsLatest 当前启动器是最新版
     */
    suspend fun checkManually(
        source: UpdateCheckSource = UpdateCheckSource.MIRRORED_JSON,
        onInProgress: suspend () -> Unit = {},
        onIsLatest: suspend () -> Unit = {}
    ): Boolean {
        return checkMutex.withLock {
            if (
                isWithinRateLimit(
                    time = TimeUnit.SECONDS.toMillis(5L),
                    lastCheckTime = UpgradePrefs.lastUpgradeCheck
                )
            ) throw TooFrequentOperationException()

            onInProgress()

            if (source == UpdateCheckSource.GITHUB_LATEST) {
                return@withLock checkGitHubLatest(onIsLatest)
            }

            val data = fetchRemoteData()
            if (data != null) {
                checkForUpgrade(
                    data = data,
                    lastIgnored = UpgradePrefs.lastIgnoredVersion,
                    ignoreDismissedVersions = false,
                    onUpgrade = { data ->
                        operation = LauncherUpgradeOperation.Upgrade(data)
                    },
                    onIsLatest = onIsLatest
                )
            }
            updateLastCheckTime()
            data != null
        }
    }

    /**
     * 从远端获取最新的启动器信息
     */
    private suspend fun fetchRemoteData(): RemoteData? {
        return withContext(Dispatchers.IO) {
            runCatching {
                fetchJsonFromSources(
                    sources = projectInfoSources("v2/latest_version_md.json"),
                    deserializer = RemoteData.serializer()
                )
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                Logger.warning(TAG, "Failed to check for launcher upgrade!", e)
                null
            }
        }
    }

    /**
     * 检查启动器是否需要更新
     * @param lastIgnored 上次弹出更新弹窗时，用户所忽略的版本号
     * @param ignoreDismissedVersions 是否忽略用户已忽略的版本
     * @param onUpgrade 发现需要更新时调用
     * @param onIsLatest 当前已是最新版本时
     */
    private suspend fun checkForUpgrade(
        data: RemoteData,
        lastIgnored: Int?,
        ignoreDismissedVersions: Boolean,
        onUpgrade: suspend (RemoteData) -> Unit,
        onIsLatest: suspend () -> Unit = {}
    ) {
        val currentVersionCode = BuildConfig.VERSION_CODE
        if (currentVersionCode < data.code) {
            //启动器为旧版本
            when {
                ignoreDismissedVersions && lastIgnored == data.code -> {
                    //忽略这次更新
                    Logger.info(TAG, "Launcher update detected: $currentVersionCode -> ${data.code}, but ignored by user")
                }
                else -> {
                    //弹出更新弹窗
                    Logger.info(TAG, "Launcher update detected: $currentVersionCode -> ${data.code}, dialog shown to user")
                    onUpgrade(data)
                }
            }
        } else {
            Logger.info(TAG, "Launcher is running the latest version: $currentVersionCode")
            onIsLatest()
        }
    }

    /**
     * Latest stable GitHub release, only for the About button. A 404 means no
     * stable release exists yet: same outcome as up to date, not an error.
     */
    private suspend fun checkGitHubLatest(onIsLatest: suspend () -> Unit): Boolean {
        var failed = false
        val release = withContext(Dispatchers.IO) {
            runCatching {
                val connection = java.net.URL(GITHUB_LATEST_RELEASE)
                    .openConnection() as java.net.HttpURLConnection
                connection.setRequestProperty("User-Agent", "ZerythLauncher")
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                val status = connection.responseCode
                // 404: no stable release yet, not a failure.
                if (status == 404) return@runCatching null
                if (status !in 200..299) error("HTTP $status")
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                org.json.JSONObject(text)
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                Logger.warning(TAG, "GitHub release check failed", e)
                failed = true
                null
            }
        }
        if (failed) return false
        if (release == null) {
            Logger.info(TAG, "No stable GitHub release yet: treated as latest")
            onIsLatest()
            updateLastCheckTime()
            return true
        }
        val tag = release.optString("tag_name")
        if (compareVersions(tag, BuildConfig.VERSION_NAME) <= 0) {
            Logger.info(TAG, "GitHub release $tag is not newer than ${BuildConfig.VERSION_NAME}")
            onIsLatest()
            updateLastCheckTime()
            return true
        }
        val assetsJson = release.optJSONArray("assets") ?: org.json.JSONArray()
        val assets = (0 until assetsJson.length()).mapNotNull { index ->
            assetsJson.optJSONObject(index)?.let {
                GitHubAsset(it.optString("name"), it.optString("browser_download_url"))
            }
        }
        val abis = android.os.Build.SUPPORTED_ABIS?.toList() ?: emptyList()
        val chosen = selectAsset(assets, abis) ?: release.optString("html_url")
        val chosenName = assets.firstOrNull { it.url == chosen }?.name ?: "GitHub release"
        val body = RemoteData.RemoteBody("en_us", release.optString("body"))
        operation = LauncherUpgradeOperation.Upgrade(
            RemoteData(
                code = 0,
                version = tag.removePrefix("v"),
                createdAt = release.optString("published_at"),
                files = listOf(
                    RemoteData.RemoteFile(
                        fileName = chosenName,
                        uri = chosen,
                        arch = RemoteData.RemoteFile.Arch.ALL
                    )
                ),
                defaultBody = body,
                bodies = listOf(body)
            )
        )
        updateLastCheckTime()
        return true
    }
}

/** Where the About update button looks: the startup check keeps the mirror. */
enum class UpdateCheckSource { MIRRORED_JSON, GITHUB_LATEST }

private const val GITHUB_LATEST_RELEASE =
    "https://api.github.com/repos/ZerythLauncher/Zeryth-Launcher/releases/latest"

internal data class GitHubAsset(val name: String, val url: String)

/** Numeric dotted compare, ignoring a leading v and any -suffix. >0 when remote is newer. */
internal fun compareVersions(remote: String, current: String): Int {
    fun parts(value: String): List<Int> = value.trim()
        .removePrefix("v")
        .substringBefore('-')
        .split('.')
        .map { it.toIntOrNull() ?: 0 }
    val a = parts(remote)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff
    }
    return 0
}

/** ABI-matching APK first, then the universal APK, else null (caller falls back to html_url). */
internal fun selectAsset(assets: List<GitHubAsset>, abis: List<String>): String? {
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    val tokens = abis.map { it.lowercase() }
        .filter { it in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
    for (abi in tokens) {
        apks.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it.url }
    }
    return apks.firstOrNull {
        !it.name.contains("arm", true) && !it.name.contains("x86", true)
    }?.url
}

@Composable
fun LauncherUpgradeOperation(
    operation: LauncherUpgradeOperation,
    onChanged: (LauncherUpgradeOperation) -> Unit,
    onIgnoredClick: (code: Int) -> Unit,
    onLinkClick: (String) -> Unit
) {
    when (operation) {
        is LauncherUpgradeOperation.None -> {}
        is LauncherUpgradeOperation.Upgrade -> {
            UpgradeDialog(
                data = operation.data,
                onDismissRequest = {
                    onChanged(LauncherUpgradeOperation.None)
                },
                onFilesClick = {
                    onChanged(LauncherUpgradeOperation.SelectApk(operation.data))
                },
                onIgnored = {
                    onIgnoredClick(operation.data.code)
                },
                onLinkClick = onLinkClick,
                onCloudDriveClick = { cloudDrive ->
                    onChanged(LauncherUpgradeOperation.OpenCloudDrive(cloudDrive))
                }
            )
        }
        is LauncherUpgradeOperation.SelectApk -> {
            UpgradeFilesDialog(
                data = operation.data,
                onDismissRequest = {
                    onChanged(LauncherUpgradeOperation.None)
                },
                onFileSelected = { file ->
                    onLinkClick(file.uri)
                    onChanged(LauncherUpgradeOperation.None)
                }
            )
        }
        is LauncherUpgradeOperation.OpenCloudDrive -> {
            val current by remember(operation) {
                mutableStateOf<RemoteData.CloudDrive.Link?>(null)
            }
            SimpleListDialog(
                title = stringResource(R.string.upgrade_cloud_drive),
                items = operation.cloudDrive.links,
                onItemSelected = { link ->
                    onLinkClick(link.link)
                },
                onDismissRequest = {
                    onChanged(LauncherUpgradeOperation.None)
                },
                current = current,
                itemLayout = { item, isCurrent, onClick ->
                    CloudDriveLayout(
                        link = item,
                        selected = isCurrent,
                        onClick = onClick
                    )
                },
                showConfirm = true,
                confirmText = {
                    MarqueeText(text = stringResource(R.string.generic_confirm))
                }
            )
        }
    }
}


@Composable
private fun CloudDriveLayout(
    link: RemoteData.CloudDrive.Link,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .clip(shape = MaterialTheme.shapes.large)
            .clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            enabled = enabled
        )
        Column(
            modifier = Modifier.alpha(if (enabled) 1.0f else DisabledAlpha),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            //网盘名称
            MarqueeText(
                modifier = Modifier.fillMaxWidth(),
                text = link.name,
                style = MaterialTheme.typography.labelMedium
            )
            //网盘链接
            MarqueeText(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(0.7f),
                text = link.link,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}