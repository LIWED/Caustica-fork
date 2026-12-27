package dev.comfyfluffy.caustica.rt.material;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Physical built-in subsurface scattering (SSS) classifier for Minecraft blocks and entities.
 *
 * <p>Provides physical defaults (strength, optical penetration radius, thin-vs-volumetric geometry
 * model, and chromatic absorption spectrum) for both vanilla textures and resource packs whose
 * LabPBR {@code _s} blue channel does not explicitly author SSS ({@code b < 65}). Resource packs
 * that do author LabPBR SSS ({@code b >= 65}) retain exact per-texel control while inheriting the
 * appropriate 3D optical thickness and absorption profile.
 */
public final class RtSssMaterials {
    private RtSssMaterials() {
    }

    /** Mode 0: albedo-chromatic absorption (chlorophyll leaves/plants, coral, slime, amethyst, wool). */
    public static final int TINT_ALBEDO = 0;
    /** Mode 1: dermal hemoglobin absorption (red penetrates farthest on player & living mob skin). */
    public static final int TINT_DERMAL = 1;
    /** Mode 2: glacial snow & ice absorption (cyan-blue penetrates farthest). */
    public static final int TINT_GLACIAL = 2;
    /** Mode 3: warm wax / honey / translucent mineral absorption (amber-ivory glow). */
    public static final int TINT_WARM_WAX = 3;

    public static final Profile NONE = new Profile(0.0f, 0.0f, false, TINT_ALBEDO);
    public static final Profile LEAVES = new Profile(0.85f, 1.25f, true, TINT_ALBEDO);
    public static final Profile FOLIAGE = new Profile(0.74f, 0.90f, true, TINT_ALBEDO);
    public static final Profile FLOWER = new Profile(0.80f, 0.85f, true, TINT_ALBEDO);
    public static final Profile THIN_FABRIC = new Profile(0.45f, 0.55f, true, TINT_WARM_WAX);
    public static final Profile SNOW = new Profile(0.72f, 0.95f, false, TINT_GLACIAL);
    public static final Profile PACKED_ICE = new Profile(0.76f, 1.10f, false, TINT_GLACIAL);
    public static final Profile SLIME = new Profile(0.86f, 1.15f, false, TINT_ALBEDO);
    public static final Profile HONEY_WAX = new Profile(0.82f, 0.95f, false, TINT_WARM_WAX);
    public static final Profile CORAL = new Profile(0.66f, 0.75f, false, TINT_ALBEDO);
    public static final Profile MUSHROOM = new Profile(0.62f, 0.78f, false, TINT_ALBEDO);
    public static final Profile MUSHROOM_STEM = new Profile(0.56f, 0.70f, false, TINT_WARM_WAX);
    public static final Profile MOSS = new Profile(0.46f, 0.55f, false, TINT_ALBEDO);
    public static final Profile PRODUCE = new Profile(0.46f, 0.60f, false, TINT_WARM_WAX);
    public static final Profile AMETHYST = new Profile(0.58f, 0.75f, false, TINT_ALBEDO);
    public static final Profile MINERAL_WAX = new Profile(0.42f, 0.55f, false, TINT_WARM_WAX);
    public static final Profile WOOL = new Profile(0.36f, 0.45f, false, TINT_ALBEDO);
    public static final Profile SAND = new Profile(0.16f, 0.24f, false, TINT_WARM_WAX);
    public static final Profile SKIN = new Profile(0.46f, 0.50f, false, TINT_DERMAL);

    private static final ConcurrentHashMap<Block, Boolean> OPAQUE_SSS_BLOCK_CACHE = new ConcurrentHashMap<>();

    /**
     * Returns true when a Minecraft block registry ID corresponds to an opaque volumetric SSS block
     * (snow block, packed/blue ice, wool, quartz, calcite, coral block, mushroom block, moss, wax,
     * produce, amethyst, sand). Used by the terrain and fluid meshers to preserve touching emitter
     * faces that would otherwise be face-culled against opaque neighbors.
     */
    public static boolean isOpaqueSssBlockId(Identifier blockId) {
        if (blockId == null) return false;
        String path = stripPrefix(blockId.getPath().toLowerCase(Locale.ROOT));
        if (path.equals("snow_block") || path.equals("smooth_quartz")
                || path.equals("chiseled_quartz_block") || path.equals("quartz_pillar")
                || path.equals("quartz_slab") || path.equals("smooth_quartz_slab")
                || path.equals("quartz_stairs") || path.equals("smooth_quartz_stairs")
                || path.endsWith("_wool_slab") || path.endsWith("_wool_stairs")
                || path.endsWith("_carpet")) {
            return true;
        }
        Profile profile = classifyBlockSprite(blockId);
        return profile.active() && !profile.thin();
    }

