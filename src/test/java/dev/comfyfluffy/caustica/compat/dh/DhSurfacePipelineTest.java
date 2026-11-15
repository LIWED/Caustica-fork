package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfacePipelineTest {
    @Test void actualFactoryPreservesNativeStateAndBuildsThreeTargetsWithCustomShaderIds(){
        var original=RenderPipeline.builder().withLocation(Identifier.parse("distanthorizons:opaque_terrain"))
            .withVertexShader(Identifier.parse("distanthorizons:terrain/blaze/vert"))
            .withFragmentShader(Identifier.parse("distanthorizons:terrain/blaze/frag"))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN,true))
            .withColorTargetState(ColorTargetState.DEFAULT).withCull(true)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withVertexBinding(0,DefaultVertexFormat.POSITION_COLOR).build();
        var surface=DhSurfacePipeline.build(original);
        assertEquals("caustica",surface.getVertexShader().getNamespace());assertEquals("caustica",surface.getFragmentShader().getNamespace());
        assertEquals(original.getDepthStencilState(),surface.getDepthStencilState());assertEquals(original.getColorTargetState(),surface.getColorTargetState());
        assertSame(original.getVertexFormatBinding(0),surface.getVertexFormatBinding(0));assertEquals(3,surface.getColorTargetStates().length);
        assertTrue(surface.getColorTargetStates()[1].blendFunction().isEmpty());assertTrue(surface.getColorTargetStates()[2].blendFunction().isEmpty());
    }
}
