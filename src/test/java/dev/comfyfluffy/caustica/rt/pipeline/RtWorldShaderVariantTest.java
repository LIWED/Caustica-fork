package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static dev.comfyfluffy.caustica.rt.pipeline.RtPipeline.Variant.*;
import static org.junit.jupiter.api.Assertions.*;

class RtWorldShaderVariantTest {
    private static final int NAME = 5;
    private static final int STRING = 7;
    private static final int DECORATE = 71;
    private static final int BINDING = 33;
    private static final int DESCRIPTOR_SET = 34;

    @Test
    void selectsOneProgramForBothWorldPasses() {
        assertEquals(NEAR_ONLY, select(false, false, false));
        assertEquals(NEAR_ONLY_VOLUME, select(false, true, false));
        assertEquals(GENERAL, select(true, false, false));
        assertEquals(GENERAL_VOLUME, select(true, true, false));
        assertEquals(GENERAL, select(false, false, true));
        assertEquals(GENERAL_VOLUME, select(false, true, true));
    }

    @Test
    void onlyFgMirrorNearPsrVariantsAccessTheAuxiliaryMotionImage() throws IOException {
        for (boolean ser : new boolean[]{false, true}) {
            for (var mode : RtPipeline.Variant.values()) {
                for (String name : mode.raygenShaders(ser, true)) {
                    ByteBuffer module = shader(name);
                    if (mode.fgMirrorMotion()) {
                        int motion = idNamed(module, "gFgMotion");
                        assertEquals(0, decoration(module, motion, DESCRIPTOR_SET), name);
                        assertEquals(15, decoration(module, motion, BINDING), name);
                    } else {
                        assertFalse(names(module).contains("gFgMotion"), name);
                    }
                }
            }
        }
        assertEquals(NEAR_ONLY_FG_MIRROR, NEAR_ONLY.withFgMirrorMotion());
        assertEquals(NEAR_ONLY_VOLUME_FG_MIRROR, NEAR_ONLY_VOLUME.withFgMirrorMotion());
        assertEquals(GENERAL, GENERAL.withFgMirrorMotion());
    }

    @Test
    void nearRaygensOmitDistantSurfaceDescriptorsForBothSerModes() throws IOException {
        for (boolean ser : new boolean[]{false, true}) {
            for (var mode : new RtPipeline.Variant[]{NEAR_ONLY, NEAR_ONLY_VOLUME}) {
                assertFalse(mode.usesDistantSurface());
                for (String shader : mode.raygenShaders(ser)) {
                    assertFalse(hasDescriptorSet(shader(shader), 3), shader);
                }
            }
            for (var mode : new RtPipeline.Variant[]{GENERAL, GENERAL_VOLUME}) {
                assertTrue(mode.usesDistantSurface());
                String[] shaderNames = mode.raygenShaders(ser);
                assertTrue(hasDescriptorSet(shader(shaderNames[0]), 3), shaderNames[0]);
                assertTrue(hasDescriptorSet(shader(shaderNames[1]), 3), shaderNames[1]);
            }
        }
    }

    @Test
    void nearPrimaryStillProtectsNearPixelsWhenCompositingNativeDistantTerrain() throws IOException {
        for (var mode : new RtPipeline.Variant[]{NEAR_ONLY, NEAR_ONLY_VOLUME}) {
            String name = mode.raygenShaders(false)[0];
            ByteBuffer module = shader(name);
            int protection = idNamed(module, "gPrimaryProtection");
            assertEquals(0, decoration(module, protection, DESCRIPTOR_SET), name);
            assertEquals(9, decoration(module, protection, BINDING), name);
        }
    }

    @Test
    void regularAndVolumeMissesUseTheWorldSkyAtlasBinding() throws IOException {
        for (var mode : new RtPipeline.Variant[]{GENERAL, GENERAL_VOLUME}) {
            String name = mode.missShaders()[0];
            ByteBuffer module = shader(name);
            int atlas = idNamed(module, "celestialsAtlas");
            assertEquals(0, decoration(module, atlas, DESCRIPTOR_SET), name);
            assertEquals(RtPipeline.SKY_ATLAS_BINDING, decoration(module, atlas, BINDING), name);
        }
    }