    /** Fast thread-safe check whether an opaque non-emissive neighbor block supports solid SSS. */
    public static boolean isOpaqueSssBlock(BlockState state) {
        if (state == null || state.isAir() || !state.canOcclude() || state.getLightEmission() > 0) {
            return false;
        }
        Block block = state.getBlock();
        Boolean cached = OPAQUE_SSS_BLOCK_CACHE.get(block);
        if (cached != null) {
            return cached;
        }
        boolean result = isOpaqueSssBlockId(BuiltInRegistries.BLOCK.getKey(block));
        OPAQUE_SSS_BLOCK_CACHE.putIfAbsent(block, result);
        return result;
    }

    /** Immutable physical SSS profile packed into {@code MaterialHeader.extensionOffset} + feature bits. */
    public record Profile(float strength, float radiusBlocks, boolean thin, int tintMode) {
        public boolean active() {
            return strength > 0.001f;
        }

        /**
         * Pack into {@code MaterialHeader.extensionOffset}:
         * bits 0..7 = fallback SSS [0..255], bits 8..15 = radius (0..2.0 blocks -> 0..255),
         * bits 16..17 = tintMode [0..3].
         */
        public int packMeta() {
            int s = Math.clamp(Math.round(Math.clamp(strength, 0.0f, 1.0f) * 255.0f), 0, 255);
            int r = Math.clamp(Math.round(Math.clamp(radiusBlocks, 0.0f, 2.0f) * (255.0f / 2.0f)), 0, 255);
            int t = tintMode & 3;
            return s | (r << 8) | (t << 16);
        }
    }

    /** Classify a block atlas sprite (e.g. {@code minecraft:block/oak_leaves}) into its physical SSS profile. */
    public static Profile classifyBlockSprite(Identifier spriteName) {
        if (spriteName == null) return NONE;
        String path = stripPrefix(spriteName.getPath().toLowerCase(Locale.ROOT));

        // Explicitly exclude dead coral, stone/brick/ore/metal/wood structural materials first.
        if (path.contains("dead_") || path.contains("_ore") || path.contains("deepslate")
                || path.contains("cobblestone") || path.contains("blackstone")
                || path.contains("obsidian") || path.contains("bedrock")
                || path.contains("bricks") || path.contains("planks")
                || path.contains("_log") || path.contains("_wood") || path.contains("_stem") && !path.contains("mushroom")) {
            return NONE;
        }

        // 1. Leaves & tree canopies (thin volumetric foliage)
        if (path.endsWith("_leaves") || path.contains("leaves_") || path.equals("azalea_top")
                || path.equals("flowering_azalea_top") || path.equals("azalea_side")
                || path.equals("flowering_azalea_side") || path.equals("leaf_litter")) {
            return LEAVES;
        }

        // 2. Flowers, blossoms, petals
        if (path.contains("flower") || path.contains("tulip") || path.contains("poppy")
                || path.contains("dandelion") || path.contains("orchid") || path.contains("allium")
                || path.contains("bluet") || path.contains("daisy") || path.contains("lilac")
                || path.contains("peony") || path.contains("rose") || path.contains("lily_of_the_valley")
                || path.contains("petals") || path.contains("blossom") || path.contains("eyeblossom")
                || path.contains("pitcher") || path.contains("cactus_flower")) {
            return FLOWER;
        }

        // 3. Grasses, ferns, crops, vines, aquatic plants, saplings, bamboo, roots
        if (path.equals("grass") || path.equals("short_grass") || path.equals("tall_grass_top") || path.equals("tall_grass_bottom")
                || path.equals("short_dry_grass") || path.equals("tall_dry_grass")
                || path.equals("bush") || path.equals("firefly_bush")
                || path.contains("fern") || path.contains("sapling") || path.contains("vine")
                || path.contains("seagrass") || path.contains("kelp") && !path.contains("dried_kelp")
                || path.contains("dripleaf") || path.equals("lily_pad")
                || path.equals("sugar_cane") || path.contains("bamboo") && !path.contains("mosaic") && !path.contains("planks") && !path.contains("block")
                || path.contains("hanging_roots") || path.contains("glow_lichen")
                || path.contains("wheat_stage") || path.contains("carrots_stage")
                || path.contains("potatoes_stage") || path.contains("beetroots_stage")
                || path.contains("sweet_berry_bush") || path.contains("nether_sprouts")
                || path.contains("crimson_roots") || path.contains("warped_roots")
                || path.contains("melon_stem") || path.contains("pumpkin_stem")
                || path.equals("moss_carpet") || path.equals("pale_moss_carpet")
                || path.equals("pale_hanging_moss") || path.equals("pale_hanging_moss_tip")
                || path.equals("dead_bush") || path.equals("cobweb")) {
            return FOLIAGE;
        }

        // 4. Glacial snow & solid ice blocks (translucent ice uses MATERIAL_DIELECTRIC)
        if (path.equals("snow") || path.equals("powder_snow")) {
            return SNOW;
        }
        if (path.equals("packed_ice") || path.equals("blue_ice") || path.contains("frosted_ice")) {
            return PACKED_ICE;
        }

        // 5. Slime, honey, wax, candles, cake
        if (path.contains("slime_block")) {
            return SLIME;
        }
        if (path.contains("honey_block") || path.contains("honeycomb") || path.contains("candle")
                || path.contains("cake") || path.contains("sea_pickle")) {
            return HONEY_WAX;
        }

        // 6. Living coral (fans/plants are thin, blocks are thick)
        if (path.contains("coral")) {
            if (path.endsWith("_coral_block")) {
                return CORAL;
            }
            return FLOWER;
        }

        // 7. Mushrooms & wart blocks
        if (path.equals("mushroom_stem") || path.equals("mushroom_block_inside")) {
            return MUSHROOM_STEM;
        }
        if (path.contains("mushroom") || path.contains("fungus") || path.equals("shroomlight")
                || path.equals("nether_wart_block") || path.equals("warped_wart_block")) {
            return MUSHROOM;
        }

        // 8. Moss, sponge, cactus, melon, pumpkin, hay
        if (path.equals("moss_block") || path.equals("pale_moss_block") || path.contains("sponge")
                || path.contains("cactus")) {
            return MOSS;
        }
        if (path.contains("melon") || path.contains("pumpkin") || path.contains("hay_block")
                || path.contains("froglight") || path.contains("turtle_egg") || path.contains("sniffer_egg")) {
            return PRODUCE;
        }

        // 9. Translucent minerals (amethyst, quartz, calcite, alabaster-like stone)
        if (path.contains("amethyst")) {
            return AMETHYST;
        }
        if (path.contains("quartz_block") || path.equals("calcite") || path.contains("dripstone")) {
            return MINERAL_WAX;
        }

        // 10. Wool / banners / thin fabric
        if (path.endsWith("_wool")) {
            return WOOL;
        }
        if (path.contains("banner") || path.endsWith("_carpet")) {
            return THIN_FABRIC;
        }

        // 11. Subtle warm edge scattering on loose sand
        if (path.equals("sand") || path.equals("red_sand") || path.equals("suspicious_sand")) {
            return SAND;
        }

        return NONE;
    }

