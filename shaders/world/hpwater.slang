// HPWater rendering system for Caustica (adapted from AshenOneArt/HPWater to Vulkan Ray Tracing).
// Coexists alongside Caustica's Classic Spectrum water system without removing or altering it.
// Provides:
//  1. Real-time 2D Wave Equation interactive ripples (Neumann shoreline/pillar reflection, sponge edges).
//  2. Two-cascade hardware-raytraced RGB photon-splatting caustics with physical spectral dispersion
//     (plus fast single-channel normal-dispersion mode), luminance-weighted A-trous filtering, and
//     HPWater depth/scattering mipmap blur.
//  3. HPWater Rayleigh + Mie volumetric scatter phase and thin-layer backlit wave-crest subsurface glow.
module hpwater;

import world_common;
import world_core;
import math;
import rain_surface;
import water_packets;
import water;
__exported import hpwater_types;

// ---- Wave Equation Height & Normal Sampling (adapted from HPWaterFluidSample.hlsl) ----

float hpWaterReadWaveTexel(ConstPtr<float> waveBuf, int x, int z) {
    int cx = clamp(x, 0, int(HPWATER_WAVE_RES) - 1);
    int cz = clamp(z, 0, int(HPWATER_WAVE_RES) - 1);
    float h = waveBuf[uint(cz) * HPWATER_WAVE_RES + uint(cx)];
    return isfinite(h) ? clamp(h, -0.20, 0.20) : 0.0;
}

// Edge window matching HPWater's sponge border so waves vanish cleanly before the box perimeter.
float hpWaterSimWindow(float2 uv) {
    float2 edge = min(uv, 1.0 - uv);
    float m = min(edge.x, edge.y);
    return smoothstep(0.0, 0.08, m);
}

public float hpWaterSampleWaveHeight(uint64_t waveAddr, float4 simOrigin, float2 rebasedXZ, float rippleStrength) {
    if (waveAddr == 0 || rippleStrength <= 0.0) return 0.0;
    float2 uv = (rebasedXZ - simOrigin.xy) * simOrigin.w;
    if (uv.x <= 0.0 || uv.x >= 1.0 || uv.y <= 0.0 || uv.y >= 1.0) return 0.0;
    float win = hpWaterSimWindow(uv);
    if (win <= 0.0) return 0.0;

    float2 tc = uv * float(HPWATER_WAVE_RES) - 0.5;
    int2 base = int2(floor(tc));
    float2 f = frac(tc);
    ConstPtr<float> waveBuf = ConstPtr<float>(waveAddr);
    float h00 = hpWaterReadWaveTexel(waveBuf, base.x,     base.y);
    float h10 = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y);
    float h01 = hpWaterReadWaveTexel(waveBuf, base.x,     base.y + 1);
    float h11 = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y + 1);
    float h = lerp(lerp(h00, h10, f.x), lerp(h01, h11, f.x), f.y);
    return h * (win * clamp(rippleStrength, 0.0, 2.0));
}

// Smooth bilinear finite-difference height gradient (dh/dx, dh/dz) matching HPWaterFluidHeightToNormal_float.
public float2 hpWaterSampleWaveGrad(uint64_t waveAddr, float4 simOrigin, float2 rebasedXZ, float rippleStrength) {
    if (waveAddr == 0 || rippleStrength <= 0.0) return float2(0.0, 0.0);
    float2 uv = (rebasedXZ - simOrigin.xy) * simOrigin.w;
    if (uv.x <= 0.0 || uv.x >= 1.0 || uv.y <= 0.0 || uv.y >= 1.0) return float2(0.0, 0.0);
    float win = hpWaterSimWindow(uv);
    if (win <= 0.0) return float2(0.0, 0.0);

    float2 tc = uv * float(HPWATER_WAVE_RES) - 0.5;
    int2 base = int2(floor(tc));
    float2 f = frac(tc);
    ConstPtr<float> waveBuf = ConstPtr<float>(waveAddr);

    // 4x2 / 2x4 stencil for C1-smooth bilinear central differences (zero blocky texel facets).
    float h00 = hpWaterReadWaveTexel(waveBuf, base.x,     base.y);
    float h10 = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y);
    float h01 = hpWaterReadWaveTexel(waveBuf, base.x,     base.y + 1);
    float h11 = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y + 1);
    float hm0 = hpWaterReadWaveTexel(waveBuf, base.x - 1, base.y);
    float hp0 = hpWaterReadWaveTexel(waveBuf, base.x + 2, base.y);
    float hm1 = hpWaterReadWaveTexel(waveBuf, base.x - 1, base.y + 1);
    float hp1 = hpWaterReadWaveTexel(waveBuf, base.x + 2, base.y + 1);
    float h0m = hpWaterReadWaveTexel(waveBuf, base.x,     base.y - 1);
    float h1m = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y - 1);
    float h0p = hpWaterReadWaveTexel(waveBuf, base.x,     base.y + 2);
    float h1p = hpWaterReadWaveTexel(waveBuf, base.x + 1, base.y + 2);

    float invTwoDx = 0.5 / max(simOrigin.z, 0.01);
    float gx00 = (h10 - hm0) * invTwoDx;
    float gx10 = (hp0 - h00) * invTwoDx;
    float gx01 = (h11 - hm1) * invTwoDx;
    float gx11 = (hp1 - h01) * invTwoDx;

    float gz00 = (h01 - h0m) * invTwoDx;
    float gz10 = (h11 - h1m) * invTwoDx;
    float gz01 = (h0p - h00) * invTwoDx;
    float gz11 = (h1p - h10) * invTwoDx;

    float dhdx = lerp(lerp(gx00, gx10, f.x), lerp(gx01, gx11, f.x), f.y);
    float dhdz = lerp(lerp(gz00, gz10, f.x), lerp(gz01, gz11, f.x), f.y);
    // HPWater FluidSample normal strength boost so interactive waves read crisply in reflections & caustics.
    float scale = 1.65 * win * clamp(rippleStrength, 0.0, 2.0);
    return float2(dhdx, dhdz) * scale;
}

// ---- HPWater 6-Band Organic 3D Fourier Wave Field (built directly on waves.bin) ----
// Preserves Caustica's full 1.0x 3D periodic Fourier ocean wave packets (height, slope, crest
// compression, and 3D ray-triangle intersection) with zero synthetic sine-wave monotony, while
// adding one fine rotated FFT band (1.35 m) from the same 3D volume, relaxed overhead LOD, and
// Band-3 local relief so shallow beaches gain crisp 3D depth without losing rolling ocean heave.

