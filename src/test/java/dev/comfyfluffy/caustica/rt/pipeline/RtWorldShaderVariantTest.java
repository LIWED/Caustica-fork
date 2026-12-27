package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.comfyfluffy.caustica.rt.pipeline.RtPipeline.Variant.*;
import static org.junit.jupiter.api.Assertions.*;

class RtWorldShaderVariantTest {
    private static final int NAME = 5;
    private static final int MEMBER_NAME = 6;
    private static final int MEMBER_DECORATE = 72;
    private static final int OFFSET = 35;
    private static final int STRING = 7;
    private static final int TYPE_INT = 21;
    private static final int TYPE_FLOAT = 22;
    private static final int TYPE_VECTOR = 23;
    private static final int TYPE_STRUCT = 30;
    private static final int DECORATE = 71;
    private static final int BINDING = 33;
    private static final int DESCRIPTOR_SET = 34;
    private static final int OP_FUNCTION = 54;
    private static final int OP_TRACE_RAY_KHR = 4445;
    private static final int OP_REORDER_THREAD_WITH_HIT_OBJECT_EXT = 5315;
    private static final int OP_HIT_OBJECT_EXECUTE_SHADER_EXT = 5319;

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
            int lut = idNamed(module, "skyViewLut");
            assertEquals(0, decoration(module, lut, DESCRIPTOR_SET), name);
            assertEquals(RtPipeline.SKY_LUT_BINDING, decoration(module, lut, BINDING), name);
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

