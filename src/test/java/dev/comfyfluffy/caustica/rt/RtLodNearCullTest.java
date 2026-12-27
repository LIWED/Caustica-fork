package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshDecoder;
import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import dev.comfyfluffy.caustica.rt.terrain.RtLodCoverage;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtLodNearCullTest {
    private static long key(int x,int y,int z){return ((long)y<<52)|(((long)z&0x3ffffffL)<<26)|((long)x&0x3ffffffL);}
    private static RtLodCoverage.Coverage grid(int x0,int y0,int z0,int size,Long missing) {
        var keys=new ArrayList<Long>();
        for(int x=x0;x<x0+size;x++)for(int y=y0;y<y0+size;y++)for(int z=z0;z<z0+size;z++) {
            long k=key(x,y,z);if(missing==null||k!=missing)keys.add(k);
        }
        return RtLodCoverage.build(keys.stream().mapToLong(Long::longValue).toArray());
    }
    @Test void proofChecksEverySectionOfTheThreeDimensionalBounds() {
        var b=new RtLodNearCull.Bounds(1,1,1,63,63,63);
        assertTrue(RtLodNearCull.fullyCovered(b,grid(0,0,0,4,null),0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(b,grid(0,0,0,4,key(1,1,1)),0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(1,65,1,63,95,63),grid(0,0,0,4,null),0,0,0));
    }
    @Test void boundaryRoundingAndNormalBiasCannotLoseGeometry() {
        var c=grid(0,0,0,4,null);
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(1,1,1,63.99,63,63),c,0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(.01,1,1,63,63,63),c,0,0,0));
    }
    @Test void negativeAndLargeWorldCoordinatesUseRebasedFloatMargins() {
        assertTrue(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(-127,-127,-127,-65,-65,-65),grid(-8,-8,-8,4,null),-96,-96,-96));
        int base=30_000_000;
        assertTrue(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(base+1.,1,1,base+63.,63,63),grid(base/16,0,0,4,null),base,0,0));
    }
    @Test void unknownInvalidAndUnboundedProofsAlwaysKeepTheirCandidate() {
        var c=grid(0,0,0,4,null);
        assertFalse(RtLodNearCull.fullyCovered(null,c,0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(Double.NaN,1,1,63,63,63),c,0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(1,1,1,63,63,63),new RtLodCoverage.Coverage(0,0,0,4,4,4,new int[0],true),0,0,0));
        assertFalse(RtLodNearCull.fullyCovered(new RtLodNearCull.Bounds(1,1,1,511,511,511),grid(0,0,0,32,null),0,0,0));
    }
    @Test void workerBoundsIncludeRealDecodedVerticesAndWorldOrigin() {
        var mesh=new LodMeshSource.Mesh(1,30_000_000,-64,-128,0,List.of(),List.of(),new float[]{1,1,1,1,1,1});
        var decoded=new LodMeshDecoder.Decoded(new float[]{-.01f,0,.01f,63.99f,100,64.01f},new int[]{0,1,0},new int[4]);
        var b=RtLodNearCull.bounds(mesh,decoded);
        assertEquals(30_000_000.0+decoded.positions()[0],b.minX());
        assertEquals(-64,b.minY());assertEquals(36,b.maxY());
        assertEquals(-128.0+decoded.positions()[5],b.maxZ());
        assertNull(RtLodNearCull.bounds(mesh,new LodMeshDecoder.Decoded(new float[0],new int[0],new int[0])));
    }
}
