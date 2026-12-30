#pragma once

#include "animpro/math/math_util.hpp"

#include <cmath>

namespace animpro::math {

struct Vec2 {
    float x = 0.0f;
    float y = 0.0f;

    constexpr Vec2() noexcept = default;
    constexpr Vec2(float x_, float y_) noexcept : x(x_), y(y_) {}

    constexpr Vec2 operator+(const Vec2& o) const noexcept { return {x + o.x, y + o.y}; }
    constexpr Vec2 operator-(const Vec2& o) const noexcept { return {x - o.x, y - o.y}; }
    constexpr Vec2 operator-() const noexcept { return {-x, -y}; }
    constexpr Vec2 operator*(float s) const noexcept { return {x * s, y * s}; }
    constexpr Vec2 operator/(float s) const noexcept { return {x / s, y / s}; }

    Vec2& operator+=(const Vec2& o) noexcept { x += o.x; y += o.y; return *this; }
    Vec2& operator-=(const Vec2& o) noexcept { x -= o.x; y -= o.y; return *this; }
    Vec2& operator*=(float s) noexcept { x *= s; y *= s; return *this; }

    float dot(const Vec2& o) const noexcept { return x * o.x + y * o.y; }
    float lengthSq() const noexcept { return dot(*this); }
    float length() const noexcept { return std::sqrt(lengthSq()); }
    bool isFinite() const noexcept { return math::isFinite(x) && math::isFinite(y); }

    Vec2 normalized(const Vec2& fallback = {0.0f, 0.0f}) const noexcept {
        if (!isFinite()) return fallback;
        const float lenSq = lengthSq();
        if (!math::isFinite(lenSq) || lenSq <= kEpsilon * kEpsilon) return fallback;
        const float invLen = 1.0f / std::sqrt(lenSq);
        return {x * invLen, y * invLen};
    }

    bool approxEq(const Vec2& o, float eps = 1e-5f) const noexcept {
        return math::approxEq(x, o.x, eps) && math::approxEq(y, o.y, eps);
    }
};

struct Vec3 {
    float x = 0.0f;
    float y = 0.0f;
    float z = 0.0f;

    constexpr Vec3() noexcept = default;
    constexpr Vec3(float x_, float y_, float z_) noexcept : x(x_), y(y_), z(z_) {}

    constexpr Vec3 operator+(const Vec3& o) const noexcept { return {x + o.x, y + o.y, z + o.z}; }
    constexpr Vec3 operator-(const Vec3& o) const noexcept { return {x - o.x, y - o.y, z - o.z}; }
    constexpr Vec3 operator-() const noexcept { return {-x, -y, -z}; }
    constexpr Vec3 operator*(float s) const noexcept { return {x * s, y * s, z * s}; }
    constexpr Vec3 operator*(const Vec3& o) const noexcept { return {x * o.x, y * o.y, z * o.z}; }
    constexpr Vec3 operator/(float s) const noexcept { return {x / s, y / s, z / s}; }

    Vec3& operator+=(const Vec3& o) noexcept { x += o.x; y += o.y; z += o.z; return *this; }
    Vec3& operator-=(const Vec3& o) noexcept { x -= o.x; y -= o.y; z -= o.z; return *this; }
    Vec3& operator*=(float s) noexcept { x *= s; y *= s; z *= s; return *this; }

    float dot(const Vec3& o) const noexcept { return x * o.x + y * o.y + z * o.z; }
    Vec3 cross(const Vec3& o) const noexcept {
        return {
            y * o.z - z * o.y,
            z * o.x - x * o.z,
            x * o.y - y * o.x
        };
    }

    float lengthSq() const noexcept { return dot(*this); }
    float length() const noexcept { return std::sqrt(lengthSq()); }
    bool isFinite() const noexcept {
        return math::isFinite(x) && math::isFinite(y) && math::isFinite(z);
    }

    Vec3 normalized(const Vec3& fallback = {0.0f, 0.0f, 0.0f}) const noexcept {
        if (!isFinite()) return fallback;
        const float lenSq = lengthSq();
        if (!math::isFinite(lenSq) || lenSq <= kEpsilon * kEpsilon) return fallback;
        const float invLen = 1.0f / std::sqrt(lenSq);
        return {x * invLen, y * invLen, z * invLen};
    }

    bool approxEq(const Vec3& o, float eps = 1e-5f) const noexcept {
        return math::approxEq(x, o.x, eps) &&
               math::approxEq(y, o.y, eps) &&
               math::approxEq(z, o.z, eps);
    }

    static constexpr Vec3 zero() noexcept { return {0.0f, 0.0f, 0.0f}; }
    static constexpr Vec3 one() noexcept { return {1.0f, 1.0f, 1.0f}; }
    static constexpr Vec3 unitX() noexcept { return {1.0f, 0.0f, 0.0f}; }
    static constexpr Vec3 unitY() noexcept { return {0.0f, 1.0f, 0.0f}; }
    static constexpr Vec3 unitZ() noexcept { return {0.0f, 0.0f, 1.0f}; }
};

struct Vec4 {
    float x = 0.0f;
    float y = 0.0f;
    float z = 0.0f;
    float w = 0.0f;

    constexpr Vec4() noexcept = default;
    constexpr Vec4(float x_, float y_, float z_, float w_) noexcept : x(x_), y(y_), z(z_), w(w_) {}
    constexpr Vec4(const Vec3& v, float w_) noexcept : x(v.x), y(v.y), z(v.z), w(w_) {}

    constexpr Vec4 operator+(const Vec4& o) const noexcept { return {x + o.x, y + o.y, z + o.z, w + o.w}; }
    constexpr Vec4 operator-(const Vec4& o) const noexcept { return {x - o.x, y - o.y, z - o.z, w - o.w}; }
    constexpr Vec4 operator*(float s) const noexcept { return {x * s, y * s, z * s, w * s}; }

    float dot(const Vec4& o) const noexcept { return x * o.x + y * o.y + z * o.z + w * o.w; }
    bool isFinite() const noexcept {
        return math::isFinite(x) && math::isFinite(y) && math::isFinite(z) && math::isFinite(w);
    }
    constexpr Vec3 xyz() const noexcept { return {x, y, z}; }

    bool approxEq(const Vec4& o, float eps = 1e-5f) const noexcept {
        return math::approxEq(x, o.x, eps) &&
               math::approxEq(y, o.y, eps) &&
               math::approxEq(z, o.z, eps) &&
               math::approxEq(w, o.w, eps);
    }
};

inline constexpr Vec2 operator*(float s, const Vec2& v) noexcept { return v * s; }
inline constexpr Vec3 operator*(float s, const Vec3& v) noexcept { return v * s; }
inline constexpr Vec4 operator*(float s, const Vec4& v) noexcept { return v * s; }

inline float dot(const Vec2& a, const Vec2& b) noexcept { return a.dot(b); }
inline float dot(const Vec3& a, const Vec3& b) noexcept { return a.dot(b); }
inline float dot(const Vec4& a, const Vec4& b) noexcept { return a.dot(b); }
inline Vec3 cross(const Vec3& a, const Vec3& b) noexcept { return a.cross(b); }

} // namespace animpro::math
