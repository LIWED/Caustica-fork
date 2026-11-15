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
        byte[] bytes=new byte[64];var b=ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
        int[][] points={{0,128,0},{0,128,16},{16,128,16},{16,128,0}};
        for(int v=0;v<4;v++) {
            int o=v*16;b.putShort(o,(short)points[v][0]).putShort(o+2,(short)points[v][1]).putShort(o+4,(short)points[v][2]);
            b.put(o+8,(byte)63).put(o+9,(byte)118).put(o+10,(byte)228).put(o+11,(byte)191).put(o+12,(byte)material).put(o+13,(byte)1);
        }
        return LodMeshDecoder.decode(new LodMeshSource.Mesh(1,0,-64,0,1,List.of(),List.of(bytes),new float[]{1,1,1,1,1,1}));
    }
    @Test void decodedStillWaterMeetsTheActualVanillaSurface() {
        float expected=63+renderedSourceHeight();var mesh=decode(12);
        for(int v=0;v<4;v++)assertEquals(expected,-64+mesh.positions()[v*3+1],1e-5,"DH water leaves a physical step at the near boundary");
    }
    @Test void otherMaterialsKeepTheirNativePositions() {
        for(int material:new int[]{0,4,6,15})for(int v=0;v<4;v++)assertEquals(128,decode(material).positions()[v*3+1]);
    }
    @Test void nativeShaderUsesTheSameWaterPlacementAndRawTint() throws Exception {
        byte[] vertex,fragment;
        try(var in=getClass().getResourceAsStream("/fixtures/dh-native/vert.vsh")){assertNotNull(in);vertex=in.readAllBytes();}
        try(var in=getClass().getResourceAsStream("/fixtures/dh-native/frag.fsh")){assertNotNull(in);fragment=in.readAllBytes();}
        var shader=DhSurfaceShaders.adapt(vertex,fragment);
        assertTrue(shader.vertex().contains("if (irisMaterial == 12u) causticaPosition.y -= "+Float.toString(LodWaterSurface.LOWERING)));
        assertTrue(shader.fragment().contains("== 12u) causticaSurfaceAlbedo = causticaUnlitColor; else causticaSurfaceAlbedo = causticaUnlitMain();"));
        assertTrue(shader.fragment().contains("192.0/255.0"));
        assertTrue(shader.fragment().contains("causticaPackedLight"));
        assertTrue(shader.vertex().contains("layout(location=10) out vec2 causticaLightLevels"));
    }
}
