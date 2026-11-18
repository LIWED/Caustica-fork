package dev.comfyfluffy.caustica.rt;

import java.util.*;

/** Bounded DH build demand and accepted geometry publication. */
final class RtLodCut {
    private static final long MIN_SECTION_WIDTH = 64;
    // Half the smallest DH section width, in blocks of camera-to-footprint distance.
    private static final double SHADOW_RETENTION_DISTANCE = MIN_SECTION_WIDTH / 2.0;
    private static final double SHADOW_ANCHOR_RADIUS_SQUARED = 16.0 * 16.0;
    private static final int VISIBLE_SECONDARY_BUDGET_DIVISOR = 3;

    private record Footprint(int x, int z, int detail) {}
    private record PublicationOrigin(double x, double z) {
        boolean contains(PublicationOrigin camera) {
            return Math.abs(x - camera.x) < MIN_SECTION_WIDTH / 2.0
                    && Math.abs(z - camera.z) < MIN_SECTION_WIDTH / 2.0
                    && cell(x) == cell(camera.x) && cell(z) == cell(camera.z);
        }

        private static double cell(double coordinate) {
            return Math.floor(coordinate / MIN_SECTION_WIDTH);
        }
    }
    private record PublicationAnchor(PublicationOrigin origin, Set<Long> targets) {}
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
        long width() { return MIN_SECTION_WIDTH << detail; }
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
                double selectionX, double selectionZ, PublicationOrigin publicationOrigin) {
        Plan { target = List.copyOf(target); nodes = List.copyOf(nodes); }
    }
    private final int maxNodes, maxTriangles;
    private long epoch, revision;
    private List<Node> published = List.of();
    private List<Node> retainedTarget = List.of();
    private Set<Footprint> shadowTargets = Set.of(), cachedShadowTargets = Set.of();
    private Set<Long> cachedPublicationTargets = Set.of();
    private ShadowAnchor shadowAnchor;
    private PublicationAnchor publicationAnchor;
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
        shadowAnchor = null; publicationAnchor = null; cachedPublicationTargets = Set.of();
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
        PublicationOrigin camera = allowFallback && !visiblePriority ? new PublicationOrigin(cameraX, cameraZ) : null;
        boolean holdPublication = camera != null && publicationAnchor != null && publicationAnchor.origin.contains(camera);
        PublicationOrigin publicationOrigin = holdPublication ? publicationAnchor.origin : camera;
        Set<Long> publicationTargets = holdPublication ? publicationAnchor.targets : Set.of();
        if (cachedPlan != null && cachedPlan.epoch == epoch && cachedPublished.equals(published)
                && Double.compare(cachedCameraX, selectionX) == 0 && Double.compare(cachedCameraZ, selectionZ) == 0
                && cachedShadowTargets.equals(retained) && cachedPredecessors.equals(allowedPredecessors)
                && cachedPublicationTargets.equals(publicationTargets)
                && cachedAllowFallback == allowFallback && cachedVisiblePriority==visiblePriority && cachedSource.equals(source) && cachedReady.equals(ready)) {
            return latestPlan = new Plan(epoch, revision, cachedPlan.target, cachedPlan.nodes,
                    !visiblePriority, selectionX, selectionZ, publicationOrigin);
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
        // Current leaves remain build targets independently of which geometry fits this publication.
        var next = new ArrayList<Node>();
        var publishedTokens = new HashSet<Long>();
        long publishedTriangles = 0;
        if (!publicationTargets.isEmpty()) {
            // Ready geometry from the cell's original build requests can reclaim space borrowed
            // while it was missing. Among the remaining disjoint meshes, keep accepted coverage first.
            publishedTriangles = addReadyTargets(target, ready, publicationTargets, next, publishedTokens, 0);
            publishedTriangles = retainPublished(source, ready, target, selectedTokens, next, publishedTokens,
                    publishedTriangles);
        }
        publishedTriangles = addReadyTargets(target, ready, null, next, publishedTokens, publishedTriangles);
        if (!allowedPredecessors.isEmpty()) {
            publishedTriangles = retainPredecessors(target, ready, allowedPredecessors, next, publishedTokens,
                    publishedTriangles);
        }
        // Ordinary fallback fills remaining capacity from current, non-overlapping geometry.
        for (Node candidate : allowFallback ? candidates : List.<Node>of()) {
            if (next.size() >= maxNodes) break;
            if (!ready.contains(candidate.token()) || publishedTokens.contains(candidate.token())
                    || publishedTriangles + candidate.triangles > maxTriangles) continue;
            if (target.stream().anyMatch(candidate::overlaps) || next.stream().anyMatch(candidate::overlaps)) continue;
            next.add(candidate);publishedTokens.add(candidate.token());publishedTriangles+=candidate.triangles;
        }
        Plan result = new Plan(epoch, revision, target, next, !visiblePriority, selectionX, selectionZ, publicationOrigin);
        cachedSource = List.copyOf(source); cachedReady = Set.copyOf(ready); cachedPublished = published;
        cachedShadowTargets = retained; cachedPredecessors = Set.copyOf(allowedPredecessors);
        cachedPublicationTargets = publicationTargets;
        cachedCameraX = selectionX; cachedCameraZ = selectionZ; cachedAllowFallback = allowFallback;cachedVisiblePriority=visiblePriority; cachedPlan = result;
        return latestPlan=result;
    }

    private long addReadyTargets(List<Node> target, Set<Long> ready, Set<Long> requiredTokens,
            List<Node> next, Set<Long> nextTokens, long triangles) {
        for (Node node : target) {
            if (next.size() >= maxNodes) break;
            if (requiredTokens != null && !requiredTokens.contains(node.token())) continue;
            if (!ready.contains(node.token()) || triangles + node.triangles() > maxTriangles
                    || !nextTokens.add(node.token())) continue;
            next.add(node);
            triangles += node.triangles();
        }
        return triangles;
    }

    private long retainPublished(List<Node> source, Set<Long> ready, List<Node> target,
            Set<Long> targetTokens, List<Node> next, Set<Long> nextTokens, long triangles) {
        if (published.isEmpty()) return triangles;
        var current = new HashMap<Long, Node>();
        for (Node node : source) {
            if (node.triangles() > 0 && ready.contains(node.token())) current.put(node.token(), node);
        }
        for (Node previous : published) {
            if (next.size() >= maxNodes) break;
            Node node = current.get(previous.token());
            if (node == null || nextTokens.contains(node.token()) || !node.footprint().equals(previous.footprint())
                    || triangles + node.triangles() > maxTriangles) continue;
            // A current overlapping target keeps authority, including an empty leaf or a finer leaf still building.
            if (!targetTokens.contains(node.token()) && target.stream().anyMatch(node::overlaps)) continue;
            next.add(node);
            nextTokens.add(node.token());
            triangles += node.triangles();
        }
        return triangles;
    }

    private long retainPredecessors(List<Node> target, Set<Long> ready, Set<Long> allowed,
            List<Node> next, Set<Long> nextTokens, long triangles) {
        var byFootprint = new HashMap<Footprint, Node>();
        for (Node node : published) {
            if (node.triangles() > 0 && allowed.contains(node.token())) byFootprint.put(node.footprint(), node);
        }
        for (Node node : target) {
            if (next.size() >= maxNodes) break;
            if (node.triangles() == 0 || ready.contains(node.token())) continue;
            Node old = byFootprint.get(node.footprint());
            if (old == null || old.token() == node.token() || triangles + old.triangles() > maxTriangles
                    || !nextTokens.add(old.token())) continue;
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
        // Remember the original build requests after acceptance so their unfinished
        // geometry can take its place without transferring that priority to a newer generation.
        if (plan.publicationOrigin == null) publicationAnchor = null;
        else if (publicationAnchor == null || !publicationAnchor.origin.equals(plan.publicationOrigin)
                || publicationAnchor.targets.isEmpty()) {
            var originalRequests = new HashSet<Long>();
            for (Node node : plan.target) {
                if (node.triangles() > 0) originalRequests.add(node.token());
            }
            publicationAnchor = new PublicationAnchor(plan.publicationOrigin, Set.copyOf(originalRequests));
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
