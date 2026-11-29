module lighting_probe_math;
import radiance_pack;
public static const uint LIGHTING_PROBE_FLAG=1u<<14u;
public static const uint LIGHTING_PROBE_MAGIC=0x004c5031u;
public static const uint LIGHTING_PROBE_SKIPPED=0x004c5053u;
public static const uint SHADOW_PROBE_UNTESTED = 0xffffffffu;
public static const uint SHADOW_PROBE_UNTAGGED_BLOCKER = 0xfffffffeu;
public static const uint SHADOW_PROBE_COLUMN_BLOCKER = 0xfffffffdu;
public bool lightingProbeRegion(uint flags,uint2 pixel,uint2 size) {
    if ((flags & LIGHTING_PROBE_FLAG) == 0u) return false;
    uint2 region=min(size,uint2(192,128)),origin=(size-region)/2u;
    return all(pixel>=origin)&&all(pixel<origin+region);
}
public bool lightingProbeAllowed(uint flags,bool unsplit,uint2 pixel,uint2 size){return unsplit&&lightingProbeRegion(flags,pixel,size);}
public uint lightingProbeAccumulate(uint previous,float3 value,uint spp) {
    return packRgb9e5(unpackRgb9e5(previous)+max(value,0.0)/float(max(spp,1u)));
}
