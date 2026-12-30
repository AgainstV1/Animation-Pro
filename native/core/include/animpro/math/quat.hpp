#pragma once

#include "animpro/math/vec.hpp"

namespace animpro::math {

/*
 * Unit quaternion in glTF 2.0 component order: (x, y, z, w).
 * Identity is (0, 0, 0, 1).
 */
struct Quat {
    float x = 0.0f;
    float y = 0.0f;
    float z = 0.0f;
    float w = 1.0f;

    constexpr Quat() noexcept = default;
    constexpr Quat(float x_, float y_, float z_, float w_) noexcept : x(x_), y(y_), z(z_), w(w_) {}

    static constexpr Quat identity() noexcept { return {0.0f, 0.0f, 0.0f, 1.0f}; }

    bool isFinite() const noexcept {
        return math::isFinite(x) && math::isFinite(y) && math::isFinite(z) && math::isFinite(w);
    }

    float dot(const Quat& o) const noexcept {
        return x * o.x + y * o.y + z * o.z + w * o.w;
    }

    float lengthSq() const noexcept { return dot(*this); }

    Quat normalized() const noexcept;
    constexpr Quat conjugate() const noexcept { return {-x, -y, -z, w}; }
    Quat inverse() const noexcept;

    Quat operator*(const Quat& o) const noexcept;
    Vec3 rotateVec(const Vec3& v) const noexcept;

    static Quat fromAxisAngle(const Vec3& axis, float radians) noexcept;
    static Quat fromEulerDegXYZ(const Vec3& eulerDeg) noexcept;
    Vec3 toEulerDegXYZ() const noexcept;

    /*
     * Shortest-arc spherical linear interpolation.
     * Flips q1 sign when dot(q0, q1) < 0 and falls back to nlerp when nearly parallel.
     */
    static Quat slerp(const Quat& q0, const Quat& q1, float t) noexcept;

    bool approxEq(const Quat& o, float eps = 1e-4f) const noexcept {
        // Quaternions q and -q represent the same rotation
        const float sign = dot(o) < 0.0f ? -1.0f : 1.0f;
        return math::approxEq(x, o.x * sign, eps) &&
               math::approxEq(y, o.y * sign, eps) &&
               math::approxEq(z, o.z * sign, eps) &&
               math::approxEq(w, o.w * sign, eps);
    }
};

} // namespace animpro::math