float4 hpWaterFourierBand(float2 p, float t, float footprint, int i) {
    const float2 axes[7] = {
        float2(20, 8), float2(39, 47), float2(177, -27),
        float2(375, 362), float2(1492, 208), float2(2680, -1420),
        float2(4912, 2368)
    };
    const float2 shifts[7] = {
        float2(0.21, 0.87), float2(0.54, 0.32), float2(0.12, 0.14),
        float2(0.79, 0.61), float2(0.42, 0.97), float2(0.63, 0.29),
        float2(0.17, 0.73)
    };
    const float amplitude[7] = {0.014, 0.026, 0.040, 0.044, 0.042, 0.026, 0.024};
    float2 u = axes[i];
    float2 v = float2(-u.y, u.x) * ((i & 1) == 0 ? 1.0 : -1.0);
    float tile = 4096.0 / length(u);
    float lod = 1.0 - smoothstep(2.0, 5.2, 128.0 * footprint / tile);
    if (lod <= 0.0) return float4(0.0);
    float period = 4.0 * sqrt(6.2831853 * tile / (3.0 * 9.81));
    float phase = t * (round(3600.0 / period) / 3600.0);
    float2 block = floor(p);
    float2 sub = p - block;
    float2 uv = frac(float2(dot(block, u), dot(block, v)) * (1.0 / 4096.0))
            + float2(dot(sub, u), dot(sub, v)) * (1.0 / 4096.0) + shifts[i];
    float4 wave = (waterFieldSample(float3(uv, phase)) * 255.0 - 128.0) / 127.0;
    float2 slope = (u * wave.x + v * wave.y) * (tile / 4096.0);
    return float4(slope * 4.0, wave.z * (0.10 * tile), wave.w * 4.0) * (amplitude[i] * lod);
}

float2 hpWaterFourierSlope(float2 p, float t, float footprint, float waveDensity = 1.0) {
    float d = clamp(waveDensity, 0.0, 2.0);
    float w1 = lerp(0.55, 1.0, saturate(d));
    float w2 = lerp(0.25, 1.0, saturate(d));
    float w3 = d <= 1.0 ? smoothstep(0.0, 0.75, d) : lerp(1.0, 1.25, d - 1.0);
    float w4 = d <= 1.0 ? smoothstep(0.10, 0.90, d) : lerp(1.0, 1.40, d - 1.0);
    float w5 = d <= 1.0 ? smoothstep(0.30, 1.00, d) : lerp(1.0, 1.55, d - 1.0);
    float4 wave = hpWaterFourierBand(p, t, footprint, 0)
                + hpWaterFourierBand(p, t, footprint, 1) * w1
                + hpWaterFourierBand(p, t, footprint, 2) * w2;
    if (w3 > 0.001) wave += hpWaterFourierBand(p, t, footprint, 3) * w3;
    if (w4 > 0.001) wave += hpWaterFourierBand(p, t, footprint, 4) * w4;
    if (w5 > 0.001) wave += hpWaterFourierBand(p, t, footprint, 5) * w5;
    if (d > 1.001) {
        float w6 = smoothstep(1.0, 1.85, d);
        if (w6 > 0.001) wave += hpWaterFourierBand(p, t, footprint, 6) * w6;
    }
    // Same physical crest-compression steepening as Caustica's 3D spectrum (slightly richer crest relief).
    return wave.xy / clamp(1.0 - 2.05 * wave.w, 0.46, 1.55);
}

float hpWaterFourierHeight(float2 p, float t, float strength, float waveHeave = 1.0) {
    float heave = clamp(waveHeave, 0.0, 2.5);
    if (strength <= 0.0 || heave <= 0.001) return 0.0;
    // Full 1.0x rolling heave from Bands 0-2 plus gentle Band-3 local relief for tactile 3D shallow crests.
    float h = hpWaterFourierBand(p, t, 0.0, 0).z
            + hpWaterFourierBand(p, t, 0.0, 1).z
            + hpWaterFourierBand(p, t, 0.0, 2).z
            + hpWaterFourierBand(p, t, 0.0, 3).z * 0.55;
    float cap = lerp(0.145, 0.34, saturate((heave - 1.0) / 1.5));
    return clamp(h * (strength * heave), -cap, cap);
}

float2 hpWaterClampSlope(float2 g, float maxSlope) {
    float s = length(g);
    return s > maxSlope ? g * (maxSlope / s) : g;
}

// Combined HPWater surface slope: full 1.0x 6-band organic 3D Fourier wave packets (when Dynamic
// Water Waves is ON) + live 2D Wave Equation interactive ripples (always active) + rain rings.
public float2 hpWaterSurfaceGrad(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                                 float t, float footprint, float waveStrength,
                                 float rain, float rainExposure, bool usePrevious,
                                 float waveDensity = 1.0) {
    float amp = clamp(waveStrength, 0.0, 2.0);
    float2 ambient = amp > 0.0
            ? hpWaterFourierSlope(waterDomain, t, footprint, waveDensity) * amp
            : float2(0.0, 0.0);
    uint64_t waveAddr = usePrevious ? cfg.wavePrevAddr : cfg.waveCurrAddr;
    float4 waveOrigin = usePrevious ? float4(cfg.prevSimOrigin, cfg.simOrigin.zw) : cfg.simOrigin;
    float2 simGrad = hpWaterSampleWaveGrad(waveAddr, waveOrigin, rebasedXZ, cfg.simParams.x);
    float2 rainGrad = (rain > 0.0 && rainExposure > 0.0)
            ? -1.35 * rainRipple(waterDomain, t, saturate(rain) * saturate(rainExposure), 1.0, footprint).xz
            : float2(0.0, 0.0);
    return hpWaterClampSlope(ambient + simGrad + rainGrad, HPWATER_MAX_SLOPE);
}

