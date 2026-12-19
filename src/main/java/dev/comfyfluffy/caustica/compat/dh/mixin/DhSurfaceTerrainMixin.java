package dev.comfyfluffy.caustica.compat.dh.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.buffer.BlazeVertexBufferWrapper;
import com.seibel.distanthorizons.core.config.types.ConfigEntry;
import com.seibel.distanthorizons.core.render.RenderParams;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.util.objects.SortedArraySet;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IProfilerWrapper;
import dev.comfyfluffy.caustica.compat.dh.DhLodOpaqueBounds;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceCapture;
import dev.comfyfluffy.caustica.compat.dh.DistantHorizonsCompat;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings.DistantStage;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;
@Pseudo @Mixin(targets="com.seibel.distanthorizons.common.render.blaze.BlazeDhTerrainRenderer",remap=false)
public abstract class DhSurfaceTerrainMixin {
    @WrapOperation(method = "render", remap = false,
            slice = @Slice(from = @At(value = "FIELD", target = "Lcom/seibel/distanthorizons/core/config/Config$Client$Advanced$Graphics;enableAntiAliasing:Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;")),
            at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;get()Ljava/lang/Object;", ordinal = 0),
            require = 1)
    private Object caustica$terrainJitter(ConfigEntry<?> setting, Operation<Object> original) {
        return DistantHorizonsCompat.isCapturing() ? Boolean.FALSE : original.call(setting);
    }

    @WrapMethod(method="render",remap=false)
    private void caustica$terrain(RenderParams p,boolean opaque,SortedArraySet<LodBufferContainer> buffers,IProfilerWrapper profiler,Operation<Void> original){
        DhSurfaceCapture.terrainBegin(opaque, buffers);
        if (opaque) DhLodOpaqueBounds.beginOpaqueRender(p, buffers);
        try {
            try (var ignored = RtGpuFrameTimings.INSTANCE.beginDistantStage(opaque ? DistantStage.OPAQUE : DistantStage.TRANSPARENT)) {
                original.call(p,opaque,buffers,profiler);
            }
            DhSurfaceCapture.terrainEnd();
        }
        catch(RuntimeException|Error error){DhSurfaceCapture.abort();throw error;}
        finally{if (opaque) DhLodOpaqueBounds.endOpaqueRender();}
    }

    @WrapOperation(
            method = "render",
            remap = false,
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/seibel/distanthorizons/common/render/blaze/wrappers/RenderPassWrapper;drawIndexed(I)V"
            ),
            require = 1
    )
    private void caustica$drawOpaqueCulled(
            RenderPassWrapper wrapper,
            int indexCount,
            Operation<Void> original,
            @Local(argsOnly = true) boolean opaque,
            @Local LodBufferContainer container,
            @Local BlazeVertexBufferWrapper vbo
    ) {
        if (!opaque || !DhLodOpaqueBounds.tryDrawOpaqueCulled(
                ((DhRenderPassWrapperAccessor) (Object) wrapper).caustica$renderPass(),
                indexCount, container, vbo)) {
            original.call(wrapper, indexCount);
        }
    }
}
