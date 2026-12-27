// Isolated P2.5b candidate embedded in the primary Guide module.
struct PaneWalk {
    float3 positions[4];
    uint3 faces[4];
    float2 ior;
    float3 axis;
    float3 terminal;
    uint3 terminalFace;
    bool sky;
};

public static uint paneGuideResult = 0u;
public static float3 paneCurrentDirection = float3(0);
public static float3 panePreviousDirection = float3(0);
public static float paneVirtualDepth = 0.0;

uint3 paneFace() {
    return uint3(payload.paneTag.xy, payload.paneTag.z >> 1u);
}

bool paneStatic() {
    return payload.paneTag.w == 1u && (payload.flags & PAYLOAD_FIRST_PERSON) == 0u
            && all(abs(float3(payload.motionPrev)) <= 0.0001);
}

bool paneInterfaceAdmissible(float distance, float minimum, bool dielectric, bool staticSurface,
        bool enters, bool expectedEntry, float roughness, float ior) {
    return isfinite(distance) && distance > minimum && dielectric && staticSurface
            && enters == expectedEntry && roughness <= 0.01
            && isfinite(ior) && abs(ior-1.52) <= 0.01;
}

bool paneWalk(float3 eye, float3 incoming, float coneSpread, out PaneWalk walk) {
    walk = {};
    float3 origin = eye + worldPush.camOffset;
    float3 ray = incoming;
    float coneWidth = 0.0;
    // As in the physical continuation, inspect the actual first hit, including
    // short hits. Short interfaces fail validation rather than being skipped.
    for (uint i = 0u; i < 4u; ++i) {
        traceGuide(i == 0u ? CULL_PRIMARY : CULL_SECONDARY, origin, 0.0, ray, 10000.0,
                coneWidth, coneSpread);
        bool enters = (i & 1u) == 0u;
        float ior = payloadIor();
        if (!paneInterfaceAdmissible(payload.hitT,RAY_TMIN,
                payloadMaterial() == MATERIAL_DIELECTRIC,paneStatic(),payloadDielectricEntering(),
                enters,payloadRoughness(),ior))
            return false;
        float3 normal = normalize(float3(payload.normal));
        if (i == 0u) walk.axis = -normal;
        if (!all(isfinite(normal)) || dot(normal, -walk.axis) < 0.99999) return false;
        if (enters) walk.ior[i / 2u] = ior;
        else if (abs(walk.ior[i / 2u] - ior) > 0.002) return false;
        float3 point = origin + ray * payload.hitT;
        walk.positions[i] = point - worldPush.camOffset;
        walk.faces[i] = paneFace();
        if (i > 0u && dot(walk.positions[i] - walk.positions[i-1u], walk.axis) <= RAY_TMIN)
            return false;
        float etaI = enters ? 1.0 : ior;
        float etaT = enters ? ior : 1.0;
        float cosine = dot(-ray, normal);
        if (cosine <= 0.0 || psrGlassMode(fresnelDielectric(cosine,etaI,etaT)) != 1u)
            return false;
        float3 outRay = refract(ray,normal,etaI/etaT);
        if (dot(outRay,outRay) <= 0.0) return false;
        ray = normalize(outRay);
        origin = offsetSurfaceOrigin(point, normal, ray, INSET_TRANSMIT_BIAS);
        if (i == 0u) ray = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(ray))));
        coneWidth = max(coneWidth + coneSpread*payload.hitT,RAY_CONE_MIN_WIDTH);
    }
    traceGuide(CULL_SECONDARY, origin, 0.0, ray, 10000.0, coneWidth, coneSpread);
    walk.sky = payload.hitT < 0.0;
    if (walk.sky) {
        walk.terminal = ray;
        return true;
    }
    if (payload.hitT <= 0.0 || payloadMaterial() != MATERIAL_OPAQUE || !paneStatic()
            || isDeltaAlpha(payloadRoughness()) || payloadMetalness() > 0.001) return false;
    walk.terminal = origin + ray*payload.hitT - worldPush.camOffset;
    walk.terminalFace = paneFace();
    return true;
}

