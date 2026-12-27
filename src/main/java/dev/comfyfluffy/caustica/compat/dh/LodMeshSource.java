package dev.comfyfluffy.caustica.compat.dh;

import java.util.List;
import java.util.Set;

/** Current native identities and optional owned CPU geometry. No native GPU objects cross this interface. */
public interface LodMeshSource {
    record Mesh(long token, int originX, int originY, int originZ, int detail,
                List<byte[]> opaque, List<byte[]> transparent, float[] shade) {
        public Mesh {
            if (shade == null || shade.length != 6) {
                throw new IllegalArgumentException("DH mesh requires six generation-time shade entries");
            }
            opaque=List.copyOf(opaque); transparent=List.copyOf(transparent); shade=shade.clone();
        }
        public long bytes() { long n=0; for(byte[] b:opaque)n+=b.length;for(byte[] b:transparent)n+=b.length;return n; }
    }
    /** Current native identity. Payload admission never decides whether this leaf exists. */
    record Leaf(long token,int originX,int originY,int originZ,int detail,long bytes,boolean cameraVisible) {
        public Leaf {
            if(detail<0||detail>24||bytes<0)throw new IllegalArgumentException("Invalid native leaf metadata");
        }
        public static Leaf fromMesh(Mesh mesh) {
            return new Leaf(mesh.token(),mesh.originX(),mesh.originY(),mesh.originZ(),mesh.detail(),mesh.bytes(),false);
        }
    }
    /** A renderer acknowledgement plus ordered demand, valid only for the matching source epoch. */
    record Demand(long epoch, Set<Long> residentTokens, List<Long> requestedTokens, Set<Long> retainedPayloadTokens,
                  boolean collectReflectionColumns) {
        public Demand {
            residentTokens=Set.copyOf(residentTokens);requestedTokens=List.copyOf(requestedTokens);
            retainedPayloadTokens=Set.copyOf(retainedPayloadTokens);
        }
        public Demand(long epoch,Set<Long> residentTokens,List<Long> requestedTokens) {
            this(epoch,residentTokens,requestedTokens,Set.copyOf(requestedTokens));
        }
        public Demand(long epoch, Set<Long> residentTokens, List<Long> requestedTokens, Set<Long> retainedPayloadTokens) {
            this(epoch, residentTokens, requestedTokens, retainedPayloadTokens, false);
        }
        public static Demand empty(){return new Demand(0,Set.of(),List.of(),Set.of());}
    }
    /** Occupancy from the same CPU generation as a current native leaf. */
    record ShadowLeaf(Leaf leaf, LodShadowVolume.Packed volume) {}

    record Frame(long epoch, List<Mesh> meshes, int activeCount, int missingSnapshots, long capturedBytes,
                 List<Leaf> leaves, List<ShadowLeaf> shadowLeaves) {
        public Frame { meshes=List.copyOf(meshes);leaves=List.copyOf(leaves);shadowLeaves=List.copyOf(shadowLeaves); }
        public Frame(long epoch, List<Mesh> meshes, int activeCount, int missingSnapshots, long capturedBytes, List<Leaf> leaves) {
            this(epoch, meshes, activeCount, missingSnapshots, capturedBytes, leaves, List.of());
        }
        public Frame(long epoch,List<Mesh> meshes,int activeCount,int missingSnapshots,long capturedBytes) {
            this(epoch,meshes,activeCount,missingSnapshots,capturedBytes,meshes.stream().map(Leaf::fromMesh).toList());
        }
        public static Frame empty(long epoch) { return new Frame(epoch,List.of(),0,0,0,List.of()); }
    }
    void setEnabled(boolean enabled);
    Frame snapshot();
    default Frame snapshot(Demand demand){return snapshot();}
}
