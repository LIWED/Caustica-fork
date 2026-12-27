package dev.comfyfluffy.caustica.compat.sodium.mixin;

import dev.comfyfluffy.caustica.client.VanillaRenderController;
import dev.comfyfluffy.caustica.mixin.TextureAtlasAccessor;
import dev.comfyfluffy.caustica.rt.terrain.RtAnimatedSprites;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class RenderSectionManagerMixin {
    @Shadow @Final private ClientLevel level;
    @Shadow public abstract void scheduleRebuild(int x, int y, int z, boolean important);

    @Unique private final LongOpenHashSet caustica$deferred = new LongOpenHashSet();
    @Unique private boolean caustica$skipRaster;
    @Unique private List<TextureAtlasSprite> caustica$atlasSprites;
    @Unique private TextureAtlasSprite[] caustica$animated;

    @Inject(method = "prepareFrame", at = @At("TAIL"))
    private void caustica$prepareTerrain(CallbackInfo ci) {
        var client = Minecraft.getInstance();
        caustica$skipRaster = client.level == level
                && VanillaRenderController.INSTANCE.canDeferRasterTerrain(client.gameRenderer.mainRenderTarget());
        if (caustica$skipRaster) {
            if (!RtAnimatedSprites.TRACK) caustica$keepAnimationsActive(client);
        } else if (!caustica$deferred.isEmpty()) {
            // Let Sodium prioritize nearby work and apply its usual upload budget on fallback.
            for (var it = caustica$deferred.iterator(); it.hasNext();) {
                long key = it.nextLong();
                scheduleRebuild(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), true);
            }
            caustica$deferred.clear();
        }
    }

    @Inject(method = "createRebuildTask", at = @At("HEAD"), cancellable = true)
    private void caustica$deferRasterMesh(RenderSection section, int frame, boolean blocking, long captureTime,
                                         CallbackInfoReturnable<ChunkBuilderMeshingTask> cir) {
        if (!caustica$skipRaster) return;
        int x = section.getChunkX(), y = section.getChunkY(), z = section.getChunkZ();
        var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk == null) return;
        var blocks = chunk.getSections()[level.getSectionIndexFromSectionY(y)];
        // Sodium discovers block entities during meshing. Keep its normal path for these sections.
        if (blocks.hasOnlyAir() || blocks.maybeHas(BlockState::hasBlockEntity)) return;
        caustica$deferred.add(SectionPos.asLong(x, y, z));
        // 0.9.4 handles null as a completed empty section, including retiring old meshes.
        // This runs before LevelSlice.prepare, so no raster snapshot or worker job is needed.
        cir.setReturnValue(null);
    }

    @Inject(method = "onSectionRemoved", at = @At("HEAD"))
    private void caustica$forgetSection(int x, int y, int z, CallbackInfo ci) {
        caustica$deferred.remove(SectionPos.asLong(x, y, z));
    }

    @Unique
    private void caustica$keepAnimationsActive(Minecraft client) {
        // A ray can see sprites outside Sodium's visible meshes, including through reflections.
        var atlas = client.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
        if (!(atlas instanceof TextureAtlasAccessor access)) return;
        var sprites = access.caustica$sprites();
        if (sprites == null) return;
        if (sprites != caustica$atlasSprites) {
            caustica$atlasSprites = sprites;
            caustica$animated = sprites.stream().filter(SpriteUtil.INSTANCE::hasAnimation)
                    .toArray(TextureAtlasSprite[]::new);
        }
        for (var sprite : caustica$animated) SpriteUtil.INSTANCE.markSpriteActive(sprite);
    }
}