bool paneInverse(PaneWalk path,float3 eye,out float3 incoming) {
    incoming = path.terminal;
    if (path.sky) return all(isfinite(incoming)) && dot(incoming,path.axis)>0.0;
    float3 offset = path.terminal - eye;
    float normalDistance = dot(offset,path.axis);
    float2 thickness = float2(dot(path.positions[1]-path.positions[0],path.axis),
                              dot(path.positions[3]-path.positions[2],path.axis));
    float air = normalDistance - thickness.x - thickness.y;
    if (air <= 0.0 || dot(path.positions[0]-eye,path.axis) <= 0.0
            || dot(path.terminal-path.positions[3],path.axis) <= 0.0)
        return false;
    float3 lateral = offset - normalDistance*path.axis;
    float distance = length(lateral);
    if (distance <= 1.0e-8) {
        incoming = path.axis;
        return true;
    }
    float lo = 0.0;
    float hi = 0.9999;
    if (distance > hi*(air*rsqrt(1.0-hi*hi)
            + dot(thickness,rsqrt(path.ior*path.ior-hi*hi)))) return false;
    for (uint step=0u; step<24u; ++step) {
        float u = (lo+hi)*0.5;
        float shift = u*(air*rsqrt(1.0-u*u) +
                dot(thickness,rsqrt(path.ior*path.ior-u*u)));
        if (shift < distance) lo = u;
        else hi = u;
    }
    float u = (lo+hi)*0.5;
    incoming = normalize(sqrt(1.0-u*u)*path.axis + (u/distance)*lateral);
    return all(isfinite(incoming));
}

void preparePaneGuide(float3 entry,float3 incoming,float3 endpoint,bool sky,float coneSpread) {
    if ((uint(worldPush.fogFeatures.w) & (3u<<19u)) == 0u || worldPush.maxBounces < 4u) return;
    paneGuideResult = 1u;
    Payload saved = payload;
    uint3 endpointFace = paneFace();
    PaneWalk current;
    bool walked = paneWalk(float3(0),incoming,coneSpread,current);
    payload = saved;
    if (!walked || current.sky != sky || length(current.positions[0]-entry)>0.0001
            || length(current.terminal-endpoint)>(sky ? 0.0001 : 0.003)
            || (!sky && any(current.terminalFace != endpointFace))) return;
    paneGuideResult = 2u;
    float3 eye = -worldPush.camDelta;
    float3 currentInverse,previousInverse;
    if (!paneInverse(current,float3(0),currentInverse) || !paneInverse(current,eye,previousInverse)
            || length(currentInverse-incoming)>0.0001) return;
    if (length(eye)>0.00001) {
        PaneWalk history;
        bool seen = paneWalk(eye,previousInverse,coneSpread,history);
        payload = saved;
        if (!seen || history.sky != sky || dot(history.axis,current.axis)<0.99999
                || any(abs(history.ior-current.ior)>0.002)
                || length(history.terminal-current.terminal)>(sky ? 0.0001 : 0.003)
                || (!sky && any(history.terminalFace != current.terminalFace))) return;
        for (uint i=0u; i<4u; ++i) {
            if (any(history.faces[i] != current.faces[i])
                    || abs(dot(history.positions[i]-current.positions[i],current.axis))>0.00001)
                return;
        }
    } else {
        previousInverse = incoming;
    }
    paneCurrentDirection = incoming;
    panePreviousDirection = previousInverse;
    if (!sky) {
        float2 thickness = float2(dot(current.positions[1]-current.positions[0],current.axis),
                                  dot(current.positions[3]-current.positions[2],current.axis));
        float axial = dot(current.terminal,current.axis) - dot(thickness,1.0-1.0/current.ior);
        paneVirtualDepth = axial/dot(incoming,current.axis);
    }
    paneGuideResult = 3u;
}
