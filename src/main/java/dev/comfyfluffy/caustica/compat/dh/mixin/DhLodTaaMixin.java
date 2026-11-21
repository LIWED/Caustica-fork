package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.core.config.types.ConfigEntry;
import dev.comfyfluffy.caustica.compat.dh.DistantHorizonsCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.renderer.LodRenderer", remap = false)
public abstract class DhLodTaaMixin {
    @WrapOperation(method = "renderTerrain(Lcom/seibel/distanthorizons/core/render/RenderParams;Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;Z)V",
            remap = false,
            slice = @Slice(from = @At(value = "FIELD", target = "Lcom/seibel/distanthorizons/core/config/Config$Client$Advanced$Graphics;enableAntiAliasing:Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;")),
            at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;get()Ljava/lang/Object;", ordinal = 0),
            require = 1)
    private Object caustica$applyTaa(ConfigEntry<?> setting, Operation<Object> original) {
        return DistantHorizonsCompat.isCapturing() ? Boolean.FALSE : original.call(setting);
    }
}
