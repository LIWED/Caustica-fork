module lod;
import world_common;
import math;
import lod_math;
import lod_surface_payload;
public struct LodGeometry {public uint64_t primAddr;public uint primitiveCount;public uint flags;};
public struct LodPrimitive {public uint color0;public uint color1;public uint color2;public uint surface;};
public bool lodLoad(WorldPush push,uint instance,uint primitive,out LodPrimitive value){
    value=(LodPrimitive)0;
#ifdef CAUSTICA_NEAR_ONLY
    return false;
#else
    if(push.lodTableAddr==0)return false;
    LodGeometry g=ConstPtr<LodGeometry>(push.lodTableAddr)[instance&IDX_MASK];
    if(g.primAddr==0||primitive>=g.primitiveCount)return false;
    value=ConstPtr<LodPrimitive>(g.primAddr)[primitive];return true;
#endif
}
public bool lodNearCovered(WorldPush push,float3 hit,float3 outward){
#ifdef CAUSTICA_NEAR_ONLY
    return false;
#else
    if(push.lodCoverageAddr==0)return false;
    int index=lodCoverageIndex(hit,outward,push.lodCoverageOrigin.xyz,push.lodCoverageDims.xyz);
    if(index<0)return false;
    uint word=uint(index)>>5u;
    if(word>=uint(push.lodCoverageDims.w))return false;
    return (ConstPtr<uint>(push.lodCoverageAddr)[word]&(1u<<(uint(index)&31u)))!=0u;
#endif
}
public float3 lodAlbedo(LodPrimitive p,float3 bary){
    uint material=lodMaterial(p.surface);
    return max(lodSurfaceAlbedo(lodSrgb(p.color0),material)*bary.x+lodSurfaceAlbedo(lodSrgb(p.color1),material)*bary.y+lodSurfaceAlbedo(lodSrgb(p.color2),material)*bary.z,0.0);
}
