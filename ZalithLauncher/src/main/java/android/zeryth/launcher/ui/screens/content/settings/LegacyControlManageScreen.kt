package android.zeryth.launcher.ui.screens.content.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.nonInteractiveScrollbar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.zeryth.launcher.R
import android.zeryth.launcher.ui.theme.itemColor
import android.zeryth.launcher.ui.theme.onItemColor
import android.zeryth.launcher.game.control.legacy.LegacyControlData
import android.zeryth.launcher.game.control.legacy.LegacyControlInfo
import android.zeryth.launcher.game.control.legacy.LegacyControlManager
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.ui.components.AnimatedDirection
import android.zeryth.launcher.ui.components.AnimatedRow
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.BackgroundCard
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.EdgeDirection
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.MarqueeText
import android.zeryth.launcher.ui.components.OwnOutlinedTextField
import android.zeryth.launcher.ui.components.ScalingActionButton
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.fadeEdge
import android.zeryth.launcher.utils.animation.getAnimateTween
import android.zeryth.launcher.utils.file.shareFile
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.utils.string.getMessageOrToString
import android.zeryth.launcher.utils.string.isEmptyOrBlank
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import android.zeryth.launcher.game.control.ControlData
import android.zeryth.launcher.game.control.legacy.LegacyControlConverter
import android.zeryth.launcher.ui.components.SimpleEditDialog
import android.zeryth.launcher.ui.screens.main.control_editor.edit_translatable.EditTranslatableTextDialog
import androidx.compose.ui.platform.LocalConfiguration
import com.movtery.layer_controller.observable.ObservableControlLayout
import com.movtery.layer_controller.observable.ObservableTranslatableString
import com.movtery.layer_controller.utils.VERSION_NAME_LENGTH
import kotlinx.coroutines.launch

private sealed interface LegacyOperation {
    data object None : LegacyOperation
    data object CreateNew : LegacyOperation
    data class Delete(val data: LegacyControlData) : LegacyOperation
    data class EditInfo(val data: LegacyControlData) : LegacyOperation
    data class EditText(
        val data: LegacyControlData,
        val string: ObservableTranslatableString,
        val type: EditTextType
    ) : LegacyOperation

    data class EditDescription(
        val data: LegacyControlData,
        val string: ObservableTranslatableString
    ) : LegacyOperation

    data class EditVersion(
        val data: LegacyControlData,
        val converted: ControlData
    ) : LegacyOperation

