package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seibel.distanthorizons.core.render.RenderParams;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceCapture;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings.DistantStage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.blaze.postProcessing.BlazeDhSsaoRenderer", remap = false)
public abstract class DhSsaoTimingMixin {
    @WrapMethod(method = "render", remap = false)
    private void caustica$measureSsao(RenderParams params, Operation<Void> original) {
        if (DhSurfaceCapture.shouldSkipSsao()) {
            return;
        }
        try (var ignored = RtGpuFrameTimings.INSTANCE.beginDistantStage(DistantStage.SSAO)) {
            original.call(params);
        }
    }
}
