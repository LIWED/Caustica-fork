package dev.comfyfluffy.caustica.compat.dh;

import java.util.*;

/** Render/provider-lock owned admission state. No DH, file, executor or GPU dependency. */
final class DhCaptureRetryPolicy {
    static final long LIMIT=96L*1024*1024,GRACE=2_000_000_000L,POLL=250_000_000L;
    static final long FRAME_POLL=16_000_000L,FRAME_BYTES=8L*1024*1024;
    static final int MAX_IN_FLIGHT=4,MAX_TRACKED=8192;
    private static final long UNKNOWN_BYTES=8L*1024*1024;
    enum Kind { PAYLOAD, METADATA, REFLECTION_COLUMNS }

    static final class Ticket {
        final long pos,started;
        final Kind kind;
        long reserved;
        boolean claimed;
        Ticket(long pos, long started, long reserved, Kind kind) {
            this.pos = pos;
            this.started = started;
            this.reserved = reserved;
            this.kind = kind;
        }
    }
    private static final class State {
        long measuredBytes=-1,nextAttempt,lastSeen;
        int failures;
        Ticket flight;
    }
    private final Map<Long,State> states=new HashMap<>();
    private long nextPoll,reservedBytes,requestFrame=Long.MIN_VALUE,requestBytes;
    private long nextReflectionRequest = Long.MIN_VALUE;
    private int requestsThisFrame;
    private int inFlight;
    long requested,capacityBlocked,completed;
    long reflectionRequested, reflectionCompleted;

    boolean pollDue(long now){if(now<nextPoll)return false;nextPoll=now+FRAME_POLL;return true;}
    long reservedBytes(){return reservedBytes;}
    int inFlight(){return inFlight;}
    private State state(long pos,long now){
        State s=states.get(pos);
        if(s==null&&states.size()<MAX_TRACKED){s=new State();s.lastSeen=now;states.put(pos,s);}
        return s;
    }
    void observe(Set<Long> active,long now){
        for(var it=states.entrySet().iterator();it.hasNext();){var e=it.next();var s=e.getValue();
            if(active.contains(e.getKey()))s.lastSeen=now;
            else if(s.flight==null&&now-s.lastSeen>=GRACE)it.remove();
        }
    }
    void noteSize(long pos,long size,long now){var s=state(pos,now);if(s!=null)s.measuredBytes=size;}
    Ticket reserve(long pos,long observedBytes,long available,long now){
        return reserve(pos,observedBytes,available,now,Kind.PAYLOAD);
    }
    /** Zero reservation means metadata discovery, never an empty native mesh. */
    Ticket reserveMetadata(long pos,long now){return reserve(pos,0,0,now,Kind.METADATA);}

    boolean reflectionDue(long now) {
        return inFlight == 0 && now >= nextReflectionRequest;
    }

    void deferReflectionCheck(long now) {
        nextReflectionRequest = now + POLL;
    }

    Ticket reserveReflectionColumns(long pos, long now) {
        if (!reflectionDue(now)) return null;
        Ticket ticket = reserve(pos, 0, 0, now, Kind.REFLECTION_COLUMNS);
        if (ticket != null) {
            deferReflectionCheck(now);
            reflectionRequested++;
        }
        return ticket;
    }

    private Ticket reserve(long pos,long observedBytes,long available,long now,Kind kind){
        State s=state(pos,now);
        if(s==null||s.flight!=null||now<s.nextAttempt||inFlight>=MAX_IN_FLIGHT)return null;
        long frame=Math.floorDiv(now,FRAME_POLL);
        if(frame!=requestFrame){requestFrame=frame;requestsThisFrame=0;requestBytes=0;}
        if(requestsThisFrame>=MAX_IN_FLIGHT)return null;
        long cost=observedBytes>=0?observedBytes:s.measuredBytes>=0?s.measuredBytes:UNKNOWN_BYTES;
        if(kind==Kind.PAYLOAD&&(cost<=0||cost>LIMIT||cost>available)){capacityBlocked++;return null;}
        // One larger valid mesh may own its frame; it must not starve behind an8MiB cap.
        if(requestsThisFrame>0&&requestBytes+cost>FRAME_BYTES)return null;
        Ticket t=new Ticket(pos,now,cost,kind);s.flight=t;reservedBytes+=cost;inFlight++;requested++;requestsThisFrame++;requestBytes+=cost;return t;
    }
    Ticket claim(long pos,long size,long now){
        var s=state(pos,now);if(s==null)return null;s.measuredBytes=size;
        Ticket t=s.flight;
        if(t!=null&&!t.claimed){reservedBytes-=t.reserved;t.reserved=0;t.claimed=true;return t;}
        return null;
    }
    void finish(Ticket t,boolean success,long now){
        if(t==null)return;State s=states.get(t.pos);if(s==null||s.flight!=t)return;
        reservedBytes-=t.reserved;t.reserved=0;inFlight--;s.flight=null;
        if(success){
            s.failures=0;s.nextAttempt=0;completed++;
            if (t.kind == Kind.REFLECTION_COLUMNS) reflectionCompleted++;
        }
        else{s.failures=Math.min(s.failures+1,5);s.nextAttempt=now+Math.min(30_000_000_000L,1_000_000_000L<<s.failures);}
    }
    void expireUnclaimed(long pos,boolean nativeInFlight,long now){
        State s=states.get(pos);if(s!=null&&s.flight!=null&&!s.flight.claimed&&!nativeInFlight&&now-s.flight.started>=1_000_000_000L)finish(s.flight,false,now);
    }
    boolean current(Ticket t){var s=states.get(t.pos);return s!=null&&s.flight==t;}
    void clear(){states.clear();reservedBytes=0;inFlight=0;nextPoll=0;requestFrame=Long.MIN_VALUE;requestsThisFrame=0;requestBytes=0;nextReflectionRequest=Long.MIN_VALUE;}
}