    data class RestoreBuiltIn(val data: LegacyControlData) : LegacyOperation
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LegacyControlManageContent(
    modifier: Modifier = Modifier,
    isVisible: Boolean,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit,
    eventViewModel: EventViewModel
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val dataList by LegacyControlManager.dataList.collectAsStateWithLifecycle()
    val selectedLayout by LegacyControlManager.selectedLayout.collectAsStateWithLifecycle()
    val isRefreshing by LegacyControlManager.isRefreshing.collectAsStateWithLifecycle()

    var operation by remember { mutableStateOf<LegacyOperation>(LegacyOperation.None) }

    // Auto-refresh: load layouts whenever this tab first becomes visible
    LaunchedEffect(Unit) {
        LegacyControlManager.refresh()
    }

    val editorLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        LegacyControlManager.refresh()
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            uris.forEach { uri ->
                context.contentResolver.openInputStream(uri)?.let { stream ->
                    LegacyControlManager.importControl(
                        inputStream = stream,
                        onNotLegacy = {
                            submitError(
                                ErrorViewModel.ThrowableMessage(
                                    title = androidText(R.string.generic_warning),
                                    message = androidText(R.string.legacy_control_manage_not_legacy)
                                )
                            )
                        },
                        onError = { e ->
                            submitError(
                                ErrorViewModel.ThrowableMessage(
                                    title = androidText(R.string.generic_error),
                                    message = androidText(
                                        R.string.legacy_control_manage_import_failed,
                                        e.getMessageOrToString()
                                    )
                                )
                            )
                        }
                    )
                }
            }
        }
    }

    when (val op = operation) {
        is LegacyOperation.None -> {}
        is LegacyOperation.CreateNew -> {
            LegacyCreateNewDialog(
                onDismissRequest = { operation = LegacyOperation.None },
                onCreate = { name ->
                    LegacyControlManager.createNew(name)
                    operation = LegacyOperation.None
                }
            )
        }
        is LegacyOperation.Delete -> {
            val layoutName = op.data.info.name.ifEmpty { op.data.file.name }
            SimpleAlertDialog(
                title = stringResource(R.string.generic_warning),
                text = stringResource(R.string.legacy_control_manage_delete_message, layoutName),
                onDismiss = { operation = LegacyOperation.None },
                onConfirm = {
                    LegacyControlManager.deleteControl(op.data)
                    operation = LegacyOperation.None
                }
            )
        }
        is LegacyOperation.EditInfo -> {
            LegacyEditInfoDialog(
                data = op.data,
                onDismissRequest = { operation = LegacyOperation.None },
                onSave = { newInfo ->
                    LegacyControlManager.saveInfo(op.data, newInfo)
                    operation = LegacyOperation.None
                }
            )
        }
        is LegacyOperation.EditText -> {
            EditTranslatableTextDialog(
                title = stringResource(op.type.titleRes),
                text = op.string,
                onDismissRequest = {
                    op.string.reset()
                    operation = LegacyOperation.None
                },
                onClose = {
                    if (!op.type.allowEmpty) {
                        if (op.string.default.isEmptyOrBlank()) return@EditTranslatableTextDialog
                        if (op.string.matchQueue.any { it.value.isEmptyOrBlank() }) return@EditTranslatableTextDialog
                    }
                    val info = when (op.type) {
                        EditTextType.NAME -> op.data.info.copy(name = op.string.default)
                        EditTextType.AUTHOR -> op.data.info.copy(author = op.string.default)
                    }
                    LegacyControlManager.saveInfo(op.data, info)
                    operation = LegacyOperation.None
                },
                allowEmpty = op.type.allowEmpty,
                closeText = stringResource(R.string.generic_save),
                take = op.type.length
            )
        }
        is LegacyOperation.EditDescription -> {
            EditTranslatableTextDialog(
                title = stringResource(R.string.control_manage_info_description),
                text = op.string,
                singleLine = false,
                onDismissRequest = {
                    op.string.reset()
                    operation = LegacyOperation.None
                },
                onClose = {
                    LegacyControlManager.saveInfo(op.data, op.data.info.copy(desc = op.string.default))
                    operation = LegacyOperation.None
                },
                closeText = stringResource(R.string.generic_save)
            )
        }
        is LegacyOperation.EditVersion -> {
            val info = op.converted.controlLayout.info
            SimpleEditDialog(
                title = stringResource(R.string.control_manage_create_new_version_name),
                value = info.versionName,
                onValueChange = {
                    info.versionName = it.take(VERSION_NAME_LENGTH)
                },
                supportingText = {
                    Text(stringResource(R.string.generic_input_length, info.versionName.length, VERSION_NAME_LENGTH))
                },
                singleLine = true,
                onDismissRequest = {
                    info.resetVersionName()
                    operation = LegacyOperation.None
                },
                onConfirm = {
                    LegacyControlManager.saveInfo(op.data, op.data.info.copy(version = info.versionName))
                    operation = LegacyOperation.None
                }
            )
        }
        is LegacyOperation.RestoreBuiltIn -> {
            SimpleAlertDialog(
                title = stringResource(R.string.generic_warning),
                text = stringResource(R.string.control_manage_builtin_restore_message),
                confirmText = stringResource(R.string.control_manage_builtin_restore_confirm),
                onConfirm = {
                    LegacyControlManager.restoreBuiltInLayout()
                    operation = LegacyOperation.None
                },
                onDismiss = {
                    operation = LegacyOperation.None
                }
            )
        }
    }

    // Convert legacy layouts to ControlData so this tab reuses the exact Zalith2
    // list/info components; every callback is routed back to LegacyControlManager.
    val locale = LocalConfiguration.current.locales[0]
    val density = LocalDensity.current.density
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val conversionMetrics = remember(density, screenWidthDp, screenHeightDp) {
        LegacyControlConverter.ConversionMetrics(
            screenWidthPx = (screenWidthDp * density).toInt(),
            screenHeightPx = (screenHeightDp * density).toInt(),
            density = density,
            buttonScale = ControlSettings.buttonScale.getValue().toFloat()
        )
    }
    val convertedList = remember(dataList, conversionMetrics) {
        dataList.mapNotNull { legacy ->
            val layout = LegacyControlConverter.convert(legacy.file, conversionMetrics) ?: return@mapNotNull null
            legacy to ControlData(
                file = legacy.file,
                controlLayout = ObservableControlLayout(layout),
                isSupport = true,
                isBuiltIn = legacy.isBuiltIn
            )
        }
    }
    val legacyByFile = convertedList.associate { it.second.file to it.first }
    val selectedConverted = convertedList.firstOrNull { it.first.file == selectedLayout?.file }?.second

    AnimatedRow(
        modifier = modifier,
        isVisible = isVisible
    ) {
        AnimatedItem { ctx ->
            ControlLayoutList(
                modifier = Modifier
                    .weight(0.5f)
                    .animated(ctx, from = AnimatedDirection.Right),
                dataList = convertedList.map { it.second },
                locale = locale,
                isLoading = isRefreshing,
                onRefresh = {
                    LegacyControlManager.refresh()
                },
                onCreate = {
                    operation = LegacyOperation.CreateNew
                },
                onCopy = { data ->
                    legacyByFile[data.file]?.let { LegacyControlManager.duplicate(it) }
                },
                onDelete = { data ->
                    legacyByFile[data.file]?.let { operation = LegacyOperation.Delete(it) }
                },
                onRestore = { data ->
                    legacyByFile[data.file]?.let { operation = LegacyOperation.RestoreBuiltIn(it) }
                },
                eventViewModel = eventViewModel,
                selectedFileName = selectedLayout?.file?.name,
                onSelectControl = { data ->
                    legacyByFile[data.file]?.let { LegacyControlManager.selectControl(it) }
                },
                onImportOverride = {
                    importLauncher.launch(arrayOf("application/json", "*/*"))
                }
            )
        }
        AnimatedItem { ctx ->
            ControlLayoutInfo(
                modifier = Modifier
                    .weight(0.5f)
                    .animated(ctx, from = AnimatedDirection.Right),
                isLoading = isRefreshing,
                data = selectedConverted,
                locale = locale,
                onShareLayout = { data ->
                    legacyByFile[data.file]?.let { shareFile(context, it.file) }
                },
                onEditLayout = { data ->
                    legacyByFile[data.file]?.let {
                        val intent = android.content.Intent(context, net.kdt.pojavlaunch.CustomControlsActivity::class.java)
                        intent.putExtra(net.kdt.pojavlaunch.CustomControlsActivity.BUNDLE_CONTROL_PATH, it.file.absolutePath)
                        editorLauncher.launch(intent)
                    }
                },
                onEditText = { data, string, type ->
                    legacyByFile[data.file]?.let {
                        operation = LegacyOperation.EditText(it, string, type)
                    }
                },
                onEditDescription = { data ->
                    legacyByFile[data.file]?.let {
                        operation = LegacyOperation.EditDescription(it, data.controlLayout.info.description)
                    }
                },
                onEditVersion = { data ->
                    legacyByFile[data.file]?.let {
                        operation = LegacyOperation.EditVersion(it, data)
                    }
                },
                extraInfoContent = { converted ->
                    val legacy = legacyByFile[converted.file]
                    if (legacy != null) {
                        item {
                            ControlInfoItem(
                                modifier = Modifier.fillMaxWidth(),
                                title = stringResource(R.string.legacy_control_manage_info_buttons),
                                value = legacy.buttonCount.toString(),
                                onEdit = { operation = LegacyOperation.EditInfo(legacy) }
                            )
                        }
                        item {
                            ControlInfoItem(
                                modifier = Modifier.fillMaxWidth(),
                                title = stringResource(R.string.legacy_control_manage_info_joysticks),
                                value = legacy.joystickCount.toString(),
                                onEdit = { operation = LegacyOperation.EditInfo(legacy) }
                            )
                        }
                        item {
                            ControlInfoItem(
                                modifier = Modifier.fillMaxWidth(),
                                title = stringResource(R.string.legacy_control_manage_info_drawers),
                                value = legacy.drawerCount.toString(),
                                onEdit = { operation = LegacyOperation.EditInfo(legacy) }
                            )
                        }
                        item {
                            ControlInfoItem(
                                modifier = Modifier.fillMaxWidth(),
                                title = stringResource(R.string.legacy_control_manage_info_format_version),
                                value = legacy.formatVersion.toString(),
                                onEdit = { operation = LegacyOperation.EditInfo(legacy) }
                            )
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun LegacyCreateNewDialog(
    onDismissRequest: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.legacy_control_manage_create_new),
                    style = MaterialTheme.typography.titleMedium
                )
                OwnOutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = name,
                    onValueChange = { name = it.take(64) },
                    label = { Text(stringResource(R.string.control_manage_create_new_name)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        modifier = Modifier.weight(1f),
                        onClick = onDismissRequest
                    ) { MarqueeText(text = stringResource(R.string.generic_cancel)) }
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = { onCreate(name.ifEmpty { "New Layout" }) },
                        enabled = true
                    ) { MarqueeText(text = stringResource(R.string.legacy_control_manage_create_new)) }
                }
            }
        }
    }
}

