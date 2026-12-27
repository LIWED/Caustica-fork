package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.*;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfacePassDescriptorTest {
    private static final class Texture implements GpuTexture {
        private final int width, height;
        private boolean closed;
        Texture(int w, int h) { width = w; height = h; }
        @Override public int getWidth(int mip) { return Math.max(1, width >> mip); }
        @Override public int getHeight(int mip) { return Math.max(1, height >> mip); }
        @Override public int getDepthOrLayers() { return 1; }
        @Override public int getMipLevels() { return 4; }
        @Override public GpuFormat getFormat() { return GpuFormat.RGBA8_UNORM; }
        @Override public int usage() { return USAGE_RENDER_ATTACHMENT | USAGE_TEXTURE_BINDING; }
        @Override public String getLabel() { return "descriptor fixture"; }
        @Override public void close(){closed=true;}
        @Override public boolean isClosed(){return closed;}
    }
    private static final class View implements GpuTextureView {
        private final Texture texture;
        private final int mip;
        private boolean closed;
        View(int w, int h, int mip) { texture = new Texture(w, h); this.mip = mip; }
        @Override public GpuTexture texture() { return texture; }
        @Override public int baseMipLevel() { return mip; }
        @Override public int mipLevels() { return 1; }
        @Override public int getWidth(int level) { return texture.getWidth(level + mip); }
        @Override public int getHeight(int level) { return texture.getHeight(level + mip); }
        @Override public void close(){closed=true;}
        @Override public boolean isClosed(){return closed;}
    }
    @Test void nativeMrtDescriptorAlwaysProvidesTheActualColorViewRenderArea(){
        for(int[] size:new int[][]{{854,480,0},{1920,1080,0},{480,854,0},{1024,512,1},{1,1,0}}){
            var color=new View(size[0],size[1],size[2]);int w=color.getWidth(0),h=color.getHeight(0);
            var depth=new View(w,h,0);var albedo=new View(w,h,0);var metadata=new View(w,h,0);
            var descriptor=DhSurfacePassDescriptor.create(()->"actual MRT fixture",color,Optional.empty(),depth,OptionalDouble.empty(),albedo,metadata,Optional.of(new Vector4f()));
            assertNotNull(descriptor.renderArea(),"RenderPassDescriptor.renderArea must be provided");
            assertEquals(0,descriptor.renderArea().x());assertEquals(0,descriptor.renderArea().y());
            assertEquals(w,descriptor.renderArea().width());assertEquals(h,descriptor.renderArea().height());
            assertEquals(3,descriptor.colorAttachments().size());assertSame(color,descriptor.colorAttachments().get(0).textureView());
            assertSame(depth,descriptor.depthAttachment().textureView());
        }
    }
    @Test void nativeClearAndPreservedTransparentLayerSemanticsRemainIntact(){
        var color=new View(854,480,0);var d=new View(854,480,0);var a=new View(854,480,0);var m=new View(854,480,0);
        Optional<Vector4fc> original=Optional.of(new Vector4f(1,0,0,1));
        var descriptor=DhSurfacePassDescriptor.create(()->"transparent",color,original,d,OptionalDouble.of(.75),a,m,Optional.empty());
        assertSame(original,descriptor.colorAttachments().get(0).clearValue());
        assertTrue(descriptor.colorAttachments().get(1).clearValue().isEmpty());assertTrue(descriptor.colorAttachments().get(2).clearValue().isEmpty());
        assertEquals(.75,descriptor.depthAttachment().clearValue().orElseThrow());
    }

    @Test void rtOnlyDescriptorHasTwoUnblendedAttachmentsAndExactArea() {
        var albedo = new View(1920, 1080, 0);
        var depth = new View(1920, 1080, 0);
        var meta = new View(1920, 1080, 0);
        Optional<Vector4fc> zero = Optional.of(new Vector4f());
        var descriptor = DhSurfacePassDescriptor.createRtOnly(() -> "rt-only", albedo, zero, depth, OptionalDouble.empty(), meta, zero);
        assertEquals(2, descriptor.colorAttachments().size());
        assertSame(albedo, descriptor.colorAttachments().get(0).textureView());
        assertSame(meta, descriptor.colorAttachments().get(1).textureView());
        assertSame(zero, descriptor.colorAttachments().get(0).clearValue());
        assertSame(zero, descriptor.colorAttachments().get(1).clearValue());
        assertEquals(1920, descriptor.renderArea().width());
        assertEquals(1080, descriptor.renderArea().height());
    }
}