// View-aware HPWater surface slope with physically-based grazing-angle anisotropic filtering
// (true foreshortened footprint + C1 Smith-horizon soft compression along the view direction).
// Steep angles (cosTheta >= 0.40) keep 100% full 6-band shallow detail; grazing angles smoothly
// remove sub-pixel high-frequency aliasing and discontinuous waterReflectionNormal horizon snaps
// while preserving silky, liquid horizontal reflection undulation.
public float2 hpWaterViewSurfaceGrad(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                                     float3 rayDir, float3 geometricNormal, float rayConeWidth,
                                     float t, float waveStrength, float rain, float rainExposure,
                                     bool usePrevious, float waveDensity = 1.0) {
    float cosTheta = abs(dot(-rayDir, geometricNormal));
    // The 0.5 profile only borrows the simulated disturbance. Its wind
    // spectrum stays analytic, and the rain term must only be applied once.
    if (worldPush.waterSystem == WATER_SYSTEM_V05) {
        if (abs(geometricNormal.y) < 0.5) return float2(0.0);
        float footprint = rayConeWidth / max(abs(dot(-rayDir, geometricNormal)), 0.2);
        float2 base = waterSurfaceGradWithRain(waterDomain, t, footprint, waveStrength,
                rain, rainExposure, true);
        uint64_t addr = usePrevious ? cfg.wavePrevAddr : cfg.waveCurrAddr;
        float4 origin = usePrevious ? float4(cfg.prevSimOrigin, cfg.simOrigin.zw) : cfg.simOrigin;
        return hpWaterClampSlope(base + hpWaterSampleWaveGrad(addr, origin, rebasedXZ, cfg.simParams.x),
                HPWATER_MAX_SLOPE);
    }
    if (abs(geometricNormal.y) < 0.5) {
        return hpWaterSurfaceGrad(cfg, waterDomain, rebasedXZ, t,
                rayConeWidth / max(cosTheta, 0.2), waveStrength, rain, rainExposure, usePrevious,
                waveDensity);
    }
    float grazT = smoothstep(0.40, 0.04, cosTheta);
    float grazFootprint = rayConeWidth / max(cosTheta, 0.04);
    float effFootprint = grazFootprint * (1.0 + grazT * 1.15);
    float2 grad = hpWaterSurfaceGrad(cfg, waterDomain, rebasedXZ, t, effFootprint,
            waveStrength, rain, rainExposure, usePrevious, waveDensity);

    float hLen = length(rayDir.xz);
    if (hLen <= 1e-5) return grad;
    float2 vHoriz = rayDir.xz / hLen;
    float sPar = dot(grad, vHoriz);
    float2 gradPerp = grad - sPar * vHoriz;

    // Anisotropic grazing attenuation: damp vertical-pitching along-view chop more strongly than
    // cross-view roll shimmer so reflections stay clean and continuous without looking flat.
    float sParDamped = sPar * (1.0 - 0.58 * grazT);
    float2 gradPerpDamped = gradPerp * (1.0 - 0.28 * grazT);

    // C1-smooth physical Smith-horizon compression (d/dx [M * tanh(x / M)] == 1 at x == 0):
    // Back-facing slopes stay strictly inside tan(grazingAngle / 2) = cos / (1 + sin) so
    // reflected rays never dip below the horizon or hit discontinuous clamping snaps.
    float sinTheta = sqrt(max(1.0 - cosTheta * cosTheta, 0.0));
    float horizonSlope = cosTheta / (1.0 + sinTheta);
    float orient = geometricNormal.y >= 0.0 ? 1.0 : -1.0;
    float signedPar = orient * sParDamped;
    float maxParBack = max(0.86 * horizonSlope, 0.005);
    float maxParFront = lerp(HPWATER_MAX_SLOPE, max(1.15 * horizonSlope, 0.012), grazT);
    float bound = signedPar < 0.0 ? maxParBack : maxParFront;
    float safePar = orient * (bound * tanh(signedPar / bound));

    return hpWaterClampSlope(gradPerpDamped + safePar * vHoriz, HPWATER_MAX_SLOPE);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float2 hpWaterViewSurfaceGradAddr(uint64_t configAddr, float2 waterDomain, float2 rebasedXZ,
                                         float3 rayDir, float3 geometricNormal, float rayConeWidth,
                                         float t, float waveStrength, float rain, float rainExposure,
                                         bool usePrevious, float waveDensity = 1.0) {
    return hpWaterViewSurfaceGrad(hpWaterLoadConfig(configAddr), waterDomain, rebasedXZ,
            rayDir, geometricNormal, rayConeWidth, t, waveStrength, rain, rainExposure,
            usePrevious, waveDensity);
}

// High-pass organic 3D Fourier slope dedicated to HPWater caustics (built on waves.bin):
// Drops long 8-22 m swells (which cause wide cloudy seabed blotches) and tiny 0.16 m capillary
// speckle, focusing photon energy into clean, unbroken 0.54-0.92 m polygonal lacy caustic webs
// plus full-strength live 2D Wave Equation interactive ripples and rain rings.
float4 hpWaterCausticBand(float2 p, float t, int i) {
    const float2 axes[3] = {
        float2(177, -27),   // Band 2: tile 22.9 m (subtle organic modulation)
        float2(375, 362),   // Band 3: tile 7.86 m (primary ~0.92 m cellular caustic web)
        float2(620, -640)   // Band 3b: tile 4.59 m (fine ~0.54 m secondary lacy web in C0)
    };
    const float2 shifts[3] = {
        float2(0.12, 0.14), float2(0.79, 0.61), float2(0.31, 0.73)
    };
    float2 u = axes[i];
    float2 v = float2(-u.y, u.x) * ((i & 1) == 0 ? 1.0 : -1.0);
    float tile = 4096.0 / length(u);
    float period = 4.0 * sqrt(6.2831853 * tile / (3.0 * 9.81));
    float phase = t * (round(3600.0 / period) / 3600.0);
    float2 block = floor(p);
    float2 sub = p - block;
    float2 uv = frac(float2(dot(block, u), dot(block, v)) * (1.0 / 4096.0))
            + float2(dot(sub, u), dot(sub, v)) * (1.0 / 4096.0) + shifts[i];
    float4 wave = (waterFieldSample(float3(uv, phase)) * 255.0 - 128.0) / 127.0;
    float2 slope = (u * wave.x + v * wave.y) * (tile / 4096.0);
    return float4(slope * 4.0, 0.0, wave.w * 4.0);
}

public float2 hpWaterCausticFourierSlope(float2 p, float t, uint cascadeIdx, float waveDensity = 1.0) {
    float d = clamp(waveDensity, 0.0, 2.0);
    float d1 = d <= 1.0 ? lerp(0.60, 1.0, d) : lerp(1.0, 1.22, d - 1.0);
    float d2 = d <= 1.0 ? smoothstep(0.15, 1.0, d) : lerp(1.0, 1.65, d - 1.0);
    float w0 = (cascadeIdx == 0u) ? 0.012 : 0.020;
    float w1 = ((cascadeIdx == 0u) ? 0.068 : 0.072) * d1;
    float w2 = ((cascadeIdx == 0u) ? 0.022 : 0.0) * d2;
    float4 wave = hpWaterCausticBand(p, t, 0) * w0
                + hpWaterCausticBand(p, t, 1) * w1;
    if (w2 > 0.0005) {
        wave += hpWaterCausticBand(p, t, 2) * w2;
    }
    return wave.xy / clamp(1.0 - 1.85 * wave.w, 0.50, 1.55);
}

public float2 hpWaterCausticSurfaceGrad(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                                        float t, uint cascadeIdx, float waveStrength,
                                        float rain, float rainExposure, float waveDensity = 1.0) {
    float amp = clamp(waveStrength, 0.0, 2.0);
    float2 ambient = amp > 0.0
            ? hpWaterCausticFourierSlope(waterDomain, t, cascadeIdx, waveDensity) * amp
            : float2(0.0, 0.0);
    float2 simGrad = hpWaterSampleWaveGrad(cfg.waveCurrAddr, cfg.simOrigin, rebasedXZ, cfg.simParams.x);
    float rainFootprint = (cascadeIdx == 0u) ? 0.03 : 0.06;
    float2 rainGrad = (rain > 0.0 && rainExposure > 0.0)
            ? -1.35 * rainRipple(waterDomain, t, saturate(rain) * saturate(rainExposure), 1.0, rainFootprint).xz
            : float2(0.0, 0.0);
    return hpWaterClampSlope(ambient + simGrad + rainGrad, 0.50);
}

// Shallow-readable organic Fourier refraction slope: retains organic 1.35-7.9 m wave-packet
// refraction so clear shallow sand visibly breathes with the 3D surface waves instead of looking flat.
public float2 hpWaterRefractionGrad(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                                    float t, float footprint, float waveStrength, bool usePrevious,
                                    float waveDensity = 1.0) {
    float amp = clamp(waveStrength, 0.0, 2.0);
    float filteredFootprint = max(footprint, 0.14);
    float2 ambient = float2(0.0);
    if (amp > 0.0) {
        if (worldPush.waterSystem == WATER_SYSTEM_V05)
            ambient = waterRefractionGrad(waterDomain, t, footprint, amp);
        else
            ambient = hpWaterFourierSlope(waterDomain, t, filteredFootprint, waveDensity) * (0.62 * amp);
    }
    uint64_t waveAddr = usePrevious ? cfg.wavePrevAddr : cfg.waveCurrAddr;
    float4 waveOrigin = usePrevious ? float4(cfg.prevSimOrigin, cfg.simOrigin.zw) : cfg.simOrigin;
    float2 simGrad = hpWaterSampleWaveGrad(waveAddr, waveOrigin, rebasedXZ, cfg.simParams.x) * 0.70;
    return hpWaterClampSlope(ambient + simGrad, HPWATER_REFRACT_MAX_SLOPE);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float2 hpWaterRefractionGradAddr(uint64_t configAddr, float2 waterDomain, float2 rebasedXZ,
                                        float t, float footprint, float waveStrength, bool usePrevious,
                                        float waveDensity = 1.0) {
    return hpWaterRefractionGrad(hpWaterLoadConfig(configAddr), waterDomain, rebasedXZ,
            t, footprint, waveStrength, usePrevious, waveDensity);
}

public float hpWaterVertexHeight(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                                 float t, float waveStrength, bool usePrevious, float waveHeave = 1.0) {
    float amp = clamp(waveStrength, 0.0, 2.0);
    float heave = clamp(waveHeave, 0.0, 2.5);
    if (heave <= 0.001) return 0.0;
    float baseH = amp > 0.0 ? hpWaterFourierHeight(waterDomain, t, amp, heave) : 0.0;
    uint64_t waveAddr = usePrevious ? cfg.wavePrevAddr : cfg.waveCurrAddr;
    float4 waveOrigin = usePrevious ? float4(cfg.prevSimOrigin, cfg.simOrigin.zw) : cfg.simOrigin;
    float simH = hpWaterSampleWaveHeight(waveAddr, waveOrigin, rebasedXZ, cfg.simParams.x) * saturate(heave);
    float cap = lerp(0.16, 0.355, saturate((heave - 1.0) / 1.5));
    return clamp(baseH + simH, -cap, cap);
}

float hpTriangleHit(float2 uv, float2 velocity, float dy, float h, float2 slope,
                    float lo, float hi, bool upper) {
    float denominator = dy - dot(velocity, slope);
    if (abs(denominator) < 1e-6) return 10.0;
    float d = (h + dot(uv, slope)) / denominator;
    float2 at = uv + velocity * d;
    float side = at.x + at.y - 1.0;
    bool inside = upper ? side >= -1e-5 : side <= 1e-5;
    return inside && d >= lo - 1e-5 && d <= hi + 1e-5 ? d : 10.0;
}

// 3D displaced water mesh intersection in HPWater mode (ambient swell + live Wave Equation height).
public float hpWaterMeshOffset(HpWaterConfig cfg, float2 flatDomain, float2 anchorXZ,
                               float3 ray, float distance, float t, float strength,
                               float previousTime, out float verticalMotion, float waveHeave = 1.0) {
    verticalMotion = 0.0;
    float heave = clamp(waveHeave, 0.0, 2.5);
    float dy = abs(ray.y);
    bool hasSim = cfg.waveCurrAddr != 0 && cfg.simParams.x > 0.0;
    if (heave <= 0.001 || (strength <= 0.0 && !hasSim) || dy < 0.015 || distance < 0.25) return 0.0;
    float maxH = lerp(0.161, 0.356, saturate((heave - 1.0) / 1.5));
    float maxBound = lerp(0.85, 1.45, saturate((heave - 1.0) / 1.5));
    float bound = min(maxBound, min(distance * 0.45, maxH / dy));
    float scale = min(1.0, bound * dy / maxH) * smoothstep(0.015, 0.07, dy);
    float2 velocity = 2.0 * ray.xz;
    float2 stepDir = float2(velocity.x < 0.0 ? -1.0 : 1.0, velocity.y < 0.0 ? -1.0 : 1.0);
    float2 inv = 1.0 / max(abs(velocity), float2(1e-7));
    float2 start = 2.0 * flatDomain - velocity * bound;
    float2 cell = floor(start);
    float2 edge = (0.5 + 0.5 * stepDir - frac(start)) * stepDir * inv - bound;
    float lo = -bound;
    int maxSteps = heave > 1.05 ? 10 : 7;
    [loop] for (int i = 0; i < maxSteps; ++i) {
        float hi = min(bound, min(edge.x, edge.y));
        float2 q = cell * 0.5;
        float2 qr = q - anchorXZ;
        float a = scale * hpWaterVertexHeight(cfg, q,                   qr,                   t, strength, false, heave);
        float b = scale * hpWaterVertexHeight(cfg, q + float2(0.5, 0),  qr + float2(0.5, 0),  t, strength, false, heave);
        float c = scale * hpWaterVertexHeight(cfg, q + float2(0, 0.5),  qr + float2(0, 0.5),  t, strength, false, heave);
        float d = scale * hpWaterVertexHeight(cfg, q + float2(0.5,0.5), qr + float2(0.5,0.5), t, strength, false, heave);
        float2 uv = 2.0 * flatDomain - cell;
        float front = hpTriangleHit(uv, velocity, ray.y, a, float2(b - a, c - a), lo, hi, false);
        float back  = hpTriangleHit(uv, velocity, ray.y, b + c - d, float2(d - c, d - b), lo, hi, true);
        float hit = min(front, back);
        if (hit <= bound + 1e-5) {
            if (previousTime != t || hasSim) {
                bool upper = back < front;
                float2 xy = uv + velocity * hit;
                float2 weights = upper ? 1.0 - xy.yx : xy;
                float2 q0 = q + (upper ? float2(0.5, 0.5) : float2(0.0, 0.0));
                float h0 = hpWaterVertexHeight(cfg, q0,                  q0 - anchorXZ,        previousTime, strength, true, heave);
                float hx = hpWaterVertexHeight(cfg, q + float2(0.5, 0),  qr + float2(0.5, 0),  previousTime, strength, true, heave);
                float hz = hpWaterVertexHeight(cfg, q + float2(0, 0.5),  qr + float2(0, 0.5),  previousTime, strength, true, heave);
                float previous = h0 + dot(weights, float2(hx - h0, hz - h0));
                verticalMotion = ray.y * hit - scale * previous;
            }
            return hit;
        }
        if (hi >= bound) break;
        lo = hi;
        if (edge.x <= edge.y) { cell.x += stepDir.x; edge.x += inv.x; }
        else                  { cell.y += stepDir.y; edge.y += inv.y; }
    }
    return 0.0;
}

// ---- HPWater 2-Cascade RGB Photon Caustics Lookup with Depth/Scattering Mip Blur ----

float4 hpWaterSampleCascadeMip(ConstPtr<uint2> mipBuf, uint cascadeIdx, float2 uv, uint mip) {
    uint mipW = HPWATER_ATLAS_WIDTH >> mip;
    uint mipH = HPWATER_ATLAS_HEIGHT >> mip;
    uint halfW = mipW >> 1u;
    uint baseOffset = hpWaterMipOffset(mip);
    uint xMin = cascadeIdx * halfW;
    uint xMax = xMin + halfW - 1u;

    float2 tc = clamp(uv, float2(0.0), float2(1.0)) * float2(float(halfW), float(mipH)) - 0.5;
    int2 base = int2(floor(tc));
    float2 f = frac(tc);

    uint x0 = clamp(int(xMin) + base.x,     int(xMin), int(xMax));
    uint x1 = clamp(int(xMin) + base.x + 1, int(xMin), int(xMax));
    uint y0 = clamp(base.y,                 0,         int(mipH) - 1);
    uint y1 = clamp(base.y + 1,             0,         int(mipH) - 1);

    float4 s00 = hpWaterUnpackHalf4(mipBuf[baseOffset + y0 * mipW + x0]);
    float4 s10 = hpWaterUnpackHalf4(mipBuf[baseOffset + y0 * mipW + x1]);
    float4 s01 = hpWaterUnpackHalf4(mipBuf[baseOffset + y1 * mipW + x0]);
    float4 s11 = hpWaterUnpackHalf4(mipBuf[baseOffset + y1 * mipW + x1]);
    return lerp(lerp(s00, s10, f.x), lerp(s01, s11, f.x), f.y);
}

float4 hpWaterSampleCascadeTrilinear(ConstPtr<uint2> mipBuf, uint cascadeIdx, float2 uv, float mipLevel) {
    float m = clamp(mipLevel, 0.0, 3.0);
    uint lo = uint(floor(m));
    uint hi = min(lo + 1u, 3u);
    float fracM = m - float(lo);
    float4 cLo = hpWaterSampleCascadeMip(mipBuf, cascadeIdx, uv, lo);
    if (lo == hi || fracM <= 1e-4) return cLo;
    float4 cHi = hpWaterSampleCascadeMip(mipBuf, cascadeIdx, uv, hi);
    return lerp(cLo, cHi, fracM);
}

// Evaluate one cascade in either Physical RGB Mode or HPWater Fast Single-Channel Normal-Dispersion Mode.
float3 hpWaterEvalCascade(HpWaterConfig cfg, ConstPtr<uint2> mipBuf, uint cascadeIdx,
                          float2 uv, float depthMeters, float mipLevel) {
    bool physicalRgb = (cfg.meta.x & HPWATER_FLAG_PHYSICAL_RGB) != 0u;
    if (physicalRgb) {
        return hpWaterSampleCascadeTrilinear(mipBuf, cascadeIdx, uv, mipLevel).rgb;
    }
    // Fast Single-Channel Mode (adapted from HPWaterCausticSampleFunction.hlsl lines 35-82):
    // Compute chromatic UV offset from the water surface normal recorded at the photon column.
    float g = hpWaterSampleCascadeTrilinear(mipBuf, cascadeIdx, uv, mipLevel).g;
    float dispStrength = clamp(cfg.simParams.z, 0.0, 2.0);
    if (dispStrength <= 0.001 || cfg.causticAuxAddr == 0) {
        return float3(g, g, g);
    }
    uint xMin = cascadeIdx * HPWATER_CASCADE_RES;
    uint px = xMin + uint(clamp(uv.x * float(HPWATER_CASCADE_RES), 0.0, float(HPWATER_CASCADE_RES - 1u)));
    uint py = uint(clamp(uv.y * float(HPWATER_CASCADE_RES), 0.0, float(HPWATER_CASCADE_RES - 1u)));
    uint aux = ConstPtr<uint>(cfg.causticAuxAddr)[py * HPWATER_ATLAS_WIDTH + px];
    float2 grad = hpWaterUnpackAuxGrad(aux);
    float3 nw = normalize(float3(-grad.x, 1.0, -grad.y));
    float3 inc = -cfg.sunDir.xyz;
    const float etaBase = 1.0 / WATER_IOR;
    float dEta = 0.015 * dispStrength;
    float etaR = min(etaBase + dEta, 0.90);
    float3 rdR = refract(inc, nw, etaR) - refract(inc, float3(0.0, 1.0, 0.0), etaR);
    float3 rdG = refract(inc, nw, etaBase) - refract(inc, float3(0.0, 1.0, 0.0), etaBase);
    float effDispDepth = (depthMeters * 1.15) / (1.0 + depthMeters * 0.30) + 0.35 * min(depthMeters, 1.0);
    float3 deltaWorld = (rdR - rdG) * clamp(effDispDepth, 0.25, 3.6);
    float halfExtent = (cascadeIdx == 0u) ? cfg.sunRight.w : cfg.sunUp.w;
    float2 uvOffset = float2(dot(deltaWorld, cfg.sunRight.xyz), dot(deltaWorld, cfg.sunUp.xyz))
            / max(2.0 * halfExtent, 1.0);
    float r = hpWaterSampleCascadeTrilinear(mipBuf, cascadeIdx, uv - uvOffset, mipLevel).g;
    float b = hpWaterSampleCascadeTrilinear(mipBuf, cascadeIdx, uv + uvOffset, mipLevel).g;
    return float3(r, g, b);
}

// HPWater depth/scattering mipmap blur formula (HPWaterCommon.hlsl CalculateHPWaterMipLevel).
// Keeps shallow and mid-depth reefs (< 4.5 m) pin-sharp at Mip 0 so narrow lacy filaments stay
// razor-crisp, then softens gently in deep water (capped at 1.25) without turning into wide haze.
public float hpWaterCausticMipLevel(float depthMeters, float scatterDensity) {
    float effectiveDepth = max(depthMeters - 4.5, 0.0);
    float effectiveScale = 0.012 + clamp(scatterDensity, 0.0, 1.0) * 0.08;
    return clamp(log2(1.0 + effectiveDepth * effectiveScale), 0.0, 1.25);
}

// Lacy filament shaping curve: exact 1.0 identity on calm flat water (raw == 1.0), keeps dark
// cells clean and calm, suppresses wide low-contrast blob shoulders (1.0..1.25), and focuses
// narrow fold ridges into crisp, bright, sparkling sunlit filaments up to 6.8x.
float3 hpWaterShapeCaustic(float3 raw, float strengthScale) {
    float3 d = raw - float3(1.0, 1.0, 1.0);
    float3 pos = max(d, float3(0.0, 0.0, 0.0));
    float3 neg = min(d, float3(0.0, 0.0, 0.0));
    float3 lacy = float3(1.0, 1.0, 1.0) + neg * 0.82
            + pos * 0.14 + (pos * pos) * 1.65 + (pos * pos * pos) * 0.40;
    return clamp(float3(1.0, 1.0, 1.0) + (lacy - float3(1.0, 1.0, 1.0)) * strengthScale,
            float3(0.42, 0.42, 0.42), float3(6.8, 6.8, 6.8));
}

// Far-field analytical RGB caustic continuation beyond Cascade 1 using the exact same high-pass
// organic 3D Fourier caustic field and lacy filament shaping.
float3 hpWaterFarFieldCaustic(HpWaterConfig cfg, float3 receiverPos, float3 stableLightDir,
                              float depth, float waveStrength, float causticStrength, float waveDensity = 1.0) {
    float amp = clamp(waveStrength, 0.0, 2.0);
    if (amp <= 0.0) return float3(1.0, 1.0, 1.0);
    float invSy = 1.0 / max(stableLightDir.y, 0.14);
    float2 surfDomain = receiverPos.xz + stableLightDir.xz * (depth * invSy) + worldPush.waterAnchor.xy;
    float t = worldPush.waterParams.w;
    float eps = 0.10;
    float2 g0 = hpWaterCausticFourierSlope(surfDomain, t, 1u, waveDensity) * amp;
    float2 gx = hpWaterCausticFourierSlope(surfDomain + float2(eps, 0.0), t, 1u, waveDensity) * amp;
    float2 gz = hpWaterCausticFourierSlope(surfDomain + float2(0.0, eps), t, 1u, waveDensity) * amp;
    float divG = ((gx.x - g0.x) + (gz.y - g0.y)) / eps;
    float effDepth = (depth * 1.15) / (1.0 + depth * 0.30) + 0.35 * min(depth, 1.0);
    float disp = clamp(cfg.simParams.z, 0.0, 2.0);
    float2 dispShift = g0 * (0.015 * disp * min(effDepth, 3.2));
    float divR = divG;
    float divB = divG;
    if (disp > 0.01 && dot(dispShift, dispShift) > 1e-6) {
        float2 pR = surfDomain - dispShift;
        float2 gR0 = hpWaterCausticFourierSlope(pR, t, 1u, waveDensity) * amp;
        float2 gRx = hpWaterCausticFourierSlope(pR + float2(eps, 0.0), t, 1u, waveDensity) * amp;
        float2 gRz = hpWaterCausticFourierSlope(pR + float2(0.0, eps), t, 1u, waveDensity) * amp;
        divR = ((gRx.x - gR0.x) + (gRz.y - gR0.y)) / eps;

        float2 pB = surfDomain + dispShift;
        float2 gB0 = hpWaterCausticFourierSlope(pB, t, 1u, waveDensity) * amp;
        float2 gBx = hpWaterCausticFourierSlope(pB + float2(eps, 0.0), t, 1u, waveDensity) * amp;
        float2 gBz = hpWaterCausticFourierSlope(pB + float2(0.0, eps), t, 1u, waveDensity) * amp;
        divB = ((gBx.x - gB0.x) + (gBz.y - gB0.y)) / eps;
    }
    float focusScale = (1.0 - 1.0 / WATER_IOR) * effDepth * 1.15;
    float3 raw = 1.0 / clamp(1.0 + focusScale * float3(divR, divG, divB), float3(0.32), float3(2.8));
    float shallowBoost = lerp(1.00, 1.18, 1.0 - smoothstep(0.25, 4.5, depth));
    return hpWaterShapeCaustic(raw, shallowBoost * causticStrength);
}

// Full 2-cascade HD 1024x1024 HPWater RGB caustic sampling with depth-stabilized narrow lacy
// filaments, user-configurable fade distance, wide pure-C0 coverage, and far-field continuation.
public float3 hpWaterCausticLookup(HpWaterConfig cfg, float3 receiverPos, float3 stableLightDir,
                                   float depth, float waveStrength, float dayFactor,
                                   float waveDensity = 1.0) {
    float solarWeight = clamp(dayFactor, 0.0, 1.0);
    float causticStrength = clamp(cfg.simParams.y, 0.0, 2.0);
    bool hasPhotonMap = (cfg.meta.x & HPWATER_FLAG_CAUSTICS) != 0u && cfg.causticMipAddr != 0;
    bool hasFallback = (cfg.meta.x & HPWATER_FLAG_CAUSTICS_FALLBACK) != 0u;
    if ((!hasPhotonMap && !hasFallback) || solarWeight <= 0.0 || causticStrength <= 0.0) {
        return float3(1.0, 1.0, 1.0);
    }
    float fade = smoothstep(0.06, 0.18, stableLightDir.y);
    if (fade <= 0.0) return float3(1.0, 1.0, 1.0);

    float h = max(depth, 0.05);
    float fadeEnd = clamp(cfg.cascade1Center.w, 12.0, 96.0);
    float fadeStart = fadeEnd * 0.45;
    float deepFade = smoothstep(fadeStart, fadeEnd, h);
    float totalWeight = solarWeight * fade * (1.0 - deepFade);
    if (totalWeight <= 0.001) return float3(1.0, 1.0, 1.0);

    // Dry-scene / wake-up frame seamless analytic RGB fallback: preserves RGB caustics for unseen
    // diffuse indirect bounces and prevents any single-frame pop when turning rapidly onto water.
    if (!hasPhotonMap) {
        float3 farRgb = hpWaterFarFieldCaustic(cfg, receiverPos, stableLightDir, h,
                waveStrength, causticStrength, waveDensity);
        return lerp(float3(1.0, 1.0, 1.0), farRgb, totalWeight);
    }

    float mipLevel = hpWaterCausticMipLevel(h, cfg.cascade0Center.w);
    ConstPtr<uint2> mipBuf = ConstPtr<uint2>(cfg.causticMipAddr);

    // Project receiver into sun-aligned Cascade 0 (3.125 cm) and Cascade 1 (6.25 cm) UV spaces.
    float3 d0 = receiverPos - cfg.cascade0Center.xyz;
    float2 uv0 = float2(dot(d0, cfg.sunRight.xyz), dot(d0, cfg.sunUp.xyz)) / max(2.0 * cfg.sunRight.w, 1.0) + 0.5;
    float r0 = length(uv0 - 0.5);

    float3 d1 = receiverPos - cfg.cascade1Center.xyz;
    float2 uv1 = float2(dot(d1, cfg.sunRight.xyz), dot(d1, cfg.sunUp.xyz)) / max(2.0 * cfg.sunUp.w, 1.0) + 0.5;
    float r1 = length(uv1 - 0.5);

    float shallowBoost = lerp(1.00, 1.18, 1.0 - smoothstep(0.25, 4.5, h));
    float3 shaped = float3(1.0, 1.0, 1.0);
    if (r0 < 0.38) {
        float3 raw0 = hpWaterEvalCascade(cfg, mipBuf, 0u, uv0, h, mipLevel);
        shaped = hpWaterShapeCaustic(raw0, shallowBoost * causticStrength);
    } else if (r0 < 0.48 && r1 < 0.48) {
        float3 raw0 = hpWaterEvalCascade(cfg, mipBuf, 0u, uv0, h, mipLevel);
        float3 raw1 = hpWaterEvalCascade(cfg, mipBuf, 1u, uv1, h, max(mipLevel - 0.35, 0.0));
        float3 s0 = hpWaterShapeCaustic(raw0, shallowBoost * causticStrength);
        float3 s1 = hpWaterShapeCaustic(raw1, shallowBoost * 1.06 * causticStrength);
        shaped = lerp(s0, s1, smoothstep(0.38, 0.48, r0));
    } else if (r1 < 0.38) {
        float3 raw1 = hpWaterEvalCascade(cfg, mipBuf, 1u, uv1, h, max(mipLevel - 0.35, 0.0));
        shaped = hpWaterShapeCaustic(raw1, shallowBoost * 1.06 * causticStrength);
    } else if (r1 < 0.48) {
        float3 raw1 = hpWaterEvalCascade(cfg, mipBuf, 1u, uv1, h, max(mipLevel - 0.35, 0.0));
        float3 s1 = hpWaterShapeCaustic(raw1, shallowBoost * 1.06 * causticStrength);
        float3 farRgb = hpWaterFarFieldCaustic(cfg, receiverPos, stableLightDir, h, waveStrength, causticStrength, waveDensity);
        shaped = lerp(s1, farRgb, smoothstep(0.38, 0.48, r1));
    } else {
        shaped = hpWaterFarFieldCaustic(cfg, receiverPos, stableLightDir, h, waveStrength, causticStrength, waveDensity);
    }

    return lerp(float3(1.0, 1.0, 1.0), shaped, totalWeight);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float3 hpWaterCausticLookupAddr(uint64_t configAddr, float3 receiverPos, float3 stableLightDir,
                                       float depth, float waveStrength, float dayFactor,
                                       float waveDensity = 1.0) {
    return hpWaterCausticLookup(hpWaterLoadConfig(configAddr), receiverPos, stableLightDir,
            depth, waveStrength, dayFactor, waveDensity);
}

// ---- HPWater Subtle Rotated Organic Shoreline Contact Foam (zero axis-aligned grid artifacts) ----

float2 hpWaterGradHash(float2 p) {
    float3 p3 = frac(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    float a = frac((p3.x + p3.y) * p3.z) * 6.2831853;
    return float2(cos(a), sin(a));
}

// Smooth quintic 2D gradient noise (Perlin-style) on rotated lattices: eliminates boxy value-noise squares.
float hpWaterGradNoise(float2 p) {
    float2 i = floor(p);
    float2 f = frac(p);
    float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float n00 = dot(hpWaterGradHash(i + float2(0.0, 0.0)), f - float2(0.0, 0.0));
    float n10 = dot(hpWaterGradHash(i + float2(1.0, 0.0)), f - float2(1.0, 0.0));
    float n01 = dot(hpWaterGradHash(i + float2(0.0, 1.0)), f - float2(0.0, 1.0));
    float n11 = dot(hpWaterGradHash(i + float2(1.0, 1.0)), f - float2(1.0, 1.0));
    return 0.5 + 0.5 * lerp(lerp(n00, n10, u.x), lerp(n01, n11, u.x), u.y);
}

float2 hpWaterReadObsTexel(ConstPtr<uint> obsBuf, int x, int z) {
    int cx = clamp(x, 0, int(HPWATER_WAVE_RES) - 1);
    int cz = clamp(z, 0, int(HPWATER_WAVE_RES) - 1);
    float2 obs = unpackHalf2(obsBuf[uint(cz) * HPWATER_WAVE_RES + uint(cx)]);
    return isfinite(obs.x) && isfinite(obs.y) ? obs : float2(-32768.0, 16.0);
}

// Bilinear smooth shoreline distance (blocks) to nearest dry beach, dock post, pillar, or wall.
// Returns 16.0 whenever outside the tracked box or when the obstacle map holds no water (high-altitude flight).
public float hpWaterSampleShoreDist(uint64_t obstacleAddr, float4 simOrigin, float2 rebasedXZ) {
    if (obstacleAddr == 0) return 16.0;
    float2 uv = (rebasedXZ - simOrigin.xy) * simOrigin.w;
    if (uv.x <= 0.02 || uv.x >= 0.98 || uv.y <= 0.02 || uv.y >= 0.98) return 16.0;
    float2 tc = uv * float(HPWATER_WAVE_RES) - 0.5;
    int2 base = int2(floor(tc));
    float2 f = frac(tc);
    ConstPtr<uint> obsBuf = ConstPtr<uint>(obstacleAddr);
    float2 o00 = hpWaterReadObsTexel(obsBuf, base.x,     base.y);
    float2 o10 = hpWaterReadObsTexel(obsBuf, base.x + 1, base.y);
    float2 o01 = hpWaterReadObsTexel(obsBuf, base.x,     base.y + 1);
    float2 o11 = hpWaterReadObsTexel(obsBuf, base.x + 1, base.y + 1);
    // Guard against untracked high-altitude dry boxes (eliminates giant white 64x64 sky square).
    if (o00.x <= -1.0e4 && o10.x <= -1.0e4 && o01.x <= -1.0e4 && o11.x <= -1.0e4) return 16.0;
    float d00 = clamp(o00.y, 0.0, 16.0);
    float d10 = clamp(o10.y, 0.0, 16.0);
    float d01 = clamp(o01.y, 0.0, 16.0);
    float d11 = clamp(o11.y, 0.0, 16.0);
    return lerp(lerp(d00, d10, f.x), lerp(d01, d11, f.x), f.y);
}

// Subtle, organic, domain-warped contact foam strictly at real shoreline/obstacle waterlines & splashes.
// Controlled live by HPWater Shore Foam slider (cfg.simParams.w in [0..2], 0 = completely off).
public float hpWaterShoreFoam(HpWaterConfig cfg, float2 waterDomain, float2 rebasedXZ,
                              float waterDepth, float refractedDist, float waveStrength, float t) {
    float foamStrength = clamp(cfg.simParams.w, 0.0, 2.0);
    if (foamStrength <= 0.001) return 0.0;

    float shoreDist = hpWaterSampleShoreDist(cfg.obstacleAddr, cfg.simOrigin, rebasedXZ);
    float contactDist = min(shoreDist, refractedDist * 1.25);
    float simH = hpWaterSampleWaveHeight(cfg.waveCurrAddr, cfg.simOrigin, rebasedXZ, cfg.simParams.x);
    if (contactDist > 0.42 && abs(simH) < 0.018) return 0.0;

    // Two golden-angle rotated domain-warped gradient-noise octaves (zero grid/square pattern).
    const float2x2 rot1 = float2x2( 0.7986, -0.6018,  0.6018,  0.7986);
    const float2x2 rot2 = float2x2(-0.5446,  0.8387, -0.8387, -0.5446);
    float2 q0 = mul(rot1, waterDomain * 2.4) + float2(t * 0.14, -t * 0.10);
    float warp = (hpWaterGradNoise(q0) - 0.5) * 0.65;
    float n1 = hpWaterGradNoise(mul(rot2, waterDomain * 4.9 + float2(warp, -warp)) + float2(-t * 0.18, t * 0.15));
    float n2 = hpWaterGradNoise(mul(rot1, waterDomain * 9.3 + float2(-warp, warp)) + float2(t * 0.22, t * 0.12));
    float organic = n1 * 0.65 + n2 * 0.35;

    // Delicate waterline whisper (0.0 - 0.32 m) modulated by organic warp so Minecraft block steps soften naturally.
    float distortedDist = max(contactDist + (organic - 0.5) * 0.18, 0.0);
    float edgeBand = 1.0 - smoothstep(0.03, 0.32, distortedDist);
    float contactFoam = smoothstep(0.42, 0.78, organic + edgeBand * 0.34) * edgeBand * 0.36;

    // Brief subtle spray on strong live interactive splashes/wakes.
    float wakeFoam = smoothstep(0.020, 0.060, abs(simH)) * smoothstep(0.42, 0.80, organic) * 0.32;

    return saturate(max(contactFoam, wakeFoam) * foamStrength);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float hpWaterShoreFoamAddr(uint64_t configAddr, float2 waterDomain, float2 rebasedXZ,
                                  float waterDepth, float refractedDist, float waveStrength, float t) {
    return hpWaterShoreFoam(hpWaterLoadConfig(configAddr), waterDomain, rebasedXZ,
            waterDepth, refractedDist, waveStrength, t);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float hpWaterMeshOffsetAddr(uint64_t configAddr, float2 flatDomain, float2 anchorXZ,
                                   float3 ray, float distance, float t, float strength,
                                   float previousTime, out float verticalMotion, float waveHeave = 1.0) {
    return hpWaterMeshOffset(hpWaterLoadConfig(configAddr), flatDomain, anchorXZ,
            ray, distance, t, strength, previousTime, verticalMotion, waveHeave);
}

// ---- HPWater Rayleigh + Mie Volumetric Phase & Wave-Crest Backlit Subsurface Glow ----

// Adapted directly from HPWaterVolumetrics.hlsl CaculateScatterPhase (5% Rayleigh 1/lambda^4 + 95% Mie HG).
public float3 hpWaterScatterPhase(float cosTheta, float phaseG) {
    static const float3 betaRayleigh = float3(5.8e-6, 13.5e-6, 33.1e-6);
    float rayleighPhase = (1.0 + cosTheta * cosTheta) * (3.0 / (16.0 * PI));
    float3 rayleighScatter = betaRayleigh * (rayleighPhase * 1.0e6);
    float g2 = phaseG * phaseG;
    float denom = max(1.0 + g2 - 2.0 * phaseG * cosTheta, 1e-4);
    float mieScatter = (1.0 - g2) * rsqrt(denom) / denom;
    return rayleighScatter * 0.05 + float3(mieScatter, mieScatter, mieScatter) * 0.95;
}

// Adapted from HPWaterBSDFLibary.hlsl Part 2 & Part 3: thin-layer wave-crest SSS + backlit glow
// when viewing sun-lit raised crests at low-to-medium sun angles.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public float3 hpWaterWaveCrestGlow(float3 n, float3 viewDir, float3 lightDir, float3 lightRadiance,
                                   float crestHeight, float turquoiseFraction, float fogStrength, float dayFactor) {
    float daylight = clamp(dayFactor, 0.0, 1.0);
    if (daylight <= 0.0 || fogStrength <= 0.0 || lightDir.y <= 0.02) return float3(0.0);
    float crest = smoothstep(0.015, 0.11, crestHeight);
    if (crest <= 0.001) return float3(0.0);
    // Backlit transmission peaks when looking through a wave crest toward the sun.
    float backlitAlign = saturate(dot(viewDir, -lightDir));
    float backFace = saturate(-dot(n, lightDir) + 0.35);
    float g = 0.82;
    float denom = max(1.0 + g * g - 2.0 * g * backlitAlign, 1e-4);
    float phase = min((1.0 - g * g) * rsqrt(denom) / denom, 8.0);
    float3 waterTint = lerp(float3(0.04, 0.34, 0.46), float3(0.06, 0.56, 0.44), saturate(turquoiseFraction));
    float3 sunNorm = clamp(lightRadiance / 21.0, float3(0.0), float3(3.0));
    return sunNorm * waterTint * (crest * backFace * phase * 0.065 * daylight * clamp(fogStrength, 0.0, 2.0));
}
