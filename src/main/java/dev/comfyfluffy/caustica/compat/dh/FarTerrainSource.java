package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Renderer-independent boundary for an optional, camera-aligned distant terrain pass. */
public interface FarTerrainSource {
    /** Renders with the current camera rotation. Returns null when the source cannot contribute. */
    Frame capture(Matrix4fc viewRotation);

    /** Runs already queued resource maintenance without rendering or enabling the source. */
    default void maintenance() {}
    default void release() {}

    /**
     * Borrowed same-frame unlit surfaces. Metadata stores face/material/validity/data.
     * Tag255 keeps legacy alpha in data; tag192 stores the native sky(low4)/block(high4) byte.
     * Original alpha remains in the unlit albedo view in both schemas.
     */
    record Surface(GpuTextureView albedo,GpuTextureView metadata,GpuTextureView opaqueAlbedo,
                   GpuTextureView opaqueMetadata,GpuTextureView opaqueDepth,int width,int height,long sequence,
                   boolean completeGenerationMetadata,boolean rtOnly) {
        public Surface(GpuTextureView albedo,GpuTextureView metadata,GpuTextureView opaqueAlbedo,
                       GpuTextureView opaqueMetadata,GpuTextureView opaqueDepth,int width,int height,long sequence,
                       boolean completeGenerationMetadata) {
            this(albedo, metadata, opaqueAlbedo, opaqueMetadata, opaqueDepth, width, height, sequence,
                    completeGenerationMetadata, false);
        }
    }

    /**
     * Textures and views belong to the source and must not be closed or retained across captures.
     * Matrices are owned copies in JOML convention. Depth is reverse-Z in [0, 1], with 0 as sky.
     * Color is the source's RGBA8 shaded output, without its fog, far fade or temporal AA.
     */
    record Frame(
            GpuTexture color,
            GpuTexture depth,
            GpuTextureView colorView,
            GpuTextureView depthView,
            Matrix4f projection,
            Matrix4f inverseProjection,
            Matrix4f modelView,
            Matrix4f inverseModelViewProjection,
            float nearClip,
            float farClip,
            int worldYOffset,
            int width,
            int height,
            long sequence,Surface surface) {
        public Frame(GpuTexture color,GpuTexture depth,GpuTextureView colorView,GpuTextureView depthView,
                     Matrix4f projection,Matrix4f inverseProjection,Matrix4f modelView,Matrix4f inverseModelViewProjection,
                     float nearClip,float farClip,int worldYOffset,int width,int height,long sequence) {
            this(color,depth,colorView,depthView,projection,inverseProjection,modelView,inverseModelViewProjection,
                    nearClip,farClip,worldYOffset,width,height,sequence,null);
        }
    }
}
