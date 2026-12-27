package dev.comfyfluffy.caustica.rt.terrain;

import java.util.ArrayDeque;

/**
 * Admission to the GPU executor, shared by the section workers and the render thread.
 * Entries still own their in-flight slots. Neither path waits for a GPU fence or for the next pass.
 */
final class TerrainUploadQueue {
    interface Upload {
        long bytes();
        boolean current();
        void submit();
        void discard();
    }

    private final ArrayDeque<Upload> waiting = new ArrayDeque<>();
    private long limit;
    private long submitted;

    // A stalled frame can be followed by several catch-up ticks. Refill at most once per
    // real tick interval while rendering is suspended, allowing 5 ms for 20 Hz timer jitter.
    static boolean fallbackDue(long now, long last) {
        return now - last >= 45_000_000L;
    }

    /** Called once per render streaming pass (or its loading-screen tick fallback). */
    synchronized long beginPass(long byteLimit) {
        long previous = submitted;
        submitted = 0;
        limit = byteLimit;
        while (!waiting.isEmpty()) {
            Upload next = waiting.getFirst();
            if (!next.current()) {
                waiting.removeFirst().discard();
            } else if (fits(next)) {
                admit(waiting.removeFirst());
            } else {
                break;
            }
        }
        return previous;
    }

    synchronized void offer(Upload upload) {
        if (!upload.current()) {
            upload.discard();
        } else if (waiting.isEmpty() && fits(upload)) {
            admit(upload);
        } else {
            waiting.addLast(upload);
        }
    }

    private boolean fits(Upload upload) {
        // An indivisible oversized section gets a pass to itself. Zero disables byte throttling.
        return limit == 0 || submitted == 0 || upload.bytes() <= limit - submitted;
    }

    private void admit(Upload upload) {
        submitted += upload.bytes();
        upload.submit();
    }

    synchronized int pending() {
        return waiting.size();
    }

    /** Advance the world epoch before calling this so a racing producer also discards its entry. */
    synchronized void clear() {
        while (!waiting.isEmpty()) waiting.removeFirst().discard();
        submitted = 0;
    }
}