        ByteBuffer shadowAhit = shader("world_shadow.rahit.spv");
        int shadowAhitUbo = idNamed(shadowAhit, "worldPush");
        assertEquals(0, decoration(shadowAhit, shadowAhitUbo, DESCRIPTOR_SET));
        assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(shadowAhit, shadowAhitUbo, BINDING));

        for (String direct : new String[]{"world_direct.comp.spv", "world_direct_volume.comp.spv",
                "world_direct_near.comp.spv", "world_direct_near_volume.comp.spv"}) {
            ByteBuffer directMod = shader(direct);
            int directUbo = idNamed(directMod, "worldPush");
            assertEquals(0, decoration(directMod, directUbo, DESCRIPTOR_SET), direct);
            assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(directMod, directUbo, BINDING), direct);
            assertFalse(hasDescriptorSet(directMod, 3), direct);
            assertEquals(direct.contains("volume"), hasDescriptorSet(directMod, 2), direct);
            if (direct.contains("near")) {
                assertFalse(names(directMod).contains("lodLoad"), direct);
            }
            assertEquals(0, dontInlineFunctionCount(directMod),
                    direct + " must stay fully inlined (DontInline forces NVIDIA compute ABI stack/reg regression)");
        }
    }

    @Test
    void dedicatedShadowMissAndAnyHitMatchCompactShadowPayloadAbi() throws IOException {
        String expectedShadowAbi = "v3f16,f16,f32";
        String expectedRadianceAbi = "v3f16,v3f16,f32,v3f16,v3f16,u32,u32,u32,u32,u32";

        for (var mode : RtPipeline.Variant.values()) {
            String[] misses = mode.missShaders();
            assertEquals(3, misses.length, mode.name());
            assertEquals("world_guide.rmiss.spv", misses[1]);
            assertEquals("shadow.rmiss.spv", misses[2]);
            for (boolean ser : new boolean[]{false, true}) {
                for (boolean psr : new boolean[]{false, true}) {
                    String indirect = mode.raygenShaders(ser, psr)[1];
                    ByteBuffer module = shader(indirect);
                    assertEquals(expectedRadianceAbi, structSignature(module, "Payload"), indirect);
                    assertFalse(names(module).contains("ShadowPayload"), indirect);
                }
            }
        }

        ByteBuffer shadowMiss = shader("shadow.rmiss.spv");
        assertEquals(expectedShadowAbi, structSignature(shadowMiss, "ShadowPayload"), "shadow.rmiss.spv");
        for (int set = 0; set < 4; set++) {
            assertFalse(hasDescriptorSet(shadowMiss, set), "shadow.rmiss.spv set " + set);
        }

        ByteBuffer shadowAhit = shader("world_shadow.rahit.spv");
        assertEquals(expectedShadowAbi, structSignature(shadowAhit, "ShadowPayload"), "world_shadow.rahit.spv");
        Set<String> shadowNames = names(shadowAhit);
        assertFalse(shadowNames.contains("Payload"), "world_shadow.rahit.spv must not reference Payload");
        assertFalse(shadowNames.contains("cutoutFootprint"), "world_shadow.rahit.spv must omit ray-cone cutout");
        assertFalse(shadowNames.contains("rainStreakAlpha"), "world_shadow.rahit.spv must omit rain streaks");

        for (String radianceStage : new String[]{"world.rchit.spv", "world.rahit.spv",
                "world.rmiss.spv", "world_volume.rmiss.spv", "world_guide.rmiss.spv"}) {
            ByteBuffer module = shader(radianceStage);
            assertEquals(expectedRadianceAbi, structSignature(module, "Payload"), radianceStage);
            assertFalse(names(module).contains("ShadowPayload"), radianceStage);
        }
    }

    @Test
    void shadowHitGroupsCoverTerrainEntityAndLodRecordsWithoutClosestHit() {
        Set<Integer> expectedShadowGroups = Set.of(4, 5, 6, 7, 12, 13, 14, 15);
        Set<Integer> expectedAnyHitGroups = Set.of(1, 5, 6, 7, 9, 13);
        for (int h = 0; h < RtAccel.SBT_HIT_GROUP_COUNT; h++) {
            assertEquals(expectedShadowGroups.contains(h), RtPipeline.hitGroupIsShadow(h), "hitGroup " + h);
            assertEquals(expectedAnyHitGroups.contains(h), RtPipeline.hitGroupUsesAnyHit(h), "anyHit " + h);
        }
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
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, true, false, true, true));
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, false, true, true, true));
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, true, true, true, false));
        assertTrue(RtPipeline.psrVariantRequested(0, true, false, false, true, true, false, true));
        for (int view : new int[]{8, 9, 10}) {
            assertTrue(RtPipeline.psrVariantRequested(view, false, true, true, true, true, false, false));
        }
    }

    @Test
    void leanBounceAndSkyIndirectVariantsKeepCompactAbiAndStripPsrAndFg() throws IOException {
        String expectedRadianceAbi = "v3f16,v3f16,f32,v3f16,v3f16,u32,u32,u32,u32,u32";
        for (boolean ser : new boolean[]{false, true}) {
            for (var mode : RtPipeline.Variant.values()) {
                String[] shaders = mode.bounceRaygenShaders(ser);
                assertEquals(2, shaders.length, mode.name());
                String bounce = shaders[0];
                String sky = shaders[1];

                ByteBuffer bounceMod = shader(bounce);
                int bounceUbo = idNamed(bounceMod, "worldPush");
                assertEquals(0, decoration(bounceMod, bounceUbo, DESCRIPTOR_SET), bounce);
                assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(bounceMod, bounceUbo, BINDING), bounce);
                assertEquals(expectedRadianceAbi, structSignature(bounceMod, "Payload"), bounce);
                assertEquals(mode.volumeClouds(), hasDescriptorSet(bounceMod, 2), bounce);
                assertEquals(mode.usesDistantSurface(), hasDescriptorSet(bounceMod, 3), bounce);
                Set<String> bounceNames = names(bounceMod);
                assertFalse(bounceNames.contains("ShadowPayload"), bounce);
                assertFalse(bounceNames.contains("gFgMotion"), bounce);
                assertFalse(bounceNames.contains("gv_psrReason"), bounce);
                assertFalse(bounceNames.contains("capturePsr"), bounce);
                assertFalse(bounceNames.contains("recording"), bounce);
                assertTrue(hasOpcode(bounceMod, OP_TRACE_RAY_KHR),
                        bounce + " must retain OpTraceRayKHR alongside SER to avoid NVIDIA loop-continuation IP_INVALID");
                assertEquals(ser, hasOpcode(bounceMod, OP_REORDER_THREAD_WITH_HIT_OBJECT_EXT), bounce);
                assertEquals(ser, hasOpcode(bounceMod, OP_HIT_OBJECT_EXECUTE_SHADER_EXT), bounce);

                ByteBuffer skyMod = shader(sky);
                int skyUbo = idNamed(skyMod, "worldPush");
                assertEquals(0, decoration(skyMod, skyUbo, DESCRIPTOR_SET), sky);
                assertEquals(RtPipeline.WORLD_PUSH_BINDING, decoration(skyMod, skyUbo, BINDING), sky);
                assertEquals(expectedRadianceAbi, structSignature(skyMod, "Payload"), sky);
                assertFalse(hasDescriptorSet(skyMod, 2), sky);
                assertFalse(hasDescriptorSet(skyMod, 3), sky);
                Set<String> skyNames = names(skyMod);
                assertFalse(skyNames.contains("ShadowPayload"), sky);
                assertFalse(skyNames.contains("gFgMotion"), sky);
                assertFalse(skyNames.contains("capturePsr"), sky);
            }
        }
        assertEquals(NEAR_ONLY.bounceSlot(), NEAR_ONLY_FG_MIRROR.bounceSlot());
        assertEquals(NEAR_ONLY_VOLUME.bounceSlot(), NEAR_ONLY_VOLUME_FG_MIRROR.bounceSlot());
        assertArrayEquals(NEAR_ONLY.bounceRaygenShaders(true), NEAR_ONLY_FG_MIRROR.bounceRaygenShaders(true));
        assertArrayEquals(NEAR_ONLY_VOLUME.bounceRaygenShaders(true), NEAR_ONLY_VOLUME_FG_MIRROR.bounceRaygenShaders(true));
    }

    @Test
    void displayShaderBindsOpticalDisocclusionMaskAtBindingTen() throws IOException {
        ByteBuffer display = shader("display.comp.spv");
        int depth = idNamed(display, "depthImage");
        int motion = idNamed(display, "motionImage");
        int disocclusion = idNamed(display, "disocclusionImage");
        assertEquals(0, decoration(display, depth, DESCRIPTOR_SET));
        assertEquals(4, decoration(display, depth, BINDING));
        assertEquals(0, decoration(display, motion, DESCRIPTOR_SET));
        assertEquals(7, decoration(display, motion, BINDING));
        assertEquals(0, decoration(display, disocclusion, DESCRIPTOR_SET));
        assertEquals(10, decoration(display, disocclusion, BINDING));
    }

    @Test
    void hpWaterGridAndVisibilityHaveIndependentShaderAddresses() throws IOException {
        ByteBuffer module = shader("hpwater_height.comp.spv");
        int type = idNamed(module, "HpWaterConfig_std430");
        Map<Integer, String> fields = new HashMap<>();
        Map<Integer, Integer> offsets = new HashMap<>();
        for (int at = 20; at < module.limit(); at = next(module, at)) {
            int op = module.getInt(at) & 0xffff;
            if (op != MEMBER_NAME && op != MEMBER_DECORATE || module.getInt(at + 4) != type) continue;
            int member = module.getInt(at + 8);
            if (op == MEMBER_NAME) {
                int end = at + 12;
                while (end < next(module, at) && module.get(end) != 0) end++;
                fields.put(member, new String(module.array(), at + 12, end - at - 12, StandardCharsets.UTF_8));
            } else if (module.getInt(at + 12) == OFFSET) {
                offsets.put(member, module.getInt(at + 16));
            }
        }
        Map<String, Integer> layout = new HashMap<>();
        fields.forEach((index, name) -> layout.put(name, offsets.get(index)));
        assertEquals(208, layout.get("heightAddr"));
        assertEquals(216, layout.get("heightOrigin"));
        assertEquals(224, layout.get("visibilityAddr"));
        for (long grid : new long[]{0L, 0x100000008L}) {
            ByteBuffer config = ByteBuffer.allocate(RtHpWater.CONFIG_BYTES).order(ByteOrder.nativeOrder());
            RtHpWater.putFrameResources(config.position(208), grid, -721, 413, 0x200000010L);
            assertEquals(config.capacity(), config.position());
            assertEquals(grid, config.getLong(layout.get("heightAddr")));
            assertEquals(-721, config.getInt(layout.get("heightOrigin")));
            assertEquals(413, config.getInt(layout.get("heightOrigin") + 4));
            assertEquals(0x200000010L, config.getLong(layout.get("visibilityAddr")));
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

    private static boolean hasOpcode(ByteBuffer module, int targetOpcode) {
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            if ((module.getInt(offset) & 0xffff) == targetOpcode) {
                return true;
            }
        }
        return false;
    }

    private static int dontInlineFunctionCount(ByteBuffer module) {
        int count = 0;
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            int words = module.getInt(offset) >>> 16;
            if ((module.getInt(offset) & 0xffff) == OP_FUNCTION && words >= 4
                    && (module.getInt(offset + 12) & 0x2) != 0) {
                count++;
            }
        }
        return count;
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

    private static String structSignature(ByteBuffer module, String structName) {
        int structId = idNamed(module, structName);
        Map<Integer, String> types = new HashMap<>();
        int[] memberIds = null;
        for (int offset = 20; offset < module.limit(); offset = next(module, offset)) {
            int opcode = module.getInt(offset) & 0xffff;
            int words = module.getInt(offset) >>> 16;
            if (opcode == TYPE_INT && words >= 4) {
                int id = module.getInt(offset + 4);
                int width = module.getInt(offset + 8);
                int signed = module.getInt(offset + 12);
                types.put(id, (signed == 0 ? "u" : "i") + width);
            } else if (opcode == TYPE_FLOAT && words >= 3) {
                int id = module.getInt(offset + 4);
                int width = module.getInt(offset + 8);
                types.put(id, "f" + width);
            } else if (opcode == TYPE_VECTOR && words >= 4) {
                int id = module.getInt(offset + 4);
                int elem = module.getInt(offset + 8);
                int count = module.getInt(offset + 12);
                types.put(id, "v" + count + types.getOrDefault(elem, "?"));
            } else if (opcode == TYPE_STRUCT && module.getInt(offset + 4) == structId) {
                memberIds = new int[words - 2];
                for (int i = 0; i < memberIds.length; i++) {
                    memberIds[i] = module.getInt(offset + 8 + i * 4);
                }
            }
        }
        assertNotNull(memberIds, structName);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < memberIds.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(types.getOrDefault(memberIds[i], "type#" + memberIds[i]));
        }
        return sb.toString();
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
