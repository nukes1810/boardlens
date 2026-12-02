package com.coppertrace.viewer.viewmodel

import android.content.ContentResolver
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coppertrace.viewer.core.BoardDecoder
import com.coppertrace.viewer.core.BoardModel
import com.coppertrace.viewer.core.BoardNative
import com.coppertrace.viewer.core.GenCadParser
import com.coppertrace.viewer.core.GridSelfCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState
    data class Error(val message: String) : LoadState
}

class BoardViewModel : ViewModel() {

    var board by mutableStateOf<BoardModel?>(null)
        private set

    var state by mutableStateOf<LoadState>(LoadState.Idle)
        private set

    var fileName by mutableStateOf<String?>(null)
        private set

    /** Bumped after every successful load so the canvas can re-fit. */
    var boardGeneration by mutableStateOf(0)
        private set

    private var openJob: Job? = null
    private var openTarget: Uri? = null

    /**
     * The native layer keeps the detected format and the last error in
     * process-global std::strings (g_format_name / g_last_error in brd_jni.cpp),
     * so two parses at once race on them and can corrupt the strings outright.
     * Every parse/formatName/lastError sequence is serialised through here.
     */
    private val nativeLock = Mutex()

    fun open(context: Context, uri: Uri) {
        // The same VIEW intent really is delivered twice during startup (onCreate
        // plus a recreate), and each copy used to start a second full parse of the
        // same file.
        if (uri == openTarget && state is LoadState.Loading) {
            Log.i(TAG, "ignoring duplicate open of $uri")
            return
        }
        openTarget = uri
        // A different file while one is still loading: stop publishing the old
        // result so the two loads cannot race into the UI.
        openJob?.cancel()

        // Cheap placeholder so the title bar has something to show while the real
        // display name is looked up off the main thread.
        fileName = uri.lastPathSegment
        state = LoadState.Loading
        // Hold the application context, not the Activity: this coroutine outlives a
        // rotation, and a ContentResolver bound to the Activity leaks it (and fails
        // once it is destroyed).
        val resolver = context.applicationContext.contentResolver
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val requestedAt = System.nanoTime()
        openJob = viewModelScope.launch {
            val startedAt = System.nanoTime()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    // ContentResolver.query is a binder call into another process, so
                    // the display name is resolved here rather than in open().
                    val label = displayName(resolver, uri)
                    val bytes = readBounded(resolver, uri)
                    val readAt = System.nanoTime()
                    val model = if (isGenCad(bytes)) {
                        // GenCAD is read here rather than natively: the vendored
                        // grammar costs 18 s and 578 MB on a 10 MB board, and it
                        // throws away every routed copper segment anyway.
                        val text = String(bytes, Charsets.ISO_8859_1)
                        val decodedAt = System.nanoTime()
                        val parsed = GenCadParser.parse(text)
                        val builtAt = System.nanoTime()
                        warmIndexes(parsed.board)
                        val warmedAt = System.nanoTime()
                        if (debuggable) {
                            val report = GridSelfCheck.run(parsed.board)
                            Log.i(
                                TAG, "grid self-check: ${report.windows} windows, ${report.misses} misses, " +
                                    "worst over-report ${report.worstOverReport}x, " +
                                    "tightest window ${report.tightestInWindow}/${report.totalPins} pins, " +
                                    "pin grid ${parsed.board.pinGrid.cellCount} cells / ${parsed.board.pinGrid.entryCount} entries, " +
                                    "check ${ms(System.nanoTime() - warmedAt)} ms"
                            )
                        }
                        Log.i(
                            TAG, "load phases: dispatch ${ms(startedAt - requestedAt)} ms, " +
                                "read ${ms(readAt - startedAt)} ms, decode ${ms(decodedAt - readAt)} ms, " +
                                "scan ${ms(builtAt - decodedAt) - parsed.buildMillis} ms, " +
                                "build ${parsed.buildMillis} ms, csr ${ms(warmedAt - builtAt)} ms"
                        )
                        if (debuggable && parsed.numFailures + parsed.unresolvedTrackWidths > 0) {
                            Log.i(
                                TAG, "GenCAD parse diagnostics: tokens that were not numbers " +
                                    "${parsed.numFailures}, unresolved TRACK widths ${parsed.unresolvedTrackWidths}"
                            )
                        }
                        parsed.board
                    } else nativeLock.withLock {
                        val buffer = BoardNative.parse(bytes)
                            ?: throw IOException(BoardNative.lastError().ifEmpty { "Unsupported board file" })
                        val parsedAt = System.nanoTime()
                        try {
                            val decoded = BoardDecoder.decode(buffer, BoardNative.formatName().ifEmpty { "board" })
                            val decodedAt = System.nanoTime()
                            // Build the lazy pin indexes and spatial grids here so the
                            // first frame and the first tap do not pay for them on the
                            // UI thread.
                            warmIndexes(decoded)
                            val warmedAt = System.nanoTime()
                            if (debuggable) {
                                val report = GridSelfCheck.run(decoded)
                                Log.i(
                                    TAG, "grid self-check: ${report.windows} windows, ${report.misses} misses, " +
                                        "worst over-report ${report.worstOverReport}x, " +
                                        "tightest window ${report.tightestInWindow}/${report.totalPins} pins, " +
                                        "pin grid ${decoded.pinGrid.cellCount} cells / ${decoded.pinGrid.entryCount} entries, " +
                                        "check ${ms(System.nanoTime() - warmedAt)} ms"
                                )
                            }
                            Log.i(
                                TAG, "load phases: dispatch ${ms(startedAt - requestedAt)} ms, " +
                                    "read ${ms(readAt - startedAt)} ms, parse ${ms(parsedAt - readAt)} ms, " +
                                    "decode ${ms(decodedAt - parsedAt)} ms, csr ${ms(warmedAt - decodedAt)} ms"
                            )
                            decoded
                        } finally {
                            BoardNative.freeBuffer(buffer)
                        }
                    }
                    model to label
                }
            }
            // runCatching also catches the cancellation from open() being called
            // again with a different file; that is not a load failure and must not
            // put an error banner on screen.
            if (result.exceptionOrNull() is CancellationException) return@launch
            result.onSuccess { (model, label) ->
                fileName = label
                board = model
                boardGeneration++
                state = LoadState.Idle
                Log.i(TAG, "loaded ${model.formatName}: ${model.componentCount} parts, ${model.pinCount} pins, ${model.netCount} nets, " +
                    "bbox ${model.minX},${model.minY} .. ${model.maxX},${model.maxY}")
            }.onFailure { t ->
                Log.w(TAG, "failed to load $uri", t)
                board = null
                state = LoadState.Error(t.message ?: t.javaClass.simpleName)
            }
        }
    }

    fun clear() {
        openJob?.cancel()
        openTarget = null
        board = null
        fileName = null
        state = LoadState.Idle
    }

    /**
     * Reads the stream with a ceiling. The native parser expands its input into a
     * 3x scratch buffer on top of this array, so an unbounded readBytes() is the
     * quickest way to be killed for memory pressure on a phone.
     */
    private fun readBounded(resolver: ContentResolver, uri: Uri): ByteArray {
        var declared = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) declared = c.getLong(0)
            }
        }
        if (declared > MAX_INPUT_BYTES) throw IOException("Board file is too large to open on this device")

        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open $uri")
        input.use {
            val initial = if (declared in 1..MAX_INPUT_BYTES) declared.toInt() else 8 * 1024
            val out = ByteArrayOutputStream(initial)
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = it.read(chunk)
                if (n < 0) break
                out.write(chunk, 0, n)
                total += n
                if (total > MAX_INPUT_BYTES) throw IOException("Board file is too large to open on this device")
            }
            return out.toByteArray()
        }
    }

    /** Nanoseconds as whole milliseconds, for the phase log. */
    private fun ms(nanos: Long): Long = nanos / 1_000_000L

    /**
     * Touches every lazy index so the first frame and the first tap do not pay
     * for them on the UI thread.
     */
    private fun warmIndexes(model: BoardModel) {
        model.compPinStart
        model.netPinStart
        model.pinGrid
        model.componentGrid
        model.outlineGrid
        model.copper?.let {
            it.layerTrackStart
            it.layerTrackIndex
            it.netTrackStart
            it.netTrackIndex
            it.trackGrid
        }
    }

    /**
     * GenCAD is plain text and opens its own file with a `$HEADER` section; .brd
     * is binary. Sniffing beats trusting the extension, because CAMCAD exports
     * write `.cad`, `.txt` or nothing at all depending on who ran them.
     */
    private fun isGenCad(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 8192)
        var i = 0
        while (i < limit && (bytes[i] == '\r'.code.toByte() || bytes[i] == '\n'.code.toByte() ||
                bytes[i] == ' '.code.toByte() || bytes[i] == '\t'.code.toByte())) i++
        if (limit - i >= 7 && String(bytes, i, 7, Charsets.ISO_8859_1) == "\$HEADER") return true
        var j = i
        while (j < limit) {
            if (bytes[j] == '$'.code.toByte()) {
                val head = String(bytes, j, minOf(11, limit - j), Charsets.ISO_8859_1)
                if (head.startsWith("\$COMPONENTS") || head.startsWith("\$ROUTES") || head.startsWith("\$SHAPES")) {
                    return true
                }
            }
            j++
        }
        return false
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String {
        var name: String? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        }
        return name ?: uri.lastPathSegment ?: uri.toString()
    }

    companion object {
        private const val TAG = "CopperTrace"

        /** Must stay in step with kMaxInputBytes in brd_jni.cpp. */
        private const val MAX_INPUT_BYTES = 256L * 1024L * 1024L
    }
}
