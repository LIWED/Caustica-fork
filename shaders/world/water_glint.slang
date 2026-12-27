// Camera-visible highlights from short ripples on the resolved reflection normal.
// The long waves already contribute through normal. Only wavelengths below
// the last 0.37 m component of the reflection spectrum are evaluated here.
module water_glint;

public float waterGlintResponse(float3 normal, float3 view, float3 light,
        float2 worldXZ, float waveTime, float strength, float footprint, float lightRadius) {
    if (strength <= 0.0 || view.y <= 0.0 || light.y <= 0.02) return 0.0;
    float3 halfDir = normalize(view + light);
    float alignment = dot(normal, halfDir);
    if (alignment < 0.90 || dot(normal, light) <= 0.0 || dot(normal, view) <= 0.0) return 0.0;

    // The same tilted patch that bends the reflection carries and bunches
    // the small ripples. Project the required specular normal into slope space.
    float2 baseSlope = normal.xz / max(normal.y, 0.5);
    float2 target = halfDir.xz / halfDir.y - baseSlope;
    float slope2 = dot(target, target);
    float crest = smoothstep(0.018, 0.105, length(baseSlope));
    float amplitude = sqrt(strength) * (0.53 + 0.68 * crest);
    float reach = 0.046 + 0.26 * amplitude;
    if (slope2 > reach * reach) return 0.0;

    // Frequencies in cycles per block, chosen to wrap over the 4096-block
    // water anchor. The phase speed follows gravity-wave dispersion and the
    // water clock. A projected pixel eventually covers many small ripples.
    const float2 frequency[6] = {
        float2(2.875, 0.875), float2(1.375, -3.25), float2(3.875, -1.625),
        float2(3.25, 3.875), float2(-1.875, 6.25), float2(7.625, -2.75)
    };
    const float energy[6] = {0.044, 0.042, 0.038, 0.035, 0.031, 0.025};
    const float offsets[6] = {0.31, 0.87, 0.13, 0.52, 0.68, 0.24};
    const float tau = 6.28318530718;
    // Bend each crest independently across its direction of travel. Keep
    // the wave displacement separate from large world coordinates so even
    // sub-pixel movement survives a terrain rebase.
    float2 displacement = -0.24 * baseSlope;
    float2 ripple = float2(0.0);
    float unresolved = 0.0;
    [unroll] for (int i = 0; i < 6; ++i) {
        float rate = length(frequency[i]);
        float resolved = 1.0 - smoothstep(0.18, 0.46, footprint * rate);
        float hz = round(3600.0 * 0.8 * sqrt(9.81 * rate / tau)) / 3600.0;
        float2 k = frequency[i];
        float2 bend = float2(-k.y, k.x) * (0.25 + 0.0625 * (i % 3));
        float bendHz = round(3600.0 * hz * (i % 2 == 0 ? 0.24 : -0.32)) / 3600.0;
        float crossPhase = tau * (frac(dot(worldXZ, bend)) + dot(displacement, bend)
                - frac(waveTime * bendHz) + offsets[5-i]);
        float phase = tau * (frac(dot(worldXZ, k)) + dot(displacement, k)
                - frac(waveTime * hz) + offsets[i]) + 2.8 * sin(crossPhase);
        // Differentiate the curved phase too, so facets fan out along a
        // crest instead of forming parallel bands with a wavy silhouette.
        float2 localK = k + 2.8 * cos(crossPhase) * bend;
        ripple += (localK / rate) * (energy[i] * resolved * cos(phase));
        // Transfer the missing slope variance into the specular lobe.
        unresolved += 0.25 * energy[i] * energy[i] * (1.0 - resolved * resolved);
    }

    float2 delta = target - amplitude * ripple;
    float baseVariance = 0.00023 + 0.125 * lightRadius * lightRadius;
    // The crest signal disappears as the pixel covers more wave groups.
    // Converge to the band-average variance, including in a local trough.
    float filteredPower = lerp(amplitude * amplitude, strength, smoothstep(0.06, 0.22, footprint));
    float variance = baseVariance + filteredPower * unresolved;
    float response = exp(-0.5 * dot(delta, delta) / variance) * (baseVariance / variance);
    float visibility = smoothstep(0.02, 0.11, light.y) * smoothstep(0.0, 0.16, view.y);
    return response * visibility * smoothstep(0.0, 0.32, strength);
}