@Composable
private fun LegacyEditInfoDialog(
    data: LegacyControlData,
    onDismissRequest: () -> Unit,
    onSave: (LegacyControlInfo) -> Unit
) {
    var name by remember { mutableStateOf(data.info.name) }
    var author by remember { mutableStateOf(data.info.author) }
    var version by remember { mutableStateOf(data.info.version) }
    var desc by remember { mutableStateOf(data.info.desc) }

    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.legacy_control_manage_edit_info),
                    style = MaterialTheme.typography.titleMedium
                )

                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fadeEdge(state = scrollState)
                        .verticalScroll(scrollState)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OwnOutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = name,
                        onValueChange = { name = it.take(64) },
                        label = { Text(stringResource(R.string.control_manage_create_new_name)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large
                    )
                    OwnOutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = author,
                        onValueChange = { author = it.take(64) },
                        label = { Text(stringResource(R.string.control_manage_create_new_author)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large
                    )
                    OwnOutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = version,
                        onValueChange = { version = it.take(32) },
                        label = { Text(stringResource(R.string.control_manage_create_new_version_name)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large
                    )
                    OwnOutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = desc,
                        onValueChange = { desc = it.take(256) },
                        label = { Text(stringResource(R.string.control_manage_info_description)) },
                        singleLine = false,
                        shape = MaterialTheme.shapes.large
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        modifier = Modifier.weight(1f),
                        onClick = onDismissRequest
                    ) { MarqueeText(text = stringResource(R.string.generic_cancel)) }
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onSave(LegacyControlInfo(name = name, author = author, version = version, desc = desc))
                        }
                    ) { MarqueeText(text = stringResource(R.string.generic_save)) }
                }
            }
        }
    }
}
