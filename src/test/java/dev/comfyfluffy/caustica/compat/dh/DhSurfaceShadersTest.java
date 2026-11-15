package dev.comfyfluffy.caustica.compat.dh;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfaceShadersTest {
    private static byte[] resource(String name)throws Exception{try(var in=DhSurfaceShadersTest.class.getResourceAsStream("/fixtures/dh-native/"+name)){assertNotNull(in);return in.readAllBytes();}}
    @Test void sourceIdentityAndIndependentUnlitOutputsAreExplicit()throws Exception {
        byte[] vs=resource("vert.vsh"),fs=resource("frag.fsh");var out=DhSurfaceShaders.adapt(vs,fs);
        String original=new String(fs,StandardCharsets.UTF_8);int a=original.indexOf('{',original.indexOf("void main()")),b=original.lastIndexOf('}');
        assertTrue(out.fragment().contains(original.substring(a+1,b)),"Original native color/discard body changed");
        assertTrue(out.fragment().contains("causticaSurfaceAlbedo"));assertTrue(out.fragment().contains("causticaSurfaceMeta"));
        assertTrue(out.vertex().contains("causticaShadeB.z"));assertTrue(out.vertex().contains("vColor.rgb * 255.0 /"));
        byte[] changed=vs.clone();changed[changed.length-2]^=1;
        assertThrows(IllegalArgumentException.class,()->DhSurfaceShaders.adapt(changed,fs));
    }
}
