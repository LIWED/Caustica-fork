// Ray miss = sky. Per-frame sky data comes from the WorldPush BDA buffer addressed by the 8-byte push
// constant. The shader writes full sky radiance (Rayleigh/Mie/ozone atmosphere + transmittance-tinted
// sun/moon discs + soft horizon + starfield) into payload.albedo; raygen consumes that value for both
// accumulated radiance and bounce-0 denoiser guides.
//
// Celestial discs (sun/moon) are gated by a packed payload flag, which raygen sets per-ray from the path
// state: true on the primary ray and after every specular/dielectric bounce (so the sun/moon show up in
// water/glass/metal reflections + refractions), false after a diffuse vertex did sun/moon NEE (so the
// disc isn't double-counted against the direct light → fireflies). The atmosphere gradient + stars are
// added on every miss (any bounce): stars aren't a NEE light, so they never double-count.
import world_common;
import world_push;
import sky_atmosphere;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
[[vk::binding(4, 2)]] [format("rgba16f")] RWTexture2D<float4> cloudCamera;
#else
import cloud_volume;
#endif
import sunset_halo;
import twilight;

[[vk::push_constant]] WorldPushConstants pc;

// Vanilla celestials atlas (sun + moon-phase sprites), bound by RtComposite. Sampled with an explicit
// LOD (no derivatives in a miss shader). The phase tile supplies lunar relief inside the analytic disc.
[[vk::binding(10, 0)]] Sampler2D celestialsAtlas;
// Precomputed 256x96 Sky-View LUT (updated once per frame by sky_lut.comp when sunDir moves).
[[vk::binding(18, 0)]] Sampler2D skyViewLut;

static const float PI = SKY_PI;
float pow2(float x) { return x * x; }

// Near-white top-of-atmosphere disc radiances: the visible warm/red tint comes from multiplying by
// transmittanceToSpace(dir) at draw time — at noon the sun reads warm-white, at the horizon it reddens
// on exactly the sky's own sunset curve.
static const float3 SUN_DISC_RADIANCE  = float3(24.0, 23.0, 21.5);
static const float3 MOON_DISC_RADIANCE = float3(1.7, 1.85, 2.2) / 4.0; // lit-side moon (HDR, bright at night exposure)
// Vibrance applied to the atmosphere in-scatter only (not discs/stars/night ambient): luminance-
// preserving, so GI energy is unchanged.
static const float SKY_SATURATION = 1.2;
// Weather dims diffuse atmospheric skylight; cloud geometry shades the sun separately.
static const float WEATHER_RAIN_ATTENUATION = 0.72;
static const float WEATHER_THUNDER_ATTENUATION = 0.18;
static const float WEATHER_MIN_TRANSMITTANCE = 0.10;
// Visible angular radii are independent of the soft-shadow sampling cone.
static const float SUN_RADIUS = 0.041;
static const float MOON_RADIUS = 0.038;
static const float3 NIGHT_ZENITH  = float3(0.004, 0.008, 0.022) * (0.65 / 5.0);
static const float3 NIGHT_HORIZON = float3(0.015, 0.022, 0.045) * (0.65 / 5.0);



