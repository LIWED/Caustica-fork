module lod_math;

public static const uint LOD_KIND = 0xC00000u;
public bool isLodInstance(uint id){return (id&0xC00000u)==LOD_KIND;}
public float3 lodFaceNormal(uint face){
    if(face==0u)return float3(0,-1,0);if(face==1u)return float3(0,1,0);
    if(face==2u)return float3(0,0,-1);if(face==3u)return float3(0,0,1);
    if(face==4u)return float3(-1,0,0);return float3(1,0,0);
}
public float3 lodSrgb(uint color){return float3(color&255u,(color>>8u)&255u,(color>>16u)&255u)/255.0;}
public uint lodMaterial(uint surface){return (surface>>8u)&255u;}
public int lodCoverageIndex(float3 hit,float3 normal,float3 origin,int3 dims){
    // Move off the shared boundary into the far solid, matching the section that
    // owns its surface. Inward bias also stabilizes large rebased coordinates.
    float3 p=hit-normal*0.02;
    int3 cell=int3(floor((p-origin)/16.0));
    if(any(cell<0)||any(cell>=dims))return -1;
    return cell.x+cell.z*dims.x+cell.y*dims.x*dims.z;
}
