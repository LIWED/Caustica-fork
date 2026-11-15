package dev.comfyfluffy.caustica.compat.dh;

import dev.comfyfluffy.caustica.CausticaMod;
import net.fabricmc.loader.api.FabricLoader;

/** Keeps every DH class reference behind a verified optional-mod boundary. Render-thread only. */
public final class DistantHorizonsCompat {
    private static final String SUPPORTED_VERSION = "3.3.0";
    private static FarTerrainSource source;
    private static boolean checked;
    private static boolean failed;
    private static boolean capturing;
    private static boolean ownsRenderFrame;
    private static boolean postProcessGuardSeen;
    private static boolean firstFrameLogged;
    private static boolean maintenanceFailureLogged;

    private DistantHorizonsCompat() {}

    /** Call once on every render frame, including frames which skip RT composition. */
    public static void beginFrame() {
        capturing = false;
        ownsRenderFrame = false;
        postProcessGuardSeen = false;
        if (source == null) return;
        try {
            source.maintenance();
        } catch (LinkageError | RuntimeException failure) {
            // Cleanup must never keep ownership of vanilla fades or prevent the next frame.
            if (!maintenanceFailureLogged) {
                maintenanceFailureLogged = true;
                CausticaMod.LOGGER.warn("[DH] Resource maintenance failed; vanilla rendering ownership released", failure);
            }
        }
    }

    public static FarTerrainSource.Frame capture(boolean active) {
        if (!active) {
            beginFrame();
            return null;
        }
        if (failed) return null;
        ownsRenderFrame = true;
        try {
            if (!checked) {
                checked = true;
                var mod = FabricLoader.getInstance().getModContainer("distanthorizons");
                if (mod.isEmpty()) return null;
                String version = mod.get().getMetadata().getVersion().getFriendlyString();
                if (!SUPPORTED_VERSION.equals(version)) {
                    CausticaMod.LOGGER.warn("[DH] Compatibility requires Distant Horizons {}; found {}", SUPPORTED_VERSION, version);
                    return null;
                }
                source = (FarTerrainSource) Class.forName(
                        "dev.comfyfluffy.caustica.compat.dh.DhClientBridge")
                        .getConstructor().newInstance();
                CausticaMod.LOGGER.info("[DH] Optional Distant Horizons {} bridge loaded", version);
            }
            if (source == null) return null;
            postProcessGuardSeen = false;
            capturing = true;
            FarTerrainSource.Frame frame = source.capture();
            if (frame != null && !firstFrameLogged) {
                firstFrameLogged = true;
                CausticaMod.LOGGER.info("[DH] Fresh distant terrain frame {}x{} (Vulkan, reverse-Z)", frame.width(), frame.height());
            }
            return frame;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed = true;
            ownsRenderFrame = false;
            CausticaMod.LOGGER.warn("[DH] Distant terrain disabled after compatibility failure", failure);
            return null;
        } finally {
            capturing = false;
        }
    }

    public static void release(){if(source!=null)source.release();}

    /** Used only by optional DH post-processing guards. */
    public static boolean isCapturing() { return capturing; }

    public static void markPostProcessGuardSeen() { if (capturing) postProcessGuardSeen = true; }

    static boolean wasPostProcessGuardSeen() { return postProcessGuardSeen; }

    /** Native vanilla-fade callbacks must not consume a depth buffer omitted by full RT. */
    public static boolean ownsRenderFrame() { return ownsRenderFrame && source != null && !failed; }
}
