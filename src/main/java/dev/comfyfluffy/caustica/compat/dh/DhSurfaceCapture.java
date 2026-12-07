package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.systems.*;
import com.mojang.renderpearl.api.commands.*;
import com.mojang.renderpearl.api.device.*;
import com.mojang.renderpearl.api.textures.*;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.util.objects.SortedArraySet;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import dev.comfyfluffy.caustica.rt.RtNativeSurfaceProbe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.function.Supplier;

/** Same native draws, unlit MRT/RT attachments with zero CPU geometry duplication. */
public final class DhSurfaceCapture {
    private static final boolean DEDICATED_RT_CAPTURE =
            Boolean.parseBoolean(System.getProperty("caustica.rt.dhDedicatedRtCapture", "true"));
    // Indexed by (mrt ? 1 : 0) | (packed ? 2 : 0) | (rtOnly ? 4 : 0) | (fastMaterial ? 8 : 0).
    @SuppressWarnings("unchecked")
    private static final Map<RenderPipeline, CompiledRenderPipeline>[] PIPELINE_CACHES = new Map[16];
    static {
        for (int i = 0; i < PIPELINE_CACHES.length; i++) PIPELINE_CACHES[i] = new IdentityHashMap<>();
    }
    private static final Identifier NATIVE_VERTEX_SHADER = Identifier.parse("distanthorizons:terrain/blaze/vert");
    private static final Identifier NATIVE_FRAGMENT_SHADER = Identifier.parse("distanthorizons:terrain/blaze/frag");
    private static final int TEXTURE_USAGE=GpuTexture.USAGE_RENDER_ATTACHMENT|GpuTexture.USAGE_TEXTURE_BINDING|GpuTexture.USAGE_COPY_SRC|GpuTexture.USAGE_COPY_DST;
    private static final Vector4fc ZERO=new Vector4f();
    private static Resources resources;
    private static DhSurfaceShaders.Sources nativeShaders;
    private static final DhSurfaceShaders.Sources[] SHADER_CACHE = new DhSurfaceShaders.Sources[16];
    private static boolean packingRejected, packedColorLogged, packedMrtLogged;
    private static Object owner;
    private static float[] shade;
    private static boolean scoped, terrain, opaque, opaqueSeen, failed;
    private static boolean dedicatedAllowed, rtOnly, fastMaterialRequested;
    private static boolean opaqueHasTransparent, snapshotDeferred, snapshotTaken;
    private static boolean completeMetadata, currentShadeTrusted;
    private static long sequence;
    private static GpuTextureView nativeDepth, lastAlbedoView, opaqueAlbedoAlias, opaqueMetaAlias, opaqueDepthAlias;
    private static int loggedW, loggedH;
    private static boolean loggedLegacy, loggedSnapshot, loggedMode;

    private static final class Resources {
        final int width, height;
        final Object owner;
        final float[] shade;
        final GpuFormat depthFormat;
        final GpuTexture meta;
        final GpuTextureView metaView;
        GpuTexture legacyAlbedo, opaqueAlbedo, opaqueMeta, opaqueDepth;
        GpuTextureView legacyAlbedoView, opaqueAlbedoView, opaqueMetaView, opaqueDepthView;
        GpuBuffer trusted, unknown;

