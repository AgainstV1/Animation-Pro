#pragma once

#include "animpro/math/quat.hpp"
#include "animpro/math/vec.hpp"

#include <array>

namespace animpro::math {

/*
 * Column-major 4x4 matrix matching OpenGL ES 3.0 and glTF 2.0.
 * Element index = col * 4 + row.
 * Translation lives at m[12], m[13], m[14].
 */
struct Mat4 {
    std::array<float, 16> m{
        1.0f, 0.0f, 0.0f, 0.0f,
        0.0f, 1.0f, 0.0f, 0.0f,
        0.0f, 0.0f, 1.0f, 0.0f,
        0.0f, 0.0f, 0.0f, 1.0f
    };

    constexpr Mat4() noexcept = default;
    constexpr explicit Mat4(const std::array<float, 16>& values) noexcept : m(values) {}

    static constexpr Mat4 identity() noexcept { return Mat4{}; }
    static Mat4 translation(const Vec3& t) noexcept;
    static Mat4 rotation(const Quat& q) noexcept;
    static Mat4 scale(const Vec3& s) noexcept;

    constexpr float at(int col, int row) const noexcept { return m[static_cast<std::size_t>(col * 4 + row)]; }
    constexpr float& at(int col, int row) noexcept { return m[static_cast<std::size_t>(col * 4 + row)]; }

    Vec3 col3(int col) const noexcept {
        const auto base = static_cast<std::size_t>(col * 4);
        return {m[base], m[base + 1], m[base + 2]};
    }

    Mat4 operator*(const Mat4& o) const noexcept;
    Vec4 operator*(const Vec4& v) const noexcept;

    Vec3 transformPoint(const Vec3& p) const noexcept;
    Vec3 transformDirection(const Vec3& d) const noexcept;

    Mat4 transposed() const noexcept;
    float determinant() const noexcept;
    float determinant3x3() const noexcept;
    Mat4 inverse(bool* ok = nullptr) const noexcept;

    bool isFinite() const noexcept;
    bool approxEq(const Mat4& o, float eps = 1e-4f) const noexcept;
};

} // namespace animpro::math
