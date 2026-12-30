#pragma once

#include "animpro/math/vec.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace animpro::math {

struct Ray {
    Vec3 origin{};
    Vec3 direction{0.0f, 0.0f, -1.0f}; // Canonical camera/light forward is -Z
};

struct AABB {
    Vec3 min{
        std::numeric_limits<float>::infinity(),
        std::numeric_limits<float>::infinity(),
        std::numeric_limits<float>::infinity()
    };
    Vec3 max{
        -std::numeric_limits<float>::infinity(),
        -std::numeric_limits<float>::infinity(),
        -std::numeric_limits<float>::infinity()
    };

    static constexpr AABB empty() noexcept { return AABB{}; }

    bool isValid() const noexcept {
        return min.isFinite() && max.isFinite() &&
               min.x <= max.x && min.y <= max.y && min.z <= max.z;
    }

    void expand(const Vec3& p) noexcept {
        if (!p.isFinite()) return;
        min.x = std::min(min.x, p.x);
        min.y = std::min(min.y, p.y);
        min.z = std::min(min.z, p.z);
        max.x = std::max(max.x, p.x);
        max.y = std::max(max.y, p.y);
        max.z = std::max(max.z, p.z);
    }

    void merge(const AABB& other) noexcept {
        if (!other.isValid()) return;
        expand(other.min);
        expand(other.max);
    }

    Vec3 center() const noexcept {
        if (!isValid()) return Vec3::zero();
        return (min + max) * 0.5f;
    }

    Vec3 extents() const noexcept {
        if (!isValid()) return Vec3::zero();
        return max - min;
    }

    bool intersects(const Ray& ray, float& outTMin, float& outTMax) const noexcept {
        if (!isValid() || !ray.origin.isFinite() || !ray.direction.isFinite()) {
            return false;
        }
        float tMin = 0.0f;
        float tMax = std::numeric_limits<float>::infinity();

        const float orig[3] = {ray.origin.x, ray.origin.y, ray.origin.z};
        const float dir[3] = {ray.direction.x, ray.direction.y, ray.direction.z};
        const float bMin[3] = {min.x, min.y, min.z};
        const float bMax[3] = {max.x, max.y, max.z};

        for (int i = 0; i < 3; ++i) {
            if (std::fabs(dir[i]) <= kEpsilon) {
                if (orig[i] < bMin[i] || orig[i] > bMax[i]) {
                    return false;
                }
            } else {
                const float invD = 1.0f / dir[i];
                float t0 = (bMin[i] - orig[i]) * invD;
                float t1 = (bMax[i] - orig[i]) * invD;
                if (t0 > t1) std::swap(t0, t1);
                tMin = std::max(tMin, t0);
                tMax = std::min(tMax, t1);
                if (tMax < tMin) return false;
            }
        }

        outTMin = tMin;
        outTMax = tMax;
        return true;
    }
};

} // namespace animpro::math
