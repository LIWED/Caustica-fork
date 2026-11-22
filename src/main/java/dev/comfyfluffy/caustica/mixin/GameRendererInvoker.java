package dev.comfyfluffy.caustica.mixin;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GameRenderer.class)
public interface GameRendererInvoker {
    /** Runs vanilla visibility/pose submission; the capture scope intercepts its draw dispatcher. */
    @Invoker("renderItemInHand")
    void caustica$submitFirstPerson(CameraRenderState camera, PlayerRenderState player, GpuTextureView depth);
}
