package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes RenderPassWrapper's underlying RenderPass for sub-range and multi-draw submission. */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper", remap = false)
public interface DhRenderPassWrapperAccessor {
    @Accessor("renderPass")
    RenderPass caustica$renderPass();
}
