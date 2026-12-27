package dev.comfyfluffy.caustica.compat.dh;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class DhCaptureRetryPolicyTest {
    @Test void reservationsIncludeQueuedWorkAndStayRateBounded(){
        var p=new DhCaptureRetryPolicy();long now=10_000_000_000L;
        for(int i=0;i<4;i++)assertNotNull(p.reserve(i,64,1024,now+i*DhCaptureRetryPolicy.POLL));
        assertEquals(256,p.reservedBytes());assertEquals(4,p.inFlight());
        assertNull(p.reserve(9,64,1024,now+4*DhCaptureRetryPolicy.POLL));
    }
    @Test void capacityAndOversizeDoNotStartNativeWork(){
        var p=new DhCaptureRetryPolicy();assertNull(p.reserve(1,64,63,0));
        assertNull(p.reserve(2,DhCaptureRetryPolicy.LIMIT+1,DhCaptureRetryPolicy.LIMIT,0));
        assertEquals(0,p.inFlight());assertEquals(0,p.reservedBytes());assertEquals(0,p.requested);
    }
    @Test void claimTransfersReservationAndFailureBacksOff(){
        var p=new DhCaptureRetryPolicy();var t=p.reserve(1,64,1024,0);
        assertSame(t,p.claim(1,64,1));assertEquals(0,p.reservedBytes());assertEquals(1,p.inFlight());
        p.finish(t,false,2);p.finish(t,false,3);assertEquals(0,p.inFlight());
        assertNull(p.reserve(1,64,1024,1_999_999_999L));assertNotNull(p.reserve(1,64,1024,2_000_000_002L));
    }
    @Test void clearingPreventsLateTicketFromChangingNewAccounting(){
        var p=new DhCaptureRetryPolicy();var old=p.reserve(1,64,1024,0);p.clear();
        var fresh=p.reserve(1,128,1024,1);p.finish(old,true,2);
        assertTrue(p.current(fresh));assertEquals(128,p.reservedBytes());assertEquals(1,p.inFlight());
    }
    @Test void metadataDiscoveryHasNoPayloadReservationButKeepsFrameAndConcurrencyLimits(){
        var p=new DhCaptureRetryPolicy();long now=10_000_000_000L;
        assertNull(p.reserve(1,0,0,now));
        var first=p.reserveMetadata(1,now);assertNotNull(first);assertEquals(DhCaptureRetryPolicy.Kind.METADATA,first.kind);
        assertNotNull(p.reserveMetadata(2,now+1));assertEquals(0,p.reservedBytes());
        for(int i=2;i<4;i++)assertNotNull(p.reserveMetadata(i+1,now+i*DhCaptureRetryPolicy.POLL));
        assertEquals(4,p.inFlight());assertNull(p.reserveMetadata(9,now+4*DhCaptureRetryPolicy.POLL));
        assertSame(first,p.claim(1,64,now+1));p.finish(first,true,now+2);p.finish(first,true,now+3);
        assertEquals(0,p.reservedBytes());assertEquals(3,p.inFlight());
        var raw=p.reserve(1,-1,64,now+4*DhCaptureRetryPolicy.POLL);assertNotNull(raw);assertEquals(64,raw.reserved);
    }
    @Test void synchronousCompletionCannotBypassFourRequestFrameBudget(){
        var p=new DhCaptureRetryPolicy();long now=10_000_000_000L;
        for(int i=0;i<4;i++){var t=p.reserve(i,64,1024,now);assertNotNull(t);p.finish(t,true,now);}
        assertNull(p.reserve(9,64,1024,now+1));
        assertNotNull(p.reserve(9,64,1024,now+DhCaptureRetryPolicy.FRAME_POLL));
    }
    @Test void reflectionRefreshUsesAnIdleSlotAndStaysPacedAfterInlineCompletion() {
        var policy = new DhCaptureRetryPolicy();
        long now = 10_000_000_000L;
        var mesh = policy.reserve(1, 64, 1024, now);
        assertNotNull(mesh);
        assertNull(policy.reserveReflectionColumns(2, now));
        policy.finish(mesh, true, now);

        var columns = policy.reserveReflectionColumns(2, now);
        assertNotNull(columns);
        assertEquals(DhCaptureRetryPolicy.Kind.REFLECTION_COLUMNS, columns.kind);
        assertEquals(0, policy.reservedBytes());
        assertSame(columns, policy.claim(2, 64, now));
        assertNull(policy.reserveReflectionColumns(3, now + DhCaptureRetryPolicy.POLL));
        policy.finish(columns, true, now);

        assertNull(policy.reserveReflectionColumns(3, now + DhCaptureRetryPolicy.POLL - 1));
        long next = now + DhCaptureRetryPolicy.POLL;
        var nextColumns = policy.reserveReflectionColumns(3, next);
        assertNotNull(nextColumns);
        assertEquals(2, policy.reflectionRequested);
        assertEquals(1, policy.reflectionCompleted);
        policy.finish(nextColumns, true, next);

        long emptyCheck = next + DhCaptureRetryPolicy.POLL;
        assertTrue(policy.reflectionDue(emptyCheck));
        policy.deferReflectionCheck(emptyCheck);
        assertFalse(policy.reflectionDue(emptyCheck + DhCaptureRetryPolicy.FRAME_POLL));
    }
    @Test void byteBudgetPersistsAfterSynchronousCompletionAndLargeMeshCanOwnNextFrame(){
        var p=new DhCaptureRetryPolicy();long now=10_000_000_000L,mib=1024L*1024;
        var first=p.reserve(1,6*mib,DhCaptureRetryPolicy.LIMIT,now);assertNotNull(first);p.finish(first,true,now);
        assertNull(p.reserve(2,3*mib,DhCaptureRetryPolicy.LIMIT,now+1));
        long next=now+DhCaptureRetryPolicy.FRAME_POLL;
        var large=p.reserve(3,12*mib,DhCaptureRetryPolicy.LIMIT,next);assertNotNull(large);
        assertNull(p.reserve(4,64,DhCaptureRetryPolicy.LIMIT,next));assertEquals(1,p.inFlight());
    }
}
