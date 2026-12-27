package dev.comfyfluffy.caustica.compat.dh;

import com.seibel.distanthorizons.core.dataObjects.render.ColumnRenderSource;
import com.seibel.distanthorizons.core.util.RenderDataPointUtil;

import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.api.internal.SharedApi;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.compat.dh.DhCaptureRetryPolicy.Kind;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.lang.reflect.Field;

/** Version-pinned CPU tap. All native GPU objects remain DH-owned. */
public final class DhLodMeshes implements LodMeshSource {
    private static final long LIMIT=96L*1024*1024;
    private static final int MAX_IDENTITIES=4096;
    private static volatile DhLodMeshes active;
    private static final ThreadLocal<Build> BUILD=new ThreadLocal<>();
    private final Object lock=new Object();
    private final IdentityHashMap<LodBufferContainer,Mesh> copies=new IdentityHashMap<>();
    /** Displaced/closed payloads still leased by a renderer worker remain charged until acknowledgement. */
    private final Map<Long,Mesh> retiredCopies=new HashMap<>();
    private final IdentityHashMap<LodBufferContainer,Identity> identities=new IdentityHashMap<>();
    private final Set<LodBufferContainer> selectedContainers=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<LodBufferContainer> cameraVisible=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Long,Long> generations=new LinkedHashMap<>(){
        @Override protected boolean removeEldestEntry(Map.Entry<Long,Long> entry){return size()>MAX_IDENTITIES;}
    };
    private final IdentityHashMap<LodBufferContainer,Long> lastSelected=new IdentityHashMap<>();
    private final DhCaptureRetryPolicy retries=new DhCaptureRetryPolicy();
    private final Map<DhCaptureRetryPolicy.Ticket,ActiveCapture> retryJobs=new IdentityHashMap<>();
    private final LongSupplier clock;
    private static final Map<Class<?>,Optional<Field>> VERTEX_COUNTS=new ConcurrentHashMap<>();
    private final Set<LodBufferContainer> closed=Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<Pending> tickets=Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean enabled;
    private IClientLevelWrapper owner;
    private long epoch=1,token,bytes,pending;
    private long pruned,capturesAdmitted,lastCaptureReport;
    private long unknownVisibility,metadataCapacityBlocked;
    private boolean controlled;
    private boolean collectReflectionColumns;
    private Set<Long> residents=Set.of(),wanted=Set.of(),retained=Set.of();
    private Map<Long,Integer> wantedOrder=Map.of();
    private boolean limitReported,curvatureReported;

    private static final class Identity {
        final Leaf leaf;final long generation,pos;
        final ShadowLeaf shadow;
        boolean published;
        Identity(Leaf leaf,long generation,long pos,LodShadowVolume.Packed volume){
            this.leaf=leaf;this.generation=generation;this.pos=pos;
            shadow=volume==null?null:new ShadowLeaf(leaf,volume);
        }
    }

