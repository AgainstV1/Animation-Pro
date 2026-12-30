#include "animpro/math/transform.hpp"

#include <algorithm>
#include <cmath>

namespace animpro::math {

Mat4 Transform::toMatrix() const noexcept {
    return Mat4::translation(location) * Mat4::rotation(rotation) * Mat4::scale(scale);
}

static Quat quatFromOrthoBasis(const Vec3& xAxis, const Vec3& yAxis, const Vec3& zAxis) noexcept {
    const float m00 = xAxis.x, m01 = yAxis.x, m02 = zAxis.x;
    const float m10 = xAxis.y, m11 = yAxis.y, m12 = zAxis.y;
    const float m20 = xAxis.z, m21 = yAxis.z, m22 = zAxis.z;

    const float trace = m00 + m11 + m22;
    Quat q{};
    if (trace > 0.0f) {
        const float s = std::sqrt(trace + 1.0f) * 2.0f;
        q.w = 0.25f * s;
        q.x = (m21 - m12) / s;
        q.y = (m02 - m20) / s;
        q.z = (m10 - m01) / s;
    } else if (m00 > m11 && m00 > m22) {
        const float s = std::sqrt(1.0f + m00 - m11 - m22) * 2.0f;
        q.w = (m21 - m12) / s;
        q.x = 0.25f * s;
        q.y = (m01 + m10) / s;
        q.z = (m02 + m20) / s;
    } else if (m11 > m22) {
        const float s = std::sqrt(1.0f + m11 - m00 - m22) * 2.0f;
        q.w = (m02 - m20) / s;
        q.x = (m01 + m10) / s;
        q.y = 0.25f * s;
        q.z = (m12 + m21) / s;
    } else {
        const float s = std::sqrt(1.0f + m22 - m00 - m11) * 2.0f;
        q.w = (m10 - m01) / s;
        q.x = (m02 + m20) / s;
        q.y = (m12 + m21) / s;
        q.z = 0.25f * s;
    }
    return q.normalized();
}

DecomposeResult decomposeMatrix(const Mat4& mat) noexcept {
    DecomposeResult res{};
    if (!mat.isFinite()) {
        res.singular = true;
        return res;
    }

    res.transform.location = mat.col3(3);

    const Vec3 c0 = mat.col3(0);
    const Vec3 c1 = mat.col3(1);
    const Vec3 c2 = mat.col3(2);

    float sx = c0.length();
    float sy = c1.length();
    float sz = c2.length();

    if (sx < kMinScale || sy < kMinScale || sz < kMinScale) {
        res.singular = true;
        res.transform.scale = {
            std::max(sx, kMinScale),
            std::max(sy, kMinScale),
            std::max(sz, kMinScale)
        };
        res.transform.rotation = Quat::identity();
        return res;
    }

    Vec3 u0 = c0 / sx;
    Vec3 u1 = c1 / sy;
    Vec3 u2 = c2 / sz;

    // Detect non-orthogonal basis (shear) before Gram-Schmidt orthonormalization
    const float maxShearDot = std::max({
        std::fabs(u0.dot(u1)),
        std::fabs(u1.dot(u2)),
        std::fabs(u2.dot(u0))
    });
    if (maxShearDot > 1e-3f) {
        res.hadShear = true;
    }

    // Handle reflection (negative determinant) so rotation matrix stays proper SO(3)
    if (u0.dot(u1.cross(u2)) < 0.0f) {
        res.negativeScale = true;
        sx = -sx;
        u0 = -u0;
    }

    // Gram-Schmidt orthonormalization for clean quaternion extraction
    u1 = (u1 - u0 * u0.dot(u1)).normalized(Vec3::unitY());
    u2 = u0.cross(u1).normalized(Vec3::unitZ());

    res.transform.scale = {sx, sy, sz};
    res.transform.rotation = quatFromOrthoBasis(u0, u1, u2);
    return res;
}

} // namespace animpro::math
