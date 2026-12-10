"""Read committed Guide and packed physical records for the P3.0 comparison."""


def instrument_images(root, edit, before_rr=False):
    edit(root/"RtComposite.java", [
        ("int diagnostics = auditArm == null ? 0 : 1 << 18;", "int diagnostics = 0;"),
        ("continuationBytes += RtTirAudit.storageBytes(renderW, renderH);\n        ", ""),
        ("mvCurProjView, mvPushMatrix, sampleFrame);",
         """mvCurProjView, mvPushMatrix, sampleFrame, frameViewRotation, frameProjection,
                        new RtImage[]{gNormal,gAlbedo,gDepth,gMotion,gSpecAlbedo,gSpecMotion,gDisocclusionMask});"""),
    ])
    edit(root/"RtTirAudit.java", [
        ("org.joml.Matrix4fc cur, org.joml.Matrix4fc prev, int phase)",
         """org.joml.Matrix4fc cur, org.joml.Matrix4fc prev, int phase,
            org.joml.Matrix4fc viewRotation, org.joml.Matrix4fc projection, RtImage[] inputs)"""),
        ('+java.util.Arrays.toString(prev.get(new float[16]))+"}";',
         '+java.util.Arrays.toString(prev.get(new float[16]))'
         '+",\\"rrView\\":"+java.util.Arrays.toString(viewRotation.get(new float[16]))'
         '+",\\"rrProjection\\":"+java.util.Arrays.toString(projection.get(new float[16]))+"}";'),
        ('boolean reference=arm.startsWith("reference-");\n'
         '        int w=noisy.width,h=noisy.height,cw=Math.min(w,reference?460:WIDTH),ch=Math.min(h,reference?250:HEIGHT);',
         "int w=noisy.width,h=noisy.height,cw=w,ch=h;"),
        ("long guideBytes=reference ? 0 : pixels*RECORD;", "long guideBytes=0;"),
        ("long bytes=guideBytes+colorBytes+rrBytes+(long)rw*rh*4;",
         """long bytes=colorBytes+rrBytes+pixels*37;
        int[] bytesPerPixel={8,8,4,4,8,4,1};"""),
        ("""        var values=VkBufferCopy.calloc(1,stack);
        values.get(0).srcOffset((long)w*h*96).dstOffset(0).size(guideBytes);
        if (!reference) vkCmdCopyBuffer(cmd,queue.handle,buffer.handle,values);
""", ""),
        ("        captureImage(cmd,stack,display.image,buffer.handle,guideBytes+colorBytes+rrBytes,rx,ry,rw,rh);",
         """        long inputOffset=colorBytes+rrBytes;
        for (int i=0; i<inputs.length; i++) {
            captureImage(cmd,stack,inputs[i].image,buffer.handle,inputOffset,0,0,w,h);
            inputOffset+=pixels*bytesPerPixel[i];
        }"""),
    ])
    if before_rr:
        composite = root/"RtComposite.java"
        start = "            if (auditArm != null) {\n                wedgeAuditFrame = RtTirAudit.record("
        text = composite.read_text("utf-8")
        begin = text.index(start)
        end = text.index("\n            }",begin)+len("\n            }")
        record = text[begin:end]
        edit(composite, [
            (record, """            if (wedgeAuditFrame != null) {
                RtTirAudit.recordOutput(cmd,stack,output,rrOutput,wedgeAuditFrame);
            }"""),
            ("            // DLSS-RR denoise + upscale.", record+"\n            // DLSS-RR denoise + upscale."),
        ])
        edit(root/"RtTirAudit.java", [
            ("        captureImage(cmd,stack,rr.image,buffer.handle,guideBytes+colorBytes,rx,ry,rw,rh);",""),
            ("    private static void captureImage(", """    static void recordOutput(VkCommandBuffer cmd,MemoryStack stack,
            RtImage noisy,RtImage rr,Frame frame) {
        var before=VkMemoryBarrier.calloc(1,stack);
        before.get(0).sType$Default().srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT|VK_ACCESS_TRANSFER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,before,null,null);
        captureImage(cmd,stack,rr.image,frame.buffer().handle,(long)noisy.width*noisy.height*8,
                0,0,rr.width,rr.height);
        var after=VkMemoryBarrier.calloc(1,stack);
        after.get(0).sType$Default().srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_HOST_READ_BIT);
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,after,null,null);
    }

    private static void captureImage("""),
        ])


def instrument_projection(world, edit, split):
    edit(world/"world_primary.rgen.slang", [
        ("public PathSegment tracePrimary(",
         """void projectionAuditSegment(DevicePtr<float> data,uint i,PackedPathSegment segment) {
    auditVec(data,i,segment.ro);
    data[i+3u]=asfloat(segment.rd);
    data[i+4u]=asfloat(segment.throughput);
    data[i+5u]=asfloat(segment.currentExtinction);
    data[i+6u]=asfloat(segment.outerExtinction);
    data[i+7u]=asfloat(segment.mediumIors);
    data[i+8u]=asfloat(segment.rayCone);
    data[i+9u]=asfloat(segment.seed);
    data[i+10u]=asfloat(segment.pathFlags);
    data[i+11u]=asfloat(segment.nextRecord);
}

public PathSegment tracePrimary("""),
        ("    writeGuides(pix, dir, jndc, size, rayConeSpread);",
         """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (inspect) {
        auditVec(data,200u,gAlbedo[pix].xyz);
        auditVec(data,203u,gNormal[pix].xyz);
        data[206]=gNormal[pix].w;
        auditVec(data,207u,gSpecAlbedo[pix].xyz);
        float2 velocity=gMotion[pix];
        float2 specVelocity=gSpecMotion[pix];
        data[210]=velocity.x; data[211]=velocity.y;
        data[212]=specVelocity.x; data[213]=specVelocity.y;
        data[214]=gDepth[pix]; data[215]=gDisocclusionMask[pix];
        if ((worldPush.flags&(1u<<13u))!=0u) {
            auditVec(data,216u,gPrimaryProtection[pix].xyz);
            data[219]=gPrimaryProtection[pix].w;
        }
        projectionAuditSegment(data,220u,packedTerminal);
        if (nextRecord!=PATH_NO_NEXT) projectionAuditSegment(data,232u,queue[nextRecord]);
    }""" + ("""
    if (inspect) {
        data[244]=gv_virtualProjection.valid ? 1.0 : 0.0;
        auditVec(data,245u,gv_physicalProjection.position);
        auditVec(data,248u,gv_physicalProjection.previousPosition);
        auditVec(data,251u,gv_physicalProjection.objectMotion);
    }""" if split else "")),
    ])
