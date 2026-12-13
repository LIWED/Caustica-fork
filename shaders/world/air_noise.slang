// Original periodic value-noise field for low drifting fog. No external assets.
module air_noise;

uint fogHash(uint3 p) {
    p &= uint3(255u);
    uint h = p.x * 0x68bc21ebu ^ p.y * 0x02e5be93u ^ p.z * 0x967a889bu;
    h = (h ^ (h >> 16u)) * 0x7feb352du;
    h = (h ^ (h >> 15u)) * 0x846ca68bu;
    return h ^ (h >> 16u);
}

float fogCorner(int3 p) {
    return float(fogHash(uint3(p)) >> 8u) * (1.0 / 16777215.0);
}

public float fogValueNoise(float3 p) {
    int3 cell = int3(floor(p));
    float3 f = frac(p);
    float3 u = f * f * (3.0 - 2.0 * f);
    float x00 = lerp(fogCorner(cell), fogCorner(cell + int3(1,0,0)), u.x);
    float x10 = lerp(fogCorner(cell + int3(0,1,0)), fogCorner(cell + int3(1,1,0)), u.x);
    float x01 = lerp(fogCorner(cell + int3(0,0,1)), fogCorner(cell + int3(1,0,1)), u.x);
    float x11 = lerp(fogCorner(cell + int3(0,1,1)), fogCorner(cell + int3(1,1,1)), u.x);
    return lerp(lerp(x00, x10, u.y), lerp(x01, x11, u.y), u.z);
}

public float fogPuffNoise(float3 q) {
    // The powers-of-two scales and 256-cell hash period preserve a 512-cell
    // producer phase wrap. Coarse shapes warp/erode their smaller details.
    float coarse = fogValueNoise(q * 0.5);
    float3 warp = (coarse - 0.5) * float3(1.1, -0.45, 0.83);
    float fine = fogValueNoise(q * 2.0 + warp + float3(17.3, 9.1, -23.7));
    return smoothstep(0.0, 1.0, (coarse - 0.32 - 0.15 * (1.0 - fine)) / 0.38);
}

public float fogPuffShape(float3 p, float4 row0, float4 row1, float4 row2) {
    return fogPuffNoise(float3(dot(p, row0.xyz) + row0.w,
                               dot(p, row1.xyz) + row1.w,
                               dot(p, row2.xyz) + row2.w));
}

public float fogPuffDensity(float3 p, float4 layer, float4 row0, float4 row1, float4 row2) {
    if (!(layer.x > 0.0)) return 0.0;
    return max(layer.x, 0.0) * exp(-max(layer.y, 0.0) * abs(p.y-layer.z))
            * fogPuffShape(p,row0,row1,row2);
}

float fogExpm1(float x) {
    return abs(x)<1e-3 ? x*(1.0+x*(0.5+x/6.0)) : exp(x)-1.0;
}

// Plan the significant profile interval from the denser endpoint. Tail removal
// is bounded by 1e-5 optical depth, independent of shape/visibility.
public float2 fogPuffSidePlan(float3 ro, float3 rd, float distance, float4 layer, float rate) {
    float a=ro.y-layer.z, b=a+rd.y*distance;
    float k=max(layer.y,0.0)*abs(rd.y);
    float peak=max(layer.x,0.0)*exp(-max(layer.y,0.0)*min(abs(a),abs(b)));
    float e=k*distance;
    float total=peak*distance*(e<1e-4 ? 1.0-e*0.5+e*e/6.0 : -fogExpm1(-e)/e);
    if(total<1e-5) return float2(0.0);
    float active=distance;
    if(k>1e-8) active=min(active,max(0.0,log(peak/(k*1e-5))/k));
    float bins=max(active*rate*2.0,active*k*0.5);
    return float2(active,clamp(ceil(bins),1.0,64.0));
}

