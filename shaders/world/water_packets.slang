// Extra slope bands for visible water. The low-pass transmission and
// caustic fields keep their own footprints and slope limits.
module water_packets;

// Each pair travels at its own deep-water phase velocity. Binary fractions
// in cycles/block make the additional bands periodic over the water anchor.
public float2 waterPacketSlope(float2 p, float t, float footprint, float2 base) {
    const float tau = 6.28318530718;
    const float2 carrier[5] = {
        float2(0.04296875, 0.015625), float2(0.0859375, 0.1015625),
        float2(0.3671875, -0.046875), float2(0.8359375, 0.75), float2(3.0625, 0.3125)
    };
    const float2 crossing[5] = {
        float2(0.03125, -0.046875), float2(0.1640625, 0.0234375),
        float2(0.1796875, 0.40625), float2(1.1875, -0.625), float2(-0.8125, 3.375)
    };
    const float slope[5] = {0.014, 0.021, 0.026, 0.029, 0.022};
    const float offset[5] = {0.08, 0.52, 0.73, 0.25, 0.96};

    // Slow gusts move obliquely across the swell. Short ripples respond
    // more strongly than long waves, leaving calmer water between groups.
    float a = frac(dot(p, float2(0.0625,0.03125))) - frac(t * (217.0 / 3600.0));
    float b = frac(dot(p, float2(-0.0390625,0.1171875))) - frac(t * (153.0 / 3600.0));
    float gust = smoothstep(-0.8, 0.8, 0.62 * sin(tau * a) + 0.38 * sin(tau * b));
    float2 g = base;
    float compression = 0.0;
    float2 drift = float2(0.0);
    [unroll] for (int i = 0; i < 5; ++i) {
        float2 k = carrier[i], m = crossing[i];
        float2 rate = float2(length(k), length(m));
        float2 lod = 1.0 - smoothstep(0.12, 0.38, max(0.0, footprint) * rate);
        float2 hz = round(3600.0 * 0.8 * sqrt((9.81 / tau) * rate)) / 3600.0;
        float2 phase = frac(float2(dot(p,k), dot(p,m))) - frac(t * hz)
                + float2(offset[i], offset[4-i]) + float2(dot(drift,k),dot(drift,m));
        // Finite, bending fronts keep two crossing wave trains from
        // intersecting on a regular lattice. The transverse phase and its
        // spatial derivative must rotate the slope together.
        float2 sideK = float2(-k.y, k.x) * 0.25;
        float2 sideM = float2(m.y, -m.x) * 0.375;
        float2 turnHz = round(3600.0 * hz * float2(0.23, -0.31)) / 3600.0;
        float2 turn = frac(float2(dot(p,sideK), dot(p,sideM))) - frac(t * turnHz)
                + float2(offset[4-i],offset[i]) + drift.yx * rate * 0.3;
        float2 bend, bendCos;
        sincos(tau * turn, bend, bendCos);
        float2 curve = float2(2.75, 2.10);
        phase += curve * bend / tau;
        float2 localK = k + sideK * (curve.x * bendCos.x);
        float2 localM = m + sideM * (curve.y * bendCos.y);
        float2 height, derivative;
        sincos(tau * phase, height, derivative);
        float wind = lerp(0.93 + 0.14 * gust, 0.30 + 1.15 * gust, float(i) * 0.25);
        float2 amp = slope[i] * wind * lod * float2(0.94, 0.49) * (1.0 + 0.28 * bend.yx);
        float2 d = amp * derivative / rate;
        g += localK * d.x + localM * d.y;
        // Horizontal displacement transports fine waves with their parent
        // swell. Compress the crest and stretch the trough, with a positive
        // Jacobian even when several groups happen to line up.
        drift += 0.65 / tau * (localK * (d.x / rate.x) + localM * (d.y / rate.y));
        compression += dot(amp, height);
    }
    return g / clamp(1.0 - 4.0 * compression, 0.52, 1.55);
}