// Fast 3-channel PCG hash for world-locked sparkling micro-glints.
uint3 glintPcg3(uint3 v) {
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return v;
}

float waterGlintCellLevel(float2 worldXZ, float2 baseSlope, float slopeMag,
                          float waveTime, float pixelFootprint, int levelIdx, float present) {
    if (present <= 1e-4) return 0.0;
    float cell = exp2(float(levelIdx));
    uint mask = (1u << uint(12 - levelIdx)) - 1u;

    // Gentle wave-riding drift in 4096-periodic domain so stars glide naturally with ripples
    // without snapping across terrain rebases.
    float2 drift = float2(0.18, 0.07) * sqrt(cell);
    float2 shift = drift * waveTime;
    float2 wBlock = floor(worldXZ);
    float2 sBlock = floor(shift);
    float2 qDom = frac((wBlock - sBlock) * (1.0 / 4096.0)) * 4096.0
            + ((worldXZ - wBlock) - (shift - sBlock));
    float2 gpos = qDom / cell;

    // 2x2 neighborhood around floor(gpos - 0.5) guarantees zero cell-edge clipping as long
    // as center in [0.18, 0.82] and rPx * aniso <= 0.65 * cell.
    int2 baseCell = int2(floor(gpos - 0.5));
    float2 localFrac = gpos - float2(baseCell);

    float2 tangent = slopeMag > 1e-4
            ? float2(-baseSlope.y, baseSlope.x) / slopeMag
            : float2(1.0, 0.0);
    float2 gradDir = float2(tangent.y, -tangent.x);
    float aniso = lerp(1.0, 1.85, smoothstep(0.014, 0.10, slopeMag));
    float rPx = clamp(pixelFootprint * 1.35, 0.0045, 0.28 * cell);
    float invR2 = 1.0 / max(rPx * rPx, 1e-8);

    float life = clamp(0.55 * sqrt(cell), 0.24, 1.15);
    float tNorm = waveTime / life;
    uint levelSeed = uint(levelIdx + 8) * 747796405u;

    float sum = 0.0;
    [unroll] for (int oz = 0; oz <= 1; ++oz) {
        [unroll] for (int ox = 0; ox <= 1; ++ox) {
            uint cx = uint(baseCell.x + ox) & mask;
            uint cz = uint(baseCell.y + oz) & mask;
            [unroll] for (int s = 0; s < 2; ++s) {
                float tPhase = tNorm + 0.5 * float(s);
                uint epoch = uint(floor(tPhase));
                float age = frac(tPhase);
                float env = smoothstep(0.0, 0.30, age) * smoothstep(1.0, 0.70, age);
                if (env <= 0.0) continue;

                uint3 hv = glintPcg3(uint3(cx, cz, (epoch * 2u + uint(s)) ^ levelSeed));
                float3 h = float3(hv >> 8u) * (1.0 / 16777216.0);
                if (h.x >= present) continue;

                float2 center = float2(0.18 + 0.64 * h.y, 0.18 + 0.64 * h.z);
                float2 dWorld = (float2(float(ox), float(oz)) + center - localFrac) * cell;
                float dt = dot(dWorld, tangent) / aniso;
                float dg = dot(dWorld, gradDir);
                float r2 = (dt * dt + dg * dg) * invR2;
                if (r2 >= 1.0) continue;

                float k = 1.0 - r2;
                k *= k;
                float u = h.x / max(present, 1e-5);
                // Long-tail intensity distribution: rare blazing star jewels + delicate background twinkles.
                float starPeak = rsqrt(lerp(0.0028, 1.0, u));
                sum += k * env * starPeak;
            }
        }
    }
    return sum;
}

