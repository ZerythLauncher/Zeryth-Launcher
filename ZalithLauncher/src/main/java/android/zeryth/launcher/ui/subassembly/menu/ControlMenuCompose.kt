package android.zeryth.launcher.ui.subassembly.menu

import android.app.Activity
import android.content.Intent
import android.provider.DocumentsContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.zeryth.launcher.R
import android.zeryth.launcher.setting.ControlSettings
import android.zeryth.launcher.ui.theme.ZalithLauncherTheme
import net.kdt.pojavlaunch.Tools
import net.kdt.pojavlaunch.customcontrols.ControlData
import net.kdt.pojavlaunch.customcontrols.ControlDrawerData
import net.kdt.pojavlaunch.customcontrols.ControlJoystickData
import net.kdt.pojavlaunch.customcontrols.ControlLayout
import net.kdt.pojavlaunch.customcontrols.EditorExitable

/**
 * Compose Material3 replacement for the ZL1 View-based ControlMenu panel.
 * Same arrangement and actions as view_control_menu.xml, styled with the
 * app's Compose theme (rounded tonal buttons, surface containers), and
 * routed to the same ControlLayout calls.
 */
/** Bridge for Java hosts (CustomControlsActivity): returns the ComposeView content lambda. */
fun controlMenuContent(
    activity: Activity,
    exitListener: EditorExitable,
    controlLayout: ControlLayout,
    export: Boolean = true
): @Composable () -> Unit = {
    ControlMenuPanelThemed(activity, exitListener, controlLayout, export)
}

@Composable
fun ControlMenuPanelThemed(
    activity: Activity,
    exitListener: EditorExitable,
    controlLayout: ControlLayout,
    export: Boolean = true
) {
    ZalithLauncherTheme {
        ControlMenuPanel(activity, exitListener, controlLayout, export)
    }
}

@Composable
fun ControlMenuPanel(
    activity: Activity,
    exitListener: EditorExitable,
    controlLayout: ControlLayout,
    export: Boolean = true
) {
    val context = LocalContext.current
    val snapping by ControlSettings.buttonSnapping.flow.collectAsStateWithLifecycle()
    var distance by remember { mutableFloatStateOf(ControlSettings.buttonSnappingDistance.getValue().toFloat()) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        ) {
            Text(
                text = stringResource(R.string.option_edit_controls),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            Spacer(Modifier.height(8.dp))

            SectionHeader(stringResource(R.string.option_edit_controls))
            MenuActionButton(stringResource(R.string.customctrl_addbutton)) {
                controlLayout.addControlButton(ControlData(activity.getString(R.string.controls_add_control_button)))
            }
            MenuActionButton(stringResource(R.string.customctrl_addbutton_drawer)) {
                controlLayout.addDrawer(ControlDrawerData())
            }
            MenuActionButton(stringResource(R.string.customctrl_addbutton_joystick)) {
                controlLayout.addJoystickButton(ControlJoystickData())
            }

            SectionHeader(stringResource(R.string.generic_save))
            MenuActionButton(stringResource(R.string.generic_load)) {
                controlLayout.openLoadDialog()
            }
            MenuActionButton(stringResource(R.string.generic_save)) {
                controlLayout.openSaveDialog()
            }
            MenuActionButton(stringResource(R.string.global_save_and_exit)) {
                controlLayout.openSaveAndExitDialog(exitListener)
            }
            if (export) {
                MenuActionButton(stringResource(R.string.customctrl_export)) {
                    try {
                        val contentUri = DocumentsContract.buildDocumentUri(
                            activity.getString(R.string.storageProviderAuthorities),
                            controlLayout.saveToDirectory(controlLayout.mLayoutFileName)
                        )
                        val shareIntent = Intent()
                        shareIntent.setAction(Intent.ACTION_SEND)
                        shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri)
                        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        shareIntent.setType("application/json")
                        activity.startActivity(shareIntent)

                        val sendIntent = Intent.createChooser(shareIntent, controlLayout.mLayoutFileName)
                        activity.startActivity(sendIntent)
                    } catch (e: Exception) {
                        Tools.showError(activity, e)
                    }
                }
            }

            SectionHeader(stringResource(R.string.pedit_control))

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clickable { ControlSettings.buttonSnapping.save(!snapping) }
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.controls_settings_button_snapping),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = snapping,
                        onCheckedChange = { ControlSettings.buttonSnapping.save(it) }
                    )
                }
            }

            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = stringResource(R.string.controls_settings_button_snapping_distance),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = {
                            distance = (distance - 1).coerceIn(1f, 30f)
                            ControlSettings.buttonSnappingDistance.save(distance.toInt())
                        },
                        modifier = Modifier.width(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) { Text("-") }
                    Slider(
                        value = distance,
                        onValueChange = { distance = it },
                        onValueChangeFinished = {
                            ControlSettings.buttonSnappingDistance.save(distance.toInt())
                        },
                        valueRange = 1f..30f,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    )
                    FilledTonalButton(
                        onClick = {
                            distance = (distance + 1).coerceIn(1f, 30f)
                            ControlSettings.buttonSnappingDistance.save(distance.toInt())
                        },
                        modifier = Modifier.width(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                    ) { Text("+") }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Text(
                            text = "${distance.toInt()} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            MenuActionButton(stringResource(R.string.customctrl_selectdefault)) {
                controlLayout.openSetDefaultDialog()
            }
            MenuActionButton(stringResource(R.string.customctrl_editor_exit)) {
                controlLayout.openExitDialog(exitListener)
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun MenuActionButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 8.dp,
            vertical = 12.dp
        )
    ) {
        Text(text)
    }
}