    /** Classify an entity texture path (e.g. {@code minecraft:entity/pig/pig} or dynamic {@code skins/...}). */
    public static Profile classifyEntityTexture(Identifier textureLocation) {
        if (textureLocation == null) return NONE;
        String path = textureLocation.getPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".png")) {
            path = path.substring(0, path.length() - 4);
        }
        if (path.startsWith("textures/")) {
            path = path.substring("textures/".length());
        }

        // Never apply skin SSS to armor, weapons, vehicles, containers, signs, skeletons, or iron golems.
        if (path.contains("armor") || path.contains("equipment") || path.contains("chest")
                || path.contains("boat") || path.contains("minecart") || path.contains("sign")
                || path.contains("shulker") || path.contains("iron_golem") || path.contains("skeleton")
                || path.contains("wither") || path.contains("shield") || path.contains("trident")
                || path.contains("elytra") || path.contains("bed/") || path.contains("banner")) {
            return path.contains("banner") ? THIN_FABRIC : NONE;
        }

        // Dynamic player skins (minecraft:skins/<hash>) and built-in player skins.
        if (path.startsWith("skins/") || path.contains("entity/player/")) {
            return SKIN;
        }

        // Translucent jelly / gelatinous mobs.
        if (path.contains("entity/slime/") || path.contains("entity/allay/") || path.contains("entity/ghast/")) {
            return SLIME;
        }

        // Living fleshy / furred / aquatic mobs with warm dermal subsurface scattering.
        if (path.contains("entity/villager/") || path.contains("entity/wandering_trader")
                || path.contains("entity/illager/") || path.contains("entity/witch")
                || path.contains("entity/pig/") || path.contains("entity/piglin/")
                || path.contains("entity/hoglin/") || path.contains("entity/cow/")
                || path.contains("entity/sheep/") || path.contains("entity/chicken")
                || path.contains("entity/horse/") || path.contains("entity/rabbit/")
                || path.contains("entity/fox/") || path.contains("entity/cat/")
                || path.contains("entity/wolf/") || path.contains("entity/panda/")
                || path.contains("entity/axolotl/") || path.contains("entity/frog/")
                || path.contains("entity/turtle/") || path.contains("entity/dolphin")
                || path.contains("entity/fish/") || path.contains("entity/squid/")
                || path.contains("entity/llama/") || path.contains("entity/camel/")
                || path.contains("entity/sniffer/") || path.contains("entity/goat/")
                || path.contains("entity/bee/") || path.contains("entity/parrot/")
                || path.contains("entity/zombie/") || path.contains("entity/creeper/")) {
            return SKIN;
        }

        return NONE;
    }

    private static String stripPrefix(String path) {
        if (path.startsWith("block/")) return path.substring(6);
        if (path.startsWith("item/")) return path.substring(5);
        return path;
    }
}
