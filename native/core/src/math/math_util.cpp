#include "animpro/math/math_util.hpp"

#include <cmath>

namespace animpro::math {

float clampScale(float s, bool* wasClamped) noexcept {
    if (wasClamped) *wasClamped = false;
    if (!std::isfinite(s)) {
        if (wasClamped) *wasClamped = true;
        return 1.0f;
    }
    if (std::fabs(s) < kMinScale) {
        if (wasClamped) *wasClamped = true;
        return (s < 0.0f) ? -kMinScale : kMinScale;
    }
    return s;
}

} // namespace animpro::math
