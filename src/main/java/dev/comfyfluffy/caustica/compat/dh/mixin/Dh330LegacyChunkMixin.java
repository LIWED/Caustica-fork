package dev.comfyfluffy.caustica.compat.dh.mixin;

import dev.comfyfluffy.caustica.compat.dh.LegacyDhChunkReadFix;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.wrappers.worldGeneration.chunkFileHandling.ChunkCompoundTagParser", remap = false)
public abstract class Dh330LegacyChunkMixin {
    @ModifyVariable(
            method = "createFromTag(Lnet/minecraft/world/level/WorldGenLevel;Lcom/seibel/distanthorizons/core/level/IDhServerLevel;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Lcom/seibel/distanthorizons/common/wrappers/chunk/ChunkWrapper;",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 1, remap = false)
    private static CompoundTag caustica$upgradeLegacyChunk(CompoundTag source, WorldGenLevel world) {
        return LegacyDhChunkReadFix.upgradeForDhRead(world, source);
    }
}
