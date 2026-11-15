package dev.comfyfluffy.caustica.rt;

import java.util.*;

/** Bounded selection of current native DH leaves; cached geometry never supplies missing leaves. */
final class RtLodCut {
    // Half the smallest DH section width, in blocks of camera-to-footprint distance.
    private static final double SHADOW_RETENTION_DISTANCE = 32.0;

    private record Footprint(int x, int z, int detail) {}

    record Node(long token, int x, int z, int detail, int triangles, boolean cameraVisible) {
        Node(long token,int x,int z,int detail,int triangles) { this(token,x,z,detail,triangles,false); }
        Node {
            if (detail < 0 || detail > 24 || triangles < 0) throw new IllegalArgumentException("Invalid LOD footprint");
        }
        long width() { return 64L << detail; }
        long area() { return width() * width(); }
        private Footprint footprint() { return new Footprint(x, z, detail); }
        boolean contains(Node n) {
            return x <= n.x && z <= n.z && (long)x + width() >= (long)n.x + n.width()
                    && (long)z + width() >= (long)n.z + n.width();
        }
        boolean overlaps(Node n) {
            return (long)x < (long)n.x + n.width() && (long)n.x < (long)x + width()
                    && (long)z < (long)n.z + n.width() && (long)n.z < (long)z + width();
        }
        double distance(double cameraX, double cameraZ) {
            double dx = Math.max(Math.max(x - cameraX, cameraX - ((long)x + width())), 0);
            double dz = Math.max(Math.max(z - cameraZ, cameraZ - ((long)z + width())), 0);
            return dx * dx + dz * dz;
        }
    }

    record Plan(long epoch, long revision, List<Node> target, List<Node> nodes, boolean retainShadowTargets) {
        Plan { target = List.copyOf(target); nodes = List.copyOf(nodes); }
    }
    private final int maxNodes, maxTriangles;
    private long epoch, revision;
    private List<Node> published = List.of();
    private List<Node> retainedTarget = List.of();
    private Set<Footprint> shadowTargets = Set.of(), cachedShadowTargets = Set.of();
    private Plan cachedPlan, latestPlan;
    private List<Node> cachedSource = List.of(), cachedPublished = List.of();
    private Set<Long> cachedReady = Set.of();
    private double cachedCameraX, cachedCameraZ;
    private boolean cachedAllowFallback,cachedVisiblePriority;

    RtLodCut(int maxNodes, int maxTriangles) { this.maxNodes = maxNodes; this.maxTriangles = maxTriangles; }
    void reset(long epoch) {
        this.epoch = epoch; revision++; published = List.of(); cachedPlan = null; latestPlan = null;
        cachedSource = List.of(); cachedPublished = List.of(); cachedReady = Set.of();
        retainedTarget = List.of(); shadowTargets = Set.of(); cachedShadowTargets = Set.of();
    }
    List<Node> published() { return published; }
    Set<Long> publishedTokens() { return tokens(published); }

    Plan plan(List<Node> source, Set<Long> ready, double cameraX, double cameraZ) {
        return plan(source,ready,cameraX,cameraZ,true);
    }

