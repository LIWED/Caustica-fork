package dev.comfyfluffy.caustica.rt;
import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import org.joml.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RtNativeSurfaceTest {
    @Test void rangeIncludesNativeFarCornersBeyondTheOldTenThousandRayLimit(){
        float near=8,far=16384,f=1.4f;
        var p=new Matrix4f().zero().m00(f/2).m11(f).m22(near/(far-near)).m23(-1).m32(far*near/(far-near));
        var inv=new Matrix4f(p).invert();
        var frame=new FarTerrainSource.Frame(null,null,null,null,p,inv,new Matrix4f(),inv,near,far,0,1600,800,1);
        float range=RtNativeSurface.farLimit(frame);
        assertTrue(range>far);
        for(int x=-1;x<=1;x+=2)for(int y=-1;y<=1;y+=2)assertTrue(range>=inv.transformProject(new Vector3f(x,y,0)).length());
    }
    @Test void absentNativeFrameRetainsTheExistingRange(){assertEquals(10000,RtNativeSurface.farLimit(null));}
    @Test void secondaryFieldSelectionDoesNotChangeWhenOnlyNativeCameraHintsRotate(){
        var cut=new RtLodCut(2,2_000_000);cut.reset(1);
        var a=java.util.List.of(new RtLodCut.Node(1,0,0,0,1_500_000,false),new RtLodCut.Node(2,256,0,0,1_500_000,true));
        var b=java.util.List.of(new RtLodCut.Node(1,0,0,0,1_500_000,true),new RtLodCut.Node(2,256,0,0,1_500_000,false));
        var first=cut.plan(a,java.util.Set.of(1L,2L),0,0,true,false);assertTrue(cut.commit(first));
        var second=cut.plan(b,java.util.Set.of(1L,2L),0,0,true,false);
        assertEquals(java.util.List.of(1L),first.nodes().stream().map(RtLodCut.Node::token).toList());
        assertEquals(first.nodes().stream().map(RtLodCut.Node::token).toList(),second.nodes().stream().map(RtLodCut.Node::token).toList());
    }
    @Test void switchingBackToLegacyVisiblePriorityInvalidatesTheCachedPlan(){
        var cut=new RtLodCut(2,2_000_000);cut.reset(1);
        var source=java.util.List.of(new RtLodCut.Node(1,0,0,0,1_500_000,false),new RtLodCut.Node(2,256,0,0,1_500_000,true));
        var ready=java.util.Set.of(1L,2L);var world=cut.plan(source,ready,0,0,true,false);var legacy=cut.plan(source,ready,0,0,true,true);
        assertEquals(1,world.target().get(0).token());assertEquals(2,legacy.target().get(0).token());
    }
}
