package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.joml.Vector4fc;
import java.util.*;
import java.util.function.Supplier;
/** The exact descriptor used by the native MRT adapter, testable without a graphics device. */
final class DhSurfacePassDescriptor {
    static RenderPassDescriptor create(Supplier<String> name,GpuTextureView color,Optional<Vector4fc> clear,
            GpuTextureView depth,OptionalDouble clearDepth,GpuTextureView albedo,GpuTextureView metadata,Optional<Vector4fc> surfaceClear){
        return new RenderPassDescriptor(name, List.of(
                new RenderPassDescriptor.Attachment<>(color, clear),
                new RenderPassDescriptor.Attachment<>(albedo, surfaceClear),
                new RenderPassDescriptor.Attachment<>(metadata, surfaceClear)),
                new RenderPassDescriptor.Attachment<>(depth, clearDepth),
                new RenderPass.RenderArea(0, 0, color.getWidth(0), color.getHeight(0)));
    }

    static RenderPassDescriptor createRtOnly(Supplier<String> name, GpuTextureView albedo, Optional<Vector4fc> clearAlbedo,
            GpuTextureView depth, OptionalDouble clearDepth, GpuTextureView metadata, Optional<Vector4fc> clearMeta) {
        return new RenderPassDescriptor(name, List.of(
                new RenderPassDescriptor.Attachment<>(albedo, clearAlbedo),
                new RenderPassDescriptor.Attachment<>(metadata, clearMeta)),
                new RenderPassDescriptor.Attachment<>(depth, clearDepth),
                new RenderPass.RenderArea(0, 0, albedo.getWidth(0), albedo.getHeight(0)));
    }
}