// Dave Hoskins' hash13 (https://www.shadertoy.com/view/4djSRW): well-distributed and pattern-free.
float hash13(float3 p3) {
    p3 = frac(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return frac((p3.x + p3.y) * p3.z);
}

// Rotate v about a unit axis by angle (Rodrigues). Used to wheel the starfield about the celestial pole.
float3 rotateAxis(float3 v, float3 axis, float ang) {
    float c = cos(ang), s = sin(ang);
    return v * c + cross(axis, v) * s + axis * dot(axis, v) * (1.0 - c);
}

// A stationary catalogue on the rotating sky. The cell sets the star's
// position, luminosity class, spectrum and independent scintillation phase.
static const float STAR_CELLS = 41.0;
float3 stars(float3 dir, float starBrightness, float VdotS, float4 celestial) {
    if (starBrightness <= 0.0 || dir.y <= 0.0) return float3(0.0);
    float3 sdir = rotateAxis(dir, normalize(celestial.xyz), -celestial.w);
    // Cube-map face + 2D gnomonic uv → uniform square cells, no pole/equator distortion.
    float3 a = abs(sdir);
    float2 uv;
    float face;
    if (a.x >= a.y && a.x >= a.z)      { uv = sdir.yz / a.x; face = sdir.x > 0.0 ? 0.0 : 1.0; }
    else if (a.y >= a.z)               { uv = sdir.xz / a.y; face = sdir.y > 0.0 ? 2.0 : 3.0; }
    else                               { uv = sdir.xy / a.z; face = sdir.z > 0.0 ? 4.0 : 5.0; }
    float2 g = uv * STAR_CELLS;
    float3 id = float3(floor(g), face);
    float band = dot(sdir, float3(0.48, 0.82, -0.31));
    if (hash13(id) > 0.065 + 0.09 * exp2(-14.0 * band * band)) return float3(0.0);
    float2 center = 0.22 + 0.56 * float2(hash13(id + 11.0), hash13(id + 23.0));
    float2 q = frac(g) - center;
    float r2 = dot(q, q);
    if (r2 > 0.045) return float3(0.0);
    float cls = hash13(id + 53.0);
    float bright = cls * cls * cls * cls;
    float size = 0.022 + 0.041 * bright;
    float core = exp2(-1.85 * r2 / (size * size));
    float halo = 0.07 * bright * exp2(-120.0 * r2);
    float spikes = smoothstep(0.76, 1.0, bright) * 0.22
            * exp2(-110.0 * r2 - 3600.0 * min(q.x*q.x, q.y*q.y));
    float speed = 2.0 + floor(hash13(id + 7.0) * 6.0);
    float clock = worldPush.waterParams.w * (2.0 * PI / 8.0);
    float phase = 2.0 * PI * hash13(id + 29.0);
    float blink = 0.65 * sin(clock * speed + phase) + 0.35 * sin(clock * (speed + 3.0) - phase);
    float flicker = 1.0 + worldPush.skyTuning.w * (0.13 + 0.19 * (1.0 - dir.y)) * blink;
    float3 color = lerp(float3(1.0, 0.77, 0.55), float3(0.63, 0.80, 1.0), hash13(id + 137.0));
    float fade = smoothstep(0.0, 0.22, dir.y) * (1.0 - smoothstep(0.987, 1.0, abs(VdotS)));
    return color * (core + halo + spikes) * (0.028 + 0.45 * bright) * flicker * fade * starBrightness;
}

// Sphere normals in a tangent frame provide a moving terminator independent
// of the square shape of the vanilla atlas sprites.
float3 moonDisc(float3 dir, float3 moon, float3 axis, float phaseIndex, float glow) {
    float chord2 = max(0.0, 2.0 * (1.0 - dot(dir, moon)));
    float phase = phaseIndex * (PI / 4.0);
    float fraction = 0.5 + 0.5 * cos(phase);
    float halo = glow * fraction * (0.064 * exp2(-190.0 * chord2) + 0.008 * exp2(-25.0 * chord2));
    float3 color = float3(0.55, 0.75, 1.0) * halo;
    if (chord2 > MOON_RADIUS * MOON_RADIUS * 1.08) return color;
    float3 right = normalize(cross(moon, axis));
    float2 xy = float2(dot(dir, right), dot(dir, cross(right, moon))) / MOON_RADIUS;
    float radius2 = dot(xy, xy);
    float z = sqrt(saturate(1.0 - radius2));
    float coverage = 1.0 - smoothstep(0.94, 1.05, radius2);
    float light = smoothstep(-0.035, 0.035, z * cos(phase) + xy.x * sin(phase));
    float2 uv = lerp(worldPush.moonUv.xy, worldPush.moonUv.zw, 0.5 + 0.225 * xy);
    float relief = dot(celestialsAtlas.SampleLevel(uv, 0.0).rgb, float3(0.21, 0.72, 0.07));
    return color + MOON_DISC_RADIANCE * coverage * (0.018 + light * (0.69 + 0.38 * relief) * (0.55 + 0.45 * z));
}

struct WeatherCloudResult {
    float transmittance;
    float3 radiance;
};

float cloudDirectTransmittance(float rain, float thunder) {
    return clamp(1.0 - rain * WEATHER_RAIN_ATTENUATION - thunder * WEATHER_THUNDER_ATTENUATION,
                 WEATHER_MIN_TRANSMITTANCE, 1.0);
}

float weatherSkyFactor(float4 weather) {
    float direct = cloudDirectTransmittance(weather.x, weather.y);
    // weather.z is ClientLevel's hide-aware lightning countdown normalized to 0..1. It may lift only
    // the atmosphere and cloud underside; stars, discs and CPU NEE retain the non-flash direct factor.
    float lightning = weather.y * smoothstep(0.78, 1.0, weather.z);
    return clamp(direct + lightning * (1.0 - direct) * 0.80,
                 WEATHER_MIN_TRANSMITTANCE, 1.0);
}

WeatherCloudResult weatherCloud(WorldPush worldPush, float3 rayOrigin, float3 dir, float weatherSky
#ifdef CAUSTICA_VOLUME_CLOUDS
        , bool directCamera, int2 cloudPix
#endif
        ) {
    WeatherCloudResult result;
    result.transmittance = 1.0;
    result.radiance = float3(0.0, 0.0, 0.0);
    if ((worldPush.flags & (1u << 9u)) != 0u) {
#ifdef CAUSTICA_VOLUME_CLOUDS
        if (directCamera) {
            float4 resolved = cloudCamera[cloudPix];
            if (resolved.a >= 0.0) {
                result.radiance = resolved.rgb;
                result.transmittance = resolved.a;
                return result;
            }
        }
        VolumeCloudResult volume = sampleCloudEnvironment(worldPush, rayOrigin, dir);
#else
        VolumeCloudResult volume = integrateVolumetricCloud(
                worldPush, rayOrigin, dir, CLOUD_FAR, weatherSky);
#endif
        result.transmittance = volume.transmittance;
        result.radiance = volume.radiance;
    }
    return result;
}

[shader("miss")]
void main(inout Payload payload) {
    if ((payload.flags & PAYLOAD_RAIN_QUERY) != 0u) return;
    float3 dir = normalize(WorldRayDirection());
    float day = worldPush.sunDir.w;
    float3 sd = worldPush.sunDir.xyz;
    float SdotU = sd.y;
    float VdotS = dot(dir, sd);
    float sunUp = smoothstep(-SUN_RADIUS, SUN_RADIUS, SdotU);
    float starBrightness = worldPush.lightRadiance.w;
    float weatherSky = weatherSkyFactor(worldPush.weather);
    float weatherDirect = 1.0;
    bool showCelestial = (payload.flags & PAYLOAD_SHOW_CELESTIAL) != 0u;

    // Physically-based in-scattering: blue zenith, bright/desaturated horizon, warm Mie halo + red
    // sunset all fall out of the Rayleigh/Mie/ozone march. At night the sun is below the horizon so the
    // light march is blocked → near-zero; a faint night ambient + the rotating starfield sit underneath.
    //
    // Soft horizon: below-horizon rays used to march into the planet-surface clip, drawing a hard fixed
    // line across the sky. Instead, march the ray flattened onto the horizon (same azimuth, y=0) so the
    // gradient continues seamlessly downward, with an exponential falloff so it settles into darkness
    // instead of a uniform bright band.
    float3 mdir = dir;
    float downFade = 1.0;
    if (dir.y < 0.0) {
        float2 flat2 = float2(dir.x, dir.z);
        float fl = length(flat2);
        mdir = fl > 1.0e-4 ? float3(flat2.x / fl, 0.0, flat2.y / fl) : float3(1.0, 0.0, 0.0);
        downFade = exp(dir.y * 3.0);
    }
    float3 col = skyViewLut.SampleLevel(skyLutDirToUv(mdir), 0.0).rgb;
    // Luminance-preserving vibrance on the in-scatter only (see SKY_SATURATION).
    float lum = dot(col, float3(0.2126, 0.7152, 0.0722));
    col = max(lerp(float3(lum, lum, lum), col, SKY_SATURATION), float3(0.0, 0.0, 0.0));
    // Shift clear daylight from cyan toward blue, preserving luminance.
    // Protect the solar aureole, horizon, overcast sky and night.
    float blue = worldPush.cloudLighting.w * smoothstep(0.02, 0.55, sd.y)
               * smoothstep(0.035, 0.40, dir.y) * (1.0 - smoothstep(0.68, 0.98, VdotS))
               * (1.0 - saturate(worldPush.weather.x + worldPush.weather.y));
    float3 tint = col * exp2(float3(-1.04, -0.18, 0.70) * blue);
    col = tint * (dot(col, float3(0.2126, 0.7152, 0.0722)) /
                  max(1e-8, dot(tint, float3(0.2126, 0.7152, 0.0722))));
    col = sunsetHaloTint(col, dir, sd, worldPush.fogFeatures.y);
    float up = clamp(dir.y, 0.0, 1.0);
    float3 nightAmbient = lerp(NIGHT_HORIZON, NIGHT_ZENITH, up);
    // Night fill is independent of the western afterglow.
    col *= downFade;
    col *= weatherSky;
    float sunDay = smoothstep(0.20,0.63,SdotU) * (1.0 - saturate(worldPush.weather.x + worldPush.weather.y));
    float3 starLight = float3(0.0);
    if (showCelestial && unpackHalf2(payload.rayCone).y < 0.008)
        starLight = stars(dir, starBrightness, VdotS, worldPush.celestial) * weatherDirect;

    float3 celestialRadiance = float3(0.0);
    if (showCelestial) {
        float r2 = max(0.0, 2.0 * (1.0 - VdotS)) / (SUN_RADIUS * SUN_RADIUS);
        if (r2 < 1.06 && sunUp > 0.0) {
            float limb = 0.48 + 0.52 * sqrt(saturate(1.0 - r2));
            celestialRadiance += SUN_DISC_RADIANCE * transmittanceToSpace(dir) * sunUp
                    * limb * (1.0 - smoothstep(0.95, 1.06, r2));
        }
        float3 moonDir = worldPush.moonDir.xyz;
        float moonUp = smoothstep(-0.065, 0.065, moonDir.y);
        if (moonUp > 0.0 && day < 1.0 && dot(dir, moonDir) > 0.78) {
            celestialRadiance += moonDisc(dir, moonDir, worldPush.celestial.xyz, worldPush.moonDir.w,
                    worldPush.skyTuning.z) * transmittanceToSpace(moonDir) * pow2(1.0 - day) * moonUp;
        }
    }

    WeatherCloudResult cloud = weatherCloud(worldPush, WorldRayOrigin(), dir, weatherSky
#ifdef CAUSTICA_VOLUME_CLOUDS
            , (payload.flags & PAYLOAD_CAMERA_CLOUD) != 0u
            , (payload.flags & PAYLOAD_CAMERA_CLOUD_PIX) != 0u
                    ? int2(payload.emissionSss & 0xffffu, payload.emissionSss >> 16u)
                    : int2(DispatchRaysIndex().xy)
#endif
            );
    // The HDR discs need a longer optical path through dense cloud than the diffuse sky. A single
    // transmittance still leaves the sun white after tone mapping when rain clouds cover its direction.
    float discTransmittance = cloud.transmittance * cloud.transmittance;
    discTransmittance *= discTransmittance;
    float2 twilight = twilightWeights(sd, worldPush.weather.x, worldPush.fogFeatures.y);
#ifdef CAUSTICA_VOLUME_CLOUDS
    // Cloud radiance already carries the exposure used on finite cloud segments.
    col = duskAmbient(col, twilight.y) * cloud.transmittance
        * eveningSkyTransmission(sd, worldPush.weather.x) + cloud.radiance;
#else
    col = duskAmbient(col * cloud.transmittance + cloud.radiance, twilight.y);
    col *= eveningSkyTransmission(sd, worldPush.weather.x);
#endif
    col += nightAmbient * ((1.0 - day) * downFade * weatherSky * cloud.transmittance);
    if (showCelestial && any(twilight > 0.0)) {
        float3 glow = twilightInscatter(dir, sd, twilight, cloud.transmittance, worldPush.airTuning.w);
        // Keep a trace of skylight on the low cloud ceiling. Only the
        // visible sky and reflections receive this extra in-scattering.
        float air = exp2(-6.0 * pow2(dir.y - 0.14));
        float late = 1.0 - smoothstep(-0.10, 0.025, sd.y);
        float tint = saturate(twilight.y) * air;
        float low = exp2(-26.0 * dir.y * dir.y);
        float coolLoss = saturate(twilight.y) * smoothstep(-0.13, -0.042, sd.y)
                       * (1.0 - smoothstep(-0.035, 0.027, sd.y));
        col *= exp2(-coolLoss * low * float3(0.60, 1.52, 3.7));
        col *= lerp(float3(1), lerp(float3(1.0, 0.88, 0.73), float3(1.0, 0.54, 0.57), late), tint);
        col += glow * downFade;
    }
    // Directional daylight contrast. Reduce diffuse sky fill alone, keeping
    // visible sky, moon, sunset and emissive lamps on their own paths.
    if (!showCelestial) col *= 1.0 - 0.26 * saturate(sunDay * worldPush.daylight.x);
    if (showCelestial && sunDay > 0.0 && VdotS > 0.90) {
        float d2 = max(0.0,2.0*(1.0-VdotS));
        float glow = 17.0*exp2(-d2*305.0) + 2.65*exp2(-d2*53.0);
        float visibility = cloud.transmittance * cloud.transmittance;
        float strength = sunDay * worldPush.daylight.y * smoothstep(.90,.98,VdotS);
        col += float3(1.0,.965,.875) * (glow * strength * visibility);
        celestialRadiance *= 1.0 + 5.5 * strength;
    }
    if (worldPush.cloudClimate.w > 0.0)
        col += float3(.39,.48,.64) * worldPush.cloudClimate.w * cloud.transmittance * downFade;
    col += starLight * cloud.transmittance + celestialRadiance * discTransmittance;
    if (!showCelestial) col *= worldPush.lightingScale.x;

    // albedo is a half3 lane, so the sky's HDR radiance is clamped to half's finite range rather than
    // allowed to round up to +inf and propagate as NaN through the path throughput.
    payload.albedo = half3(clamp(col, float3(0.0, 0.0, 0.0), float3(HALF_MAX, HALF_MAX, HALF_MAX)));
    payload.hitT = -1.0;
    payload.normal = half3(0.0h, 0.0h, 0.0h);
    payload.motionPrev = half3(0.0h, 0.0h, 0.0h);
    payload.f0 = half3(0.0h, 0.0h, 0.0h);
    payload.flags = 0u;
    payload.roughMetal = packHalf2(float2(1.0, 0.0));
    payload.emissionSss = packHalf2(float2(0.0, 0.0));
    payload.iorTransmission = packHalf2(float2(1.0, 0.0));
    payload.rayCone = 0u;
}
