package dev.comfyfluffy.caustica.rt.terrain;

import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Collect vanilla sprite references only. The optional Sodium mixin owns the activation API. */
public final class RtAnimatedSprites {
    public static final boolean TRACK = Boolean.parseBoolean(System.getProperty("caustica.sodium.trackAnimations", "true"))
            && Boolean.parseBoolean(System.getProperty("caustica.sodium.skipRaster", "true"))
            && FabricLoader.getInstance().isModLoaded("sodium");
    static final TextureAtlasSprite[] NONE = new TextureAtlasSprite[0];
    private static final AnimatedSpriteUsage<TextureAtlasSprite> USAGE = new AnimatedSpriteUsage<>();

    private RtAnimatedSprites() {}

    static void publish(long key, TextureAtlasSprite[] sprites) {
        if (TRACK) USAGE.replace(key, sprites);
    }

    public static void beginFrame() {
        if (TRACK) USAGE.beginFrame();
    }

    public static void captureBlockSprite(TextureAtlasSprite sprite) {
        if (TRACK && sprite.contents().isAnimated()) USAGE.capture(sprite);
    }

    public static void forEachActive(Consumer<TextureAtlasSprite> mark) {
        USAGE.forEachActive(mark);
    }

    static void clear() {
        USAGE.clear();
    }
}
