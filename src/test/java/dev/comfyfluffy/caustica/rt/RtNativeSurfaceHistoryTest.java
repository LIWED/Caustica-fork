package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtNativeSurfaceHistoryTest {
    private static FarTerrainSource.Frame frame(Matrix4f projection, Matrix4f view) {
        return new FarTerrainSource.Frame(null, null, null, null,
                projection, new Matrix4f(projection).invert(), view,
                new Matrix4f(projection).mul(view).invert(), 8, 16384, 0, 1428, 816, 1);
    }

    @Test void rotationAloneMustNotKeepResettingTemporalHistory() {
        Matrix4f projection = new Matrix4f().perspective(1.2f, 1428f / 816, 16384, 8, true);
        float previous = RtLodProjection.retainFar(RtNativeSurface.farLimit(frame(projection, new Matrix4f())), 10000);
        int resetFrames = 0;
        for (int i = 1; i <= 120; i++) {
            Matrix4f view = new Matrix4f().rotateX(i * .002f).rotateY(i * .007f);
            float requested = RtLodProjection.retainFar(RtNativeSurface.farLimit(frame(projection, view)), previous);
            // The active RtComposite call site requests RR/FG/DOF resets on every unequal far value.
            if (Float.compare(previous, requested) != 0) resetFrames++;
            previous = requested;
        }
        assertEquals(0, resetFrames, "camera rotation repeatedly resets RR/FG history");
    }

    @Test void stableRangeStillContainsEveryNativeCornerAndRetainsScreenRays() {
        float previous = 10000;
        for (float fov : new float[]{.8f, 1.2f, 1.7f, 1.0f}) {
            Matrix4f nativeProjection = new Matrix4f().perspective(fov, 2.2f, 32768, 8, true);
            Matrix4f view = new Matrix4f().rotateX(.6f).rotateY(1.2f).translate(80, -240, 30);
            FarTerrainSource.Frame source = frame(nativeProjection, view);
            float required = RtNativeSurface.farLimit(source);
            float selected = RtLodProjection.retainFar(required, previous);
            assertTrue(selected >= required);
            assertTrue(selected >= previous);
            Matrix4f ordinary = new Matrix4f().perspective(1.2f, 2.2f, 512, .05f, true);
            Matrix4f extended = new Matrix4f(ordinary);
            assertTrue(RtLodProjection.extend(extended, selected));
            for (int x : new int[]{-1, 1}) for (int y : new int[]{-1, 1}) {
                var point = source.inverseModelViewProjection().transformProject(new org.joml.Vector3f(x, y, 0));
                assertTrue(point.length() < selected);
            }
            assertEquals(ordinary.m00(), extended.m00());
            assertEquals(ordinary.m11(), extended.m11());
            previous = selected;
        }
    }

    @Test void actualGrowthChangesDepthRangeButSmallerRequestsDoNot() {
        float first = RtLodProjection.retainFar(10001, 10000);
        assertEquals(first, RtLodProjection.retainFar(Math.nextUp(10001f), first));
        assertEquals(first, RtLodProjection.retainFar(10000, first));
        float grown = RtLodProjection.retainFar(first + 100, first);
        assertTrue(grown >= first + 100);
        Matrix4f a = new Matrix4f().perspective(1.2f, 1.7f, 512, .05f, true);
        Matrix4f b = new Matrix4f(a);
        assertTrue(RtLodProjection.extend(a, first));
        assertTrue(RtLodProjection.extend(b, grown));
        assertNotEquals(a.m22(), b.m22());
        assertEquals(10000, RtLodProjection.retainFar(10000, 10000));
        for (float invalid : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertTrue(Float.isNaN(RtLodProjection.retainFar(invalid, first)));
        }
    }
}
