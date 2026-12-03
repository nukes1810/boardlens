package com.boardlens.viewer.ui

import android.graphics.Matrix
import android.view.TextureView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.boardlens.viewer.R
import com.boardlens.viewer.core.CameraFeed
import com.boardlens.viewer.core.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * The live microscope feed, docked to one edge of the board.
 *
 * A TextureView rather than a SurfaceView because the whole point of this
 * panel is transforms: rotation to level a crooked microscope, a mirror flip
 * for inverted optics, pinch zoom to inspect a pad. A TextureView takes a
 * transform matrix directly and its last frame can be read back for a
 * snapshot, which a SurfaceView cannot do.
 *
 * Rotation, mirror and crosshair are the caller's state (persisted in
 * ViewSettings); freeze, recording and zoom are session state that should
 * not survive an app restart.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraPanel(
    feed: CameraFeed,
    rotationDeg: Int,
    mirrored: Boolean,
    crosshair: Boolean,
    sync: Boolean,
    onRotate: () -> Unit,
    onMirror: () -> Unit,
    onToggleCrosshair: () -> Unit,
    onToggleSync: () -> Unit,
    onClose: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var frameW by remember { mutableIntStateOf(0) }
    var frameH by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var frozen by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var videoTarget by remember { mutableStateOf<MediaSaver.VideoTarget?>(null) }

    val ready = frameW > 0 && status == null

    // onClick lambdas are not composable contexts, so the messages the panel
    // reports are read up here and closed over below.
    val savedMsg = stringResource(R.string.camera_saved)
    val snapshotFailedMsg = stringResource(R.string.camera_snapshot_failed)
    val recordFailedMsg = stringResource(R.string.camera_record_failed)
    val videoSavedMsg = stringResource(R.string.camera_video_saved)

    val listener = remember {
        object : CameraFeed.Listener {
            override fun onReady(width: Int, height: Int) {
                frameW = width
                frameH = height
                status = null
            }

            override fun onFailed(message: String) {
                status = message
                frameW = 0
                frameH = 0
                frozen = false
                recording = false
                videoTarget?.close(context)
                videoTarget = null
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            feed.stop()
            videoTarget?.close(context)
            videoTarget = null
        }
    }

    LaunchedEffect(recording) {
        while (recording) {
            delay(1000)
            elapsed++
        }
    }

    fun applyTransform(tv: TextureView) {
        if (frameW <= 0) return
        tv.setTransform(
            transformMatrix(
                tv.width.toFloat(), tv.height.toFloat(), frameW, frameH,
                rotationDeg, mirrored, zoom, panX, panY,
            ),
        )
    }

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0C1622))
                    .pointerInput(ready) {
                        if (!ready) return@pointerInput
                        detectTransformGestures { _, pan, zoomFactor, _ ->
                            zoom = (zoom * zoomFactor).coerceIn(1f, 8f)
                            panX = (panX + pan.x).coerceIn(-size.width.toFloat(), size.width.toFloat())
                            panY = (panY + pan.y).coerceIn(-size.height.toFloat(), size.height.toFloat())
                        }
                    },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object :
                                TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    st: android.graphics.SurfaceTexture, w: Int, h: Int,
                                ) {
                                    feed.start(st, listener)
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    st: android.graphics.SurfaceTexture, w: Int, h: Int,
                                ) {
                                    textureView?.let { applyTransform(it) }
                                }

                                override fun onSurfaceTextureDestroyed(
                                    st: android.graphics.SurfaceTexture,
                                ): Boolean {
                                    feed.stop()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(
                                    st: android.graphics.SurfaceTexture,
                                ) = Unit
                            }
                        }.also { textureView = it }
                    },
                    update = { tv -> applyTransform(tv) },
                )

                if (crosshair && ready) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val line = Color(0xB3FFFFFF)
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val gap = size.minDimension * 0.06f
                        drawLine(line, androidx.compose.ui.geometry.Offset(cx, 0f),
                            androidx.compose.ui.geometry.Offset(cx, cy - gap), 2f)
                        drawLine(line, androidx.compose.ui.geometry.Offset(cx, cy + gap),
                            androidx.compose.ui.geometry.Offset(cx, size.height), 2f)
                        drawLine(line, androidx.compose.ui.geometry.Offset(0f, cy),
                            androidx.compose.ui.geometry.Offset(cx - gap, cy), 2f)
                        drawLine(line, androidx.compose.ui.geometry.Offset(cx + gap, cy),
                            androidx.compose.ui.geometry.Offset(size.width, cy), 2f)
                        drawCircle(line, radius = size.minDimension * 0.18f,
                            center = androidx.compose.ui.geometry.Offset(cx, cy), style =
                            androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                    }
                }

                status?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFC24A),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                    )
                }

                if (!ready && status == null) {
                    Text(
                        text = stringResource(R.string.camera_starting),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xB3FFFFFF),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                if (recording) {
                    Text(
                        text = "REC %02d:%02d".format(elapsed / 60, elapsed % 60),
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFFFF5340),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    )
                }
            }

            // The buttons wrap instead of sitting in one row: docked to the
            // left or right the panel is only a third of the screen wide, and
            // eight buttons in a row would run off it and take the last few
            // out of the layout entirely.
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.Center,
            ) {
                PanelButton(onRotate, ready, null, R.drawable.ic_rotate, R.string.camera_rotate)
                PanelButton(onMirror, ready, mirrored, R.drawable.ic_mirror, R.string.camera_mirror)
                PanelButton(
                    {
                        frozen = !frozen
                        feed.setFrozen(frozen)
                    },
                    ready && !recording,
                    frozen,
                    R.drawable.ic_pause,
                    R.string.camera_freeze,
                )
                PanelButton(
                    onToggleCrosshair,
                    ready,
                    crosshair,
                    R.drawable.ic_crosshair,
                    R.string.camera_crosshair,
                )
                PanelButton(
                    onToggleSync,
                    ready,
                    sync,
                    R.drawable.ic_sync,
                    R.string.camera_sync,
                )
                PanelButton(
                    {
                        val tv = textureView
                        scope.launch {
                            // getBitmap() is a main-thread call; only the
                            // encode-and-write goes to IO.
                            val bmp = tv?.takeIf { it.isAvailable }?.bitmap
                            val ok = bmp != null &&
                                withContext(Dispatchers.IO) { MediaSaver.saveSnapshot(context, bmp) }
                            onMessage(if (ok) savedMsg else snapshotFailedMsg)
                        }
                    },
                    ready,
                    null,
                    R.drawable.ic_photo,
                    R.string.camera_snapshot,
                )
                PanelButton(
                    {
                        if (!recording) {
                            val target = MediaSaver.openVideo(context)
                            if (target != null && feed.startRecording(target, listener)) {
                                videoTarget = target
                                elapsed = 0
                                recording = true
                            } else {
                                target?.close(context)
                                onMessage(recordFailedMsg)
                            }
                        } else {
                            feed.stopRecording()
                            videoTarget?.close(context)
                            videoTarget = null
                            recording = false
                            onMessage(videoSavedMsg)
                        }
                    },
                    ready,
                    recording,
                    R.drawable.ic_record,
                    if (recording) R.string.camera_stop_record else R.string.camera_record,
                    recordTint = recording,
                )
                TextButton(onClick = onClose) {
                    Text("✕")
                }
            }
        }
    }
}

