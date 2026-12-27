// Deterministic optical depth of the far haze and a bounded-height low fog layer.
module air_density;
import air_noise;

// Slang has no expm1 intrinsic. Avoid cancellation near a horizontal ray.
public float airExpm1(float x) {
    if (abs(x) < 1.0e-3) {
        return x * (1.0 + x * (0.5 + x / 6.0));
    }
    return exp(x) - 1.0;
}

public float heightOpticalDepth(float3 ro, float3 rd, float distance,
                                float baseDensity, float heightFalloff,
                                float baseHeight) {
    if (!(distance > 0.0) || !(baseDensity > 0.0)) return 0.0;
    float densityAtOrigin = baseDensity
            * exp(clamp(-heightFalloff * (ro.y - baseHeight), -12.0, 12.0));
    float slope = heightFalloff * rd.y;
    float integral = abs(slope * distance) < 1.0e-4
            ? densityAtOrigin * distance
            : densityAtOrigin * (-airExpm1(-slope * distance)) / slope;
    return clamp(integral, 0.0, 32.0);
}

// One side of exp(-abs(y-centre)/thickness). Measure from its denser endpoint so even a thin
// layer crossed by a long vertical ray only evaluates negative exponentials, never 0 * infinity.
float airBandSideIntegral(float a, float b, float distance, float peakDensity, float falloff) {
    float exponent = falloff * abs(b - a);
    float ratio = exponent < 1.0e-4
            ? 1.0 - exponent * 0.5 + exponent * exponent / 6.0
            : -airExpm1(-exponent) / exponent;
    return peakDensity * exp(-falloff * min(abs(a), abs(b))) * distance * ratio;
}

public float airBandOpticalDepth(float3 ro, float3 rd, float distance,
                                 float peakDensity, float falloff, float centreHeight) {
    if (!(distance > 0.0) || !(peakDensity > 0.0)) return 0.0;
    float a = ro.y - centreHeight;
    float b = a + rd.y * distance;
    float integral;
    if (a * b < 0.0) {
        float firstDistance = distance * abs(a) / (abs(a) + abs(b));
        integral = airBandSideIntegral(a, 0.0, firstDistance, peakDensity, falloff)
                + airBandSideIntegral(0.0, b, distance - firstDistance, peakDensity, falloff);
    } else {
        integral = airBandSideIntegral(a, b, distance, peakDensity, falloff);
    }
    return clamp(integral, 0.0, 32.0);
}

public float airProfileOpticalDepth(float3 ro, float3 rd, float distance,
                                    float4 farHaze, float4 lowLayer) {
    return min(heightOpticalDepth(ro, rd, distance, farHaze.x, farHaze.y, farHaze.z)
            + airBandOpticalDepth(ro, rd, distance, lowLayer.x, lowLayer.y, lowLayer.z), 32.0);
}

// Integral average of exp(-a*u)*cos(phase+b*u), u=0..1. The local series handles the
// nearly constant limit without dividing two quantities that both round to zero.
float airExpCosAverage(float a, float b, float phase) {
    float realPart, imaginaryPart;
    if (max(a, abs(b)) < 0.01) {
        realPart = 1.0 - a * 0.5 + (a * a - b * b) / 6.0
                + (-a * a * a + 3.0 * a * b * b) / 24.0;
        imaginaryPart = b * 0.5 - a * b / 3.0 + (3.0 * a * a * b - b * b * b) / 24.0;
    } else {
        float e = exp(-a);
        float s = sin(b * 0.5);
        float oneMinus = -airExpm1(-a) + 2.0 * e * s * s;
        float eSin = e * sin(b);
        float denominator = a * a + b * b;
        realPart = (a * oneMinus + b * eSin) / denominator;
        imaginaryPart = (b * oneMinus - a * eSin) / denominator;
    }
    return cos(phase) * realPart - sin(phase) * imaginaryPart;
}

