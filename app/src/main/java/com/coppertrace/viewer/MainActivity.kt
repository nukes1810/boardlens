package com.coppertrace.viewer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.coppertrace.viewer.core.BoardNative
import com.coppertrace.viewer.ui.BoardScreen
import com.coppertrace.viewer.viewmodel.BoardViewModel
import com.coppertrace.viewer.viewmodel.LoadState

class MainActivity : ComponentActivity() {

    private val model: BoardViewModel by viewModels()

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openUri(uri)
    }

    /** Guards against the picker re-opening on every rotation or restore. */
    private var autoPickerShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!BoardNative.isAvailable) {
            Log.e(TAG, "native library failed to load")
            setContent { NativeMissing() }
            return
        }

        // Opened from a file manager or a share sheet.
        intent?.data?.let {
            Log.i(TAG, "opening ${it} from VIEW intent")
            openUri(it)
        }

        setContent {
            BoardScreen(
                viewModel = model,
                onOpenFile = { openDocument.launch(arrayOf("*/*")) },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        // Nothing to open, so go straight to the file picker. Launching from
        // onCreate races the window's first frame and re-fires on every config
        // change; once the activity is resumed and only if the board is still empty.
        if (!autoPickerShown && intent?.data == null && model.board == null && model.state is LoadState.Idle) {
            autoPickerShown = true
            openDocument.launch(arrayOf("*/*"))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let {
            Log.i(TAG, "opening ${it} from new intent")
            openUri(it)
        }
    }

    private fun openUri(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        model.open(this, uri)
    }

    companion object {
        private const val TAG = "CopperTrace"
    }
}

@Composable
private fun NativeMissing() {
    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(text = stringResource(R.string.native_library_missing))
            }
        }
    }
}
