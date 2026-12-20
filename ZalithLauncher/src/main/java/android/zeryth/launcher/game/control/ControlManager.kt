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

package android.zeryth.launcher.game.control

import android.content.Context
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.layout.loadLayoutFromFile
import com.movtery.layer_controller.layout.loadLayoutFromFileUncheck
import com.movtery.layer_controller.layout.loadLayoutFromString
import com.movtery.layer_controller.observable.ObservableControlLayout
import com.movtery.layer_controller.utils.newRandomFileName
import com.movtery.layer_controller.utils.saveToFile
import android.zeryth.launcher.context.copyAssetFile
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.utils.file.readString
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import org.apache.commons.io.FileUtils
import java.io.File
import java.io.InputStream

private const val TAG = "ControlManager"

/** Reserved filename for the launcher's bundled default Zalith 2 layout. */
const val BUILTIN_CONTROL_FILENAME = "zeryth_builtin_default_layout.json"

/** Reserved filename for the bundled Pocket Edition (Bedrock-style) preset. */
const val POCKET_EDITION_CONTROL_FILENAME = "pocket_edition_layout.json"

/** Bundled layouts: protected from deletion and restorable to their factory asset. */
private val BUILTIN_CONTROL_FILENAMES = setOf(
    BUILTIN_CONTROL_FILENAME,
    POCKET_EDITION_CONTROL_FILENAME
)

/** The asset a bundled layout is restored from, or null for a user layout. */
private fun builtinAssetName(fileName: String): String? = when (fileName) {
    BUILTIN_CONTROL_FILENAME -> "default_layout.json"
    POCKET_EDITION_CONTROL_FILENAME -> POCKET_EDITION_CONTROL_FILENAME
    else -> null
}

/**
 * 控制布局管理者
 */
object ControlManager {
    private val scope = CoroutineScope(Dispatchers.IO)

    private val _dataList = MutableStateFlow<List<ControlData>>(emptyList())
    val dataList = _dataList.asStateFlow()

    private var currentJob: Job? = null

    private val _selectedLayout = MutableStateFlow<ControlData?>(null)
    /** 当前选择的控制布局 */
    val selectedLayout = _selectedLayout.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    /** 是否正在刷新控制布局 */
    val isRefreshing = _isRefreshing.asStateFlow()

    /**
     * 获取一个新的布局文件文件，名称随机
     */
    private fun getNewRandomFile() = File(PathManager.DIR_CONTROL_LAYOUTS, "${newRandomFileName()}.json")

    /**
     * 检查当前是否不存在控制布局，不存在则解压一份默认控制布局
     * @param context 访问assets的上下文
     */
    fun checkDefaultAndRefresh(context: Context) {
        scope.launch(Dispatchers.IO) {
            // Always ensure the bundled built-in layout exists at the reserved path.
            seedBuiltInControlLayout(context)
            refresh()
        }
    }

    /**
     * Ensures the bundled default Zalith 2 layout exists at the reserved filename.
     * Only seeds the file when it is absent so that user edits are preserved across launches.
     * Use [restoreBuiltInLayout] to explicitly reset to the factory default.
     */
    fun seedBuiltInControlLayout(context: Context) {
        try {
            val dir = PathManager.DIR_CONTROL_LAYOUTS
            if (!dir.exists()) dir.mkdirs()
            val builtInFile = File(dir, BUILTIN_CONTROL_FILENAME)
            context.copyAssetFile(fileName = "default_layout.json", output = builtInFile, overwrite = false)
            // The Pocket Edition preset is bundled the same way: seeded once,
            // user edits kept, restorable from the control manager.
            context.copyAssetFile(
                fileName = POCKET_EDITION_CONTROL_FILENAME,
                output = File(dir, POCKET_EDITION_CONTROL_FILENAME),
                overwrite = false
            )
            Logger.info(TAG, "Seeded built-in default Zalith 2 layout (kept existing edits).")
        } catch (e: Exception) {
            Logger.warning(TAG, "Failed to seed built-in Zalith 2 layout", e)
        }
    }