    private static final class Build {
        final long pos,epoch;
        final WeakReference<IClientLevelWrapper> owner;
        final float[] shade={Float.NaN,Float.NaN,Float.NaN,Float.NaN,Float.NaN,Float.NaN};
        boolean conflict;
        LodShadowVolume.Packed shadow;
        Build(long pos,long epoch,IClientLevelWrapper owner){this.pos=pos;this.epoch=epoch;this.owner=new WeakReference<>(owner);}
    }
    public static final class Pending {
        final DhLodMeshes source;final WeakReference<IClientLevelWrapper> owner;final long epoch,pos,size,generation;
        final long chargedBytes;
        final DhCaptureRetryPolicy.Ticket retry;
        LodShadowVolume.Packed shadow;
        // Payload and ticket membership are guarded by source.lock. A future only retains this ticket.
        List<byte[]> opaque,transparent;final float[] shade;
        Pending(DhLodMeshes source,IClientLevelWrapper owner,long epoch,long pos,long size,long chargedBytes,long generation,float[] shade,DhCaptureRetryPolicy.Ticket retry,LodShadowVolume.Packed shadow){this.source=source;this.owner=new WeakReference<>(owner);this.epoch=epoch;this.pos=pos;this.size=size;this.chargedBytes=chargedBytes;this.generation=generation;this.shade=shade;this.retry=retry;this.shadow=shadow;}
        void clearPayload(){opaque=null;transparent=null;shadow=null;}
    }
    public DhLodMeshes(){this(System::nanoTime);}
    DhLodMeshes(LongSupplier clock){this.clock=Objects.requireNonNull(clock);active=this;}
    @Override public void setEnabled(boolean value){
        synchronized(lock){
            if(enabled!=value){enabled=value;epoch++;discardCopies();owner=null;limitReported=false;curvatureReported=false;}
            if(!enabled)return;
            var current=ClientApi.RENDER_STATE.clientLevelWrapper;
            if(current!=owner){owner=current;epoch++;discardCopies();limitReported=false;curvatureReported=false;}
        }
        // Existing uploaded containers supply identity/size without a payload. Targeted recapture
        // obtains only wanted raw meshes; enabling RT never invalidates the whole native display.
    }
    /** Called under lock; a later callback may not release a ticket a second time. */
    private void discardCopies(){
        copies.clear();retiredCopies.clear();identities.clear();selectedContainers.clear();cameraVisible.clear();generations.clear();lastSelected.clear();closed.clear();bytes=0;retries.clear();retryJobs.clear();
        controlled=false;collectReflectionColumns=false;residents=Set.of();wanted=Set.of();retained=Set.of();wantedOrder=Map.of();
        for(var ticket:tickets)ticket.clearPayload();
        tickets.clear();pending=0;
    }
    @Override public Frame snapshot(){return snapshot(null);}
    @Override public Frame snapshot(Demand demand){
        synchronized(lock){if(!enabled||owner==null)return Frame.empty(epoch);}
        float curvature=Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get();
        synchronized(lock){
            if(Math.abs(curvature)>1){
                if(!curvatureReported){curvatureReported=true;CausticaMod.LOGGER.warn("[DH RT] Earth curvature ({}) is shader-only; distant terrain keeps the camera fallback",curvature);}
                return Frame.empty(epoch);
            }
            curvatureReported=false;
        }
        var world=SharedApi.tryGetDhClientWorld();var wrapper=ClientApi.RENDER_STATE.clientLevelWrapper;
        if(world==null||wrapper==null)return Frame.empty(epoch);
        var level=world.getClientLevel(wrapper);if(level==null)return Frame.empty(epoch);
        var handler=level.getRenderBufferHandler();if(handler==null)return Frame.empty(epoch);
        var sections=new ArrayList<LodRenderSection>();handler.lodQuadTree.populateListWithEnabledRenderSections(sections);
        long now=clock.getAsLong(),selectedEpoch;synchronized(lock){selectedEpoch=epoch;}
        var activeTargets=new ArrayList<ActiveCapture>();
        var center=handler.lodQuadTree.getCenterBlockPos();
        var visible=Collections.newSetFromMap(new IdentityHashMap<LodBufferContainer,Boolean>());
        boolean visibilityKnown=false;
        // This native render-list read belongs to the render thread, not upload callbacks.
        try{
            var nativeVisible=handler.getColumnRenderBuffers();
            if(nativeVisible!=null){for(int i=0,n=nativeVisible.size();i<n;i++){var c=nativeVisible.get(i);if(c!=null)visible.add(c);}visibilityKnown=true;}
        }catch(RuntimeException|LinkageError unavailable){/* Unknown is conservatively visible below. */}
        Set<LodBufferContainer> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        synchronized(lock){if(wrapper!=owner)return Frame.empty(epoch);}
        for(var section:sections){
                if(section==null)continue;
                var container=section.renderBufferContainer;
                if(container==null||!section.getRenderingEnabled()||!container.buffersUploaded||!seen.add(container))continue;
                double width=DhSectionPos.getBlockWidth(section.pos);
                double dx=center==null?0:Math.max(Math.max(container.minCornerBlockPos.getX()-center.x,center.x-(container.minCornerBlockPos.getX()+width)),0);
                double dz=center==null?0:Math.max(Math.max(container.minCornerBlockPos.getZ()-center.z,center.z-(container.minCornerBlockPos.getZ()+width)),0);
                Identity identity;synchronized(lock){identity=identities.get(container);}
                activeTargets.add(new ActiveCapture(section.pos,container,dx*dx+dz*dz,
                        identity==null?nativeByteCount(container):identity.leaf.bytes(),section.gpuUploadInProgress(),section::uploadRenderDataToGpuAsync,section::gpuUploadInProgress));
        }
        return snapshotTargets(activeTargets,visible,visibilityKnown,demand,now,selectedEpoch);
    }
    /** Actual snapshot/accounting seam; native holder discovery stays in snapshot on the render thread. */
    Frame snapshotTargets(List<ActiveCapture> targets,Set<LodBufferContainer> visible,boolean visibilityKnown,Demand demand,long now,long selectedEpoch){
        Frame frame;boolean refresh;
        synchronized(lock){
            if(!enabled||owner==null||epoch!=selectedEpoch)return Frame.empty(epoch);
            // An initial Demand.empty() identifies a controlled caller before it knows this epoch.
            // Stale epochs still cannot acknowledge/release payloads or install capture requests.
            if(demand!=null)controlled=true;
            selectedContainers.clear();cameraVisible.clear();unknownVisibility=visibilityKnown?0:targets.size();
            for(var target:targets)selectedContainers.add(target.container);
            for(var target:targets){
                lastSelected.put(target.container,now);
                if(!visibilityKnown||visible.contains(target.container))cameraVisible.add(target.container);
                if(!identities.containsKey(target.container)&&target.expectedBytes>=0&&(target.expectedBytes&63)==0&&!closed.contains(target.container)){
                    var base=target.container.minCornerBlockPos;int detail=DhSectionPos.getDetailLevel(target.pos)-6;
                    if(detail>=0&&detail<=24&&metadataRoom(target.container))identities.put(target.container,new Identity(
                            new Leaf(++token,base.getX(),base.getY(),base.getZ(),detail,target.expectedBytes,false),0,target.pos,null));
                }
            }
            applyDemand(demand);
            var meshes=new ArrayList<Mesh>();var leaves=new ArrayList<Leaf>();var shadowLeaves=new ArrayList<ShadowLeaf>();int missing=0;
            for(var target:targets){
                var identity=identities.get(target.container);var copy=copies.get(target.container);
                if(copy==null)missing++;else meshes.add(copy);
                if(identity!=null){var l=identity.leaf;leaves.add(new Leaf(l.token(),l.originX(),l.originY(),l.originZ(),l.detail(),l.bytes(),cameraVisible.contains(target.container)));identity.published=true;
                    if(identity.shadow!=null)shadowLeaves.add(identity.shadow);
                }
            }
            frame=new Frame(epoch,meshes,targets.size(),missing,bytes,leaves,shadowLeaves);refresh=retries.pollDue(now);
        }
        if(refresh)refreshCaptures(targets,now,selectedEpoch);
        return frame;
    }
    private void applyDemand(Demand demand){
        if(demand==null||demand.epoch()!=epoch)return;
        collectReflectionColumns = demand.collectReflectionColumns();
        controlled=true;residents=demand.residentTokens();wanted=new HashSet<>(demand.requestedTokens());retained=demand.retainedPayloadTokens();
        var order=new HashMap<Long,Integer>();for(int i=0;i<demand.requestedTokens().size();i++)order.putIfAbsent(demand.requestedTokens().get(i),i);wantedOrder=order;
        for(var it=copies.entrySet().iterator();it.hasNext();){var entry=it.next();var identity=identities.get(entry.getKey());
            if(retained.contains(entry.getValue().token()))continue;
            // A new native generation gets one snapshot for the renderer to observe its new token.
            if(identity==null||residents.contains(entry.getValue().token())||(identity.published&&!wanted.contains(entry.getValue().token()))){bytes-=entry.getValue().bytes();it.remove();}
        }
        for(var it=retiredCopies.entrySet().iterator();it.hasNext();){var entry=it.next();if(!retained.contains(entry.getKey())){bytes-=entry.getValue().bytes();it.remove();}}
    }
    private boolean metadataRoom(LodBufferContainer container){
        if(identities.containsKey(container)||identities.size()<MAX_IDENTITIES)return true;
        for(var it=identities.entrySet().iterator();it.hasNext();){var entry=it.next();if(!selectedContainers.contains(entry.getKey())){
            removeCopy(entry.getKey());lastSelected.remove(entry.getKey());it.remove();pruned++;return true;
        }}
        metadataCapacityBlocked++;return false;
    }
    private void removeCopy(LodBufferContainer container){var old=copies.remove(container);if(old!=null){
        // A just-published Frame may have queued its worker after the last Demand was sampled.
        // In controlled mode only a subsequent valid render-thread Demand can release this charge.
        if(controlled||retained.contains(old.token()))retiredCopies.put(old.token(),old);else bytes-=old.bytes();
    }}
    /** Narrow native-loader boundary; all admission/accounting remains in this actual provider. */
    record ActiveCapture(long pos,LodBufferContainer container,double priority,long expectedBytes,
                         boolean nativeInFlight,BooleanSupplier reload,BooleanSupplier progress) {
        ActiveCapture(long pos,LodBufferContainer container,double priority,long expectedBytes,boolean nativeInFlight,BooleanSupplier reload){this(pos,container,priority,expectedBytes,nativeInFlight,reload,()->nativeInFlight);}
    }
    private record Request(ActiveCapture target, DhCaptureRetryPolicy.Ticket ticket, long epoch) {}
    void refreshCaptures(List<ActiveCapture> targets,long now){
        long selectedEpoch;synchronized(lock){selectedEpoch=epoch;}
        refreshCaptures(targets,now,selectedEpoch);
    }
    void refreshCaptures(List<ActiveCapture> targets,long now,long selectedEpoch){
        var requests=new ArrayList<Request>(DhCaptureRetryPolicy.MAX_IN_FLIGHT);
        List<Map.Entry<DhCaptureRetryPolicy.Ticket,ActiveCapture>> jobs;
        synchronized(lock){jobs=new ArrayList<>(retryJobs.entrySet());}
        var progressing=new IdentityHashMap<DhCaptureRetryPolicy.Ticket,Boolean>();
        // Native progress queries can synchronize with upload completion too.
        for(var job:jobs)progressing.put(job.getKey(),job.getValue().progress.getAsBoolean());
        synchronized(lock){
            if(!enabled||owner==null||epoch!=selectedEpoch)return;
            // A queued native build may finish without a capture (or leave selection after a turn).
            // Observe its original section until completion; absence from the new active list is not completion.
            for(var it=retryJobs.entrySet().iterator();it.hasNext();){var job=it.next();
                if(retries.current(job.getKey()))retries.expireUnclaimed(job.getKey().pos,progressing.getOrDefault(job.getKey(),true),now);
                if(!retries.current(job.getKey()))it.remove();
            }
            Set<LodBufferContainer> activeContainers=Collections.newSetFromMap(new IdentityHashMap<>());
            Set<Long> activePositions=new HashSet<>();
            for(var target:targets){activeContainers.add(target.container);activePositions.add(target.pos);
                if(identities.containsKey(target.container))lastSelected.put(target.container,now);
            }
            selectedContainers.clear();selectedContainers.addAll(activeContainers);
            for(var it=identities.entrySet().iterator();it.hasNext();){var entry=it.next();
                long last=lastSelected.getOrDefault(entry.getKey(),now);
                if(!activeContainers.contains(entry.getKey())&&now-last>=DhCaptureRetryPolicy.GRACE){
                    removeCopy(entry.getKey());lastSelected.remove(entry.getKey());it.remove();pruned++;
                }
            }
            lastSelected.entrySet().removeIf(entry->!activeContainers.contains(entry.getKey())&&!identities.containsKey(entry.getKey())&&now-entry.getValue()>=DhCaptureRetryPolicy.GRACE);
            retries.observe(activePositions,now);
            var ordered=new ArrayList<ActiveCapture>();
            for(var target:targets){
                if(copies.containsKey(target.container)||target.nativeInFlight||closed.contains(target.container))continue;
                var identity=identities.get(target.container);
                if(controlled&&identity!=null&&(residents.contains(identity.leaf.token())||!wanted.contains(identity.leaf.token())))continue;
                ordered.add(target);
            }
            ordered.sort(Comparator
                    .comparingInt((ActiveCapture target)->{var identity=identities.get(target.container);return identity==null?Integer.MAX_VALUE-1:wantedOrder.getOrDefault(identity.leaf.token(),Integer.MAX_VALUE);})
                    .thenComparingInt(target->cameraVisible.contains(target.container)?0:1).thenComparingDouble(ActiveCapture::priority));
            for(var target:ordered){
                if(requests.size()>=DhCaptureRetryPolicy.MAX_IN_FLIGHT)break;
                var identity=identities.get(target.container);
                DhCaptureRetryPolicy.Ticket request;
                if(controlled&&identity==null)request=retries.reserveMetadata(target.pos,now);
                else{
                    if(controlled&&(residents.contains(identity.leaf.token())||!wanted.contains(identity.leaf.token())))continue;
                    request=target.expectedBytes==0?retries.reserveMetadata(target.pos,now):retries.reserve(target.pos,target.expectedBytes,LIMIT-bytes-pending-retries.reservedBytes(),now);
                }
                if(request!=null){retryJobs.put(request,target);requests.add(new Request(target,request,epoch));}
            }
            reserveReflectionColumns(targets, now, requests);
            if(now-lastCaptureReport>=5_000_000_000L){
                long owned=0,knownActiveBytes=0,unknownNodes=0,ownedActiveBytes=0;
                for(var target:targets){
                    if(target.expectedBytes>=0)knownActiveBytes+=target.expectedBytes;else unknownNodes++;
                    var copy=copies.get(target.container);if(copy!=null){owned++;ownedActiveBytes+=copy.bytes();}
                }
                CausticaMod.LOGGER.info("[DH RT capture metadata] known={} unknownVisibility={} capacityBlocked={} controlled={} reflectionRequested={} reflectionCompleted={}",
                        identities.size(),unknownVisibility,metadataCapacityBlocked,controlled,
                        retries.reflectionRequested,retries.reflectionCompleted);
                CausticaMod.LOGGER.info("[DH RT capture] active={} owned={} missing={} pruned={} requested={} admitted={} retryDone={} inFlight={} bytes={} pending={} reserved={} activeKnownBytes={} activeUnknownNodes={} activeEstimatedTriangles={} activeOwnedBytes={} inactiveOwnedBytes={}",
                        targets.size(),owned,targets.size()-owned,pruned,retries.requested,capturesAdmitted,retries.completed,retries.inFlight(),bytes,pending,retries.reservedBytes(),
                        knownActiveBytes,unknownNodes,knownActiveBytes/32,ownedActiveBytes,bytes-ownedActiveBytes);lastCaptureReport=now;
            }
        }
        for(var request:requests){
            synchronized(lock){if(!enabled||epoch!=request.epoch||!retries.current(request.ticket))continue;}
            boolean started=false;
            // Native completion may call back inline. Never dispatch while holding our lock.
            try{started=request.target.reload.getAsBoolean();}
            catch(RuntimeException|LinkageError failure){CausticaMod.LOGGER.warn("[DH RT capture] Recapture request {} failed: {}",request.target.pos,failure.toString());}
            if(!started)synchronized(lock){retries.finish(request.ticket,false,clock.getAsLong());}
        }
    }

