package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.comfyfluffy.caustica.compat.dh.DistantHorizonsCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper", remap = false)
public abstract class DhCaptureViewportMixin {
    @ModifyReturnValue(method = "getTargetFramebufferViewportWidth", at = @At("RETURN"), remap = false)
    private int caustica$captureWidth(int width) {
        return DistantHorizonsCompat.viewportWidth(width);
    }

    @ModifyReturnValue(method = "getTargetFramebufferViewportHeight", at = @At("RETURN"), remap = false)
    private int caustica$captureHeight(int height) {
        return DistantHorizonsCompat.viewportHeight(height);
    }
}
