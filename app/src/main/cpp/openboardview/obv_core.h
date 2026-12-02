/* Android shim for the OpenBoardView core.
 *
 * Upstream OpenBoardView pulls ImVec2 from imgui and logging/ENSURE from SDL.
 * Neither belongs in an Android library, so this header provides the small
 * subset the parser + board model actually need. Keep it API-compatible with
 * upstream so ported files stay diff-friendly.
 */
#pragma once

#include <cstdint>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#else
// Host build (unit tests / command-line tools) - log to stderr instead.
#include <cstdio>
#endif

/* --- ImVec2 replacement (upstream: imgui/imgui.h) ------------------------- */
struct ImVec2 {
	float x = 0.0f;
	float y = 0.0f;

	ImVec2() = default;
	ImVec2(float x_, float y_)
	    : x(x_)
	    , y(y_) {}
};

/* --- ENSURE / logging (upstream: SDL.h via utils.h) ----------------------- */
#define OBV_LOG_TAG "OpenBoardView"

#ifdef __ANDROID__
#define OBV_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, OBV_LOG_TAG, __VA_ARGS__)
#define OBV_LOGW(...) __android_log_print(ANDROID_LOG_WARN, OBV_LOG_TAG, __VA_ARGS__)
#define OBV_LOGI(...) __android_log_print(ANDROID_LOG_INFO, OBV_LOG_TAG, __VA_ARGS__)
#else
#define OBV_LOGE(...)                                            \
	do {                                                       \
		fprintf(stderr, "E/" OBV_LOG_TAG ": ");         \
		fprintf(stderr, __VA_ARGS__);                  \
		fputc('\n', stderr);                           \
	} while (0)
#define OBV_LOGW(...)                                            \
	do {                                                       \
		fprintf(stderr, "W/" OBV_LOG_TAG ": ");         \
		fprintf(stderr, __VA_ARGS__);                  \
		fputc('\n', stderr);                           \
	} while (0)
#define OBV_LOGI(...)                                            \
	do {                                                       \
		fprintf(stderr, "I/" OBV_LOG_TAG ": ");         \
		fprintf(stderr, __VA_ARGS__);                  \
		fputc('\n', stderr);                           \
	} while (0)
#endif

// Verify predicate X, if false write error to ERROR_MSG and log and execute ACTION
#define ENSURE_OR_FAIL(X, ERROR_MSG, ACTION)                                                            \
	if (!(X)) {                                                                                         \
		ERROR_MSG = std::string(__FILE__) + ":" + std::to_string(__LINE__) + ": " + __PRETTY_FUNCTION__ + \
		            ": Assertion `" #X "' failed.";                                                     \
		OBV_LOGE("%s", ERROR_MSG.c_str());                                                              \
		ACTION;                                                                                         \
	}
// Same but no ACTION
#define ENSURE(X, ERROR_MSG) ENSURE_OR_FAIL(X, ERROR_MSG, )
