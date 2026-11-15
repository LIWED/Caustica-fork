package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.shaders.UniformType;
import net.minecraft.resources.Identifier;
import java.util.Optional;
/** Pure native MRT pipeline construction, independently testable without a device. */
final class DhSurfacePipeline {
    static RenderPipeline build(RenderPipeline p){
            var bindings=BindGroupLayout.builder().withSampler("uLightMap").withSampler("uBlockAtlas")
                    .withUniform("vertUniqueUniformBlock",UniformType.UNIFORM_BUFFER).withUniform("vertSharedUniformBlock",UniformType.UNIFORM_BUFFER)
                    .withUniform("fragUniformBlock",UniformType.UNIFORM_BUFFER).withUniform("CausticaSurface",UniformType.UNIFORM_BUFFER).build();
            return RenderPipeline.builder().withLocation(Identifier.parse("caustica:dh_surface/"+p.getLocation().getPath()))
                    .withVertexShader(Identifier.parse("caustica:dh_surface/terrain")).withFragmentShader(Identifier.parse("caustica:dh_surface/terrain"))
                    .withBindGroupLayout(bindings).withCull(p.isCull()).withPolygonMode(p.getPolygonMode())
                    .withDepthStencilState(p.getDepthStencilState()).withPrimitiveTopology(p.getPrimitiveTopology()).withVertexBinding(0,p.getVertexFormatBinding(0))
                    .withColorTargetState(0,p.getColorTargetState())
                    .withColorTargetState(1,new ColorTargetState(Optional.empty(),GpuFormat.RGBA8_UNORM,ColorTargetState.WRITE_ALL))
                    .withColorTargetState(2,new ColorTargetState(Optional.empty(),GpuFormat.RGBA8_UNORM,ColorTargetState.WRITE_ALL)).build();

    }
}
