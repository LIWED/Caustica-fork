package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.comfyfluffy.caustica.rt.RtUiOverlay;
import net.minecraft.client.renderer.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

/** Compiles the SDR UI composite alongside vanilla pipelines during resource loading. */
@Mixin(RenderPipelines.class)
public abstract class RenderPipelinesMixin {
    @ModifyReturnValue(method = "optionalPipelines", at = @At("RETURN"))
    private static List<RenderPipeline> caustica$registerOverlay(List<RenderPipeline> original) {
        var pipelines = new ArrayList<>(original);
        pipelines.add(RtUiOverlay.compositePipeline());
        return pipelines;
    }
}
