package dev.comfyfluffy.caustica.compat.dh;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DhLodOpaqueBoundsTest {
    // Matches DH 3.3.2 LodQuadBuilder.DIRECTION_VERTEX_IBO_QUAD[face][corner][u, v].
    private static final int[][][] DIR_CORNERS = {
            {{1, 0}, {1, 1}, {0, 1}, {0, 0}}, // 0 DOWN (-Y)
            {{0, 0}, {0, 1}, {1, 1}, {1, 0}}, // 1 UP   (+Y)
            {{0, 0}, {0, 1}, {1, 1}, {1, 0}}, // 2 NORTH (-Z)
            {{1, 0}, {1, 1}, {0, 1}, {0, 0}}, // 3 SOUTH (+Z)
            {{0, 0}, {1, 0}, {1, 1}, {0, 1}}, // 4 WEST (-X)
            {{0, 1}, {1, 1}, {1, 0}, {0, 0}}  // 5 EAST (+X)
    };
    private static final int[][] DIR_NORMALS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };
    private static final int[] TRI_INDICES = {0, 1, 2, 2, 3, 0};

    private record QuadSpec(int dir, int x, int y, int z, int w, int h, int irisNormalOverride) {}

    private static ByteBuffer buildDhBuffer(List<QuadSpec> quads) {
        ByteBuffer buf = ByteBuffer.allocateDirect(quads.size() * 64).order(ByteOrder.nativeOrder());
        for (QuadSpec q : quads) {
            int[][] corners = DIR_CORNERS[q.dir];
            for (int c = 0; c < 4; c++) {
                int cu = corners[c][0];
                int cv = corners[c][1];
                int vx, vy, vz, mx, my, mz;
                switch (q.dir >> 1) {
                    case 0 -> { // Y axis
                        vx = q.x + (cu == 1 ? q.w : 0);
                        vy = q.y;
                        vz = q.z + (cv == 1 ? q.h : 0);
                        mx = cu == 1 ? 1 : -1;
                        my = 0;
                        mz = cv == 1 ? 1 : -1;
                    }
                    case 1 -> { // Z axis
                        vx = q.x + (cu == 1 ? q.w : 0);
                        vy = q.y + (cv == 1 ? q.h : 0);
                        vz = q.z;
                        mx = cu == 1 ? 1 : -1;
                        my = cv == 1 ? 1 : -1;
                        mz = 0;
                    }
                    default -> { // X axis
                        vx = q.x;
                        vy = q.y + (cv == 1 ? q.h : 0);
                        vz = q.z + (cu == 1 ? q.w : 0);
                        mx = 0;
                        my = cv == 1 ? 1 : -1;
                        mz = cu == 1 ? 1 : -1;
                    }
                }
                int microByte = (mx > 0 ? 1 : mx < 0 ? 3 : 0)
                        | ((my > 0 ? 1 : my < 0 ? 3 : 0) << 2)
                        | ((mz > 0 ? 1 : mz < 0 ? 3 : 0) << 4);
                short meta = (short) ((0xFF) | ((microByte & 0xFF) << 8));
                buf.putShort((short) vx);
                buf.putShort((short) vy);
                buf.putShort((short) vz);
                buf.putShort(meta);
                buf.putInt(0xFFFFFFFF);
                buf.put((byte) 1); // irisMaterial
                buf.put((byte) q.irisNormalOverride);
                buf.putShort((short) 0);
            }
        }
        buf.flip();
        return buf;
    }

    @Test
    void exhaustiveCameraAndProjectionChecksNeverCullAnyFrontFacingTriangle() {
        List<QuadSpec> quads = new ArrayList<>();
        // Build multi-layer quads across all 6 DH directions inside [16..80, 32..140, 20..90].
        for (int i = 0; i < 4; i++) {
            quads.add(new QuadSpec(0, 16 + i * 8, 40 + i * 10, 20 + i * 6, 8, 12, 0)); // DOWN
        }
        for (int i = 0; i < 5; i++) {
            quads.add(new QuadSpec(1, 16 + i * 8, 45 + i * 12, 20 + i * 6, 10, 8, 1)); // UP
        }
        for (int i = 0; i < 4; i++) {
            quads.add(new QuadSpec(2, 18 + i * 6, 40 + i * 5, 24 + i * 11, 9, 10, 2)); // NORTH
        }
        for (int i = 0; i < 4; i++) {
            quads.add(new QuadSpec(3, 18 + i * 6, 40 + i * 5, 28 + i * 12, 9, 10, 3)); // SOUTH
        }
        for (int i = 0; i < 4; i++) {
            quads.add(new QuadSpec(4, 20 + i * 10, 42 + i * 4, 22 + i * 5, 11, 7, 4)); // WEST
        }
        for (int i = 0; i < 4; i++) {
            quads.add(new QuadSpec(5, 25 + i * 11, 42 + i * 4, 22 + i * 5, 11, 7, 5)); // EAST
        }

        ByteBuffer buf = buildDhBuffer(quads);
        var bounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(buf);
        assertTrue(bounds.safe());
        assertEquals(quads.size(), bounds.quadCount());
        assertEquals(6, bounds.segments().length);

        int minX = 1024, minY = -64, minZ = -2048;
        double[][] cameras = {
                {1070, 50, -2000},   // inside slab on all axes
                {1070, -24.1, -2000},// right at UP minPlane boundary (minY+45 = -19 -> wait inside/above)
                {1070, -19.2, -2000},// within 0.5 margin below UP -> must NOT cull UP
                {1070, -25.0, -2000},// well below UP (-19 - 0.5) -> UP culled, DOWN visible
                {1070, 200.0, -2000},// well above DOWN -> DOWN culled, UP visible
                {1000, -100, -2100}, // far below/west/north
                {1200, 300, -1800},  // far above/east/south
                {1055, 6.2, -1990},  // right near DOWN maxPlane (minY+70 = 6)
                {1044.1, 20, -2024.1}
        };

        int frontTrianglesChecked = 0;
        for (double[] cam : cameras) {
            var eval = DhLodOpaqueBounds.evaluateBuffer(bounds, minX, minY, minZ, cam[0], cam[1], cam[2]);
            assertFalse(eval.unsafeFallback());

            // Check every culled segment against vertex-shader-exact world + projected positions.
            Matrix4f projView = new Matrix4f()
                    .perspective((float) Math.toRadians(90.0), 16f / 9f, 1.0f, 4096f)
                    .lookAt(0f, 0f, 0f,
                            (float) (minX + 50 - cam[0]), (float) (minY + 60 - cam[1]), (float) (minZ + 50 - cam[2]),
                            0f, 1f, 0f);

            for (var seg : bounds.segments()) {
                boolean segBack = DhLodOpaqueBounds.isSegmentBackFacing(seg, minX, minY, minZ, cam[0], cam[1], cam[2]);
                boolean inKeptRange = !eval.drawSkipped()
                        && seg.endQuad() > eval.keepStartQuad()
                        && seg.startQuad() < eval.keepEndQuad();
                if (!segBack) {
                    assertTrue(inKeptRange, "Visible segment trimmed from single draw!");
                }
                for (int q = seg.startQuad(); q < seg.endQuad(); q++) {
                    QuadSpec spec = quads.get(q);
                    int o0 = q * 64;
                    float[][] worldVerts = new float[4][3];
                    Vector4f[] clip = new Vector4f[4];
                    for (int v = 0; v < 4; v++) {
                        int o = o0 + v * 16;
                        int vx = Short.toUnsignedInt(buf.getShort(o));
                        int vy = Short.toUnsignedInt(buf.getShort(o + 2));
                        int vz = Short.toUnsignedInt(buf.getShort(o + 4));
                        int meta = Short.toUnsignedInt(buf.getShort(o + 6));
                        int micro = (meta & 0xFF00) >> 8;
                        float mx = (micro & 1) != 0 ? ((micro & 2) != 0 ? -0.01f : 0.01f) : 0f;
                        float mz = (micro & 16) != 0 ? ((micro & 32) != 0 ? -0.01f : 0.01f) : 0f;
                        // Match vert.vsh float32 arithmetic exactly.
                        float wx = vx + ((float) minX - (float) cam[0]) + mx;
                        float wy = vy + ((float) minY - (float) cam[1]);
                        float wz = vz + ((float) minZ - (float) cam[2]) + mz;
                        worldVerts[v] = new float[]{wx, wy, wz};
                        clip[v] = new Vector4f(wx, wy, wz, 1.0f).mul(projView);
                    }
                    int[] n = DIR_NORMALS[spec.dir];
                    for (int t = 0; t < 2; t++) {
                        int i0 = TRI_INDICES[t * 3];
                        int i1 = TRI_INDICES[t * 3 + 1];
                        int i2 = TRI_INDICES[t * 3 + 2];
                        float[] p0 = worldVerts[i0];
                        float ndot = -(p0[0] * n[0] + p0[1] * n[1] + p0[2] * n[2]);
                        if (ndot > 0f) frontTrianglesChecked++;
                        if (segBack) {
                            assertTrue(ndot <= 0f, "Culled segment had front-facing triangle! dir=" + spec.dir + " ndot=" + ndot);
                            assertFalse(inKeptRange && seg == bounds.segments()[0]);
                        }
                        if (clip[i0].w > 0 && clip[i1].w > 0 && clip[i2].w > 0 && ndot > 0.05f) {
                            float x0 = clip[i0].x / clip[i0].w, y0 = clip[i0].y / clip[i0].w;
                            float x1 = clip[i1].x / clip[i1].w, y1 = clip[i1].y / clip[i1].w;
                            float x2 = clip[i2].x / clip[i2].w, y2 = clip[i2].y / clip[i2].w;
                            float area2 = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
                            assertTrue(area2 > 0f, "Projected front triangle should keep GL CCW (>0) area");
                        }
                    }
                }
            }
        }
        assertTrue(frontTrianglesChecked > 100);
    }

    @Test
    void rejectsHasErrorOverwrittenNormalsNonMonotonicDirsAndCorruptLengths() {
        // Case 1: UP quad whose irisNormal was overwritten to 0 (DOWN) by BufferQuad.hasError.
        ByteBuffer fakeDownFromUp = buildDhBuffer(List.of(new QuadSpec(1, 10, 50, 10, 4, 4, 0)));
        assertFalse(DhLodOpaqueBounds.analyzeOpaqueBuffer(fakeDownFromUp).safe());

        // Case 2: Wall quad overwritten to 0 (non-constant Y) even if at index 0.
        ByteBuffer wallLabeledDown = buildDhBuffer(List.of(new QuadSpec(2, 10, 50, 10, 4, 4, 0)));
        assertFalse(DhLodOpaqueBounds.analyzeOpaqueBuffer(wallLabeledDown).safe());

        // Case 3: Non-monotonic direction order (UP followed by DOWN).
        ByteBuffer nonMonotonic = buildDhBuffer(List.of(
                new QuadSpec(1, 10, 50, 10, 4, 4, 1),
                new QuadSpec(0, 10, 40, 10, 4, 4, 0)));
        assertFalse(DhLodOpaqueBounds.analyzeOpaqueBuffer(nonMonotonic).safe());

        // Case 4: Partial quad byte length.
        ByteBuffer partial = ByteBuffer.allocateDirect(80);
        assertFalse(DhLodOpaqueBounds.analyzeOpaqueBuffer(partial).safe());

        // Case 5: Empty 0-byte buffer is safely skippable.
        var emptyBounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(ByteBuffer.allocateDirect(0));
        assertTrue(emptyBounds.safe());
        var emptyEval = DhLodOpaqueBounds.evaluateBuffer(emptyBounds, 0, 0, 0, 0, 0, 0);
        assertTrue(emptyEval.drawSkipped());
    }

    @Test
    void separatesHeadTailTrimFromInteriorBackFacingSegments() {
        // Segments: DOWN (2 quads), UP (3 quads), WEST (2 quads), EAST (1 quad).
        // Put camera above DOWN and WEST of WEST & EAST, below nothing:
        // Wait: if camY=200 (> DOWN & UP), camX=200 (> WEST, > EAST):
        //   DOWN(0): maxPlane=40, camY=200 -> BACK (head trimmed!)
        //   UP(1): minPlane=50, camY=200 -> VISIBLE
        //   WEST(4): maxPlane=30, camX=200 -> BACK (interior! between UP and... wait if EAST invisible too, tail trimmed!)
        //   Let's make EAST(5) visible (camX=200 > minPlane=10 -> EAST visible!) while WEST(4) at x=100 is back? No camX=200 > 100 means EAST at 100 sees cam at 200 (+X) -> VISIBLE!
        //   And WEST at 100 sees cam at 200 (> 100) -> BACK (facing -X)!
        ByteBuffer buf = buildDhBuffer(List.of(
                new QuadSpec(0, 0, 40, 0, 4, 4, 0),
                new QuadSpec(0, 4, 40, 0, 4, 4, 0),
                new QuadSpec(1, 0, 50, 0, 4, 4, 1),
                new QuadSpec(1, 4, 50, 0, 4, 4, 1),
                new QuadSpec(1, 8, 50, 0, 4, 4, 1),
                new QuadSpec(4, 100, 50, 0, 4, 4, 4),
                new QuadSpec(4, 100, 54, 0, 4, 4, 4),
                new QuadSpec(5, 100, 50, 0, 4, 4, 5)
        ));
        var bounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(buf);
        assertTrue(bounds.safe());
        var eval = DhLodOpaqueBounds.evaluateBuffer(bounds, 0, 0, 0, 200, 200, 0);
        assertEquals(8, eval.totalQuads());
        // Head DOWN (2 quads) trimmed; tail EAST (1 quad) visible; WEST (2 quads) is interior back-facing.
        assertEquals(2, eval.keepStartQuad());
        assertEquals(8, eval.keepEndQuad());
        assertEquals(2, eval.singleDrawTrimQuads());
        assertEquals(4, eval.allBackQuads());
        assertEquals(2, eval.visibleRunCount()); // UP run + EAST run split by back-facing WEST.
        assertFalse(eval.drawSkipped());
    }
}
