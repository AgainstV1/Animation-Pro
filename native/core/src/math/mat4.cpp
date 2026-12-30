#include "animpro/math/mat4.hpp"

#include <cmath>

namespace animpro::math {

Mat4 Mat4::translation(const Vec3& t) noexcept {
    Mat4 r = identity();
    r.m[12] = t.x;
    r.m[13] = t.y;
    r.m[14] = t.z;
    return r;
}

Mat4 Mat4::rotation(const Quat& q) noexcept {
    const Quat u = q.normalized();
    const float xx = u.x * u.x;
    const float yy = u.y * u.y;
    const float zz = u.z * u.z;
    const float xy = u.x * u.y;
    const float xz = u.x * u.z;
    const float yz = u.y * u.z;
    const float wx = u.w * u.x;
    const float wy = u.w * u.y;
    const float wz = u.w * u.z;

    Mat4 r = identity();
    // Column 0
    r.at(0, 0) = 1.0f - 2.0f * (yy + zz);
    r.at(0, 1) = 2.0f * (xy + wz);
    r.at(0, 2) = 2.0f * (xz - wy);
    // Column 1
    r.at(1, 0) = 2.0f * (xy - wz);
    r.at(1, 1) = 1.0f - 2.0f * (xx + zz);
    r.at(1, 2) = 2.0f * (yz + wx);
    // Column 2
    r.at(2, 0) = 2.0f * (xz + wy);
    r.at(2, 1) = 2.0f * (yz - wx);
    r.at(2, 2) = 1.0f - 2.0f * (xx + yy);
    return r;
}

Mat4 Mat4::scale(const Vec3& s) noexcept {
    Mat4 r = identity();
    r.at(0, 0) = s.x;
    r.at(1, 1) = s.y;
    r.at(2, 2) = s.z;
    return r;
}

Mat4 Mat4::operator*(const Mat4& o) const noexcept {
    Mat4 r{};
    for (int col = 0; col < 4; ++col) {
        for (int row = 0; row < 4; ++row) {
            float sum = 0.0f;
            for (int k = 0; k < 4; ++k) {
                sum += at(k, row) * o.at(col, k);
            }
            r.at(col, row) = sum;
        }
    }
    return r;
}

Vec4 Mat4::operator*(const Vec4& v) const noexcept {
    return {
        at(0, 0) * v.x + at(1, 0) * v.y + at(2, 0) * v.z + at(3, 0) * v.w,
        at(0, 1) * v.x + at(1, 1) * v.y + at(2, 1) * v.z + at(3, 1) * v.w,
        at(0, 2) * v.x + at(1, 2) * v.y + at(2, 2) * v.z + at(3, 2) * v.w,
        at(0, 3) * v.x + at(1, 3) * v.y + at(2, 3) * v.z + at(3, 3) * v.w
    };
}

Vec3 Mat4::transformPoint(const Vec3& p) const noexcept {
    const Vec4 res = (*this) * Vec4(p, 1.0f);
    if (std::fabs(res.w) > kEpsilon && std::fabs(res.w - 1.0f) > kEpsilon) {
        const float invW = 1.0f / res.w;
        return {res.x * invW, res.y * invW, res.z * invW};
    }
    return res.xyz();
}

Vec3 Mat4::transformDirection(const Vec3& d) const noexcept {
    return ((*this) * Vec4(d, 0.0f)).xyz();
}

Mat4 Mat4::transposed() const noexcept {
    Mat4 r{};
    for (int col = 0; col < 4; ++col) {
        for (int row = 0; row < 4; ++row) {
            r.at(row, col) = at(col, row);
        }
    }
    return r;
}

float Mat4::determinant3x3() const noexcept {
    const Vec3 c0 = col3(0);
    const Vec3 c1 = col3(1);
    const Vec3 c2 = col3(2);
    return c0.dot(c1.cross(c2));
}

float Mat4::determinant() const noexcept {
    const auto& a = m;
    const float b00 = a[0] * a[5] - a[1] * a[4];
    const float b01 = a[0] * a[6] - a[2] * a[4];
    const float b02 = a[0] * a[7] - a[3] * a[4];
    const float b03 = a[1] * a[6] - a[2] * a[5];
    const float b04 = a[1] * a[7] - a[3] * a[5];
    const float b05 = a[2] * a[7] - a[3] * a[6];
    const float b06 = a[8] * a[13] - a[9] * a[12];
    const float b07 = a[8] * a[14] - a[10] * a[12];
    const float b08 = a[8] * a[15] - a[11] * a[12];
    const float b09 = a[9] * a[14] - a[10] * a[13];
    const float b10 = a[9] * a[15] - a[11] * a[13];
    const float b11 = a[10] * a[15] - a[11] * a[14];
    return b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
}

Mat4 Mat4::inverse(bool* ok) const noexcept {
    if (ok) *ok = false;
    if (!isFinite()) return identity();

    const auto& a = m;
    const float b00 = a[0] * a[5] - a[1] * a[4];
    const float b01 = a[0] * a[6] - a[2] * a[4];
    const float b02 = a[0] * a[7] - a[3] * a[4];
    const float b03 = a[1] * a[6] - a[2] * a[5];
    const float b04 = a[1] * a[7] - a[3] * a[5];
    const float b05 = a[2] * a[7] - a[3] * a[6];
    const float b06 = a[8] * a[13] - a[9] * a[12];
    const float b07 = a[8] * a[14] - a[10] * a[12];
    const float b08 = a[8] * a[15] - a[11] * a[12];
    const float b09 = a[9] * a[14] - a[10] * a[13];
    const float b10 = a[9] * a[15] - a[11] * a[13];
    const float b11 = a[10] * a[15] - a[11] * a[14];

    const float det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
    if (!math::isFinite(det) || std::fabs(det) < 1e-12f) {
        return identity();
    }

    const float invDet = 1.0f / det;
    Mat4 out{};
    out.m[0]  = (a[5] * b11 - a[6] * b10 + a[7] * b09) * invDet;
    out.m[1]  = (a[2] * b10 - a[1] * b11 - a[3] * b09) * invDet;
    out.m[2]  = (a[13] * b05 - a[14] * b04 + a[15] * b03) * invDet;
    out.m[3]  = (a[10] * b04 - a[9] * b05 - a[11] * b03) * invDet;
    out.m[4]  = (a[6] * b08 - a[4] * b11 - a[7] * b07) * invDet;
    out.m[5]  = (a[0] * b11 - a[2] * b08 + a[3] * b07) * invDet;
    out.m[6]  = (a[14] * b02 - a[12] * b05 - a[15] * b01) * invDet;
    out.m[7]  = (a[8] * b05 - a[10] * b02 + a[11] * b01) * invDet;
    out.m[8]  = (a[4] * b10 - a[5] * b08 + a[7] * b06) * invDet;
    out.m[9]  = (a[1] * b08 - a[0] * b10 - a[3] * b06) * invDet;
    out.m[10] = (a[12] * b04 - a[13] * b02 + a[15] * b00) * invDet;
    out.m[11] = (a[9] * b02 - a[8] * b04 - a[11] * b00) * invDet;
    out.m[12] = (a[5] * b07 - a[4] * b09 - a[6] * b06) * invDet;
    out.m[13] = (a[0] * b09 - a[1] * b07 + a[2] * b06) * invDet;
    out.m[14] = (a[13] * b01 - a[12] * b03 - a[14] * b00) * invDet;
    out.m[15] = (a[8] * b03 - a[9] * b01 + a[10] * b00) * invDet;

    if (!out.isFinite()) return identity();
    if (ok) *ok = true;
    return out;
}

bool Mat4::isFinite() const noexcept {
    for (float v : m) {
        if (!math::isFinite(v)) return false;
    }
    return true;
}

bool Mat4::approxEq(const Mat4& o, float eps) const noexcept {
    for (std::size_t i = 0; i < 16; ++i) {
        if (!math::approxEq(m[i], o.m[i], eps)) return false;
    }
    return true;
}

} // namespace animpro::math
