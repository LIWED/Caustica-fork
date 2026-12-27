package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtFgPresentDiagnosticsTest {
    @Test void diagnosticSlotUsesExactlyTheRealInputAndItsDimensions() {
        var source=RtFgPresentDiagnostics.select(true,11L,854,480,22L,2560,1440,2560,1440);
        assertEquals(new RtFgPresentDiagnostics.Source(11L,854,480),source);
    }
    @Test void normalModeKeepsInterpolatedFrameAndSwapchainBounds() {
        var source=RtFgPresentDiagnostics.select(false,11L,854,480,22L,2560,1440,1920,1080);
        assertEquals(new RtFgPresentDiagnostics.Source(22L,1920,1080),source);
    }
    @Test void MissingInterpolationRetainsTheExistingRealFrameFallback() {
        var source=RtFgPresentDiagnostics.select(false,11L,2560,1440,0L,0,0,854,480);
        assertEquals(new RtFgPresentDiagnostics.Source(11L,854,480),source);
    }
}
