package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.comfyfluffy.caustica.CausticaMod;
import net.fabricmc.loader.api.FabricLoader;
import org.joml.Matrix4fc;

/** Keeps every DH class reference behind a verified optional-mod boundary. Render-thread only. */
public final class DistantHorizonsCompat {
    static final String SUPPORTED_VERSION = "3.3.2";
    private static final String OPAQUE_SHADER = System.getProperty("caustica.rt.dhOpaqueShader", "original");
    private static FarTerrainSource source;
    private static boolean checked;
    private static boolean failed;
    private static boolean capturing;
    private static boolean packedOpaqueRequested;
    private static boolean dedicatedRtRequested;
    private static boolean fastMaterialRequested;
    private static int captureWidth;
    private static int captureHeight;
    private static boolean ownsRenderFrame;
    private static boolean postProcessGuardSeen;
    private static int loggedWidth;
    private static int loggedHeight;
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

    public static FarTerrainSource.Frame capture(Matrix4fc viewRotation, int renderWidth, int renderHeight,
                                                boolean internalResolution, long frameId) {
        return capture(viewRotation, renderWidth, renderHeight, internalResolution, frameId, false, false);
    }

    public static FarTerrainSource.Frame capture(Matrix4fc viewRotation, int renderWidth, int renderHeight,
                                                boolean internalResolution, long frameId,
                                                boolean dedicatedRtHint, boolean fastMaterial) {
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
            captureWidth = internalResolution ? renderWidth : 0;
            captureHeight = internalResolution ? renderHeight : 0;
            packedOpaqueRequested = packedOpaqueForFrame(OPAQUE_SHADER, frameId);
            dedicatedRtRequested = dedicatedRtHint;
            fastMaterialRequested = fastMaterial;
            capturing = true;
            FarTerrainSource.Frame frame = source.capture(viewRotation);
            if (frame != null && (loggedWidth != frame.width() || loggedHeight != frame.height())) {
                loggedWidth = frame.width();
                loggedHeight = frame.height();
                CausticaMod.LOGGER.info("[DH] Fresh distant terrain frame {}x{} (Vulkan, reverse-Z)", frame.width(), frame.height());
            }
            return frame;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed = true;
            ownsRenderFrame = false;
            CausticaMod.LOGGER.warn("[DH] Distant terrain disabled after compatibility failure", failure);
            return null;
        } catch (Error error) {
            ownsRenderFrame = false;
            throw error;
        } finally {
            capturing = false;
        }
    }

    public static void release(){if(source!=null)source.release();}

    /** Used only by optional DH post-processing guards. */
    public static boolean isCapturing() { return capturing; }

    static boolean packedOpaqueRequested() { return capturing && packedOpaqueRequested; }

    static boolean dedicatedRtRequested() { return capturing && dedicatedRtRequested; }

    static boolean fastMaterialRequested() { return capturing && fastMaterialRequested; }

    static boolean packedOpaqueForFrame(String variant, long frameId) {
        // Stage timings sample at multiples of 16. Switch eight frames before each sample.
        return switch (variant) {
            case "packed" -> true;
            case "compare" -> ((frameId + 8L) & 16L) == 0L;
            default -> false;
        };
    }

    /** The size override is scoped to DH's own offscreen capture on the render thread. */
    public static int viewportWidth(int targetWidth) {
        return capturing && captureWidth > 0 && RenderSystem.isOnRenderThread()
                ? Math.min(captureWidth, targetWidth) : targetWidth;
    }

    public static int viewportHeight(int targetHeight) {
        return capturing && captureHeight > 0 && RenderSystem.isOnRenderThread()
                ? Math.min(captureHeight, targetHeight) : targetHeight;
    }

    public static void markPostProcessGuardSeen() { if (capturing) postProcessGuardSeen = true; }

    static boolean wasPostProcessGuardSeen() { return postProcessGuardSeen; }

    /** Native vanilla-fade callbacks must not consume a depth buffer omitted by full RT. */
    public static boolean ownsRenderFrame() { return ownsRenderFrame && source != null && !failed; }
}
