package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtFgMemoryRecoveryTest {
    @Test void recordedResizeAllowsANewAttemptAfterOutOfMemory() {
        var recovery = new RtFgMemoryRecovery();
        recovery.updateOutput(2560, 1411, 1485, 818);
        assertTrue(recovery.onSetupFailure(0xbad0000d));
        assertTrue(recovery.blocked());

        recovery.updateOutput(2560, 1411, 1485, 818);
        assertTrue(recovery.blocked());
        recovery.updateOutput(2880, 1620, 1670, 940);
        assertTrue(recovery.blocked());
        recovery.updateOutput(1541, 913, 894, 530);
        assertFalse(recovery.blocked());
    }

    @Test void lowerInternalResolutionCanRecoverWithoutRetryingPermanentFailures() {
        var recovery = new RtFgMemoryRecovery();
        recovery.updateOutput(2560, 1411, 1485, 818);
        assertFalse(recovery.onSetupFailure(0xbad00005));
        assertFalse(recovery.blocked());
        assertTrue(recovery.onSetupFailure(0xbad0000d));
        recovery.updateOutput(2560, 1411, 1280, 706);
        assertFalse(recovery.blocked());
        assertTrue(recovery.onSetupFailure(0xbad0000d));
        recovery.reset();
        assertFalse(recovery.blocked());
    }
}
