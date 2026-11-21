package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static dev.comfyfluffy.caustica.rt.pipeline.RtPipeline.Variant.*;
import static org.junit.jupiter.api.Assertions.*;

class RtWorldShaderVariantTest {
    private static final int NAME = 5;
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
