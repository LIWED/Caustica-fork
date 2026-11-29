module lighting_probe;
import world_core;

#ifdef CAUSTICA_LIGHTING_PROBE
import world_common;
import lighting_probe_math;
import math;
import radiance_pack;

// A non-split path never reads the second 48-byte queue record. Use only that record,
// after Pass A has completed. A split leaf can reuse its own record once Pass B has
// loaded its segment and next index into locals.
// No extra persistent GPU buffer/image, payload lane or descriptor is introduced.
static bool recording=false;
static float3 strongestRayOrigin=float3(0);
static uint strongestSourceBounce=0u;
static uint primarySunBlocker = SHADOW_PROBE_UNTESTED;
static float3 primarySunProbe = float3(-1.0);
bool regionActive(){return lightingProbeRegion(worldPush.flags,DispatchRaysIndex().xy,DispatchRaysDimensions().xy);}
uint64_t recordAddress(){uint2 size=DispatchRaysDimensions().xy,pixel=DispatchRaysIndex().xy;return pc.pathQueueAddr+uint64_t(size.x*size.y+pixel.y*size.x+pixel.x)*48u;}
uint64_t opticalRecordAddress(uint recordIndex) { return pc.pathQueueAddr + uint64_t(recordIndex) * 48u; }
uint word(uint index){return ConstPtr<uint>(recordAddress())[index];}
void store(uint index,uint value){DevicePtr<uint>(recordAddress())[index]=value;}
public void lightingProbeBegin(bool unsplit) {
    recording=lightingProbeAllowed(worldPush.flags,unsplit,DispatchRaysIndex().xy,DispatchRaysDimensions().xy);if(!recording)return;
    [unroll]for(uint i=0;i<12;i++)store(i,0u);
    store(0,LIGHTING_PROBE_MAGIC);store(1,0xffffffffu);strongestRayOrigin=float3(0);strongestSourceBounce=0u;
    primarySunBlocker = SHADOW_PROBE_UNTESTED;
    primarySunProbe = float3(-1.0);
}
public bool lightingProbeOwnsSplit(uint nextRecord, uint pixelIndex, uint pixelCount) {
    return nextRecord == pixelCount + pixelIndex && regionActive();
}
public void lightingProbeOpticalHit(uint record, float3 origin, float3 direction, bool water,
        bool nativeExit, bool nativeContinuation, bool columnReflection) {
    DevicePtr<uint> dest = DevicePtr<uint>(opticalRecordAddress(record));
    dest[0] = 0x004c504fu | (water ? 1u << 24u : 0u)
            | (nativeExit ? 1u << 25u : 0u) | (nativeContinuation ? 1u << 26u : 0u)
            | (columnReflection ? 1u << 27u : 0u);
    dest[1] = payload.flags;
    dest[2] = asuint(payload.hitT);
    dest[3] = asuint(origin.x);
    dest[4] = asuint(origin.y);
    dest[5] = asuint(origin.z);
    dest[6] = asuint(direction.x);
    dest[7] = asuint(direction.y);
    dest[8] = asuint(direction.z);
    dest[9] = packHalf2(float2(payload.normal.xy));
    dest[10] = packHalf2(float2(float(payload.normal.z), 0.0));
}
public void lightingProbeOpticalRadiance(uint record, float3 radiance) {
    DevicePtr<uint>(opticalRecordAddress(record))[11] = packRgb9e5(max(radiance, 0.0));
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
public void lightingProbeFinish(bool opticalWritten) {
    if(recording) {
        // The original first record has now been consumed by every SPP resample. Only now may
        // its origin lanes be reused by the unsplit probe.
        uint2 size=DispatchRaysDimensions().xy,pixel=DispatchRaysIndex().xy;
        DevicePtr<uint> first=DevicePtr<uint>(pc.pathQueueAddr+uint64_t(pixel.y*size.x+pixel.x)*48u);
        first[0]=asuint(strongestRayOrigin.x);first[1]=asuint(strongestRayOrigin.y);first[2]=asuint(strongestRayOrigin.z);first[3]=strongestSourceBounce;
        first[4] = primarySunBlocker;
        first[5] = asuint(primarySunProbe.x);
        first[6] = asuint(primarySunProbe.y);
        first[7] = asuint(primarySunProbe.z);
    }
    if(!recording&&!opticalWritten&&regionActive())store(0,LIGHTING_PROBE_SKIPPED);
}
#else
public void lightingProbeBegin(bool unsplit) {}
public bool lightingProbeOwnsSplit(uint nextRecord, uint pixelIndex, uint pixelCount) { return false; }
public void lightingProbeOpticalHit(uint record, float3 origin, float3 direction, bool water,
        bool nativeExit, bool nativeContinuation, bool columnReflection) {}
public void lightingProbeOpticalRadiance(uint record, float3 radiance) {}
public bool lightingProbeWantsPrimarySun() { return false; }
public void lightingProbeRecordPrimarySun(VisibilityResult shadow, float cloudTransmittance) {}
public void lightingProbeHit(uint flags) {}
public void lightingProbeAdd(uint channel, float3 value) {}
public void lightingProbeSource(uint kind, float3 value, float3 source, uint sourceFlags,
        float3 rayOrigin, uint bounce) {}
public void lightingProbeFinish(bool opticalWritten) {}
#endif
