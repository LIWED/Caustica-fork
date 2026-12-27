package dev.comfyfluffy.caustica.rt.terrain;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AnimatedSpriteUsageTest {
    private final AnimatedSpriteUsage<Object> usage = new AnimatedSpriteUsage<>();
    private final Object first = new Object();
    private final Object second = new Object();
    private static final Object[] EMPTY = {};

    private List<Object> active() {
        List<Object> result = new ArrayList<>();
        usage.forEachActive(result::add);
        return result;
    }

    @Test void sharedSpriteLivesUntilLastSectionLeaves() {
        usage.replace(1, new Object[]{first});
        usage.replace(2, new Object[]{first});
        assertEquals(List.of(first), active());
        usage.replace(1, EMPTY);
        usage.replace(1, EMPTY);
        assertEquals(List.of(first), active());
        usage.replace(2, EMPTY);
        assertTrue(active().isEmpty());
    }

    @Test void replacementDropsOldReferencesEvenWhenSectionStaysLoaded() {
        usage.replace(-1, new Object[]{first, second});
        usage.replace(-1, new Object[]{second});
        assertEquals(List.of(second), active());
        usage.replace(-1, EMPTY);
        assertTrue(active().isEmpty());
    }

    @Test void dynamicAndTerrainReferencesDoNotDuplicateOrCancelEachOther() {
        usage.replace(0, new Object[]{first});
        usage.capture(first);
        usage.capture(first);
        assertEquals(List.of(first), active());
        usage.replace(0, EMPTY);
        assertEquals(List.of(first), active());
        usage.beginFrame();
        assertTrue(active().isEmpty());
    }

    @Test void reloadDropsBothSourcesAndUsesIdentityForReplacementAtlas() {
        Object old = new String("same-name");
        Object fresh = new String("same-name");
        usage.replace(0, new Object[]{old});
        usage.capture(second);
        usage.clear();
        assertTrue(active().isEmpty());
        usage.replace(0, new Object[]{fresh});
        assertSame(fresh, active().getFirst());
        usage.capture(old);
        assertEquals(2, active().size());
    }
}
