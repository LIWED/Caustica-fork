package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.*;
import com.mojang.blaze3d.textures.*;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.function.Supplier;

/** Same native draws, extra unlit MRT attachments. No CPU geometry capture or BLAS prerequisite. */
public final class DhSurfaceCapture {
    private static final Map<RenderPipeline,RenderPipeline> PIPELINES=new IdentityHashMap<>();
    private static final Map<RenderPipeline, RenderPipeline> PACKED_COLOR_PIPELINES = new IdentityHashMap<>();
    private static final Map<RenderPipeline, RenderPipeline> PACKED_MRT_PIPELINES = new IdentityHashMap<>();
    private static final Identifier NATIVE_VERTEX_SHADER = Identifier.parse("distanthorizons:terrain/blaze/vert");
    private static final Identifier NATIVE_FRAGMENT_SHADER = Identifier.parse("distanthorizons:terrain/blaze/frag");
    private static final int TEXTURE_USAGE=GpuTexture.USAGE_RENDER_ATTACHMENT|GpuTexture.USAGE_TEXTURE_BINDING|GpuTexture.USAGE_COPY_SRC|GpuTexture.USAGE_COPY_DST;
    private static final Vector4fc ZERO=new Vector4f();
    private static Resources resources;
    private static DhSurfaceShaders.Sources nativeShaders;
    private static DhSurfaceShaders.Sources shaders;
    private static DhSurfaceShaders.Sources packedColorShaders;
    private static DhSurfaceShaders.Sources packedMrtShaders;
    private static boolean packingRejected, packedColorLogged, packedMrtLogged;
    private static Object owner;
    private static float[] shade;
    private static boolean scoped,terrain,opaque,opaqueSeen,failed,reported;
    private static boolean completeMetadata,currentShadeTrusted;
    private static long sequence;
    private static GpuTextureView nativeDepth;
    private static final class Resources {
        final int width,height;final Object owner;final float[] shade;final GpuFormat depthFormat;
        final GpuTexture[] textures=new GpuTexture[5];final GpuTextureView[] views=new GpuTextureView[5];
        GpuBuffer trusted,unknown;
        Resources(GpuDevice device,int w,int h,Object owner,float[] shade,GpuFormat depthFormat){
            width=w;height=h;this.owner=owner;this.shade=shade.clone();this.depthFormat=depthFormat;
            try {
                for(int i=0;i<5;i++) {
                    textures[i]=device.createTexture("Caustica DH surface "+i,TEXTURE_USAGE,i==4?depthFormat:GpuFormat.RGBA8_UNORM,w,h,1,1);
                    views[i]=device.createTextureView(textures[i]);
                }
                trusted=uniform(device,shade,true);unknown=uniform(device,shade,false);
            }catch(RuntimeException|Error failure){close();throw failure;}
        }
        private static GpuBuffer uniform(GpuDevice device,float[] shade,boolean valid){
            ByteBuffer bytes=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder());
            for(float v:shade)bytes.putFloat(v);bytes.putFloat(valid?1:0).putFloat(0).flip();
            return device.createBuffer(()->"DH generation shade "+valid,GpuBuffer.USAGE_UNIFORM|GpuBuffer.USAGE_COPY_DST,bytes);
        }
        void close(){for(var view:views)if(view!=null)view.close();for(var texture:textures)if(texture!=null)texture.close();if(trusted!=null)trusted.close();if(unknown!=null)unknown.close();}
    }
    private DhSurfaceCapture() {}
    public static void begin(long frame,boolean enabled){
        if(!enabled){release();sequence=frame;return;}
        scoped=enabled;terrain=false;opaqueSeen=false;failed=false;completeMetadata=true;sequence=frame;nativeDepth=null;
        owner=ClientApi.RENDER_STATE.clientLevelWrapper;
        if(!enabled||owner==null||Math.abs(Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get())>1){scoped=false;return;}
        shade=new float[6];
        for(var direction:EDhDirection.values())shade[direction.faceIndex]=ClientApi.RENDER_STATE.clientLevelWrapper.getShade(direction);
        for(float v:shade)if(!Float.isFinite(v)||v<=0||v>1.001f){scoped=false;return;}
    }
    public static void terrainBegin(boolean opaquePass) {
        terrain = DistantHorizonsCompat.isCapturing();
        opaque = opaquePass;
    }
    public static void terrainEnd(){
        if(!terrain)return;
        if(scoped&&opaque&&resources!=null&&nativeDepth!=null) {
            try (var ignored = RtGpuFrameTimings.INSTANCE.beginDistantStage(RtGpuFrameTimings.DistantStage.OPAQUE_SNAPSHOT)) {
                var encoder=RenderSystem.getDevice().createCommandEncoder();
                encoder.copyTextureToTexture(resources.textures[0],resources.textures[2],0,0,0,0,0,resources.width,resources.height);
                encoder.copyTextureToTexture(resources.textures[1],resources.textures[3],0,0,0,0,0,resources.width,resources.height);
                encoder.copyTextureToTexture(nativeDepth.texture(),resources.textures[4],0,0,0,0,0,resources.width,resources.height);
                opaqueSeen=true;
            }
        }
        terrain=false;
    }
    public static RenderPass pass(CommandEncoder encoder,Supplier<String> name,GpuTextureView color,Optional<Vector4fc> clear,
                                  GpuTextureView depth,OptionalDouble clearDepth){
        if(!scoped||!terrain)return encoder.createRenderPass(name,color,clear,depth,clearDepth);
        ensure(encoder,color.getWidth(0),color.getHeight(0),depth.texture().getFormat());nativeDepth=depth;
        Optional<Vector4fc> surfaceClear=opaque&&!opaqueSeen?Optional.of(ZERO):Optional.empty();
        return encoder.createRenderPass(DhSurfacePassDescriptor.create(name,color,clear,depth,clearDepth,resources.views[0],resources.views[1],surfaceClear));
    }
    private static void ensure(CommandEncoder encoder,int w,int h,GpuFormat depthFormat){
        if(resources!=null&&resources.width==w&&resources.height==h&&resources.owner==owner&&resources.depthFormat==depthFormat&&Arrays.equals(resources.shade,shade))return;
        encoder.submit();var ctx=RtContext.get();if(ctx==null)throw new IllegalStateException("Missing Vulkan RT context");ctx.waitIdle();
        if(resources!=null)resources.close();resources=null;
        resources=new Resources(RenderSystem.getDevice(),w,h,owner,shade,depthFormat);
        if(!reported){reported=true;CausticaMod.LOGGER.info("[DH surface] Native unlit MRT {}x{}; {} MiB owned attachments, no raw/BLAS dependency",w,h,(long)w*h*20/1048576);}
    }
    public static RenderPipeline pipeline(RenderPipeline original){
        if (!terrain) return original;
        boolean mrt = scoped && resources != null;
        if (opaque && !packingRejected && DistantHorizonsCompat.packedOpaqueRequested()) {
            var packed = packedPipeline(original, mrt);
            if (packed != null) {
                RtGpuFrameTimings.INSTANCE.recordPackedOpaqueShader();
                return packed;
            }
        }
        if (!mrt) return original;
        RenderPipeline result=PIPELINES.computeIfAbsent(original,DhSurfacePipeline::build);
        if (shaders == null) shaders = DhSurfaceShaders.adapt(nativeShaders());
        precompile(result, shaders);
        return result;
    }

    private static RenderPipeline packedPipeline(RenderPipeline original, boolean mrt) {
        try {
            if (!NATIVE_VERTEX_SHADER.equals(original.getVertexShader()) || !NATIVE_FRAGMENT_SHADER.equals(original.getFragmentShader())
                    || !original.getShaderDefines().isEmpty() || original.getColorTargetStates().length != 1) {
                throw new IllegalArgumentException("Unsupported DH opaque terrain pipeline " + original.getLocation());
            }
            var pipelines = mrt ? PACKED_MRT_PIPELINES : PACKED_COLOR_PIPELINES;
            RenderPipeline result = pipelines.computeIfAbsent(original, p -> DhSurfacePipeline.buildPacked(p, mrt));
            if (!precompile(result, packedShaders(mrt))) {
                throw new IllegalStateException("Packed DH opaque shader failed to compile");
            }
            if (mrt ? !packedMrtLogged : !packedColorLogged) {
                CausticaMod.LOGGER.info("[DH opaque shader] Packed {} pipeline ready", mrt ? "MRT" : "color");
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

    private static DhSurfaceShaders.Sources packedShaders(boolean mrt) {
        if (mrt) {
            if (shaders == null) shaders = DhSurfaceShaders.adapt(nativeShaders());
            if (packedMrtShaders == null) packedMrtShaders = DhSurfaceShaders.packOpaque(shaders);
            return packedMrtShaders;
        }
        if (packedColorShaders == null) packedColorShaders = DhSurfaceShaders.packOpaque(nativeShaders());
        return packedColorShaders;
    }

    private static boolean precompile(RenderPipeline pipeline, DhSurfaceShaders.Sources sources) {
        return RenderSystem.getDevice().precompilePipeline(pipeline,
                (id, type) -> type == ShaderType.VERTEX ? sources.vertex() : sources.fragment()).isValid();
    }
    public static void bindShade(RenderPass pass,Object uniform){
        if(!scoped||!terrain||resources==null)return;
        boolean trusted=DhSurfaceShade.matches(owner,uniform,shade);currentShadeTrusted=trusted;
        pass.setUniform("CausticaSurface",(trusted?resources.trusted:resources.unknown).slice());
    }
    public static void recordDraw(){if(scoped&&terrain&&!currentShadeTrusted)completeMetadata=false;}
    private static DhSurfaceShaders.Sources nativeShaders(){
        if (nativeShaders != null) return nativeShaders;
        String base="/assets/distanthorizons/shaders/terrain/blaze/";
        try(var vs=DhSurfaceCapture.class.getResourceAsStream(base+"vert.vsh");var fs=DhSurfaceCapture.class.getResourceAsStream(base+"frag.fsh")) {
            if(vs==null||fs==null)throw new IOException("Missing pinned native shaders");
            nativeShaders = DhSurfaceShaders.nativeSources(vs.readAllBytes(), fs.readAllBytes());
            return nativeShaders;
        }catch(IOException error){throw new IllegalStateException(error);}
    }
    public static FarTerrainSource.Surface finish(){
        boolean valid=scoped&&!terrain&&opaqueSeen&&!failed&&resources!=null;scoped=false;terrain=false;
        if(!valid)return null;
        return new FarTerrainSource.Surface(resources.views[0],resources.views[1],resources.views[2],resources.views[3],resources.views[4],resources.width,resources.height,sequence,completeMetadata);
    }
    public static void abort(){scoped=false;terrain=false;opaqueSeen=false;failed=true;}
    public static void release(){
        abort();if(resources==null)return;RenderSystem.getDevice().createCommandEncoder().submit();var ctx=RtContext.currentOrNull();if(ctx!=null)ctx.waitIdle();
        resources.close();resources=null;owner=null;
    }
}
