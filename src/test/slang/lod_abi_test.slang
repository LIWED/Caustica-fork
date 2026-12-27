import lod;
import world_common;

StructuredBuffer<LodPrimitive> primitives;
StructuredBuffer<LodGeometry> geometries;
StructuredBuffer<WorldPush> worlds;
RWStructuredBuffer<uint> result;

[shader("compute")]
[numthreads(1, 1, 1)]
void lodAbiTests(uint3 id : SV_DispatchThreadID) {
    LodPrimitive p = primitives[id.x];
    LodGeometry g = geometries[id.x];
    result[id.x * 2] = p.color0 ^ p.color1 ^ p.color2 ^ p.surface;
    WorldPush w = worlds[id.x];
    result[id.x * 2 + 1] = uint(g.primAddr) ^ g.primitiveCount ^ g.flags
            ^ uint(w.lodTableAddr) ^ uint(w.lodCoverageAddr)
            ^ asuint(w.lodCoverageOrigin.x) ^ uint(w.lodCoverageDims.w);
}
