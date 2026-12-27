package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.compat.dh.LodMeshDecoder;
import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Int4;
import dev.comfyfluffy.caustica.rt.terrain.RtTerrain;
import dev.comfyfluffy.caustica.rt.terrain.RtLodCoverage;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRRayTracingPositionFetch.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_DATA_ACCESS_BIT_KHR;

/** Persistent, independently owned far geometry. All GPU operations are on the render thread. */
public final class RtLodScene {
    // Native DH supplies camera surfaces. Keep a smaller geometry budget for world-space queries.
    private static final int MAX_NODES=2048,MAX_TRIANGLES=524_288,BUILDS_PER_FRAME=4,BUILD_TRIANGLES=262_144;
    private static final long MAX_GPU_BYTES=192L*1024*1024;
    private static final int CURRENT_LOD_MASK = 0x08;
    private static final int PREDECESSOR_LOD_MASK = 0x10;
    private static final int MAX_OWNED_NODES=MAX_NODES*2;
    private static final long SLOT_BYTES=4L*(MAX_NODES*16L+131072);
    private final RtLodCut cut=new RtLodCut(MAX_NODES,MAX_TRIANGLES);
    private final Map<Long,Geometry> resident=new HashMap<>();
    private final Map<Long,Decoded> ready=new HashMap<>();
    // Immutable six-number summaries outlive raw payloads and GPU cache eviction, never native identity.
    private final Map<Long,RtLodNearCull.Bounds> nearBounds=new HashMap<>();
    record FilterSummary(int triangles,int originalTriangles,RtLodNearCull.Proof proof) {}
    private final Map<Long,FilterSummary> nearFilters=new HashMap<>();
    private int nearSkippedNodes;
    private long nearSkippedTriangles;
    private final Set<Long> pending=new HashSet<>(),rejected=new HashSet<>(),empty=new HashSet<>();
    private final ConcurrentLinkedQueue<Decoded> completed=new ConcurrentLinkedQueue<>();
    private final AtomicLong version=new AtomicLong(1);
    // Includes staging/scratch and retired owners until their exact last graphics use completes.
    private final AtomicLong allocatedBytes=new AtomicLong();
    private final AtomicInteger allocatedNodes=new AtomicInteger();
    private final Slot[] slots=new Slot[4];
    private List<LodMeshSource.ShadowLeaf> shadowSources = List.of();
    private RtLodShadowGrid.Layout shadowLayout;
    private RtLodShadowGrid.Layout submittedShadowLayout;
    private double reflectionSelectionX, reflectionSelectionZ;
    private int shadowBudget;
    private boolean collectReflectionColumns;
    private ThreadPoolExecutor worker;
    private long sourceEpoch=Long.MIN_VALUE,lastReport;
    private long nextGeometryVariant;
    private int cursor,lastReady=-1,lastActive=-1;
    private Frame preparing;
    private List<Geometry> building;
    private List<Long> requestedTokens=List.of();

    private record Decoded(long version,LodMeshSource.Mesh mesh,LodMeshDecoder.Decoded data,RtLodNearCull.Bounds bounds,RtLodNearCull.Proof proof,int originalTriangles,Throwable error) {}
    private static final class Geometry {
        long token,bytes,inputBytes,variant;int x,y,z,detail,triangles;
        AtomicLong accounting;AtomicInteger nodeAccounting;boolean inputsFreed,destroyed;
        RtBuffer positions,indices,attributes,upload;
        RtAccel.PersistentBuild build;
        final RtGpuExecutor.TrackedGraphicsUse use=new RtGpuExecutor.TrackedGraphicsUse();
        RtAccel.Instance instance;int index=-1,bx,by,bz;
        RtAccel.Instance instance(int i, RtTerrain terrain, int mask) {
            if(instance==null||index!=i||instance.mask()!=mask||bx!=terrain.blockX||by!=terrain.blockY||bz!=terrain.blockZ){
                bx=terrain.blockX;by=terrain.blockY;bz=terrain.blockZ;index=i;
                instance=new RtAccel.Instance(new float[]{1,0,0,(float)((long)x-bx),0,1,0,(float)((long)y-by),0,0,1,(float)((long)z-bz)},build.accel().deviceAddress,0xC00000|i,mask,RtAccel.SBT_ENTITY_OFFSET+1);
            }return instance;
        }
        RtLodCut.Node node(){return new RtLodCut.Node(token,x,z,detail,triangles);}
        synchronized void freeBuildInputs(){
            if(inputsFreed)return;inputsFreed=true;
            if(positions!=null)positions.destroy();if(indices!=null)indices.destroy();if(upload!=null)upload.destroy();if(build!=null)build.scratch().destroy();
            if(accounting!=null){accounting.addAndGet(-inputBytes);bytes-=inputBytes;}inputBytes=0;
        }
        synchronized void destroy(){if(destroyed)return;destroyed=true;freeBuildInputs();if(build!=null)RtAccel.destroyEntityAccel(build.accel(),build.backing());if(attributes!=null)attributes.destroy();if(accounting!=null){accounting.addAndGet(-bytes);bytes=0;}if(nodeAccounting!=null){nodeAccounting.decrementAndGet();nodeAccounting=null;}}
    }
    private static final class Slot {
        RtBuffer table,coverage;
        final RtLodShadowGrid.Slot shadow = new RtLodShadowGrid.Slot();
        long version=-1;long[] rowKeys=new long[0]; // exact {token, attribute BDA, primitive count} per row
        RtLodCoverage.Coverage lastCoverage;
        final RtGpuExecutor.TrackedGraphicsUse use=new RtGpuExecutor.TrackedGraphicsUse();

