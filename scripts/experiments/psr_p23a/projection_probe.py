"""Read committed Guide and packed physical records for the P3.0 comparison."""


def instrument_images(root, edit, before_rr=False, sync=False, feature=False):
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
    if before_rr or sync:
        composite = root/"RtComposite.java"
        start = "            if (auditArm != null) {\n                wedgeAuditFrame = RtTirAudit.record("
        text = composite.read_text("utf-8")
        begin = text.index(start)
        end = text.index("\n            }",begin)+len("\n            }")
        record = text[begin:end]
        finish = """            if (wedgeAuditFrame != null) {
                RtTirAudit.recordOutput(cmd,stack,output,rrOutput,wedgeAuditFrame);
            }"""
        prepare = record
        if sync:
            prepare = ("""            boolean beforeRr = auditArm != null && auditArm.endsWith("-before-images");
            if (auditArm != null && auditArm.endsWith("-barrier-images")) {
                RtTirAudit.inputBarrier(cmd,stack);
                RtTirAudit.hostBarrier(cmd,stack);
            }
""" + record.replace("auditArm != null","beforeRr"))
            finish += " else {\n"+record+"\n            }"
            prepare = prepare.replace("gDisocclusionMask});","gDisocclusionMask}, true);")
            finish = finish.replace("gDisocclusionMask});","gDisocclusionMask}, false);")
            edit(root/"RtTirAudit.java", [
                ("org.joml.Matrix4fc projection, RtImage[] inputs)",
                 "org.joml.Matrix4fc projection, RtImage[] inputs, boolean beforeRr)"),
            ])
        edit(composite, [
            (record, finish),
            ("            // DLSS-RR denoise + upscale.", prepare+"\n            // DLSS-RR denoise + upscale."),
        ])
        edit(root/"RtTirAudit.java", [
            ("        captureImage(cmd,stack,rr.image,buffer.handle,guideBytes+colorBytes,rx,ry,rw,rh);",
             "        if (!beforeRr) captureImage(cmd,stack,rr.image,buffer.handle,colorBytes,rx,ry,rw,rh);" if sync else ""),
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
    if sync:
        instrument_sync_summary(root/"RtTirAudit.java",edit)
    if feature:
        edit(root/"RtComposite.java", [
            ("            if (rrPath && RtDlssRr.INSTANCE.ensureFeature(",
             """            RtDlssRr.INSTANCE.auditRecreateOnReset =
                    auditArm != null && auditArm.endsWith("-fresh-images");
            RtDlssRr.INSTANCE.auditWaitOnReset = auditArm != null && auditArm.endsWith("-idle-images");
            if (rrPath && RtDlssRr.INSTANCE.ensureFeature("""),
        ])
        edit(root/"RtTirAudit.java", [
            ("        long evaluation=rr.auditEvaluationCount;",
             """        long evaluation=rr.auditEvaluationCount;
        boolean fresh=rr.auditLastEvaluationFresh;
        boolean waited=rr.auditWaited;"""),
            ('+",\\"rrReset\\":"+reset+",\\"rrEvaluation\\":"+evaluation+"}";',
             '+",\\"rrReset\\":"+reset+",\\"rrEvaluation\\":"+evaluation'
             '+",\\"rrFresh\\":"+fresh+",\\"rrWaited\\":"+waited+"}";'),
        ])


def instrument_sync_summary(audit, edit):
    source = audit.read_text("utf-8")
    start = source.index("        var before=VkMemoryBarrier.calloc")
    input_ready = source.index("\n        captureImage(",start)
    before = source[start:input_ready]
    start = source.index("        var after=VkMemoryBarrier.calloc",input_ready)
    after = source[start:source.index("\n        var mc=",start)]
    edit(audit, [
        ("record Frame(RtBuffer buffer, Path directory, long id, String metadata)",
         "record Frame(RtBuffer buffer, Path directory, long id, String metadata, int pixels, int outputPixels)"),
        ("id,metadata);", "id,metadata,Math.toIntExact(pixels),Math.multiplyExact(rw,rh));"),
        (before+"\n        captureImage(cmd,stack,noisy.image",
         "        inputBarrier(cmd,stack);\n        captureImage(cmd,stack,noisy.image"),
        (after+"\n        var mc=", "        hostBarrier(cmd,stack);\n        var mc="),
        ("    static void submitted(", """    static void inputBarrier(VkCommandBuffer cmd, MemoryStack stack) {
"""+before+"""
    }

    static void hostBarrier(VkCommandBuffer cmd, MemoryStack stack) {
"""+after+"""
    }

    private static String imageDigests(Frame frame) {
        var imageBytes = MemoryUtil.memByteBuffer(frame.buffer().mapped,Math.toIntExact(frame.buffer().size));
        int pixels=frame.pixels();
        int[] lengths={pixels*8,frame.outputPixels()*8,pixels*8,pixels*8,pixels*4,
                pixels*4,pixels*8,pixels*4,pixels};
        var hashes=new java.util.StringJoiner(",", "[", "]");
        try {
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            int offset=0;
            for (int length : lengths) {
                digest.update(imageBytes.slice(offset,length));
                hashes.add("\\\"" + java.util.HexFormat.of().formatHex(digest.digest()) + "\\\"");
                offset+=length;
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return hashes.toString();
    }

    static void submitted("""),
        ("""                byte[] bytes=new byte[Math.toIntExact(buffer.size)];
                MemoryUtil.memByteBuffer(buffer.mapped,bytes.length).get(bytes);""",
         """                String metadata=frame.metadata();
                String digests=imageDigests(frame);
                String summary=metadata.substring(0,metadata.length()-1)+",\\"sha256\\":"+digests+"}";"""),
        ("""                        Files.write(frame.directory().resolve(name+".bin"),bytes,StandardOpenOption.CREATE_NEW);
                        Files.writeString(frame.directory().resolve(name+".json"),frame.metadata(),StandardOpenOption.CREATE_NEW);""",
         """                        Files.writeString(frame.directory().resolve(name+".json"),summary,StandardOpenOption.CREATE_NEW);"""),
    ])
    edit(audit, [
        ("    static void submitted(RtContext ctx,RtGpuExecutor.GraphicsUse use,Frame frame) {",
         """    static void submitted(RtContext ctx,RtGpuExecutor.GraphicsUse use,Frame frame) {
        var rr=dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr.INSTANCE;
        boolean reset=rr.auditLastReset;
        long evaluation=rr.auditEvaluationCount;"""),
        ('+",\\"sha256\\":"+digests+"}";', """+",\\"sha256\\":"+digests
                        +",\\"rrReset\\":"+reset+",\\"rrEvaluation\\":"+evaluation+"}";"""),
    ])


def instrument_physical_summary(root, edit):
    composite = root/"RtComposite.java"
    edit(composite, [
        ("        FirstInterfaceImages firstInterface = RtFramePresenter.INSTANCE.isActive()\n"
         "                ? ensureFirstInterfaceImages(ctx) : null;",
         """        String firstInterfaceArm = RtTirAudit.arm();
        boolean captureFirstInterface = Boolean.getBoolean("wedge.projectionPhysicalFg")
                ? RtFramePresenter.INSTANCE.isActive()
                : firstInterfaceArm != null && firstInterfaceArm.endsWith("-guides-images");
        FirstInterfaceImages firstInterface = captureFirstInterface
                ? ensureFirstInterfaceImages(ctx) : null;"""),
    ])
    text = composite.read_text("utf-8")
    anchor = "gSpecMotion,gDisocclusionMask}, "
    if text.count(anchor)!=2:
        raise ValueError("Expected first-interface images in the two capture sites")
    composite.write_text(text.replace(anchor, """gSpecMotion,gDisocclusionMask,
                            firstInterface!=null ? firstInterface.depth() : gDepth,
                            firstInterface!=null ? firstInterface.motion() : gMotion},
                        firstInterface!=null, """),"utf-8")
    edit(root/"RtTirAudit.java", [
        ("int pixels, int outputPixels)", "int pixels, int outputPixels, boolean physical)"),
        ("RtImage[] inputs, boolean beforeRr)", "RtImage[] inputs, boolean physical, boolean beforeRr)"),
        ("long bytes=colorBytes+rrBytes+pixels*37;", """long queueOffset=(colorBytes+rrBytes+pixels*45+3)&~3L;
        long bytes=queueOffset+pixels*96;"""),
        ("int[] bytesPerPixel={8,8,4,4,8,4,1};", "int[] bytesPerPixel={8,8,4,4,8,4,1,4,4};"),
        ("        for (int i=0; i<inputs.length; i++) {",
         """        for (int i=0; i<inputs.length; i++) {
            if (i==7) inputOffset=(inputOffset+3)&~3L;"""),
        ("        hostBarrier(cmd,stack);\n        var mc=", """        var queueCopy=VkBufferCopy.calloc(1,stack);
        queueCopy.get(0).srcOffset(0).dstOffset(queueOffset).size(pixels*96);
        vkCmdCopyBuffer(cmd,queue.handle,buffer.handle,queueCopy);
        hostBarrier(cmd,stack);
        var mc="""),
        ("Math.multiplyExact(rw,rh));", "Math.multiplyExact(rw,rh),physical);"),
        ("pixels*4,pixels*8,pixels*4,pixels};", "pixels*4,pixels*8,pixels*4,pixels,pixels*4,pixels*4};"),
        ("            for (int length : lengths) {", """            for (int i=0; i<lengths.length; i++) {
                if (i==9) offset=(offset+3)&~3;
                int length=lengths[i];"""),
        ("                offset+=length;\n            }", """                offset+=length;
            }
            int queueOffset=(offset+3)&~3;
            digest.update(imageBytes.slice(queueOffset,pixels*48));
            imageBytes.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int i=0; i<pixels; i++) {
                int next=imageBytes.getInt(queueOffset+i*48+44);
                if (next==-1) continue;
                if (next!=pixels+i) throw new IllegalStateException("Unexpected continuation index "+next);
                digest.update(imageBytes.slice(queueOffset+next*48,48));
            }
            hashes.add("\\\"" + java.util.HexFormat.of().formatHex(digest.digest()) + "\\\"");"""),
        ("    static void submitted(", """    private static String physicalStats(Frame frame) {
        if (!frame.physical()) return "[0,0,0,0,0,0]";
        var bytes=MemoryUtil.memByteBuffer(frame.buffer().mapped,Math.toIntExact(frame.buffer().size))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int base=frame.pixels()*8+frame.outputPixels()*8;
        int depthOffset=(base+frame.pixels()*37+3)&~3;
        int motionOffset=depthOffset+frame.pixels()*4;
        int zero=0,moving=0,different=0,invalid=0,aboveSubpixel=0,maxMagnitude=0;
        for (int i=0; i<frame.pixels(); i++) {
            float depth=bytes.getFloat(depthOffset+4*i);
            if (depth==0f) zero++;
            if (depth!=bytes.getFloat(base+16*frame.pixels()+4*i)) different++;
            int motion=bytes.getInt(motionOffset+4*i);
            if ((motion&0x7fff7fff)!=0) moving++;
            int magnitude=Math.max(motion&0x7fff,(motion>>>16)&0x7fff);
            maxMagnitude=Math.max(maxMagnitude,magnitude);
            if (magnitude>0x1c00) aboveSubpixel++; // binary16 positive magnitude above 1/256 px
            if (!Float.isFinite(depth) || depth<0 || depth>1
                    || (motion&0x7c00)==0x7c00 || (motion&0x7c000000)==0x7c000000) invalid++;
        }
        return "["+zero+","+moving+","+different+","+invalid+","+aboveSubpixel+","+maxMagnitude+"]";
    }

    static void submitted("""),
        ("        boolean reset=rr.auditLastReset;",
         "        boolean reset=rr.auditLastReset;\n        boolean mask=rr.auditLastMaskSubmitted;"),
        ('+",\\"rrReset\\":"+reset+",\\"rrEvaluation\\":"+evaluation+"}";',
         """+",\\"rrReset\\":"+reset+",\\"rrEvaluation\\":"+evaluation
                        +",\\"rrMask\\":"+mask+",\\"physical\\":"+frame.physical()
                        +",\\"physicalStats\\":"+physicalStats(frame)+"}";"""),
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
