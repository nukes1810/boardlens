package com.boardlens.viewer.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.util.Log
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Camera output into the gallery: snapshots into Pictures/BoardLens,
 * recordings into Movies/BoardLens.
 *
 * MediaStore on Android 10+ means no storage permission at all - the app
 * writes its own files and the gallery finds them. Below 10 there is no
 * scoped storage to fight, so the files go into the app's external folder
 * (world-readable there anyway) and get scanned by hand.
 */
object MediaSaver {

    private const val ALBUM = "BoardLens"
    private const val TAG = "BoardLensCamera"

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    /** Save [bitmap] as a PNG. True when it landed in the gallery. */
    fun saveSnapshot(context: Context, bitmap: Bitmap): Boolean {
        val name = "boardlens_${stamp()}.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/" + ALBUM,
                    )
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values,
                ) ?: return false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return false
                true
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), ALBUM,
                )
                dir.mkdirs()
                val file = File(dir, name)
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                MediaScannerConnection.scanFile(
                    context, arrayOf(file.absolutePath), arrayOf("image/png"), null,
                )
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * A fresh .mp4 in Movies/BoardLens, ready for MediaRecorder. The caller
     * hands [VideoTarget.descriptor] to the recorder and calls [VideoTarget.close]
     * when the recorder is done; the gallery sees the file at that point.
     */
    fun openVideo(context: Context): VideoTarget? {
        val name = "boardlens_${stamp()}.mp4"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_MOVIES + "/" + ALBUM,
                    )
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values,
                )
                if (uri == null) {
                    Log.w(TAG, "MediaStore refused the video row")
                    return null
                }
                val pfd = context.contentResolver.openFileDescriptor(uri, "w")
                if (pfd == null) {
                    Log.w(TAG, "MediaStore video row has no writable descriptor")
                    return null
                }
                VideoTarget(pfd.fileDescriptor, pfd, null)
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), ALBUM,
                )
                dir.mkdirs()
                val file = File(dir, name)
                val pfd = ParcelFileDescriptor.open(
                    file, ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_CREATE,
                )
                VideoTarget(pfd.fileDescriptor, pfd, file)
            }
        } catch (e: Exception) {
            null
        }
    }

    class VideoTarget internal constructor(
        val descriptor: FileDescriptor,
        private val pfd: ParcelFileDescriptor,
        private val file: File?,
    ) {
        /** Close the handle; on pre-Q also push the file into the gallery. */
        fun close(context: Context) {
            try {
                pfd.close()
            } catch (e: Exception) {
                // The recorder already flushed the bytes; a failed close leaks
                // a handle, not the video.
            }
            file?.let { f ->
                MediaScannerConnection.scanFile(
                    context, arrayOf(f.absolutePath), arrayOf("video/mp4"), null,
                )
            }
        }
    }
}
