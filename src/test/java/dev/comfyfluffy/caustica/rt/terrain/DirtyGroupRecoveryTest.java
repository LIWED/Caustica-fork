package dev.comfyfluffy.caustica.rt.terrain;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real render-thread queues without creating Vulkan resources or mutating INSTANCE. */
final class DirtyGroupRecoveryTest {
    @Test
    void replacingOneMemberRequeuesItsFinishedUnpublishedSibling() throws ReflectiveOperationException {
        var constructor = RtTerrain.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        RtTerrain terrain = constructor.newInstance();
        long first = RtTerrain.sectionKey(-1, 0, 0);
        long second = RtTerrain.sectionKey(0, 0, 0);
        var keys = LongArrayList.of(first, second);
        field(terrain, "desired", LongSet.class).addAll(keys);
        field(terrain, "empty", LongSet.class).addAll(keys);
        var edit = RtTerrain.class.getDeclaredMethod("handleDirtyEvent", LongArrayList.class);
        edit.setAccessible(true);
        edit.invoke(terrain, keys);

        var queued = field(terrain, "queuedDirtyGroup", Long2LongMap.class);
        var active = field(terrain, "inFlightDirtyGroup", Long2LongMap.class);
        var groups = field(terrain, "dirtyGroups", Long2ObjectMap.class);
        long id = queued.get(first);
        assertNotEquals(0, id);
        assertEquals(id, queued.get(second));

        // First is staged as empty, second is still queued. Neither result has been published.
        var dequeue = RtTerrain.class.getDeclaredMethod("removeMissing", long.class);
        dequeue.setAccessible(true);
        dequeue.invoke(terrain, first);
        active.put(first, queued.remove(first));
        field(groups.get(id), "emptyKeys", LongArrayList.class).add(first);

        edit.invoke(terrain, LongArrayList.of(second));
        assertTrue(groups.isEmpty());
        assertTrue(active.isEmpty());
        assertTrue(queued.isEmpty());
        var missing = field(terrain, "missingIndex", Long2IntMap.class);
        assertEquals(2, missing.size());
        assertTrue(missing.containsKey(first));
        assertTrue(missing.containsKey(second));
        assertTrue(field(terrain, "empty", LongSet.class).isEmpty());
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }
}