float airPatchedBandSide(float3 ro, float3 rd, float distance, float4 layer,
                         float amount, float4 wave0, float4 wave1, float4 wave2) {
    float a = ro.y - layer.z, b = a + rd.y * distance;
    bool forward = abs(a) <= abs(b);
    float3 origin = forward ? ro : ro + rd * distance;
    float3 direction = forward ? rd : -rd;
    float exponent = layer.y * abs(b - a);
    float scale = layer.x * exp(-layer.y * min(abs(a), abs(b))) * distance;
    float waves = 0.5 * airExpCosAverage(exponent, dot(direction, wave0.xyz) * distance,
                                       dot(origin, wave0.xyz) + wave0.w)
                + 0.3 * airExpCosAverage(exponent, dot(direction, wave1.xyz) * distance,
                                       dot(origin, wave1.xyz) + wave1.w)
                + 0.2 * airExpCosAverage(exponent, dot(direction, wave2.xyz) * distance,
                                       dot(origin, wave2.xyz) + wave2.w);
    return max(airBandSideIntegral(a, b, distance, layer.x, layer.y) + amount * scale * waves, 0.0);
}

public float airPatchedBandOpticalDepth(float3 ro, float3 rd, float distance, float4 layer,
                                        float amount, float4 wave0, float4 wave1, float4 wave2) {
    if (!(distance > 0.0) || !(layer.x > 0.0)) return 0.0;
    if (amount <= 0.0) return airBandOpticalDepth(ro, rd, distance, layer.x, layer.y, layer.z);
    float a = ro.y - layer.z, b = a + rd.y * distance;
    float integral;
    if (a * b < 0.0) {
        float first = distance * abs(a) / (abs(a) + abs(b));
        integral = airPatchedBandSide(ro, rd, first, layer, amount, wave0, wave1, wave2)
                + airPatchedBandSide(ro + rd * first, rd, distance - first, layer, amount, wave0, wave1, wave2);
    } else {
        integral = airPatchedBandSide(ro, rd, distance, layer, amount, wave0, wave1, wave2);
    }
    return min(integral, 32.0);
}

public struct AirFogMedium {
    public float4 haze;
    public float4 layer;
    public float4 patchLayer;
    public float4 wave0;
    public float4 wave1;
    public float4 wave2;
    public float patchAmount;
    public bool twoPointPuffs;
};

// Independent, world-anchored coarse shapes with warped/eroded detail. Smooth
// haze and the static low layer keep their analytic profiles; only the puffs
// use bounded quadrature. The three rows describe noise coordinates, not waves.
public float airPuffDensity(float3 p, float4 layer, float4 row0, float4 row1, float4 row2) {
    return fogPuffDensity(p, layer, row0, row1, row2);
}

public float airPuffOpticalDepth(float3 ro, float3 rd, float distance, float4 layer,
                                 float4 row0, float4 row1, float4 row2, bool twoPointPuffs) {
    return fogPuffIntegral(ro, rd, distance, layer, row0, row1, row2, twoPointPuffs);
}

public float airMediumOpticalDepth(float3 ro, float3 rd, float distance, AirFogMedium medium) {
    float smooth = airProfileOpticalDepth(ro, rd, distance, medium.haze, medium.layer);
    if (medium.patchAmount <= 0.0 || medium.patchLayer.x <= 0.0) return smooth;
    float4 patches = medium.patchLayer;
    patches.x *= medium.patchAmount;
    return min(smooth + airPuffOpticalDepth(ro, rd, distance, patches,
            medium.wave0, medium.wave1, medium.wave2, medium.twoPointPuffs), 32.0);
}

public float airMediumDensity(float3 p, AirFogMedium medium) {
    float farDensity = medium.haze.x * exp(clamp(-medium.haze.y * (p.y - medium.haze.z), -12.0, 12.0));
    float layerDensity = medium.layer.x * exp(-medium.layer.y * abs(p.y - medium.layer.z));
    float patches = medium.patchAmount > 0.0
            ? medium.patchAmount * airPuffDensity(p, medium.patchLayer, medium.wave0, medium.wave1, medium.wave2) : 0.0;
    return farDensity + layerDensity + patches;
}
