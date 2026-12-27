// Shared physically-based Nishita/O'Neil single-scattering atmosphere (Rayleigh + Mie + ozone)
// and 2D Sky-View LUT coordinate mapping.
//
// Used by sky_lut.comp.slang (once per frame when sunDir changes, ~0.015 ms) to bake the upper
// hemisphere atmosphere(mdir, sunDir) into a 256x96 RGBA16F texture, and by world.rmiss.slang
// for O(1) bilinear lookup instead of running the 16x8 nested exp() raymarch per miss ray.
module sky_atmosphere;

public static const uint  SKY_LUT_WIDTH  = 256u;
public static const uint  SKY_LUT_HEIGHT = 96u;
public static const float SKY_PI         = 3.14159265359;

public static const float  PLANET_R      = 6371000.0;
public static const float  ATMOS_R       = 6471000.0;        // 100 km shell
public static const float3 RAY_BETA      = float3(5.5e-6, 13.0e-6, 22.4e-6); // Rayleigh scattering at sea level
public static const float  MIE_BETA      = 21.0e-6;          // Mie scattering at sea level
public static const float  RAY_SCALE_H   = 8000.0;           // Rayleigh density scale height
public static const float  MIE_SCALE_H   = 1200.0;           // Mie density scale height
public static const float  MIE_G         = 0.758;            // Mie anisotropy (forward-scattering)
public static const float3 OZONE_BETA    = float3(0.650e-6, 1.881e-6, 0.085e-6);
public static const float  OZONE_CENTER_H = 25000.0;
public static const float  OZONE_WIDTH_H  = 15000.0;
public static const float  SUN_INTENSITY  = 22.0;
public static const int    ATMOS_PRIMARY_STEPS = 16;
public static const int    ATMOS_LIGHT_STEPS   = 8;

public float ozoneDensity(float h) {
    return max(0.0, 1.0 - abs(h - OZONE_CENTER_H) / OZONE_WIDTH_H);
}

// Smaller root of ray vs sphere of radius r centred at origin (no-hit handled by x > y).
public float2 raySphere(float3 o, float3 d, float r) {
    float b = dot(o, d);
    float c = dot(o, o) - r * r;
    float disc = b * b - c;
    if (disc < 0.0) return float2(1.0e9, -1.0e9);
    disc = sqrt(disc);
    return float2(-b - disc, -b + disc);
}

// Sunlit aerosol above the lower atmosphere persists through earth shadow.
float twilightAerosol(float height) {
    float z = (height - 20000.0) / 4400.0;
    return exp2(-z * z);
}

public float3 atmosphere(float3 dir, float3 sunDir) {
    float3 orig = float3(0.0, PLANET_R + 2000.0, 0.0);
    float2 t = raySphere(orig, dir, ATMOS_R);
    if (t.x > t.y) return float3(0.0, 0.0, 0.0);      // ray misses the atmosphere entirely
    float tStart = max(t.x, 0.0);
    float tEnd = t.y;
    float2 tGround = raySphere(orig, dir, PLANET_R);
    if (tGround.x > 0.0) tEnd = min(tEnd, tGround.x); // clip the march at the planet surface
    // Quadratic spacing resolves near-camera haze at low elevations.
    // Morph back to the daytime quadrature to avoid a step-count pop.
    float grazing = 1.0 - smoothstep(0.17, 0.35, abs(sunDir.y));
    float segments = float(ATMOS_PRIMARY_STEPS) * (1.0 + 2.0 * grazing);
    int steps = int(ceil(segments));

    float mu = dot(dir, sunDir);
    float phaseR = 3.0 / (16.0 * SKY_PI) * (1.0 + mu * mu);
    float g = MIE_G;
    float phaseM = 3.0 / (8.0 * SKY_PI) * ((1.0 - g * g) * (1.0 + mu * mu))
                 / ((2.0 + g * g) * pow(max(1.0 + g * g - 2.0 * g * mu, 0.0), 1.5));

    float3 sumR = float3(0.0, 0.0, 0.0), sumM = float3(0.0, 0.0, 0.0);
    float odR = 0.0, odM = 0.0, odO = 0.0;            // view-ray optical depth accumulators
    float tCur = tStart;
    [loop] for (int i = 0; i < steps; i++) {
        float u = min(1.0, float(i + 1) / segments);
        float tNext = lerp(tStart, tEnd, lerp(u, u*u, grazing));
        float segLen = tNext - tCur;
        float3 p = orig + dir * (tCur + segLen * 0.5);
        float h = length(p) - PLANET_R;
        float hr = exp(-h / RAY_SCALE_H) * segLen;
        float hm = exp(-h / MIE_SCALE_H) * segLen;
        hm += grazing * twilightAerosol(h) * (3.6e-7 / MIE_BETA) * segLen;
        odR += hr; odM += hm; odO += ozoneDensity(h) * segLen;

        // March toward the sun to accumulate the light-ray optical depth (transmittance to space).
        float2 tl = raySphere(p, sunDir, ATMOS_R);
        float segLenL = tl.y / float(ATMOS_LIGHT_STEPS);
        float tlCur = 0.0, odRL = 0.0, odML = 0.0, odOL = 0.0;
        // Continuous visibility across the planet shadow at each altitude.
        float radial = length(p);
        float horizonMu = -sqrt(saturate(1.0 - (PLANET_R/radial)*(PLANET_R/radial)));
        float visible = smoothstep(-0.006, 0.006, dot(p, sunDir)/radial - horizonMu);
        if (visible <= 0.0) { tCur = tNext; continue; }
        for (int j = 0; j < ATMOS_LIGHT_STEPS; j++) {
            float3 pl = p + sunDir * (tlCur + segLenL * 0.5);
            float hl = length(pl) - PLANET_R;
            hl = max(hl, 0.0);
            odRL += exp(-hl / RAY_SCALE_H) * segLenL;
            odML += (exp(-hl / MIE_SCALE_H) + grazing * twilightAerosol(hl) * (3.6e-7 / MIE_BETA)) * segLenL;
            odOL += ozoneDensity(hl) * segLenL;
            tlCur += segLenL;
        }
        {
            float3 tau = RAY_BETA * (odR + odRL) + MIE_BETA * 1.1 * (odM + odML)
                       + OZONE_BETA * (odO + odOL);
            float3 atten = visible * exp(-tau);
            sumR += hr * atten;
            sumM += hm * atten;
        }
        tCur = tNext;
    }
    return SUN_INTENSITY * (sumR * RAY_BETA * phaseR + sumM * MIE_BETA * phaseM);
}

