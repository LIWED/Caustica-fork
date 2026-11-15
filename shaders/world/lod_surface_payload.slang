module lod_surface_payload;
import world_common;
import distant_terrain_math;
// Water carries biome tint in the same units as the near-water payload, without texture grey.
public float3 lodSurfaceAlbedo(float3 source,uint material){return material==12u?clamp(source,0.0,1.0):distantSrgbToLinear(source);}
public void fillLodSurfacePayload(inout Payload payload,float3 albedo,float3 outward,float3 direction,float distance,uint material) {
    bool entering=dot(direction,outward)<0;
    float metal=material==4?1.0:0.0;
    float rough=material==4?.09:material==12?.0064:material==6?.49:.81;
    float emission=(material==6||material==15)?5.0:0.0;
    payload.albedo=half3(albedo);payload.normal=half3(entering?outward:-outward);payload.hitT=distance;
    payload.motionPrev=half3(0);payload.f0=half3(material==12?float3(.020373):lerp(float3(.04),albedo,metal));
    payload.flags=(material==12?MATERIAL_WATER:MATERIAL_OPAQUE)|(255u<<PAYLOAD_PARALLAX_SHADOW_SHIFT)
        |((emission>0?EMISSION_SOURCE_UNIFORM:EMISSION_SOURCE_NONE)<<PAYLOAD_EMISSION_SOURCE_SHIFT)|PAYLOAD_LOD;
    payload.roughMetal=packHalf2(float2(rough,metal));payload.emissionSss=packHalf2(float2(emission,0));
    payload.iorTransmission=packHalf2(float2(material==12?1.333:1,material==12?1:0));
    if(material==12&&entering)payload.flags|=PAYLOAD_DIELECTRIC_ENTERING;
}
public void fillNativeSurfacePayload(inout Payload payload,float3 albedo,float3 outward,float3 direction,float distance,uint material,uint lightLevels) {
    fillLodSurfacePayload(payload,albedo,outward,direction,distance,material);
    payload.flags|=PAYLOAD_NATIVE_SURFACE;
    // Native coarse surfaces have no authored SSS; the tagged variant stores the light byte here.
    payload.emissionSss=packHalf2(float2(unpackHalf2(payload.emissionSss).x,float(lightLevels)));
}
