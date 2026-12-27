package dev.comfyfluffy.caustica.compat.dh;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/** Generation-time six-face metadata only: independent of RT enablement, raw capture and GPU residency. */
public final class DhSurfaceShade {
    private static final int LIMIT=16_384;
    private static final AtomicLong SERIAL=new AtomicLong();
    private static final ThreadLocal<Build> BUILD=new ThreadLocal<>();
    private static final Map<Object,Registry> LEVELS=new WeakHashMap<>();
    private static final Map<Object,WeakReference<Object>> UNIFORMS=new WeakHashMap<>();
    private static final Set<Object> CLOSED=Collections.newSetFromMap(new WeakHashMap<>());
    private record Entry(long serial,float[] shade) {}
    private static final class Registry {
        final Map<Object,Entry> containers=new WeakHashMap<>();
    }
    private static final class Build {
        final long pos;final WeakReference<Object> owner;
        final float[] shade={Float.NaN,Float.NaN,Float.NaN,Float.NaN,Float.NaN,Float.NaN};
        boolean conflict;
        Build(long pos,Object owner){this.pos=pos;this.owner=new WeakReference<>(owner);}
    }
    public static final class Ticket {
        final long pos,serial;final WeakReference<Object> owner;final float[] shade;
        Ticket(Build b){pos=b.pos;serial=SERIAL.incrementAndGet();owner=b.owner;shade=b.shade.clone();}
    }
    private DhSurfaceShade() {}
    public static void begin(long pos,Object owner){BUILD.set(new Build(pos,owner));}
    public static void shade(int face,float value){
        var b=BUILD.get();if(b==null||face<0||face>=6)return;
        if(Float.isFinite(b.shade[face])&&Float.floatToIntBits(b.shade[face])!=Float.floatToIntBits(value))b.conflict=true;
        b.shade[face]=value;
    }
    public static Ticket finish(long pos,Object owner){
        var b=BUILD.get();BUILD.remove();
        if(b==null||b.pos!=pos||b.owner.get()!=owner||b.conflict)return null;
        for(float v:b.shade)if(!Float.isFinite(v)||v<=0||v>1.001f)return null;
        return new Ticket(b);
    }
    public static void completed(Ticket ticket,CompletableFuture<?> future){
        beforePublish(ticket,future);
    }
    private static final class ReadyFuture<T> extends CompletableFuture<T> {
        final CompletableFuture<T> original;
        ReadyFuture(CompletableFuture<T> original){this.original=original;}
        @Override public boolean cancel(boolean interrupt){return original.cancel(interrupt)&&super.cancel(interrupt);}
    }
    /** Caller observes the container only after its exact metadata, preserving native cancellation. */
    public static <T> CompletableFuture<T> beforePublish(Ticket ticket,CompletableFuture<T> future){
        if(ticket==null||future==null)return future;
        var ready=new ReadyFuture<T>(future);
        future.whenComplete((container,error)->{
            try{record(ticket,container,error);}
            finally{if(error==null)ready.complete(container);else ready.completeExceptionally(error);}
        });
        return ready;
    }
    private static void record(Ticket ticket,Object container,Throwable error){
        Object owner=ticket.owner.get();if(error!=null||container==null||owner==null)return;
        synchronized(LEVELS){
            if(CLOSED.contains(container))return;
            var r=LEVELS.computeIfAbsent(owner,k->new Registry());var previous=r.containers.get(container);
            if(previous!=null&&previous.serial>ticket.serial)return;
            if(previous==null&&r.containers.size()>=LIMIT)r.containers.remove(r.containers.keySet().iterator().next());
            r.containers.put(container,new Entry(ticket.serial,ticket.shade));
        }
    }
    public static void uniform(Object uniform,Object container){
        synchronized(LEVELS){if(UNIFORMS.size()>=LIMIT&&!UNIFORMS.containsKey(uniform))UNIFORMS.remove(UNIFORMS.keySet().iterator().next());UNIFORMS.put(uniform,new WeakReference<>(container));}
    }
    public static boolean matches(Object owner,Object uniform,float[] expected){
        synchronized(LEVELS){
            var r=LEVELS.get(owner);var ref=UNIFORMS.get(uniform);Object c=ref==null?null:ref.get();
            var value=r==null||c==null?null:r.containers.get(c);
            return value!=null&&Arrays.equals(value.shade,expected);
        }
    }
    public static boolean allContainersTrusted(Object owner, Iterable<?> containers, float[] expected) {
        if (owner == null || containers == null || expected == null) return false;
        synchronized (LEVELS) {
            var r = LEVELS.get(owner);
            if (r == null) return false;
            for (Object container : containers) {
                if (container == null) continue;
                var value = r.containers.get(container);
                if (value == null || !Arrays.equals(value.shade, expected)) return false;
            }
            return true;
        }
    }

    public static boolean allContainersTrusted(Object owner, java.util.function.IntFunction<?> containerAt, int count, float[] expected) {
        if (owner == null || containerAt == null || expected == null) return false;
        synchronized (LEVELS) {
            var r = LEVELS.get(owner);
            if (r == null) return false;
            for (int i = 0; i < count; i++) {
                Object container = containerAt.apply(i);
                if (container == null) continue;
                var value = r.containers.get(container);
                if (value == null || !Arrays.equals(value.shade, expected)) return false;
            }
            return true;
        }
    }
    public static void closed(Object container){
        synchronized(LEVELS){CLOSED.add(container);for(var r:LEVELS.values())r.containers.remove(container);}
    }
}
