package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.comfyfluffy.caustica.rt.entity.RtEntityCollector;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {
    @WrapMethod(method = "renderItem")
    private void caustica$retainItemMaterial(LivingEntity owner, ItemStack stack, ItemDisplayContext context,
                                            PoseStack pose, SubmitNodeCollector nodes, int light,
                                            Operation<Void> original) {
        if (!(nodes instanceof RtEntityCollector collector) || !context.firstPerson()) {
            original.call(owner, stack, context, pose, nodes, light);
            return;
        }
        BlockState state = stack.getItem() instanceof BlockItem blockItem
                ? blockItem.getBlock().defaultBlockState() : null;
        if (state != null) state = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).apply(state);
        BlockState previous = collector.itemState(state);
        try {
            original.call(owner, stack, context, pose, nodes, light);
        } finally {
            collector.itemState(previous);
        }
    }
}
