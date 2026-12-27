package dev.comfyfluffy.caustica.rt.entity;

import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.Direction;

import static org.junit.jupiter.api.Assertions.*;

final class RtFirstPersonTest {
    @Test
    void onlySubmittedGeometrySuppressesRasterAndFrameBeginRevokesStaleSuccess() {
        RtFirstPersonState state = new RtFirstPersonState();
        state.beginFrame();
        state.prepared(true);
        assertFalse(state.rendered()); // CPU capture alone must not remove the visible hand
        state.submitted();
        assertTrue(state.rendered());
        state.beginFrame();
        assertFalse(state.rendered()); // menu, vanilla, failed recording and third person
        state.prepared(false);
        state.submitted();
        assertFalse(state.rendered());
    }

    @Test
    void hudPoseProjectsIdenticallyThroughWorldCameraWithDifferentFovAndViewBobbing() {
        for (float worldFov : new float[]{40, 70, 110}) for (float aspect : new float[]{1.7f,854f/480f,2560f/1440f,1f}) {
            Matrix4f base = new Matrix4f().perspective((float) Math.toRadians(worldFov), aspect, 500, .05f, true);
            Matrix4f world = new Matrix4f(base).translate(.02f, -.015f, 0).rotateZ(.03f).rotateX(.01f);
            Matrix4f view = new Matrix4f().rotateX(.5f).rotateY(-1.2f);
            Matrix4f compensation = RtFirstPersonProjection.captureTransform(world, base, view, 70, aspect);
            Matrix4f hud = new Matrix4f(base);
            float focal = 1f / (float) Math.tan(Math.toRadians(70) * .5);
            hud.m00(focal / aspect).m11(focal);
            Matrix4f raster = hud.mul(view);
            Matrix4f traced = new Matrix4f(world).mul(view).mul(compensation);
            for (Vector3f vertex : new Vector3f[]{new Vector3f(.4f, -.4f, -.8f),
                    new Vector3f(-.7f, -.2f, -1.3f), new Vector3f(.05f, .2f, -.6f)}) {
                Vector3f a = raster.transformProject(new Vector3f(vertex));
                Vector3f b = traced.transformProject(new Vector3f(vertex));
                assertEquals(a.x, b.x, 2e-5f);
                assertEquals(a.y, b.y, 2e-5f);
                assertEquals(a.z, b.z, 2e-5f);
            }
            assertEquals(1f, compensation.m33());
            assertEquals(0f, compensation.m03());
        }
    }

    @Test
    void worldInstancesRemainVisibleToPrimaryAndSecondaryButNeverHandOnlyTraversal() {
        RtAccel.Instance world = new RtAccel.Instance(new float[12], 0L, 0);
        assertNotEquals(0, world.mask() & 1);
        assertNotEquals(0, world.mask() & 2);
        assertEquals(0, world.mask() & RtFirstPerson.MASK);
        assertEquals(0, RtFirstPerson.MASK & 3);
    }

    @Test
    void rejectsInvalidProjectionInsteadOfSubmittingNonfiniteHandGeometry() {
        Matrix4f identity = new Matrix4f();
        assertThrows(IllegalArgumentException.class, () -> RtFirstPersonProjection.captureTransform(
                identity, identity, identity, Float.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> RtFirstPersonProjection.captureTransform(
                identity, identity, identity, 70, 0));
    }

    @Test
    void bakedItemCarriesStateEmissionWithoutChangingItsTextureMaterialOrGeometry() {
        var info = new BakedQuad.MaterialInfo(null, ChunkSectionLayer.SOLID, null, null, null, -1, null, 0);
        var quad = new BakedQuad(new Vector3f(0, 0, 0), new Vector3f(1, 0, 0),
                new Vector3f(1, 1, 0), new Vector3f(0, 1, 0),
                0L, 0L, 0L, 0L, Direction.SOUTH, info);
        RtEntityCapture reference = new RtEntityCapture(), held = new RtEntityCapture();
        reference.currentMaterialId = held.currentMaterialId = 123;
        reference.currentTexSlot = held.currentTexSlot = 7;
        reference.addBakedQuad(new Matrix4f(), quad, -1);
        held.addBakedQuad(new Matrix4f(), quad, -1, 1f);
        assertArrayEquals(reference.verts.toFloatArray(), held.verts.toFloatArray());
        assertArrayEquals(reference.uvList.toFloatArray(), held.uvList.toFloatArray());
        for (int triangle = 0; triangle < 2; triangle++) {
            int p = triangle * 12;
            assertEquals(1f, held.prim.getFloat(p + 3));
            assertEquals(0f, reference.prim.getFloat(p + 3));
            for (int lane = 0; lane < 12; lane++) if (lane != 3)
                assertEquals(Float.floatToRawIntBits(reference.prim.getFloat(p + lane)),
                        Float.floatToRawIntBits(held.prim.getFloat(p + lane)));
        }
    }
}
