package com.boardlens.viewer.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import com.boardlens.viewer.R

/**
 * Drives one camera for the microscope panel.
 *
 * USB microscope cameras are UVC devices, and from Android 12 onward the
 * platform camera service presents them as ordinary cameras with
 * [CameraCharacteristics.LENS_FACING_EXTERNAL] - no vendor SDK, no USB
 * permission dialog, the same Camera2 API as the built-in ones. So the
 * picker here is one pass over [CameraManager.getCameraIdList]: external
 * first, rear as fallback, because a phone on a microscope adapter is a
 * just-as-common bench setup as a USB scope.
 *
 * Threading follows the Camera2 convention: one [HandlerThread] owns the
 * camera, and every [Listener] call is posted back to the main looper so the
 * UI can put the results straight into Compose state.
 */
class CameraFeed(private val context: Context) {

    private companion object {
        const val TAG = "BoardLensCamera"
    }

    interface Listener {
        /** Preview is running at [width]x[height]. */
        fun onReady(width: Int, height: Int)

        /** Something refused; [message] is user-facing. */
        fun onFailed(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var recorder: MediaRecorder? = null
    private var recorderSurface: Surface? = null
    private var videoSize: Size? = null

    /** Frame size the preview runs at, once [start] succeeds. */
    var frameSize: Size? = null
        private set

    fun start(texture: SurfaceTexture, listener: Listener) {
        stop()
        if (context.checkSelfPermission(Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            listener.onFailed(context.getString(R.string.camera_permission_needed))
            return
        }
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = try {
            manager.cameraIdList
        } catch (e: Exception) {
            emptyArray()
        }
        var external: String? = null
        var rear: String? = null
        for (id in ids) {
            val facing = try {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            } catch (e: Exception) {
                null
            }
            if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) {
                external = id
                break
            }
            if (facing == CameraCharacteristics.LENS_FACING_BACK && rear == null) rear = id
        }
        val chosen = external ?: rear
        if (chosen == null) {
            listener.onFailed(context.getString(R.string.camera_none))
            return
        }
        Log.i(
            TAG,
            "camera ids=${ids.joinToString()} chosen=$chosen " +
                "facing=${if (external != null) "external" else "rear"}",
        )

        // Cap the preview near 1080p: cheap UVC sensors advertise 2304x1296
        // and deliver it at 10 fps with a shutter like a slideshow; the
        // sizes that actually run at 30 fps are at or below 1080p, and the
        // panel is a few hundred pixels wide anyway.
        val map = try {
            manager.getCameraCharacteristics(chosen)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        } catch (e: Exception) {
            null
        }
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: emptyList()
        val size = sizes.filter { it.width.toLong() * it.height <= 1920L * 1080L }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.maxByOrNull { it.width.toLong() * it.height }
            ?: Size(1280, 720)
        texture.setDefaultBufferSize(size.width, size.height)
        frameSize = size
        videoSize = map?.getOutputSizes(MediaRecorder::class.java)
            ?.filter { it.width <= size.width && it.height <= size.height }
            ?.maxByOrNull { it.width.toLong() * it.height }
            ?: size

        val worker = HandlerThread("boardlens-camera").also { it.start() }
        thread = worker
        handler = Handler(worker.looper)
        try {
            manager.openCamera(chosen, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    configurePreview(camera, texture, listener)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    main.post { listener.onFailed(context.getString(R.string.camera_lost)) }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    main.post { listener.onFailed(context.getString(R.string.camera_error)) }
                }
            }, handler)
        } catch (e: SecurityException) {
            listener.onFailed(context.getString(R.string.camera_permission_needed))
        } catch (e: Exception) {
            listener.onFailed(context.getString(R.string.camera_error))
            stop()
        }
    }

