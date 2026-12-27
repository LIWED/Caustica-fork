package dev.comfyfluffy.caustica.compat.dh;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class LodMeshSourceTest {
    @Test void missingPayloadDoesNotEraseNativeIdentityOrPretendItIsEmpty() {
        var leaf=new LodMeshSource.Leaf(7,64,-64,128,0,64,true);
        var frame=new LodMeshSource.Frame(3,List.of(),1,1,0,List.of(leaf));
        assertTrue(frame.meshes().isEmpty());
        assertEquals(List.of(leaf),frame.leaves());
        assertEquals(64,frame.leaves().get(0).bytes());
        assertEquals(1,frame.activeCount());
        assertTrue(LodMeshSource.Frame.empty(3).leaves().isEmpty());
        assertEquals(0,LodMeshSource.Frame.empty(3).activeCount());
    }

    @Test void demandKeepsOrderedRequestsSeparateFromWorkerPayloadLeases() {
        var gpu=new HashSet<>(Set.of(1L));var requests=new ArrayList<>(List.of(3L,2L));
        var leases=new HashSet<>(Set.of(8L));
        var demand=new LodMeshSource.Demand(9,gpu,requests,leases);
        gpu.clear();requests.clear();leases.clear();
        assertEquals(Set.of(1L),demand.residentTokens());
        assertEquals(List.of(3L,2L),demand.requestedTokens());
        assertEquals(Set.of(8L),demand.retainedPayloadTokens());
        assertThrows(UnsupportedOperationException.class,()->demand.requestedTokens().add(10L));
        assertThrows(UnsupportedOperationException.class,()->demand.retainedPayloadTokens().clear());
    }

    @Test void legacyCallersRetainCapturedPayloadsAndGetConservativeLeases() {
        var mesh=new LodMeshSource.Mesh(4,0,-64,0,0,List.of(new byte[64]),List.of(),new float[]{1,1,1,1,1,1});
        var meshes=new ArrayList<>(List.of(mesh));
        var frame=new LodMeshSource.Frame(2,meshes,1,0,64);
        meshes.clear();
        assertEquals(List.of(mesh),frame.meshes());
        assertEquals(List.of(LodMeshSource.Leaf.fromMesh(mesh)),frame.leaves());
        assertFalse(frame.leaves().get(0).cameraVisible());
        assertEquals(Set.of(5L),new LodMeshSource.Demand(2,Set.of(),List.of(5L)).retainedPayloadTokens());
        assertEquals(0,LodMeshSource.Demand.empty().epoch());
    }

    @Test void explicitUnknownMetadataAndKnownEmptyAreDifferentStates() {
        var unknown=new LodMeshSource.Frame(2,List.of(),1,1,0,List.of());
        var emptyLeaf=new LodMeshSource.Leaf(8,0,-64,0,0,0,true);
        var knownEmpty=new LodMeshSource.Frame(2,List.of(),1,1,0,List.of(emptyLeaf));
        assertEquals(1,unknown.activeCount()-unknown.leaves().size());
        assertEquals(0,knownEmpty.activeCount()-knownEmpty.leaves().size());
        assertEquals(0,knownEmpty.leaves().get(0).bytes());
        assertThrows(IllegalArgumentException.class,()->new LodMeshSource.Leaf(1,0,0,0,0,-1,false));
    }
}
