import world_common;
import light_common;

// Test stubs matching production math.slang / world_core constants without raytracing bindings.
static const float PI = 3.14159265358979323846;
static const float INV_PI = 0.31830988618379067154;
static const float MIRROR_ALPHA_MAX = 4.0e-4;
static bool isDeltaAlpha(float roughness) { return clamp(roughness, 0.0, 1.0) <= MIRROR_ALPHA_MAX; }
static float luminance(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }
static float ggxD(float ndh, float alpha) {
    ndh = clamp(ndh, 0.0, 1.0);
    float a2 = alpha * alpha;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (PI * d * d + 1.0e-7);
}
static float ggxG1(float ndx, float alpha) {
    ndx = clamp(ndx, 0.0, 1.0);
    float a2 = alpha * alpha;
    return 2.0 * ndx / (ndx + sqrt(a2 + (1.0 - a2) * ndx * ndx) + 1.0e-7);
}
static float3 fresnelSchlick(float cosT, float3 f0) {
    float m = clamp(1.0 - cosT, 0.0, 1.0);
    float m2 = m * m;
    return f0 + (1.0 - f0) * (m2 * m2 * m);
}
static const float SSS_G = 0.6;
static const float SSS_STRENGTH = 1.0;
static float hg(float cosT, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * PI * pow(max(0.0, 1.0 + g2 - 2.0 * g * cosT), 1.5));
}

// PRODUCTION_LIGHTING_HELPERS

RWStructuredBuffer<float4> outFloat4;
StructuredBuffer<float4> inFloat4;
StructuredBuffer<uint> inUint;
RWStructuredBuffer<uint> outUint;

float refUnpackUnsignedFloat(uint bits, uint mantissaBits) {
    uint mantissaMask = (1u << mantissaBits) - 1u;
    uint mantissa = bits & mantissaMask;
    uint exponent = (bits >> mantissaBits) & 31u;
    if (exponent == 0u) {
        return float(mantissa) * exp2(float(1 - 15 - int(mantissaBits)));
    }
    return (1.0 + float(mantissa) / float(1u << mantissaBits))
            * exp2(float(int(exponent) - 15));
}

[shader("compute")]
[numthreads(1, 1, 1)]
void testUnpackAndPool(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    if (i < 2048u) {
        float fast6 = unpackUnsignedFloat(i, 6u);
        float ref6 = (i >> 6u) < 31u ? refUnpackUnsignedFloat(i, 6u) : 65504.0;
        outFloat4[i] = float4(fast6, ref6, 0.0, 0.0);
    } else if (i < 3072u) {
        uint b = i - 2048u;
        float fast5 = unpackUnsignedFloat(b, 5u);
        float ref5 = (b >> 5u) < 31u ? refUnpackUnsignedFloat(b, 5u) : 65504.0;
        outFloat4[i] = float4(fast5, ref5, 0.0, 0.0);
    } else {
        outUint[0] = GLOBAL_LIGHT_POOL_SIZE;
        outUint[1] = risCandidateBudget(8u, 0);
        outUint[2] = risCandidateBudget(8u, 1);
        outUint[3] = risCandidateBudget(8u, 2);
        outUint[4] = risCandidateBudget(8u, 7);
        outUint[5] = risCandidateBudget(1u, 2);
        outUint[6] = risCandidateBudget(0u, 0);
        outUint[7] = CELL_LIGHT_POOL_SIZE;
        outUint[8] = LIGHT_CELL_POOLED_BIT;
        outUint[9] = LIGHT_CELL_SINGLE_BIT;
        outUint[10] = CELL_LIGHT_POOL_QUAD_MASK;
    }
}

