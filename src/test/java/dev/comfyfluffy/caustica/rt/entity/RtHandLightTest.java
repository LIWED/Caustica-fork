package dev.comfyfluffy.caustica.rt.entity;

import dev.comfyfluffy.caustica.rt.entity.RtHandLight.HandEmission;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RtHandLightTest {
    @Test
    void intensityScaleIsMonotonicWithZeroAndFullBounds() {
        assertEquals(0f, RtHandLight.intensityScale(5.0f, 0));
        assertEquals(0f, RtHandLight.intensityScale(0.0f, 15));
        assertEquals(2.75f, RtHandLight.intensityScale(5.0f, 15), 1.0e-5f);
        float prev = 0f;
        for (int level = 1; level <= 15; level++) {
            float cur = RtHandLight.intensityScale(5.0f, level);
            assertTrue(cur > prev, "Expected monotonic increase at light level " + level);
            prev = cur;
        }
    }

    @Test
    void maxRangeForLevelMatchesExpectedEndpoints() {
        assertEquals(0f, RtHandLight.maxRangeForLevel(0));
        assertEquals(22.0f, RtHandLight.maxRangeForLevel(15), 1.0e-5f);
        assertEquals(6.0f + 16.0f * (14.0f / 15.0f), RtHandLight.maxRangeForLevel(14), 1.0e-5f);
        assertEquals(6.0f + 16.0f * (7.0f / 15.0f), RtHandLight.maxRangeForLevel(7), 1.0e-5f);
    }

    @Test
    void combineHandsHandlesEmptySingleAndDualHands() {
        float[] sign = new float[1];
        assertEquals(HandEmission.NONE, RtHandLight.combineHands(HandEmission.NONE, HandEmission.NONE, 1f, sign));

        HandEmission main = HandEmission.of(2.0f, 1.0f, 0.5f, 20.0f);
        HandEmission off = HandEmission.of(0.5f, 1.0f, 2.0f, 22.0f);

        HandEmission mainOnly = RtHandLight.combineHands(main, HandEmission.NONE, 1f, sign);
        assertEquals(main, mainOnly);
        assertEquals(1f, sign[0], 1.0e-5f);

        HandEmission offOnly = RtHandLight.combineHands(HandEmission.NONE, off, 1f, sign);
        assertEquals(off, offOnly);
        assertEquals(-1f, sign[0], 1.0e-5f);

        HandEmission both = RtHandLight.combineHands(main, off, 1f, sign);
        assertEquals(2.5f, both.r(), 1.0e-5f);
        assertEquals(2.0f, both.g(), 1.0e-5f);
        assertEquals(2.5f, both.b(), 1.0e-5f);
        assertEquals(22.0f, both.maxRange(), 1.0e-5f);
        float expectedSign = (main.luminance() - off.luminance()) / (main.luminance() + off.luminance());
        assertEquals(expectedSign, sign[0], 1.0e-5f);
    }

    @Test
    void computeHandOffsetFollowsCameraBasisAndStaysInsidePlayerHalfWidth() {
        Matrix4f identity = new Matrix4f().identity();
        Vector3f fpRight = RtHandLight.computeHandOffset(identity, 1f, true, new Vector3f());
        assertEquals(0.16f, fpRight.x, 1.0e-5f);
        assertEquals(-0.12f, fpRight.y, 1.0e-5f);
        assertEquals(-0.18f, fpRight.z, 1.0e-5f);
        assertTrue(fpRight.length() < 0.30f, "First-person offset must remain inside 0.30m player half-width");

        // Rotate world by +90 deg around Y (world +X maps to view +Z, camera faces world +X).
        Matrix4f yaw90 = new Matrix4f().rotationY((float) (Math.PI * 0.5));
        Vector3f fpYaw = RtHandLight.computeHandOffset(yaw90, 1f, true, new Vector3f());
        assertEquals(0.18f, fpYaw.x, 1.0e-4f);
        assertEquals(-0.12f, fpYaw.y, 1.0e-4f);
        assertEquals(0.16f, fpYaw.z, 1.0e-4f);
        assertTrue(fpYaw.length() < 0.30f);

        Vector3f tp = RtHandLight.computeHandOffset(identity, 1f, false, new Vector3f(0f, 0f, -1f));
        assertEquals(0.22f, tp.x, 1.0e-5f);
        assertEquals(-0.24f, tp.y, 1.0e-5f);
        assertEquals(-0.22f, tp.z, 1.0e-5f);
    }
}
