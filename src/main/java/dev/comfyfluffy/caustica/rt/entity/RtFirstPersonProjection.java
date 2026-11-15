package dev.comfyfluffy.caustica.rt.entity;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Map vanilla's HUD model into the world camera without changing its screen-space pose. */
final class RtFirstPersonProjection {
    private RtFirstPersonProjection() {}

    static Matrix4f captureTransform(Matrix4fc worldProjection, Matrix4fc baseProjection,
                                     Matrix4fc view, float hudFov, float aspect) {
        if (!Float.isFinite(hudFov) || hudFov <= 0f || hudFov >= 180f
                || !Float.isFinite(aspect) || aspect <= 0f) {
            throw new IllegalArgumentException("Invalid first-person projection");
        }
        // Only HUD XY projection matters for visibility. Retain the WORLD depth lanes so
        // inv(Pworld) * Phud is affine and preserves true geometry / normal transforms.
        float focal = 1f / (float) Math.tan(Math.toRadians(hudFov) * .5);
        Matrix4f hud = new Matrix4f(baseProjection)
                .m00(Math.copySign(focal / aspect, baseProjection.m00()))
                .m11(Math.copySign(focal, baseProjection.m11()))
                .m22(worldProjection.m22()).m32(worldProjection.m32());
        Matrix4f result = new Matrix4f(view).invert()
                .mul(new Matrix4f(worldProjection).invert()).mul(hud).mul(view);
        if (!result.isFinite() || Math.abs(result.m03()) > 1e-4f
                || Math.abs(result.m13()) > 1e-4f || Math.abs(result.m23()) > 1e-4f
                || Math.abs(result.m33() - 1f) > 1e-4f) {
            throw new IllegalArgumentException("Non-affine first-person projection");
        }
        return result.m03(0f).m13(0f).m23(0f).m33(1f);
    }
}
