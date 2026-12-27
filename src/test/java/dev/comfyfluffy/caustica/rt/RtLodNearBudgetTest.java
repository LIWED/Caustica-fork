package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import dev.comfyfluffy.caustica.rt.terrain.RtLodCoverage;
import java.lang.reflect.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtLodNearBudgetTest {
    private static RtLodCoverage.Coverage coverage(boolean missing) {
        var keys=new ArrayList<Long>();
        for(int x=0;x<32;x++)for(int z=0;z<4;z++)for(int y=0;y<4;y++) {
            if(missing&&x==1&&z==1&&y==1)continue;
            keys.add(((long)y<<52)|((long)z<<26)|x);
        }
        return RtLodCoverage.build(keys.stream().mapToLong(Long::longValue).toArray());
    }
    private static LodMeshSource.Frame source() {
        var leaves=new ArrayList<LodMeshSource.Leaf>();
        for(int i=0;i<8;i++)leaves.add(new LodMeshSource.Leaf(i+1,i*64,0,0,0,8_000_000,true));
        leaves.add(new LodMeshSource.Leaf(100,1024,0,0,0,32_000,true));
        return new LodMeshSource.Frame(3,List.of(),9,9,0,leaves);
    }
    @SuppressWarnings("unchecked")
    private static List<RtLodCut.Node> nodes(RtLodScene scene,RtLodCoverage.Coverage coverage)throws Exception {
        var method=RtLodScene.class.getDeclaredMethod("nodes",LodMeshSource.Frame.class,List.class,
            RtLodCoverage.Coverage.class,int.class,int.class,int.class);
        method.setAccessible(true);
        return (List<RtLodCut.Node>)method.invoke(scene,source(),List.of(),coverage,0,0,0);
    }
    @SuppressWarnings("unchecked")
    private static RtLodScene sceneWithBounds()throws Exception {
        var scene=new RtLodScene();
        var field=RtLodScene.class.getDeclaredField("nearBounds");field.setAccessible(true);
        Map<Long,RtLodNearCull.Bounds> known=(Map<Long,RtLodNearCull.Bounds>)field.get(scene);
        var filtersField=RtLodScene.class.getDeclaredField("nearFilters");filtersField.setAccessible(true);
        Map<Long,RtLodScene.FilterSummary> filters=(Map<Long,RtLodScene.FilterSummary>)filtersField.get(scene);
        for(int i=0;i<8;i++) {
            known.put(i+1L,new RtLodNearCull.Bounds(i*64+1.,1.,1.,i*64+63.,63.,63.));
            var mesh=new LodMeshSource.Mesh(i+1,i*64,0,0,0,List.of(),List.of(),new float[]{1,1,1,1,1,1});
            var data=new dev.comfyfluffy.caustica.compat.dh.LodMeshDecoder.Decoded(new float[]{1,1,1,63,63,1,63,63,63,1,1,63},new int[]{0,1,2,2,3,0},new int[8]);
            var proof=RtLodNearCull.filter(mesh,data,coverage(false),0,0,0).proof();
            assertNotNull(proof);
            filters.put(i+1L,new RtLodScene.FilterSummary(0,250_000,proof));
        }
        return scene;
    }
    private static Set<Long> wanted(List<RtLodCut.Node> nodes) {
        var cut=new RtLodCut(2048,2_000_000);cut.reset(1);
        var plan=cut.plan(nodes,Set.of(1L,2L,3L,4L,5L,6L,7L,8L,100L),0,0);
        assertTrue(cut.commit(plan));
        var result=new HashSet<Long>();for(var n:plan.nodes())if(n.triangles()>0)result.add(n.token());return result;
    }
    @Test void fullyNearGeometryCannotExhaustBudgetAheadOfVisibleFarLeaf()throws Exception {
        var selected=wanted(nodes(sceneWithBounds(),coverage(false)));
        assertTrue(selected.contains(100L),"2M triangles already rejected by near any-hit starved the visible far leaf");
        assertEquals(Set.of(100L),selected);
    }
    @Test void unloadingOneNearSectionRestoresItsCurrentLeafWithoutWaitingForNewPayload()throws Exception {
        var scene=sceneWithBounds();
        assertEquals(Set.of(100L),wanted(nodes(scene,coverage(false))));
        assertEquals(Set.of(1L,100L),wanted(nodes(scene,coverage(true))));
        assertEquals(Set.of(100L),wanted(nodes(scene,coverage(false))));
    }
    @Test void unknownBoundsRemainBuildTargets()throws Exception {
        assertFalse(nodes(new RtLodScene(),coverage(false)).isEmpty());
        assertEquals(9,nodes(new RtLodScene(),coverage(false)).size());
    }
}
