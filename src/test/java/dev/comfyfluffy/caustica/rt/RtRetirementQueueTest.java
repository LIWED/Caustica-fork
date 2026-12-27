package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class RtRetirementQueueTest {
    @Test
    @Timeout(5)
    void renderSideEnqueueAndPendingCheckDoNotWaitForSlowDestruction() throws Exception {
        RtRetirementQueue queue = new RtRetirementQueue();
        CountDownLatch destroying = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        ExecutorService publisher = Executors.newSingleThreadExecutor();
        queue.add(1, () -> {
            destroying.countDown();
            await(release);
        });
        Future<?> retirement = executor.submit(() -> queue.destroyCompleted(1));
        try {
            assertTrue(destroying.await(2, TimeUnit.SECONDS));
            Future<Boolean> renderSide = publisher.submit(() -> {
                queue.add(2, () -> {});
                return queue.hasPending();
            });
            assertTrue(renderSide.get(500, TimeUnit.MILLISECONDS),
                    "Enqueue and pending checks must finish before destruction is released");
            assertFalse(retirement.isDone(), "The blocked callback must still own its resources");
        } finally {
            release.countDown();
            try {
                retirement.get(2, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
                publisher.shutdownNow();
                assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
                assertTrue(publisher.awaitTermination(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void completedTimelineGateAndAtMostOnceDestructionRemainIntact() {
        RtRetirementQueue queue = new RtRetirementQueue();
        List<Integer> destroyed = new ArrayList<>();
        queue.add(5, () -> destroyed.add(5));
        queue.add(0, () -> destroyed.add(0));
        queue.add(3, () -> destroyed.add(3));
        queue.destroyCompleted(2);
        assertEquals(List.of(0), destroyed);
        queue.destroyCompleted(3);
        assertEquals(List.of(0, 3), destroyed);
        assertTrue(queue.hasPending());
        queue.destroyCompleted(5);
        queue.destroyCompleted(Long.MAX_VALUE);
        assertEquals(List.of(0, 3, 5), destroyed);
        assertFalse(queue.hasPending());
    }

    @Test
    void callbackFailureKeepsUnattemptedOwnersQueuedForIdleCleanup() {
        RtRetirementQueue queue = new RtRetirementQueue();
        RuntimeException failed = new RuntimeException("destroy failed");
        List<String> destroyed = new ArrayList<>();
        queue.add(1, () -> {
            destroyed.add("failed");
            throw failed;
        });
        queue.add(9, () -> destroyed.add("future"));
        queue.add(2, () -> destroyed.add("ready"));
        assertSame(failed, assertThrows(RuntimeException.class, () -> queue.destroyCompleted(2)));
        assertEquals(List.of("failed"), destroyed);
        assertTrue(queue.hasPending());
        assertNull(queue.destroyAll(null));
        assertEquals(3, destroyed.size());
        assertTrue(destroyed.containsAll(List.of("failed", "future", "ready")));
        assertFalse(queue.hasPending());
    }

    @Test
    void idleCleanupAttemptsAllOwnersAndAggregatesFailures() {
        RtRetirementQueue queue = new RtRetirementQueue();
        RuntimeException existing = new RuntimeException("executor failed");
        RuntimeException failure = new RuntimeException("destroy failed");
        List<Integer> destroyed = new ArrayList<>();
        queue.add(100, () -> {
            destroyed.add(1);
            throw failure;
        });
        queue.add(Long.MAX_VALUE, () -> destroyed.add(2));
        assertSame(existing, queue.destroyAll(existing));
        assertArrayEquals(new Throwable[]{failure}, existing.getSuppressed());
        assertEquals(List.of(1, 2), destroyed);
        assertFalse(queue.hasPending());
    }

    @Test
    @Timeout(5)
    void idleCleanupWaitsForTheRunningConsumerBeforeReturning() throws Exception {
        RtRetirementQueue queue = new RtRetirementQueue();
        CountDownLatch destroying = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch flushing = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        ExecutorService idle = Executors.newSingleThreadExecutor();
        queue.add(1, () -> {
            destroying.countDown();
            await(release);
        });
        Future<?> retirement = executor.submit(() -> queue.destroyCompleted(1));
        try {
            assertTrue(destroying.await(2, TimeUnit.SECONDS));
            Future<Throwable> flushed = idle.submit(() -> {
                flushing.countDown();
                return queue.destroyAll(null);
            });
            assertTrue(flushing.await(2, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> flushed.get(100, TimeUnit.MILLISECONDS));
            release.countDown();
            retirement.get(2, TimeUnit.SECONDS);
            assertNull(flushed.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
            idle.shutdownNow();
            assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
            assertTrue(idle.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void repeatedFailureInstanceCannotInterruptCleanupOfOtherOwners() {
        RtRetirementQueue queue = new RtRetirementQueue();
        RuntimeException failure = new RuntimeException("same failure instance");
        List<Integer> destroyed = new ArrayList<>();
        queue.add(1, () -> { destroyed.add(1); throw failure; });
        queue.add(2, () -> { destroyed.add(2); throw failure; });
        queue.add(3, () -> destroyed.add(3));
        assertSame(failure, queue.destroyAll(failure));
        assertEquals(List.of(1, 2, 3), destroyed);
        assertEquals(0, failure.getSuppressed().length);
        assertFalse(queue.hasPending());
    }

    @Test
    void callbackCanEnqueueAnotherOwnerWithoutLosingIt() {
        RtRetirementQueue queue = new RtRetirementQueue();
        List<Integer> destroyed = new ArrayList<>();
        queue.add(1, () -> {
            destroyed.add(1);
            queue.add(2, () -> destroyed.add(2));
            assertTrue(queue.hasPending());
        });
        queue.destroyCompleted(1);
        assertEquals(List.of(1), destroyed);
        assertTrue(queue.hasPending());
        assertNull(queue.destroyAll(null));
        assertEquals(List.of(1, 2), destroyed);
        assertFalse(queue.hasPending());
    }

    private static void await(CountDownLatch release) {
        try {
            if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("callback was not released");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
