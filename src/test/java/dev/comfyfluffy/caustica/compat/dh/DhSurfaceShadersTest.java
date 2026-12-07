package dev.comfyfluffy.caustica.compat.dh;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfaceShadersTest {
    private static byte[] resource(String name)throws Exception{try(var in=DhSurfaceShadersTest.class.getResourceAsStream("/fixtures/dh-native/"+name)){assertNotNull(in);return in.readAllBytes();}}
    @Test void sourceIdentityAndIndependentUnlitOutputsAreExplicit()throws Exception {
        byte[] vs=resource("vert.vsh"),fs=resource("frag.fsh");var out=DhSurfaceShaders.adapt(vs,fs);
        String frag = out.fragment();
        String mainBody = frag.substring(frag.indexOf("void main()"));
        assertFalse(frag.contains("causticaUnlitMain"), "Duplicate unlit main body must be merged");
        assertEquals(1, countOccurrences(mainBody, "texture(uBlockAtlas,"), "Expected shared atlas texture sample");
        assertEquals(1, countOccurrences(mainBody, "bayerMatrix4x4("), "Expected single Bayer dither evaluation");
        assertEquals(1, countOccurrences(mainBody, "dFdx("), "Expected single noise normal derivative");
        assertTrue(mainBody.indexOf("fragColor = vertexColor;") < mainBody.indexOf("causticaSurfaceAlbedo = causticaLocalAlbedo;"));
        assertTrue(frag.contains("causticaSurfaceAlbedo"));assertTrue(frag.contains("causticaSurfaceMeta"));
        assertTrue(out.vertex().contains("causticaShadeB.z"));assertTrue(out.vertex().contains("vColor.rgb * 255.0 /"));
        byte[] changed=vs.clone();changed[changed.length-2]^=1;
        assertThrows(IllegalArgumentException.class,()->DhSurfaceShaders.adapt(changed,fs));
    }

    @Test void rtOnlyDropsLightMapAndLitColorWhileKeepingWaterAndSharedCompute() throws Exception {
        var base = DhSurfaceShaders.nativeSources(resource("vert.vsh"), resource("frag.fsh"));
        var rt = DhSurfaceShaders.adaptRtOnly(base);
        assertFalse(rt.vertex().contains("uLightMap"));
        assertFalse(rt.vertex().contains("vertexColor"));
        assertFalse(rt.fragment().contains("layout(location = 0) out vec4 fragColor"));
        assertFalse(rt.fragment().contains("vertexColor"));
        String mainBody = rt.fragment().substring(rt.fragment().indexOf("void main()"));
        assertFalse(mainBody.contains("fragColor"));
        assertEquals(1, countOccurrences(mainBody, "texture(uBlockAtlas,"));
        assertEquals(1, countOccurrences(mainBody, "bayerMatrix4x4("));
        assertEquals(1, countOccurrences(mainBody, "dFdx("));
        assertTrue(mainBody.contains("if (!causticaIsWater && vTextureTileId != 0u)"));
        var packed = DhSurfaceShaders.packOpaque(rt);
        assertTrue(packed.vertex().contains("packedNormalAndTile"));
    }

    @Test void fastMaterialDropsBlockAtlasAndAppliesNoiseToAllNonWater() throws Exception {
        var base = DhSurfaceShaders.nativeSources(resource("vert.vsh"), resource("frag.fsh"));
        var fastRt = DhSurfaceShaders.fastMaterial(DhSurfaceShaders.adaptRtOnly(base), true);
        assertFalse(fastRt.vertex().contains("vBlockPos"));
        assertFalse(fastRt.vertex().contains("vTextureTileId"));
        assertFalse(fastRt.fragment().contains("uBlockAtlas"));
        assertFalse(fastRt.fragment().contains("blockFaceUv"));
        assertTrue(fastRt.fragment().contains("if (!causticaIsWater && uNoiseEnabled)"));
        assertTrue(fastRt.fragment().contains("causticaSurfaceMeta"));
        var fastMrt = DhSurfaceShaders.fastMaterial(DhSurfaceShaders.adapt(base), false);
        assertFalse(fastMrt.fragment().contains("uBlockAtlas"));
        assertTrue(fastMrt.fragment().contains("fragColor"));
    }

    @Test void resolveShadersHandlesAllFlagCombinationsWithoutRecursion() throws Exception {
        var raw = DhSurfaceShaders.nativeSources(resource("vert.vsh"), resource("frag.fsh"));
        var cache = new DhSurfaceShaders.Sources[16];
        for (int mask = 0; mask < 16; mask++) {
            boolean mrt = (mask & 1) != 0;
            boolean packed = (mask & 2) != 0;
            boolean useRtOnly = (mask & 4) != 0;
            boolean fastMat = (mask & 8) != 0;
            var first = DhSurfaceCapture.resolveShaders(raw, mrt, packed, useRtOnly, fastMat, cache);
            assertNotNull(first);
            assertSame(first, DhSurfaceCapture.resolveShaders(raw, mrt, packed, useRtOnly, fastMat, cache));
            String mainBody = first.fragment().substring(first.fragment().indexOf("void main()"));
            if (mrt && useRtOnly) {
                assertFalse(first.fragment().contains("layout(location = 0) out vec4 fragColor"));
                assertFalse(mainBody.contains("fragColor"));
            } else {
                assertTrue(first.fragment().contains("layout(location = 0) out vec4 fragColor"));
                assertTrue(mainBody.contains("fragColor"));
            }
            if (mrt && fastMat) {
                assertFalse(first.fragment().contains("uBlockAtlas"));
            } else {
                assertTrue(first.fragment().contains("uBlockAtlas"));
            }
        }
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
