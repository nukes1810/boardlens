package com.boardlens.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.R

/**
 * The "how do I drive this thing" sheet. A boardview has no buttons that say
 * "zoom", so the gestures and the icon column are worth one screen of words.
 * Sections mirror the order a first session goes: get the board on screen,
 * move around, read the controls, then tap things.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TutorialSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.tutorial_title),
                style = MaterialTheme.typography.titleLarge,
            )
            TutorialSection(stringResource(R.string.tutorial_move_title), stringResource(R.string.tutorial_move))
            TutorialSection(stringResource(R.string.tutorial_controls_title), stringResource(R.string.tutorial_controls))
            TutorialSection(stringResource(R.string.tutorial_chips_title), stringResource(R.string.tutorial_chips))
            TutorialSection(stringResource(R.string.tutorial_tap_title), stringResource(R.string.tutorial_tap))
            TutorialSection(stringResource(R.string.tutorial_search_title), stringResource(R.string.tutorial_search))
            TutorialSection(stringResource(R.string.tutorial_measure_title), stringResource(R.string.tutorial_measure))
            TutorialSection(stringResource(R.string.tutorial_camera_title), stringResource(R.string.tutorial_camera))
        }
    }
}

@Composable
private fun TutorialSection(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp),
    )
    Text(
        text = body,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}
