package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtFgMemoryRecoveryTest {
    @Test void recordedResizeSequenceCannotRepeatedlyEnterNgxAfterOutOfMemory() {
        var recovery = new RtFgMemoryRecovery();
        recovery.updateOutput(2560, 1411, 1485, 818);
        assertTrue(recovery.beginCreate());
        assertTrue(recovery.onSetupFailure(0xbad0000d));

        recovery.updateOutput(1849, 1134, 1072, 658);
        assertFalse(recovery.beginCreate(), "the logged first shrink also ran out of memory");
        recovery.updateOutput(1158, 718, 672, 416);
        assertTrue(recovery.canCreate());
        assertTrue(recovery.beginCreate(), "a substantially smaller output gets one recovery");
        assertFalse(recovery.beginCreate(), "existing feature can be reused without recreating it");

        recovery.updateOutput(2560, 1411, 1280, 706);
        assertFalse(recovery.beginCreate());
        recovery.updateOutput(1354, 838, 677, 419);
        assertFalse(recovery.beginCreate(), "do not repeat the native call from the crash");
    }

    @Test void changingInternalQualityAtTheFailedDisplayDoesNotConsumeRecovery() {
        var recovery = new RtFgMemoryRecovery();
        recovery.updateOutput(2560, 1411, 1485, 818);
        assertFalse(recovery.onSetupFailure(0xbad00005));
        assertTrue(recovery.canCreate());
        assertTrue(recovery.onSetupFailure(0xbad0000d));
        recovery.updateOutput(2560, 1411, 1280, 706);
        assertFalse(recovery.beginCreate());
        assertFalse(recovery.retryUsed());
        recovery.updateOutput(1293, 861, 750, 499);
        assertTrue(recovery.beginCreate());
        assertTrue(recovery.retryUsed());
        recovery.reset();
        recovery.updateOutput(2560, 1411, 1485, 818);
        assertTrue(recovery.canCreate());
    }
}
