#include "animpro/scene/naming.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <regex>

namespace animpro::scene {

static std::string trim(const std::string& s) {
    const auto start = s.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    const auto end = s.find_last_not_of(" \t\r\n");
    return s.substr(start, end - start + 1);
}

static bool hasControlChars(const std::string& s) {
    for (unsigned char c : s) {
        if (c < 0x20 || c == 0x7F) return true;
    }
    return false;
}

bool validateName(const std::string& name, std::string* errorOut, std::size_t maxLen) {
    if (hasControlChars(name)) {
        if (errorOut) *errorOut = "Name contains control characters";
        return false;
    }
    const std::string t = trim(name);
    if (t.empty()) {
        if (errorOut) *errorOut = "Name must not be empty or whitespace-only";
        return false;
    }
    if (t.size() > maxLen) {
        if (errorOut) *errorOut = "Name exceeds maximum length of " + std::to_string(maxLen);
        return false;
    }
    return true;
}

bool validateId(const std::string& id, std::string* errorOut) {
    if (hasControlChars(id)) {
        if (errorOut) *errorOut = "ID contains control characters";
        return false;
    }
    const std::string t = trim(id);
    if (t.empty()) {
        if (errorOut) *errorOut = "ID must not be empty";
        return false;
    }
    if (t.size() > 64) {
        if (errorOut) *errorOut = "ID exceeds maximum length of 64";
        return false;
    }
    if (t.size() != id.size()) {
        if (errorOut) *errorOut = "ID must not have leading or trailing whitespace";
        return false;
    }
    return true;
}

static std::string stripDotSuffix(const std::string& s) {
    if (s.size() > 4 && s[s.size() - 4] == '.' &&
        std::isdigit(static_cast<unsigned char>(s[s.size() - 3])) &&
        std::isdigit(static_cast<unsigned char>(s[s.size() - 2])) &&
        std::isdigit(static_cast<unsigned char>(s[s.size() - 1]))) {
        return s.substr(0, s.size() - 4);
    }
    return s;
}

static constexpr std::size_t kMaxUniqueNameLen = 64;

static std::string truncateUtf8(const std::string& s, std::size_t maxBytes) {
    if (s.size() <= maxBytes) return s;
    std::size_t end = maxBytes;
    // Step back over UTF-8 continuation bytes (10xxxxxx) to avoid splitting a code point.
    while (end > 0 && (static_cast<unsigned char>(s[end]) & 0xC0) == 0x80) {
        --end;
    }
    return s.substr(0, end);
}

std::string makeUniqueName(
    const std::string& desired,
    const std::unordered_set<std::string>& existingNames,
    const std::optional<std::string>& excludeSelf) {
    const std::string base = trim(desired);
    if (excludeSelf && base == *excludeSelf) return base;
    if (existingNames.find(base) == existingNames.end()) return base;

    const std::string stem = stripDotSuffix(base);
    char suffixBuf[16];
    for (int n = 1; n <= 99999; ++n) {
        const int suffixLen = std::snprintf(suffixBuf, sizeof(suffixBuf), ".%03d", n);
        const std::size_t maxStemLen =
            (suffixLen > 0 && static_cast<std::size_t>(suffixLen) < kMaxUniqueNameLen)
                ? (kMaxUniqueNameLen - static_cast<std::size_t>(suffixLen))
                : 0;
        const std::string candidate = truncateUtf8(stem, maxStemLen) + suffixBuf;
        if (excludeSelf && candidate == *excludeSelf) return candidate;
        if (existingNames.find(candidate) == existingNames.end()) return candidate;
    }
    const std::string fallbackSuffix = ".99999";
    return truncateUtf8(stem, kMaxUniqueNameLen - fallbackSuffix.size()) + fallbackSuffix;
}

bool sanitizeExportFilename(const std::string& filename, std::string* errorOut) {
    if (filename.empty()) {
        if (errorOut) *errorOut = "Filename must not be empty";
        return false;
    }
    if (filename.size() > 128) {
        if (errorOut) *errorOut = "Filename exceeds maximum length of 128";
        return false;
    }
    if (hasControlChars(filename)) {
        if (errorOut) *errorOut = "Filename contains control characters";
        return false;
    }
    if (filename.find("..") != std::string::npos ||
        filename.find('/') != std::string::npos ||
        filename.find('\\') != std::string::npos ||
        filename.find(':') != std::string::npos) {
        if (errorOut) *errorOut = "Filename must not contain path separators, colons, or '..'";
        return false;
    }
    std::string lower = filename;
    std::transform(lower.begin(), lower.end(), lower.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (lower.find("%2e") != std::string::npos ||
        lower.find("%2f") != std::string::npos ||
        lower.find("%5c") != std::string::npos) {
        if (errorOut) *errorOut = "Filename must not contain percent-encoded path traversal sequences";
        return false;
    }
    static const std::regex kPattern("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");
    if (!std::regex_match(filename, kPattern)) {
        if (errorOut) *errorOut = "Filename must match ^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$";
        return false;
    }
    return true;
}

} // namespace animpro::scene
