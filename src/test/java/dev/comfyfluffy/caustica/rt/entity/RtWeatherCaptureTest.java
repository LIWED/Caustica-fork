package dev.comfyfluffy.caustica.rt.entity;

import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class RtWeatherCaptureTest {
    @Test
    void aridRainDoesNotReplaceSnowOrChangeOrdinaryRain() {
        for (boolean enabled : new boolean[]{true, false}) {
            assertTrue(RtRainField.showRain(net.minecraft.world.level.biome.Biome.Precipitation.RAIN, enabled));
            assertFalse(RtRainField.showRain(net.minecraft.world.level.biome.Biome.Precipitation.SNOW, enabled));
            assertEquals(enabled, RtRainField.showRain(net.minecraft.world.level.biome.Biome.Precipitation.NONE, enabled));
        }
    }

    @Test
    void snapshotDefensivelyCopiesBothColumnKindsAndScalars() {
        WeatherRenderState state = new WeatherRenderState();
        state.intensity = 0.75f;
        state.radius = 12;
        state.rainColumns.add(new ColumnInstance(10, 20, 64, 72, 0.25f, 0.5f, 0x00F000A0));
        state.snowColumns.add(new ColumnInstance(-3, 4, 80, 86, 0.125f, 0.75f, 0x006000F0));

        RtWeatherSnapshot snapshot = RtWeatherSnapshot.capture(state, 99L);
        state.reset();

        assertEquals(0.75f, snapshot.intensity());
        assertEquals(12, snapshot.radius());
        assertEquals(99L, snapshot.frameId());
        assertEquals(new RtWeatherSnapshot.Column(10, 20, 64, 72, 0.25f, 0.5f, 0x00F000A0),
                snapshot.rainColumns().getFirst());
        assertEquals(new RtWeatherSnapshot.Column(-3, 4, 80, 86, 0.125f, 0.75f, 0x006000F0),
                snapshot.snowColumns().getFirst());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.rainColumns().add(snapshot.rainColumns().getFirst()));
    }

    @Test
    void nullAndEmptyWeatherAreSafe() {
        RtWeatherSnapshot nullSnapshot = RtWeatherSnapshot.capture(null, 7L);
        RtWeatherSnapshot emptySnapshot = RtWeatherSnapshot.capture(new WeatherRenderState(), 8L);

        assertTrue(nullSnapshot.isEmpty());
        assertTrue(emptySnapshot.isEmpty());
        assertEquals(7L, nullSnapshot.frameId());
        assertTrue(emptySnapshot.mesh(0, 0, 0, 0.0, 0.0).quads().isEmpty());
    }

    @Test
    void weatherMeshUsesParticlePrimaryMaskAndZeroFirstFrameMotion() {
        RtWeatherSnapshot snapshot = new RtWeatherSnapshot(
                List.of(new RtWeatherSnapshot.Column(1, 2, 3, 4, 0f, 0f, 0)),
                List.of(), 1f, 4, 1L);

        RtWeatherSnapshot.Mesh mesh = snapshot.mesh(0, 0, 0, 0.0, 0.0);

        assertEquals(RtEntities.PARTICLE_BIT, mesh.instanceBit());
        assertEquals(RtEntities.PARTICLE_MASK, mesh.visibilityMask());
        assertEquals(new RtWeatherSnapshot.Motion(0f, 0f, 0f), mesh.motion());
    }

    @Test
    void snowBendsInBothHorizontalDirectionsAndKeepsSegmentSeamsConnected() {
        RtWeatherSnapshot.Column column = new RtWeatherSnapshot.Column(17, -9, 64, 73, 0f, 0.4f, 0x00F000F0);
        RtWeatherSnapshot snapshot = new RtWeatherSnapshot(List.of(), List.of(column), 1f, 12, 3L, 2.5f);

        RtWeatherSnapshot.Mesh mesh = snapshot.mesh(0, 0, 0, 17.5, -8.5, 2.48f);
        assertEquals(6, mesh.quads().size()); // three paired segments
        RtWeatherSnapshot.Vertex first = mesh.quads().get(0).vertices().getFirst();
        RtWeatherSnapshot.Vertex middle = mesh.quads().get(2).vertices().getFirst();
        RtWeatherSnapshot.Vertex last = mesh.quads().get(4).vertices().getFirst();
        assertEquals(mesh.quads().get(0).vertices().get(1), middle);
        assertEquals(mesh.quads().get(2).vertices().get(1), last);
        assertNotEquals(middle.x() - first.x(), last.x() - middle.x(), 1.0e-4f);
        assertNotEquals(mesh.quads().get(1).vertices().get(1).z() - mesh.quads().get(1).vertices().getFirst().z(),
                mesh.quads().get(3).vertices().get(1).z() - mesh.quads().get(3).vertices().getFirst().z(), 1.0e-4f);
        assertTrue(Math.abs(first.motionX()) + Math.abs(first.motionZ()) > 1.0e-5f);
        assertEquals(column.topY() * 0.30f + column.vOffset(), first.v(), 1.0e-5f);
    }

    @Test
    void snowUvsScrollDownWithVanillasNegativeTimeOffset() {
        RtWeatherSnapshot.Column initial = new RtWeatherSnapshot.Column(0, 0, 64, 68, 0f, 0f, 0);
        RtWeatherSnapshot.Column later = new RtWeatherSnapshot.Column(0, 0, 64, 68, 0f, -0.05f, 0);
        RtWeatherSnapshot.Mesh first = new RtWeatherSnapshot(List.of(), List.of(initial), 1f, 4, 1L)
                .mesh(0, 0, 0, 0.5, 0.5);
        RtWeatherSnapshot.Mesh second = new RtWeatherSnapshot(List.of(), List.of(later), 1f, 4, 2L)
                .mesh(0, 0, 0, 0.5, 0.5);

        float bottomUv = first.quads().getFirst().vertices().getFirst().v();
        float topUv = first.quads().getFirst().vertices().get(1).v();
        assertTrue(bottomUv > topUv); // vanilla maps topY to the lower V coordinate
        assertEquals(-0.05f, second.quads().getFirst().vertices().getFirst().v() - bottomUv, 1.0e-5f);
        assertEquals(1.2f, bottomUv - first.quads().get(3).vertices().get(1).v(), 1.0e-5f);
    }
    @Test
    void fallingFeaturesAndBillboardRotationHaveExactPreviousVertexPositions() {
        List<RtWeatherSnapshot.Column> columns = rainField(0, 0, 64, 76);
        RtWeatherSnapshot.View beforeView = new RtWeatherSnapshot.View(0.5, 70, 0.5);
        for (float thunder : new float[]{0f, 1f})
        for (RtWeatherSnapshot.View view : List.of(beforeView, new RtWeatherSnapshot.View(0.7, 71, 0.65))) {
            RtWeatherSnapshot before = new RtWeatherSnapshot(columns, List.of(), 1f, 5, 1L, 2f).withThunder(thunder);
            RtWeatherSnapshot after = new RtWeatherSnapshot(columns, List.of(), 1f, 5, 2L, 2.02f).withThunder(thunder);
            List<RtWeatherSnapshot.Quad> old = before.mesh(0, 0, 0, beforeView, beforeView, 2f).quads();
            Map<Long,List<RtWeatherSnapshot.Quad>> byUv = new HashMap<>();
            for (RtWeatherSnapshot.Quad q : old) byUv.computeIfAbsent(uvKey(q), key -> new ArrayList<>()).add(q);
            int checked = 0;
            for (RtWeatherSnapshot.Quad q : after.mesh(0, 0, 0, view, beforeView, 2f).quads()) {
                RtWeatherSnapshot.Quad previous = null;
                // UVs describe a silhouette, not a globally unique drop identity. Resolve collisions
                // by the actual historical position; a wrong displacement fails the checked-count gate.
                for (RtWeatherSnapshot.Quad candidate : byUv.getOrDefault(uvKey(q),List.of())) {
                    RtWeatherSnapshot.Vertex a=q.vertices().getFirst(), b=candidate.vertices().getFirst();
                    double dx=a.x()-a.motionX()-b.x(), dy=a.y()-a.motionY()-b.y(), dz=a.z()-a.motionZ()-b.z();
                    if (dx*dx+dy*dy+dz*dz < 1e-6) { previous=candidate; break; }
                }
                if (previous == null) continue; // newly visible at the capture boundary
                float centreMotionY = 0;
                for (int i=0; i<4; i++) {
                    RtWeatherSnapshot.Vertex a=q.vertices().get(i), b=previous.vertices().get(i);
                    assertEquals(b.x(), a.x()-a.motionX(), 1e-5f);
                    assertEquals(b.y(), a.y()-a.motionY(), 1e-5f);
                    assertEquals(b.z(), a.z()-a.motionZ(), 1e-5f);
                    centreMotionY += a.motionY()*0.25f;
                }
                assertTrue(centreMotionY < -0.10f && centreMotionY > -0.25f);
                checked++;
            }
            assertTrue(checked > old.size()*.85, "Most historical features must match, including moving-camera billboard changes");
        }
    }

    @Test
    void rainHistoryResetsForFirstFramePausedTimeAndDiscontinuities() {
        RtWeatherSnapshot snapshot=new RtWeatherSnapshot(rainField(0,0,64,76),List.of(),1f,5,1L,2f);
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(0.5,70,0.5);
        for (float previous : new float[]{2f,1f,3f}) {
            List<RtWeatherSnapshot.Quad> quads=snapshot.mesh(0,0,0,view,view,previous).quads();
            assertFalse(quads.isEmpty());
            for (RtWeatherSnapshot.Quad q:quads) for (RtWeatherSnapshot.Vertex v:q.vertices()) {
                assertEquals(0f,v.motionX(),1e-7f); assertEquals(0f,v.motionY(),1e-7f); assertEquals(0f,v.motionZ(),1e-7f);
            }
        }
    }

    @Test
    void rainAndSnowRemainIdenticalUnderWorldRebasing() {
        List<RtWeatherSnapshot.Column> columns=rainField(17,-9,64,76);
        RtWeatherSnapshot snapshot=new RtWeatherSnapshot(columns,List.of(columns.getFirst()),1f,5,1L,2f);
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(17.5,70,-8.5);
        List<RtWeatherSnapshot.Quad> world=snapshot.mesh(0,0,0,view,view,1.98f).quads();
        List<RtWeatherSnapshot.Quad> rebased=snapshot.mesh(16,64,-16,view,view,1.98f).quads();
        assertEquals(world.size(),rebased.size());
        for (int i=0;i<world.size();i++) for (int j=0;j<4;j++) {
            RtWeatherSnapshot.Vertex a=world.get(i).vertices().get(j), b=rebased.get(i).vertices().get(j);
            assertEquals(a.x(),b.x()+16f,1e-5f); assertEquals(a.y(),b.y()+64f,1e-5f); assertEquals(a.z(),b.z()-16f,1e-5f);
            assertEquals(a.motionX(),b.motionX(),1e-6f); assertEquals(a.motionY(),b.motionY(),1e-6f);
            assertEquals(a.motionZ(),b.motionZ(),1e-6f); assertEquals(a.u(),b.u()); assertEquals(a.v(),b.v());
        }
    }

    @Test
    void snowDistanceFadeRemainsUnchangedAndZeroRadiusRainIsFinite() {
        RtWeatherSnapshot snow=new RtWeatherSnapshot(List.of(),List.of(
                new RtWeatherSnapshot.Column(0,0,64,68,0f,0f,0),new RtWeatherSnapshot.Column(10,0,64,68,0f,0f,0)),.6f,10,1L);
        List<RtWeatherSnapshot.Quad> snowQuads=snow.mesh(0,0,0,.5,.5).quads();
        assertEquals(.372f,snowQuads.getFirst().vertices().getFirst().alpha(),1e-5f);
        assertEquals(.228f,snowQuads.get(4).vertices().getFirst().alpha(),1e-5f);
        RtWeatherSnapshot rain=new RtWeatherSnapshot(rainField(0,0,64,76),List.of(),.6f,0,1L);
        assertFalse(rain.mesh(0,0,0,.5,.5).quads().isEmpty());
        for (RtWeatherSnapshot.Quad q:rain.mesh(0,0,0,.5,.5).quads()) {
            assertEquals(.348f,q.vertices().getFirst().alpha(),1e-5f);
            assertTrue(q.vertices().getFirst().halfWidth() >= .0045f && q.vertices().getFirst().halfWidth() <= .0055f);
        }
    }

    static List<RtWeatherSnapshot.Column> rainField(int ox,int oz,int bottom,int top) {
        List<RtWeatherSnapshot.Column> columns=new ArrayList<>();
        for (int z=-4;z<=4;z++) for(int x=-4;x<=4;x++) columns.add(new RtWeatherSnapshot.Column(ox+x,oz+z,bottom,top,0f,0f,0x00F000F0));
        return columns;
    }
    private static long uvKey(RtWeatherSnapshot.Quad q) {
        RtWeatherSnapshot.Vertex v=q.vertices().getFirst();
        return ((long)(int)v.u()<<32)|((int)v.v()&0xffffffffL);
    }
}
