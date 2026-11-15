package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.blaze3d.systems.RenderPassDescriptor;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuTextureView;
import org.joml.Vector4fc;
import java.util.*;
import java.util.function.Supplier;
/** The exact descriptor used by the native MRT adapter, testable without a graphics device. */
final class DhSurfacePassDescriptor {
    static RenderPassDescriptor create(Supplier<String> name,GpuTextureView color,Optional<Vector4fc> clear,
            GpuTextureView depth,OptionalDouble clearDepth,GpuTextureView albedo,GpuTextureView metadata,Optional<Vector4fc> surfaceClear){
        return RenderPassDescriptor.create(name).withColorAttachment(color,clear)
                .withColorAttachment(albedo,surfaceClear).withColorAttachment(metadata,surfaceClear)
                .withDepthAttachment(depth,clearDepth)
                .withRenderArea(new RenderPass.RenderArea(0,0,color.getWidth(0),color.getHeight(0)));
    }
}
