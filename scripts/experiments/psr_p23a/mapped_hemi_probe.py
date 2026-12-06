"""Add geometric exit instrumentation to the isolated mapped-glass shader copy."""


def instrument(world, edit, reflections=False):
    common = world/"world_common.slang"
    with common.open("a", encoding="utf-8") as file:
        file.write("""
public uint fixtureExitAxis(float3 n) {
    if (abs(n.x)>0.9999) return n.x>0.0 ? 1u : 2u;
    if (abs(n.y)>0.9999) return n.y>0.0 ? 3u : 4u;
    if (abs(n.z)>0.9999) return n.z>0.0 ? 5u : 6u;
    return 0u;
}

public float3 fixtureExitNormal(uint flags) {
    switch (flags>>29u) {
        case 1u: return float3(1,0,0);
        case 2u: return float3(-1,0,0);
        case 3u: return float3(0,1,0);
        case 4u: return float3(0,-1,0);
        case 5u: return float3(0,0,1);
        case 6u: return float3(0,0,-1);
        default: return float3(0);
    }
}

public bool fixtureWrongTransmission(float3 direction,float3 geometric) {
    return dot(direction,direction)>0.0 && dot(direction,geometric)>=0.0;
}
""")
    edit(world/"world.rchit.slang", [
        ("        payloadSetDielectric(payload, MATERIAL_DIELECTRIC, entering);",
         """        payloadSetDielectric(payload, MATERIAL_DIELECTRIC, entering);
        payload.flags |= fixtureExitAxis(glassGeometricNormal)<<29u;"""),
    ])
    edit(world/"world.rgen.slang", [
        ("            float3 transmittedDir = refract(rd, refractionNormal, etaI / etaT);",
         """            float3 transmittedDir = refract(rd, refractionNormal, etaI / etaT);
            float3 exitPlane = fixtureExitNormal(payload.flags);
            bool fixtureExit = !entering && !isWater && bounce==1 && dot(exitPlane,exitPlane)>0.5;
            bool wentBack = fixtureExit && fixtureWrongTransmission(transmittedDir,exitPlane);
            bool useFallback = wentBack && (uint(worldPush.fogFeatures.w)&(1u<<21u))!=0u;
            if (useFallback) {
                n=exitPlane;
                refractionNormal=exitPlane;
                cosI=clamp(dot(-rd,n),0.0,1.0);
                F=fresnelDielectric(cosI,etaI,etaT);
                transmittedDir=refract(rd,n,etaI/etaT);
            }
            if (fixtureExit && (uint(worldPush.fogFeatures.w)&(1u<<20u))!=0u)
                geometricNormal=exitPlane;
            if (inspect && fixtureExit) {
                data[160]=1.0;
                data[161]=wentBack ? 1.0 : 0.0;
                data[162]=fixtureWrongTransmission(transmittedDir,exitPlane) ? 1.0 : 0.0;
                data[163]=useFallback ? 1.0 : 0.0;
            }"""),
        ("            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc",
         """            if (inspect && fixtureExit) {
                data[164]=chooseReflection ? 0.0 : 1.0;
                data[165]=dot(rd,exitPlane);
                data[166]=dot(ro-hitPos,exitPlane);
                data[167]=F;
            }
            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc"""),
    ])
    edit(world/"guides.slang", [
        ("        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);",
         """        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);
        float3 exitPlane = fixtureExitNormal(payload.flags);
        bool fixtureExit = directGlass && crossing==0u && !isWater && !entering && dot(exitPlane,exitPlane)>0.5;
        bool wentBack = fixtureExit && fixtureWrongTransmission(nextDirection,exitPlane);
        bool useFallback = wentBack && (uint(worldPush.fogFeatures.w)&(1u<<21u))!=0u;
        if (useFallback) {
            refractionNormal=exitPlane;
            previousRefractionNormal=exitPlane;
            nextDirection=refract(direction,exitPlane,medium.current.ior/etaT);
        }
        if (inspect && fixtureExit) {
            inspectData[170]=1.0;
            inspectData[171]=wentBack ? 1.0 : 0.0;
            inspectData[172]=fixtureWrongTransmission(nextDirection,exitPlane) ? 1.0 : 0.0;
            inspectData[173]=useFallback ? 1.0 : 0.0;
        }"""),
        ("""        ro = offsetSurfaceOrigin(interfacePos, geometricNormal, direction,
                isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS);""",
         """        float3 biasNormal=fixtureExit && (uint(worldPush.fogFeatures.w)&(1u<<20u))!=0u ? exitPlane : geometricNormal;
        ro = offsetSurfaceOrigin(interfacePos, biasNormal, direction,
                isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS);
        if (inspect && fixtureExit) {
            inspectData[174]=dot(direction,exitPlane);
            inspectData[175]=dot(ro-interfacePos,exitPlane);
        }"""),
        ("""            previousRo = offsetSurfaceOrigin(previousInterfacePos, geometricNormal,
                    previousDirection,""",
         """            previousRo = offsetSurfaceOrigin(previousInterfacePos, biasNormal,
                    previousDirection,"""),
    ])
    if reflections:
        edit(world/"world.rgen.slang", [
            ("""            if (chooseReflection) {
                rd = reflect(rd, n);
                ro = offsetSurfaceOrigin(hitPos, geometricNormal, rd, SURF_BIAS);
            } else {""", """            if (chooseReflection) {
                float3 reflected = reflect(rd,n);
                bool wrongSide = fixtureExit && dot(reflected,exitPlane)<=0.0;
                bool corrected = wrongSide && (uint(worldPush.fogFeatures.w)&(1u<<22u))!=0u;
                bool useFaceBias = corrected && (uint(worldPush.fogFeatures.w)&(1u<<23u))!=0u;
                rd = corrected ? reflect(rd,exitPlane) : reflected;
                ro = offsetSurfaceOrigin(hitPos,useFaceBias ? exitPlane : geometricNormal,rd,SURF_BIAS);
                bool repairOrigin = fixtureExit && (uint(worldPush.fogFeatures.w)&(1u<<19u))!=0u
                        && dot(rd,exitPlane)>0.0 && dot(ro-hitPos,exitPlane)<=0.0;
                if (repairOrigin) ro = offsetSurfaceOrigin(hitPos,exitPlane,rd,SURF_BIAS);
                if (inspect && fixtureExit) {
                    data[168]=wrongSide ? 1.0 : 0.0;
                    data[169]=corrected ? 1.0 : 0.0;
                    data[176]=repairOrigin ? 1.0 : 0.0;
                }
            } else {"""),
        ])
