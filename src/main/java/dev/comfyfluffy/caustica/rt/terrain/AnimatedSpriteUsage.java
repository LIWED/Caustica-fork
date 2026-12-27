package dev.comfyfluffy.caustica.rt.terrain;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.function.Consumer;

/** Render-thread ownership. Atlas rebuilds can replace a sprite with another of the same name. */
final class AnimatedSpriteUsage<T> {
    private final Long2ObjectOpenHashMap<T[]> sections = new Long2ObjectOpenHashMap<>();
    private final Reference2IntOpenHashMap<T> references = new Reference2IntOpenHashMap<>();
    private final ReferenceOpenHashSet<T> dynamic = new ReferenceOpenHashSet<>();

    /** Takes ownership of a worker's immutable, section-local array at publication. */
    void replace(long key, T[] sprites) {
        T[] previous = sprites.length == 0 ? sections.remove(key) : sections.put(key, sprites);
        if (previous == sprites) return;
        if (previous != null) {
            for (T sprite : previous) {
                if (references.addTo(sprite, -1) == 1) references.removeInt(sprite);
            }
        }
        for (T sprite : sprites) references.addTo(sprite, 1);
    }

    void beginFrame() {
        dynamic.clear();
    }

    void capture(T sprite) {
        dynamic.add(sprite);
    }

    void forEachActive(Consumer<T> mark) {
        for (T sprite : references.keySet()) mark.accept(sprite);
        for (T sprite : dynamic) {
            if (!references.containsKey(sprite)) mark.accept(sprite);
        }
    }

    void clear() {
        sections.clear();
        references.clear();
        dynamic.clear();
    }
}