float fogPuffSide(float3 ro, float3 rd, float distance, float active, float4 layer,
                  float4 row0, float4 row1, float4 row2, int bins, bool twoPointPuffs) {
    if(!(active>0.0)||bins<=0) return 0.0;
    float a=ro.y-layer.z, b=a+rd.y*distance;
    bool forward=abs(a)<=abs(b);
    float3 origin=forward ? ro : ro+rd*distance;
    float3 direction=forward ? rd : -rd;
    float k=max(layer.y,0.0)*abs(rd.y);
    float peak=max(layer.x,0.0)*exp(-max(layer.y,0.0)*min(abs(a),abs(b)));
    float width=active/float(bins);
    float exponent=k*width;
    float fraction=-fogExpm1(-exponent);
    float mass=peak*width*(exponent<1e-4 ? 1.0-exponent*0.5+exponent*exponent/6.0 : fraction/exponent);
    // Both Gauss rules use the same exponential profile. The offsets are constant across bins.
    float4 nodes = twoPointPuffs
            ? float4(0.2113248654, 0.7886751346, 0.0, 0.0)
            : float4(0.0694318442, 0.3300094782, 0.6699905218, 0.9305681558);
    float4 offsets = exponent < 1e-4 ? nodes * width : -log(max(1.0 - nodes * fraction, 1e-30)) / k;
    float4 weights = twoPointPuffs
            ? float4(0.5, 0.5, 0.0, 0.0)
            : float4(0.1739274226, 0.3260725774, 0.3260725774, 0.1739274226);
    float attenuation = exp(-exponent);
    float total=0.0;
    [loop] for(int i=0;i<bins;i++) {
        // Upper bound of all unvisited profile mass; no scene/noise reads outside the layer.
        float remaining=exponent<1e-4 ? mass*float(bins-i)
                : mass*(-fogExpm1(-exponent*float(bins-i)))/max(fraction,1e-20);
        if(remaining<1e-5) break;
        float start = float(i) * width;
        float sampleMean = 0.0;
        [unroll] for (int j = 0; j < 4; ++j) {
            if (j >= 2 && twoPointPuffs) break;
            sampleMean += weights[j] * fogPuffShape(origin + direction * (start + offsets[j]), row0, row1, row2);
        }
        total+=mass*sampleMean;
        mass*=attenuation;
    }
    return total;
}

public float fogPuffIntegral(float3 ro, float3 rd, float distance, float4 layer,
                             float4 row0, float4 row1, float4 row2, bool twoPointPuffs) {
    if(!(distance>0.0)||!(layer.x>0.0)) return 0.0;
    float rate=max(length(row0.xyz),max(length(row1.xyz),length(row2.xyz)));
    float a=ro.y-layer.z, b=a+rd.y*distance;
    bool split = a * b < 0.0;
    float first = split ? distance * abs(a) / (abs(a) + abs(b)) : distance;
    float2 plan0 = fogPuffSidePlan(ro, rd, first, layer, rate);
    int n0 = int(plan0.y), n1 = 0;
    float active1 = 0.0;
    if (split) {
        float2 plan1 = fogPuffSidePlan(ro + rd * first, rd, distance - first, layer, rate);
        active1 = plan1.x;
        n1 = int(plan1.y);
        if (n0 + n1 > 64) {
            n0 = clamp(int(round(64.0 * plan0.y / (plan0.y + plan1.y))), 1, 63);
            n1 = 64 - n0;
        }
    }
    float total = 0.0;
    uint passCount = split ? 2u : 1u;
    for (uint pass = 0u; pass < passCount; ++pass) {
        float3 segRo = pass == 0u ? ro : ro + rd * first;
        float segDist = pass == 0u ? first : distance - first;
        float segActive = pass == 0u ? plan0.x : active1;
        int segBins = pass == 0u ? n0 : n1;
        total += fogPuffSide(segRo, rd, segDist, segActive, layer, row0, row1, row2, segBins, twoPointPuffs);
    }
    return clamp(total,0.0,32.0);
}
