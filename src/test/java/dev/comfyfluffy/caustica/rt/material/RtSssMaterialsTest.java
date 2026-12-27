package dev.comfyfluffy.caustica.rt.material;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RtSssMaterialsTest {
    @Test
    void classifiesVanillaBlocksIntoPhysicalThinAndVolumetricProfiles() {
        var oakLeaves = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/oak_leaves"));
        assertTrue(oakLeaves.active() && oakLeaves.thin());
        assertEquals(RtSssMaterials.TINT_ALBEDO, oakLeaves.tintMode());

        var cherryLeaves = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/cherry_leaves"));
        assertTrue(cherryLeaves.active() && cherryLeaves.thin());

        var grass = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/short_grass"));
        assertTrue(grass.active() && grass.thin());

        var snow = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/snow"));
        assertTrue(snow.active() && !snow.thin());
        assertEquals(RtSssMaterials.TINT_GLACIAL, snow.tintMode());

        var packedIce = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/packed_ice"));
        assertTrue(packedIce.active() && !packedIce.thin());
        assertEquals(RtSssMaterials.TINT_GLACIAL, packedIce.tintMode());

        var honey = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/honey_block_side"));
        assertTrue(honey.active() && !honey.thin());
        assertEquals(RtSssMaterials.TINT_WARM_WAX, honey.tintMode());

        var candle = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/white_candle"));
        assertTrue(candle.active() && !candle.thin());
        assertEquals(RtSssMaterials.TINT_WARM_WAX, candle.tintMode());

        var coralBlock = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/brain_coral_block"));
        assertTrue(coralBlock.active() && !coralBlock.thin());
        var coralFan = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/brain_coral_fan"));
        assertTrue(coralFan.active() && coralFan.thin());
        var deadCoral = RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/dead_brain_coral_block"));
        assertFalse(deadCoral.active());

        // Structural solid blocks must never receive synthetic SSS.
        assertFalse(RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/stone")).active());
        assertFalse(RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/oak_planks")).active());
        assertFalse(RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/oak_log")).active());
        assertFalse(RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/iron_block")).active());
        assertFalse(RtSssMaterials.classifyBlockSprite(Identifier.withDefaultNamespace("block/grass_block_top")).active());
    }

    @Test
    void classifiesLivingEntitiesAndExcludesArmorAndProps() {
        var playerSkin = RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("skins/abcdef0123456789"));
        assertTrue(playerSkin.active() && !playerSkin.thin());
        assertEquals(RtSssMaterials.TINT_DERMAL, playerSkin.tintMode());

        var pig = RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("textures/entity/pig/pig.png"));
        assertEquals(RtSssMaterials.SKIN, pig);

        var slime = RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("textures/entity/slime/slime.png"));
        assertEquals(RtSssMaterials.SLIME, slime);

        assertFalse(RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("textures/entity/chest/normal.png")).active());
        assertFalse(RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("textures/entity/skeleton/skeleton.png")).active());
        assertFalse(RtSssMaterials.classifyEntityTexture(Identifier.withDefaultNamespace("textures/entity/equipment/humanoid/iron.png")).active());
    }

    @Test
    void packMetaEncodesStrengthRadiusAndTintModeWithoutOverflow() {
        int packed = RtSssMaterials.SNOW.packMeta();
        float decodedStrength = (packed & 0xFF) / 255.0f;
        float decodedRadius = ((packed >>> 8) & 0xFF) * (2.0f / 255.0f);
        int decodedTint = (packed >>> 16) & 3;
        assertEquals(RtSssMaterials.SNOW.strength(), decodedStrength, 0.005f);
        assertEquals(RtSssMaterials.SNOW.radiusBlocks(), decodedRadius, 0.01f);
        assertEquals(RtSssMaterials.TINT_GLACIAL, decodedTint);
        assertEquals(0, RtSssMaterials.NONE.packMeta());
    }

    @Test
    void identifiesOpaqueSssBlockIdsForTouchingEmitterRetention() {
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("snow_block")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("packed_ice")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("blue_ice")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("white_wool")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("smooth_quartz")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("quartz_pillar")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("quartz_slab")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("smooth_quartz_slab")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("quartz_stairs")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("smooth_quartz_stairs")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("light_blue_wool_slab")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("yellow_wool_stairs")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("light_blue_carpet")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("calcite")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("red_mushroom_block")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("moss_block")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("honeycomb_block")));
        assertTrue(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("brain_coral_block")));

        // Thin foliage, non-SSS structural blocks, and emitters themselves must return false.
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("oak_leaves")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("stone")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("oak_planks")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("obsidian")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("dead_brain_coral_block")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("quartz_bricks")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("sea_lantern")));
        assertFalse(RtSssMaterials.isOpaqueSssBlockId(Identifier.withDefaultNamespace("glowstone")));
    }
}
