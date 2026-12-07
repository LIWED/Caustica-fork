"""Embed the candidate only in the disposable comparison shaders."""
from pathlib import Path


def instrument_guide(world, edit):
    edit(world/"world_common.slang", [
        ("    public uint   rayCone;     // packHalf2x16(width, spread)",
         """    public uint   rayCone;     // packHalf2x16(width, spread)
    public uint4 paneTag;"""),
    ])
    edit(world/"trace.slang", [
        ("    p.rayCone = rayCone;", "    p.rayCone = rayCone;\n    p.paneTag = uint4(0);"),
    ])
    edit(world/"world.rchit.slang", [
        ("    TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[pid];\n"
         "    MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];",
         """    TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[pid];
    MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
    payload.paneTag = uint4(InstanceID(),GeometryIndex(),PrimitiveIndex(),
            (materialHeader.features&MATERIAL_FEATURE_NORMAL)!=0u ? 2u : 1u);"""),
    ])
    candidate = (Path(__file__).resolve().parent.parent/"psr_p25/two_pane_guide.slang").read_text("utf-8")
    edit(world/"guides.slang", [
        ("public void resolveTransmissionGuide(", candidate+"\npublic void resolveTransmissionGuide("),
        ("            float3 endpoint = ro + direction * 1.0e6;",
         """            if (directGlass && crossing==3u)
                preparePaneGuide(surfacePos-worldPush.camOffset,incidentDir,direction,true,rayConeSpread);
            float3 endpoint = ro + direction * 1.0e6;"""),
        ("            if (!previousOpticalValid) previousInterfacePos = interfacePos;\n"
         "            setTransmissionGuide(interfacePos - worldPush.camOffset,\n"
         "                    previousInterfacePos - worldPush.camOffset, payload.motionPrev,",
         """            if (directGlass && crossing==3u && material==MATERIAL_OPAQUE)
                preparePaneGuide(surfacePos-worldPush.camOffset,incidentDir,
                        interfacePos-worldPush.camOffset,false,rayConeSpread);
            if (!previousOpticalValid) previousInterfacePos = interfacePos;
            setTransmissionGuide(interfacePos - worldPush.camOffset,
                    previousInterfacePos - worldPush.camOffset, payload.motionPrev,"""),
    ])
    edit(world/"world_primary.rgen.slang", [
        ("    writeGuides(pix, dir, jndc, size, rayConeSpread);",
         """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (paneGuideResult==3u) {
        gMotion[pix] = reflectionGuideMotion(worldPush.curViewProj,worldPush.prevViewProj,
                float4(paneCurrentDirection,0),float4(panePreviousDirection,0),size);
        if ((uint(worldPush.fogFeatures.w)&(1u<<20u))!=0u) {
            float4 clip = paneVirtualDepth>0.0
                    ? mul(worldPush.curViewProj,float4(paneCurrentDirection*paneVirtualDepth,1))
                    : mul(worldPush.curViewProj,float4(paneCurrentDirection,0));
            if (clip.w>0.0 && all(isfinite(clip))) gDepth[pix] = clip.z/clip.w;
        }
    }
    if (inspect) {
        data[243] = float(paneGuideResult);
        auditVec(data,244u,panePreviousDirection);
        data[247] = paneVirtualDepth;
    }"""),
    ])
