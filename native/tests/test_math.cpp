#include <doctest/doctest.h>

#include "animpro/math/color.hpp"
#include "animpro/math/coord_convert.hpp"
#include "animpro/math/mat4.hpp"
#include "animpro/math/math_util.hpp"
#include "animpro/math/quat.hpp"
#include "animpro/math/ray_aabb.hpp"
#include "animpro/math/transform.hpp"
#include "animpro/math/vec.hpp"

#include <cmath>
#include <limits>

using namespace animpro::math;

TEST_CASE("vec_ops_and_nan_guards") {
    const float nan = std::numeric_limits<float>::quiet_NaN();
    const float inf = std::numeric_limits<float>::infinity();

    // Right-handed basis: +X x +Y = +Z
    const Vec3 z = Vec3::unitX().cross(Vec3::unitY());
    CHECK(z.approxEq(Vec3::unitZ()));
    CHECK(dot(Vec3::unitX(), Vec3::unitY()) == doctest::Approx(0.0f));

    // Zero-length and non-finite normalize fallback
    CHECK(Vec3::zero().normalized(Vec3::unitY()).approxEq(Vec3::unitY()));
    CHECK(Vec3{nan, 0.0f, 0.0f}.normalized(Vec3::unitY()).approxEq(Vec3::unitY()));
    CHECK_FALSE(Vec3{nan, 0.0f, 0.0f}.isFinite());
    CHECK_FALSE(Vec3{inf, 0.0f, 0.0f}.isFinite());
    CHECK_FALSE(Vec3{-inf, 0.0f, 0.0f}.isFinite());

    // Sign-preserving scale clamping
    bool clamped = false;
    CHECK(clampScale(0.0f, &clamped) == doctest::Approx(kMinScale));
    CHECK(clamped);
    CHECK(clampScale(-0.00001f, &clamped) == doctest::Approx(-kMinScale));
    CHECK(clamped);
    CHECK(clampScale(-2.5f, &clamped) == doctest::Approx(-2.5f));
    CHECK_FALSE(clamped);
    CHECK(clampScale(nan, &clamped) == doctest::Approx(1.0f));
    CHECK(clamped);
}

TEST_CASE("mat4_column_major_and_inverse") {
    const Mat4 t = Mat4::translation({3.0f, -4.0f, 5.0f});
    CHECK(t.m[12] == doctest::Approx(3.0f));
    CHECK(t.m[13] == doctest::Approx(-4.0f));
    CHECK(t.m[14] == doctest::Approx(5.0f));

    const Mat4 r = Mat4::rotation(Quat::fromEulerDegXYZ({15.0f, -35.0f, 60.0f}));
    const Mat4 s = Mat4::scale({2.0f, 0.5f, 3.0f});
    const Mat4 m = t * r * s;

    const Vec3 p{1.0f, 2.0f, -1.0f};
    CHECK(m.transformPoint(p).approxEq((t * (r * s)).transformPoint(p), 1e-4f));

    bool ok = false;
    const Mat4 inv = m.inverse(&ok);
    CHECK(ok);
    CHECK((m * inv).approxEq(Mat4::identity(), 1e-4f));

    const Mat4 singular = Mat4::scale({0.0f, 1.0f, 1.0f});
    (void)singular.inverse(&ok);
    CHECK_FALSE(ok);
}

TEST_CASE("quat_shortest_arc_slerp_and_euler") {
    const Quat q0 = Quat::fromAxisAngle(Vec3::unitY(), degToRad(10.0f));
    const Quat q1 = Quat::fromAxisAngle(Vec3::unitY(), degToRad(50.0f));
    const Quat negQ1{-q1.x, -q1.y, -q1.z, -q1.w};

    // slerp(q0, -q1, t) must match slerp(q0, q1, t) (shortest arc)
    for (int i = 0; i <= 10; ++i) {
        const float t = static_cast<float>(i) / 10.0f;
        const Quat a = Quat::slerp(q0, q1, t);
        const Quat b = Quat::slerp(q0, negQ1, t);
        CHECK(a.approxEq(b, 1e-4f));
        CHECK(a.isFinite());
    }

    // Near-identical nlerp fallback
    const Quat qNear = Quat::fromAxisAngle(Vec3::unitY(), degToRad(10.01f));
    const Quat mid = Quat::slerp(q0, qNear, 0.5f);
    CHECK(mid.isFinite());
    CHECK(mid.lengthSq() == doctest::Approx(1.0f));

    // Euler round-trip including gimbal pitch +/-90 deg
    const Vec3 euler{20.0f, -35.0f, 50.0f};
    const Quat qe = Quat::fromEulerDegXYZ(euler);
    const Vec3 roundTrip = qe.toEulerDegXYZ();
    CHECK(Quat::fromEulerDegXYZ(roundTrip).approxEq(qe, 1e-3f));

    const Quat gimbal = Quat::fromEulerDegXYZ({0.0f, 90.0f, 0.0f});
    CHECK(gimbal.toEulerDegXYZ().isFinite());
    CHECK(gimbal.toEulerDegXYZ().y == doctest::Approx(90.0f).epsilon(1e-2f));
}

