#include "animpro/math/quat.hpp"

#include <algorithm>
#include <cmath>

namespace animpro::math {

Quat Quat::normalized() const noexcept {
    if (!isFinite()) return identity();
    const float lenSq = lengthSq();
    if (!math::isFinite(lenSq) || lenSq <= kEpsilon * kEpsilon) return identity();
    const float invLen = 1.0f / std::sqrt(lenSq);
    return {x * invLen, y * invLen, z * invLen, w * invLen};
}

Quat Quat::inverse() const noexcept {
    if (!isFinite()) return identity();
    const float lenSq = lengthSq();
    if (!math::isFinite(lenSq) || lenSq <= kEpsilon * kEpsilon) return identity();
    const float inv = 1.0f / lenSq;
    return {-x * inv, -y * inv, -z * inv, w * inv};
}

Quat Quat::operator*(const Quat& o) const noexcept {
    return {
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z
    };
}

Vec3 Quat::rotateVec(const Vec3& v) const noexcept {
    const Quat u = normalized();
    const Vec3 qv{u.x, u.y, u.z};
    const Vec3 t = qv.cross(v) * 2.0f;
    return v + t * u.w + qv.cross(t);
}

Quat Quat::fromAxisAngle(const Vec3& axis, float radians) noexcept {
    if (!axis.isFinite() || !math::isFinite(radians)) return identity();
    const Vec3 n = axis.normalized(Vec3::unitY());
    if (n.lengthSq() <= kEpsilon * kEpsilon) return identity();
    const float half = radians * 0.5f;
    const float s = std::sin(half);
    return Quat{n.x * s, n.y * s, n.z * s, std::cos(half)}.normalized();
}

Quat Quat::fromEulerDegXYZ(const Vec3& eulerDeg) noexcept {
    if (!eulerDeg.isFinite()) return identity();
    const float hx = degToRad(eulerDeg.x) * 0.5f;
    const float hy = degToRad(eulerDeg.y) * 0.5f;
    const float hz = degToRad(eulerDeg.z) * 0.5f;

    const Quat qx{std::sin(hx), 0.0f, 0.0f, std::cos(hx)};
    const Quat qy{0.0f, std::sin(hy), 0.0f, std::cos(hy)};
    const Quat qz{0.0f, 0.0f, std::sin(hz), std::cos(hz)};
    // Intrinsic ZYX / Extrinsic XYZ composition: Rz * Ry * Rx
    return (qz * qy * qx).normalized();
}

Vec3 Quat::toEulerDegXYZ() const noexcept {
    const Quat q = normalized();
    // Roll (X)
    const float sinr_cosp = 2.0f * (q.w * q.x + q.y * q.z);
    const float cosr_cosp = 1.0f - 2.0f * (q.x * q.x + q.y * q.y);
    const float rx = std::atan2(sinr_cosp, cosr_cosp);

    // Pitch (Y) with gimbal-lock guard
    const float sinp = 2.0f * (q.w * q.y - q.z * q.x);
    float ry = 0.0f;
    if (std::fabs(sinp) >= 1.0f - 1e-6f) {
        ry = std::copysign(kHalfPi, sinp);
    } else {
        ry = std::asin(sinp);
    }

    // Yaw (Z)
    const float siny_cosp = 2.0f * (q.w * q.z + q.x * q.y);
    const float cosy_cosp = 1.0f - 2.0f * (q.y * q.y + q.z * q.z);
    const float rz = std::atan2(siny_cosp, cosy_cosp);

    return {radToDeg(rx), radToDeg(ry), radToDeg(rz)};
}

Quat Quat::slerp(const Quat& q0, const Quat& q1, float t) noexcept {
    if (!math::isFinite(t)) return q0.normalized();
    const float clampedT = clampFloat(t, 0.0f, 1.0f);

    Quat a = q0.normalized();
    Quat b = q1.normalized();

    float d = a.dot(b);
    if (d < 0.0f) {
        // Shortest-arc flip so interpolation never takes the long way around
        b = {-b.x, -b.y, -b.z, -b.w};
        d = -d;
    }

    if (d > 0.9995f) {
        return Quat{
            a.x + clampedT * (b.x - a.x),
            a.y + clampedT * (b.y - a.y),
            a.z + clampedT * (b.z - a.z),
            a.w + clampedT * (b.w - a.w)
        }.normalized();
    }

    d = clampFloat(d, -1.0f, 1.0f);
    const float theta0 = std::acos(d);
    const float theta = theta0 * clampedT;
    const float sinTheta = std::sin(theta);
    const float sinTheta0 = std::sin(theta0);
    if (std::fabs(sinTheta0) <= kEpsilon) return a;

    const float s0 = std::cos(theta) - d * sinTheta / sinTheta0;
    const float s1 = sinTheta / sinTheta0;

    return Quat{
        s0 * a.x + s1 * b.x,
        s0 * a.y + s1 * b.y,
        s0 * a.z + s1 * b.z,
        s0 * a.w + s1 * b.w
    }.normalized();
}

} // namespace animpro::math
