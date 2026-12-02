/* Android replacement for upstream src/openboardview/utils.h.
 *
 * The upstream header pulls in SDL (logging) and ghc::filesystem. Neither is
 * available here, so this shim keeps the same macro/function names and only
 * implements what the ported parser actually calls.
 */
#pragma once

#include "obv_core.h"

#include <algorithm>
#include <cctype>
#include <string>
#include <vector>

// Upstream parsers log through SDL. Map the small subset they use onto our
// logger so ported files keep compiling unmodified (upstream includes <SDL.h>).
#define SDL_LOG_CATEGORY_APPLICATION 0
#define SDL_Log(...) OBV_LOGI(__VA_ARGS__)
#define SDL_LogInfo(category, ...) OBV_LOGI(__VA_ARGS__)
#define SDL_LogWarn(category, ...) OBV_LOGW(__VA_ARGS__)
#define SDL_LogError(category, ...) OBV_LOGE(__VA_ARGS__)

// Returns true if the given string was found in buf.
inline bool find_str_in_buf(const std::string str, const std::vector<char> &buf) {
	if (str.empty() || buf.size() < str.size()) return false;
	const auto *first = reinterpret_cast<const char *>(buf.data());
	return std::search(first, first + buf.size(), str.begin(), str.end()) != first + buf.size();
}

// Case insensitive comparison of std::string
inline bool compare_string_insensitive(const std::string &str1, const std::string &str2) {
	if (str1.size() != str2.size()) return false;
	return std::equal(str1.begin(), str1.end(), str2.begin(),
	                  [](char a, char b) { return std::tolower((unsigned char)a) == std::tolower((unsigned char)b); });
}

// Split a string in a vector, delimiter is a space
inline std::vector<std::string> split_string(const std::string str) {
	std::vector<std::string> out;
	std::string current;
	for (char c : str) {
		if (c == ' ') {
			if (!current.empty()) out.push_back(current);
			current.clear();
		} else {
			current.push_back(c);
		}
	}
	if (!current.empty()) out.push_back(current);
	return out;
}
