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
        return build(original, true, false, false, false);
    }

    static RenderPipeline buildPacked(RenderPipeline original, boolean mrt) {
        return build(original, mrt, true, false, false);
    }

    static RenderPipeline build(RenderPipeline original, boolean mrt, boolean packed, boolean rtOnly, boolean fastMaterial) {
        String directory = rtOnly ? "dh_rt/" : (mrt ? "dh_surface/" : "dh_opaque/");
        String suffix = (packed ? "_packed" : "") + (fastMaterial ? "_fast" : "");
        var shader = Identifier.parse("caustica:" + directory + "terrain" + suffix);
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.parse("caustica:" + directory + original.getLocation().getPath() + suffix))
                .withVertexShader(shader).withFragmentShader(shader)
                .withCull(original.isCull()).withPolygonMode(original.getPolygonMode())
                .withDepthStencilState(original.getDepthStencilState())
                .withPrimitiveTopology(original.getPrimitiveTopology());
        var vertexBindings = original.getVertexFormatBindings();
        for (int binding = 0; binding < vertexBindings.size(); binding++) {
            var format = vertexBindings.get(binding);
            if (format != null) builder.withVertexBinding(binding, format);
        }

        if (rtOnly) {
            var layout = BindGroupLayout.builder();
            if (!fastMaterial) layout.withUniform("uBlockAtlas", UniformType.COMBINED_IMAGE_SAMPLER);
            layout.withUniform("vertUniqueUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("vertSharedUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("fragUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("CausticaSurface", UniformType.UNIFORM_BUFFER);
            var surfaceTarget = new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_ALL);
            builder.withBindGroupLayout(layout.build())
                    .withColorTargetState(0, surfaceTarget)
                    .withColorTargetState(1, surfaceTarget);
        } else if (mrt) {
            var layout = BindGroupLayout.builder()
                    .withUniform("uLightMap", UniformType.COMBINED_IMAGE_SAMPLER);
            if (!fastMaterial) layout.withUniform("uBlockAtlas", UniformType.COMBINED_IMAGE_SAMPLER);
            layout.withUniform("vertUniqueUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("vertSharedUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("fragUniformBlock", UniformType.UNIFORM_BUFFER)
                    .withUniform("CausticaSurface", UniformType.UNIFORM_BUFFER);
            var surfaceTarget = new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_ALL);
            builder.withColorTargetState(0, original.getColorTargetStates().getFirst())
                    .withBindGroupLayout(layout.build())
                    .withColorTargetState(1, surfaceTarget)
                    .withColorTargetState(2, surfaceTarget);
        } else {
            builder.withColorTargetState(0, original.getColorTargetStates().getFirst());
            original.getBindGroupLayouts().forEach(builder::withBindGroupLayout);
        }
        return builder.build();
    }
}
