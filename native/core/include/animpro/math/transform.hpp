#pragma once

#include "animpro/math/mat4.hpp"
#include "animpro/math/quat.hpp"
#include "animpro/math/vec.hpp"

namespace animpro::math {

struct Transform {
    Vec3 location{0.0f, 0.0f, 0.0f};
    Quat rotation{0.0f, 0.0f, 0.0f, 1.0f};
    Vec3 scale{1.0f, 1.0f, 1.0f};

    bool isFinite() const noexcept {
        return location.isFinite() && rotation.isFinite() && scale.isFinite();
    }

    Mat4 toMatrix() const noexcept;
};

struct DecomposeResult {
    Transform transform{};
    bool hadShear = false;
    bool negativeScale = false;
    bool singular = false;
};

DecomposeResult decomposeMatrix(const Mat4& mat) noexcept;

} // namespace animpro::math
