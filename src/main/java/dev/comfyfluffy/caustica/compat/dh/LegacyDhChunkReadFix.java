package dev.comfyfluffy.caustica.compat.dh;

import dev.comfyfluffy.caustica.CausticaMod;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

/** Original compatibility adapter. Vanilla upgrades only a detached in-memory tag. */
public final class LegacyDhChunkReadFix {
    private static final AtomicBoolean REPORTED = new AtomicBoolean();
    private LegacyDhChunkReadFix() {}

    public static CompoundTag upgradeForDhRead(WorldGenLevel world, CompoundTag source) {
        int target = SharedConstants.getCurrentVersion().dataVersion().version();
        if (!requiresUpgrade(source, target)) return source;
        ServerLevel level = world.getLevel();
        return upgradeForDhRead(source, level.getChunkSource().chunkMap,
                ChunkMap.getChunkDataFixContextTag(level.dimension(),
                        level.getChunkSource().getGenerator().getTypeNameForDataFixer()), target);
    }

    /** Separate context/storage parameters allow a no-I/O actual-vanilla fixture. */
    public static CompoundTag upgradeForDhRead(CompoundTag source, SimpleRegionStorage storage,
                                               CompoundTag context, int target) {
        if (!requiresUpgrade(source, target)) return source;
        CompoundTag upgraded = storage.upgradeChunkTag(source.copy(), -1, context, target);
        if (REPORTED.compareAndSet(false, true)) {
            CausticaMod.LOGGER.info("[DH legacy chunks] Upgraded saved chunk in memory: {} -> {}",
                    NbtUtils.getDataVersion(source, -1), NbtUtils.getDataVersion(upgraded, -1));
        }
        return upgraded;
    }

    private static boolean requiresUpgrade(CompoundTag source, int target) {
        if (source == null) return false;
        int version = NbtUtils.getDataVersion(source, -1);
        if (version < 0 || version >= target) return false;
        CompoundTag level = source.getCompound("Level").orElse(null);
        return level != null ? level.getList("Sections").isPresent()
                : source.getList("sections").isPresent();
    }
}
