package dev.comfyfluffy.caustica.rt.terrain;

import java.util.PriorityQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TerrainSchedulingTest {
    private static final class Copy implements TerrainUploadQueue.Upload {
        private final long bytes;
        private boolean current = true;
        private int submitted;
        private int discarded;

        Copy(long bytes) { this.bytes = bytes; }
        public long bytes() { return bytes; }
        public boolean current() { return current; }
        public void submit() { submitted++; }
        public void discard() { discarded++; }
    }

    @Test
    void catchUpTicksCannotEachRefillTheUploadBudget() {
        long last = 1_000_000_000L;
        assertFalse(TerrainUploadQueue.fallbackDue(last, last));
        assertFalse(TerrainUploadQueue.fallbackDue(last + 10_000_000L, last));
        assertTrue(TerrainUploadQueue.fallbackDue(last + 50_000_000L, last));
    }

    @Test
    void olderStreamingTasksEventuallyPrecedeUrgentWork() {
        var jobs = new PriorityQueue<RtWorkerPool.Job>();
        for (int i = 0; i < 3; i++) jobs.add(new RtWorkerPool.Job(i, false, () -> {}));
        jobs.add(new RtWorkerPool.Job(17, true, () -> {}));
        jobs.add(new RtWorkerPool.Job(3, true, () -> {}));
        for (long expected : new long[] {3, 0, 1, 17, 2}) assertEquals(expected, jobs.remove().sequence());
    }

    @Test
    void fifoCannotBeBypassedAndOversizedCopyMakesProgressAlone() {
        var queue = new TerrainUploadQueue();
        queue.beginPass(10);
        var first = new Copy(6);
        var second = new Copy(6);
        var large = new Copy(12);
        var small = new Copy(1);
        queue.offer(first);
        queue.offer(second);
        queue.offer(large);
        queue.offer(small);
        assertEquals(3, queue.pending());
        for (long bytes : new long[] {6, 6, 12, 1, 0}) assertEquals(bytes, queue.beginPass(10));
        for (Copy copy : new Copy[] {first, second, large, small}) assertEquals(1, copy.submitted);
    }

    @Test
    void cancelledEntriesConsumeNoBudgetAndTeardownReleasesExactlyOnce() {
        var queue = new TerrainUploadQueue();
        queue.beginPass(4);
        var stale = new Copy(5);
        var live = new Copy(4);
        var waiting = new Copy(2);
        queue.offer(new Copy(4));
        queue.offer(stale);
        queue.offer(live);
        queue.offer(waiting);
        stale.current = false;
        queue.beginPass(4);
        assertEquals(1, live.submitted);
        assertEquals(1, stale.discarded);
        waiting.current = false;
        queue.clear();
        queue.clear();
        var late = new Copy(1);
        late.current = false;
        queue.offer(late);
        assertEquals(0, queue.pending());
        assertEquals(1, late.discarded);
        assertEquals(1, waiting.discarded);
        assertEquals(0, late.submitted + waiting.submitted + stale.submitted);
    }

    @Test
    void simultaneousProducersShareOnePassAndZeroDisablesLimit() throws InterruptedException {
        var queue = new TerrainUploadQueue();
        var start = new CountDownLatch(1);
        var finished = new AtomicInteger();
        queue.beginPass(16);
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 64; i++) {
                pool.submit(() -> {
                    start.await();
                    queue.offer(new Copy(2));
                    finished.incrementAndGet();
                    return null;
                });
            }
            start.countDown();
        }
        assertEquals(64, finished.get());
        assertEquals(56, queue.pending());
        assertEquals(16, queue.beginPass(0));
        assertEquals(0, queue.pending());
        assertEquals(112, queue.beginPass(0));
    }
}
