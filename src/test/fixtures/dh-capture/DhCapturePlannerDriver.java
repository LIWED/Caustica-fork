package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import java.util.*;

/** CPU-only test bridge to the actual package-private planner. No planner algorithm is duplicated. */
public final class DhCapturePlannerDriver {
    public record Result(List<Long> wanted,Set<Long> published) {
        public Result {wanted=List.copyOf(wanted);published=Set.copyOf(published);}
    }
    private final RtLodCut cut;
    private long epoch=Long.MIN_VALUE;
    public DhCapturePlannerDriver(int maxNodes,int maxTriangles){cut=new RtLodCut(maxNodes,maxTriangles);}
    public Result acceptCpuPlan(LodMeshSource.Frame frame,Set<Long> fakeGpuResidents,double cameraX,double cameraZ){
        if(epoch!=frame.epoch()){epoch=frame.epoch();cut.reset(epoch);}
        var nodes=new ArrayList<RtLodCut.Node>();
        // These fixtures use exact64-byte native quads; one triangle consumes32 raw bytes.
        // This adapter tests identities/scheduling/publication, not the GPU decoder or pixel coverage.
        for(var leaf:frame.leaves())nodes.add(new RtLodCut.Node(leaf.token(),leaf.originX(),leaf.originZ(),leaf.detail(),
                (int)Math.min(Integer.MAX_VALUE,leaf.bytes()/32),leaf.cameraVisible()));
        var plan=cut.plan(nodes,fakeGpuResidents,cameraX,cameraZ);
        var wanted=plan.target().stream().map(RtLodCut.Node::token).toList();
        // The fixture simulates acceptance only; no TLAS or graphics submission exists in this JVM.
        if(!cut.commit(plan))throw new AssertionError("actual planner rejected its current CPU plan");
        return new Result(wanted,cut.publishedTokens());
    }
}

