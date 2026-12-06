package dev.comfyfluffy.caustica.rt;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import dev.comfyfluffy.caustica.rt.accel.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.*;
import org.lwjgl.vulkan.*;
import java.nio.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.*;

/** Borrowed native images and an independently tracked descriptor/parameter ring, set3. */
public final class RtNativeSurface {
    private static final int RING=6,PARAM_BYTES=160;
    private long layout,pool;private RtContext ctx;private RtImage dummy;private final Slot[] slots=new Slot[RING];private int cursor;
    private static final class Slot {long set;RtBuffer parameters;final RtGpuExecutor.TrackedGraphicsUse use=new RtGpuExecutor.TrackedGraphicsUse();}
    public record Frame(long address,long descriptor,RtGpuExecutor.TrackedGraphicsUse use) {}
    public static float farLimit(FarTerrainSource.Frame frame){
        if(frame==null)return 10000;
        float far=frame.farClip();boolean finite=true;
        for(int x=-1;x<=1;x+=2)for(int y=-1;y<=1;y+=2){
            var p=frame.inverseModelViewProjection().transformProject(new Vector3f(x,y,0));
            if(p.isFinite())far=Math.max(far,p.length());else finite=false;
        }
        if(!finite)far=Math.max(far,frame.farClip()*4);
        return Math.max(10000,far*1.01f+1);
    }
    public long ensureLayout(RtContext context){
        if(layout!=0)return layout;ctx=context;
        try(var stack=MemoryStack.stackPush()) {
            var bindings=VkDescriptorSetLayoutBinding.calloc(6,stack);
            for(int i=0;i<6;i++)bindings.get(i).binding(i).descriptorType(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR);
            var value=stack.mallocLong(1);
            RtContext.check(vkCreateDescriptorSetLayout(ctx.vk(),VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(bindings),null,value),"native surface layout");layout=value.get(0);
            var size=VkDescriptorPoolSize.calloc(1,stack);size.get(0).type(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(6*RING);
            RtContext.check(vkCreateDescriptorPool(ctx.vk(),VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(RING).pPoolSizes(size),null,value),"native surface descriptor pool");pool=value.get(0);
            for(int i=0;i<RING;i++) {
                var slot=new Slot();slots[i]=slot;
                RtContext.check(vkAllocateDescriptorSets(ctx.vk(),VkDescriptorSetAllocateInfo.calloc(stack).sType$Default().descriptorPool(pool).pSetLayouts(stack.longs(layout)),value),"native surface descriptor");slot.set=value.get(0);
                slot.parameters=ctx.createBuffer(PARAM_BYTES,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,true,"native surface parameters "+i);
            }
            dummy=ctx.createStorageImage(1,1,VK_FORMAT_R8G8B8A8_UNORM,"inactive native surface");
        }catch(RuntimeException|Error error){destroy();throw error;}
        return layout;
    }
    public Frame prepare(VkCommandBuffer cmd,FarTerrainSource.Frame frame,int renderWidth,int renderHeight){
        if(layout==0)throw new IllegalStateException("Native surface layout is uninitialized");
        var slot=slots[cursor];cursor=(cursor+1)%RING;ctx.gpuExecutor().graphicsUseWaiter().await(slot.use);
        long[] views={dummy.view,dummy.view,dummy.view,dummy.view,dummy.view,dummy.view};boolean valid=false;
        var surface=frame==null?null:frame.surface();
        if(surface!=null&&surface.sequence()==frame.sequence()&&surface.width()==frame.width()&&surface.height()==frame.height()) {
            var input=new com.mojang.renderpearl.api.textures.GpuTextureView[]{surface.albedo(),surface.metadata(),frame.depthView(),surface.opaqueAlbedo(),surface.opaqueMetadata(),surface.opaqueDepth()};
            valid=true;for(int i=0;i<6;i++){if(!(input[i] instanceof VulkanGpuTextureView v)||v.isClosed()){valid=false;break;}views[i]=v.vkImageView();}
        }
        if(!valid)java.util.Arrays.fill(views,dummy.view);
        if(valid) {
            var bytes=MemoryUtil.memByteBuffer(slot.parameters.mapped,PARAM_BYTES).order(ByteOrder.nativeOrder());
            frame.inverseModelViewProjection().get(0,bytes);new Matrix4f(frame.projection()).mul(frame.modelView()).get(64,bytes);
            bytes.putFloat(128,frame.width()).putFloat(132,frame.height()).putFloat(136,renderWidth).putFloat(140,renderHeight);
            bytes.putFloat(144,.001f).putFloat(148,.05f).putFloat(152,farLimit(frame)).putFloat(156,0);slot.parameters.flush(0,PARAM_BYTES);
        }
        try(var stack=MemoryStack.stackPush()) {
            var images=VkDescriptorImageInfo.calloc(6,stack);var writes=VkWriteDescriptorSet.calloc(6,stack);
            for(int i=0;i<6;i++) {
                images.get(i).imageView(views[i]).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
                writes.get(i).sType$Default().dstSet(slot.set).dstBinding(i).descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).pImageInfo(VkDescriptorImageInfo.create(images.get(i).address(),1));
            }
            vkUpdateDescriptorSets(ctx.vk(),writes,null);
            var barrier=VkMemoryBarrier.calloc(1,stack);barrier.get(0).sType$Default().srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT|VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT|VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT|VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT|VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,0,barrier,null,null);
        }
        return new Frame(valid?slot.parameters.deviceAddress:0,slot.set,slot.use);
    }
    public void submitted(Frame frame,RtGpuExecutor.GraphicsUse use){if(frame!=null)frame.use.mark(use);}
    public void destroy(){
        if(ctx==null)return;
        ctx.waitIdle();
        if(pool!=0)vkDestroyDescriptorPool(ctx.vk(),pool,null);pool=0;
        if(layout!=0)vkDestroyDescriptorSetLayout(ctx.vk(),layout,null);layout=0;
        for(int i=0;i<RING;i++)if(slots[i]!=null){if(slots[i].parameters!=null)slots[i].parameters.destroy();slots[i]=null;}
        if(dummy!=null)dummy.destroy();dummy=null;ctx=null;
    }
}
