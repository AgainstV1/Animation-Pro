#include "animpro/math/color.hpp"

#include <cmath>

namespace animpro::math {

float srgbToLinear(float c) noexcept {
    if (!std::isfinite(c) || c <= 0.0f) return 0.0f;
    if (c <= 0.04045f) return c / 12.92f;
    return std::pow((c + 0.055f) / 1.055f, 2.4f);
}

float linearToSrgb(float c) noexcept {
    if (!std::isfinite(c) || c <= 0.0f) return 0.0f;
    if (c <= 0.0031308f) return c * 12.92f;
    return 1.055f * std::pow(c, 1.0f / 2.4f) - 0.055f;
}

Vec3 srgbToLinear(const Vec3& c) noexcept {
    return {srgbToLinear(c.x), srgbToLinear(c.y), srgbToLinear(c.z)};
}

Vec3 linearToSrgb(const Vec3& c) noexcept {
    return {linearToSrgb(c.x), linearToSrgb(c.y), linearToSrgb(c.z)};
}

Vec4 srgbToLinear(const Vec4& c) noexcept {
    return {srgbToLinear(c.x), srgbToLinear(c.y), srgbToLinear(c.z), clampFloat(c.w, 0.0f, 1.0f)};
}

Vec4 linearToSrgb(const Vec4& c) noexcept {
    return {linearToSrgb(c.x), linearToSrgb(c.y), linearToSrgb(c.z), clampFloat(c.w, 0.0f, 1.0f)};
}

static float sanitizeHdrChannel(float x) noexcept {
    if (std::isnan(x) || x < 0.0f) return 0.0f;
    if (std::isinf(x)) return -1.0f; // sentinel for +Inf -> 1.0f after tone map
    return x;
}

static float acesChannel(float x) noexcept {
    const float s = sanitizeHdrChannel(x);
    if (s < 0.0f) return 1.0f; // +Inf
    // Krzysztof Narkowicz ACES Filmic fit
    constexpr float a = 2.51f;
    constexpr float b = 0.03f;
    constexpr float c = 2.43f;
    constexpr float d = 0.59f;
    constexpr float e = 0.14f;
    const float num = s * (a * s + b);
    const float den = s * (c * s + d) + e;
    return clampFloat(num / den, 0.0f, 1.0f);
}

static float filmicCurve(float x) noexcept {
    constexpr float A = 0.15f;
    constexpr float B = 0.50f;
    constexpr float C = 0.10f;
    constexpr float D = 0.20f;
    constexpr float E = 0.02f;
    constexpr float F = 0.30f;
    return ((x * (A * x + C * B) + D * E) / (x * (A * x + B) + D * F)) - E / F;
}

static float filmicChannel(float x) noexcept {
    const float s = sanitizeHdrChannel(x);
    if (s < 0.0f) return 1.0f; // +Inf
    constexpr float exposureBias = 2.0f;
    constexpr float whitePoint = 11.2f;
    const float curr = filmicCurve(exposureBias * s);
    const float whiteScale = 1.0f / filmicCurve(whitePoint);
    return clampFloat(curr * whiteScale, 0.0f, 1.0f);
}

Vec3 toneMapAcesFilmic(const Vec3& hdr) noexcept {
    return {acesChannel(hdr.x), acesChannel(hdr.y), acesChannel(hdr.z)};
}

Vec3 toneMapFilmic(const Vec3& hdr) noexcept {
    return {filmicChannel(hdr.x), filmicChannel(hdr.y), filmicChannel(hdr.z)};
}

Vec3 toneMapLinear(const Vec3& hdr) noexcept {
    auto clampChan = [](float x) noexcept {
        if (std::isnan(x) || x <= 0.0f) return 0.0f;
        if (std::isinf(x)) return 1.0f;
        return x > 1.0f ? 1.0f : x;
    };
    return {clampChan(hdr.x), clampChan(hdr.y), clampChan(hdr.z)};
}

ColorRGBA8 linearToSrgb8(const Vec3& linear, float alpha) noexcept {
    auto toU8 = [](float v) noexcept -> uint8_t {
        const float s = clampFloat(v, 0.0f, 1.0f);
        return static_cast<uint8_t>(std::lround(s * 255.0f));
    };
    return {
        toU8(linearToSrgb(linear.x)),
        toU8(linearToSrgb(linear.y)),
        toU8(linearToSrgb(linear.z)),
        toU8(alpha)
    };
}

} // namespace animpro::math
