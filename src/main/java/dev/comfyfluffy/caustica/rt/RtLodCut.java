package dev.comfyfluffy.caustica.rt;

import java.util.*;

/** Bounded current DH selection with an optional secondary handoff at identical footprints. */
final class RtLodCut {
    // Half the smallest DH section width, in blocks of camera-to-footprint distance.
    private static final double SHADOW_RETENTION_DISTANCE = 32.0;
    private static final double SHADOW_ANCHOR_RADIUS_SQUARED = 16.0 * 16.0;
    private static final int VISIBLE_SECONDARY_BUDGET_DIVISOR = 3;

    private record Footprint(int x, int z, int detail) {}
    private record ShadowAnchor(double x, double z, Set<Footprint> targets) {
        boolean contains(double cameraX, double cameraZ) {
            double dx = cameraX - x;
            double dz = cameraZ - z;
            return dx * dx + dz * dz < SHADOW_ANCHOR_RADIUS_SQUARED;
        }
    }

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

    record Plan(long epoch, long revision, List<Node> target, List<Node> nodes, boolean retainShadowTargets,
                double selectionX, double selectionZ) {
        Plan { target = List.copyOf(target); nodes = List.copyOf(nodes); }
    }
    private final int maxNodes, maxTriangles;
    private long epoch, revision;
    private List<Node> published = List.of();
    private List<Node> retainedTarget = List.of();
    private Set<Footprint> shadowTargets = Set.of(), cachedShadowTargets = Set.of();
    private ShadowAnchor shadowAnchor;
    private Plan cachedPlan, latestPlan;
    private List<Node> cachedSource = List.of(), cachedPublished = List.of();
    private Set<Long> cachedReady = Set.of(), cachedPredecessors = Set.of();
    private double cachedCameraX, cachedCameraZ;
    private boolean cachedAllowFallback,cachedVisiblePriority;

