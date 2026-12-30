#pragma once

#include <cmath>

namespace animpro::math {

inline constexpr float kPi = 3.14159265358979323846f;
inline constexpr float kTwoPi = 6.28318530717958647692f;
inline constexpr float kHalfPi = 1.57079632679489661923f;
inline constexpr float kEpsilon = 1e-6f;
inline constexpr float kMinScale = 1e-4f;

inline constexpr float degToRad(float deg) noexcept {
    return deg * (kPi / 180.0f);
}

inline constexpr float radToDeg(float rad) noexcept {
    return rad * (180.0f / kPi);
}

inline bool isFinite(float v) noexcept {
    return std::isfinite(v);
}

inline bool isFinite(double v) noexcept {
    return std::isfinite(v);
}

inline float sanitizeFinite(float v, float fallback = 0.0f) noexcept {
    return std::isfinite(v) ? v : fallback;
}

inline double sanitizeFinite(double v, double fallback = 0.0) noexcept {
    return std::isfinite(v) ? v : fallback;
}

inline float clampFloat(float v, float lo, float hi) noexcept {
    if (!std::isfinite(v)) return lo;
    return v < lo ? lo : (v > hi ? hi : v);
}

/*
 * Clamps scale magnitude to >= kMinScale while preserving negative sign
 * (mirrored geometry). Out-of-range non-finite input falls back to 1.0f.
 */
float clampScale(float s, bool* wasClamped = nullptr) noexcept;

inline bool approxEq(float a, float b, float eps = 1e-5f) noexcept {
    if (!std::isfinite(a) || !std::isfinite(b)) return false;
    return std::fabs(a - b) <= eps;
}

} // namespace animpro::math
