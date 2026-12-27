package dev.comfyfluffy.caustica.compat.dh;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Golden buffers were produced by the actual pinned DH packer from our controlled inputs. */
class LodMeshDecoderTest {
    private static byte[] fixture(String name) throws IOException {
        try (var input = LodMeshDecoderTest.class.getResourceAsStream("/dh-decoder/" + name)) {
            assertNotNull(input, name);
            return input.readAllBytes();
        }
    }
    private static float[] shades() { return new float[]{1,1,1,1,1,1}; }
    private static LodMeshSource.Mesh mesh(byte[] bytes, boolean transparent, float[] shade) {
        return new LodMeshSource.Mesh(7,-80000,-64,70000,6,
                transparent ? List.of() : List.of(bytes), transparent ? List.of(bytes) : List.of(), shade);
    }
    private static LodMeshDecoder.Decoded decode(byte[] bytes, boolean transparent, float[] shade) {
        return LodMeshDecoder.decode(mesh(bytes, transparent, shade));
    }

    @Test void actualDhSixFacesKeepNativeIndicesAndOutwardNormals() throws IOException {
        var decoded = decode(fixture("six-quads.bin"), false, shades());
        assertEquals(12, decoded.triangles());
        assertEquals(624, decoded.bytes());
        assertEquals(14.01f, decoded.positions()[0], 1e-5f);
        assertEquals(29.99f, decoded.positions()[2], 1e-5f);
        int[] corners = {0,1,2,2,3,0};
        double[][] expected = {{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
        for (int face = 0; face < 6; face++) for (int triangle = 0; triangle < 2; triangle++) {
            int triangleIndex = face*2+triangle;
            int[] offsets = new int[3];
            for (int c = 0; c < 3; c++) {
                int index = face*6+triangle*3+c;
                assertEquals(face*4+corners[triangle*3+c], decoded.indices()[index]);
                offsets[c] = decoded.indices()[index]*3;
                assertEquals(0xff406080, decoded.primitiveWords()[triangleIndex*4+c]);
            }
            assertEquals(face|(2<<8), decoded.primitiveWords()[triangleIndex*4+3]);
            float[] p = decoded.positions();
            double ax=p[offsets[1]]-p[offsets[0]], ay=p[offsets[1]+1]-p[offsets[0]+1], az=p[offsets[1]+2]-p[offsets[0]+2];
            double bx=p[offsets[2]]-p[offsets[0]], by=p[offsets[2]+1]-p[offsets[0]+1], bz=p[offsets[2]+2]-p[offsets[0]+2];
            double[] n={ay*bz-az*by,az*bx-ax*bz,ax*by-ay*bx};
            double length=Math.sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]);
            assertTrue(length > 0 && Double.isFinite(length));
            for (int c=0;c<3;c++) assertEquals(expected[face][c], n[c]/length, 1e-7);
        }
    }

    @Test void actualGrassGradientIsUnshadedPerCornerBeforeBarycentricUse() throws IOException {
        float[] shade=shades(); shade[2]=.8f;
        int[] words=decode(fixture("grass-gradient.bin"),false,shade).primitiveWords();
        assertArrayEquals(new int[]{0xff405f80,0xff50c864,0xff50c864,2|(13<<8),
                0xff50c864,0xff405f80,0xff405f80,2|(13<<8)},words);
    }

    @Test void actualWaterKeepsUnsignedCoordinatesAndTreatsFullOpacityAsSolid() throws IOException {
        byte[] raw=fixture("water-quad.bin");
        var decoded=decode(raw,true,shades());
        assertEquals(65520f-.01f,decoded.positions()[0],1e-5f);
        assertEquals(65534f-LodWaterSurface.LOWERING,decoded.positions()[1]);
        assertEquals(32768f-.01f,decoded.positions()[2],1e-5f);
        assertEquals(1|(12<<8)|(1<<16),decoded.primitiveWords()[3]);
        assertEquals(0x60204080,decoded.primitiveWords()[0]);
        byte[] lightChanged=raw.clone();
        for(int v=0;v<4;v++) lightChanged[v*16+6]^=(byte)255;
        var relit=decode(lightChanged,true,shades());
        assertArrayEquals(decoded.positions(),relit.positions());
        assertArrayEquals(decoded.primitiveWords(),relit.primitiveWords());
        for(int v=0;v<4;v++) raw[v*16+11]=(byte)255;
        var opaque=decode(raw,false,shades());
        assertEquals(1,opaque.primitiveWords()[3]);
        assertEquals(65534f,opaque.positions()[1]);
        assertEquals(255,opaque.primitiveWords()[0]>>>24);
    }

    @Test void rejectsPartialAndMixedNativeMetadata() throws IOException {
        byte[] valid=fixture("water-quad.bin");
        for(int length:new int[]{1,16,63,65}) {
            assertThrows(IllegalArgumentException.class,()->decode(Arrays.copyOf(valid,length),true,shades()));
        }
        for(int[] corruption:new int[][]{{13,6},{12,16},{29,2},{28,2}}) {
            byte[] bad=valid.clone();bad[corruption[0]]=(byte)corruption[1];
            assertThrows(IllegalArgumentException.class,()->decode(bad,true,shades()));
        }
        assertThrows(IllegalArgumentException.class,()->decode(new byte[32*1024*1024+64],false,shades()));
    }

    @Test void shadeShapeIsExplicitAndOnlyUsedFacesNeedTrustedValues() throws IOException {
        byte[] valid=fixture("water-quad.bin");
        assertThrows(IllegalArgumentException.class,()->mesh(valid,true,null));
        assertThrows(IllegalArgumentException.class,()->mesh(valid,true,new float[1]));
        assertThrows(IllegalArgumentException.class,()->mesh(valid,true,new float[7]));
        for(float value:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY,1.1f}) {
            float[] bad=shades();bad[1]=value;
            assertThrows(IllegalArgumentException.class,()->decode(valid,true,bad));
        }
        float[] shade=shades();shade[5]=Float.NaN;
        var captured=mesh(valid,true,shade);shade[1]=Float.NaN;
        assertEquals(2,LodMeshDecoder.decode(captured).triangles());
    }

    @Test void skipsAirWithoutLeavingHolesInOutputArrays() throws IOException {
        byte[] water=fixture("water-quad.bin"),air=water.clone();
        for(int v=0;v<4;v++) air[v*16+12]=14;
        var onlyAir=decode(air,true,shades());
        assertEquals(0,onlyAir.triangles()); assertEquals(0,onlyAir.bytes());
        var mixed=LodMeshDecoder.decode(new LodMeshSource.Mesh(7,0,0,0,6,List.of(air),List.of(water),shades()));
        assertEquals(2,mixed.triangles());
        assertArrayEquals(new int[]{0,1,2,2,3,0},mixed.indices());
        assertEquals(104,mixed.bytes());
    }
}
