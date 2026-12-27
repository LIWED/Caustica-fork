package dev.comfyfluffy.caustica.compat.dh;

import com.seibel.distanthorizons.common.render.blaze.wrappers.buffer.BlazeVertexBufferWrapper;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.util.objects.SortedArraySet;
import com.seibel.distanthorizons.core.wrapperInterfaces.render.objects.IVertexBufferWrapper;

/** Helpers for inspecting DH render buffer sets without retaining containers across frames. */
final class DhLodBuffers {
    private DhLodBuffers() {}

    static boolean hasTransparentDraws(SortedArraySet<LodBufferContainer> buffers) {
        if (buffers == null) return false;
        for (int i = 0, count = buffers.size(); i < count; i++) {
            LodBufferContainer container = buffers.get(i);
            if (container == null || container.vboTransparentWrappers == null) continue;
            for (IVertexBufferWrapper wrapper : container.vboTransparentWrappers) {
                if (wrapper instanceof BlazeVertexBufferWrapper blaze
                        && blaze.uploaded
                        && blaze.vertexCount != 0
                        && blaze.indexCount > 0
                        && blaze.vertexGpuBuffer != null
                        && !blaze.vertexGpuBuffer.isClosed()) {
                    return true;
                }
            }
        }
        return false;
    }
}