// Two-layer physical water glitter built to pair cleanly with multi-scale HDR Bloom:
//  - Layer A: smooth patchy micro-capillary Beckmann crest sheen following the resolved 3D waves
//    (creamy sunlit specular ribbon by day, whisper-soft silvery liquid sheen at night).
//  - Layer B: sparse world-locked, wave-drifting, smoothly twinkling pinpoint HDR stars with
//    long-tail brightness and crest-tangent elongation (zero flat sticker-dot cluster).
public float waterSparkleResponse(float3 normal, float3 view, float3 light,
        float2 worldXZ, float waveTime, float waveStrength, float waveDensity,
        float rayConeWidth, float dayFactor) {
    if (view.y <= 0.0 || light.y <= 0.02) return 0.0;
    float3 halfDir = normalize(view + light);
    float ndh = dot(normal, halfDir);
    if (ndh < 0.76 || dot(normal, light) <= 0.0 || dot(normal, view) <= 0.0) return 0.0;

    float2 baseSlope = normal.xz / max(normal.y, 0.5);
    float slopeMag = length(baseSlope);
    // Keep completely flat water glint-free while letting interactive HPWater ripples & rain sparkle.
    float rippleGate = waveStrength > 0.0 ? 1.0 : smoothstep(0.003, 0.045, slopeMag);
    if (rippleGate <= 0.0) return 0.0;

    float effStrength = waveStrength > 0.0 ? clamp(waveStrength, 0.0, 2.0) : 0.45 * rippleGate;
    float strengthVis = smoothstep(0.0, 0.32, effStrength);
    float day = saturate(dayFactor);
    float tan2 = max(1.0 - ndh * ndh, 0.0) / max(ndh * ndh, 1e-4);
    float crest = smoothstep(0.012, 0.11, slopeMag);

    // 4096-block-periodic wind-gust patchiness breaks up uniform geometric discs into organic breeze lanes.
    const float tau = 6.28318530718;
    float2 gustK0 = float2(0.0625, 0.03125);
    float2 gustK1 = float2(-0.046875, 0.078125);
    float g0 = sin(tau * (frac(dot(worldXZ, gustK0)) - frac(waveTime * 0.012)) + 0.7);
    float g1 = sin(tau * (frac(dot(worldXZ, gustK1)) - frac(waveTime * 0.009)) + 2.3);
    float gust = saturate(0.5 + 0.30 * g0 + 0.25 * g1);

    // Layer A: smooth micro-capillary wave-crest specular sheen.
    float alpha2Lobe = lerp(0.00042, 0.00078, day) * (0.65 + 1.35 * gust);
    float lobe = exp(-clamp(tan2 / alpha2Lobe, 0.0, 30.0));
    float sheenCrest = lerp(0.55 + 0.65 * crest, 0.72 + 0.55 * crest, day);
    float sheenGain = lerp(0.00014, 0.0024, day);
    float sheenCap = lerp(0.14, 1.35, day);
    float sheen = min(lobe * (0.35 / max(alpha2Lobe, 1e-5)) * sheenGain * sheenCrest, sheenCap);

    // Layer B: sparse long-tail pinpoint stars across continuous power-of-2 LOD octaves.
    float alpha2Star = lerp(0.0052, 0.0072, day);
    float alignStar = exp(-clamp(tan2 / alpha2Star, 0.0, 30.0));
    float densScale = lerp(0.35, 1.55, saturate(clamp(waveDensity, 0.0, 2.0) * 0.5));
    float dens = lerp(0.080, 0.155, day) * (0.48 + 1.02 * crest) * (0.60 + 0.80 * gust) * densScale;
    float present = min(alignStar * dens, lerp(0.095, 0.155, day));

    float pixelFootprint = rayConeWidth / max(view.y, 0.18);
    float targetCell = clamp(pixelFootprint * 7.5, 0.0625, 16.0);
    float lv = log2(targetCell);
    int l0 = clamp(int(floor(lv)), -4, 4);
    float w1 = smoothstep(0.35, 0.65, frac(lv));
    float w0 = 1.0 - w1;

    float stars = 0.0;
    if (w0 > 0.001) {
        stars += w0 * waterGlintCellLevel(worldXZ, baseSlope, slopeMag, waveTime, pixelFootprint, l0, present);
    }
    if (w1 > 0.001) {
        stars += w1 * waterGlintCellLevel(worldXZ, baseSlope, slopeMag, waveTime, pixelFootprint, l0 + 1, present);
    }

    float visibility = smoothstep(0.02, 0.11, light.y) * smoothstep(0.0, 0.16, view.y);
    return (sheen + stars * lerp(0.62, 0.88, day)) * visibility * strengthVis;
}