/**
 * One button in the panel's control strip. Smaller than a default
 * [IconButton] on purpose: eight of them have to fit in a panel that may be
 * 300dp wide. [active] is null for buttons that are not toggles, true when
 * the toggle is on.
 */
@Composable
private fun PanelButton(
    onClick: () -> Unit,
    enabled: Boolean,
    active: Boolean?,
    @DrawableRes icon: Int,
    @StringRes description: Int,
    recordTint: Boolean = false,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(description),
            modifier = Modifier.size(22.dp),
            tint = when {
                recordTint -> Color(0xFFFF5340)
                active == null -> MaterialTheme.colorScheme.onSurface
                active -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/**
 * Map the stretched texture onto a level, optionally flipped, zoomed and
 * panned rectangle inside the view. TextureView draws the texture filling
 * the view, so the matrix first un-stretches it to the frame's aspect, then
 * flips, rotates about the centre, and slides it by the pan.
 */
private fun transformMatrix(
    viewW: Float,
    viewH: Float,
    frameW: Int,
    frameH: Int,
    rotationDeg: Int,
    mirrored: Boolean,
    zoom: Float,
    panX: Float,
    panY: Float,
): Matrix {
    val m = Matrix()
    if (viewW <= 0f || viewH <= 0f || frameW <= 0 || frameH <= 0) return m
    val swapped = rotationDeg % 180 != 0
    val fit = if (swapped) min(viewW / frameH, viewH / frameW)
    else min(viewW / frameW, viewH / frameH)
    val targetW = frameW * fit * zoom
    val targetH = frameH * fit * zoom
    m.postTranslate(-viewW / 2f, -viewH / 2f)
    m.postScale(targetW / viewW, targetH / viewH)
    if (mirrored) m.postScale(-1f, 1f)
    m.postRotate(rotationDeg.toFloat())
    m.postTranslate(viewW / 2f + panX, viewH / 2f + panY)
    return m
}
