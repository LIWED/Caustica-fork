package dev.comfyfluffy.caustica.rt.entity;

import dev.comfyfluffy.caustica.rt.entity.RtHandLight.DroppedCandidate;
import dev.comfyfluffy.caustica.rt.entity.RtHandLight.DroppedLights;
import dev.comfyfluffy.caustica.rt.entity.RtHandLight.HandEmission;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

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

    @Test
    void droppedStackScaleGrowsGentlyAndCapsAtOnePointSix() {
        assertEquals(1.0f, RtHandLight.droppedStackScale(1), 1.0e-5f);
        assertEquals(1.2f, RtHandLight.droppedStackScale(4), 1.0e-5f);
        assertEquals(1.4f, RtHandLight.droppedStackScale(16), 1.0e-5f);
        assertEquals(1.6f, RtHandLight.droppedStackScale(64), 1.0e-5f);
        assertEquals(1.6f, RtHandLight.droppedStackScale(128), 1.0e-5f);
    }

    @Test
    void buildDroppedLightsClustersCoLocatedItemsAndCapsLuminance() {
        List<DroppedCandidate> pile = List.of(
                DroppedCandidate.of(10.0, 64.22, -5.0, 2.0f, 1.6f, 0.8f, 18.7f, 0.10f),
                DroppedCandidate.of(10.2, 64.22, -5.0, 2.0f, 1.6f, 0.8f, 18.7f, 0.10f),
                DroppedCandidate.of(10.1, 64.22, -4.9, 2.0f, 1.6f, 0.8f, 18.7f, 0.10f),
                DroppedCandidate.of(10.1, 64.22, -5.1, 2.0f, 1.6f, 0.8f, 18.7f, 0.10f)
        );
        DroppedLights result = RtHandLight.buildDroppedLights(pile, 10.0, 65.0, -5.0, 8, 64, -8);
        assertEquals(1, result.count());
        assertEquals(1, result.lights().length);
        var light = result.lights()[0];
        assertEquals(2.1f, light.posRange().x(), 1.0e-3f);
        assertEquals(0.22f, light.posRange().y(), 1.0e-3f);
        assertEquals(3.0f, light.posRange().z(), 1.0e-3f);
        assertEquals(18.7f, light.posRange().w(), 1.0e-4f);
        float singleLum = RtHandLight.luminanceOf(2.0f, 1.6f, 0.8f);
        float mergedLum = RtHandLight.luminanceOf(
                light.colorRadius().x(), light.colorRadius().y(), light.colorRadius().z());
        assertEquals(singleLum * RtHandLight.DROPPED_CLUSTER_LUM_CAP_RATIO, mergedLum, 1.0e-3f);
        assertTrue(light.colorRadius().w() > 0.10f && light.colorRadius().w() <= RtHandLight.DROPPED_MAX_CLUSTER_RADIUS);
    }

    @Test
    void buildDroppedLightsSortsByImportanceAndCapsAtCapacity() {
        List<DroppedCandidate> scattered = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            double dist = 1.0 + i * 2.0;
            scattered.add(DroppedCandidate.of(dist, 64.22, 0.0, 2.0f, 2.0f, 2.0f, 18.0f, 0.10f));
        }
        DroppedLights result = RtHandLight.buildDroppedLights(scattered, 0.0, 64.22, 0.0, 0, 64, 0);
        assertEquals(WorldPushData.DYNAMIC_LIGHTS_CAPACITY, result.count());
        assertEquals(WorldPushData.DYNAMIC_LIGHTS_CAPACITY, result.lights().length);
        // Closest items must come first.
        for (int i = 0; i < result.count(); i++) {
            assertEquals(1.0f + i * 2.0f, result.lights()[i].posRange().x(), 1.0e-4f);
        }
    }
}
