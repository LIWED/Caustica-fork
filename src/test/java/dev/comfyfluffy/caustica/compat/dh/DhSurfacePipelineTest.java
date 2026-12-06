package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.pipeline.CompareOp;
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
        assertEquals("caustica",surface.getShaders().get(ShaderType.VERTEX).getNamespace());
        assertEquals("caustica",surface.getShaders().get(ShaderType.FRAGMENT).getNamespace());
        assertEquals(original.getDepthStencilState(),surface.getDepthStencilState());
        assertEquals(original.getColorTargetStates().getFirst(),surface.getColorTargetStates().getFirst());
        assertSame(original.getVertexFormatBinding(0),surface.getVertexFormatBinding(0));assertEquals(3,surface.getColorTargetStates().size());
        assertTrue(surface.getColorTargetStates().get(1).blendFunction().isEmpty());
        assertTrue(surface.getColorTargetStates().get(2).blendFunction().isEmpty());
    }

    @Test void ordinaryPackedKeepsSingleTargetAndOriginalBindingLayout() {
        var bindings = BindGroupLayout.builder().withUniform("uLightMap", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("uBlockAtlas", UniformType.COMBINED_IMAGE_SAMPLER).build();
        var original = RenderPipeline.builder().withLocation(Identifier.parse("distanthorizons:opaque_terrain"))
                .withVertexShader(Identifier.parse("distanthorizons:terrain/blaze/vert"))
                .withFragmentShader(Identifier.parse("distanthorizons:terrain/blaze/frag"))
                .withBindGroupLayout(bindings)
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, true))
                .withColorTargetState(ColorTargetState.DEFAULT).withCull(true)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR).build();
        var ordinaryPacked = DhSurfacePipeline.buildPacked(original, false);
        var mrtPacked = DhSurfacePipeline.buildPacked(original, true);
        assertEquals(original.getColorTargetStates(), ordinaryPacked.getColorTargetStates());
        assertEquals(original.getBindGroupLayouts(), ordinaryPacked.getBindGroupLayouts());
        assertEquals(original.getDepthStencilState(), ordinaryPacked.getDepthStencilState());
        assertEquals(original.getVertexFormatBindings(), ordinaryPacked.getVertexFormatBindings());
        assertEquals(original.isCull(), ordinaryPacked.isCull());
        assertEquals(3, mrtPacked.getColorTargetStates().size());
        assertNotEquals(ordinaryPacked.getShaders().get(ShaderType.VERTEX), mrtPacked.getShaders().get(ShaderType.VERTEX));
        assertNotEquals(DhSurfacePipeline.build(original).getShaders().get(ShaderType.VERTEX), mrtPacked.getShaders().get(ShaderType.VERTEX));
    }

    @Test void compareAlternatesAtTheActualSampledFrameIds() {
        assertTrue(DistantHorizonsCompat.packedOpaqueForFrame("packed", 16));
        assertFalse(DistantHorizonsCompat.packedOpaqueForFrame("original", 32));
        assertTrue(DistantHorizonsCompat.packedOpaqueForFrame("compare", 0));
        assertFalse(DistantHorizonsCompat.packedOpaqueForFrame("compare", 16));
        assertTrue(DistantHorizonsCompat.packedOpaqueForFrame("compare", 32));
        assertTrue(DistantHorizonsCompat.packedOpaqueForFrame("compare", 7));
        assertFalse(DistantHorizonsCompat.packedOpaqueForFrame("compare", 8));
        assertFalse(DistantHorizonsCompat.packedOpaqueForFrame("compare", 23));
        assertTrue(DistantHorizonsCompat.packedOpaqueForFrame("compare", 24));
    }

    @Test void rtOnlyPipelineClearsBlendEvenForTransparentPassAndDropsUnusedUniforms() {
        var blended = new ColorTargetState(java.util.Optional.of(BlendFunction.TRANSLUCENT),
                com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_ALL);
        var original = RenderPipeline.builder().withLocation(Identifier.parse("distanthorizons:transparent_terrain"))
                .withVertexShader(Identifier.parse("distanthorizons:terrain/blaze/vert"))
                .withFragmentShader(Identifier.parse("distanthorizons:terrain/blaze/frag"))
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, true))
                .withColorTargetState(blended).withCull(true)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR).build();

        var rtOnly = DhSurfacePipeline.build(original, true, false, true, false);
        assertEquals(2, rtOnly.getColorTargetStates().size());
        assertTrue(rtOnly.getColorTargetStates().get(0).blendFunction().isEmpty(), "Water albedo must not alpha-blend");
        assertTrue(rtOnly.getColorTargetStates().get(1).blendFunction().isEmpty());
        var rtUniforms = BindGroupLayout.flattenUniforms(rtOnly.getBindGroupLayouts()).stream().map(BindGroupLayout.UniformDescription::name).toList();
        assertFalse(rtUniforms.contains("uLightMap"));
        assertTrue(rtUniforms.contains("uBlockAtlas"));

        var fastRt = DhSurfacePipeline.build(original, true, false, true, true);
        var fastUniforms = BindGroupLayout.flattenUniforms(fastRt.getBindGroupLayouts()).stream().map(BindGroupLayout.UniformDescription::name).toList();
        assertFalse(fastUniforms.contains("uLightMap"));
        assertFalse(fastUniforms.contains("uBlockAtlas"));
    }
}
