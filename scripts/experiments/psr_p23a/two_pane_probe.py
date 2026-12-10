"""Record the deterministic Guide walk and the transmitted Pass B leaf."""


def instrument(world, edit, split_projection=False):
    with (world/"world_core.slang").open("a", encoding="utf-8") as file:
        file.write("""
public void auditPaneHit(DevicePtr<float> data, uint lane, float3 origin,
                         float3 direction, float ior, float outerIor) {
    float hit = payload.hitT;
    data[lane] = hit <= 0.0 ? -1.0 : float(payloadMaterial()) + 1.0
                + (payloadDielectricEntering() ? 16.0 : 0.0);
    auditVec(data,lane+1u,hit <= 0.0 ? direction : origin + direction*hit-worldPush.camOffset);
    auditVec(data,lane+4u,direction);
    auditVec(data,lane+7u,hit <= 0.0 ? float3(0) : float3(payload.normal));
    data[lane+10u] = ior;
    data[lane+11u] = outerIor;
    data[lane+12u] = hit;
}
""")
    edit(world/"guides.slang", [
        ("        uint traceMask = mask;", """        uint traceMask = mask;
        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w)&(1u<<16u))!=0u) {
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
        }"""),
        ("        float traceMin = RAY_TMIN;", """        float traceMin = RAY_TMIN;
        // Diagnostic only. Match the radiance lower bound on the first air
        // gap after a validated plane exit, keeping the Guide cull mask.
        if (crossing == 1u && slabClosed && mediumIsAir(medium.current)
                && (uint(worldPush.fogFeatures.w)&(1u<<17u))!=0u) traceMin = 0.0;"""),
        ("        float segmentDistance = payload.hitT > 0.0 ? payload.hitT : 10000.0;",
         """        if (inspect && directGlass && crossing<4u) {
            uint lane = 112u + 16u*crossing;
            auditPaneHit(inspectData,lane,ro,direction,medium.current.ior,medium.outer.ior);
            inspectData[lane+15u] = traceMin;
        }
        float segmentDistance = payload.hitT > 0.0 ? payload.hitT : 10000.0;"""),
    ])
    edit(world/"world_primary.rgen.slang", [
        ("        data[1] = float(gv_psrReason); data[2] = gv_wedgeApplied ? 1.0 : 0.0;",
         """        data[1] = float(gv_psrReason); data[2] = gv_wedgeApplied ? 1.0 : 0.0;
        data[240] = gv_directGlassApplied ? 1.0 : 0.0;
        data[241] = gv_directGlassSky ? 1.0 : 0.0;
        data[242] = gv_motionUseRefracted ? 1.0 : 0.0;"""
            .replace("gv_directGlassSky","gv_virtualProjection.sky" if split_projection else "gv_directGlassSky")
            .replace("gv_motionUseRefracted","(gv_virtualProjection.valid || gv_physicalProjection.reprojectEndpoint)"
                     if split_projection else "gv_motionUseRefracted")),
    ])
    edit(world/"world.rgen.slang", [
        ("        if (bounce == 0) firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;",
         """        if (bounce == 0) firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;
        bool auditPane = inspect && bounce>=1 && bounce<=4;
        uint paneLane = 176u + 16u*uint(max(bounce-1,0));
        if (auditPane) {
            auditPaneHit(data,paneLane,ro,rd,medium.current.ior,medium.outer.ior);
        }"""),
        ("""            // so avoid computing an unused Fresnel choice, medium update, and roulette step.
            if (bounce >= maxBounces) {""",
         """            // so avoid computing an unused Fresnel choice, medium update, and roulette step.
            if (bounce >= maxBounces) {
                if (auditPane) data[paneLane+13u]=4.0;"""),
        ("            bool chooseReflection = rndf(seed) < F;",
         """            bool chooseReflection = rndf(seed) < F;
            if (auditPane) {
                bool tir = dot(transmittedDir, transmittedDir) <= 0.0;
                data[paneLane+13u] = tir ? 2.0 : chooseReflection ? 1.0 : 3.0;
            }"""),
        ("""            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc
            if (bounce >= rrStart) {
                float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
                if (rndf(seed) > q) {
                    break;""",
         """            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc
            if (auditPane) data[paneLane+14u]=medium.current.ior;
            if (bounce >= rrStart) {
                float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
                if (rndf(seed) > q) {
                    if (auditPane && !chooseReflection) data[paneLane+13u]=5.0;
                    break;"""),
    ])
