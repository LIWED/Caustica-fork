package dev.comfyfluffy.caustica.compat.dh.mixin;

import dev.comfyfluffy.caustica.compat.dh.DistantHorizonsCompat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** DH 3.3.0 has no public event for these passes, both of which read vanilla frame buffers. */
@Pseudo
@Mixin(targets = {
        "com.seibel.distanthorizons.common.render.blaze.postProcessing.BlazeDhFarFadeRenderer",
        "com.seibel.distanthorizons.common.render.blaze.postProcessing.BlazeVanillaFadeRenderer"
}, remap = false)
public abstract class DhPostProcessGuardMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void caustica$skipVanillaDependentFade(CallbackInfo ci) {
        if (DistantHorizonsCompat.isCapturing() || DistantHorizonsCompat.ownsRenderFrame()) {
            DistantHorizonsCompat.markPostProcessGuardSeen();
            ci.cancel();
        }
    }
}