    /** Backfill visible native columns with an idle upload slot, after ordinary mesh requests. */
    private void reserveReflectionColumns(List<ActiveCapture> targets, long now, List<Request> requests) {
        if (!collectReflectionColumns || unknownVisibility != 0 || !retries.reflectionDue(now)) return;
        var candidates = new ArrayList<ActiveCapture>();
        for (ActiveCapture target : targets) {
            if (target.nativeInFlight || target.expectedBytes <= 0 || target.expectedBytes > DhCaptureRetryPolicy.FRAME_BYTES
                    || !cameraVisible.contains(target.container) || closed.contains(target.container)
                    || copies.containsKey(target.container)) continue;
            Identity identity = identities.get(target.container);
            if (identity == null || identity.shadow != null || identity.leaf.detail() != 0) continue;
            long token = identity.leaf.token();
            if (!wanted.contains(token) && !residents.contains(token) && !retained.contains(token)) {
                candidates.add(target);
            }
        }
        candidates.sort(Comparator.comparingDouble(ActiveCapture::priority).thenComparingLong(ActiveCapture::pos));
        for (ActiveCapture target : candidates) {
            var ticket = retries.reserveReflectionColumns(target.pos, now);
            if (ticket == null) continue;
            retryJobs.put(ticket, target);
            requests.add(new Request(target, ticket, epoch));
            return;
        }
        retries.deferReflectionCheck(now);
    }