// Extinction from the camera to space along `dir` (Rayleigh + Mie + ozone). Used only on direct
// sun/moon disc pixels so disc sunset reddening matches CPU NEE transmittance verbatim.
public float3 transmittanceToSpace(float3 dir) {
    float3 orig = float3(0.0, PLANET_R + 2000.0, 0.0);
    float2 t = raySphere(orig, dir, ATMOS_R);
    if (t.y <= 0.0) return float3(1.0, 1.0, 1.0);
    float segLen = t.y / float(ATMOS_LIGHT_STEPS);
    float odR = 0.0, odM = 0.0, odO = 0.0;
    for (int i = 0; i < ATMOS_LIGHT_STEPS; i++) {
        float3 p = orig + dir * (segLen * (float(i) + 0.5));
        float h = length(p) - PLANET_R;
        odR += exp(-h / RAY_SCALE_H) * segLen;
        odM += exp(-h / MIE_SCALE_H) * segLen;
        odO += ozoneDensity(h) * segLen;
    }
    return exp(-(RAY_BETA * odR + MIE_BETA * 1.1 * odM + OZONE_BETA * odO));
}

// Map upper-hemisphere unit direction (mdir.y >= 0) to Sky-View LUT UV.
// U wraps seamlessly via REPEAT across [-PI, PI]; V uses sqrt(mdir.y) non-linear elevation
// (dense horizon sampling for sunset bands) aligned to texel centers at y=0 (horizon) and y=H-1 (zenith).
public float2 skyLutDirToUv(float3 mdir) {
    float2 xz = mdir.xz;
    float u = (dot(xz, xz) > 1.0e-12) ? (atan2(xz.y, xz.x) * (0.5 / SKY_PI) + 0.5) : 0.5;
    float vParam = sqrt(clamp(mdir.y, 0.0, 1.0));
    float v = (vParam * float(SKY_LUT_HEIGHT - 1u) + 0.5) / float(SKY_LUT_HEIGHT);
    return float2(u, v);
}

// Inverse of skyLutDirToUv for texel index px in [0, SKY_LUT_WIDTH) x [0, SKY_LUT_HEIGHT).
public float3 skyLutTexelToDir(uint2 px) {
    float u = (float(px.x) + 0.5) / float(SKY_LUT_WIDTH);
    float phi = (u - 0.5) * (2.0 * SKY_PI);
    float vParam = float(px.y) / float(SKY_LUT_HEIGHT - 1u);
    float sinElev = vParam * vParam;
    float cosElev = sqrt(max(1.0 - sinElev * sinElev, 0.0));
    return float3(cos(phi) * cosElev, sinElev, sin(phi) * cosElev);
}
