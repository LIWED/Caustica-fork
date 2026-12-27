package dev.comfyfluffy.caustica.compat.dh;

import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.dataObjects.render.ColumnRenderSource;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos;
import com.seibel.distanthorizons.core.util.RenderDataPointUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import dev.comfyfluffy.caustica.rt.DhCapturePlannerDriver;
import java.lang.reflect.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual provider admission/prune/recapture path; only the native async dispatch is a controllable callback. */
public final class DhCaptureRetryContracts {
    static final long MIB=1024L*1024,T0=10_000_000_000L;
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static Field field(Class<?> type,String name)throws Exception{var f=type.getDeclaredField(name);f.setAccessible(true);return f;}
    static long pos(int i){return 6L+((long)i<<8);}
    static DhLodMeshes source(AtomicLong time)throws Exception{
        var s=new DhLodMeshes(time::get);
        var owner=(IClientLevelWrapper)Proxy.newProxyInstance(IClientLevelWrapper.class.getClassLoader(),new Class<?>[]{IClientLevelWrapper.class},(p,m,a)->{
            if(m.getName().equals("toString"))return "capture retry fixture";
            if(m.getName().equals("equals"))return p==a[0];
            if(m.getName().equals("hashCode"))return System.identityHashCode(p);
            if(m.getName().equals("getMinHeight"))return -64;
            throw new AssertionError("Unexpected owner access: "+m);
        });
        field(DhLodMeshes.class,"enabled").setBoolean(s,true);field(DhLodMeshes.class,"owner").set(s,owner);return s;
    }
    static IClientLevelWrapper owner(DhLodMeshes s)throws Exception{return (IClientLevelWrapper)field(DhLodMeshes.class,"owner").get(s);}
    static long number(DhLodMeshes s,String name)throws Exception{return field(DhLodMeshes.class,name).getLong(s);}
    @SuppressWarnings("unchecked") static Map<LodBufferContainer,LodMeshSource.Mesh> copies(DhLodMeshes s)throws Exception{return (Map<LodBufferContainer,LodMeshSource.Mesh>)field(DhLodMeshes.class,"copies").get(s);}
    static DhCaptureRetryPolicy policy(DhLodMeshes s)throws Exception{return (DhCaptureRetryPolicy)field(DhLodMeshes.class,"retries").get(s);}
    static Object lock(DhLodMeshes s)throws Exception{return field(DhLodMeshes.class,"lock").get(s);}
    static LodBufferContainer holder(int i)throws Exception{
        var type=Class.forName("sun.misc.Unsafe");var unsafe=field(type,"theUnsafe").get(null);
        var c=(LodBufferContainer)type.getMethod("allocateInstance",Class.class).invoke(unsafe,LodBufferContainer.class);
        field(LodBufferContainer.class,"minCornerBlockPos").set(c,new DhBlockPos(i*64,-64,0));field(LodBufferContainer.class,"pos").setLong(c,pos(i));c.buffersUploaded=true;return c;
    }
    static DhLodMeshes.Pending capture(DhLodMeshes s,long position,ByteBuffer bytes)throws Exception{
        DhLodMeshes.beginBuild(position,owner(s));for(int face=0;face<6;face++)DhLodMeshes.shade(face,1);
        return DhLodMeshes.copyBeforeUpload(position,owner(s),new ArrayList<>(List.of(bytes)),new ArrayList<>());
    }
    static List<LodBufferContainer> fill(DhLodMeshes s)throws Exception{
        ByteBuffer raw=ByteBuffer.allocateDirect(24*(int)MIB);var holders=new ArrayList<LodBufferContainer>();
        for(int i=0;i<4;i++){var p=capture(s,pos(i),raw);check(p!=null,"full-cache fixture capture rejected");var h=holder(i);holders.add(h);DhLodMeshes.completed(p,CompletableFuture.completedFuture(h));}
        check(number(s,"bytes")==96*MIB,"cache setup did not fill exact cap");return holders;
    }
    static void withinCap(DhLodMeshes s)throws Exception{
        long b=number(s,"bytes"),p=number(s,"pending"),r=policy(s).reservedBytes();
        check(b>=0&&p>=0&&r>=0&&b+p+r<=96*MIB,"admission total outside96MiB: "+b+"+"+p+"+"+r);
    }
    static void inactiveCacheRecovers()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var cached=fill(s);var old=holder(100);var replacement=holder(100);var reloads=new AtomicInteger();
        var target=new DhLodMeshes.ActiveCapture(pos(100),old,0,64,false,()->{
            try{check(!Thread.holdsLock(lock(s)),"native callback called while provider lock held");reloads.incrementAndGet();var p=capture(s,pos(100),ByteBuffer.allocateDirect(64));check(p!=null,"freed capacity still rejected selected recapture");DhLodMeshes.completed(p,CompletableFuture.completedFuture(replacement));return true;}
            catch(Exception error){throw new RuntimeException(error);}
        });
        clock.set(T0+500_000_000L);s.refreshCaptures(List.of(target),clock.get());check(reloads.get()==0,"hysteresis bypassed");
        clock.set(T0+DhCaptureRetryPolicy.GRACE+1);s.refreshCaptures(List.of(target),clock.get());
        check(reloads.get()==1&&copies(s).size()==1&&copies(s).containsKey(replacement),"selected capture did not recover from inactive parent cache");
        check(number(s,"bytes")==64&&number(s,"pending")==0&&policy(s).reservedBytes()==0,"recovery accounting mismatch");
        for(var h:cached)check(h.buffersUploaded,"reclaim changed a native holder");withinCap(s);s.setEnabled(false);
    }
    static void metadataSurvivesFullPayloadPool()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);fill(s);
        var metadata=capture(s,pos(99),ByteBuffer.allocateDirect(64));
        check(metadata!=null,"full payload pool suppressed a successful native upload's metadata ticket");
        check(number(s,"pending")==0,"metadata-only ticket charged payload capacity");
        DhLodMeshes.cancelled(metadata);withinCap(s);s.setEnabled(false);
    }
    @SuppressWarnings("unchecked") static Map<LodBufferContainer,?> identities(DhLodMeshes s)throws Exception{return (Map<LodBufferContainer,?>)field(DhLodMeshes.class,"identities").get(s);}
    static LodMeshSource.Leaf leaf(DhLodMeshes s,LodBufferContainer holder)throws Exception{var identity=identities(s).get(holder);return (LodMeshSource.Leaf)field(identity.getClass(),"leaf").get(identity);}
    static DhLodMeshes.ActiveCapture idle(LodBufferContainer holder,int i,long size){return new DhLodMeshes.ActiveCapture(pos(i),holder,i,size,true,()->{throw new AssertionError("unexpected native reload");});}
    static LodMeshSource.Frame frame(DhLodMeshes s,List<DhLodMeshes.ActiveCapture> targets,Set<LodBufferContainer> visible,boolean known,LodMeshSource.Demand demand,AtomicLong clock)throws Exception{
        return s.snapshotTargets(targets,visible,known,demand,clock.get(),number(s,"epoch"));
    }
    static void wantedPayloadEscapesActiveOffscreenPool()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var offscreen=fill(s);var visible=holder(99);var replacement=holder(99);
        var metadata=capture(s,pos(99),ByteBuffer.allocateDirect(64));check(metadata!=null&&metadata.chargedBytes==0,"full pool did not create metadata-only ticket");
        DhLodMeshes.completed(metadata,CompletableFuture.completedFuture(visible));
        var targets=new ArrayList<DhLodMeshes.ActiveCapture>();for(int i=0;i<4;i++)targets.add(idle(offscreen.get(i),i,24*MIB));targets.add(idle(visible,99,64));
        var initial=frame(s,targets,Set.of(visible),true,null,clock);check(initial.leaves().size()==5&&initial.meshes().size()==4,"native identity set incorrectly depended on raw cache");
        long wantedToken=leaf(s,visible).token();var demand=new LodMeshSource.Demand(initial.epoch(),Set.of(),List.of(wantedToken));var reloads=new AtomicInteger();
        targets.set(4,new DhLodMeshes.ActiveCapture(pos(99),visible,999,64,false,()->{
            try{check(!Thread.holdsLock(lock(s)),"controlled native reload ran under provider lock");reloads.incrementAndGet();var payload=capture(s,pos(99),ByteBuffer.allocateDirect(64));check(payload!=null&&payload.chargedBytes==64,"wanted payload did not gain released allowance");DhLodMeshes.completed(payload,CompletableFuture.completedFuture(replacement));DhLodMeshes.closed(visible);return true;}catch(Exception error){throw new RuntimeException(error);}
        }));
        var leases=new HashSet<Long>();for(var mesh:initial.meshes())leases.add(mesh.token());
        clock.addAndGet(DhCaptureRetryPolicy.POLL);var held=frame(s,targets,Set.of(visible),true,new LodMeshSource.Demand(initial.epoch(),leases,List.of(wantedToken),leases),clock);
        check(held.capturedBytes()==96*MIB&&held.meshes().size()==4&&reloads.get()==0,"GPU acknowledgement/unwanted demand released renderer-leased raw capacity");
        clock.addAndGet(DhCaptureRetryPolicy.POLL);var released=frame(s,targets,Set.of(visible),true,demand,clock);
        check(released.leaves().size()==5&&released.capturedBytes()==0&&reloads.get()==1,"ordered demand did not free full active offscreen pool and capture wanted leaf");
        targets.set(4,idle(replacement,99,64));clock.addAndGet(DhCaptureRetryPolicy.POLL);
        var arrived=frame(s,targets,Set.of(replacement),true,demand,clock);
        check(arrived.leaves().size()==5&&arrived.meshes().size()==1&&arrived.meshes().get(0).bytes()==64,"new recapture generation was discarded before renderer could request its token");
        check(arrived.leaves().stream().filter(LodMeshSource.Leaf::cameraVisible).count()==1,"native visible hint removed or mislabeled screen-external identities");
        long resident=arrived.meshes().get(0).token();clock.addAndGet(DhCaptureRetryPolicy.POLL);
        var acknowledged=frame(s,targets,Set.of(replacement),true,new LodMeshSource.Demand(initial.epoch(),Set.of(resident),List.of(resident),Set.of()),clock);
        check(acknowledged.meshes().isEmpty()&&acknowledged.capturedBytes()==0&&acknowledged.leaves().size()==5,"GPU acknowledgement removed native identity or kept CPU payload");
        withinCap(s);s.setEnabled(false);
    }
    static void metadataOrderingCloseAndEpoch()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);fill(s);var nativeHolder=holder(99);
        var older=capture(s,pos(99),ByteBuffer.allocateDirect(64));var newer=capture(s,pos(99),ByteBuffer.allocateDirect(128));
        check(older.chargedBytes==0&&newer.chargedBytes==0&&newer.generation>older.generation,"metadata tickets lost creation-time generations");
        DhLodMeshes.completed(newer,CompletableFuture.completedFuture(nativeHolder));DhLodMeshes.completed(older,CompletableFuture.completedFuture(nativeHolder));
        check(leaf(s,nativeHolder).token()==newer.generation&&leaf(s,nativeHolder).bytes()==128,"older metadata callback overwrote newer native generation");
        var late=capture(s,pos(100),ByteBuffer.allocateDirect(64));var closed=holder(100);var future=new CompletableFuture<LodBufferContainer>();DhLodMeshes.completed(late,future);DhLodMeshes.closed(closed);future.complete(closed);
        check(!identities(s).containsKey(closed),"late metadata callback resurrected closed holder");DhLodMeshes.cancelled(late);DhLodMeshes.cancelled(late);withinCap(s);
        var epoch=capture(s,pos(101),ByteBuffer.allocateDirect(64));var worldFuture=new CompletableFuture<LodBufferContainer>();DhLodMeshes.completed(epoch,worldFuture);s.setEnabled(false);worldFuture.complete(holder(101));DhLodMeshes.cancelled(epoch);
        check(identities(s).isEmpty()&&number(s,"bytes")==0&&number(s,"pending")==0,"metadata-only world switch leaked identity or charges");
    }
    static void unknownSizeBootstrapsWithoutFakeLeafOrPayloadCharge()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var unknown=holder(99);var replacement=holder(99);var calls=new AtomicInteger();
        var target=new DhLodMeshes.ActiveCapture(pos(99),unknown,0,-1,false,()->{
            try{check(!Thread.holdsLock(lock(s)),"metadata discovery ran under lock");calls.incrementAndGet();var ticket=capture(s,pos(99),ByteBuffer.allocateDirect(64));check(ticket!=null&&ticket.chargedBytes==0,"metadata bootstrap copied raw payload");DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(replacement));return true;}catch(Exception error){throw new RuntimeException(error);}
        });
        long epoch=number(s,"epoch");var emptyDemand=new LodMeshSource.Demand(epoch,Set.of(),List.of());
        var first=frame(s,List.of(target),Set.of(),false,emptyDemand,clock);
        check(first.activeCount()==1&&first.leaves().isEmpty()&&calls.get()==1,"unknown bytes became a fake empty leaf or could not bootstrap");
        clock.addAndGet(DhCaptureRetryPolicy.POLL);var ready=frame(s,List.of(idle(replacement,99,64)),Set.of(),false,emptyDemand,clock);
        check(ready.leaves().size()==1&&ready.leaves().get(0).bytes()==64&&ready.leaves().get(0).cameraVisible()&&ready.meshes().isEmpty(),"metadata bootstrap did not publish exact size with conservative unknown visibility");
        check(number(s,"bytes")==0&&number(s,"pending")==0&&policy(s).reservedBytes()==0&&policy(s).inFlight()==0,"metadata discovery left raw reservation");withinCap(s);s.setEnabled(false);
    }
    static void staleDemandDoesNotReleasePayload()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var h=holder(99);DhLodMeshes.completed(capture(s,pos(99),ByteBuffer.allocateDirect(64)),CompletableFuture.completedFuture(h));
        var targets=List.of(idle(h,99,64));frame(s,targets,Set.of(h),true,null,clock);
        var stale=frame(s,targets,Set.of(h),true,new LodMeshSource.Demand(number(s,"epoch")+1,Set.of(leaf(s,h).token()),List.of()),clock);
        check(stale.meshes().size()==1&&stale.capturedBytes()==64,"stale epoch demand released current raw data");withinCap(s);s.setEnabled(false);
    }
    static void leasesSurviveNativeCloseAndReplacement()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var h=holder(99);DhLodMeshes.completed(capture(s,pos(99),ByteBuffer.allocateDirect(64)),CompletableFuture.completedFuture(h));
        var targets=List.of(idle(h,99,64));var initial=frame(s,targets,Set.of(h),true,null,clock);long first=initial.meshes().get(0).token();long epoch=initial.epoch();
        frame(s,targets,Set.of(h),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(first),Set.of(first)),clock);
        // A newer native generation can displace this holder while an old decode still owns its raw bytes.
        DhLodMeshes.completed(capture(s,pos(99),ByteBuffer.allocateDirect(128)),CompletableFuture.completedFuture(h));
        check(number(s,"bytes")==192,"replacement prematurely released renderer-leased old payload charge");
        long second=leaf(s,h).token();var leasedBoth=Set.of(first,second);
        frame(s,List.of(idle(h,99,128)),Set.of(h),true,new LodMeshSource.Demand(epoch,Set.of(second),List.of(),leasedBoth),clock);
        DhLodMeshes.closed(h);check(number(s,"bytes")==192&&copies(s).isEmpty(),"native close prematurely released worker-leased payload charge");
        frame(s,List.of(),Set.of(),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(),leasedBoth),clock);
        check(number(s,"bytes")==192&&identities(s).isEmpty(),"inactive metadata prune lost raw lease accounting");
        frame(s,List.of(),Set.of(),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(),Set.of()),clock);
        check(number(s,"bytes")==0,"lease completion did not release displaced/closed payloads");withinCap(s);s.setEnabled(false);
    }
    static void knownEmptyMetadataCanBecomeExplicitEmptyPayload()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var h=holder(99);var initial=frame(s,List.of(idle(h,99,0)),Set.of(h),true,null,clock);
        check(initial.leaves().size()==1&&initial.leaves().get(0).bytes()==0&&initial.meshes().isEmpty(),"known native empty setup failed");
        var replacement=holder(99);var calls=new AtomicInteger();
        var target=new DhLodMeshes.ActiveCapture(pos(99),h,0,0,false,()->{
            try{calls.incrementAndGet();var ticket=capture(s,pos(99),ByteBuffer.allocateDirect(0));check(ticket!=null&&ticket.chargedBytes==0,"native empty reload charged bytes");DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(replacement));return true;}catch(Exception error){throw new RuntimeException(error);}
        });
        clock.addAndGet(DhCaptureRetryPolicy.POLL);var demand=new LodMeshSource.Demand(initial.epoch(),Set.of(),List.of(initial.leaves().get(0).token()));frame(s,List.of(target),Set.of(h),true,demand,clock);
        var actual=frame(s,List.of(idle(replacement,99,0)),Set.of(replacement),true,demand,clock);
        check(calls.get()==1&&actual.meshes().size()==1&&actual.meshes().get(0).bytes()==0,"known empty native holder stayed permanently uncaptured");withinCap(s);s.setEnabled(false);
    }
    static void orderedWantedTokensWinAndUnwantedDoesNotCapture()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var first=holder(1);var second=holder(2);var unwanted=holder(3);
        var targets=new ArrayList<>(List.of(idle(first,1,64),idle(second,2,64),idle(unwanted,3,64)));
        long epoch=number(s,"epoch");var initial=frame(s,targets,Set.of(first),true,new LodMeshSource.Demand(epoch,Set.of(),List.of()),clock);
        check(initial.leaves().size()==3&&initial.meshes().isEmpty(),"controlled metadata registration eagerly copied raw");
        var order=new ArrayList<Integer>();
        targets.set(0,new DhLodMeshes.ActiveCapture(pos(1),first,0,64,false,()->{order.add(1);return true;}));
        targets.set(1,new DhLodMeshes.ActiveCapture(pos(2),second,999,64,false,()->{order.add(2);return true;}));
        targets.set(2,new DhLodMeshes.ActiveCapture(pos(3),unwanted,-999,64,false,()->{throw new AssertionError("unrequested active offscreen leaf captured raw");}));
        var demand=new LodMeshSource.Demand(epoch,Set.of(),List.of(leaf(s,second).token(),leaf(s,first).token()));
        clock.addAndGet(DhCaptureRetryPolicy.POLL);frame(s,targets,Set.of(first),true,demand,clock);
        check(order.equals(List.of(2,1)),"frame batch changed renderer demand order or failed to use idle capacity");
        clock.addAndGet(DhCaptureRetryPolicy.POLL);frame(s,targets,Set.of(first),true,demand,clock);
        check(order.equals(List.of(2,1)),"later requested token could not progress past in-flight first choice");withinCap(s);s.setEnabled(false);
    }
    static void metadataBoundsAndLayoutValidation()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);long epoch=number(s,"epoch");frame(s,List.of(),Set.of(),true,new LodMeshSource.Demand(epoch,Set.of(),List.of()),clock);
        check(capture(s,pos(1),ByteBuffer.allocateDirect(63))==null,"malformed native layout entered metadata set");
        for(int i=0;i<4100;i++){var ticket=capture(s,pos(i),ByteBuffer.allocateDirect(64));check(ticket!=null&&ticket.chargedBytes==0,"unrequested native upload admitted payload");DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(holder(i)));}
        check(identities(s).size()<=4096&&number(s,"bytes")==0&&number(s,"pending")==0,"metadata or raw pool grew unbounded");
        check(((Map<?,?>)field(DhLodMeshes.class,"generations").get(s)).size()<=4096,"generation history grew unbounded");withinCap(s);s.setEnabled(false);
    }
    static void metadataReservationsKeepPayloadContracts()throws Exception{
        var p=new DhCaptureRetryPolicy();check(p.reserve(1,0,0,T0)==null,"zero payload reservation changed legacy admission");
        var ticket=p.reserveMetadata(1,T0);check(ticket!=null&&ticket.kind==DhCaptureRetryPolicy.Kind.METADATA&&p.reservedBytes()==0&&p.inFlight()==1,"metadata ticket consumed raw allowance or bypassed in-flight count");
        var second=p.reserveMetadata(2,T0+1);check(second!=null,"metadata frame batch stayed globally serialized");p.finish(second,true,T0+1);check(p.claim(1,64,T0+2)==ticket,"metadata claim lost successful upload's measured raw size");
        p.finish(ticket,true,T0+3);p.finish(ticket,true,T0+4);check(p.reservedBytes()==0&&p.inFlight()==0,"metadata completion charged/released twice");
        var raw=p.reserve(1,-1,64,T0+DhCaptureRetryPolicy.POLL);check(raw!=null&&raw.reserved==64,"metadata discovery failed to record actual size for later raw request");p.finish(raw,false,T0+DhCaptureRetryPolicy.POLL+1);
    }
    static void framePublicationHoldsChargeUntilNextLeaseAcknowledgement()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var h=holder(99);DhLodMeshes.completed(capture(s,pos(99),ByteBuffer.allocateDirect(64)),CompletableFuture.completedFuture(h));
        long epoch=number(s,"epoch"),token=leaf(s,h).token();
        var published=frame(s,List.of(idle(h,99,64)),Set.of(h),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(token),Set.of()),clock);
        check(published.meshes().size()==1,"publication race setup did not deliver raw Frame");
        // The renderer queues the Frame after snapshot returns, so its new lease has not arrived yet.
        DhLodMeshes.closed(h);check(number(s,"bytes")==64,"native close released raw charge before renderer could acknowledge a new Frame lease");
        frame(s,List.of(),Set.of(),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(),Set.of(token)),clock);
        check(number(s,"bytes")==64,"first post-publication demand did not retain worker payload");
        frame(s,List.of(),Set.of(),true,new LodMeshSource.Demand(epoch,Set.of(),List.of(),Set.of()),clock);
        check(number(s,"bytes")==0,"explicit lease acknowledgement did not release closed raw Frame");withinCap(s);s.setEnabled(false);
    }
    static void initialEmptyDemandNeverUsesLegacyRawAdmission()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var h=holder(99);var calls=new AtomicInteger();
        var target=new DhLodMeshes.ActiveCapture(pos(99),h,0,64,false,()->{calls.incrementAndGet();return true;});
        var first=frame(s,List.of(target),Set.of(h),true,LodMeshSource.Demand.empty(),clock);
        check(first.leaves().size()==1&&calls.get()==0,"initial epoch-unknown controlled caller started legacy raw recapture");
        var ticket=capture(s,pos(100),ByteBuffer.allocateDirect(64));check(ticket!=null&&ticket.chargedBytes==0,"initial controlled caller admitted unsolicited raw before valid wanted demand");
        DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(holder(100)));check(number(s,"bytes")==0,"initial controlled metadata completion acquired raw bytes");withinCap(s);s.setEnabled(false);
    }
    static void actualProviderAndPlannerJoinedCpuContract()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);long epoch=number(s,"epoch");
        frame(s,List.of(),Set.of(),true,LodMeshSource.Demand.empty(),clock);
        var nearOffscreen=holder(1);var farVisible=holder(99);var capturedVisible=holder(99);
        var nearMetadata=capture(s,pos(1),ByteBuffer.allocateDirect(64));var farMetadata=capture(s,pos(99),ByteBuffer.allocateDirect(64));
        check(nearMetadata.chargedBytes==0&&farMetadata.chargedBytes==0,"joined setup admitted raw before wanted demand");
        DhLodMeshes.completed(nearMetadata,CompletableFuture.completedFuture(nearOffscreen));DhLodMeshes.completed(farMetadata,CompletableFuture.completedFuture(farVisible));
        var targets=new ArrayList<>(List.of(idle(nearOffscreen,1,64),idle(farVisible,99,64)));
        var metadata=frame(s,targets,Set.of(farVisible),true,LodMeshSource.Demand.empty(),clock);
        check(metadata.leaves().size()==2&&metadata.meshes().isEmpty(),"actual provider metadata was restricted to raw payloads");
        var actualCut=new DhCapturePlannerDriver(1,2);var initial=actualCut.acceptCpuPlan(metadata,Set.of(),0,0);long wanted=leaf(s,farVisible).token();
        check(initial.wanted().equals(List.of(wanted))&&initial.published().isEmpty(),"actual cut did not prioritize visible metadata without pretending it ready");
        var dispatches=new AtomicInteger();targets.set(1,new DhLodMeshes.ActiveCapture(pos(99),farVisible,999,64,false,()->{
            try{check(!Thread.holdsLock(lock(s)),"joined native reload dispatched under provider lock");dispatches.incrementAndGet();var ticket=capture(s,pos(99),ByteBuffer.allocateDirect(64));check(ticket!=null&&ticket.chargedBytes==64,"actual planner demand could not acquire provider raw capacity");DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(capturedVisible));DhLodMeshes.closed(farVisible);return true;}catch(Exception error){throw new RuntimeException(error);}
        }));
        var requested=new LodMeshSource.Demand(epoch,Set.of(),initial.wanted(),Set.of());clock.addAndGet(DhCaptureRetryPolicy.POLL);frame(s,targets,Set.of(farVisible),true,requested,clock);
        check(dispatches.get()==1,"joined renderer wanted tokens did not drive actual retry path");
        targets.set(1,idle(capturedVisible,99,64));clock.addAndGet(DhCaptureRetryPolicy.POLL);var payload=frame(s,targets,Set.of(capturedVisible),true,requested,clock);
        check(payload.meshes().size()==1&&payload.meshes().get(0).bytes()==64,"joined retry did not deliver a real owned payload");
        long uploaded=payload.meshes().get(0).token();var pending=actualCut.acceptCpuPlan(payload,Set.of(),0,0);
        check(pending.wanted().equals(List.of(uploaded))&&pending.published().isEmpty(),"actual cut lost the newly captured native generation before GPU acknowledgement");
        // Only GPU residency is simulated; provider acknowledgements and planner publication are real.
        var fakeGpuResidents=Set.of(uploaded);var ack=new LodMeshSource.Demand(epoch,fakeGpuResidents,pending.wanted(),Set.of());clock.addAndGet(DhCaptureRetryPolicy.POLL);
        var released=frame(s,targets,Set.of(capturedVisible),true,ack,clock);var ready=actualCut.acceptCpuPlan(released,fakeGpuResidents,0,0);
        check(released.meshes().isEmpty()&&released.capturedBytes()==0&&released.leaves().size()==2&&ready.published().equals(fakeGpuResidents),"GPU ack released native identity or prevented actual planner ready publication");
        var stable=frame(s,targets,Set.of(capturedVisible),true,ack,clock);check(actualCut.acceptCpuPlan(stable,fakeGpuResidents,0,0).published().equals(fakeGpuResidents),"payload-less GPU identity did not stay published");
        var changed=holder(99);var newMetadata=capture(s,pos(99),ByteBuffer.allocateDirect(64));check(newMetadata.chargedBytes==0,"resident native replacement eagerly captured unsolicited raw");
        DhLodMeshes.completed(newMetadata,CompletableFuture.completedFuture(changed));DhLodMeshes.closed(capturedVisible);targets.set(1,idle(changed,99,64));
        var changedFrame=frame(s,targets,Set.of(changed),true,ack,clock);var changedPlan=actualCut.acceptCpuPlan(changedFrame,fakeGpuResidents,0,0);long changedToken=leaf(s,changed).token();
        check(changedFrame.meshes().isEmpty()&&changedToken!=uploaded&&changedPlan.wanted().equals(List.of(changedToken))&&changedPlan.published().isEmpty(),"old GPU token survived native generation change or new payload-less native token vanished from wanted");
        DhLodMeshes.closed(changed);var closedFrame=frame(s,List.of(idle(nearOffscreen,1,64)),Set.of(),true,ack,clock);var closedPlan=actualCut.acceptCpuPlan(closedFrame,fakeGpuResidents,0,0);
        check(!closedPlan.published().contains(uploaded)&&!closedPlan.wanted().contains(changedToken),"closed native generation retained planner publication authority");withinCap(s);s.setEnabled(false);
        System.out.println("DH_CAPTURE_PLANNER_JOINED_CPU_PASS metadata->actual wanted->raw retry->fake GPU ack->raw release/native publication->generation/close retirement; no GPU rendering proof");
    }
    static void activeFullCacheIsProtected()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var cached=fill(s);var targets=new ArrayList<DhLodMeshes.ActiveCapture>();var calls=new AtomicInteger();
        for(int i=0;i<4;i++)targets.add(new DhLodMeshes.ActiveCapture(pos(i),cached.get(i),i,24*MIB,false,()->{calls.incrementAndGet();return true;}));
        targets.add(new DhLodMeshes.ActiveCapture(pos(100),holder(100),-1,64,false,()->{calls.incrementAndGet();return true;}));
        targets.add(new DhLodMeshes.ActiveCapture(pos(101),holder(101),-2,96*MIB+64,false,()->{calls.incrementAndGet();return true;}));
        clock.set(T0+10_000_000_000L);s.refreshCaptures(targets,clock.get());s.refreshCaptures(targets,clock.addAndGet(10_000_000_000L));
        check(calls.get()==0&&copies(s).size()==4&&number(s,"bytes")==96*MIB,"active or oversized admission evicted useful copies");withinCap(s);s.setEnabled(false);
    }
    static List<DhLodMeshes.ActiveCapture> jobs(DhLodMeshes s,List<LodBufferContainer> holders,AtomicBoolean[] flying,AtomicInteger calls){
        var targets=new ArrayList<DhLodMeshes.ActiveCapture>();
        for(int i=0;i<holders.size();i++){int index=i;targets.add(new DhLodMeshes.ActiveCapture(pos(100+i),holders.get(i),i,64,flying[i].get(),()->{calls.incrementAndGet();flying[index].set(true);return true;},flying[index]::get));}
        return targets;
    }
    static void requestBoundAndLateCancellation()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var holders=new ArrayList<LodBufferContainer>();var calls=new AtomicInteger();var flying=new AtomicBoolean[5];
        for(int i=0;i<5;i++){holders.add(holder(100+i));flying[i]=new AtomicBoolean();}
        s.refreshCaptures(jobs(s,holders,flying,calls),clock.get());s.refreshCaptures(jobs(s,holders,flying,calls),clock.addAndGet(1));check(calls.get()==4,"frame batch failed to fill four slots or exceeded the in-flight cap");
        for(int i=1;i<=4;i++){clock.set(T0+i*DhCaptureRetryPolicy.POLL);s.refreshCaptures(jobs(s,holders,flying,calls),clock.get());}
        check(calls.get()==4&&policy(s).inFlight()==4&&policy(s).reservedBytes()==256,"retry queue bound/reservation mismatch");withinCap(s);
        var p=capture(s,pos(100),ByteBuffer.allocateDirect(64));check(p!=null,"reserved capture not admitted");
        check(number(s,"pending")==64&&policy(s).reservedBytes()==192,"claim did not transfer reservation to actual pending bytes");
        var future=new CompletableFuture<LodBufferContainer>();DhLodMeshes.completed(p,future);withinCap(s);
        s.setEnabled(false);future.complete(holder(200));DhLodMeshes.cancelled(p);DhLodMeshes.cancelled(p);
        check(number(s,"pending")==0&&number(s,"bytes")==0&&policy(s).inFlight()==0&&policy(s).reservedBytes()==0&&copies(s).isEmpty(),"disable/late completion/cancel made accounting negative or resurrected data");
    }
    static void failedAndUnclaimedRequestsBackOff()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var calls=new AtomicInteger();var h=holder(100);
        var failed=new DhLodMeshes.ActiveCapture(pos(100),h,0,64,false,()->{calls.incrementAndGet();return false;});
        s.refreshCaptures(List.of(failed),clock.get());s.refreshCaptures(List.of(failed),clock.addAndGet(DhCaptureRetryPolicy.POLL));check(calls.get()==1,"immediate retry loop after native refusal");
        clock.set(T0+2_000_000_000L);s.refreshCaptures(List.of(failed),clock.get());check(calls.get()==2,"native refusal never retried after backoff");withinCap(s);s.setEnabled(false);
        clock.set(T0);s=source(clock);var unclaimed=new DhLodMeshes.ActiveCapture(pos(100),h,0,64,false,()->true);
        s.refreshCaptures(List.of(unclaimed),clock.get());check(policy(s).reservedBytes()==64,"unclaimed request missing reservation");
        clock.addAndGet(1_000_000_001L);s.refreshCaptures(List.of(unclaimed),clock.get());check(policy(s).reservedBytes()==0&&policy(s).inFlight()==0,"finished native job with rejected tap kept reservation forever");withinCap(s);s.setEnabled(false);
    }
    static void inactiveFinishedJobDoesNotBlockTheQueue()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);
        var vanished=new DhLodMeshes.ActiveCapture(pos(100),holder(100),0,64,false,()->true);
        s.refreshCaptures(List.of(vanished),clock.get());check(policy(s).inFlight()==1,"missing queued-job setup");
        clock.addAndGet(2_000_000_001L);s.refreshCaptures(List.of(),clock.get());
        check(policy(s).inFlight()==0&&policy(s).reservedBytes()==0,"a no-longer-selected finished native job blocked all later recapture");s.setEnabled(false);
    }
    static void staleWorldSelectionDoesNotDispatch()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);long epoch=number(s,"epoch");var calls=new AtomicInteger();
        var old=new DhLodMeshes.ActiveCapture(pos(100),holder(100),0,64,false,()->{calls.incrementAndGet();return true;});
        // Real owner change observes the absent native render world and clears pending/copy/retry state.
        s.setEnabled(true);s.refreshCaptures(List.of(old),clock.get(),epoch);
        check(calls.get()==0&&policy(s).inFlight()==0&&policy(s).reservedBytes()==0,"old-world selection dispatched a new native job");s.setEnabled(false);
    }
    static void telemetrySeparatesDemandAndOwnedBytes()throws Exception{
        var clock=new AtomicLong(T0);var s=source(clock);var active=holder(1);var inactive=holder(2);
        DhLodMeshes.completed(capture(s,pos(1),ByteBuffer.allocateDirect(64)),CompletableFuture.completedFuture(active));
        DhLodMeshes.completed(capture(s,pos(2),ByteBuffer.allocateDirect(64)),CompletableFuture.completedFuture(inactive));
        var selected=List.of(new DhLodMeshes.ActiveCapture(pos(1),active,0,64,false,()->false),
                new DhLodMeshes.ActiveCapture(pos(3),holder(3),1,128,false,()->false),
                new DhLodMeshes.ActiveCapture(pos(4),holder(4),2,-1,false,()->false));
        s.refreshCaptures(selected,clock.get());String log=dev.comfyfluffy.caustica.CausticaMod.LOGGER.lastInfo;
        check(log.contains("activeKnownBytes=192 activeUnknownNodes=1 activeEstimatedTriangles=6 activeOwnedBytes=64 inactiveOwnedBytes=64"),"demand telemetry missing or combined active/inactive data: "+log);
        withinCap(s);s.setEnabled(false);
    }
    static void visibleNativeLeafCanSupplyReflectionColumnsWithoutTriangleDemand() throws Exception {
        var clock = new AtomicLong(T0);
        var source = source(clock);
        var visible = holder(1);
        var hidden = holder(2);
        var resident = holder(3);
        var leased = holder(4);
        var replacement = holder(1);
        var calls = new AtomicInteger();
        var visibleTarget = new DhLodMeshes.ActiveCapture(pos(1), visible, 100, 64, false, () -> {
            try {
                check(!Thread.holdsLock(lock(source)), "column refresh ran under the provider lock");
                calls.incrementAndGet();
                var owner = owner(source);
                DhLodMeshes.beginBuild(pos(1), owner);
                try (var columns = ColumnRenderSource.createEmpty(pos(1), 4, -64)) {
                    long canopy = RenderDataPointUtil.createDataPoint(28, 24, 0xff695378, 9, 3, 13);
                    columns.renderDataContainer.set(0, canopy);
                    columns.markNotEmpty();
                    DhLodMeshes.shadowColumns(columns, owner);
                }
                var payload = DhLodMeshes.copyBeforeUpload(pos(1), owner,
                        new ArrayList<>(List.of(ByteBuffer.allocateDirect(64))), new ArrayList<>());
                check(payload != null && payload.chargedBytes == 0 && payload.opaque == null,
                        "column-only refresh copied triangle bytes");
                DhLodMeshes.completed(payload, CompletableFuture.completedFuture(replacement));
                DhLodMeshes.closed(visible);
                return true;
            } catch (Exception error) {
                throw new RuntimeException(error);
            }
        });
        var targets = List.of(visibleTarget,
                unavailableForColumnRefresh(hidden, 2),
                unavailableForColumnRefresh(resident, 3),
                unavailableForColumnRefresh(leased, 4));
        var visibleTiles = Set.of(visible, resident, leased);
        long epoch = number(source, "epoch");
        frame(source, targets, visibleTiles, true, new LodMeshSource.Demand(epoch, Set.of(), List.of()), clock);
        var demand = new LodMeshSource.Demand(epoch, Set.of(leaf(source, resident).token()), List.of(),
                Set.of(leaf(source, leased).token()), true);
        clock.addAndGet(DhCaptureRetryPolicy.POLL);
        frame(source, targets, Set.of(), false, demand, clock);
        check(calls.get() == 0, "unknown native visibility queued a reflection refresh");
        clock.addAndGet(DhCaptureRetryPolicy.POLL);
        frame(source, targets, visibleTiles, true, demand, clock);
        check(calls.get() == 1, "visible fine leaf without triangle demand never queued reflection columns");

        clock.addAndGet(DhCaptureRetryPolicy.POLL);
        var accepted = frame(source, List.of(idle(replacement, 1, 64)), Set.of(replacement), true, demand, clock);
        check(accepted.meshes().isEmpty() && accepted.capturedBytes() == 0 && accepted.shadowLeaves().size() == 1,
                "column refresh was lost or entered the raw mesh pool");
        var shadow = accepted.shadowLeaves().get(0);
        check(shadow.leaf().token() == accepted.leaves().get(0).token() && shadow.volume().reflectionWords() > 0,
                "reflection page did not belong to the uploaded native generation");
        withinCap(source);
        source.setEnabled(false);
    }

    private static DhLodMeshes.ActiveCapture unavailableForColumnRefresh(LodBufferContainer holder, int index) {
        return new DhLodMeshes.ActiveCapture(pos(index), holder, index, 64, false,
                () -> { throw new AssertionError("ineligible leaf queued a column refresh"); });
    }

    public static void main(String[] args)throws Exception{
        visibleNativeLeafCanSupplyReflectionColumnsWithoutTriangleDemand();
        metadataSurvivesFullPayloadPool();
        wantedPayloadEscapesActiveOffscreenPool();metadataOrderingCloseAndEpoch();unknownSizeBootstrapsWithoutFakeLeafOrPayloadCharge();staleDemandDoesNotReleasePayload();leasesSurviveNativeCloseAndReplacement();knownEmptyMetadataCanBecomeExplicitEmptyPayload();
        orderedWantedTokensWinAndUnwantedDoesNotCapture();metadataBoundsAndLayoutValidation();metadataReservationsKeepPayloadContracts();
        framePublicationHoldsChargeUntilNextLeaseAcknowledgement();
        initialEmptyDemandNeverUsesLegacyRawAdmission();
        actualProviderAndPlannerJoinedCpuContract();
        inactiveCacheRecovers();activeFullCacheIsProtected();requestBoundAndLateCancellation();failedAndUnclaimedRequestsBackOff();inactiveFinishedJobDoesNotBlockTheQueue();staleWorldSelectionDoesNotDispatch();telemetrySeparatesDemandAndOwnedBytes();
        System.out.println("DH_CAPTURE_RETRY_CONTRACTS_PASS metadata/full96MiB starvation; ordered wanted/visibility; GPU ack and worker leases; native close/replacement; unknown bootstrap/exact empty; generation/epoch/cancel; metadata bounds/layout; legacy retry/rate/inflight/cap; outside-lock synchronous completion");
    }
}
