package com.boardlens.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.R
import com.boardlens.viewer.core.LabelSize

/**
 * The options that outlive a single board: canvas scheme, label size, measure
 * units, and whether the screen may sleep. Everything here is persisted by
 * [com.boardlens.viewer.core.ViewSettings] the moment it is changed, so the
 * sheet needs no Apply button and the screen behind it updates live.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    lightCanvas: Boolean,
    onLightCanvas: (Boolean) -> Unit,
    labelSize: Int,
    onLabelSize: (Int) -> Unit,
    measureMils: Boolean,
    onMeasureMils: (Boolean) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOn: (Boolean) -> Unit,
    cameraEdge: Int,
    onCameraEdge: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleMedium,
            )

            SettingRow(stringResource(R.string.setting_canvas)) {
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = !lightCanvas,
                        onClick = { onLightCanvas(false) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text(stringResource(R.string.canvas_dark)) }
                    SegmentedButton(
                        selected = lightCanvas,
                        onClick = { onLightCanvas(true) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text(stringResource(R.string.canvas_light)) }
                }
            }

            SettingRow(stringResource(R.string.setting_labels)) {
                SingleChoiceSegmentedButtonRow {
                    val names = intArrayOf(
                        R.string.label_size_small,
                        R.string.label_size_normal,
                        R.string.label_size_large,
                    )
                    for (i in names.indices) {
                        SegmentedButton(
                            selected = labelSize == i,
                            onClick = { onLabelSize(i) },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = names.size),
                        ) { Text(stringResource(names[i])) }
                    }
                }
            }

            SettingRow(stringResource(R.string.setting_units)) {
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = !measureMils,
                        onClick = { onMeasureMils(false) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text(stringResource(R.string.units_mm)) }
                    SegmentedButton(
                        selected = measureMils,
                        onClick = { onMeasureMils(true) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text(stringResource(R.string.units_mils)) }
                }
            }

            SettingRow(stringResource(R.string.setting_keep_screen_on)) {
                Switch(checked = keepScreenOn, onCheckedChange = onKeepScreenOn)
            }

            SettingStack(stringResource(R.string.setting_camera_position)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val names = intArrayOf(
                        R.string.camera_pos_top,
                        R.string.camera_pos_bottom,
                        R.string.camera_pos_left,
                        R.string.camera_pos_right,
                    )
                    for (i in names.indices) {
                        SegmentedButton(
                            selected = cameraEdge == i,
                            onClick = { onCameraEdge(i) },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = names.size),
                        ) { Text(stringResource(names[i])) }
                    }
                }
            }
        }
    }
}

/** One labelled setting: name on the left, control on the right. */
@Composable
private fun SettingRow(label: String, control: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        control()
    }
}

/**
 * The same labelled row, stacked: four choices side by side are too wide to
 * share a line with their name, and squeezing the name to one letter per
 * line is what happens when they try.
 */
@Composable
private fun SettingStack(label: String, control: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        control()
    }
}