        Resources(GpuDevice device, int w, int h, Object owner, float[] shade, GpuFormat depthFormat) {
            width = w;
            height = h;
            this.owner = owner;
            this.shade = shade.clone();
            this.depthFormat = depthFormat;
            try {
                meta = device.createTexture("Caustica DH surface meta", TEXTURE_USAGE, GpuFormat.RGBA8_UNORM, w, h, 1, 1);
                metaView = device.createTextureView(meta);
                trusted = uniform(device, shade, true);
                unknown = uniform(device, shade, false);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void ensureLegacyAlbedo(GpuDevice device) {
            if (legacyAlbedo != null) return;
            legacyAlbedo = device.createTexture("Caustica DH surface albedo", TEXTURE_USAGE, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            legacyAlbedoView = device.createTextureView(legacyAlbedo);
        }

        void ensureOpaqueBackups(GpuDevice device) {
            if (opaqueDepth != null) return;
            opaqueAlbedo = device.createTexture("Caustica DH opaque albedo", TEXTURE_USAGE, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            opaqueAlbedoView = device.createTextureView(opaqueAlbedo);
            opaqueMeta = device.createTexture("Caustica DH opaque meta", TEXTURE_USAGE, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            opaqueMetaView = device.createTextureView(opaqueMeta);
            opaqueDepth = device.createTexture("Caustica DH opaque depth", TEXTURE_USAGE, depthFormat, width, height, 1, 1);
            opaqueDepthView = device.createTextureView(opaqueDepth);
        }

        long ownedBytes() {
            long texelArea = (long) width * height;
            int count = 1 + (legacyAlbedo != null ? 1 : 0) + (opaqueDepth != null ? 3 : 0);
            return texelArea * 4L * count;
        }

        private static GpuBuffer uniform(GpuDevice device, float[] shade, boolean valid) {
            ByteBuffer bytes = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder());
            for (float v : shade) bytes.putFloat(v);
            bytes.putFloat(valid ? 1 : 0).putFloat(0).flip();
            return device.createBuffer(() -> "DH generation shade " + valid, GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, bytes);
        }

        void close() {
            for (var v : new GpuTextureView[]{metaView, legacyAlbedoView, opaqueAlbedoView, opaqueMetaView, opaqueDepthView}) {
                if (v != null) v.close();
            }
            for (var t : new GpuTexture[]{meta, legacyAlbedo, opaqueAlbedo, opaqueMeta, opaqueDepth}) {
                if (t != null) t.close();
            }
            if (trusted != null) trusted.close();
            if (unknown != null) unknown.close();
        }
    }

    private DhSurfaceCapture() {}

    public static void begin(long frame, boolean enabled) {
        begin(frame, enabled, false, false);
    }

    public static void begin(long frame, boolean enabled, boolean dedicatedHint, boolean fastMaterial) {
        if (!enabled) {
            release();
            sequence = frame;
            return;
        }
        scoped = true;
        terrain = false;
        opaqueSeen = false;
        failed = false;
        completeMetadata = true;
        opaqueHasTransparent = false;
        snapshotDeferred = false;
        snapshotTaken = false;
        rtOnly = false;
        fastMaterialRequested = fastMaterial;
        sequence = frame;
        nativeDepth = null;
        lastAlbedoView = null;
        opaqueAlbedoAlias = null;
        opaqueMetaAlias = null;
        opaqueDepthAlias = null;
        owner = ClientApi.RENDER_STATE.clientLevelWrapper;
        if (owner == null || Math.abs(Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get()) > 1) {
            scoped = false;
            dedicatedAllowed = false;
            return;
        }
        shade = new float[6];
        for (var direction : EDhDirection.values()) shade[direction.faceIndex] = ClientApi.RENDER_STATE.clientLevelWrapper.getShade(direction);
        for (float v : shade) {
            if (!Float.isFinite(v) || v <= 0 || v > 1.001f) {
                scoped = false;
                dedicatedAllowed = false;
                return;
            }
        }
        dedicatedAllowed = DEDICATED_RT_CAPTURE && dedicatedHint && !RtNativeSurfaceProbe.captureRequested();
    }

    public static void terrainBegin(boolean opaquePass) {
        terrainBegin(opaquePass, null);
    }

    public static void terrainBegin(boolean opaquePass, SortedArraySet<LodBufferContainer> buffers) {
        terrain = DistantHorizonsCompat.isCapturing();
        opaque = opaquePass;
        if (!scoped || !terrain) return;
        boolean trusted = buffers != null && DhSurfaceShade.allContainersTrusted(owner, buffers::get, buffers.size(), shade);
        boolean hasTrans = buffers != null && DhLodBuffers.hasTransparentDraws(buffers);
        if (opaquePass) {
            opaqueHasTransparent = hasTrans;
            if (!opaqueSeen) {
                rtOnly = dedicatedAllowed && trusted;
            }
        } else {
            if (buffers != null && !trusted) {
                completeMetadata = false;
            }
            if (snapshotDeferred && opaqueSeen && !failed && hasTrans && resources != null && nativeDepth != null) {
                takeOpaqueSnapshot();
            }
        }
    }

    public static void terrainEnd() {
        if (!terrain) return;
        if (scoped && opaque && resources != null && nativeDepth != null && lastAlbedoView != null) {
            opaqueSeen = true;
            if (opaqueHasTransparent) {
                takeOpaqueSnapshot();
            } else {
                snapshotDeferred = true;
                snapshotTaken = false;
                opaqueAlbedoAlias = lastAlbedoView;
                opaqueMetaAlias = resources.metaView;
                opaqueDepthAlias = nativeDepth;
            }
        }
        terrain = false;
    }

    private static void takeOpaqueSnapshot() {
        snapshotDeferred = false;
        snapshotTaken = true;
        try (var ignored = RtGpuFrameTimings.INSTANCE.beginDistantStage(RtGpuFrameTimings.DistantStage.OPAQUE_SNAPSHOT)) {
            var device = RenderSystem.getDevice();
            resources.ensureOpaqueBackups(device);
            var encoder = device.createCommandEncoder();
            encoder.copyTextureToTexture(lastAlbedoView.texture(), resources.opaqueAlbedo, 0, 0, 0, 0, 0, resources.width, resources.height);
            encoder.copyTextureToTexture(resources.meta, resources.opaqueMeta, 0, 0, 0, 0, 0, resources.width, resources.height);
            encoder.copyTextureToTexture(nativeDepth.texture(), resources.opaqueDepth, 0, 0, 0, 0, 0, resources.width, resources.height);
            opaqueAlbedoAlias = resources.opaqueAlbedoView;
            opaqueMetaAlias = resources.opaqueMetaView;
            opaqueDepthAlias = resources.opaqueDepthView;
            logAllocationState();
        }
    }

    public static boolean shouldSkipSsao() {
        return scoped && rtOnly && opaqueSeen && completeMetadata && !failed;
    }

    public static RenderPass pass(CommandEncoder encoder, Supplier<String> name, GpuTextureView color, Optional<Vector4fc> clear,
                                  GpuTextureView depth, OptionalDouble clearDepth) {
        if (!scoped || !terrain) return encoder.createRenderPass(name, color, clear, depth, clearDepth);
        ensure(encoder, color.getWidth(0), color.getHeight(0), depth.texture().getFormat());
        nativeDepth = depth;
        Optional<Vector4fc> surfaceClear = opaque && !opaqueSeen ? Optional.of(ZERO) : Optional.empty();
        if (rtOnly) {
            if (opaque) lastAlbedoView = color;
            return encoder.createRenderPass(DhSurfacePassDescriptor.createRtOnly(
                    name, color, surfaceClear, depth, clearDepth, resources.metaView, surfaceClear));
        }
        if (opaque) lastAlbedoView = resources.legacyAlbedoView;
        return encoder.createRenderPass(DhSurfacePassDescriptor.create(
                name, color, clear, depth, clearDepth, resources.legacyAlbedoView, resources.metaView, surfaceClear));
    }

    private static void ensure(CommandEncoder encoder, int w, int h, GpuFormat depthFormat) {
        boolean recreate = resources == null || resources.width != w || resources.height != h
                || resources.owner != owner || resources.depthFormat != depthFormat
                || !Arrays.equals(resources.shade, shade);
        if (recreate) {
            encoder.submit();
            var ctx = RtContext.get();
            if (ctx == null) throw new IllegalStateException("Missing Vulkan RT context");
            ctx.waitIdle();
            if (resources != null) resources.close();
            resources = null;
            resources = new Resources(RenderSystem.getDevice(), w, h, owner, shade, depthFormat);
        }
        if (!rtOnly) {
            resources.ensureLegacyAlbedo(RenderSystem.getDevice());
        }
        logAllocationState();
    }

    private static void logAllocationState() {
        if (resources == null) return;
        boolean hasLegacy = resources.legacyAlbedo != null;
        boolean hasSnap = resources.opaqueDepth != null;
        if (loggedW != resources.width || loggedH != resources.height || loggedLegacy != hasLegacy
                || loggedSnapshot != hasSnap || loggedMode != rtOnly) {
            loggedW = resources.width;
            loggedH = resources.height;
            loggedLegacy = hasLegacy;
            loggedSnapshot = hasSnap;
            loggedMode = rtOnly;
            CausticaMod.LOGGER.info("[DH surface] {}x{} mode={} owned={} MiB (meta=1, legacyAlbedo={}, opaqueBackup={})",
                    resources.width, resources.height, rtOnly ? "dedicated-rt" : "mrt+lit",
                    resources.ownedBytes() / 1048576, hasLegacy ? 1 : 0, hasSnap ? 3 : 0);
        }
    }

    public static CompiledRenderPipeline pipeline(RenderPipeline original) {
        if (!terrain) return RenderSystem.getCompiledPipeline(original);
        boolean mrt = scoped && resources != null;
        boolean useRtOnly = mrt && rtOnly;
        boolean fastMat = mrt && fastMaterialRequested;
        boolean packed = !fastMat && opaque && !packingRejected && DistantHorizonsCompat.packedOpaqueRequested();
        if (packed) {
            var packedPipeline = packedPipeline(original, mrt, useRtOnly);
            if (packedPipeline != null) {
                RtGpuFrameTimings.INSTANCE.recordPackedOpaqueShader();
                return packedPipeline;
            }
        }
        if (!mrt) return RenderSystem.getCompiledPipeline(original);
        int key = (useRtOnly ? 4 : 0) | (fastMat ? 8 : 0) | 1;
        return PIPELINE_CACHES[key].computeIfAbsent(original,
                pipeline -> compile(DhSurfacePipeline.build(pipeline, true, false, useRtOnly, fastMat),
                        resolveShaders(true, false, useRtOnly, fastMat)));
    }

    private static CompiledRenderPipeline packedPipeline(RenderPipeline original, boolean mrt, boolean useRtOnly) {
        try {
            if (!NATIVE_VERTEX_SHADER.equals(original.getShaders().get(ShaderType.VERTEX))
                    || !NATIVE_FRAGMENT_SHADER.equals(original.getShaders().get(ShaderType.FRAGMENT))
                    || !original.getShaderDefines().isEmpty() || original.getColorTargetStates().size() != 1) {
                throw new IllegalArgumentException("Unsupported DH opaque terrain pipeline " + original.getLocation());
            }
            int key = (mrt ? 1 : 0) | 2 | (useRtOnly ? 4 : 0);
            var result = PIPELINE_CACHES[key].computeIfAbsent(original,
                    pipeline -> compile(DhSurfacePipeline.build(pipeline, mrt, true, useRtOnly, false),
                            resolveShaders(mrt, true, useRtOnly, false)));
            if (mrt ? !packedMrtLogged : !packedColorLogged) {
                CausticaMod.LOGGER.info("[DH opaque shader] Packed {} pipeline ready",
                        useRtOnly ? "RT-only" : (mrt ? "MRT" : "color"));
                if (mrt) packedMrtLogged = true;
                else packedColorLogged = true;
            }
            return result;
        } catch (RuntimeException | LinkageError failure) {
            packingRejected = true;
            CausticaMod.LOGGER.warn("[DH opaque shader] Using original terrain varyings for this session", failure);
            return null;
        }
    }

    private static DhSurfaceShaders.Sources resolveShaders(boolean mrt, boolean packed, boolean useRtOnly, boolean fastMat) {
        return resolveShaders(null, mrt, packed, useRtOnly, fastMat, SHADER_CACHE);
    }

    static DhSurfaceShaders.Sources resolveShaders(DhSurfaceShaders.Sources rawNative,
                                                   boolean mrt, boolean packed, boolean useRtOnly, boolean fastMat,
                                                   DhSurfaceShaders.Sources[] cache) {
        int key = (mrt ? 1 : 0) | (packed ? 2 : 0) | (useRtOnly ? 4 : 0) | (fastMat ? 8 : 0);
        if (cache[key] != null) return cache[key];
        DhSurfaceShaders.Sources baseNative = rawNative != null ? rawNative : nativeShaders();
        DhSurfaceShaders.Sources result;
        if (!mrt) {
            result = packed ? DhSurfaceShaders.packOpaque(baseNative) : baseNative;
        } else if (!packed && !fastMat) {
            result = useRtOnly ? DhSurfaceShaders.adaptRtOnly(baseNative) : DhSurfaceShaders.adapt(baseNative);
        } else {
            DhSurfaceShaders.Sources base = resolveShaders(baseNative, true, false, useRtOnly, false, cache);
            result = fastMat
                    ? DhSurfaceShaders.fastMaterial(base, useRtOnly)
                    : DhSurfaceShaders.packOpaque(base);
        }
        cache[key] = result;
        return result;
    }

    private static CompiledRenderPipeline compile(RenderPipeline pipeline, DhSurfaceShaders.Sources sources) {
        var includes = ShaderManager.listAllIncludes(Minecraft.getInstance().getResourceManager());
        ShaderSource source = new ShaderSource() {
            @Override
            public String getShader(Identifier id, ShaderType type) {
                return type == ShaderType.VERTEX ? sources.vertex() : sources.fragment();
            }

            @Override
            public CachedIncludeSource getInclude(Identifier id) {
                return includes.get(id);
            }

            @Override
            public void close() {}
        };
        return Objects.requireNonNull(RenderSystem.getDevice().compilePipeline(pipeline, source, Runnable::run)
                .join().finishCompile(), "DH terrain shader compilation returned no pipeline");
    }

    public static void bindShade(RenderPass pass, Object uniform) {
        if (!scoped || !terrain || resources == null) return;
        boolean trusted = DhSurfaceShade.matches(owner, uniform, shade);
        currentShadeTrusted = trusted;
        pass.setUniform("CausticaSurface", (trusted ? resources.trusted : resources.unknown).slice());
    }

    public static void recordDraw() {
        if (scoped && terrain && !currentShadeTrusted) completeMetadata = false;
    }

    private static DhSurfaceShaders.Sources nativeShaders() {
        if (nativeShaders != null) return nativeShaders;
        String base = "/assets/distanthorizons/shaders/terrain/blaze/";
        try (var vs = DhSurfaceCapture.class.getResourceAsStream(base + "vert.vsh");
             var fs = DhSurfaceCapture.class.getResourceAsStream(base + "frag.fsh")) {
            if (vs == null || fs == null) throw new IOException("Missing pinned native shaders");
            nativeShaders = DhSurfaceShaders.nativeSources(vs.readAllBytes(), fs.readAllBytes());
            return nativeShaders;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    public static FarTerrainSource.Surface finish() {
        boolean valid = scoped && !terrain && opaqueSeen && !failed && resources != null
                && lastAlbedoView != null && opaqueAlbedoAlias != null && opaqueMetaAlias != null && opaqueDepthAlias != null;
        scoped = false;
        terrain = false;
        if (!valid) return null;
        return new FarTerrainSource.Surface(lastAlbedoView, resources.metaView, opaqueAlbedoAlias, opaqueMetaAlias,
                opaqueDepthAlias, resources.width, resources.height, sequence, completeMetadata, rtOnly);
    }

    public static void abort() {
        scoped = false;
        terrain = false;
        opaqueSeen = false;
        snapshotDeferred = false;
        snapshotTaken = false;
        failed = true;
    }

    public static void release() {
        release(false);
    }

    public static void releaseAll() {
        release(true);
    }

    private static void release(boolean closePipelines) {
        abort();
        boolean compiled = closePipelines;
        if (compiled) {
            boolean any = false;
            for (var cache : PIPELINE_CACHES) {
                if (!cache.isEmpty()) {
                    any = true;
                    break;
                }
            }
            compiled = any;
        }
        if (resources == null && !compiled) return;
        RenderSystem.getDevice().createCommandEncoder().submit();
        var ctx = RtContext.currentOrNull();
        if (ctx != null) ctx.waitIdle();
        if (resources != null) resources.close();
        resources = null;
        owner = null;
        lastAlbedoView = null;
        opaqueAlbedoAlias = null;
        opaqueMetaAlias = null;
        opaqueDepthAlias = null;
        nativeDepth = null;
        loggedW = 0;
        loggedH = 0;
        if (compiled) {
            for (var cache : PIPELINE_CACHES) {
                cache.values().forEach(CompiledRenderPipeline::close);
                cache.clear();
            }
        }
    }
}
