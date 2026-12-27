"""Instrument the production optics for isolated acceptance and MV comparisons."""


def instrument(world, edit):
    # The omitted bit disables packing the geometric normal at its producer
    # so the legacy arm still takes its original radiance and Guide paths.
    edit(world/"world.rchit.slang", [
        ("bool mappedOptics = !flatGlassOptics &&",
         "bool mappedOptics = (uint(worldPush.fogFeatures.w)&(1u<<16u))!=0u && !flatGlassOptics &&"),
    ])
    edit(world/"world.rgen.slang", [
        ("            bool chooseReflection = rndf(seed) < F;", """            float choice = rndf(seed);
            bool chooseReflection = choice < F;
            float3 interfaceWeight = throughput;
            float priorOuter = medium.outer.ior;
            float actualCosine = clamp(dot(-rd,n),0.0,1.0);"""),
        ("            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc",
         """            if (inspect && bounce==1 && data[132]>0.0 && !entering && !isWater) {
                float3 face = float3(data[146],data[147],data[148]);
                data[160]=1.0;
                data[161]=dot(mappedFace,mappedFace)>0.5 ? 1.0 : 0.0;
                data[162]=actualCosine;
                data[163]=etaI; data[164]=etaT; data[165]=priorOuter;
                data[166]=F; data[167]=choice;
                data[168]=chooseReflection ? 1.0 : 0.0;
                data[169]=dot(rd,face); data[170]=dot(ro-hitPos,face);
                data[171]=medium.current.ior; data[172]=medium.outer.ior;
                data[173]=length(throughput-interfaceWeight);
                data[174]=dot(transmittedDir,transmittedDir)>0.0 ? 1.0 : 0.0;
                data[175]=any(n!=geometricNormal) ? 1.0 : 0.0;
            }
            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc"""),
    ])
    guide = world/"guides.slang"
    edit(guide, [
        ("bool alignWedge = (uint(worldPush.fogFeatures.w) & (1u << 16u)) != 0u && directGlass",
         "bool alignWedge = directGlass"),
        ("""        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w)&(1u<<16u))!=0u) {
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
        }
        if (directGlass && crossing == 1u && (uint(worldPush.fogFeatures.w)&(1u<<19u))!=0u) traceMin = 0.0;
""",""),
        ("""        if (directGlass && crossing == 0u && !isWater && !entering) {
            float3 raw = float3(payload.normal);
            if ((uint(worldPush.fogFeatures.w)&(1u<<17u))!=0u) {
                geometricNormal = normalize(float3(roundWedgeNormalComponent(raw.x),
                        roundWedgeNormalComponent(raw.y), roundWedgeNormalComponent(raw.z)));
            }
            if (inspect) auditVec(inspectData,152u,geometricNormal);
        }
""",""),
        ("public static float experimentalWedgeDepth = -1.0;",
         "public static float experimentalWedgeDepth = -1.0;\npublic static bool acceptFiniteMotion = false;"),
        ("        if (material == MATERIAL_OPAQUE || material == MATERIAL_PARTICLE) {",
         """        if (material == MATERIAL_OPAQUE || material == MATERIAL_PARTICLE) {
            acceptFiniteMotion = directGlass && crossing==1u && material==MATERIAL_OPAQUE
                    && mediumIsAir(medium.current) && dot(mappedEntryFace,mappedEntryFace)>0.5;"""),
    ])
    edit(world/"world_primary.rgen.slang", [
        ("public PathSegment tracePrimary(", "public static bool acceptEntryAdjusted = false;\n\npublic PathSegment tracePrimary("),
        ("            n = guardMappedGlass(rd,n,mappedFace,etaI/etaT,transmittedDir);",
         """            n = guardMappedGlass(rd,n,mappedFace,etaI/etaT,transmittedDir);
            if (bounce == 0) acceptEntryAdjusted = any(n!=geometricNormal);"""),
        ("    queue[pixelIndex] = packedTerminal;", """    queue[pixelIndex] = packedTerminal;
    if (inspect && terminal.bounce==1) {
        float3 face = float3(data[104],data[105],data[106]);
        if (dot(face,face)>0.5) {
            float3 hit = gv_spec.camRel+worldPush.camOffset;
            PathSegment first = unpackPathSegment(packedTerminal);
            data[178]=1.0;
            data[179]=dot(first.rd,face); data[180]=dot(first.ro-hit,face);
            data[181]=first.medium.current.ior; data[182]=first.throughput.x;
            data[183]=gv_spec.albedo.x;
            data[193]=acceptEntryAdjusted ? 1.0 : 0.0;
            if (nextRecord!=PATH_NO_NEXT) {
                PathSegment second=unpackPathSegment(queue[nextRecord]);
                data[184]=1.0;
                data[185]=dot(second.rd,face); data[186]=dot(second.ro-hit,face);
                data[187]=second.medium.current.ior; data[188]=second.throughput.x;
            }
        }
    }"""),
        ("    writeGuides(pix, dir, jndc, size, rayConeSpread);", """    writeGuides(pix, dir, jndc, size, rayConeSpread);
    if (acceptFiniteMotion && (uint(worldPush.fogFeatures.w)&(1u<<17u))!=0u) {
        float3 entry=gv_spec.camRel;
        gMotion[pix]=reflectionGuideMotion(worldPush.curViewProj,worldPush.prevViewProj,
                float4(entry,1.0),float4(entry+worldPush.camDelta-gv_spec.motionPrev,1.0),size);
        if (inspect) data[177]=1.0;
    }"""),
    ])