    private static long nativeByteCount(LodBufferContainer container){
        long total=0;
        try{
            if(container.vboOpaqueWrappers==null||container.vboTransparentWrappers==null)return -1;
            for(var group:List.of(container.vboOpaqueWrappers,container.vboTransparentWrappers))for(var wrapper:group){
                if(wrapper==null)continue;
                Optional<Field> field=VERTEX_COUNTS.computeIfAbsent(wrapper.getClass(),type->{try{return Optional.of(type.getField("vertexCount"));}catch(NoSuchFieldException ignored){return Optional.empty();}});
                if(field.isEmpty())return -1;int count=field.get().getInt(wrapper);if(count<0)return -1;
                total=Math.addExact(total,Math.multiplyExact((long)count,16L));
            }
            return total;
        }catch(ReflectiveOperationException|ArithmeticException ignored){return -1;}
    }
    public static void beginBuild(long pos,IClientLevelWrapper wrapper){
        BUILD.remove();var source=active;if(source==null||!source.enabled)return;
        synchronized(source.lock){if(wrapper==source.owner)BUILD.set(new Build(pos,source.epoch,wrapper));}
    }
    public static void shade(int face,float value){
        var b=BUILD.get();if(b==null||face<0||face>5)return;
        if(Float.isFinite(b.shade[face])&&Math.abs(b.shade[face]-value)>1e-6f)b.conflict=true;
        b.shade[face]=value;
    }