    fun refresh() {
        currentJob?.cancel()
        currentJob = scope.launch(Dispatchers.IO) {
            _isRefreshing.update { true }

            _dataList.update { emptyList() }
            PathManager.DIR_CONTROL_LAYOUTS.listFiles()?.mapNotNull { file ->
                if (!(file.isFile && file.exists() && file.extension.equals("json", true))) return@mapNotNull null

                var isSupport = true
                val layout: ControlLayout = try {
                    loadLayoutFromFile(file)
                } catch (_: IllegalArgumentException) {
                    isSupport = false
                    runCatching {
                        loadLayoutFromFileUncheck(file)
                    }.onFailure { e ->
                        Logger.warning(TAG, "Failed to load control layout! file = $file", e)
                    }.getOrNull() ?: return@mapNotNull null
                } catch (e: Exception) {
                    Logger.warning(TAG, "Failed to load control layout! file = $file", e)
                    return@mapNotNull null
                }

                ControlData(
                    file = file,
                    controlLayout = ObservableControlLayout(layout),
                    isSupport = isSupport,
                    isBuiltIn = file.name in BUILTIN_CONTROL_FILENAMES
                )
            }?.let { list ->
                _dataList.update {
                    list.sortedWith(
                        compareByDescending<ControlData> { it.isBuiltIn }
                            // The bundled default stays the first fallback layout.
                            .thenBy { if (it.file.name == BUILTIN_CONTROL_FILENAME) 0 else 1 }
                            .thenBy { if (it.isSupport) it.controlLayout.info.name.default else it.file.name }
                    )
                }
            }
            checkSettings()

            _isRefreshing.update { false }
        }
    }

    /**
     * 检查并更新设置
     */
    private fun checkSettings() {
        val setting = ControlSettings.controlLayout.getValue()

        val layout = _dataList.value.find { it.file.name == setting && it.isSupport }
            ?: dataList.value.firstOrNull { it.isSupport }
                ?.also { ControlSettings.controlLayout.save(it.file.name) }

        if (layout == null) {
            ControlSettings.controlLayout.reset()
        }

        _selectedLayout.update { layout }
    }

    /**
     * Overwrites a bundled layout file with its original asset, restoring it
     * to the factory default state.
     * @param fileName the bundled layout to restore (defaults to the Zalith 2 default)
     */
    fun restoreBuiltInLayout(
        context: Context,
        fileName: String = BUILTIN_CONTROL_FILENAME,
        onSuccess: () -> Unit = {},
        onError: (Exception) -> Unit = {}
    ) {
        val assetName = builtinAssetName(fileName) ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = PathManager.DIR_CONTROL_LAYOUTS
                if (!dir.exists()) dir.mkdirs()
                val builtInFile = File(dir, fileName)
                context.copyAssetFile(fileName = assetName, output = builtInFile, overwrite = true)
                Logger.info(TAG, "Restored built-in layout $fileName to factory default.")
                refresh()
            }.onSuccess {
                withContext(Dispatchers.Main) { onSuccess() }
            }.onFailure { e ->
                Logger.warning(TAG, "Failed to restore built-in layout", e)
                withContext(Dispatchers.Main) { onError(e as Exception) }
            }
        }
    }

    /**
     * 选择控制布局
     */
    fun selectControl(data: ControlData) {
        if (!data.file.exists() || !data.isSupport) return
        ControlSettings.controlLayout.save(data.file.name)
        ControlSettings.controlType.save("zalith2")
        _selectedLayout.update { data }
    }

    /**
     * 在协程内删除控制布局
     */
    fun deleteControl(data: ControlData) {
        if (data.isBuiltIn) {
            Logger.warning(TAG, "Attempted to delete built-in layout — blocked.")
            return
        }
        scope.launch(Dispatchers.IO) {
            if (!data.file.exists()) return@launch
            FileUtils.deleteQuietly(data.file)
            refresh()
        }
    }

    /**
     * 在协程内保存控制布局的数据
     */
    fun saveControl(
        data: ControlData,
        submitError: (Exception) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            if (!data.file.exists()) {
                refresh()
                return@launch
            }
            val layout = data.controlLayout.pack()
            try {
                layout.saveToFile(data.file)
            } catch (e: Exception) {
                submitError(e)
//                FileUtils.deleteQuietly(data.file)
            }
            refresh()
        }
    }

    /**
     * 尝试导入控制布局
     */
    suspend fun importControl(
        inputStream: InputStream,
        onSerializationError: (Exception) -> Unit,
        catchedError: (Exception) -> Unit,
        onFinished: () -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        val file = getNewRandomFile()
        try {
            inputStream.use { stream ->
                val jsonString = stream.readString()
                val layout = loadLayoutFromString(jsonString)
                layout.saveToFile(file)
            }
            onFinished()
        } catch (e: SerializationException) {
            FileUtils.deleteQuietly(file)
            onSerializationError(e)
        } catch (e: Exception) {
            FileUtils.deleteQuietly(file)
            catchedError(e)
        }
    }
}