        long bytes() {
            return table.size + coverage.size + shadow.allocatedBytes();
        }

        void destroy() {
            table.destroy();
            coverage.destroy();
            shadow.destroy();
        }
    }
    public static final class Frame {
        private final List<RtAccel.Instance> instances;
        private final List<Geometry> used,built;
        private final Slot slot;
        private final long table,coverage;
        private final Float4 origin;
        private final Int4 dims;
        private RtLodCut.Plan plan;
        private JsonObject shadowSelection;
        private RtLodShadowGrid.Layout columnLayout;
        private boolean collectReflectionColumns;
        private long columnShadowAddress;
        private Float4 columnShadowOrigin = new Float4(0, 0, 0, 0);
        private Frame(List<RtAccel.Instance> instances,List<Geometry> used,List<Geometry> built,Slot slot,long table,long coverage,Float4 origin,Int4 dims){this.instances=List.copyOf(instances);this.used=List.copyOf(used);this.built=List.copyOf(built);this.slot=slot;this.table=table;this.coverage=coverage;this.origin=origin;this.dims=dims;}
        public List<RtAccel.Instance> instances(){return instances;}
        public long tableAddress(){return table;}
        public long coverageAddress(){return coverage;}
        public Float4 coverageOrigin(){return origin;}
        public Int4 coverageDims(){return dims;}
        long columnShadowAddress() { return columnShadowAddress; }
        Float4 columnShadowOrigin() { return columnShadowOrigin; }
        /** A valid snapshot is published even when the near grid or LOD geometry is empty. */
        public boolean nearCoverageReady(){return slot!=null;}
        JsonObject shadowSelection() { return shadowSelection; }
        private static Frame empty(){return new Frame(List.of(),List.of(),List.of(),null,0,0,new Float4(0,0,0,0),new Int4(0,0,0,0));}
    }
    private void retire(RtContext ctx,Geometry g){ctx.gpuExecutor().retireAfterGraphics(g.use,g::destroy);}
    private void reset(RtContext ctx){
        long epoch=version.incrementAndGet();cut.reset(epoch);if(worker!=null)worker.getQueue().clear();completed.clear();pending.clear();ready.clear();rejected.clear();empty.clear();
        requestedTokens=List.of();nearBounds.clear();nearFilters.clear();
        shadowSources=List.of();shadowLayout=null;submittedShadowLayout=null;shadowBudget=0;
        collectReflectionColumns = false;
        for(var g:resident.values())retire(ctx,g);resident.clear();
        for(var s:slots)if(s!=null){s.version=-1;s.lastCoverage=null;}
    }
    /** Stop publishing without waiting for graphics; existing users retain ownership until completion. */
    public void deactivate(RtContext ctx){
        if(preparing!=null||building!=null)throw new IllegalStateException("Submit or abort the LOD publication before deactivating");
        if (sourceEpoch == Long.MIN_VALUE) return;
        reset(ctx);
        long queuedBytes = 0;
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            if (slot == null) continue;
            long bytes = slot.bytes();
            // Detached slots still consume memory until their last submitted graphics use is done.
            allocatedBytes.addAndGet(bytes);
            ctx.gpuExecutor().retireAfterGraphics(slot.use, () -> {
                slot.destroy();
                allocatedBytes.addAndGet(-bytes);
            });
            slots[i] = null;
            queuedBytes += bytes;
        }
        sourceEpoch = Long.MIN_VALUE;
        if (queuedBytes > 0) CausticaMod.LOGGER.info("[DH RT] Retiring {} bytes of disabled LOD frame buffers", queuedBytes);
    }
    /** Render-thread acknowledgement. Pending includes queued, running and completed-but-unpolled decodes. */
    public LodMeshSource.Demand demand(){
        if(sourceEpoch==Long.MIN_VALUE)return LodMeshSource.Demand.empty();
        var owned=new HashSet<>(resident.keySet());owned.addAll(empty);
        var retainedPayloads=new HashSet<>(pending);retainedPayloads.addAll(ready.keySet());
        return new LodMeshSource.Demand(sourceEpoch, owned, requestedTokens, retainedPayloads, collectReflectionColumns);
    }
    public Frame prepare(RtContext ctx,VkCommandBuffer cmd,RtTerrain terrain,LodMeshSource.Frame source,boolean enabled,double cameraX,double cameraZ){
        return prepare(ctx,cmd,terrain,source,enabled,cameraX,cameraZ,false);
    }
    public Frame prepare(RtContext ctx,VkCommandBuffer cmd,RtTerrain terrain,LodMeshSource.Frame source,boolean enabled,double cameraX,double cameraZ,boolean completeCameraSurface){
        return prepare(ctx, cmd, terrain, source, enabled, cameraX, cameraZ, completeCameraSurface, false);
    }
    public Frame prepare(RtContext ctx, VkCommandBuffer cmd, RtTerrain terrain, LodMeshSource.Frame source,
                         boolean enabled, double cameraX, double cameraZ, boolean completeCameraSurface,
                         boolean captureShadowSelection) {
        if(preparing!=null)throw new IllegalStateException("Previous LOD publication was not submitted");
        if(!enabled){deactivate(ctx);return Frame.empty();}
        if(source.epoch()!=sourceEpoch){reset(ctx);sourceEpoch=source.epoch();}
        var coverage=terrain.lodCoverageSnapshot();
        if(!coverage.valid())return Frame.empty();
        // Native identities and optional CPU payloads are independent. Releasing a raw copy
        // never revokes a current GPU geometry's visibility authority.
        var current=new HashMap<Long,LodMeshSource.Leaf>();
        for(var leaf:source.leaves())current.put(leaf.token(),leaf);
        Set<Long> predecessors = completeCameraSurface ? compatiblePredecessors(current) : Set.of();
        Set<Long> usableIdentities = current.keySet();
        if (!predecessors.isEmpty()) {
            usableIdentities = new HashSet<>(usableIdentities);
            usableIdentities.addAll(predecessors);
        }
        nearBounds.keySet().retainAll(usableIdentities);
        invalidateNearFilters(ctx,coverage,usableIdentities,terrain.blockX,terrain.blockY,terrain.blockZ);
        if (!predecessors.isEmpty()) predecessors.retainAll(resident.keySet());
        var payloads=new HashMap<Long,LodMeshSource.Mesh>();
        for(var mesh:source.meshes())payloads.put(mesh.token(),mesh);
        for(var it=resident.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            if(!usableIdentities.contains(entry.getKey())){retire(ctx,entry.getValue());it.remove();}
        }
        empty.retainAll(current.keySet());
        for(var leaf:source.leaves())if(leaf.bytes()==0)empty.add(leaf.token());
        var initial=cut.plan(nodes(source,List.of(),coverage,terrain.blockX,terrain.blockY,terrain.blockZ),available(List.of()),cameraX,cameraZ,true,!completeCameraSurface);
        requestedTokens=initial.target().stream().map(RtLodCut.Node::token).toList();
        var wanted=new HashSet<Long>();for(var n:initial.target())wanted.add(n.token());
        var selected=new LinkedHashMap<Long,LodMeshSource.Mesh>();for(var n:initial.target()){var mesh=payloads.get(n.token());if(mesh!=null)selected.put(mesh.token(),mesh);}
        ready.keySet().retainAll(wanted);rejected.retainAll(current.keySet());
        for(Decoded d;(d=completed.poll())!=null;){
            if(d.version!=version.get())continue;pending.remove(d.mesh.token());
            if(d.error==null&&d.proof!=null&&!d.proof.matches(coverage,terrain.blockX,terrain.blockY,terrain.blockZ))continue;
            if(d.error==null&&current.containsKey(d.mesh.token())) {
                if(d.bounds!=null)nearBounds.put(d.mesh.token(),d.bounds);
                nearFilters.put(d.mesh.token(),new FilterSummary(d.data.triangles(),d.originalTriangles,d.proof));
            }
            if(!wanted.contains(d.mesh.token()))continue;
            if(d.error!=null){if(rejected.add(d.mesh.token()))CausticaMod.LOGGER.warn("[DH RT] Mesh {} rejected: {}",d.mesh.token(),d.error.toString());}
            else ready.put(d.mesh.token(),d);
        }
        if(worker==null){worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new LinkedBlockingQueue<>(32),r->{Thread t=new Thread(r,"Caustica LOD decode");t.setDaemon(true);return t;});}
        final int decodeBaseX=terrain.blockX,decodeBaseY=terrain.blockY,decodeBaseZ=terrain.blockZ;
        for(var m:selected.values()){
            if(pending.size()+ready.size()>=8)break;
            if(resident.containsKey(m.token())||empty.contains(m.token())||ready.containsKey(m.token())||pending.contains(m.token())||rejected.contains(m.token()))continue;
            long v=version.get();pending.add(m.token());
            worker.execute(()->{if(v!=version.get())return;Decoded result;try{var full=LodMeshDecoder.decode(m);var filtered=RtLodNearCull.filter(m,full,coverage,decodeBaseX,decodeBaseY,decodeBaseZ);result=new Decoded(v,m,filtered.data(),RtLodNearCull.bounds(m,full),filtered.proof(),full.triangles(),null);}catch(Throwable error){result=new Decoded(v,m,null,null,null,0,error);}if(v==version.get())completed.add(result);});
        }
        var built=new ArrayList<Geometry>();building=built;int addedTriangles=0;boolean memoryPressure=ctx.isDeviceMemoryTight(0.90);
        for(var m:selected.values()){
            if(memoryPressure)break;
            var decoded=ready.get(m.token());if(decoded==null)continue;
            int count=decoded.data.triangles();
            if(count==0){ready.remove(m.token());empty.add(m.token());continue;}
            if(built.size()>=BUILDS_PER_FRAME||(addedTriangles+count>BUILD_TRIANGLES&&!built.isEmpty()))break;
            if(count>BUILD_TRIANGLES){ready.remove(m.token());rejected.add(m.token());CausticaMod.LOGGER.warn("[DH RT] Single mesh exceeds upload budget: {} triangles",count);continue;}
            long required=allocationBytes(ctx,decoded.data);
            evictCache(ctx,wanted,cameraX,cameraZ,required);
            if(allocatedNodes.get()>=MAX_OWNED_NODES||totalAllocatedBytes()+required>MAX_GPU_BYTES){memoryPressure=true;break;}
            Geometry geometry=create(ctx,decoded);
            geometry.variant = ++nextGeometryVariant;
            if(geometry.bytes>required){geometry.destroy();throw new IllegalStateException("LOD allocation exceeded preflight");}
            geometry.accounting=allocatedBytes;geometry.nodeAccounting=allocatedNodes;allocatedBytes.addAndGet(geometry.bytes);allocatedNodes.incrementAndGet();
            ready.remove(m.token());built.add(geometry);addedTriangles+=count;recordBuild(ctx,cmd,geometry);
        }
        // Under pressure, commit a target-only publication before evicting old fallback.
        // Its graphics-use retirement remains deferred until the previous users complete.
        var candidates = nodes(source, built, coverage, terrain.blockX, terrain.blockY, terrain.blockZ);
        var available = available(built);
        var plan = cut.plan(candidates, available, cameraX, cameraZ, !memoryPressure, !completeCameraSurface,
                predecessors);
        requestedTokens=plan.target().stream().map(RtLodCut.Node::token).toList();
        var owners=new HashMap<>(resident);for(var g:built)owners.put(g.token,g);
        var used=new ArrayList<Geometry>();for(var n:plan.nodes()){var g=owners.get(n.token());if(g!=null)used.add(g);}used.sort(Comparator.comparingLong(g->g.token));
        // Native camera surfaces need near ownership before any optional LOD BLAS is ready.
        // Keep the coverage slot independent of the geometry publication and its budget.
        Slot slot=slots[cursor];if(slot==null){slot=new Slot();try{slot.table=ctx.createBuffer(MAX_NODES*16L,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,true,"LOD geometry table");slot.coverage=ctx.createBuffer(131072,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,true,"LOD near coverage");slots[cursor]=slot;}catch(RuntimeException|Error error){if(slot.table!=null)slot.table.destroy();throw error;}}cursor=(cursor+1)%slots.length;
        ctx.gpuExecutor().graphicsUseWaiter().await(slot.use);
        boolean tableChanged=slot.version!=version.get()||slot.rowKeys.length!=used.size()*3;
        for(int i=0;!tableChanged&&i<used.size();i++){
            var g=used.get(i);int key=i*3;
            tableChanged=slot.rowKeys[key]!=g.token||slot.rowKeys[key+1]!=g.attributes.deviceAddress||slot.rowKeys[key+2]!=g.triangles;
        }
        if(tableChanged){
            long[] rowKeys=new long[used.size()*3];
            var data=MemoryUtil.memByteBuffer(slot.table.mapped,MAX_NODES*16).order(ByteOrder.nativeOrder());
            for(int i=0;i<used.size();i++){
                var g=used.get(i);int key=i*3;
                rowKeys[key]=g.token;rowKeys[key+1]=g.attributes.deviceAddress;rowKeys[key+2]=g.triangles;
                data.putLong(i*16,g.attributes.deviceAddress).putInt(i*16+8,g.triangles).putInt(i*16+12,0);
            }
            if(!used.isEmpty())slot.table.flush(0,used.size()*16L);slot.rowKeys=rowKeys;slot.version=version.get();
        }
        if(slot.lastCoverage!=coverage){
            MemoryUtil.memByteBuffer(slot.coverage.mapped,131072).order(ByteOrder.nativeOrder()).asIntBuffer().put(coverage.words());
            slot.coverage.flush(0,Math.max(4,coverage.words().length*4L));slot.lastCoverage=coverage;
        }
        var instances = new ArrayList<RtAccel.Instance>();
        for (int i = 0; i < used.size(); i++) {
            Geometry geometry = used.get(i);
            int mask = predecessors.contains(geometry.token) ? PREDECESSOR_LOD_MASK : CURRENT_LOD_MASK;
            instances.add(geometry.instance(i, terrain, mask));
        }
        Float4 origin=new Float4((float)((long)coverage.minSectionX()*16-terrain.blockX),(float)((long)coverage.minSectionY()*16-terrain.blockY),(float)((long)coverage.minSectionZ()*16-terrain.blockZ),0);
        Int4 dims=new Int4(coverage.sizeX(),coverage.sizeY(),coverage.sizeZ(),coverage.words().length);
        preparing=new Frame(instances,used,built,slot,used.isEmpty()?0:slot.table.deviceAddress,coverage.words().length==0?0:slot.coverage.deviceAddress,origin,dims);
        preparing.plan=plan;
        if (completeCameraSurface) {
            int frameBudget = columnShadowBudget();
            boolean movedReflectionAnchor = shadowLayout != null && shadowLayout.reflectionLimited()
                    && (plan.selectionX() != reflectionSelectionX || plan.selectionZ() != reflectionSelectionZ);
            if (!shadowSources.equals(source.shadowLeaves()) || frameBudget != shadowBudget || movedReflectionAnchor) {
                shadowSources = source.shadowLeaves();
                shadowBudget = frameBudget;
                reflectionSelectionX = plan.selectionX();
                reflectionSelectionZ = plan.selectionZ();
                shadowLayout = RtLodShadowGrid.layout(shadowSources, submittedShadowLayout, frameBudget,
                        reflectionSelectionX, reflectionSelectionZ);
            }
            long columnAddress = slot.shadow.prepare(ctx, cmd, shadowLayout, MAX_GPU_BYTES - totalAllocatedBytes());
            preparing.collectReflectionColumns = !memoryPressure && frameBudget > 0
                    && (shadowLayout == null || (columnAddress != 0 && shadowLayout.budgetSkipped() == 0
                    && !shadowLayout.reflectionLimited() && shadowLayout.bytes() < frameBudget));
            if (columnAddress != 0) {
                preparing.columnShadowAddress = columnAddress;
                preparing.columnLayout = shadowLayout;
                preparing.columnShadowOrigin = new Float4(
                        (float) ((long) shadowLayout.x() - terrain.blockX),
                        (float) ((long) shadowLayout.y() - terrain.blockY),
                        (float) ((long) shadowLayout.z() - terrain.blockZ), 0);
            }
        }
        if (captureShadowSelection) {
            preparing.shadowSelection = describeShadowSelection(preparing, candidates, available, terrain,
                    cameraX, cameraZ, !memoryPressure, !completeCameraSurface);
        }
        building=null;
        long now=System.nanoTime();if(now-lastReport>2_000_000_000L){
            long visibleTriangles=plan.nodes().stream().filter(RtLodCut.Node::cameraVisible).mapToLong(RtLodCut.Node::triangles).sum();
            CausticaMod.LOGGER.info("[DH RT] Ready {}/{} active meshes; {} cut triangles, {} MiB allocated incl staging/retired; {} snapshots missing; knownNative={} requested={} rawPayloads={} nativeCameraTriangles={} memoryPressure={} nearSkippedNodes={} nearSkippedTriangles={} columnShadowLeaves={} columnShadowBytes={} columnShadowBudget={} columnShadowBudgetSkipped={} columnReflectionLeaves={} columnReflectionBytes={}",
                    used.size(),source.activeCount(),plan.nodes().stream().mapToInt(RtLodCut.Node::triangles).sum(),totalAllocatedBytes()/1048576,
                    source.missingSnapshots(),source.leaves().size(),requestedTokens.size(),source.meshes().size(),visibleTriangles,memoryPressure,nearSkippedNodes,nearSkippedTriangles,
                    preparing.columnLayout==null?0:preparing.columnLayout.tiles().size(),preparing.columnLayout==null?0:preparing.columnLayout.shadowBytes(),
                    shadowBudget, preparing.columnLayout==null?0:preparing.columnLayout.budgetSkipped(),
                    preparing.columnLayout==null?0:preparing.columnLayout.reflectionTiles().size(),
                    preparing.columnLayout==null?0:preparing.columnLayout.reflectionBytes());
            lastReport=now;lastReady=used.size();lastActive=source.activeCount();
        }
        return preparing;
    }

    private static JsonObject describeShadowSelection(Frame frame, List<RtLodCut.Node> candidates,
                                                       Set<Long> available, RtTerrain terrain,
                                                       double cameraX, double cameraZ,
                                                       boolean allowFallback, boolean visiblePriority) {
        var selection = new JsonObject();
        var rebase = new JsonArray();
        rebase.add(terrain.blockX);
        rebase.add(terrain.blockY);
        rebase.add(terrain.blockZ);
        selection.add("rebase", rebase);
        selection.addProperty("cameraX", cameraX);
        selection.addProperty("cameraZ", cameraZ);
        selection.addProperty("selectionCameraX", frame.plan.selectionX());
        selection.addProperty("selectionCameraZ", frame.plan.selectionZ());
        selection.addProperty("epoch", frame.plan.epoch());
        selection.addProperty("revision", frame.plan.revision());
        selection.addProperty("maxNodes", MAX_NODES);
        selection.addProperty("maxTriangles", MAX_TRIANGLES);
        selection.addProperty("allowFallback", allowFallback);
        selection.addProperty("visiblePriority", visiblePriority);
        selection.addProperty("columnShadowTiles", frame.columnLayout == null ? 0 : frame.columnLayout.tiles().size());
        selection.addProperty("columnShadowBytes", frame.columnLayout == null ? 0 : frame.columnLayout.shadowBytes());
        selection.addProperty("columnReflectionBytes", frame.columnLayout == null ? 0 : frame.columnLayout.reflectionBytes());
        if (frame.columnLayout != null) {
            var reflections = new JsonArray();
            for (var tile : frame.columnLayout.reflectionTiles()) reflections.add(Long.toString(tile.source().leaf().token()));
            selection.add("columnReflectionTokens", reflections);
        }
        if (frame.columnLayout != null) {
            var columnPages = new JsonArray();
            for (var tile : frame.columnLayout.tiles()) {
                var page = new JsonObject();
                var leaf = tile.source().leaf();
                page.addProperty("token", Long.toString(leaf.token()));
                page.addProperty("x", leaf.originX());
                page.addProperty("z", leaf.originZ());
                page.addProperty("detail", leaf.detail());
                page.addProperty("voxelShift", tile.shift());
                columnPages.add(page);
            }
            selection.add("columnShadowPages", columnPages);
            selection.addProperty("columnShadowBudgetSkipped", frame.columnLayout.budgetSkipped());
        }

        var casters = new JsonArray();
        for (int index = 0; index < frame.used.size(); index++) {
            Geometry geometry = frame.used.get(index);
            var caster = new JsonObject();
            caster.addProperty("instanceId", frame.instances.get(index).customIndex());
            caster.addProperty("token", Long.toString(geometry.token));
            caster.addProperty("variant", geometry.variant);
            caster.addProperty("x", geometry.x);
            caster.addProperty("y", geometry.y);
            caster.addProperty("z", geometry.z);
            caster.addProperty("detail", geometry.detail);
            caster.addProperty("triangles", geometry.triangles);
            caster.addProperty("retainedForSecondary", frame.instances.get(index).mask() == PREDECESSOR_LOD_MASK);
            casters.add(caster);
        }
        selection.add("casters", casters);

        var target = new JsonArray();
        for (var node : frame.plan.target()) target.add(Long.toString(node.token()));
        selection.add("target", target);

        int catalogLimit = 4096;
        var catalog = new JsonArray();
        for (var node : candidates.subList(0, Math.min(candidates.size(), catalogLimit))) {
            var entry = new JsonObject();
            entry.addProperty("token", Long.toString(node.token()));
            entry.addProperty("x", node.x());
            entry.addProperty("z", node.z());
            entry.addProperty("detail", node.detail());
            entry.addProperty("triangles", node.triangles());
            entry.addProperty("cameraVisible", node.cameraVisible());
            entry.addProperty("ready", available.contains(node.token()));
            catalog.add(entry);
        }
        selection.addProperty("catalogComplete", candidates.size() <= catalogLimit);
        selection.add("catalog", catalog);
        return selection;
    }

    private Set<Long> compatiblePredecessors(Map<Long, LodMeshSource.Leaf> current) {
        var published = cut.published();
        if (published.stream().allMatch(node -> current.containsKey(node.token()))) return Set.of();

        record Region(int x, int y, int z, int detail) {}
        var replacements = new HashSet<Region>();
        for (var leaf : current.values()) {
            if (leaf.bytes() > 0) replacements.add(new Region(leaf.originX(), leaf.originY(), leaf.originZ(), leaf.detail()));
        }
        var predecessors = new HashSet<Long>();
        for (var node : published) {
            Geometry previous = resident.get(node.token());
            if (previous != null && !current.containsKey(node.token())
                    && replacements.contains(new Region(previous.x, previous.y, previous.z, previous.detail))) {
                predecessors.add(node.token());
            }
        }
        return predecessors;
    }

    private List<RtLodCut.Node> nodes(LodMeshSource.Frame source,List<Geometry> built,RtLodCoverage.Coverage coverage,int baseX,int baseY,int baseZ){
        var owners=new HashMap<>(resident);for(var g:built)owners.put(g.token,g);
        var result=new ArrayList<RtLodCut.Node>();
        nearSkippedNodes=0;nearSkippedTriangles=0;
        for(var m:source.leaves()){
            if(rejected.contains(m.token()))continue;
            var g=owners.get(m.token());var d=ready.get(m.token());
            var filtered=nearFilters.get(m.token());boolean valid=filtered!=null&&(filtered.proof==null||filtered.proof.matches(coverage,baseX,baseY,baseZ));
            int count=g!=null?g.triangles:empty.contains(m.token())?0:d!=null?d.data.triangles():valid?filtered.triangles:(int)Math.min(Integer.MAX_VALUE,m.bytes()/32);
            if(valid&&filtered.originalTriangles>count){nearSkippedNodes++;nearSkippedTriangles+=filtered.originalTriangles-count;}
            result.add(new RtLodCut.Node(m.token(),m.originX(),m.originZ(),m.detail(),count,m.cameraVisible()));
        }return result;
    }
    /** Drop only filtered variants whose exact required near cells ceased to be ready. */
    private void invalidateNearFilters(RtContext ctx,RtLodCoverage.Coverage coverage,Set<Long> current,int x,int y,int z) {
        for(var it=nearFilters.entrySet().iterator();it.hasNext();) {
            var entry=it.next();var proof=entry.getValue().proof;
            if(current.contains(entry.getKey())&&(proof==null||proof.matches(coverage,x,y,z)))continue;
            long token=entry.getKey();it.remove();ready.remove(token);empty.remove(token);
            var geometry=resident.remove(token);if(geometry!=null)retire(ctx,geometry);
        }
    }
    private Set<Long> available(List<Geometry> built){
        var result=new HashSet<>(resident.keySet());result.addAll(empty);for(var g:built)result.add(g.token);return result;
    }
    private void evictCache(RtContext ctx,Set<Long> wanted,double cameraX,double cameraZ,long required){
        if(allocatedNodes.get()<MAX_OWNED_NODES&&totalAllocatedBytes()+required<=MAX_GPU_BYTES)return;
        var protectedTokens=cut.publishedTokens();var cache=new ArrayList<Geometry>();
        for(var g:resident.values())if(!protectedTokens.contains(g.token)&&!wanted.contains(g.token))cache.add(g);
        cache.sort(Comparator.comparingDouble((Geometry g)->g.node().distance(cameraX,cameraZ)).reversed());
        for(var g:cache){resident.remove(g.token);retire(ctx,g);}
        // Retired bytes remain charged until the GPU signals their exact last use.
    }
    private long totalAllocatedBytes() {
        long bytes = SLOT_BYTES + allocatedBytes.get();
        for (Slot slot : slots) if (slot != null) bytes += slot.shadow.allocatedBytes();
        return bytes;
    }
    /** One cap for the whole ring avoids slots alternating between a grid and a missing grid. */
    private int columnShadowBudget() {
        long remaining = MAX_GPU_BYTES - totalAllocatedBytes();
        for (int bytes = RtLodShadowGrid.MAX_BYTES; bytes > 0; bytes -= RtLodShadowGrid.CAPACITY_STEP) {
            long growth = 0;
            for (Slot slot : slots) {
                long current = slot == null ? 0 : slot.shadow.capacity();
                growth += 2 * Math.max(0, bytes - current);
            }
            if (growth <= remaining) return bytes;
        }
        return 0;
    }
    /** Same non-updatable triangle descriptor/flags as RtAccel.preparePersistentBlasBuild. */
    private static long allocationBytes(RtContext ctx,LodMeshDecoder.Decoded d){
        try(MemoryStack stack=MemoryStack.stackPush()){
            var geometry=VkAccelerationStructureGeometryKHR.calloc(1,stack);
            geometry.get(0).sType$Default().geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR).flags(VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR);
            geometry.get(0).geometry().triangles().sType$Default().vertexFormat(VK_FORMAT_R32G32B32_SFLOAT).vertexStride(12).maxVertex(d.positions().length/3-1).indexType(VK_INDEX_TYPE_UINT32);
            var info=VkAccelerationStructureBuildGeometryInfoKHR.calloc(stack).sType$Default().type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                    .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR|VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_DATA_ACCESS_BIT_KHR)
                    .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR).geometryCount(1).pGeometries(geometry);
            var sizes=VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            vkGetAccelerationStructureBuildSizesKHR(ctx.vk(),VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,info,stack.ints(d.triangles()),sizes);
            return d.bytes()+d.primitiveWords().length*4L+sizes.accelerationStructureSize()+Math.max(sizes.buildScratchSize(),ctx.accelerationStructureScratchAlignment());
        }
    }
    private static Geometry create(RtContext ctx,Decoded decoded){
        Geometry g=new Geometry();var m=decoded.mesh;var d=decoded.data;g.token=m.token();g.x=m.originX();g.y=m.originY();g.z=m.originZ();g.detail=m.detail();g.triangles=d.triangles();
        int input=VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR;
        try{
            g.positions=ctx.createBuffer(d.positions().length*4L,input,true,"LOD build positions");g.indices=ctx.createBuffer(d.indices().length*4L,input,true,"LOD build indices");
            g.upload=ctx.createBuffer(d.primitiveWords().length*4L,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,true,"LOD primitive upload");g.attributes=ctx.createBuffer(d.primitiveWords().length*4L,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT|VK_BUFFER_USAGE_TRANSFER_DST_BIT,false,"LOD primitive attributes");
            MemoryUtil.memByteBuffer(g.positions.mapped,d.positions().length*4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(d.positions());g.positions.flush();
            MemoryUtil.memByteBuffer(g.indices.mapped,d.indices().length*4).order(ByteOrder.nativeOrder()).asIntBuffer().put(d.indices());g.indices.flush();
            MemoryUtil.memByteBuffer(g.upload.mapped,d.primitiveWords().length*4).order(ByteOrder.nativeOrder()).asIntBuffer().put(d.primitiveWords());g.upload.flush();
            g.build=RtAccel.preparePersistentBlasBuild(ctx,g.positions.deviceAddress,d.positions().length/3,g.indices.deviceAddress,d.indices().length,false,"DH LOD "+g.token);
            g.inputBytes=g.positions.size+g.indices.size+g.upload.size+g.build.scratch().size;
            g.bytes=g.inputBytes+g.attributes.size+g.build.backing().size;return g;
        }catch(RuntimeException|Error error){g.destroy();throw error;}
    }
    private static void recordBuild(RtContext ctx,VkCommandBuffer cmd,Geometry g){
        try(MemoryStack stack=MemoryStack.stackPush()){
            VkBufferCopy.Buffer copy=VkBufferCopy.calloc(1,stack);copy.get(0).size(g.upload.size);vkCmdCopyBuffer(cmd,g.upload.handle,g.attributes.handle,copy);
            RtAccel.recordBlasBuilds(ctx,cmd,List.of(g.build.op()));VulkanCommandEncoder.memoryBarrier(cmd,stack);
        }
    }
    public void submitted(RtContext ctx,Frame frame,RtGpuExecutor.GraphicsUse use){
        if(frame==null||frame!=preparing||frame.plan==null||!cut.commit(frame.plan))return;
        if(frame.slot!=null){frame.slot.use.mark(use);frame.slot.shadow.submitted(frame.columnLayout);}
        if (frame.columnLayout != null) submittedShadowLayout = frame.columnLayout;
        collectReflectionColumns = frame.collectReflectionColumns;
        for(var g:frame.used)g.use.mark(use);
        for(var g:frame.built){g.use.mark(use);resident.put(g.token,g);ctx.gpuExecutor().retireAfterGraphics(use,g::freeBuildInputs);}
        if(preparing==frame)preparing=null;
    }
    public void abort(RtContext ctx){
        if(preparing==null&&building==null)return;ctx.waitIdle();if(preparing!=null)for(var g:preparing.built)g.destroy();else for(var g:building)g.destroy();preparing=null;building=null;
    }
    /** Caller has waited for the device during renderer shutdown. */
    public void destroy(){
        version.incrementAndGet();if(worker!=null)worker.shutdownNow();completed.clear();ready.clear();pending.clear();
        for(var g:resident.values())g.destroy();resident.clear();
        if(preparing!=null){for(var g:preparing.built)g.destroy();preparing=null;}
        if(building!=null){for(var g:building)g.destroy();building=null;}
        for (Slot slot : slots) if (slot != null) slot.destroy();
    }
}