    public static void shadowColumns(ColumnRenderSource columns, IClientLevelWrapper wrapper) {
        var b = BUILD.get();
        if (b == null || b.pos != columns.pos || b.owner.get() != wrapper || columns.yOffset != wrapper.getMinHeight()
                || columns.isEmpty()) return;
        int cellWidth = columns.getDataDetailLevel() <= 1 ? 1 : 2;
        LodShadowVolume.ReflectionMaterial reflection = columns.getDataDetailLevel() == 0
                ? (x, z, bottom, top) -> reflectionMaterial(columns, x, z, bottom, top) : null;
        var volume = LodShadowVolume.sample(cellWidth, (x, z, bits) -> {
            for (int index = 0; index < columns.maxVerticalSliceCount; index++) {
                long point = columns.getDataPoint(x, z, index);
                if (!RenderDataPointUtil.doesDataPointExist(point) || RenderDataPointUtil.hasZeroHeight(point)) break;
                int bottom = RenderDataPointUtil.getYMin(point), top = RenderDataPointUtil.getYMax(point);
                if (opaqueColumnPoint(point)
                        && bottom >= 0 && bottom < top && top <= LodShadowVolume.MAX_Y) bits.set(bottom, top);
            }
        }, reflection);
        b.shadow = volume.pack();
    }

