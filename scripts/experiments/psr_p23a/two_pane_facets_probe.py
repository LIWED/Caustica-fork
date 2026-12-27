"""Capture the actual terrain triangles for each audited dielectric hit."""


def instrument_facets(world, edit):
    edit(world/"world_common.slang", [
        ("    public uint   rayCone;     // packHalf2x16(width, spread)",
         """    public uint   rayCone;     // packHalf2x16(width, spread)
    public uint4  facetTag;
    public float3 facetV0;
    public float3 facetV1;
    public float3 facetV2;
    public float3 facetOutward;"""),
    ])
    edit(world/"trace.slang", [
        ("    p.rayCone = rayCone;",
         """    p.rayCone = rayCone;
    p.facetTag = uint4(0);
    p.facetV0 = p.facetV1 = p.facetV2 = p.facetOutward = float3(0);"""),
    ])
    edit(world/"world.rchit.slang", [
        ("        float3 glassGeometricNormal = n;",
         """        if ((uint(worldPush.fogFeatures.w) & (1u << 18u)) != 0u) {
            payload.facetTag = uint4(InstanceID(), GeometryIndex(), PrimitiveIndex(), 1u);
            float3x4 toWorld = ObjectToWorld3x4();
            payload.facetV0 = mul(toWorld, float4(tp0, 1.0)) - worldPush.camOffset;
            payload.facetV1 = mul(toWorld, float4(tp1, 1.0)) - worldPush.camOffset;
            payload.facetV2 = mul(toWorld, float4(tp2, 1.0)) - worldPush.camOffset;
            payload.facetOutward = normalize(pr.normal.xyz);
        }
        float3 glassGeometricNormal = n;"""),
    ])
    with (world/"world_core.slang").open("a", encoding="utf-8") as file:
        file.write("""
public void auditFacet(DevicePtr<float> data, uint lane, float3 origin) {
    if (payload.hitT <= 0.0 || payloadMaterial() != MATERIAL_DIELECTRIC
            || payload.facetTag.w == 0u) return;
    auditVec(data, lane, float3(payload.facetTag.xyz));
    data[lane+3u] = 1.0;
    auditVec(data, lane+4u, payload.facetV0);
    auditVec(data, lane+7u, payload.facetV1);
    auditVec(data, lane+10u, payload.facetV2);
    auditVec(data, lane+13u, payload.facetOutward);
    auditVec(data, lane+16u, origin-worldPush.camOffset);
}
""")
    edit(world/"world_primary.rgen.slang", [
        ("        float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;",
         """        float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;
        if (bounce == 0 && wedgeAuditPixel(DispatchRaysIndex().xy, DispatchRaysDimensions().xy)) {
            auditFacet(wedgeAudit(DispatchRaysIndex().xy, DispatchRaysDimensions().xy), 244u, ro);
        }"""),
    ])
    edit(world/"world.rgen.slang", [
        ("            auditPaneHit(data,paneLane,ro,rd,medium.current.ior,medium.outer.ior);",
         """            auditPaneHit(data,paneLane,ro,rd,medium.current.ior,medium.outer.ior);
            auditFacet(data, 264u + 20u*uint(bounce-1), ro);"""),
    ])
