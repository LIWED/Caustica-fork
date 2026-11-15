package dev.comfyfluffy.caustica.compat.dh;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.textures.*;
import org.joml.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class DhSurfacePassDescriptorTest {
    private static final class Texture extends GpuTexture {
        private boolean closed;
        Texture(int w,int h){super(USAGE_RENDER_ATTACHMENT|USAGE_TEXTURE_BINDING,"descriptor fixture",GpuFormat.RGBA8_UNORM,w,h,1,4);}
        @Override public void close(){closed=true;}
        @Override public boolean isClosed(){return closed;}
    }
    private static final class View extends GpuTextureView {
        private boolean closed;
        View(int w,int h,int mip){super(new Texture(w,h),mip,1);}
        @Override public void close(){closed=true;}
        @Override public boolean isClosed(){return closed;}
    }
    @Test void nativeMrtDescriptorAlwaysProvidesTheActualColorViewRenderArea(){
        for(int[] size:new int[][]{{854,480,0},{1920,1080,0},{480,854,0},{1024,512,1},{1,1,0}}){
            var color=new View(size[0],size[1],size[2]);int w=color.getWidth(0),h=color.getHeight(0);
            var depth=new View(w,h,0);var albedo=new View(w,h,0);var metadata=new View(w,h,0);
            var descriptor=DhSurfacePassDescriptor.create(()->"actual MRT fixture",color,Optional.empty(),depth,OptionalDouble.empty(),albedo,metadata,Optional.of(new Vector4f()));
            assertNotNull(descriptor.renderArea,"RenderPassDescriptor.renderArea must be provided");
            assertEquals(0,descriptor.renderArea.x());assertEquals(0,descriptor.renderArea.y());
            assertEquals(w,descriptor.renderArea.width());assertEquals(h,descriptor.renderArea.height());
            assertEquals(3,descriptor.colorAttachments.size());assertSame(color,descriptor.colorAttachments.get(0).textureView());
            assertSame(depth,descriptor.depthAttachment.textureView());
        }
    }
    @Test void nativeClearAndPreservedTransparentLayerSemanticsRemainIntact(){
        var color=new View(854,480,0);var d=new View(854,480,0);var a=new View(854,480,0);var m=new View(854,480,0);
        Optional<Vector4fc> original=Optional.of(new Vector4f(1,0,0,1));
        var descriptor=DhSurfacePassDescriptor.create(()->"transparent",color,original,d,OptionalDouble.of(.75),a,m,Optional.empty());
        assertSame(original,descriptor.colorAttachments.get(0).clearValue());
        assertTrue(descriptor.colorAttachments.get(1).clearValue().isEmpty());assertTrue(descriptor.colorAttachments.get(2).clearValue().isEmpty());
        assertEquals(.75,descriptor.depthAttachment.clearValue().orElseThrow());
    }
}
