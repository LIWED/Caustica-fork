package dev.comfyfluffy.caustica.rt;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Selects only the generated slot's displayed source; FG evaluation must still run. */
final class RtFgPresentDiagnostics {
    static final boolean DUPLICATE = configuredDuplicate();
    record Source(long image, int width, int height) {}

    static Source select(boolean duplicate, long realImage, int realWidth, int realHeight,
                         long interpolatedImage, int interpolatedWidth, int interpolatedHeight,
                         int swapWidth, int swapHeight) {
        boolean useInterpolated = !duplicate && interpolatedImage != 0;
        return new Source(useInterpolated ? interpolatedImage : realImage,
                Math.min(swapWidth,useInterpolated ? interpolatedWidth : realWidth),
                Math.min(swapHeight,useInterpolated ? interpolatedHeight : realHeight));
    }

    private static boolean configuredDuplicate() {
        try(InputStream stream=RtFgPresentDiagnostics.class.getResourceAsStream("/caustica/fg-present-diagnostics.properties")) {
            if(stream==null) return false;
            Properties metadata=new Properties();
            metadata.load(stream);
            return Boolean.parseBoolean(metadata.getProperty("duplicatePresent","false"));
        } catch(IOException ignored) { return false; }
    }

    private RtFgPresentDiagnostics() {}
}
