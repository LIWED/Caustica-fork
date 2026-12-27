package dev.comfyfluffy.caustica.rt;
import dev.comfyfluffy.caustica.compat.dh.*;
import dev.comfyfluffy.caustica.rt.terrain.RtLodCoverage;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtLodNearQuadTest {
    private static LodMeshSource.Mesh mesh(){return new LodMeshSource.Mesh(1,0,0,0,0,List.of(),List.of(),new float[]{1,1,1,1,1,1});}
    private static LodMeshDecoder.Decoded data() {
        float[] positions={1,8,1,7,8,1,7,8,7,1,8,7, 1,-64,1,1,8,1,7,8,1,7,-64,1};
        int[] words=new int[16];for(int i=0;i<words.length;i++)words[i]=i*37+5;
        return new LodMeshDecoder.Decoded(positions,new int[]{0,1,2,2,3,0,4,5,6,6,7,4},words);
    }
    @Test void bottomSkirtIsKeptWithoutKeepingTheFullyNearCoveredTopQuad() {
        var full=data();var out=RtLodNearCull.filter(mesh(),full,RtLodCoverage.build(new long[]{0}),0,0,0);
        assertEquals(2,out.data().triangles());assertNotNull(out.proof());
        assertArrayEquals(Arrays.copyOfRange(full.positions(),12,24),out.data().positions());
        assertArrayEquals(Arrays.copyOfRange(full.primitiveWords(),8,16),out.data().primitiveWords());
        assertArrayEquals(new int[]{0,1,2,2,3,0},out.data().indices());
        assertEquals(4,full.triangles());
    }
    @Test void onlyLosingAnActuallyRequiredSectionInvalidatesTheFilteredVariant() {
        var out=RtLodNearCull.filter(mesh(),data(),RtLodCoverage.build(new long[]{0}),0,0,0);
        assertTrue(out.proof().matches(RtLodCoverage.build(new long[]{0,1})));
        assertFalse(out.proof().matches(RtLodCoverage.build(new long[]{1})));
        assertFalse(out.proof().matches(RtLodCoverage.build(new long[0])));
        assertTrue(out.proof().matches(RtLodCoverage.build(new long[]{0}),1023,0,0));
        assertFalse(out.proof().matches(RtLodCoverage.build(new long[]{0}),1024,0,0));
    }
    @Test void invalidOrUnknownCoverageKeepsAllOriginalGeometry() {
        var full=data();
        assertSame(full,RtLodNearCull.filter(mesh(),full,RtLodCoverage.build(new long[0]),0,0,0).data());
        assertSame(full,RtLodNearCull.filter(mesh(),full,null,0,0,0).data());
        var otherY=RtLodCoverage.build(new long[]{1L<<52});
        assertSame(full,RtLodNearCull.filter(mesh(),full,otherY,0,0,0).data());
    }
    @SuppressWarnings("unchecked")
    @Test void invalidationRevokesVirtualEmptyReadinessAndCachedCounts()throws Exception {
        var scene=new RtLodScene();var out=RtLodNearCull.filter(mesh(),data(),RtLodCoverage.build(new long[]{0}),0,0,0);
        var field=RtLodScene.class.getDeclaredField("nearFilters");field.setAccessible(true);
        var filters=(Map<Long,RtLodScene.FilterSummary>)field.get(scene);
        filters.put(1L,new RtLodScene.FilterSummary(0,4,out.proof()));
        var emptyField=RtLodScene.class.getDeclaredField("empty");emptyField.setAccessible(true);
        var empty=(Set<Long>)emptyField.get(scene);empty.add(1L);
        var method=RtLodScene.class.getDeclaredMethod("invalidateNearFilters",RtContext.class,RtLodCoverage.Coverage.class,Set.class,int.class,int.class,int.class);method.setAccessible(true);
        method.invoke(scene,null,RtLodCoverage.build(new long[]{0,1}),Set.of(1L),0,0,0);
        assertEquals(1,filters.size());assertTrue(empty.contains(1L));
        method.invoke(scene,null,RtLodCoverage.build(new long[]{1}),Set.of(1L),0,0,0);
        assertTrue(filters.isEmpty());assertFalse(empty.contains(1L));
    }
}
