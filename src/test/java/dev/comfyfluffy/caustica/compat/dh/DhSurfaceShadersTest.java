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

    private static int countOccurrences(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
