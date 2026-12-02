/* JNI bridge between the Kotlin UI and the ported OpenBoardView core.
 *
 * Kotlin hands us the raw bytes of a board file; we parse it with the upstream
 * parser, build the board model, compute part outlines and return everything as
 * one direct ByteBuffer (see openboardview/BoardExporter.h for the layout).
 *
 * The entry points are instance methods of the Kotlin `object BoardNative`, so the
 * second JNI argument is the singleton instance, not a jclass.
 */
#include <jni.h>

#include <chrono>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <memory>
#include <mutex>
#include <new>
#include <stdexcept>
#include <string>
#include <vector>

#include "openboardview/BRDBoard.h"
#include "openboardview/BoardExporter.h"
#include "openboardview/FileFormats/BRDFile.h"
#include "openboardview/obv_core.h"

namespace {

std::mutex g_mutex;
std::string g_last_error;
std::string g_format_name;

/*
 * Largest board file we will accept, in bytes. The parser expands the input to a
 * 3x scratch buffer, so an unbounded input is the easiest way to OOM-kill the
 * process. 256 MB is far above any real .brd board.
 */
constexpr jsize kMaxInputBytes = 256 * 1024 * 1024;

void set_error(const std::string &msg) {
	std::lock_guard<std::mutex> lock(g_mutex);
	g_last_error = msg;
}

void set_format(const std::string &name) {
	std::lock_guard<std::mutex> lock(g_mutex);
	g_format_name = name;
}

jstring to_jstring(JNIEnv *env, const std::string &s) {
	// Board files are Latin-1/UTF-8 mixtures; the parser already normalises to
	// UTF-8, so Modified UTF-8 conversion here is lossless for our data.
	return env->NewStringUTF(s.c_str());
}

/*
 * Parses and serialises the board. Anything that throws (bad_alloc from a
 * corrupt count, out_of_range from a parser bounds miss) is caught by the JNI
 * wrapper below rather than unwinding into the JVM.
 */
jobject do_parse(JNIEnv *env, jbyteArray data) {
	if (data == nullptr) {
		set_error("No data supplied");
		return nullptr;
	}

	const jsize len = env->GetArrayLength(data);
	if (len <= 4) {
		set_format("");
		set_error("File is too small to be a board file");
		return nullptr;
	}
	if (len > kMaxInputBytes) {
		set_format("");
		set_error("Board file is too large to open on this device");
		return nullptr;
	}

	// GetByteArrayRegion copies straight into the destination. GetByteArrayElements
	// would let the VM pin or copy the array, giving us a second full copy alive at
	// the same time as the parser's 3x scratch buffer.
	std::vector<char> buf((size_t)len);
	env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte *>(buf.data()));
	if (env->ExceptionCheck()) {
		env->ExceptionClear();
		set_error("Could not read file bytes");
		return nullptr;
	}

	const auto t0 = std::chrono::steady_clock::now();

	// --- format detection -------------------------------------------------
	const char *format = nullptr;
	std::unique_ptr<BRDFileBase> file;
	if (BRDFile::verifyFormat(buf)) {
		format = "BRD";
		file     = std::make_unique<BRDFile>(buf);
	} else {
		// GenCAD (.cad) is read in Kotlin by GenCadParser, which keeps the routed
		// copper; the upstream reader is gone rather than kept as a fallback,
		// because a fallback that takes 18 s and 578 MB on a 10 MB file is an ANR.
		set_format("");
		set_error("Not a supported board file (.brd). Other formats are not ported yet.");
		return nullptr;
	}
	set_format(format);

	// The parsers copy everything they need into their own scratch buffer, so the
	// caller's bytes can go before the board model and output buffer are built.
	std::vector<char>().swap(buf);

	if (!file->valid) {
		set_error(file->error_msg.empty() ? "Board file could not be parsed" : file->error_msg);
		return nullptr;
	}

