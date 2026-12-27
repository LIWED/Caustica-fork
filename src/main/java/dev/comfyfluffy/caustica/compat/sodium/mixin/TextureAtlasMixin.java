package dev.comfyfluffy.caustica.compat.sodium.mixin;

import dev.comfyfluffy.caustica.client.VanillaRenderController;
import dev.comfyfluffy.caustica.rt.terrain.RtAnimatedSprites;
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mark before Sodium samples and resets activity, including when several ticks share a frame. */
@Mixin(TextureAtlas.class)
public abstract class TextureAtlasMixin {
    @Shadow public abstract Identifier location();

    @Inject(method = "cycleAnimationFrames", at = @At("HEAD"))
    private void caustica$markRtAnimations(CallbackInfo ci) {
        if (!RtAnimatedSprites.TRACK || !TextureAtlas.LOCATION_BLOCKS.equals(location())) return;
        var client = Minecraft.getInstance();
        if (client.level != null && VanillaRenderController.INSTANCE.canDeferRasterTerrain(
                client.gameRenderer.mainRenderTarget())) {
            RtAnimatedSprites.forEachActive(SpriteUtil.INSTANCE::markSpriteActive);
        }
    }
}