[shader("compute")]
[numthreads(1, 1, 1)]
void testLightEquivalence(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    uint baseF = i * 8u;
    uint baseU = i * 5u;

    Light lg;
    lg.pos = inFloat4[baseF + 0u].xyz;
    lg.le = inUint[baseU + 0u];
    lg.halfUxy = inUint[baseU + 1u];
    lg.halfUzVx = inUint[baseU + 2u];
    lg.halfVyz = inUint[baseU + 3u];
    lg.section = inUint[baseU + 4u];

    float3 rebase = inFloat4[baseF + 1u].xyz;
    float invGlobalPowerSum = inFloat4[baseF + 1u].w;
    float3 hitPos = inFloat4[baseF + 2u].xyz;
    float2 st = float2(inFloat4[baseF + 2u].w, inFloat4[baseF + 3u].w);
    float3 n = normalize(inFloat4[baseF + 3u].xyz);
    float3 v = normalize(inFloat4[baseF + 4u].xyz);
    float3 rd = -v;
    float3 diffAlb = inFloat4[baseF + 5u].xyz;
    float rough = inFloat4[baseF + 5u].w;
    float3 f0 = inFloat4[baseF + 6u].xyz;
    float sss = inFloat4[baseF + 6u].w;
    bool twoSided = inFloat4[baseF + 7u].x > 0.5;
    float localProb = inFloat4[baseF + 7u].y;

    float3 halfU = lightHalfU(lg);
    float3 halfV = lightHalfV(lg);
    float3 sp = lg.pos + rebase + st.x * halfU + st.y * halfV;
    float3 refLe = lightRadiance(lg);
    float3 refNormal = lightGeometricNormal(lg);
    float refArea = lightArea(lg);
    float refPhat = 0.0;
    float3 refContrib = evalSampleContrib(sp, refNormal, refLe, refArea, hitPos, n, v, rd,
            diffAlb, f0, rough, twoSided, sss, refPhat);

    // Presampled entry equivalent
    float3 crossUV = lightSignedCrossUV(halfU, halfV, lg.section);
    float lenUV = length(crossUV);
    PresampledLight pl;
    pl.pos = lg.pos + rebase;
    pl.area = 4.0 * lenUV;
    pl.normal = lenUV > 0.0 ? crossUV / lenUV : float3(0.0, 1.0, 0.0);
    pl.le = refLe;
    pl.power = lightPower(pl.le, pl.area);
    pl.globalPdf = pl.power * invGlobalPowerSum;
    pl.halfUxy = lg.halfUxy;
    pl.halfUzVx = lg.halfUzVx;
    pl.halfVyz = lg.halfVyz;
    pl.section = lg.section;

    float3 toL = (pl.pos + st.x * unpackHalfAxisU(pl.halfUxy, pl.halfUzVx)
                         + st.y * unpackHalfAxisV(pl.halfUzVx, pl.halfVyz)) - hitPos;
    float dist2 = dot(toL, toL);
    float cosDotFast = dot(crossUV, -toL);
    float cosDotPool = dot(pl.normal, -toL);
    float ndlSign = twoSided ? abs(dot(n, toL)) : dot(n, toL);

    float fastPhat = 0.0;
    float3 fastContrib = float3(0.0);
    if (dist2 >= 1.0e-6 && cosDotFast > 0.0 && (ndlSign > 0.0 || sss > 0.0)) {
        fastContrib = evalAcceptedSample(toL, dist2, 4.0 * cosDotFast, refLe,
                n, v, rd, diffAlb, f0, rough, twoSided, sss, fastPhat);
    }

    float poolPhat = 0.0;
    float3 poolContrib = float3(0.0);
    if (dist2 >= 1.0e-6 && cosDotPool > 0.0 && (ndlSign > 0.0 || sss > 0.0)) {
        poolContrib = evalAcceptedSample(toL, dist2, cosDotPool * pl.area, pl.le,
                n, v, rd, diffAlb, f0, rough, twoSided, sss, poolPhat);
    }

    LightGridCell cell;
    cell.packedSpan = 1u << 24u;
    cell.invWeightSum = 0.25;
    int3 cellCoord = unpackSectionCoord(lg.section);
    float pdfDirect = localProb * (pl.power * cell.invWeightSum / 0.0625) + (1.0 - localProb) * (pl.power * invGlobalPowerSum);
    float pdfMixed = mixProposalPdf(pl.globalPdf, pl.power, unpackSectionCoord(pl.section),
            cell, cellCoord, localProb);

    outFloat4[i * 4u + 0u] = float4(refContrib, refPhat);
    outFloat4[i * 4u + 1u] = float4(fastContrib, fastPhat);
    outFloat4[i * 4u + 2u] = float4(poolContrib, poolPhat);
    outFloat4[i * 4u + 3u] = float4(abs(pdfMixed - pdfDirect), pdfMixed, pdfDirect, 0.0);
}