	// --- board model ------------------------------------------------------
	BRDBoard board(file.get());

	// The board model copies every string it needs, so drop the parser before
	// building the output buffer.
	file.reset();

	obv::ComputeComponentOutlines(board, 20.0f); // upstream default pin diameter (mil)

	// --- serialise --------------------------------------------------------
	// .brd coordinates are normalised to mil by the parser.
	obv::ExportResult res = obv::ExportBoard(board, 0.0254f);
	if (!res.valid || res.buf.empty()) {
		set_error(res.error_msg.empty() ? "Parsed board produced no data" : res.error_msg);
		return nullptr;
	}

	const auto t1  = std::chrono::steady_clock::now();
	const double ms = std::chrono::duration<double, std::milli>(t1 - t0).count();
	OBV_LOGI("%s: parsed %d parts / %d pins / %d nets in %.1f ms (%zu bytes out)", format, (int)board.Components().size(),
	         (int)board.Pins().size(), (int)board.Nets().size(), ms, res.buf.size());

	// Ownership of this block is handed to Kotlin; freeBoardBuffer() releases it.
	// Copy the serialised bytes into it, then let the vector release its storage,
	// so the peak is one copy of the output rather than two. The size has to be
	// captured first: after the swap res.buf.size() is zero.
	const size_t out_size = res.buf.size();
	void *mem             = std::malloc(out_size);
	if (mem == nullptr) {
		set_error("Out of memory while building the board buffer");
		return nullptr;
	}
	std::memcpy(mem, res.buf.data(), out_size);
	std::vector<uint8_t>().swap(res.buf);

	set_error("");
	jobject out = env->NewDirectByteBuffer(mem, (jlong)out_size);
	if (out == nullptr) {
		// NewDirectByteBuffer fails when it cannot allocate the buffer object; the
		// malloc'd block would otherwise leak, since Kotlin never gets to free it.
		std::free(mem);
		set_error("Out of memory while returning the board data");
		return nullptr;
	}
	return out;
}

} // namespace

extern "C" {

JNIEXPORT jobject JNICALL
Java_com_coppertrace_viewer_core_BoardNative_parse(JNIEnv *env, jobject /*self*/, jbyteArray data) {
	// Nothing below this point may be allowed to unwind into the JVM: an escaping
	// C++ exception reaches std::terminate and kills the process with SIGABRT,
	// which is what a corrupt board file used to do.
	try {
		return do_parse(env, data);
	} catch (const std::bad_alloc &e) {
		set_format("");
		set_error("Board file needs more memory than this device can provide");
		OBV_LOGE("parse aborted: bad_alloc: %s", e.what());
		return nullptr;
	} catch (const std::exception &e) {
		set_format("");
		set_error(std::string("Board file could not be read: ") + e.what());
		OBV_LOGE("parse aborted: %s", e.what());
		return nullptr;
	} catch (...) {
		set_format("");
		set_error("Board file could not be read");
		OBV_LOGE("parse aborted: unknown C++ exception");
		return nullptr;
	}
}

JNIEXPORT void JNICALL
Java_com_coppertrace_viewer_core_BoardNative_freeBuffer(JNIEnv *env, jobject /*self*/, jobject buffer) {
	if (buffer == nullptr) return;
	void *addr = env->GetDirectBufferAddress(buffer);
	if (addr != nullptr) std::free(addr);
}

JNIEXPORT jstring JNICALL
Java_com_coppertrace_viewer_core_BoardNative_lastError(JNIEnv *env, jobject /*self*/) {
	std::lock_guard<std::mutex> lock(g_mutex);
	return to_jstring(env, g_last_error);
}

JNIEXPORT jstring JNICALL
Java_com_coppertrace_viewer_core_BoardNative_formatName(JNIEnv *env, jobject /*self*/) {
	std::lock_guard<std::mutex> lock(g_mutex);
	return to_jstring(env, g_format_name);
}

} // extern "C"
