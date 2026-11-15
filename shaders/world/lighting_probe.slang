module lighting_probe;
import world_common;
import world_core;
import lighting_probe_math;
import math;

// A non-split path never reads the second 48-byte queue record. Use only that record,
// after Pass A has completed; split paths keep both records intact until Pass B finishes.
// No extra persistent GPU buffer/image, payload lane or descriptor is introduced.
static bool recording=false;
static float3 strongestRayOrigin=float3(0);
static uint strongestSourceBounce=0u;
static uint primarySunBlocker = SHADOW_PROBE_UNTESTED;
static float3 primarySunProbe = float3(-1.0);
bool regionActive(){return lightingProbeRegion(worldPush.flags,DispatchRaysIndex().xy,DispatchRaysDimensions().xy);}
uint64_t recordAddress(){uint2 size=DispatchRaysDimensions().xy,pixel=DispatchRaysIndex().xy;return pc.pathQueueAddr+uint64_t(size.x*size.y+pixel.y*size.x+pixel.x)*48u;}
uint word(uint index){return ConstPtr<uint>(recordAddress())[index];}
void store(uint index,uint value){DevicePtr<uint>(recordAddress())[index]=value;}
public void lightingProbeBegin(bool unsplit) {
    recording=lightingProbeAllowed(worldPush.flags,unsplit,DispatchRaysIndex().xy,DispatchRaysDimensions().xy);if(!recording)return;
    [unroll]for(uint i=0;i<12;i++)store(i,0u);
    store(0,LIGHTING_PROBE_MAGIC);store(1,0xffffffffu);strongestRayOrigin=float3(0);strongestSourceBounce=0u;
    primarySunBlocker = SHADOW_PROBE_UNTESTED;
    primarySunProbe = float3(-1.0);
}
public bool lightingProbeWantsPrimarySun() {
    return recording && primarySunBlocker == SHADOW_PROBE_UNTESTED;
}
public void lightingProbeRecordPrimarySun(VisibilityResult shadow, float cloudTransmittance) {
    primarySunBlocker = shadow.blockerId;
    primarySunProbe = float3(shadow.blockerDistance, luminance(shadow.transmittance), cloudTransmittance);
}
public void lightingProbeHit(uint flags){if(recording&&word(1)==0xffffffffu)store(1,flags);}
public void lightingProbeAdd(uint channel,float3 value) {
    if(!recording)return;
    if(!all(isfinite(value))){store(0,word(0)|0x80000000u);return;}
    store(channel,lightingProbeAccumulate(word(channel),value,worldPush.spp));
}
public void lightingProbeSource(uint kind,float3 value,float3 source,uint sourceFlags,float3 rayOrigin,uint bounce) {
    if(!recording||!all(isfinite(value))||!all(isfinite(source)))return;
    float strength=luminance(max(value,0.0))/float(max(worldPush.spp,1u));
    if(strength<=asfloat(word(8)))return;
    store(8,asuint(strength));store(9,asuint(source.x));store(10,asuint(source.y));store(11,asuint(source.z));
    store(1,sourceFlags);strongestRayOrigin=rayOrigin;strongestSourceBounce=bounce;
    // Low24 bits identify the record; bits24/25 identify the strongest local source (RIS/emission).
    store(0,(word(0)&0x80ffffffu)|(kind<<24u));
}
public void lightingProbeFinish() {
    if(recording) {
        // The original first record has now been consumed by every SPP resample. Only now may
        // its origin lanes be reused; first/second records of split paths remain untouched.
        uint2 size=DispatchRaysDimensions().xy,pixel=DispatchRaysIndex().xy;
        DevicePtr<uint> first=DevicePtr<uint>(pc.pathQueueAddr+uint64_t(pixel.y*size.x+pixel.x)*48u);
        first[0]=asuint(strongestRayOrigin.x);first[1]=asuint(strongestRayOrigin.y);first[2]=asuint(strongestRayOrigin.z);first[3]=strongestSourceBounce;
        first[4] = primarySunBlocker;
        first[5] = asuint(primarySunProbe.x);
        first[6] = asuint(primarySunProbe.y);
        first[7] = asuint(primarySunProbe.z);
    }
    // Only now is the second record of a split path no longer consumed by any later leaf.
    if(!recording&&regionActive())store(0,LIGHTING_PROBE_SKIPPED);
}
