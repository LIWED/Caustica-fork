package dev.comfyfluffy.caustica.rt;

import java.util.ArrayList;

/** Timeline-gated resource destruction shared by the render and GPU executor threads. */
final class RtRetirementQueue {
    private final ArrayList<DestroyJob> pending = new ArrayList<>();
    // Only consumers take this lock. Idle cleanup must wait for an already-running destroy, while
    // render-thread enqueue and pending checks remain independent of native callback duration.
    private final Object executionLock = new Object();

    void add(long lastUseValue, Runnable destroy) {
        synchronized (pending) {
            pending.add(new DestroyJob(lastUseValue, destroy));
        }
    }

    boolean hasPending() {
        synchronized (pending) {
            return !pending.isEmpty();
        }
    }

    void destroyCompleted(long completed) {
        synchronized (executionLock) {
            ArrayList<DestroyJob> ready = null;
            synchronized (pending) {
                int keep = 0;
                int size = pending.size();
                for (int read = 0; read < size; read++) {
                    DestroyJob job = pending.get(read);
                    if (job.lastUseValue <= completed) {
                        if (ready == null) ready = new ArrayList<>();
                        ready.add(job);
                    } else {
                        if (keep != read) pending.set(keep, job);
                        keep++;
                    }
                }
                for (int i = size - 1; i >= keep; i--) pending.remove(i);
            }
            if (ready == null) return;
            for (int i = 0; i < ready.size(); i++) {
                try {
                    ready.get(i).destroy.run();
                } catch (Throwable failure) {
                    // The failed callback has been attempted exactly once. Other owners must remain
                    // available to the executor's failure/idle cleanup, just as in the old queue.
                    if (i + 1 < ready.size()) {
                        synchronized (pending) {
                            pending.addAll(0, ready.subList(i + 1, ready.size()));
                        }
                    }
                    throw failure;
                }
            }
        }
    }

    /** Caller owns the idle boundary; every queued last-use value is safe to destroy. */
    Throwable destroyAll(Throwable failure) {
        synchronized (executionLock) {
            ArrayList<DestroyJob> ready;
            synchronized (pending) {
                if (pending.isEmpty()) return failure;
                ready = new ArrayList<>(pending);
                pending.clear();
            }
            for (DestroyJob job : ready) {
                try {
                    job.destroy.run();
                } catch (Throwable t) {
                    if (failure == null) failure = t;
                    else if (failure != t) failure.addSuppressed(t);
                }
            }
        }
        return failure;
    }

    private record DestroyJob(long lastUseValue, Runnable destroy) {}
}
