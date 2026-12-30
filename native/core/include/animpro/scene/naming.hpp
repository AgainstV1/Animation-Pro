#pragma once

#include <optional>
#include <string>
#include <unordered_set>

namespace animpro::scene {

/* Validates non-empty trimmed name (1..maxLen chars, no ASCII control chars). */
bool validateName(const std::string& name, std::string* errorOut = nullptr, std::size_t maxLen = 128);

/* Validates an ID string (non-empty trimmed, 1..64 chars, no ASCII control chars). */
bool validateId(const std::string& id, std::string* errorOut = nullptr);

/*
 * Returns a unique name using Blender-style `.001`, `.002`, ... suffixing.
 * If `desired` is not taken (or equals `excludeSelf`), returns `desired`.
 */
std::string makeUniqueName(
    const std::string& desired,
    const std::unordered_set<std::string>& existingNames,
    const std::optional<std::string>& excludeSelf = std::nullopt);

/*
 * Strictly validates an export filename slug against path traversal:
 *   ^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$
 * Rejects "..", "/", "\\", ":", "%2e", "%2f", "%5c", and control characters.
 */
bool sanitizeExportFilename(const std::string& filename, std::string* errorOut = nullptr);

} // namespace animpro::scene
