package dev.comfyfluffy.caustica.rt.terrain;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.ArrayList;
import java.util.function.Consumer;

/** One tick's edits. Only intersecting footprints share a publication barrier. */
final class DirtySectionBatch {
    private final boolean merge;
    private final Long2ObjectOpenHashMap<LongArrayList> owners = new Long2ObjectOpenHashMap<>();
    private final ArrayList<LongArrayList> groups = new ArrayList<>();
    private long signals;
    private long visits;

    DirtySectionBatch(boolean merge) {
        this.merge = merge;
    }

    void add(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        signals++;
        LongArrayList group = null;
        for (int x = (minX - 1) >> 4; x <= (maxX + 1) >> 4; x++) {
            for (int y = (minY - 1) >> 4; y <= (maxY + 1) >> 4; y++) {
                for (int z = (minZ - 1) >> 4; z <= (maxZ + 1) >> 4; z++) {
                    visits++;
                    long key = RtTerrain.sectionKey(x, y, z);
                    LongArrayList owner = merge ? owners.get(key) : null;
                    if (owner == null) {
                        if (group == null) {
                            group = new LongArrayList(4);
                            groups.add(group);
                        }
                        group.add(key);
                        if (merge) owners.put(key, group);
                    } else if (group == null) {
                        group = owner;
                    } else if (owner != group) {
                        // A boundary edit joins two earlier edits. Move only the smaller set.
                        if (owner.size() > group.size()) {
                            LongArrayList swap = group;
                            group = owner;
                            owner = swap;
                        }
                        for (int i = 0; i < owner.size(); i++) {
                            long moved = owner.getLong(i);
                            owners.put(moved, group);
                            group.add(moved);
                        }
                        owner.clear();
                    }
                }
            }
        }
    }

    long signals() { return signals; }
    long visits() { return visits; }
    long sections() { return merge ? owners.size() : visits; }

    void forEachGroup(Consumer<LongArrayList> consumer) {
        for (LongArrayList group : groups) {
            if (!group.isEmpty()) consumer.accept(group);
        }
    }

    void clear() {
        groups.clear();
        owners.clear();
        signals = visits = 0;
    }
}
