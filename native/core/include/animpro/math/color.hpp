#pragma once

#include "animpro/math/vec.hpp"

#include <cstdint>

namespace animpro::math {

struct ColorRGBA8 {
    uint8_t r = 0;
    uint8_t g = 0;
    uint8_t b = 0;
    uint8_t a = 255;
};

float srgbToLinear(float c) noexcept;
float linearToSrgb(float c) noexcept;

Vec3 srgbToLinear(const Vec3& c) noexcept;
Vec3 linearToSrgb(const Vec3& c) noexcept;
Vec4 srgbToLinear(const Vec4& c) noexcept;
Vec4 linearToSrgb(const Vec4& c) noexcept;

Vec3 toneMapAcesFilmic(const Vec3& hdr) noexcept;
Vec3 toneMapFilmic(const Vec3& hdr) noexcept;
Vec3 toneMapLinear(const Vec3& hdr) noexcept;

ColorRGBA8 linearToSrgb8(const Vec3& linear, float alpha = 1.0f) noexcept;

} // namespace animpro::math
