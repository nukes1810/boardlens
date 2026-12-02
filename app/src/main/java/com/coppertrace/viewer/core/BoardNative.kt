package com.coppertrace.viewer.core

import android.util.Log
import java.nio.ByteBuffer

/** JNI entry points into the ported OpenBoardView core. */
object BoardNative {

    private const val TAG = "CopperTrace"

    /** False when the .so is missing or was built for another ABI. */
    val isAvailable: Boolean = run {
        // The name is the CMake target in src/main/cpp/CMakeLists.txt, not the app
        // name: this loads libopenboardview.so, the vendored core's BRD reader.
        runCatching { System.loadLibrary("openboardview") }.isSuccess
    }

    /**
     * Parses [bytes] and returns a direct ByteBuffer holding the board, or null
     * on failure — call [lastError] for the reason. The buffer is native memory:
     * [freeBuffer] must be called once it has been decoded.
     */
    external fun parse(bytes: ByteArray): ByteBuffer?

    external fun freeBuffer(buffer: ByteBuffer?)

    external fun lastError(): String

    /** Format detected by the last [parse] call ("BRD", "GenCAD", "" if none). */
    external fun formatName(): String

    fun describeError(): String = runCatching { lastError() }
        .onFailure { Log.w(TAG, "nativeLastError unavailable", it) }
        .getOrDefault("Unknown native error")
}
