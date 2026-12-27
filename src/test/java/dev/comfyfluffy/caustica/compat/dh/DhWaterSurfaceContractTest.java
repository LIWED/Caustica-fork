package dev.comfyfluffy.caustica.compat.dh;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DhWaterSurfaceContractTest {
    private static float renderedSourceHeight() {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var state=Fluids.WATER.defaultFluidState();assertEquals(8,state.getAmount());
        // The pinned FluidRenderer subtracts0.001 from every rendered top corner.
        return state.getOwnHeight()-.001f;
    }
    private static LodMeshDecoder.Decoded decode(int material) {
        return decode(material, new int[]{43, 82, 159, 191}, true);
    }
    private static LodMeshDecoder.Decoded decode(int material, int[] rgba, boolean transparent) {
        byte[] bytes=new byte[64];var b=ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
        int[][] points={{0,128,0},{0,128,16},{16,128,16},{16,128,0}};
        for(int v=0;v<4;v++) {
            int o=v*16;b.putShort(o,(short)points[v][0]).putShort(o+2,(short)points[v][1]).putShort(o+4,(short)points[v][2]);
            for(int channel=0;channel<4;channel++) b.put(o+8+channel,(byte)rgba[channel]);
            b.put(o+12,(byte)material).put(o+13,(byte)1);
        }
        return LodMeshDecoder.decode(new LodMeshSource.Mesh(1,0,-64,0,1,transparent?List.of():List.of(bytes),
                transparent?List.of(bytes):List.of(),new float[]{1,1,1,1,1,1}));
    }
    @Test void decodedStillWaterMeetsTheActualVanillaSurface() {
        float expected=63+renderedSourceHeight();var mesh=decode(12);
        for(int v=0;v<4;v++)assertEquals(expected,-64+mesh.positions()[v*3+1],1e-5,"DH water leaves a physical step at the near boundary");
    }
    @Test void otherMaterialsKeepTheirNativePositions() {
        for(int material:new int[]{0,4,6,15})for(int v=0;v<4;v++)assertEquals(128,decode(material).positions()[v*3+1]);
    }
    @Test void fullyOpaqueAquaticGeometryUsesTheSolidSurfaceContract() {
        // 32199 reports both a blue translucent water surface and opaque green material 12 below it.
        var opaque = decode(12, new int[]{88, 135, 44, 255}, false);
        assertEquals(0xff2c8758, opaque.primitiveWords()[0]);
        assertEquals(0, (opaque.primitiveWords()[3] >>> 8) & 255, "Opaque vegetation was sent to the water BSDF");
        for (int v = 0; v < 4; v++) assertEquals(128, opaque.positions()[v * 3 + 1]);
        var water = decode(12);
        assertEquals(12, (water.primitiveWords()[3] >>> 8) & 255);
        assertEquals(128 - LodWaterSurface.LOWERING, water.positions()[1]);
    }
    @Test void nativeShaderUsesTheSameWaterPlacementAndRawTint() throws Exception {
        byte[] vertex,fragment;
        try(var in=getClass().getResourceAsStream("/fixtures/dh-native/vert.vsh")){assertNotNull(in);vertex=in.readAllBytes();}
        try(var in=getClass().getResourceAsStream("/fixtures/dh-native/frag.fsh")){assertNotNull(in);fragment=in.readAllBytes();}
        var shader=DhSurfaceShaders.adapt(vertex,fragment);
        assertTrue(shader.vertex().contains("uint causticaMaterial = (irisMaterial == 12u && vColor.a >= 1.0) ? 0u : irisMaterial;"));
        assertTrue(shader.vertex().contains("if (causticaMaterial == 12u) causticaPosition.y -= "+Float.toString(LodWaterSurface.LOWERING)));
        assertTrue(shader.vertex().contains("causticaSurfaceTag = causticaMaterial |"));
        assertTrue(shader.fragment().contains("bool causticaIsWater = (causticaSurfaceTag & 255u) == 12u;"));
        assertTrue(shader.fragment().contains("if (!causticaIsWater)"));
        assertTrue(shader.fragment().contains("causticaSurfaceAlbedo = causticaLocalAlbedo;"));
        assertTrue(shader.fragment().contains("192.0/255.0"));
        assertTrue(shader.fragment().contains("causticaPackedLight"));
        assertTrue(shader.vertex().contains("layout(location=10) out vec2 causticaLightLevels"));
    }
}
