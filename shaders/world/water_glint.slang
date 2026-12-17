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
