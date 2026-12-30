#pragma once

#include "animpro/math/mat4.hpp"
#include "animpro/math/quat.hpp"
#include "animpro/math/vec.hpp"

namespace animpro::math {

/*
 * Coordinate conversion helpers between Blender right-handed +Z-up and
 * Animation Pro canonical right-handed +Y-up (cameras/lights look down -Z).
 *
 * zUpToYUp applies Rx(-90°): (x, y, z) -> (x, z, -y)
 * yUpToZUp applies Rx(+90°): (x, y, z) -> (x, -z, y)
 *
 * NOTE: Do NOT naively apply these to tangent-space normal maps without
 * rotating the tangent basis.
 */
constexpr Vec3 zUpToYUp(const Vec3& v) noexcept {
    return {v.x, v.z, -v.y};
}

constexpr Vec3 yUpToZUp(const Vec3& v) noexcept {
    return {v.x, -v.z, v.y};
}

inline Mat4 zUpToYUpMat4() noexcept {
    return Mat4::rotation(Quat::fromAxisAngle(Vec3::unitX(), -kHalfPi));
}

inline Mat4 yUpToZUpMat4() noexcept {
    return Mat4::rotation(Quat::fromAxisAngle(Vec3::unitX(), kHalfPi));
}

inline Quat zUpToYUp(const Quat& q) noexcept {
    const Quat r = Quat::fromAxisAngle(Vec3::unitX(), -kHalfPi);
    return (r * q * r.conjugate()).normalized();
}

inline Quat yUpToZUp(const Quat& q) noexcept {
    const Quat r = Quat::fromAxisAngle(Vec3::unitX(), kHalfPi);
    return (r * q * r.conjugate()).normalized();
}

} // namespace animpro::math
