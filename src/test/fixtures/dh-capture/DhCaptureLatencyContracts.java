package dev.comfyfluffy.caustica.compat.dh;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import static dev.comfyfluffy.caustica.compat.dh.DhCaptureRetryContracts.*;

/** Drives the actual provider; native generation/upload and GPU acknowledgement have zero fixture latency. */
public final class DhCaptureLatencyContracts {
    public static void main(String[] args)throws Exception {
        final int count=16;final long step=16_000_000L;
        var clock=new AtomicLong(T0);var source=source(clock);
        var targets=new ArrayList<DhLodMeshes.ActiveCapture>();
        var visible=Collections.newSetFromMap(new IdentityHashMap<com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer,Boolean>());
        for(int i=0;i<count;i++) {
            var holder=holder(i);visible.add(holder);final int index=i;
            targets.add(new DhLodMeshes.ActiveCapture(pos(i),holder,i,64,false,()->{
                try {
                    check(!Thread.holdsLock(lock(source)),"native callback under provider lock");
                    var ticket=capture(source,pos(index),ByteBuffer.allocateDirect(64));
                    check(ticket!=null&&ticket.chargedBytes==64,"wanted raw payload was not admitted");
                    DhLodMeshes.completed(ticket,CompletableFuture.completedFuture(holder));
                    return true;
                }catch(Exception failure){throw new RuntimeException(failure);}
            }));
        }
        var current=frame(source,targets,visible,true,LodMeshSource.Demand.empty(),clock);
        var resident=new HashSet<Long>();var arrived=new HashSet<Integer>();int frames=0;
        for(;frames<1000&&arrived.size()<count;frames++) {
            clock.addAndGet(step);
            var wanted=current.leaves().stream().map(LodMeshSource.Leaf::token).toList();
            current=frame(source,targets,visible,true,new LodMeshSource.Demand(current.epoch(),resident,wanted,Set.of()),clock);
            for(var mesh:current.meshes()){resident.add(mesh.token());arrived.add(mesh.originX());}
            withinCap(source);
        }
        long simulatedMillis=(clock.get()-T0)/1_000_000;
        System.out.println("visible="+count+" arrived="+arrived.size()+" frames="+frames+" simulatedMillis="+simulatedMillis+" nativeWorkMillis=0 gpuWorkMillis=0");
        source.setEnabled(false);
        check(arrived.size()==count,"eligible visible payloads never arrived");
        check(frames<=6,"global capture throttle delayed already-visible DH payloads despite zero native/GPU work");
    }
}