    RtLodCut(int maxNodes, int maxTriangles) { this.maxNodes = maxNodes; this.maxTriangles = maxTriangles; }
    void reset(long epoch) {
        this.epoch = epoch; revision++; published = List.of(); cachedPlan = null; latestPlan = null;
        cachedSource = List.of(); cachedPublished = List.of(); cachedReady = Set.of(); cachedPredecessors = Set.of();
        retainedTarget = List.of(); shadowTargets = Set.of(); cachedShadowTargets = Set.of();
        shadowAnchor = null;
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
    /** Complete native camera surfaces leave this cut responsible for secondary rays. */
    Plan plan(List<Node> source,Set<Long> ready,double cameraX,double cameraZ,boolean allowFallback,boolean visiblePriority){
        return plan(source, ready, cameraX, cameraZ, allowFallback, visiblePriority, Set.of());
    }

    Plan plan(List<Node> source, Set<Long> ready, double cameraX, double cameraZ,
            boolean allowFallback, boolean visiblePriority, Set<Long> predecessors) {
        // Keep both the distance origin and the accepted preference set steady while the camera
        // moves locally. Current leaf generations and their exact readiness still decide coverage.
        boolean held = !visiblePriority && shadowAnchor != null && shadowAnchor.contains(cameraX, cameraZ);
        double selectionX = held ? shadowAnchor.x : cameraX;
        double selectionZ = held ? shadowAnchor.z : cameraZ;
        Set<Footprint> retained = visiblePriority ? Set.of() : held ? shadowAnchor.targets : shadowTargets;
        Set<Long> allowedPredecessors = allowFallback && !visiblePriority ? predecessors : Set.of();
        if (cachedPlan != null && cachedPlan.epoch == epoch && cachedPublished.equals(published)
                && Double.compare(cachedCameraX, selectionX) == 0 && Double.compare(cachedCameraZ, selectionZ) == 0
                && cachedShadowTargets.equals(retained) && cachedPredecessors.equals(allowedPredecessors)
                && cachedAllowFallback == allowFallback && cachedVisiblePriority==visiblePriority && cachedSource.equals(source) && cachedReady.equals(ready)) {
            return latestPlan=new Plan(epoch, revision, cachedPlan.target, cachedPlan.nodes, !visiblePriority, selectionX, selectionZ);
        }
        var candidates = new ArrayList<>(source);
        candidates.sort(Comparator.comparingInt((Node n) -> visiblePriority&&n.cameraVisible() ? 0 : 1)
                .thenComparingDouble(n -> {
                    double distanceSquared = n.distance(selectionX, selectionZ);
                    if (retained.isEmpty()) return distanceSquared;
                    double distance = Math.sqrt(distanceSquared);
                    return retained.contains(n.footprint()) ? distance - SHADOW_RETENTION_DISTANCE : distance;
                })
                .thenComparingLong(Node::width).thenComparingLong(Node::token));
        var target = new ArrayList<Node>();
        var selectedTokens = new HashSet<Long>();
        long triangles = 0;
        if (!visiblePriority) {
            // Keep a bounded share for geometry seen by secondary rays from native camera surfaces.
            // The rest of the cut still admits casters in every direction by world distance.
            triangles = addTargets(candidates, target, selectedTokens, triangles,
                    maxNodes / VISIBLE_SECONDARY_BUDGET_DIVISOR,
                    maxTriangles / VISIBLE_SECONDARY_BUDGET_DIVISOR, true);
        }
        addTargets(candidates, target, selectedTokens, triangles, maxNodes, maxTriangles, false);
        // Readiness controls publication only. Current leaves remain decode/build targets independently;
        // absent native leaves and native near-terrain holes fall back to the original DH rendering.
        var next = new ArrayList<Node>();
        for (Node node : target) if (ready.contains(node.token())) next.add(node);
        long publishedTriangles=next.stream().mapToLong(Node::triangles).sum();
        if (!allowedPredecessors.isEmpty()) {
            publishedTriangles = retainPredecessors(target, ready, allowedPredecessors, next, publishedTriangles);
        }
        var publishedTokens=tokens(next);
        // Ordinary fallback fills remaining capacity from current, non-overlapping geometry.
        for (Node candidate : allowFallback ? candidates : List.<Node>of()) {
            if (next.size() >= maxNodes) break;
            if (!ready.contains(candidate.token()) || publishedTokens.contains(candidate.token())
                    || publishedTriangles + candidate.triangles > maxTriangles) continue;
            if (target.stream().anyMatch(candidate::overlaps) || next.stream().anyMatch(candidate::overlaps)) continue;
            next.add(candidate);publishedTokens.add(candidate.token());publishedTriangles+=candidate.triangles;
        }
        Plan result = new Plan(epoch, revision, target, next, !visiblePriority, selectionX, selectionZ);
        cachedSource = List.copyOf(source); cachedReady = Set.copyOf(ready); cachedPublished = published;
        cachedShadowTargets = retained; cachedPredecessors = Set.copyOf(allowedPredecessors);
        cachedCameraX = selectionX; cachedCameraZ = selectionZ; cachedAllowFallback = allowFallback;cachedVisiblePriority=visiblePriority; cachedPlan = result;
        return latestPlan=result;
    }

    private long retainPredecessors(List<Node> target, Set<Long> ready, Set<Long> allowed,
            List<Node> next, long triangles) {
        var byFootprint = new HashMap<Footprint, Node>();
        for (Node node : published) {
            if (node.triangles() > 0 && allowed.contains(node.token())) byFootprint.put(node.footprint(), node);
        }
        for (Node node : target) {
            if (next.size() >= maxNodes) break;
            if (node.triangles() == 0 || ready.contains(node.token())) continue;
            Node old = byFootprint.get(node.footprint());
            if (old == null || old.token() == node.token() || triangles + old.triangles() > maxTriangles) continue;
            next.add(old);
            triangles += old.triangles();
        }
        return triangles;
    }

    private static long addTargets(List<Node> candidates, List<Node> target, Set<Long> selectedTokens,
            long triangles, int nodeLimit, int triangleLimit, boolean visibleOnly) {
        for (Node candidate : candidates) {
            if (target.size() >= nodeLimit) break;
            if (visibleOnly && (!candidate.cameraVisible() || candidate.triangles() == 0)) continue;
            if (triangles + candidate.triangles() > triangleLimit || selectedTokens.contains(candidate.token())) continue;
            if (target.stream().anyMatch(candidate::overlaps)) continue;
            target.add(candidate);
            selectedTokens.add(candidate.token());
            triangles += candidate.triangles();
        }
        return triangles;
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
        if (!plan.retainShadowTargets) shadowAnchor = null;
        else if (shadowAnchor == null || shadowAnchor.x != plan.selectionX || shadowAnchor.z != plan.selectionZ) {
            shadowAnchor = new ShadowAnchor(plan.selectionX, plan.selectionZ, shadowTargets);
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