TEST_CASE("ray_aabb_slab_intersection") {
    AABB box;
    CHECK_FALSE(box.isValid());
    box.expand({-1.0f, -1.0f, -1.0f});
    box.expand({1.0f, 1.0f, 1.0f});
    CHECK(box.isValid());
    CHECK(box.center().approxEq(Vec3::zero()));
    CHECK(box.extents().approxEq({2.0f, 2.0f, 2.0f}));

    float tMin = 0.0f, tMax = 0.0f;
    // Direct hit down -Z
    CHECK(box.intersects(Ray{{0.0f, 0.0f, 5.0f}, {0.0f, 0.0f, -1.0f}}, tMin, tMax));
    CHECK(tMin == doctest::Approx(4.0f));
    CHECK(tMax == doctest::Approx(6.0f));

    // Parallel miss
    CHECK_FALSE(box.intersects(Ray{{5.0f, 0.0f, 5.0f}, {0.0f, 0.0f, -1.0f}}, tMin, tMax));

    // Origin inside box
    CHECK(box.intersects(Ray{{0.0f, 0.0f, 0.0f}, {1.0f, 0.0f, 0.0f}}, tMin, tMax));
    CHECK(tMin == doctest::Approx(0.0f));
    CHECK(tMax == doctest::Approx(1.0f));

    // Empty box never intersects
    CHECK_FALSE(AABB::empty().intersects(Ray{{0, 0, 5}, {0, 0, -1}}, tMin, tMax));
}

TEST_CASE("transform_trs_compose_decompose_and_shear") {
    Transform tf{};
    tf.location = {1.5f, -2.0f, 3.25f};
    tf.rotation = Quat::fromEulerDegXYZ({10.0f, 40.0f, -25.0f});
    tf.scale = {2.0f, 3.0f, 0.5f};

    const DecomposeResult dr = decomposeMatrix(tf.toMatrix());
    CHECK_FALSE(dr.hadShear);
    CHECK_FALSE(dr.negativeScale);
    CHECK_FALSE(dr.singular);
    CHECK(dr.transform.location.approxEq(tf.location, 1e-4f));
    CHECK(dr.transform.scale.approxEq(tf.scale, 1e-4f));
    CHECK(dr.transform.rotation.approxEq(tf.rotation, 1e-3f));

    // Negative scale detection
    Transform neg = tf;
    neg.scale = {-2.0f, 1.0f, 1.0f};
    const DecomposeResult negRes = decomposeMatrix(neg.toMatrix());
    CHECK(negRes.negativeScale);
    CHECK_FALSE(negRes.singular);

    // Non-uniform scaled parent * rotated child produces shear
    const Mat4 parent = Mat4::scale({2.0f, 1.0f, 1.0f});
    const Mat4 child = Mat4::rotation(Quat::fromAxisAngle(Vec3::unitZ(), degToRad(45.0f)));
    const DecomposeResult shearRes = decomposeMatrix(parent * child);
    CHECK(shearRes.hadShear);

    // Singular matrix
    const DecomposeResult singRes = decomposeMatrix(Mat4::scale({0.0f, 1.0f, 1.0f}));
    CHECK(singRes.singular);
}

TEST_CASE("color_srgb_linear_and_aces") {
    const float nan = std::numeric_limits<float>::quiet_NaN();
    const float inf = std::numeric_limits<float>::infinity();

    for (int i = 0; i <= 20; ++i) {
        const float v = static_cast<float>(i) / 20.0f;
        CHECK(linearToSrgb(srgbToLinear(v)) == doctest::Approx(v).epsilon(1e-4f));
    }

    // ACES monotonicity & bounds
    float prev = -1.0f;
    for (float hdr : {0.0f, 0.1f, 0.5f, 1.0f, 2.0f, 5.0f, 20.0f}) {
        const Vec3 out = toneMapAcesFilmic({hdr, hdr, hdr});
        CHECK(out.x >= 0.0f);
        CHECK(out.x <= 1.0f);
        CHECK(out.x >= prev);
        prev = out.x;
    }

    // Negative/NaN/Inf safety
    const Vec3 safe = toneMapAcesFilmic({-1.0f, nan, inf});
    CHECK(safe.x == doctest::Approx(0.0f));
    CHECK(safe.y == doctest::Approx(0.0f));
    CHECK(safe.z == doctest::Approx(1.0f));

    const Vec3 lin = toneMapLinear({-0.5f, 0.4f, 3.0f});
    CHECK(lin.approxEq({0.0f, 0.4f, 1.0f}));
}

TEST_CASE("coord_convert_rx_minus_90") {
    CHECK(zUpToYUp({0.0f, 0.0f, 1.0f}).approxEq({0.0f, 1.0f, 0.0f}));
    CHECK(zUpToYUp({0.0f, 1.0f, 0.0f}).approxEq({0.0f, 0.0f, -1.0f}));
    CHECK(zUpToYUp({1.0f, 0.0f, 0.0f}).approxEq({1.0f, 0.0f, 0.0f}));

    const Vec3 v{2.5f, -3.0f, 7.25f};
    CHECK(yUpToZUp(zUpToYUp(v)).approxEq(v));
    CHECK(yUpToZUpMat4().transformPoint(zUpToYUpMat4().transformPoint(v)).approxEq(v, 1e-4f));

    const Quat q = Quat::fromEulerDegXYZ({15.0f, 30.0f, -45.0f});
    CHECK(yUpToZUp(zUpToYUp(q)).approxEq(q, 1e-4f));
}
