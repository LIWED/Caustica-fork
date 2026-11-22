package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.minecraft.resources.Identifier;
import java.util.Optional;
/** Build the native terrain variations with the same raster state and vertex bindings. */
final class DhSurfacePipeline {
    static RenderPipeline build(RenderPipeline original) {
        return build(original, true, false);
    }

    static RenderPipeline buildPacked(RenderPipeline original, boolean mrt) {
        return build(original, mrt, true);
    }

    private static RenderPipeline build(RenderPipeline original, boolean mrt, boolean packed) {
        String directory = mrt ? "dh_surface/" : "dh_opaque/";
        String suffix = packed ? "_packed" : "";
        var shader = Identifier.parse("caustica:" + directory + "terrain" + suffix);
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.parse("caustica:" + directory + original.getLocation().getPath() + suffix))
                .withVertexShader(shader).withFragmentShader(shader)
                .withCull(original.isCull()).withPolygonMode(original.getPolygonMode())
                .withDepthStencilState(original.getDepthStencilState())
                .withPrimitiveTopology(original.getPrimitiveTopology())
                .withColorTargetState(0, original.getColorTargetStates().getFirst());
        var vertexBindings = original.getVertexFormatBindings();
        for (int binding = 0; binding < vertexBindings.size(); binding++) {
            var format = vertexBindings.get(binding);
            if (format != null) builder.withVertexBinding(binding, format);
        }

        if (mrt) {
            var bindings = BindGroupLayout.builder().withUniform("uLightMap", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("uBlockAtlas", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("vertUniqueUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("vertSharedUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("fragUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("CausticaSurface", UniformType.UNIFORM_BUFFER).build();
            var surfaceTarget = new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_ALL);
            builder.withBindGroupLayout(bindings).withColorTargetState(1, surfaceTarget).withColorTargetState(2, surfaceTarget);
        } else {
            original.getBindGroupLayouts().forEach(builder::withBindGroupLayout);
        }
        return builder.build();
    }
}