    private static boolean opaqueColumnPoint(long point) {
        int material = RenderDataPointUtil.getBlockMaterialId(point);
        return material != 12 && material != 14 && RenderDataPointUtil.getAlpha(point) == 255;
    }

    private static int reflectionMaterial(ColumnRenderSource columns, int x, int z, int bottom, int top) {
        int low = Math.max(bottom, top - LodShadowVolume.MAX_SPAN_DEPTH);
        int underside = -1;
        int uniform = -1;
        int covered = 0;
        boolean sameSurface = true;
        for (int i = 0; i < columns.maxVerticalSliceCount; i++) {
            long point = columns.getDataPoint(x, z, i);
            if (!RenderDataPointUtil.doesDataPointExist(point) || RenderDataPointUtil.hasZeroHeight(point)) break;
            int from = Math.max(low, RenderDataPointUtil.getYMin(point));
            int to = Math.min(top, RenderDataPointUtil.getYMax(point));
            if (to <= from || !opaqueColumnPoint(point)) continue;
            int colour = reflectionColour(point);
            if (colour < 0) {
                sameSurface = false;
                continue;
            }
            if (from == low && low == bottom) underside = colour;
            if (uniform < 0) uniform = colour;
            sameSurface &= uniform == colour;
            covered |= ((1 << (to - from)) - 1) << (from - low);
        }
        int surface = underside < 0 ? 0 : underside | LodShadowVolume.REFLECTION_BOTTOM;
        if (sameSurface && covered == (1 << (top - low)) - 1) {
            surface = uniform | (surface & LodShadowVolume.REFLECTION_BOTTOM) | LodShadowVolume.REFLECTION_SIDE;
        }
        return surface;
    }

