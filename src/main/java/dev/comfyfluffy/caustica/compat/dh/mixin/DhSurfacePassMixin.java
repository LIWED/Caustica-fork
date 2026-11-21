package dev.comfyfluffy.caustica.compat.dh.mixin;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.*;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.seibel.distanthorizons.common.render.blaze.wrappers.uniform.BlazeUniformBufferWrapper;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceCapture;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import java.util.*;
import java.util.function.Supplier;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Pseudo @Mixin(targets="com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper",remap=false)
public abstract class DhSurfacePassMixin {
    @Shadow @Final private RenderPass renderPass;
    @Redirect(method="<init>",at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/systems/CommandEncoder;createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/Optional;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/blaze3d/systems/RenderPass;"),require=1)
    private RenderPass caustica$mrt(CommandEncoder e,Supplier<String> n,GpuTextureView c,Optional<Vector4fc> clear,GpuTextureView d,OptionalDouble dc){return DhSurfaceCapture.pass(e,n,c,clear,d,dc);}
    @ModifyVariable(method="setPipeline",at=@At("HEAD"),argsOnly=true,require=1)
    private RenderPipeline caustica$surfacePipeline(RenderPipeline p){return DhSurfaceCapture.pipeline(p);}
    @Inject(method="setUniform",at=@At("TAIL"),require=1)
    private void caustica$shade(String name,BlazeUniformBufferWrapper uniform,CallbackInfo ci){if(name.equals("vertUniqueUniformBlock"))DhSurfaceCapture.bindShade(renderPass,uniform);}
    @Inject(method="draw",at=@At("HEAD"),require=1)
    private void caustica$actualDraw(int count,CallbackInfo ci){
        if(count>0)DhSurfaceCapture.recordDraw();
        RtGpuFrameTimings.INSTANCE.recordDistantDraw(count,false);
    }
    @Inject(method="drawIndexed",at=@At("HEAD"),require=1)
    private void caustica$actualIndexedDraw(int count,CallbackInfo ci){
        if(count>0)DhSurfaceCapture.recordDraw();
        RtGpuFrameTimings.INSTANCE.recordDistantDraw(count,true);
    }
}