    private fun configurePreview(
        camera: CameraDevice,
        texture: SurfaceTexture,
        listener: Listener,
    ) {
        previewSurface?.release()
        previewSurface = Surface(texture)
        try {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface!!)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }
            previewBuilder = builder
            camera.createCaptureSession(
                listOf(previewSurface!!),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session?.close()
                        session = s
                        try {
                            s.setRepeatingRequest(builder.build(), null, handler)
                            val fs = frameSize
                            main.post {
                                if (fs != null) listener.onReady(fs.width, fs.height)
                            }
                        } catch (e: Exception) {
                            main.post { listener.onFailed(context.getString(R.string.camera_error)) }
                        }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        main.post { listener.onFailed(context.getString(R.string.camera_error)) }
                    }
                },
                handler,
            )
        } catch (e: Exception) {
            main.post { listener.onFailed(context.getString(R.string.camera_error)) }
        }
    }

    /**
     * Hold the last frame ([frozen] = true) or let it run again. Freezing is
     * just [CameraCaptureSession.stopRepeating]: the TextureView keeps the
     * last image it was given, so the still is free and exact.
     */
    fun setFrozen(frozen: Boolean) {
        if (recorder != null) return
        try {
            if (frozen) {
                session?.stopRepeating()
            } else {
                previewBuilder?.let { session?.setRepeatingRequest(it.build(), null, handler) }
            }
        } catch (e: Exception) {
            // A dead session recovers on the next start(); not worth a dialog.
        }
    }

    /**
     * Record to [target]. The recorder's surface joins the preview's, so the
     * file is exactly what the panel shows. Returns false when the camera is
     * not up or the recorder refuses the size; failures also reach [listener]
     * through the pending session callback.
     */
    fun startRecording(target: MediaSaver.VideoTarget, listener: Listener): Boolean {
        val camera = device
        if (camera == null) {
            Log.w(TAG, "record requested with no camera open")
            return false
        }
        if (recorder != null) return false
        val size = videoSize
        if (size == null) {
            Log.w(TAG, "record requested with no video size")
            return false
        }
        val preview = previewSurface
        if (preview == null) {
            Log.w(TAG, "record requested with no preview surface")
            return false
        }
        Log.i(TAG, "recording at ${size.width}x${size.height}")
        return try {
            val rec = MediaRecorder()
            // SURFACE, not CAMERA: the frames come from the Camera2 session
            // below, which already owns the device. VideoSource.CAMERA would
            // make MediaRecorder try to open the camera a second time, and
            // the prepare() fails.
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setVideoSize(size.width, size.height)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(8_000_000)
            rec.setOutputFile(target.descriptor)
            rec.prepare()
            val recSurface = rec.surface
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview)
                addTarget(recSurface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }
            recorder = rec
            recorderSurface = recSurface
            camera.createCaptureSession(
                listOf(preview, recSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session?.close()
                        session = s
                        previewBuilder = builder
                        try {
                            s.setRepeatingRequest(builder.build(), null, handler)
                            rec.start()
                        } catch (e: Exception) {
                            Log.w(TAG, "record session could not run", e)
                            releaseRecorder()
                            main.post {
                                listener.onFailed(context.getString(R.string.camera_record_failed))
                            }
                        }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        Log.w(TAG, "record session could not be configured")
                        releaseRecorder()
                        main.post {
                            listener.onFailed(context.getString(R.string.camera_record_failed))
                        }
                    }
                },
                handler,
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "recording could not start", e)
            releaseRecorder()
            false
        }
    }

    /** Finish the file and rebuild the preview-only session. */
    fun stopRecording() {
        val rec = recorder ?: return
        try {
            session?.stopRepeating()
        } catch (e: Exception) {
            // Session may already be gone; the recorder stop below is what matters.
        }
        try {
            rec.stop()
        } catch (e: Exception) {
            // A stop() throw means the file is truncated, not lost.
        }
        releaseRecorder()
        val camera = device
        val preview = previewSurface
        if (camera != null && preview != null) {
            try {
                val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(preview)
                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                }
                previewBuilder = builder
                camera.createCaptureSession(
                    listOf(preview),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            session?.close()
                            session = s
                            try {
                                s.setRepeatingRequest(builder.build(), null, handler)
                            } catch (e: Exception) {
                                // Next start() recovers.
                            }
                        }

                        override fun onConfigureFailed(s: CameraCaptureSession) {}
                    },
                    handler,
                )
            } catch (e: Exception) {
                // Next start() recovers.
            }
        }
    }

    private fun releaseRecorder() {
        try {
            recorder?.release()
        } catch (e: Exception) {
            // release() on an already-dead recorder throws; nothing left to free.
        }
        recorder = null
        recorderSurface?.release()
        recorderSurface = null
    }

    /** Tear everything down. Safe from any state, and safe to call twice. */
    fun stop() {
        try {
            session?.stopRepeating()
        } catch (e: Exception) {
            // Already dead.
        }
        try {
            session?.close()
        } catch (e: Exception) {
            // Already dead.
        }
        session = null
        releaseRecorder()
        device?.close()
        device = null
        previewSurface?.release()
        previewSurface = null
        previewBuilder = null
        thread?.quitSafely()
        thread = null
        handler = null
        frameSize = null
    }
}