    private static int reflectionColour(long point) {
        int material = RenderDataPointUtil.getBlockMaterialId(point);
        // Use native material attributes for diffuse geometry. A merged column cannot prove emission.
        if (material == 6 || material == 15) return -1;
        int rgb565 = ((RenderDataPointUtil.getRed(point) >>> 3) << 11)
                | ((RenderDataPointUtil.getGreen(point) >>> 2) << 5)
                | (RenderDataPointUtil.getBlue(point) >>> 3);
        int light = RenderDataPointUtil.getLightSky(point) | (RenderDataPointUtil.getLightBlock(point) << 4);
        return rgb565 | (material << 16) | (light << 20);
    }
    public static Pending copyBeforeUpload(long pos,IClientLevelWrapper wrapper,ArrayList<ByteBuffer> opaque,ArrayList<ByteBuffer> transparent){
        var b=BUILD.get();BUILD.remove();var source=active;
        if(source==null||!source.enabled||b==null||b.pos!=pos||b.conflict||b.owner.get()!=wrapper)return null;
        long size=0;for(var group:List.of(opaque,transparent))for(var buffer:group){if((buffer.limit()&63)!=0)return null;size+=buffer.limit();}
        Pending ticket;
        synchronized(source.lock){
            if(!source.enabled||b.epoch!=source.epoch||wrapper!=source.owner)return null;
            var retry=source.retries.claim(pos,size,source.clock.getAsLong());
            boolean rawWanted = !source.controlled || (retry != null && retry.kind == Kind.PAYLOAD);
            if (retry != null && retry.kind != Kind.PAYLOAD) {
                // Metadata discovery can acknowledge a known-empty upload. Column refresh owns no mesh payload.
                rawWanted = retry.kind == Kind.METADATA && size == 0;
            } else if (!rawWanted) {
                for (Identity identity : source.identities.values()) {
                    if (identity.pos == pos && source.wanted.contains(identity.leaf.token())
                            && !source.residents.contains(identity.leaf.token())) {
                        rawWanted = true;
                        break;
                    }
                }
            }
            boolean admit=rawWanted&&size<=LIMIT-source.bytes-source.pending-source.retries.reservedBytes();
            if(rawWanted&&!admit&&!source.limitReported){source.limitReported=true;CausticaMod.LOGGER.warn("[DH RT] CPU payload budget reached; native metadata remains tracked");}
            long generation=++source.token;source.generations.put(pos,generation);
            ticket=new Pending(source,wrapper,b.epoch,pos,size,admit?size:0,generation,b.shade.clone(),retry,b.shadow);
            source.tickets.add(ticket);
            source.pending+=ticket.chargedBytes;if(admit)source.capturesAdmitted++;
            if(!admit)return ticket;
        }
        try{
            var ownedOpaque=copy(opaque);var ownedTransparent=copy(transparent);
            synchronized(source.lock){
                // Disable/world change can cancel the registered ticket while these local arrays copy.
                if(!source.tickets.contains(ticket))return null;
                if(!source.enabled||source.epoch!=ticket.epoch||source.owner!=ticket.owner.get()){
                    cancelled(ticket);return null;
                }
                ticket.opaque=ownedOpaque;ticket.transparent=ownedTransparent;return ticket;
            }
        }
        catch(RuntimeException|Error error){cancelled(ticket);throw error;}
    }
    private static List<byte[]> copy(ArrayList<ByteBuffer> buffers){
        var result=new ArrayList<byte[]>();for(var buffer:buffers){var view=buffer.duplicate();view.position(0);byte[] data=new byte[view.limit()];view.get(data);result.add(data);}return List.copyOf(result);
    }
    public static void cancelled(Pending p){if(p!=null)synchronized(p.source.lock){if(p.source.tickets.remove(p))p.source.pending-=p.chargedBytes;p.source.retries.finish(p.retry,false,p.source.clock.getAsLong());p.clearPayload();}}
    public static void completed(Pending p,CompletableFuture<LodBufferContainer> future){
        if(p==null)return;
        future.whenComplete((container,error)->{
            var s=p.source;synchronized(s.lock){
                if(!s.tickets.remove(p))return;
                s.pending-=p.chargedBytes;
                boolean admitted=false;
                try{
                    if(error!=null||container==null||!s.enabled||s.epoch!=p.epoch||s.owner!=p.owner.get()||s.closed.contains(container)||!Objects.equals(s.generations.get(p.pos),p.generation))return;
                    var oldIdentity=s.identities.get(container);
                    if((oldIdentity!=null&&oldIdentity.generation>p.generation)||!s.metadataRoom(container))return;
                    var base=container.minCornerBlockPos;
                    int detail=DhSectionPos.getDetailLevel(p.pos)-6;if(detail<0||detail>24)return;
                    s.removeCopy(container);
                    s.identities.put(container,new Identity(new Leaf(p.generation,base.getX(),base.getY(),base.getZ(),detail,p.size,false),p.generation,p.pos,p.shadow));
                    if(p.opaque!=null&&p.transparent!=null){
                        var mesh=new Mesh(p.generation,base.getX(),base.getY(),base.getZ(),detail,p.opaque,p.transparent,p.shade);
                        s.copies.put(container,mesh);s.bytes+=p.chargedBytes;
                    }
                    s.lastSelected.put(container,s.clock.getAsLong());
                    admitted = p.retry == null || switch (p.retry.kind) {
                        case PAYLOAD -> p.opaque != null;
                        case METADATA -> true;
                        case REFLECTION_COLUMNS -> p.shadow != null;
                    };
                }finally{s.retries.finish(p.retry,admitted,s.clock.getAsLong());p.clearPayload();}
            }
        });
    }
    public static void closed(LodBufferContainer container){
        var s=active;if(s==null)return;synchronized(s.lock){s.closed.add(container);s.lastSelected.remove(container);s.identities.remove(container);s.selectedContainers.remove(container);s.cameraVisible.remove(container);s.removeCopy(container);}
    }
}