    /** Disable ready fallback under allocation pressure; wanted target identities stay unchanged. */
    Plan plan(List<Node> source, Set<Long> ready, double cameraX, double cameraZ, boolean allowFallback) {
        return plan(source,ready,cameraX,cameraZ,allowFallback,true);
    }
    /** Complete native camera surfaces leave this field responsible for view-independent secondary rays. */
    Plan plan(List<Node> source,Set<Long> ready,double cameraX,double cameraZ,boolean allowFallback,boolean visiblePriority){
        Set<Footprint> retained = visiblePriority ? Set.of() : shadowTargets;
        if (cachedPlan != null && cachedPlan.epoch == epoch && cachedPublished.equals(published)
                && Double.compare(cachedCameraX, cameraX) == 0 && Double.compare(cachedCameraZ, cameraZ) == 0
                && cachedShadowTargets.equals(retained)
                && cachedAllowFallback == allowFallback && cachedVisiblePriority==visiblePriority && cachedSource.equals(source) && cachedReady.equals(ready)) {
            return latestPlan=new Plan(epoch, revision, cachedPlan.target, cachedPlan.nodes, !visiblePriority);
        }
        var candidates = new ArrayList<>(source);
        candidates.sort(Comparator.comparingInt((Node n) -> visiblePriority&&n.cameraVisible() ? 0 : 1)
                .thenComparingDouble(n -> {
                    double distanceSquared = n.distance(cameraX, cameraZ);
                    if (retained.isEmpty()) return distanceSquared;
                    double distance = Math.sqrt(distanceSquared);
                    return retained.contains(n.footprint()) ? distance - SHADOW_RETENTION_DISTANCE : distance;
                })
                .thenComparingLong(Node::width).thenComparingLong(Node::token));
        var target = new ArrayList<Node>();
        var selectedTokens = new HashSet<Long>();
        long triangles = 0;
        for (Node candidate : candidates) {
            if (target.size() >= maxNodes) break;
            if (triangles + candidate.triangles > maxTriangles || selectedTokens.contains(candidate.token())) continue;
            if (target.stream().anyMatch(candidate::overlaps)) continue;
            target.add(candidate); selectedTokens.add(candidate.token()); triangles += candidate.triangles;
        }
        // Readiness controls publication only. Current leaves remain decode/build targets independently;
        // absent native leaves and native near-terrain holes fall back to the original DH rendering.
        var next = new ArrayList<Node>();
        for (Node node : target) if (ready.contains(node.token())) next.add(node);
        long publishedTriangles=next.stream().mapToLong(Node::triangles).sum();
        var publishedTokens=tokens(next);
        // Only current native leaves may fill unused publication capacity. Desired targets are
        // independent of this ready fallback. Reserve their footprints even before payloads arrive;
        // a still-active coarse fallback has no authority to cover a wanted finer native region.
        for (Node candidate : allowFallback ? candidates : List.<Node>of()) {
            if (next.size() >= maxNodes) break;
            if (!ready.contains(candidate.token()) || publishedTokens.contains(candidate.token())
                    || publishedTriangles + candidate.triangles > maxTriangles) continue;
            if (target.stream().anyMatch(candidate::overlaps) || next.stream().anyMatch(candidate::overlaps)) continue;
            next.add(candidate);publishedTokens.add(candidate.token());publishedTriangles+=candidate.triangles;
        }
        Plan result = new Plan(epoch, revision, target, next, !visiblePriority);
        cachedSource = List.copyOf(source); cachedReady = Set.copyOf(ready); cachedPublished = published;
        cachedShadowTargets = retained;
        cachedCameraX = cameraX; cachedCameraZ = cameraZ; cachedAllowFallback = allowFallback;cachedVisiblePriority=visiblePriority; cachedPlan = result;
        return latestPlan=result;
    }

    /** Called only after the exact TLAS graphics submission has been accepted. */
    boolean commit(Plan plan) {
        if (plan == null || plan != latestPlan || plan.epoch != epoch || plan.revision != revision) return false;
        published = plan.nodes;
        // Only the footprint affects the next priority. A new native generation must supply its
        // own ready geometry. Temporary fallback casters must not displace outstanding demand.
        List<Node> nextTarget = plan.retainShadowTargets ? plan.target : List.of();
        if (nextTarget != retainedTarget) {
            retainedTarget = nextTarget;
            var footprints = new HashSet<Footprint>();
            for (Node node : nextTarget) {
                if (node.triangles() > 0) footprints.add(node.footprint());
            }
            shadowTargets = Set.copyOf(footprints);
        }
        revision++; latestPlan=null;
        return true;
    }

    private static Set<Long> tokens(Collection<Node> nodes) {
        var result = new HashSet<Long>();
        for (Node node : nodes) result.add(node.token());
        return result;
    }
}
