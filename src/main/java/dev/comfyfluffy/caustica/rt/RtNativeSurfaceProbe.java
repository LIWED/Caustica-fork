package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.api.GpuFormat;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.renderpearl.api.textures.GpuTexture;
import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import dev.comfyfluffy.caustica.rt.accel.*;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.CausticaMod;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.*;
import org.lwjgl.vulkan.*;
import org.lwjgl.util.vma.Vma;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.lwjgl.vulkan.VK10.*;

/** Test-build, explicitly requested, at most3 actual-frame readbacks. Never an automatic timed capture. */
public final class RtNativeSurfaceProbe {
    private static final boolean ENABLED=enabled();
    private static final AtomicInteger REQUESTS=new AtomicInteger();
    private static final long START=System.currentTimeMillis();
    private static long lastPendingPoll;
    private static boolean cachedCapturePending;
    private long lastPoll;private Pending pending;
    static final int LIGHTING_FLAG=1<<14;
    private String preparedLightingRequest;private long preparedLightingSequence=-1,lastLightingPoll;
    record Region(String name,int x,int y,int width,int height,int components,long offset,String format) {
        Region(String name,int x,int y,int width,int height,int components,long offset){this(name,x,y,width,height,components,offset,"FLOAT16");}
        long bytes(){return (long)width*height*components*(format.equals("FLOAT16")?2:format.equals("FLOAT32")||format.equals("UINT32")?4:1);}
    }
    record Layout(long nativeDepthOffset,long guideDepthOffset,long protectionOffset,long baseBytes,long total,List<Region> regions) {}
    static Layout layout(int w,int h,int rw,int rh,boolean extended) {
        return layout(w,h,rw,rh,extended?2:1,false);
    }
    static Layout layout(int w,int h,int rw,int rh,int version,boolean nativeColor) {
        if(version<1||version>4)throw new IllegalArgumentException("Unknown probe version");
        if(w<1||h<1||rw<1||rh<1)throw new IllegalArgumentException("Invalid probe dimensions");
        long nativeBytes=Math.multiplyExact(Math.multiplyExact((long)w,h),4L);
        long guideBytes=Math.multiplyExact(Math.multiplyExact((long)rw,rh),4L);
        long guideOffset=Math.multiplyExact(nativeBytes,2L),protectionOffset=Math.addExact(guideOffset,guideBytes);
        long base=Math.addExact(protectionOffset,Math.multiplyExact(guideBytes,4L)),total=base;
        List<Region> regions=new ArrayList<>();
        if(version>=2)for(String name:List.of("noisy","denoised","albedo","normal","motion")) {
            boolean display=name.equals("denoised");int iw=display?w:rw,ih=display?h:rh;
            int cw=Math.min(iw,display?384:192),ch=Math.min(ih,display?256:128);
            long offset=Math.addExact(total,7L)&~7L;
            Region region=new Region(name,(iw-cw)/2,(ih-ch)/2,cw,ch,name.equals("motion")?2:4,offset);
            regions.add(region);total=Math.addExact(offset,region.bytes());
        }
        if(version>=3)for(String name:List.of("opaqueDepth","opaqueMetadata","opaqueAlbedo","nativeAlbedo","nativeColor")) {
            if(name.equals("nativeColor")&&!nativeColor)continue;
            int cw=Math.min(w,384),ch=Math.min(h,256);long offset=Math.addExact(total,7L)&~7L;
            Region region=new Region(name,(w-cw)/2,(h-ch)/2,cw,ch,name.equals("opaqueDepth")?1:4,offset,name.equals("opaqueDepth")?"FLOAT32":"UNORM8");
            regions.add(region);total=Math.addExact(offset,region.bytes());
        }
        if(version>=4) {
            int cw=Math.min(rw,192),ch=Math.min(rh,128);long offset=Math.addExact(total,7L)&~7L;
            Region region=new Region("lightingContributions",(rw-cw)/2,(rh-ch)/2,cw,ch,12,offset,"UINT32");
            regions.add(region);total=Math.addExact(offset,region.bytes());
        }
        if(version>=4) {
            int cw=Math.min(rw,192),ch=Math.min(rh,128);long offset=Math.addExact(total,7L)&~7L;
            Region region=new Region("lightingRayOrigins",(rw-cw)/2,(rh-ch)/2,cw,ch,12,offset,"UINT32");
            regions.add(region);total=Math.addExact(offset,region.bytes());
        }
        return new Layout(nativeBytes,guideOffset,protectionOffset,base,total,List.copyOf(regions));
    }
    static void clearPadding(byte[] bytes,Layout layout) {
        if(bytes.length!=layout.total())throw new IllegalArgumentException("Readback size differs from layout");
        long end=layout.baseBytes();
        for(Region region:layout.regions()) {
            Arrays.fill(bytes,Math.toIntExact(end),Math.toIntExact(region.offset()),(byte)0);
            end=region.offset()+region.bytes();
        }
    }
    private static final class Pending {
        final RtContext ctx;final RtBuffer buffer;final Path directory;final String name,metadata;final byte[] params;final Layout layout;
        final AtomicBoolean claimed=new AtomicBoolean();boolean accepted;
        Pending(RtContext c,RtBuffer b,Path d,String n,String m,byte[] p,Layout l){ctx=c;buffer=b;directory=d;name=n;metadata=m;params=p;layout=l;}
    }
    private static boolean enabled(){try(var in=RtNativeSurfaceProbe.class.getResourceAsStream("/caustica/dh-surface-probe.properties")){if(in==null)return false;var p=new Properties();p.load(in);return Boolean.parseBoolean(p.getProperty("enabled","false"));}catch(Exception e){return false;}}
    static boolean lightingRequest(String request){return request.matches("CAUSTICA_DH_SURFACE_V4 [0-9a-f]{32}");}
    public static boolean captureRequested() {
        if (!ENABLED || REQUESTS.get() >= 3) return false;
        long now = System.nanoTime();
        if (now - lastPendingPoll < 250_000_000L) return cachedCapturePending;
        lastPendingPoll = now;
        try {
            Path marker = Minecraft.getInstance().gameDirectory.toPath().resolve("caustica-diagnostics/dh-surface/request-capture.txt");
            if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) > 128
                    || Files.getLastModifiedTime(marker).toMillis() < START) {
                cachedCapturePending = false;
                return false;
            }
            String request = Files.readString(marker, StandardCharsets.US_ASCII).strip();
            cachedCapturePending = request.matches("CAUSTICA_DH_SURFACE_V[1234] [0-9a-f]{32}");
            return cachedCapturePending;
        } catch (Exception ignored) {
            cachedCapturePending = false;
            return false;
        }
    }
    /** Peek only. The normal accepted-frame capture consumes the marker after Pass B has recorded. */
    public boolean prepareLighting(FarTerrainSource.Frame source) {
        if(!ENABLED||pending!=null||REQUESTS.get()>=3||source==null||source.surface()==null)return false;
        long now=System.nanoTime();
        if(now-lastLightingPoll<250_000_000L) {
            if(preparedLightingRequest!=null)preparedLightingSequence=source.sequence();
            return preparedLightingRequest!=null;
        }
        lastLightingPoll=now;preparedLightingRequest=null;preparedLightingSequence=-1;
        try {
            Path marker=Minecraft.getInstance().gameDirectory.toPath().resolve("caustica-diagnostics/dh-surface/request-capture.txt");
            if(!Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)||Files.size(marker)>128||Files.getLastModifiedTime(marker).toMillis()<START)return false;
            String request=Files.readString(marker,StandardCharsets.US_ASCII).strip();if(!lightingRequest(request))return false;
            preparedLightingRequest=request;preparedLightingSequence=source.sequence();return true;
        }catch(Exception ignored){return false;}
    }
    public void capture(RtContext ctx,VkCommandBuffer cmd,FarTerrainSource.Frame source,RtImage depth,RtImage protection,ByteBuffer params,boolean surfaceEnabled,
                        RtImage noisy,RtImage denoised,RtImage albedo,RtImage normal,RtImage motion,RtBuffer pathQueue,
                        WorldPushData world, RtLodScene.Frame lodFrame){
        if(!ENABLED||pending!=null||REQUESTS.get()>=3||source.surface()==null)return;
        long now=System.nanoTime();if(now-lastPoll<250_000_000L)return;lastPoll=now;
        try {
            Path directory=Minecraft.getInstance().gameDirectory.toPath().resolve("caustica-diagnostics/dh-surface");
            Path marker=directory.resolve("request-capture.txt");
            if(!Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)||Files.size(marker)>128||Files.getLastModifiedTime(marker).toMillis()<START)return;
            String request=Files.readString(marker,StandardCharsets.US_ASCII).strip();
            if(!request.matches("CAUSTICA_DH_SURFACE_V[1234] [0-9a-f]{32}"))return;
            int version=request.startsWith("CAUSTICA_DH_SURFACE_V4 ")?4:request.startsWith("CAUSTICA_DH_SURFACE_V3 ")?3:request.startsWith("CAUSTICA_DH_SURFACE_V2 ")?2:1;
            if(version==4&&(!request.equals(preparedLightingRequest)||preparedLightingSequence!=source.sequence()||pathQueue==null))return;
            boolean extended=version>=2;
            boolean nativeColor=version>=3&&source.color() instanceof VulkanGpuTexture
                    &&source.color().getFormat()==GpuFormat.RGBA8_UNORM&&(source.color().usage()&GpuTexture.USAGE_COPY_SRC)!=0;
            int w=source.width(),h=source.height(),rw=depth.width,rh=depth.height;
            Layout layout=layout(w,h,rw,rh,version,nativeColor);
            long nativeDepthOffset=layout.nativeDepthOffset(),guideDepthOffset=layout.guideDepthOffset(),protectionOffset=layout.protectionOffset(),total=layout.total();
            if(total>64L*1024*1024)throw new IllegalStateException("One-shot readback exceeds64MiB; preserve request and rendering");
            if(!(source.depth() instanceof VulkanGpuTexture nativeDepth)||!(source.surface().metadata().texture() instanceof VulkanGpuTexture meta))return;
            if(extended&&(denoised.width!=w||denoised.height!=h||noisy.width!=rw||noisy.height!=rh
                    ||albedo.width!=rw||albedo.height!=rh||normal.width!=rw||normal.height!=rh||motion.width!=rw||motion.height!=rh))return;
            Map<String,VulkanGpuTexture> nativeImages=new HashMap<>();
            if(version>=3) {
                var surface=source.surface();
                if(!(surface.opaqueDepth().texture() instanceof VulkanGpuTexture od)
                        ||!(surface.opaqueMetadata().texture() instanceof VulkanGpuTexture om)
                        ||!(surface.opaqueAlbedo().texture() instanceof VulkanGpuTexture oa)
                        ||!(surface.albedo().texture() instanceof VulkanGpuTexture na))return;
                nativeImages.put("opaqueDepth",od);nativeImages.put("opaqueMetadata",om);nativeImages.put("opaqueAlbedo",oa);nativeImages.put("nativeAlbedo",na);
                if(nativeColor)nativeImages.put("nativeColor",(VulkanGpuTexture)source.color());
            }
            Files.delete(marker);int number=REQUESTS.incrementAndGet();
            preparedLightingRequest=null;preparedLightingSequence=-1;
            String name="capture-"+source.sequence()+"-"+request.substring(request.lastIndexOf(' ')+1);
            byte[] parameters=new byte[544];params.duplicate().position(0).limit(544).get(parameters);
            StringBuilder regions=new StringBuilder("[");
            for(Region region:layout.regions()) {
                if(regions.length()>1)regions.append(',');
                regions.append("{\"name\":\"").append(region.name()).append("\",\"rect\":[").append(region.x()).append(',').append(region.y()).append(',').append(region.width()).append(',').append(region.height())
                        .append("],\"components\":").append(region.components()).append(",\"offset\":").append(region.offset()).append(",\"format\":\"").append(region.format()).append("\"}");
            }
            regions.append(']');
            String shadowContext = "";
            if (version >= 4) {
                var context = new JsonObject();
                context.add("lightDirection", vector(world.lightDir()));
                context.add("lightRadiance", vector(world.lightRadiance()));
                context.add("casterSelection", lodFrame.shadowSelection());
                shadowContext = ",\"shadowProbe\":" + context;
            }
            String json="{\"packetVersion\":"+version+",\"nativeMrtContract\":\"lit0-unlit1-meta2\",\"sequence\":"+source.sequence()+",\"requestNumber\":"+number+",\"nativeSurfaceEnabled\":"+surfaceEnabled
                    +",\"generationMetadataComplete\":"+source.surface().completeGenerationMetadata()
                    +",\"nativeColorCaptured\":"+nativeColor
                    +",\"lightingProbeSchema\":\""+(version>=4?"queue-record-rgb9e5-v3":"none")+"\""
                    +",\"opticalProbeSchema\":\""+(version>=4?"split-first-hit-rgb9e5-v2":"none")+"\""
                    +",\"waterWaves\":"+((world.flags() & 16) != 0)
                    +shadowContext
                    +",\"lightingSpp\":"+world.spp()+",\"lightingBounces\":"+world.maxBounces()+",\"lightingCount\":"+world.lightCount()+",\"lightingCandidates\":"+world.risCandidates()
                    +",\"source\":["+w+","+h+"],\"render\":["+rw+","+rh+"],\"offsets\":[0,"+nativeDepthOffset+","+guideDepthOffset+","+protectionOffset+"]"
                    +",\"baseBytes\":"+layout.baseBytes()+",\"regions\":"+regions
                    +",\"bytes\":"+total+",\"nativeDepthFormat\":\""+source.depth().getFormat()+"\",\"byteOrder\":\""+ByteOrder.nativeOrder()+"\""
                    +",\"scope\":\"same accepted frame metadata/depth/guides; optional linear FP16 noisy/RR/guide regions and typed native opaque/unlit/lit regions. Native RGBA8 color is not scene-linear HDR. No display/FPS claim\"}";
            var buffer=ctx.createBuffer(total,VK_BUFFER_USAGE_TRANSFER_DST_BIT,true,"native surface once readback");
            var task=new Pending(ctx,buffer,directory,name,json,parameters,layout);pending=task;
            try(var stack=MemoryStack.stackPush()) {
                var before=VkMemoryBarrier.calloc(1,stack);before.get(0).sType$Default().srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT|VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT|VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
                vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,before,null,null);
                copy(cmd,stack,meta.vkImage(),VK_IMAGE_ASPECT_COLOR_BIT,buffer.handle,0,w,h);
                copy(cmd,stack,nativeDepth.vkImage(),VK_IMAGE_ASPECT_DEPTH_BIT,buffer.handle,nativeDepthOffset,w,h);
                copy(cmd,stack,depth.image,VK_IMAGE_ASPECT_COLOR_BIT,buffer.handle,guideDepthOffset,rw,rh);
                copy(cmd,stack,protection.image,VK_IMAGE_ASPECT_COLOR_BIT,buffer.handle,protectionOffset,rw,rh);
                for(Region region:layout.regions()) {
                    if(region.name().equals("lightingContributions")||region.name().equals("lightingRayOrigins")) {
                        long pixelCount=Math.multiplyExact((long)rw,rh);
                        if(pathQueue.size<Math.multiplyExact(pixelCount,96L))throw new IllegalStateException("Missing second path queue record");
                        var copies=VkBufferCopy.calloc(region.height(),stack);
                        for(int row=0;row<region.height();row++)copies.get(row)
                                .srcOffset(((region.name().equals("lightingContributions")?pixelCount:0)+(long)(region.y()+row)*rw+region.x())*48L)
                                .dstOffset(region.offset()+(long)row*region.width()*48L).size((long)region.width()*48L);
                        vkCmdCopyBuffer(cmd,pathQueue.handle,buffer.handle,copies);continue;
                    }
                    var nativeImage=nativeImages.get(region.name());long image;int aspect=VK_IMAGE_ASPECT_COLOR_BIT;
                    if(nativeImage!=null){image=nativeImage.vkImage();if(region.name().equals("opaqueDepth"))aspect=VK_IMAGE_ASPECT_DEPTH_BIT;}
                    else {RtImage rt=switch(region.name()){case "noisy"->noisy;case "denoised"->denoised;case "albedo"->albedo;case "normal"->normal;case "motion"->motion;default->throw new IllegalStateException("Unknown probe region");};image=rt.image;}
                    copy(cmd,stack,image,aspect,buffer.handle,region.offset(),region.x(),region.y(),region.width(),region.height());
                }
                var after=VkMemoryBarrier.calloc(1,stack);after.get(0).sType$Default().srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT|VK_ACCESS_TRANSFER_READ_BIT).dstAccessMask(VK_ACCESS_HOST_READ_BIT|VK_ACCESS_SHADER_READ_BIT|VK_ACCESS_SHADER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT|VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,0,after,null,null);
            }
            CausticaMod.LOGGER.info("[DH surface probe] Explicit request{} recorded sequence{}, {} MiB; waiting for accepted graphics",number,source.sequence(),total/1048576);
        }catch(Exception e){
            if(pending!=null)throw new IllegalStateException("Native surface probe recording failed before submission",e);
            CausticaMod.LOGGER.warn("[DH surface probe] Capture unavailable; normal rendering continues",e);
        }
    }
    private static JsonArray vector(WorldPushData.Float4 value) {
        var components = new JsonArray(4);
        for (float component : new float[]{value.x(), value.y(), value.z(), value.w()}) {
            components.add(Float.isFinite(component) ? Float.valueOf(component) : null);
        }
        return components;
    }

    private static void copy(VkCommandBuffer cmd,MemoryStack stack,long image,int aspect,long buffer,long offset,int w,int h){
        copy(cmd,stack,image,aspect,buffer,offset,0,0,w,h);
    }
    private static void copy(VkCommandBuffer cmd,MemoryStack stack,long image,int aspect,long buffer,long offset,int x,int y,int w,int h){
        var region=VkBufferImageCopy.calloc(1,stack);region.get(0).bufferOffset(offset);region.get(0).imageSubresource().aspectMask(aspect).mipLevel(0).baseArrayLayer(0).layerCount(1);region.get(0).imageOffset().set(x,y,0);region.get(0).imageExtent().set(w,h,1);
        vkCmdCopyImageToBuffer(cmd,image,VK_IMAGE_LAYOUT_GENERAL,buffer,region);
    }
    public void submitted(RtGpuExecutor.GraphicsUse use){
        var p=pending;if(p==null||p.accepted)return;p.accepted=true;
        p.ctx.gpuExecutor().retireAfterGraphics(use,()->read(p));pending=null;
    }
    private static void read(Pending p){
        if(!p.claimed.compareAndSet(false,true))return;
        try {
            Vma.vmaInvalidateAllocation(p.ctx.vma(),p.buffer.allocation,0,p.buffer.size);
            byte[] data=new byte[Math.toIntExact(p.buffer.size)];MemoryUtil.memByteBuffer(p.buffer.mapped,data.length).get(data);
            clearPadding(data,p.layout);
            var worker=new Thread(()->{
                try{Files.createDirectories(p.directory);Files.write(p.directory.resolve(p.name+".bin"),data,StandardOpenOption.CREATE_NEW);Files.write(p.directory.resolve(p.name+".params.bin"),p.params,StandardOpenOption.CREATE_NEW);Files.writeString(p.directory.resolve(p.name+".json"),p.metadata,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);CausticaMod.LOGGER.info("[DH surface probe] Actual frame saved: {}",p.directory.resolve(p.name+".json"));}
                catch(Exception e){CausticaMod.LOGGER.warn("[DH surface probe] Saving failed",e);}
            },"Caustica native surface readback writer");worker.setDaemon(true);worker.start();
        }catch(RuntimeException e){CausticaMod.LOGGER.warn("[DH surface probe] Readback failed",e);}
        finally{p.buffer.destroy();}
    }
    public void abort(){var p=pending;if(p!=null&&!p.accepted&&p.claimed.compareAndSet(false,true))p.buffer.destroy();pending=null;preparedLightingRequest=null;preparedLightingSequence=-1;}
}
