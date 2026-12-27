package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtHpWaterTest {
    @Test void sharedHeightsStayOnTheSameWorldVerticesAcrossRebases() {
        assertEquals(512 * 1024L, RtHpWater.HEIGHT_BYTES);
        assertEquals(0, RtHpWater.HEIGHT_SIZE % 16);
        for (double camera : new double[]{-29999990.25, -4096.001, -0.001, 0.5, 4095.99, 29999990.5}) {
            int base = (int)Math.floor(camera);
            for (int rebase : new int[]{base - 64, base, base + 128}) {
                assertEquals((int)Math.floor(2 * camera) - 128,
                        RtHpWater.heightOrigin(camera, rebase) + 2 * rebase);
            }
        }
    }

    @Test void hoveringOrSpectatingDoesNotKeepTheWaveGridAwake() {
        assertFalse(RtHpWater.touchesWaterSurface(101, 102.8, 100.89f, false));
        assertFalse(RtHpWater.touchesWaterSurface(100.5, 102.3, 100.89f, true));
        assertFalse(RtHpWater.touchesWaterSurface(96, 97.8, 100.89f, false));
        assertTrue(RtHpWater.touchesWaterSurface(100.5, 102.3, 100.89f, false));
    }

    @Test void quietSurfaceHasNoWaveOrPhotonWorkAndWakesWithTheFirstImpulse() {
        int wake = RtHpWater.wakeSteps(0, 2, 0, false, 1.28f);
        assertEquals(0, wake);
        assertFalse(RtHpWater.hasCausticDriver(false, wake, 0));
        assertTrue(RtHpWater.hasCausticDriver(true, wake, 0));
        assertTrue(RtHpWater.hasCausticDriver(false, wake, .5f));
        wake = RtHpWater.wakeSteps(wake, 1, 1, false, 1.28f);
        assertTrue(RtHpWater.hasCausticDriver(false, wake, 0));
        assertEquals(wake, RtHpWater.wakeSteps(wake, 0, 0, false, 1));
        assertEquals(0, RtHpWater.wakeSteps(wake, 1, 1, true, 1));
        assertEquals(0, RtHpWater.wakeSteps(wake, 1, 1, false, 0));
        for (int i = 0; i < RtHpWater.WAKE_STEPS; ++i)
            wake = RtHpWater.wakeSteps(wake, 1, 0, false, 1);
        assertEquals(0, wake);
    }

    @Test
    void waveEquationCflNumberStaysStrictlyBelow2DStabilityCeiling() {
        float c2dt2 = RtHpWater.cflSquared(
                RtHpWater.WAVE_SPEED_MPS, RtHpWater.WAVE_FIXED_DT, RtHpWater.WAVE_TEXEL_SIZE);
        assertTrue(c2dt2 > 0.01f, "Wave speed must produce active propagation");
        // 2D explicit leapfrog wave PDE requires (c * dt / dx)^2 < 0.5 (with safety margin <= 0.25).
        assertTrue(c2dt2 < 0.25f, "CFL^2=" + c2dt2 + " must stay well within 2D stability limit");
    }

    @Test
    void causticMipBufferLayoutMatchesShaderOffsets() {
        int mip0 = RtHpWater.ATLAS_WIDTH * RtHpWater.ATLAS_HEIGHT;
        int mip1 = (RtHpWater.ATLAS_WIDTH >> 1) * (RtHpWater.ATLAS_HEIGHT >> 1);
        int mip2 = (RtHpWater.ATLAS_WIDTH >> 2) * (RtHpWater.ATLAS_HEIGHT >> 2);
        int mip3 = (RtHpWater.ATLAS_WIDTH >> 3) * (RtHpWater.ATLAS_HEIGHT >> 3);
        assertEquals(2097152, mip0);
        assertEquals(2621440, mip0 + mip1);
        assertEquals(2752512, mip0 + mip1 + mip2);
        assertEquals(RtHpWater.MIP_TOTAL_ELEMENTS, mip0 + mip1 + mip2 + mip3);
    }

    @Test
    void sunBasisIsOrthonormalAcrossSlantedAndZenithSunAngles() {
        double[][] sunDirs = {
                {0.45, 0.72, -0.52},
                {0.0, 1.0, 0.0},
                {-0.95, 0.20, 0.24}
        };
        for (double[] d : sunDirs) {
            RtHpWater.SunBasis b = RtHpWater.computeSunBasis(
                    d[0], d[1], d[2], 123.4, 65.2, -456.7, 120, 64, -460,
                    RtHpWater.CASCADE0_HALF_EXTENT, RtHpWater.CASCADE1_HALF_EXTENT, RtHpWater.CASCADE_RES);
            assertEquals(1.0f, len(b.rightX(), b.rightY(), b.rightZ()), 1e-5f);
            assertEquals(1.0f, len(b.upX(), b.upY(), b.upZ()), 1e-5f);
            assertEquals(1.0f, len(b.dirX(), b.dirY(), b.dirZ()), 1e-5f);
            assertEquals(0.0f, dot(b.rightX(), b.rightY(), b.rightZ(), b.upX(), b.upY(), b.upZ()), 1e-5f);
            assertEquals(0.0f, dot(b.rightX(), b.rightY(), b.rightZ(), b.dirX(), b.dirY(), b.dirZ()), 1e-5f);
            assertEquals(0.0f, dot(b.upX(), b.upY(), b.upZ(), b.dirX(), b.dirY(), b.dirZ()), 1e-5f);
        }
    }

    @Test
    void cascadeAnchorsSnapToTexelGridAndStayInvariantUnderSubTexelCameraMotion() {
        RtHpWater.SunBasis a = RtHpWater.computeSunBasis(
                0.5, 0.8, 0.3, 100.001, 64.0, 200.001, 100, 64, 200,
                RtHpWater.CASCADE0_HALF_EXTENT, RtHpWater.CASCADE1_HALF_EXTENT, RtHpWater.CASCADE_RES);
        RtHpWater.SunBasis b = RtHpWater.computeSunBasis(
                0.5, 0.8, 0.3, 100.005, 64.0, 200.005, 100, 64, 200,
                RtHpWater.CASCADE0_HALF_EXTENT, RtHpWater.CASCADE1_HALF_EXTENT, RtHpWater.CASCADE_RES);
        // Sub-texel camera movement along right/up must keep the transverse projection identical.
        float du = (b.c0X() - a.c0X()) * a.rightX()
                + (b.c0Y() - a.c0Y()) * a.rightY()
                + (b.c0Z() - a.c0Z()) * a.rightZ();
        float dv = (b.c0X() - a.c0X()) * a.upX()
                + (b.c0Y() - a.c0Y()) * a.upY()
                + (b.c0Z() - a.c0Z()) * a.upZ();
        assertEquals(0.0f, du, 1e-5f);
        assertEquals(0.0f, dv, 1e-5f);
    }

    @Test
    void horizontalFlightWaveRingStaysWorldLockedAndEnergyStable() {
        // Simulate 120 frames of continuous horizontal flight across varying 1- and 2-substep frames.
        final int n = 64;
        float[][] ring = new float[3][n];
        int[] origin = new int[]{0, 0, 0};
        int curr = 0, prev = 1, next = 2;
        // Seed a smooth Gaussian ripple at world index 32 in both curr and prev.
        for (int i = 0; i < n; i++) {
            float d = i - 32.0f;
            float h = (float) (0.04 * Math.exp(-d * d / 8.0));
            ring[curr][i] = h;
            ring[prev][i] = h;
        }
        float c2dt2 = RtHpWater.cflSquared(
                RtHpWater.WAVE_SPEED_MPS, RtHpWater.WAVE_FIXED_DT, RtHpWater.WAVE_TEXEL_SIZE);
        float maxEver = 0.04f;
        int simOrigin = 0;
        for (int frame = 1; frame <= 120; frame++) {
            simOrigin += (frame % 3 == 0) ? 2 : 1; // horizontal flight shifting 1-2 texels/frame
            int substeps = (frame % 2 == 0) ? 2 : 1;
            for (int s = 0; s < substeps; s++) {
                int[] shifts = RtHpWater.planSubstepShifts(
                        simOrigin, 0, origin[curr], 0, origin[prev], 0);
                int currShift = shifts[0];
                int prevShift = shifts[2];
                // Verify world coordinate invariance: origin[curr] + (i + currShift) == simOrigin + i
                assertEquals(simOrigin, origin[curr] + currShift);
                assertEquals(simOrigin, origin[prev] + prevShift);
                for (int i = 0; i < n; i++) {
                    int sc = i + currShift;
                    int sp = i + prevShift;
                    boolean cIn = sc >= 0 && sc < n;
                    boolean pIn = sp >= 0 && sp < n;
                    float uc = cIn ? ring[curr][sc] : 0.0f;
                    float up = (cIn && pIn) ? ring[prev][sp] : uc;
                    float ul = (i > 0 && sc - 1 >= 0 && sc - 1 < n) ? ring[curr][sc - 1] : uc;
                    float ur = (i + 1 < n && sc + 1 >= 0 && sc + 1 < n) ? ring[curr][sc + 1] : uc;
                    float lap = ul + ur - 2.0f * uc;
                    float un = uc + (uc - up) * (1.0f - RtHpWater.WAVE_DAMPING) + c2dt2 * lap;
                    ring[next][i] = un;
                    maxEver = Math.max(maxEver, Math.abs(un));
                }
                origin[next] = simOrigin;
                int oldP = prev;
                prev = curr;
                curr = next;
                next = oldP;
            }
        }
        assertTrue(maxEver <= 0.06f, "Wave energy must never amplify during horizontal flight, peak=" + maxEver);
    }

    @Test
    void shorelineDistanceFieldAndHalf2PackingPreserveExactSubBlockDistances() {
        final int res = 16;
        float[] waterY = new float[res * res];
        float[] dist = new float[res * res];
        java.util.Arrays.fill(waterY, 62.875f);
        // Mark x == 0 as dry beach shoreline and (8, 8) as an isolated dock pillar.
        for (int z = 0; z < res; z++) {
            waterY[z * res] = RtHpWater.DRY_SENTINEL;
        }
        waterY[8 * res + 8] = RtHpWater.DRY_SENTINEL;

        RtHpWater.computeShoreDistanceField(waterY, dist, res, 0.25f);
        assertEquals(0.0f, dist[4 * res], 1e-5f);
        assertEquals(0.25f, dist[4 * res + 1], 1e-5f);
        assertEquals(0.50f, dist[4 * res + 2], 1e-5f);
        assertEquals(0.0f, dist[8 * res + 8], 1e-5f);
        assertEquals(0.25f, dist[8 * res + 9], 1e-5f);
        assertEquals(0.25f * (float) Math.sqrt(2.0), dist[9 * res + 9], 1e-4f);

        int packedWater = RtHpWater.packHalf2(62.875f, 0.75f);
        assertEquals(62.875f, Float.float16ToFloat((short) (packedWater & 0xFFFF)), 0.1f);
        assertEquals(0.75f, Float.float16ToFloat((short) (packedWater >>> 16)), 1e-3f);
        int packedDry = RtHpWater.packHalf2(RtHpWater.DRY_SENTINEL, 0.0f);
        assertTrue(Float.float16ToFloat((short) (packedDry & 0xFFFF)) < -10000.0f);

        // High-altitude untracked all-dry box must emit maxDist (16.0), never 0.0 (prevents giant white sky square).
        java.util.Arrays.fill(waterY, RtHpWater.DRY_SENTINEL);
        RtHpWater.computeShoreDistanceField(waterY, dist, res, 0.25f);
        for (float d : dist) {
            assertEquals(16.0f, d, 1e-5f);
        }
    }

    @Test
    void drySceneCausticGatingWarmsUpShutsDownCleanlyAndWakesImmediatelyOnWater() {
        // 1. World load / teleport warmup keeps photon caustics running for CAUSTIC_WARMUP_FRAMES.
        int grace = 0;
        int warmup = 0;
        RtHpWater.CausticGateResult r = RtHpWater.evaluateCausticGating(
                true, false, false, true, grace, warmup);
        assertTrue(r.runPhotonCaustics());
        assertFalse(r.useAnalyticFallback());
        assertEquals(RtHpWater.CAUSTIC_WARMUP_FRAMES, r.nextWarmupFrames());

        grace = r.nextGraceFrames();
        warmup = r.nextWarmupFrames();
        for (int i = 0; i < RtHpWater.CAUSTIC_WARMUP_FRAMES - 1; i++) {
            r = RtHpWater.evaluateCausticGating(true, false, false, false, grace, warmup);
            assertTrue(r.runPhotonCaustics(), "Warmup frame " + i + " should still run photon caustics");
            grace = r.nextGraceFrames();
            warmup = r.nextWarmupFrames();
        }

        // 2. Once warmup expires on a dry scene, photon caustics gate OFF and analytic fallback enables.
        r = RtHpWater.evaluateCausticGating(true, false, false, false, grace, warmup);
        assertFalse(r.runPhotonCaustics());
        assertTrue(r.useAnalyticFallback());
        assertEquals(0, r.nextGraceFrames());
        assertEquals(0, r.nextWarmupFrames());

        // 3. GPU optical water visibility immediately wakes photon caustics and arms grace hysteresis.
        r = RtHpWater.evaluateCausticGating(true, false, true, false, 0, 0);
        assertTrue(r.runPhotonCaustics());
        assertFalse(r.useAnalyticFallback());
        assertEquals(RtHpWater.WATER_SEEN_GRACE_FRAMES, r.nextGraceFrames());

        // 4. Briefly looking away does not oscillate; stays warm throughout grace window, then shuts down.
        grace = r.nextGraceFrames();
        for (int i = 0; i < RtHpWater.WATER_SEEN_GRACE_FRAMES - 1; i++) {
            r = RtHpWater.evaluateCausticGating(true, false, false, false, grace, 0);
            assertTrue(r.runPhotonCaustics(), "Grace frame " + i + " must stay warm");
            grace = r.nextGraceFrames();
        }
        r = RtHpWater.evaluateCausticGating(true, false, false, false, grace, 0);
        assertFalse(r.runPhotonCaustics());
        assertTrue(r.useAnalyticFallback());

        // 5. Submerging wakes photon caustics with 0-frame CPU latency even when GPU flag is still false.
        r = RtHpWater.evaluateCausticGating(true, true, false, false, 0, 0);
        assertTrue(r.runPhotonCaustics());
        assertFalse(r.useAnalyticFallback());

        // 6. Nighttime / caustic slider == 0 disables both photon caustics and fallback.
        r = RtHpWater.evaluateCausticGating(false, true, true, true, 0, 0);
        assertFalse(r.runPhotonCaustics());
        assertFalse(r.useAnalyticFallback());

        // 7. Pixel-count threshold ignores stray distant water slivers (< 48 px) and wakes on real pools (>= 48 px).
        assertFalse(RtHpWater.isCausticVisibilityTriggered(0));
        assertFalse(RtHpWater.isCausticVisibilityTriggered(RtHpWater.CAUSTIC_VIS_PIXEL_THRESHOLD - 1));
        assertTrue(RtHpWater.isCausticVisibilityTriggered(RtHpWater.CAUSTIC_VIS_PIXEL_THRESHOLD));
        assertTrue(RtHpWater.isCausticVisibilityTriggered(256));
    }

    private static float len(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static float dot(float ax, float ay, float az, float bx, float by, float bz) {
        return ax * bx + ay * by + az * bz;
    }
}