    @Test
    void worldStagesBindWorldPushUniformBuffer() throws IOException {
        for (boolean ser : new boolean[]{false, true}) {
            for (var mode : RtPipeline.Variant.values()) {
                for (String shader : mode.raygenShaders(ser)) {
                    ByteBuffer module = shader(shader);
                    int ubo = idNamed(module, "worldPush");
                    assertEquals(0, decoration(module, ubo, DESCRIPTOR_SET), shader);
                    assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(module, ubo, BINDING), shader);
                }
            }
        }
        for (var mode : new RtPipeline.Variant[]{GENERAL, GENERAL_VOLUME}) {
            String miss = mode.missShaders()[0];
            ByteBuffer module = shader(miss);
            int ubo = idNamed(module, "worldPush");
            assertEquals(0, decoration(module, ubo, DESCRIPTOR_SET), miss);
            assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(module, ubo, BINDING), miss);
        }
        ByteBuffer chit = shader("world.rchit.spv");
        int chitUbo = idNamed(chit, "worldPush");
        assertEquals(0, decoration(chit, chitUbo, DESCRIPTOR_SET));
        assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(chit, chitUbo, BINDING));

        ByteBuffer ahit = shader("world.rahit.spv");
        int ahitUbo = idNamed(ahit, "worldPush");
        assertEquals(0, decoration(ahit, ahitUbo, DESCRIPTOR_SET));
        assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(ahit, ahitUbo, BINDING));
    }

    @Test
    void baseVariantsStripPsrAndLightingProbeWhilePsrVariantsKeepPsr() throws IOException {
        for (boolean ser : new boolean[]{false, true}) {
            for (var mode : RtPipeline.Variant.values()) {
                String[] base = mode.raygenShaders(ser, false);
                String[] psr = mode.raygenShaders(ser, true);
                assertEquals(2, base.length);
                assertEquals(2, psr.length);
                assertNotEquals(base[0], psr[0]);
                assertNotEquals(base[1], psr[1]);

                Set<String> basePrimaryNames = names(shader(base[0]));
                Set<String> psrPrimaryNames = names(shader(psr[0]));
                assertFalse(basePrimaryNames.contains("gv_psrReason"), base[0]);
                assertFalse(basePrimaryNames.contains("gv_directGlassApplied"), base[0]);
                assertFalse(basePrimaryNames.contains("gv_wedgeApplied"), base[0]);
                assertTrue(psrPrimaryNames.contains("gv_psrReason"), psr[0]);
                assertTrue(psrPrimaryNames.contains("gv_directGlassApplied"), psr[0]);
                assertTrue(psrPrimaryNames.contains("gv_wedgeApplied"), psr[0]);

                Set<String> baseIndirectNames = names(shader(base[1]));
                Set<String> psrIndirectNames = names(shader(psr[1]));
                assertFalse(baseIndirectNames.contains("capturePsr"), base[1]);
                assertFalse(baseIndirectNames.contains("recording"), base[1]);
                assertFalse(baseIndirectNames.contains("primarySunBlocker"), base[1]);
                assertTrue(psrIndirectNames.contains("capturePsr"), psr[1]);
                assertFalse(psrIndirectNames.contains("recording"), psr[1]);
            }
        }
    }

    @Test
    void psrVariantSelectionMatchesCompatibilityAndDebugViews() {
        assertFalse(RtPipeline.psrVariantRequested(0, true, false, false, false, false, false, false));
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, false, false, true, false));
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, false, false, false, true));
        assertFalse(RtPipeline.psrVariantRequested(0, false, false, false, false, false, true, true));
        assertFalse(RtPipeline.psrVariantRequested(0, true, true, false, false, false, true, true));
        assertFalse(RtPipeline.psrVariantRequested(0, true, false, true, false, false, true, true));
        assertFalse(RtPipeline.psrVariantRequested(0, true, false, false, true, false, true, true));
        assertFalse(RtPipeline.psrVariantRequested(0, true, false, false, false, true, true, true));
        for (int view : new int[]{8, 9, 10}) {
            assertTrue(RtPipeline.psrVariantRequested(view, false, true, true, true, true, false, false));
        }
    }

    private static ByteBuffer shader(String name) throws IOException {
        try (var stream = RtWorldShaderVariantTest.class.getResourceAsStream("/caustica/rt/" + name)) {
            assertNotNull(stream, name);
            ByteBuffer module = ByteBuffer.wrap(stream.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(0x07230203, module.getInt(0), name);
            return module;
        }
    }

    private static int next(ByteBuffer module, int offset) {
        int words = module.getInt(offset) >>> 16;
        assertTrue(words > 0 && offset + 4 * words <= module.limit());
        return offset + 4 * words;
    }

    private static boolean hasDescriptorSet(ByteBuffer module, int set) {
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            if ((module.getInt(offset) & 0xffff) == DECORATE && module.getInt(offset + 8) == DESCRIPTOR_SET
                    && module.getInt(offset + 12) == set) {
                return true;
            }
        }
        return false;
    }

    private static int idNamed(ByteBuffer module, String name) {
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            if ((module.getInt(offset) & 0xffff) == NAME) {
                int start = offset + 8;
                int end = start;
                while (end < next(module, offset) && module.get(end) != 0) end++;
                String target = new String(module.array(), start, end - start, StandardCharsets.UTF_8);
                if (name.equals(target)) return module.getInt(offset + 4);
            }
        }
        throw new AssertionError("No SPIR-V name " + name);
    }

    private static Set<String> names(ByteBuffer module) {
        // Check both OpName and OpString: Slang -O3 promotes static globals like gv_psrReason into
        // SSA values whose symbol names remain only in NonSemantic debug OpString entries.
        Set<String> result = new HashSet<>();
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            int opcode = module.getInt(offset) & 0xffff;
            int endOffset = next(module, offset);
            if ((opcode == NAME || opcode == STRING) && endOffset > offset + 8) {
                int start = offset + 8;
                int end = start;
                while (end < endOffset && module.get(end) != 0) end++;
                result.add(new String(module.array(), start, end - start, StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    private static int decoration(ByteBuffer module, int id, int decoration) {
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            if ((module.getInt(offset) & 0xffff) == DECORATE && module.getInt(offset + 4) == id
                    && module.getInt(offset + 8) == decoration) {
                return module.getInt(offset + 12);
            }
        }
        throw new AssertionError("Missing SPIR-V decoration " + decoration + " for " + id);
    }
}
