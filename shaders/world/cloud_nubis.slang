// Original volumetric cloud implementation. Inspired by the public Nubis/ITRP
// organization (3D density, short light probes, secondary environment cache),
// with no copied shader code or noise assets. The planar module stays separate.
module cloud_nubis;
import world_common;
import cloud_nubis_math;
import twilight;

#ifndef CLOUD_DESCRIPTOR_SET
#define CLOUD_DESCRIPTOR_SET 2
#endif
[[vk::binding(0, CLOUD_DESCRIPTOR_SET)]] Sampler3D volumeCloudNoise;
[[vk::binding(1, CLOUD_DESCRIPTOR_SET)]] Sampler2D volumeCloudEnvironment;
[[vk::binding(8, CLOUD_DESCRIPTOR_SET)]] Sampler2D cloudWeatherMap;
[[vk::binding(10, CLOUD_DESCRIPTOR_SET)]] Sampler2D cloudShadowMap;

[[vk::binding(12, CLOUD_DESCRIPTOR_SET)]] Sampler3D cloudLightVolume;
[[vk::binding(14, CLOUD_DESCRIPTOR_SET)]] Sampler3D cloudDetailNoise;
[[vk::binding(15, CLOUD_DESCRIPTOR_SET)]] Sampler3D cloudTowerModel;
[[vk::binding(16, CLOUD_DESCRIPTOR_SET)]] Sampler3D cloudTowerClearance;
[[vk::binding(17, CLOUD_DESCRIPTOR_SET)]] Sampler2D cloudTypeProfiles;
[[vk::binding(18, CLOUD_DESCRIPTOR_SET)]] Sampler2D cloudOpeningMap;

public static const float CLOUD_FAR = 16384.0;
public struct VolumeCloudResult {
    public float transmittance;
    public float3 radiance;
    // Opacity-weighted camera distance and wind coordinate for reprojection.
    public float2 moments;
};

float cloudBase(WorldPush push, int layer) {
    return volumeCloudLayerBounds(push.weatherColor.w, layer, saturate(push.weather.x + push.cloudClimate.x), saturate(push.weather.y + push.cloudClimate.y)).x;
}
float cloudHeight(WorldPush push, int layer) {
    return volumeCloudLayerBounds(push.weatherColor.w, layer, saturate(push.weather.x + push.cloudClimate.x), saturate(push.weather.y + push.cloudClimate.y)).y;
}
float cloudExtinction(WorldPush push, int layer) {
    float strength = float((push.flags >> 24u) & 255u) * 0.01;
    // More geometric depth should not turn every clear-weather cloud black.
    return strength * (layer == 0 ? 0.030 : (layer == 1 ? 0.007 * push.cloudStyle.z : 0.0045 * push.cloudStyle.w));
}
// Keep the weather footprint independent of altitude, including for the
// local bounds used to decide whether a reflection may reuse the sky cache.
struct CloudColumn {
    float2 bounds;
    float2 xz;
    float coverage;
    float convection;
};

// A texel is fixed in the advected low-cloud field, not relative to the
// camera. Moving the window a texel preserves the overlapping samples.
public static const int WEATHER_SIZE = 512;
static const float WEATHER_STEP = 24.0;
static const uint CLOUD_STRATOCUMULUS = 1u << 21u;
static const uint CLOUD_UPPER = 1u << 22u;
static const uint CLOUD_LAYER_WEATHER = 1u << 23u;

float3 cloudWeatherResponse(WorldPush push) {
    float rain = saturate(push.weather.x + push.cloudClimate.x);
    float storm = saturate(push.weather.y + push.cloudClimate.y);
    if ((uint(push.cloudShadow.x) & CLOUD_LAYER_WEATHER) != 0u)
        return cloudDeckMoisture(rain, storm);
    float sharedRain = saturate(rain + 0.45 * storm);
    return float3(sharedRain, sharedRain, 0.0);
}

float2 lowCloudGridCenter(WorldPush push) {
    float2 camera = push.camOffset.xz + push.cloudAnchor.xy;
    float2 wind = cloudWind(cloudWindCoordinate(0)) * push.weather.w * push.cloudAnchor.w;
    return floor((camera + wind) / WEATHER_STEP);
}

// R: coverage, G: convection, B: local base, A: thickness. All elevations
// are fractions of the conservative low-cloud envelope, including in storms.
float4 lowCloudWeather(WorldPush push, float2 world) {
    float2 uv = float2(dot(world, float2(0.82, -0.57)), dot(world, float2(0.57, 0.82)));
    float4 lift = volumeCloudNoise.SampleLevel(float3(uv.x / 8280.0, 0.713, uv.y / 6320.0), 0.0);
    float2 bend = uv + (lift.ba - 0.5) * float2(1710.0, 1390.0);
    // Widen the moisture field without scaling the wind, gaps or erosion.
    bool groups = push.cloudTower.w > 0.5 && push.cloudShape.y != 1.0;
    float2 scale = groups ? float2(8000.0, 3800.0) : float2(5220.0, 2360.0);
    float4 band = volumeCloudNoise.SampleLevel(float3(bend.x / scale.x, 0.355, bend.y / scale.y), 0.0);
    float4 gap = volumeCloudNoise.SampleLevel(float3(bend.x / 1640.0, 0.124, bend.y / 1220.0), 0.0);
    float moist = smoothstep(0.35, 0.61, band.r);
    float front = groups ? lerp(gap.r, band.r, 0.62 + 0.19 * moist) : 0.68 * band.r + 0.32 * gap.r;
    float rain = cloudWeatherResponse(push).x;
    // Automatic, fair cumulus, stratocumulus, towering cumulus and stratus.
    // Evaluate the regional mix once per weather texel, including for shadows.
    int family = int(push.cloudShape.y);
    float liftSignal = 0.58 * gap.r + 0.42 * band.g;
    float active = smoothstep(0.39, 0.78, liftSignal + 0.06 * rain);
    // Keep the layer footprint fixed as the rain front fills existing cells.
    bool cellular = (uint(push.cloudShadow.x) & CLOUD_STRATOCUMULUS) != 0u && (family == 0 || family == 2);
    float formation = cellular ? smoothstep(0.39, 0.78, liftSignal) : active;
    float deck = 0.0;
    float convection = active;
    float coverage = push.cloudAnchor.z * 0.45 + (front - 0.5) * 1.45
                   + (gap.g - 0.54) * (groups ? 0.24 - 0.12 * moist : 0.20) + rain * 0.29;
    if (family == 1) {
        // Fair-weather cells form small detached domes with clear gaps.
        coverage += 0.63 * (gap.r - band.r) - 0.105;
        convection *= 0.44;
    } else if (family == 2) {
        deck = 0.72;
        convection *= 0.40;
    } else if (family == 3) {
        convection = smoothstep(0.10, 0.72, active + 0.12);
        coverage += 0.20 * (convection - 0.45);
    } else if (family == 4) {
        deck = 1.0;
        convection = 0.0;
    } else {
        // Some banks remain flat while neighbouring updrafts rise into towers.
        deck = 0.54 * smoothstep(0.34, 0.82, lift.g) * (1.0 - formation);
        convection *= 1.0 - deck;
    }
    coverage = saturate(lerp(coverage, 0.55 * push.cloudAnchor.z + 0.84 * (band.r - 0.43)
                             + rain * 0.25, deck)) * smoothstep(0.0, 0.45, push.cloudAnchor.z);
    convection = saturate(convection * push.cloudShape.z);
    float regional = lerp(0.5, lift.r, push.cloudStyle.y * (1.0 - 0.64 * deck));
    float2 bounds = volumeCloudColumn(float4(front, regional, gap.r, convection), 0, rain);
    if (family == 3) bounds.y = lerp(bounds.y, 0.975 - bounds.x, 0.72 * convection);
    bounds.y = lerp(bounds.y, (0.15 + 0.11 * band.r) * (0.98 - bounds.x), deck);
    // Compute broad cells once per weather texel, including the shadow path.
    // Break up the sheet at the seams, keeping the underside connected.
    if (cellular) {
        float mixSc = family == 2 ? 1.0 : smoothstep(0.04, 0.43, deck) * (1.0 - formation);
        float2 sc = bend / float2(2220.0, 1540.0) + 0.10 * (gap.ba - 0.5);
        float4 cell = volumeCloudNoise.SampleLevel(float3(sc.x, 0.43, sc.y), 0.0);
        float roll = smoothstep(0.30, 0.78, 0.78 * cell.g + 0.22 * cell.r);
        // The gaps fill in a wet deck and appear first as it dries.
        float contrast = (roll - 0.50) * mixSc * 0.95;
        // The offset vanishes at zero and full coverage. Wetting may fill a
        // gap but must never subtract coverage from the raised centre.
        contrast = max(contrast, 0.0) + min(contrast, 0.0) * (1.0 - 0.73 * rain);
        coverage += min(coverage, 1.0 - coverage) * contrast;
        bounds.x += mixSc * (cell.r - 0.5) * 0.026;
        float depth = (0.13 + 0.18 * roll + 0.075 * rain) * (0.98 - bounds.x);
        bounds.y = lerp(bounds.y, depth, mixSc * 0.84);
        bounds.y = min(bounds.y, 0.98 - bounds.x);
    }
    return float4(coverage, convection, bounds);
}

public float4 cloudWeatherTexel(WorldPush push, int2 pixel) {
    float2 grid = lowCloudGridCenter(push) + float2(pixel) + 0.5 - 0.5 * float(WEATHER_SIZE);
    return lowCloudWeather(push, grid * WEATHER_STEP);
}

float4 sampleLowWeather(WorldPush push, float2 world) {
    float2 offset = world / WEATHER_STEP - lowCloudGridCenter(push);
    float edge = max(abs(offset.x), abs(offset.y));
    float halfSize = 0.5 * float(WEATHER_SIZE);
    // Long sky rays, reflections and shadows may cross the weather window.
    // Switch to its procedural source before the sampler can wrap.
    if (edge >= halfSize - 1.0) return lowCloudWeather(push, world);
    float4 cached = cloudWeatherMap.SampleLevel(offset / float(WEATHER_SIZE) + 0.5, 0.0);
    if (edge <= halfSize - 16.0) return cached;
    return lerp(cached, lowCloudWeather(push, world), smoothstep(halfSize - 16.0, halfSize - 1.0, edge));
}

CloudColumn cloudColumn(WorldPush push, float3 p, int layer) {
    float2 wind = cloudWind(cloudWindCoordinate(layer));
    float2 world = p.xz + push.cloudAnchor.xy + wind * push.weather.w * push.cloudAnchor.w;
    CloudColumn col = {};
    if (layer == 0) {
        float4 weather = sampleLowWeather(push, world);
        col.coverage = weather.r;
        col.convection = weather.g;
        col.bounds = weather.ba;
        float2 q = float2(0.8 * world.x + 0.6 * world.y, 0.8 * world.y - 0.6 * world.x) / 1230.0;
        col.xz = q + (weather.gb - float2(0.5, 0.25)) * float2(0.031, 0.055);
        return col;
    }
    if (layer == 2) {
        // Broad, curling bands aligned with the high-altitude wind. The
        // transverse displacement changes slowly along each bundle.
        float2 uv = float2(dot(world, float2(0.834, 0.552)), dot(world, float2(-0.552, 0.834)));
        float4 band = volumeCloudNoise.SampleLevel(float3(uv.x / 5340.0, 0.81, uv.y / 2950.0), 0.0);
        col.bounds = volumeCloudColumn(band, layer);
        col.xz = uv / float2(2950.0, 1470.0) + (band.ba - 0.5) * float2(0.16, 0.21);
        col.xz.y += 0.09 * (band.r - 0.5);
        float wet = cloudWeatherResponse(push).z;
        col.coverage = smoothstep(0.12, 0.84, push.cloudAnchor.z) *
                       smoothstep(0.36, 0.78, band.r + 0.21 * (push.cloudAnchor.z - 0.75) + 0.15 * wet);
        if ((uint(push.cloudShadow.x) & CLOUD_UPPER) != 0u) {
            // Regional ice crystals gather into patches between long fall streaks.
            col.convection = smoothstep(0.34, 0.76, band.g + 0.14 * wet);
            col.xz += (band.rg - 0.5) * float2(0.08, 0.18);
        }
        return col;
    }
    // The middle deck moves independently across the openings.
    float2 q = float2(dot(world, float2(0.57, 0.82)), dot(world, float2(-0.82, 0.57))) / float2(1820.0, 1330.0);
    float4 weather = volumeCloudNoise.SampleLevel(float3(q.x * 0.317, 0.31, q.y * 0.317), 0.0);
    q += (weather.ba - 0.5) * 0.13;
    float4 cells = volumeCloudNoise.SampleLevel(float3(q.x, 0.61, q.y), 0.0);
    float cluster = 0.40 * weather.r + 0.25 * cells.r + 0.35 * cells.g;
    float rain = cloudWeatherResponse(push).y;
    float amount = push.cloudAnchor.z * 0.32;
    float lift = smoothstep(0.28, 0.74, 0.62 * weather.g + 0.38 * cells.r);
    col.coverage = saturate(amount + rain * 0.34 + (cluster - 0.51) * 1.55 + (lift - 0.5) * 0.13)
                 * smoothstep(0.0, 0.45, push.cloudAnchor.z);
    col.bounds = volumeCloudColumn(float4(0.0, 0.76 * weather.r + 0.24 * cells.b,
                                          cells.g, cells.r), layer);
    if ((uint(push.cloudShadow.x) & CLOUD_UPPER) != 0u) {
        // Curl the rows in the advected domain. No camera-relative phase.
        float2 rows = q * float2(1.34, 2.76) + 0.15 * (weather.ba - 0.5);
        float4 wave = volumeCloudNoise.SampleLevel(float3(rows.x, 0.69, rows.y), 0.0);
        float roll = smoothstep(0.30, 0.77, lerp(wave.g, wave.r, 0.32));
        col.convection = roll;
        col.coverage = saturate(col.coverage + (roll - 0.43) * (0.31 - 0.17 * rain)
                                * smoothstep(0.0, 0.45, push.cloudAnchor.z));
        col.bounds.y = min(col.bounds.y * (0.73 + 0.54 * roll), 0.97 - col.bounds.x);
        q += (wave.ba - 0.5) * 0.038;
    }
    col.xz = q;
    return col;
}

// Only the low deck is locally replaced. The model has empty guard texels
// on all six sides. A conservative whole-height bound also covers overhangs
// and forces the finite secondary march for origins inside the passage.
// One moving lattice and four immutable volumes. Only the cell containing p is evaluated.
// Its inset leaves a procedural border even at maximum jitter and scale.
// xy are centered model coordinates, z is the bottom and w the vertical scale.
// Library 0 keeps the previous model. Automatic keeps a navigable cumulus
// at the initial position and chooses a stable form for each other cell.
bool scheduledBanks(WorldPush push) {
    return (uint(push.cloudShadow.x) & 512u) != 0u;
}

// The weather lattice moves with the low deck. Its origin is independent of
// the player, including on re-entry and when the terrain origin moves.
float4 towerSpace(WorldPush push, float3 p, out int modelIndex, out float2 blend) {
    blend = float2(saturate(push.cloudTower.z), 0.0);
    uint choice = (uint(push.cloudShadow.x) >> 6u) & 7u;
    modelIndex = choice == 1u ? 2 : clamp(int(choice) - 1, 0, 3);
    float2 delta = p.xz - push.cloudTower.xy;
    if ((uint(push.cloudShadow.x) & 16u) == 0u)
        return float4(delta / 1280.0, 0.0, 1.0);
    bool scheduled = scheduledBanks(push);
    float2 wind = cloudWind(cloudWindCoordinate(0)) * push.weather.w * push.cloudAnchor.w;
    if (scheduled) delta = p.xz + push.cloudAnchor.xy + wind;
    int2 cell = int2(floor(delta / 3328.0 + 0.5));
    if (!scheduled && all(cell == 0)) return float4(delta / 1280.0, 0.0, 1.0);
    uint seed = uint(cell.x) * 0x68bc21ebu ^ uint(cell.y) * 0x02e5be93u;
    seed = (seed ^ (seed >> 16u)) * 0x7feb352du;
    seed = (seed ^ (seed >> 15u)) * 0x846ca68bu;
    seed ^= seed >> 16u;
    if ((seed & 7u) == 0u) return float4(2.0, 2.0, 0.0, 1.0);
    if (choice == 1u) modelIndex = 1 + int((seed >> 4u) % 3u);
    float2 jitter = float2((seed >> 3u) & 255u, (seed >> 11u) & 255u) - 127.5;
    float2 center = float2(cell) * 3328.0 + jitter * 5.0;
    delta -= center;
    if (scheduled) {
        // Cell centers remain attached to the advected weather field. Fade the
        // whole instance as one unit so shadows and reflections agree.
        float distanceXZ = length((push.camOffset.xz + push.cloudAnchor.xy + wind) - center);
        float reach = clamp(push.cloudShape.x, 512.0, CLOUD_FAR);
        blend.x *= 1.0 - smoothstep(0.40 * reach, 0.82 * reach, distanceXZ);
        if (blend.x <= 0.0 || dot(delta,delta) > 720.0*720.0) return float4(2,2,0,1);
        // Pick the fair-weather model from a stable regional sample. Avoid
        // thresholding the live rain field, which would pop the entire tower.
        float4 region = volumeCloudNoise.SampleLevel(float3(center.x/8100.0,0.355,center.y/5700.0),0.0);
        float lift = 0.58*region.r + 0.42*region.g;
        modelIndex = lift > 0.49 ? 2 : 1;
        float moisture = saturate(saturate(push.weather.x + push.cloudClimate.x) + 0.45 * saturate(push.weather.y + push.cloudClimate.y));
        float onset = lerp(0.68, 0.06, smoothstep(0.28,0.75,lift));
        blend.y = smoothstep(onset, onset + 0.45, moisture);
        blend.x *= smoothstep(0.06,0.46,region.r + 0.30*moisture);
        // Align the upwind flank with the prevailing wind, with a small
        // region-specific heading. The orthonormal rotation preserves bounds.
        float2 along = normalize(float2(0.72, -0.42 + 0.36*(region.b-0.5)));
        delta = float2(dot(delta,along), dot(delta,float2(-along.y,along.x)));
    }
    if (!scheduled && (seed & (1u << 19u)) != 0u) delta = delta.yx;
    if (!scheduled && (seed & (1u << 20u)) != 0u) delta.x = -delta.x;
    if ((seed & (1u << 21u)) != 0u) delta.y = -delta.y;
    float width = 0.76 + 0.025 * float((seed >> 22u) & 15u);
    float height = 0.70 + 0.04 * float((seed >> 26u) & 7u);
    float bottom = (1.0 - height) * (float(seed >> 29u) / 7.0);
    return float4(delta / (1280.0 * width), bottom, height);
}

// Coverage below 0.4 blends the procedural cloud back into the opening.
// The stored bound includes the entire trilinear filter footprint and all
// model boundaries. The shortest scale of any instance is 0.70.
float towerClearance(WorldPush push, float3 p) {
    int modelIndex;
    float2 blend;
    float4 space = towerSpace(push, p, modelIndex, blend);
    // Both procedural and interpolated clouds can fill a previously empty cell.
    if (blend.x < 1.0 || (blend.y > 0.0 && blend.y < 1.0)) return 0.0;
    if (blend.y >= 1.0) modelIndex = 3;
    float h = ((p.y - cloudBase(push, 0)) / cloudHeight(push, 0) - space.z) / space.w;
    float3 uv = float3(space.xy + 0.5, h);
    if (any(uv <= 0.0) || any(uv >= 1.0)) return 0.0;
    int3 block = int3(uv * float3(64,64,32));
    block.z += 32 * modelIndex;
    float radius = cloudTowerClearance.Load(int4(block,0)).r * 255.0;
    return radius * ((uint(push.cloudShadow.x) & 16u) != 0u ? 0.70 : 1.0);
}

float2 cloudColumnBounds(WorldPush push, float3 p, int layer) {
    int modelIndex;
    float2 blend;
    if (layer == 0 && push.cloudTower.z > 0.0 && all(abs(towerSpace(push, p, modelIndex, blend).xy) < 0.5))
        return float2(cloudBase(push, 0), cloudHeight(push, 0));
    float2 column = cloudColumn(push, p, layer).bounds;
    if (layer == 0 && push.cloudShape.w > 0.0) {
        float extension = min(column.x, 0.16);
        column += float2(-extension, extension);
    }
    float height = cloudHeight(push, layer);
    return float2(cloudBase(push, layer) + column.x * height, column.y * height);
}

// A density-depth proxy keeps the wispy octave at the thin outer rim.
// The two scales share the moving cloud domain; neither depends on screen UV.
float sculptCloudEdge(float3 uv, float4 mass, float depth, float rise, float height, float fine) {
    float core = smoothstep(0.06, 0.91, depth);
    float billow = smoothstep(0.15, 0.85, 0.54 * rise + 0.43 * height + 0.31 * core
                                      + 0.42 * (mass.r - 0.5));
    // Stretch the lower filaments along the shear. Tilt the upper lobes instead
    // of slicing each horizontal plane with the same pattern.
    float3 q = float3(uv.x + 0.36 * uv.y, uv.y - 0.19 * uv.z, uv.z + 0.23 * uv.x);
    // Do not scale coordinates by local cloud type: its derivative would
    // multiply the unbounded world position and create discontinuous streaks.
    q.x *= 0.83;
    float4 tile = cloudDetailNoise.SampleLevel(q * 5.71, 0.0);
    float crest = lerp(tile.r, tile.g, 0.16 + 0.46 * core);
    float veil = lerp(tile.b, tile.a, 0.66 - 0.48 * core);
    float structure = lerp(veil - 0.525, crest - 0.47, billow);
    if (fine > 0.0) {
        float3 tuft = q * 16.31 + 0.052 * (tile.brg - 0.5);
        float4 small = cloudDetailNoise.SampleLevel(tuft, 0.0);
        structure += (lerp(small.b - 0.53, small.r - 0.47, billow)
                    + 0.54 * lerp(small.a - 0.52, small.g - 0.48, billow))
                   * fine * (0.78 - 0.32 * core);
    }
    return saturate(0.44 - 2.12 * structure);
}

// A local cell coordinate works across an unbounded moving weather field.
// The radial proxy follows the same low-frequency seed at every height;
// the 3D field perturbs the outline without turning columns into cylinders.
float profiledLowCloud(WorldPush push, CloudColumn col, float h, float3 domain, float3 massDomain,
                       bool detail, float fineWeight, float detailWeight) {
    float4 cell = volumeCloudNoise.SampleLevel(float3(col.xz.x, 0.371, col.xz.y) * 1.39, 0.0);
    float2 bend = (cell.ba - 0.5) * (0.035 + 0.043 * h);
    float3 warped = massDomain + float3(bend.x, 0.0, bend.y);
    float4 mass = volumeCloudNoise.SampleLevel(warped * 2.17, 0.0);
    float radius = saturate(0.55 - 0.63 * (col.coverage - 0.46) - 0.91 * (cell.g - 0.53)
                          - 0.54 * (cell.r - 0.50) - 0.34 * (mass.g - 0.53));
    // HanPi's height/radius axes and Cu/Tcu/Cb ordering, using our own
    // profiles. Stay inside texel centres even with a repeating U sampler.
    float2 uv = (saturate(float2(h, radius)) * 127.0 + 0.5) / 128.0;
    float4 table = cloudTypeProfiles.SampleLevel(uv, 0.0);
    float rain = saturate(push.weather.x + push.cloudClimate.x);
    float thunder = saturate(push.weather.y + push.cloudClimate.y);
    float growth = smoothstep(0.16, 0.86, col.convection + 0.15 * rain);
    float storm = growth * smoothstep(0.36, 1.0, 0.52 * rain + 0.68 * thunder);
    float deck = push.cloudShape.y == 4.0 ? 1.0 : (push.cloudShape.y == 2.0 ? 0.58 : 0.0);
    float profile = lerp(lerp(table.r, table.g, growth), table.b, storm);
    profile = lerp(profile, volumeCloudProfile(h), deck);
    if (profile <= 0.0) return 0.0;

    // Connected bases, then clustered lobes. Keep a separate frequency for
    // shoulders so a large cell can carry several offset peaks.
    float crown = smoothstep(0.18, 0.75, h);
    float body = lerp(mass.r, mass.g, 0.39 + 0.24 * crown);
    if (h > 0.18) {
        float3 lobes = domain * 3.83 + 0.095 * (mass.brg - 0.5);
        float peak = volumeCloudNoise.SampleLevel(lobes + float3(0.21, 0.63, 0.12), 0.0).g;
        body += crown * ((peak - 0.52) * (0.36 + 0.30 * growth) + 0.047 * growth);
    }
    body = lerp(body, 0.56, lerp(0.42 * (1.0 - smoothstep(0.08, 0.36, h)), 0.80, deck));
    float score = body + 0.68 * col.coverage - 0.76 + 0.055 * col.convection
                - 0.17 * (1.0 - profile) - 0.053 * h * h;
    float base = smoothstep(0.012, 0.161, score) * profile;
    if (!detail || base <= 0.0 || base >= 0.98) return base;

    float2 curl = (mass.ba - 0.5) * lerp(0.062, 0.027, h);
    float3 edge = domain + float3(curl.x + bend.x, 0.0, curl.y + bend.y);
    float cut = (uint(push.cloudShadow.x) & 8u) != 0u
              ? sculptCloudEdge(edge, mass, base, growth, h, fineWeight)
              : 1.0 - volumeCloudNoise.SampleLevel(edge * 7.13, 0.0).g;
    // The table protects the foot of the bank and exposes the upper rim.
    float rim = 1.0 - smoothstep(0.38, 0.98, base);
    return max(0.0, base - cut * rim * profile * (0.32 + 0.52 * table.a) * detailWeight);
}

float proceduralDensity(WorldPush push, float3 p, int layer, bool detail, out float localHeight,
                        float fineWeight, float detailWeight) {
    localHeight = 0.0;
    float h = (p.y - cloudBase(push, layer)) / cloudHeight(push, layer);
    if (h <= 0.0 || h >= 1.0 || push.cloudAnchor.z <= 0.0) return 0.0;
    CloudColumn col = cloudColumn(push, p, layer);
    localHeight = (h - col.bounds.x) / col.bounds.y;
    // Short detached wisps just below a moist bank. Keep these inside the
    // low envelope and use the same wind, base and visibility on all paths.
    if (layer == 0 && h < col.bounds.x && push.cloudShape.w > 0.0) {
        float below = col.bounds.x - h;
        if (below >= 0.16 || col.coverage <= 0.10) return 0.0;
        float2 uv = col.xz * float2(2.9, 4.7) - float2(0.34, -0.12) * below * push.cloudStyle.x;
        float4 scraps = volumeCloudNoise.SampleLevel(float3(uv.x, h * 0.64, uv.y) + 0.23, 0.0);
        float strip = 1.0 - smoothstep(0.012, 0.070, abs(below - (0.04 + scraps.b * 0.07)));
        float patch = smoothstep(0.53, 0.79, 0.62 * scraps.r + 0.38 * scraps.g);
        localHeight = 0.42;
        return strip * patch * smoothstep(0.10, 0.48, col.coverage)
             * smoothstep(0.0, 0.04, h) * smoothstep(0.0, 0.025, below)
             * (1.0 - smoothstep(0.13, 0.16, below)) * push.cloudShape.w * 0.25;
    }
    float profile = volumeCloudProfile(localHeight);
    if (profile <= 0.0 || col.coverage <= 0.0) return 0.0;

    if (layer == 2) {
        if ((uint(push.cloudShadow.x) & CLOUD_UPPER) != 0u) {
            // Combine diffuse cirrus tails with higher cirrocumulus flecks.
            // Broad structure survives lower quality and distant detail fade.
            float drop = 1.0 - localHeight;
            float2 uv = col.xz + float2(0.125, 0.023 * drop) * drop * push.cloudStyle.x;
            float4 curl = volumeCloudNoise.SampleLevel(float3(uv.x, h * 0.11, uv.y), 0.0);
            float2 bend = uv + (curl.ba - 0.5) * float2(0.11, 0.074);
            float4 ice = volumeCloudNoise.SampleLevel(float3(bend.x * 2.65, 0.38, bend.y * 3.72), 0.0);
            float head = smoothstep(0.35, 0.78, lerp(ice.g, curl.g, 0.26));
            float veil = smoothstep(0.27, 0.74, curl.r + 0.36 * (ice.r - 0.5));
            float patch = col.convection * smoothstep(0.06, 0.61, localHeight);
            float baseIce = lerp(veil * (0.47 + 0.53 * localHeight), head, patch) * profile * col.coverage;
            if (!detail || baseIce <= 0.0) return baseIce;
            float2 strand = bend * float2(2.35, 8.20) + 0.10 * (ice.ba - 0.5);
            float4 fibre = volumeCloudNoise.SampleLevel(float3(strand.x, h * 0.17, strand.y), 0.0);
            float cut = smoothstep(0.24, 0.74, lerp(fibre.r, fibre.g, patch));
            return baseIce * lerp(1.0, 0.34 + 0.66 * cut, detailWeight);
        }
        // Falling ice shears away from the crest. The broad head and the
        // trailing fibres are sampled in the same bent volume.
        float tail = 1.0 - localHeight;
        float2 brush = col.xz + float2(0.034, 0.017 * tail) * tail * push.cloudStyle.x;
        float4 plume = volumeCloudNoise.SampleLevel(float3(brush.x, h * 0.076, brush.y), 0.0);
        float ice = smoothstep(0.28, 0.73, lerp(plume.r, plume.g, 0.24)) * col.coverage
                  * profile * (0.43 + 0.57 * localHeight);
        if (!detail || ice <= 0.0) return ice;
        float2 streak = brush * float2(3.9, 5.1) + (plume.ba - 0.5) * 0.22;
        float fibre = volumeCloudNoise.SampleLevel(float3(streak.x, h * 0.11, streak.y), 0.0).g;
        return ice * lerp(1.0, 0.59 + 0.41 * smoothstep(0.24, 0.78, fibre), detailWeight);
    }

    float2 shear = layer == 0 ? float2(0.041, -0.018) : float2(0.026, 0.014);
    float2 xz = col.xz + shear * h * (0.55 + h) * push.cloudStyle.x;
    float3 domain = float3(xz.x, h * (layer == 0 ? 0.27 : 0.095), xz.y);
    float3 massDomain = domain;
    if (layer == 0 && push.cloudTower.w > 0.5 && push.cloudShape.y != 1.0)
        massDomain.xz *= 0.68;
    if (layer == 0 && (uint(push.cloudShadow.x) & (1u << 20u)) != 0u)
        return profiledLowCloud(push, col, localHeight, domain, massDomain, detail, fineWeight, detailWeight);
    float4 mass = volumeCloudNoise.SampleLevel(massDomain * 2.17, 0.0);
    // Broad gradient noise connects smaller Worley lobes. Carve shoulders
    // progressively higher on the tower while preserving a broad, flat base.
    float body = lerp(mass.r, mass.g, layer == 0 ? 0.48 : 0.25);
    if (layer == 0) {
        // Tall cells keep a connected core and break into smaller lobes
        // toward the top. Short cells spread into a flatter, wind-swept bank.
        float rise = col.convection;
        float crown = rise * smoothstep(0.30, 0.85, localHeight);
        // Dense shoulders on rising columns, with separate smaller lobes
        // breaking up the top. Thin decks are much more continuous below.
        body += 0.087 * crown;
        body += rise * (0.055 - 0.09 * abs(localHeight - 0.56));
        if (localHeight > 0.34) {
            float turret = volumeCloudNoise.SampleLevel(domain * 3.83 + float3(0.21, 0.63, 0.12), 0.0).g;
            body += (turret - 0.52) * smoothstep(0.34, 0.75, localHeight) * (0.21 + 0.42 * rise);
        }
        // Retain a common base beneath neighbouring lobes, letting the
        // regional coverage carve holes all the way through the bank.
        float shelf = smoothstep(0.0, 0.24, localHeight)
                    * (1.0 - smoothstep(0.40, 0.85, localHeight));
        float deck = push.cloudShape.y == 4.0 ? 0.77 : (push.cloudShape.y == 2.0 ? 0.44 : 0.0);
        body = lerp(body, 0.56, lerp(0.35 * shelf, 0.90, deck));
    } else {
        float grain = volumeCloudNoise.SampleLevel(domain * float3(6.3, 3.1, 4.5), 0.0).g;
        body += (grain - 0.54) * 0.39;
        if ((uint(push.cloudShadow.x) & CLOUD_UPPER) != 0u) {
            float caps = smoothstep(0.12, 0.80, localHeight);
            body = lerp(body, 0.56, 0.34 * (1.0 - caps)) + (col.convection - 0.5) * caps * 0.13;
        }
    }
    float threshold = 0.76 - col.coverage * 0.68;
    threshold += (layer == 0 ? 0.15 : 0.05) * localHeight * localHeight;
    // Narrow the transition around the same half-density contour. Applying
    // contrast to the 3D field preserves parallax and avoids a screen halo.
    float shape = body - threshold;
    float base = (layer == 0 ? smoothstep(0.020, 0.166, shape)
                             : saturate(shape * 5.4)) * profile;
    if (base <= 0.0 || !detail) return base;

    // Curl bends the underside and wisps. Only remove density at the edge,
    // so the coarse path is an upper bound even when a light probe skips detail.
    float2 warp = (mass.ba - 0.5) * lerp(0.067, 0.032, localHeight);
    float3 edgeUv = domain + float3(warp.x, 0.0, warp.y);
    if ((uint(push.cloudShadow.x) & 8u) != 0u) {
        if (base >= 0.98) return base;
        float rise = layer == 0 ? col.convection : 0.36;
        float erosion = sculptCloudEdge(edgeUv, mass, base, rise, localHeight, fineWeight);
        float rim = 1.0 - smoothstep(0.40, 0.98, base);
        return max(0.0, base - erosion * rim * profile * (layer == 0 ? 0.63 : 0.32) * detailWeight);
    }
    float4 edge = volumeCloudNoise.SampleLevel(edgeUv * 7.13 + float3(0.27, 0.13, 0.53), 0.0);
    float erosion = saturate(1.40 - edge.g * 1.32 - edge.r * 0.50);
    // Small tufts on the visible rim only. Keep the average erosion similar
    // as the finest octave fades away, so the clouds do not grow with distance.
    if (fineWeight > 0.0 && base < 0.95) {
        // Limit domain folding. Strongly advecting this octave by both
        // coarser octaves turns fluffy edges into radial spikes below a cloud.
        float3 tuftUv = (domain + (edgeUv - domain) * 0.38) * 19.7
                      + float3(edge.b, edge.r, edge.a) * 0.085;
        float tuft = volumeCloudNoise.SampleLevel(tuftUv, 0.0).g;
        erosion = saturate(erosion + (0.54 - tuft) * 1.35 * fineWeight);
    }
    float rim = 1.0 - smoothstep(0.40, 0.98, base);
    return max(0.0, base - erosion * rim * profile * (layer == 0 ? 0.63 : 0.32) * detailWeight);
}

float cloudSourceDensity(WorldPush push, float3 p, int layer, bool detail, out float localHeight, out float towerShare,
                   float fineWeight = 0.0, float detailWeight = 1.0) {
    float weight = 0.0;
    float tower = 0.0;
    float towerHeight = 0.0;
    towerShare = 0.0;
    if (layer == 0 && push.cloudTower.z > 0.0 && push.cloudAnchor.z > 0.0) {
        int modelIndex;
        float2 blend;
        float4 space = towerSpace(push, p, modelIndex, blend);
        float2 local = space.xy;
        float h = ((p.y - cloudBase(push, 0)) / cloudHeight(push, 0) - space.z) / space.w;
        if (all(abs(local) < 0.5) && h > 0.0 && h < 1.0) {
            // Limit the filter footprint to this model's first and last texel centers.
            if (blend.y >= 1.0) modelIndex = 3;
            float atlasH = (float(modelIndex) + clamp(h, 0.5 / 64.0, 63.5 / 64.0)) * 0.25;
            float4 model = cloudTowerModel.SampleLevel(float3(local + 0.5, atlasH), 0.0);
            if (blend.y > 0.0 && blend.y < 1.0) {
                float stormH = (3.0 + clamp(h,0.5/64.0,63.5/64.0)) * 0.25;
                float4 storm = cloudTowerModel.SampleLevel(float3(local + 0.5, stormH),0.0);
                // Premultiply by replacement weight before mixing the two masks.
                float a = lerp(model.a,storm.a,blend.y);
                model.rgb = lerp(model.rgb*model.a,storm.rgb*storm.a,blend.y) / max(a,1e-6);
                model.a = a;
            }
            if (model.a > 0.0) {
                weight = model.a * blend.x * smoothstep(0.0, 0.40, push.cloudAnchor.z);
                float depth = model.r;
                if (detail && depth > 0.0 && depth < 0.99) {
                    float3 uv = float3(local.x, h * 0.33, local.y);
                    float4 crest = volumeCloudNoise.SampleLevel(uv * 2.7, 0.0);
                    uv.xz += (crest.ba - 0.5) * 0.038;
                    float cut = (uint(push.cloudShadow.x) & 8u) != 0u
                              ? sculptCloudEdge(uv, crest, depth, model.g, h, fineWeight)
                              : 1.0 - volumeCloudNoise.SampleLevel(uv * 7.13, 0.0).g;
                    depth = max(0.0, depth - cut * (1.0 - smoothstep(0.32, 0.99, depth)) * 0.62 * detailWeight);
                }
                tower = depth * model.b * saturate(push.cloudAnchor.z * 1.6);
                localHeight = h;
                if (weight >= 1.0) {
                    towerShare = 1.0;
                    return tower;
                }
                towerHeight = h;
            }
        }
    }
    float old = proceduralDensity(push, p, layer, detail, localHeight, fineWeight, detailWeight);
    if (weight <= 0.0) return old;
    float density = lerp(old, tower, weight);
    towerShare = tower * weight / max(1e-6, density);
    localHeight = lerp(localHeight, towerHeight, towerShare);
    return density;
}

float cloudDensityWithTower(WorldPush push, float3 p, int layer, bool detail, out float localHeight,
                            out float towerShare, float fineWeight, float detailWeight) {
    float density = cloudSourceDensity(push,p,layer,detail,localHeight,towerShare,fineWeight,detailWeight);
    float bias = cloudSoftnessBias(uint(push.cloudShadow.x));
    return cloudEdgeDensity(density, layer == 2 ? 0.42*bias : bias);
}

float cloudDensity(WorldPush push, float3 p, int layer, bool detail, out float localHeight,
                   float fineWeight = 0.0, float detailWeight = 1.0) {
    float unusedShare;
    return cloudDensityWithTower(push,p,layer,detail,localHeight,unusedShare,fineWeight,detailWeight);
}

float cloudDensity(WorldPush push, float3 p, int layer, bool detail) {
    float unusedHeight;
    return cloudDensity(push, p, layer, detail, unusedHeight);
}

float cloudHg(float mu, float g) {
    float d = max(1.0 + g * g - 2.0 * g * mu, 0.03);
    return (1.0 - g * g) / (d * sqrt(d));
}

bool useCloudPhi(WorldPush push, int layer) {
    return layer == 0 && push.cloudLowLight.w > 0.5 && (uint(push.cloudShadow.x) & (1u << 18u)) != 0u;
}

// Use the same advected coordinates and cache phase as cloudColumn.
// Only the procedural share has its top described by the weather map.
// Outside the cache retain optical-depth shading with a flat top proxy.
float2 lowCloudTopSlope(WorldPush push, float3 p, float towerShare) {
    float2 wind = cloudWind(cloudWindCoordinate(0)) * push.weather.w * push.cloudAnchor.w;
    float2 offset = (p.xz + push.cloudAnchor.xy + wind) / WEATHER_STEP - lowCloudGridCenter(push);
    float edge = max(abs(offset.x), abs(offset.y));
    float halfSize = 0.5 * float(WEATHER_SIZE);
    float weight = (1.0 - saturate(towerShare)) * (1.0 - smoothstep(halfSize - 18.0, halfSize - 3.0, edge));
    if (weight <= 0.0) return float2(0.0);
    float2 uv = offset / float(WEATHER_SIZE) + 0.5;
    float2 dx = float2(1.5 / float(WEATHER_SIZE), 0.0);
    // B + A = cloud top in normalized low-deck coordinates.
    float2 x = cloudWeatherMap.SampleLevel(uv + dx, 0.0).ba - cloudWeatherMap.SampleLevel(uv - dx, 0.0).ba;
    float2 z = cloudWeatherMap.SampleLevel(uv + dx.yx, 0.0).ba - cloudWeatherMap.SampleLevel(uv - dx.yx, 0.0).ba;
    return float2(x.x + x.y, z.x + z.y) * (weight * cloudHeight(push, 0) / (3.0 * WEATHER_STEP));
}

// Return total and near extinction plus a scalar diffuse source. Reuse the
// light samples: scattering builds up away from the boundary, while escape
// favours nearby deposits. This term carries no view phase.
float3 cloudLightDepth(WorldPush push, float3 p, int layer, int probes, float3 direction) {
    bool phi = useCloudPhi(push, layer);
    float deposit = 0.0;
    float opticalDepth = 0.0;
    float localDepth = 0.0;
    float previous = 0.0;
    for (int i = 0; i < probes; ++i) {
        // Integrate close to the visible lobe first. Widen the intervals
        // geometrically, sampling their interior rather than the far endpoint.
        float distance = (layer == 0 ? 12.0 : 8.0) * (exp2(float(i + 1)) - 1.0);
        float density = cloudDensity(push, p + direction * lerp(previous, distance, 0.55), layer, i < 2);
        float delta = density * cloudExtinction(push, layer) * (distance - previous);
        if (phi) {
            // Keep the shared density probe and direct shadow path unchanged.
            deposit += cloudPhiStep(opticalDepth, delta, density * cloudExtinction(push, layer),
                                    0.5 * (previous + distance));
        } else {
            float center = opticalDepth + 0.5 * delta;
            float distanceWeight = rcp(1.0 + (previous + distance) * 0.007);
            deposit += delta * distanceWeight * center / (0.26 + center) * rcp(1.0 + 0.16 * center);
        }
        opticalDepth += delta;
        if (i == 1) localDepth = opticalDepth;
        previous = distance;
        if (opticalDepth > 6.0) break;
    }
    return float3(opticalDepth, localDepth, deposit);
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float cloudSunTransmittanceSlow(WorldPush push, float3 worldPos, float3 direction) {
    int layers = clamp(int(push.cloudTuning.x), 1, 3);
    float depth = 0.0;
    for (int layer = 0; layer < layers; ++layer) {
        if (cloudExtinction(push, layer) <= 0.0) continue;
        float height = cloudHeight(push, layer);
        float enterT, exitT;
        if (!volumeCloudInterval(worldPos.y, direction.y, cloudBase(push, layer),
                                  height, CLOUD_FAR, enterT, exitT)) continue;
        // One sample suffices for the thin, weakly absorbing ice veil.
        int taps = layer == 2 ? 1 : 3;
        float span = min(exitT - enterT, height / 0.20);
        for (int i = 0; i < taps; ++i) {
            float t = enterT + (float(i) + 0.5) * (exitT - enterT) / float(taps);
            depth += cloudDensity(push, worldPos + direction * t, layer, false)
                   * cloudExtinction(push, layer) * span / float(taps);
        }
    }
    return exp(-depth);
}

// A moving window of parallel light lines, based at sea level. Snap the
// window in world space but keep all texture arithmetic local to the rebase.
// The canonical light direction is independent of the stochastic NEE sample.
public static const int CLOUD_SHADOW_SIZE = 256;
static const float SHADOW_STEP = 8.0;

float2 shadowCenter(WorldPush push) {
    float2 base = push.camOffset.xz + push.cloudAnchor.xy;
    return floor(base / SHADOW_STEP) * SHADOW_STEP - push.cloudAnchor.xy;
}

float2 shadowUv(WorldPush push, float3 p) {
    float t = (push.airVolume.z - p.y) / max(push.lightDir.y, 0.045);
    return 0.5 + (p.xz - shadowCenter(push) + t * push.lightDir.xz) /
                 (SHADOW_STEP * float(CLOUD_SHADOW_SIZE));
}

float shadowWeight(float2 uv, float elevation) {
    float2 edge = abs(uv - 0.5);
    return (1.0 - smoothstep(0.40, 0.49, max(edge.x, edge.y))) * smoothstep(0.045, 0.10, elevation);
}

// At a grazing angle an elevation step of 0.00025 can move the sample
// across an entire cloud. Integrate two neighbouring solar elevations and
// interpolate transmission, not density or ray positions. A fixed orbital
// tilt keeps z/y constant through both dawn and dusk. No frame history.
float shadowDirections(float3 light, out float3 a, out float3 b) {
    a = b = light;
    if (light.y >= 0.38) return 0.0;
    float zSlope = light.z / max(light.y, 0.045);
    float index = light.y * 64.0;
    float2 h = (floor(index) + float2(0, 1)) / 64.0;
    h = lerp(h, float2(light.y), smoothstep(0.24, 0.38, light.y));
    float2 x = sign(light.x) * sqrt(saturate(1.0 - h*h*(1.0 + zSlope*zSlope)));
    a = float3(x.x, h.x, zSlope*h.x);
    b = float3(x.y, h.y, zSlope*h.y);
    return smoothstep(0.0, 1.0, frac(index));
}

float4 shadowColumn(WorldPush push, float2 ground, float3 light) {
    float2 slope = light.xz / light.y;
    float3 trans = float3(1);
    int layers = clamp(int(push.cloudTuning.x), 1, 3);
    [loop] for (int layer = 0; layer < layers; layer++) {
        float extinction = cloudExtinction(push, layer);
        if (extinction <= 0.0) continue;
        int taps = layer == 0 ? 12 : (layer == 1 ? 5 : 2);
        float dy = cloudHeight(push, layer) / float(taps);
        float stepOD = dy * extinction / max(light.y, 0.20);
        float base = cloudBase(push, layer);
        float od = 0;
        [loop] for (int i = 0; i < taps; i++) {
            float y = base + (float(i) + 0.5) * dy;
            float2 xz = ground + (y - push.airVolume.z) * slope;
            od += cloudDensity(push, float3(xz.x, y, xz.y), layer, false) * stepOD;
            if (od > 7.0) break;
        }
        trans[layer] = exp(-od);
    }
    return float4(trans, trans.x * trans.y * trans.z);
}

public float4 cloudShadowTexel(WorldPush push, int2 pixel) {
    if (push.lightDir.y <= 0.045 || push.cloudAnchor.z <= 0.0 || (push.flags & (1u << 9u)) == 0u)
        return float4(1);
    float2 ground = shadowCenter(push) + (float2(pixel) + 0.5 - 0.5 * float(CLOUD_SHADOW_SIZE)) * SHADOW_STEP;
    float3 a, b;
    float blend = shadowDirections(push.lightDir.xyz, a, b);
    float4 t = shadowColumn(push, ground, a);
    if (blend > 0.0) t = lerp(t, shadowColumn(push, ground, b), blend);
    return t;
}

float shadowStrength(float transmission, float strength) {
    if (strength == 1.0) return transmission;
    if (strength <= 0.0) return 1.0;
    return pow(saturate(transmission), strength);
}

// Above the bottom of a slab, its cached full-column value would include
// density behind the receiver. Fade to the clipped integral before entry.
float receiverShadow(WorldPush push, float3 p, out float2 uv, out float weight) {
    uv = float2(0.5);
    weight = 0.0;
    if ((push.flags & (1u << 9u)) == 0u || push.lightDir.y <= 0.0 ||
        push.cloudAnchor.z <= 0.0 || push.cloudShadow.y <= 0.0) return 1.0;
    float transmission = 1.0;
    if ((uint(push.cloudShadow.x) & 1u) != 0u) {
        uv = shadowUv(push, p);
        weight = shadowWeight(uv, push.lightDir.y) *
                 smoothstep(0.0, 12.0, cloudBase(push, 0) - p.y);
        if (weight > 0.0) transmission = cloudShadowMap.SampleLevel(uv, 0.0).a;
    }
    float influence = smoothstep(0.045, 0.14, push.lightDir.y);
    if (influence <= 0.0) return 1.0;
    if (weight < 1.0) {
        float3 a, b;
        float blend = shadowDirections(push.lightDir.xyz, a, b);
        // Keep WorldPush read-only. Writing the light field would force a
        // private copy of the entire frame record on every active path.
        float local = cloudSunTransmittanceSlow(push, p, a);
        if (blend > 0.0)
            local = lerp(local, cloudSunTransmittanceSlow(push, p, b), blend);
        transmission = lerp(local, transmission, weight);
    }
    weight *= influence;
    return lerp(1.0, shadowStrength(transmission, push.cloudShadow.y), influence);
}

public float cloudSunTransmittance(WorldPush push, float3 worldPos, float3 unusedDirection) {
    float2 uv;
    float weight;
    return receiverShadow(push, worldPos, uv, weight);
}

// Probe the shadow on either side perpendicular to the light. Only a gap
// with darker neighbours receives a boost. Terrain visibility is still
// applied to the weighted slice by the air marcher.
public float cloudShaftTransmission(WorldPush push, float3 p, float contrast) {
    if (contrast <= 0.0) return 1.0;
    float2 uv;
    float weight;
    float center = receiverShadow(push, p, uv, weight);
    float shaft = pow(saturate(center), contrast);
    if (weight <= 0.0 || push.cloudShadow.w <= 0.0 || shaft < 0.001) return shaft;
    float2 side = float2(-push.lightDir.z, push.lightDir.x);
    side *= rsqrt(max(dot(side, side), 1e-4)) * (4.0 / float(CLOUD_SHADOW_SIZE));
    float2 lo = float2(0.5 / float(CLOUD_SHADOW_SIZE));
    float a = cloudShadowMap.SampleLevel(clamp(uv - side, lo, 1.0 - lo), 0.0).a;
    float b = cloudShadowMap.SampleLevel(clamp(uv + side, lo, 1.0 - lo), 0.0).a;
    float surround = shadowStrength((a + b) * 0.5, push.cloudShadow.y);
    float gap = saturate(center - lerp(1.0, surround, smoothstep(0.045, 0.14, push.lightDir.y)));
    return shaft * (1.0 + 1.6 * weight * push.cloudShadow.w * gap);
}

// Read individual decks to let upper clouds block a low opening. Use
// neighbourhood contrast at two radii to separate shafts within a bank.
float openingTransmission(float2 uv, float upperStrength) {
    float2 edge = float2(0.5 / float(CLOUD_SHADOW_SIZE));
    float3 t = cloudShadowMap.SampleLevel(clamp(uv, edge, 1.0 - edge), 0.0).rgb;
    return t.x * shadowStrength(t.y * t.z, upperStrength);
}

public float2 cloudOpeningTexel(WorldPush push, int2 pixel) {
    float2 uv = (float2(pixel) + 0.5) / float(CLOUD_SHADOW_SIZE);
    float strength = push.cloudShadow.z;
    float center = openingTransmission(uv, strength);
    // Height is a proxy for the underside around the gap. Sample on the
    // same sun line as this texel, in the advected low-deck coordinates.
    float2 ground = shadowCenter(push) + (float2(pixel) + 0.5 - 0.5 * float(CLOUD_SHADOW_SIZE)) * SHADOW_STEP;
    float plane = cloudBase(push,0) + 0.23 * cloudHeight(push,0);
    float2 xz = ground + (plane - push.airVolume.z) * push.lightDir.xz / max(push.lightDir.y, 0.10);
    float2 wind = cloudWind(cloudWindCoordinate(0)) * push.weather.w * push.cloudAnchor.w;
    float2 deck = sampleLowWeather(push, xz + push.cloudAnchor.xy + wind).ba;
    float top = deck.x + 0.10 * deck.y;
    if (center <= 0.025) return float2(0.0, top);

    float nearRing = 0.0, farRing = 0.0;
    [unroll] for (int i = 0; i < 8; i++) {
        float angle = float(i) * 0.7853981634;
        float2 step = float2(cos(angle),sin(angle)) / float(CLOUD_SHADOW_SIZE);
        nearRing += openingTransmission(uv + step * 4.5, strength);
        farRing += openingTransmission(uv + step * 13.0, strength);
    }
    float core = smoothstep(0.035, 0.42, center - nearRing * 0.125);
    float bank = smoothstep(0.045, 0.49, center - farRing * 0.125);
    float aperture = smoothstep(0.025, 0.67, center) * (0.24 * bank + core * (0.42 + 0.34 * bank));
    return float2(aperture, top);
}

// All points on one solar ray have identical shadow UV. Perspective still
// foreshortens the columns when looking into the light. Favour lateral views.
public float rainColumnPhase(float mu, float sunY) {
    return smoothstep(0.10, 0.32, sunY) * (0.76 + 0.24 * smoothstep(-0.75, 0.42, mu))
         * (1.0 - 0.95 * smoothstep(0.70, 0.98, abs(mu)));
}

public float rainColumnCeiling(WorldPush push) {
    return cloudBase(push,0) + 0.60 * cloudHeight(push,0) + 22.0;
}

public float rainColumnSample(WorldPush push, float3 p) {
    float2 uv = shadowUv(push, p);
    float rim = max(abs(uv.x - 0.5), abs(uv.y - 0.5));
    if (rim >= 0.475) return 0.0;
    float2 gap = cloudOpeningMap.SampleLevel(uv, 0.0).rg;
    float drop = cloudBase(push,0) + gap.y * cloudHeight(push,0) - p.y;
    float head = smoothstep(-22.0, 20.0, drop) * (0.34 + 0.92 * exp(-max(drop, 0.0) * 0.005));
    return gap.x * head * (1.0 - smoothstep(0.37, 0.475, rim));
}

public float rainBreakCeiling(WorldPush push) {
    return cloudBase(push,0) + .24 * cloudHeight(push,0);
}

// Project the air sample into the existing world-space shadow map. A broad
// opening must be both lit at the center and enclosed by darker cloud.
public float rainBreakLight(WorldPush push, float3 p) {
    if (push.cloudClimate.z <= 0.0 || (uint(push.cloudShadow.x) & 1u) == 0u ||
        push.cloudShadow.y <= 0.0 || push.cloudAnchor.z <= 0.0 || push.sunDir.y <= 0.10) return 0.0;
    float2 uv = shadowUv(push,p);
    float rim = max(abs(uv.x-.5),abs(uv.y-.5));
    // The conservative slab starts well below the visible base. Feather the
    // upper end through the lowest part of the slab rather than cutting it off.
    float h = (p.y - cloudBase(push,0)) / cloudHeight(push,0);
    float valid = (1.0 - smoothstep(.34,.43,rim)) * smoothstep(.10,.27,push.sunDir.y)
                * (1.0 - smoothstep(0.02,0.24,h));
    if (valid <= 0.0) return 0.0;
    float center = cloudShadowMap.SampleLevel(uv,0.0).a;
    if (center < .04) return 0.0;
    float2 u = float2(14.0 / float(CLOUD_SHADOW_SIZE),0);
    float surrounding = 0.25 * (cloudShadowMap.SampleLevel(uv+u,0.0).a
                            + cloudShadowMap.SampleLevel(uv-u,0.0).a
                            + cloudShadowMap.SampleLevel(uv+u.yx,0.0).a
                            + cloudShadowMap.SampleLevel(uv-u.yx,0.0).a);
    float opening = smoothstep(.04,.63,center) * smoothstep(.04,.48,center-surrounding);
    return push.cloudClimate.z * valid * opening * saturate(push.cloudShadow.y);
}

float upperLayerTransmission(WorldPush push, float3 p, int layer, float3 direction) {
    if ((uint(push.cloudShadow.x) & 1u) == 0u || push.cloudShadow.z <= 0.0 ||
        layer + 1 >= int(push.cloudTuning.x) || dot(direction, push.lightDir.xyz) < 0.999)
        return 1.0;
    float2 uv = shadowUv(push, p);
    float weight = shadowWeight(uv, push.lightDir.y);
    if (weight <= 0.0) return 1.0;
    float2 upper = cloudShadowMap.SampleLevel(uv, 0.0).gb;
    float trans = layer == 0 ? upper.x * upper.y : upper.y;
    return lerp(1.0, shadowStrength(trans, push.cloudShadow.z), weight);
}

// Coordinates are X,Z,height. Snap to the advected weather grid so a camera
// moving by one cell leaves overlapping texels at exactly the same location.
public static const int LIGHT_WIDTH = 128;
public static const int LIGHT_DEPTH = 16;

float2 cloudLightCenter(WorldPush push) {
    float2 wind = cloudWind(cloudWindCoordinate(0)) * push.weather.w * push.cloudAnchor.w;
    return lowCloudGridCenter(push) * WEATHER_STEP - push.cloudAnchor.xy - wind;
}

public float lowCloudLightTexel(WorldPush push, int3 cell) {
    float3 dir = push.sunDir.xyz;
    if (dir.y <= 0.0 || push.cloudLowLight.w < 0.5 || push.cloudAnchor.z <= 0.0) return 0.0;
    float2 xz = cloudLightCenter(push) + (float2(cell.xy) + 0.5 - LIGHT_WIDTH * 0.5) * WEATHER_STEP;
    float height = cloudHeight(push, 0);
    float h = (float(cell.z) + 0.5) / float(LIGHT_DEPTH);
    float3 start = float3(xz.x, cloudBase(push, 0) + h * height, xz.y);
    float lengthToTop = min(1024.0, (1.0 - h) * height / dir.y);
    float extinction = cloudExtinction(push, 0);
    float tau = 0.0;
    // Clip only the last interval when the sun rises. Use the same
    // eroded silhouette as the near probes, even at a clear cache origin.
    float stride = max(32.0, lengthToTop / 16.0);
    [loop] for (int i = 0; i < 16; ++i) {
        float a = float(i) * stride;
        float span = min(stride, lengthToTop - a);
        if (span <= 0.0) break;
        float3 p = start + dir * (a + 0.5 * span);
        tau += cloudDensity(push, p, 0, true) * (span * extinction);
        if (tau >= 6.0) break;
    }
    return min(tau, 6.0);
}

float lowCloudFarTransmission(WorldPush push, float3 p, int probes) {
    if ((uint(push.cloudShadow.x) & 2u) == 0u || push.cloudLowLight.w < 0.5 || push.sunDir.y <= 0.0)
        return 1.0;
    // Start where the last near interval ends, not at its sample point.
    float3 q = p + push.sunDir.xyz * (12.0 * (exp2(float(probes)) - 1.0));
    float2 offset = (q.xz - cloudLightCenter(push)) / (LIGHT_WIDTH * WEATHER_STEP);
    float h = (q.y - cloudBase(push, 0)) / cloudHeight(push, 0);
    float weight = (1.0 - smoothstep(0.36, 0.49, max(abs(offset.x), abs(offset.y))))
                 * (1.0 - smoothstep(0.93, 1.0, h)) * smoothstep(0.0, 0.065, push.sunDir.y);
    if (weight <= 0.0) return 1.0;
    float tau = cloudLightVolume.SampleLevel(float3(offset + 0.5, h), 0.0).r;
    return lerp(1.0, exp(-tau), weight);
}

// Aerial perspective gradually hides distant silhouettes. Use the same range
// for a finite terrain segment and a sky miss. Do not distance-fade sun shadows.
float cloudRange(WorldPush push) {
    return clamp(push.cloudShape.x, 512.0, CLOUD_FAR);
}

// Compress the sparse far tail in sampling space. Intervals near the
// camera keep most of the budget even when the horizon extends to 16 km.
float cloudPathCoordinate(float t) {
    return min(t, 3600.0) + 0.5 * max(0.0, t - 3600.0);
}

float cloudPathDistance(float u) {
    return min(u, 3600.0) + 2.0 * max(0.0, u - 3600.0);
}

float viewCloudDensity(WorldPush push, float3 p, float t, int layer, int quality, out float h, out float towerShare) {
    float reach = cloudRange(push);
    float start = min(480.0, reach * 0.30);
    float x = saturate((t - start) / (reach - start));
    float fade = exp2(-8.0 * x * x) * (1.0 - smoothstep(0.74, 1.0, x));
    if ((uint(push.cloudShadow.x) & 4u) != 0u) {
        // Preserve the original near field. Keep an aerial perspective falloff
        // while reserving the final part of the range for the horizon fade.
        float distant = exp2(-3.2 * x * x) * (1.0 - smoothstep(0.76, 1.0, x));
        fade = lerp(fade, distant, smoothstep(0.18, 0.55, x));
    }
    float fine = quality > 0 ? 1.0 - smoothstep(300.0, 1300.0, t) : 0.0;
    float detail = 1.0 - smoothstep(2800.0, 4200.0, t);
    return cloudDensityWithTower(push, p, layer, quality > 0 && detail > 0.0, h, towerShare, fine, detail) * fade;
}

// Pass a literal layer for the common low-deck camera path. Slang can
// eliminate all ice/middle branches there without duplicating the model.
void integrateCloudLayer(WorldPush push, float3 origin, float3 dir, float limit,
                         int quality, int budget, float rayPhase, int layers, int probes,
                         float rain, float daySun, float flash, float3 skyFill,
                         int layer, bool compactPair, inout VolumeCloudResult result) {
    if (cloudExtinction(push, layer) <= 0.0) return;
    float enterT, exitT;
    if (!volumeCloudInterval(origin.y, dir.y, cloudBase(push, layer), cloudHeight(push, layer),
                              min(limit, cloudRange(push)), enterT, exitT)) return;
    float4 light = layer == 0 ? push.cloudLowLight : (layer == 1 ? push.cloudMidLight : push.cloudHighLight);
    float3 lightDir = light.w > 0.5 ? push.sunDir.xyz : push.moonDir.xyz;
    float mu = clamp(dot(dir, lightDir), -1.0, 1.0);
    float phase = 0.82 * cloudHg(mu, 0.60) + 0.18 * cloudHg(mu, -0.22);
    float silver = push.cloudLighting.y * exp2(-24.0 * (1.0 - mu));
    float lowSun = light.w * (1.0 - smoothstep(0.03, 0.26, lightDir.y));
    float3 irradiance = max(light.xyz, float3(0.0)) * (1.0 - 0.78 * rain);
    float3 bounce = irradiance * (0.0045 * saturate(lightDir.y));
    float phaseGain = (0.74 + 1.25 * lowSun) * (1.0 - smoothstep(0.40, 0.97, mu));
    // A horizontal bank catches more flux with the sun overhead. Keep
    // this wide lobe off the solar core and out of dark rain clouds.
    float overhead = saturate(lightDir.y) * saturate(lightDir.y);
    float clearLight = light.w * (1.0 - rain) * (1.0 - smoothstep(0.64, 0.99, mu));
    float bankLight = clearLight * (0.072 * overhead * overhead + 0.028 * lowSun);
    float lightActive = smoothstep(0.0, 0.005, dot(irradiance, float3(0.2126, 0.7152, 0.0722)));
    // A rounded count used to move every interval at once along a
    // constant-elevation arc. Grow only the last interval as the ray
    // gets longer. The existing intervals now move continuously.
    int baseCount = cloudLayerSteps(budget, layers, layer);
    float start = cloudPathCoordinate(enterT);
    float span = cloudPathCoordinate(exitT) - start;
    float segments = float(baseCount);
    if (quality > 0) {
        float limitFactor = layer == 1 ? 5.0 : 3.0;
        segments = clamp(span / 125.0, segments, segments * limitFactor);
        // A thin, distant tuft may fit between the two samples of a long
        // interval. Increase density only on long sky paths. Keep the
        // reference marcher and near, immersed views on their old grids.
        if (budget <= 40 && layer < 2) {
            float sparse = smoothstep(32.0, 280.0, enterT) * smoothstep(850.0, 2150.0, span);
            float distant = clamp(span / 53.0, segments, float(baseCount) * limitFactor * 2.0);
            segments = lerp(segments, distant, sparse);
        }
    }
    // Near an immersed camera the visible samples must not slide when
    // the far end of the path crosses the horizon. Space their endpoints
    // logarithmically in camera distance and clip only the final segment.
    float close = layer == 0 && quality > 0 ? 1.0 - smoothstep(0.0, 160.0, enterT) : 0.0;
    float logSpan = log2(1.0 + (exitT - enterT) / 104.0);
    float logSteps = logSpan * (3.0 * float(baseCount) / log2(1.0 + CLOUD_FAR / 104.0));
    // Thinner, scattered crowns need shorter intervals when flying through
    // them. The existing close blend confines this to the nearby low deck.
    // Preserve the reference integrator and the normal ground-view grid.
    if (layer == 0 && budget <= 40 && (uint(push.cloudShadow.x) & (1u << 20u)) != 0u) {
        float altitude = (origin.y - cloudBase(push, 0)) / cloudHeight(push, 0);
        logSteps *= 1.0 + 0.62 * smoothstep(0.18, 0.60, altitude);
    }
    segments = max(1.0, lerp(segments, logSteps, close));
    int count = int(ceil(segments));
    float warp = 0.60 * smoothstep(400.0, 2200.0, span);
    bool skipAir = layer == 0 && push.cloudTower.z > 0.5 && push.cloudAnchor.z >= 0.40
                && (uint(push.cloudShadow.x) & 32u) != 0u;
    float emptyUntil = -1.0;
    for (int i = 0; i < count && result.transmittance > 0.005; ++i) {
        float u0 = float(i) / segments;
        float u1 = min(1.0, float(i + 1) / segments);
        float a = cloudPathDistance(start + span * lerp(u0, u0 * u0, warp));
        float b = cloudPathDistance(start + span * lerp(u1, u1 * u1, warp));
        if (close > 0.0) {
            float2 ends = enterT + 104.0 * (exp2(float2(u0, u1) * logSpan) - 1.0);
            a = lerp(a, ends.x, close);
            b = lerp(b, min(ends.y, exitT), close);
        }
        // Stratify the existing two samples in separate halves. Mirroring
        // around the midpoint let both collapse onto the same point.
        float phaseInCell = volumeCloudStratumPhase(rayPhase, i, layer);
        float nearT = lerp(a, b, 0.5 * phaseInCell);
        float farT = lerp(a, b, 0.5 * (phaseInCell + 1.0));
        // Never change the integration grid or jitter sequence. Bypass both
        // expensive density evaluations only if both taps are certified empty.
        if (skipAir) {
            if (farT < emptyUntil) continue;
            if (nearT >= emptyUntil) {
                float radius = towerClearance(push, origin + dir * nearT);
                emptyUntil = nearT + radius;
                if (farT < emptyUntil) continue;
            }
        }
        float nearHeight, farHeight, nearTower, farTower;
        float nearDensity, farDensity;
        if (compactPair) {
            // The small panoramic grid benefits from keeping one copy of
            // the density code hot. Both locations and weights are unchanged.
            nearDensity = farDensity = nearHeight = farHeight = nearTower = farTower = 0.0;
            [loop] for (int tap = 0; tap < 2; tap++) {
                float sampleT = tap == 0 ? nearT : farT;
                float height, tower;
                float value = viewCloudDensity(push, origin + dir * sampleT, sampleT, layer, quality, height, tower);
                if (tap == 0) {
                    nearDensity = value;
                    nearHeight = height;
                    nearTower = tower;
                } else {
                    farDensity = value;
                    farHeight = height;
                    farTower = tower;
                }
            }
        } else {
            nearDensity = viewCloudDensity(push, origin + dir * nearT, nearT, layer, quality, nearHeight, nearTower);
            farDensity = viewCloudDensity(push, origin + dir * farT, farT, layer, quality, farHeight, farTower);
        }
        // Average the paired density estimates BEFORE the nonlinear Beer
        // attenuation. Averaging single-sample transmittance over frames
        // leaves a systematic bright bias in long, grazing-view strata.
        float density = (nearDensity + farDensity) * 0.5;
        if (density <= 0.001) continue;
        float opacity = volumeCloudOpacity(density, cloudExtinction(push, layer), b - a);
        // Use the extinction centroid for both the lighting probes and
        // reprojection. When only one half contains cloud it gets all the
        // weight. This avoids randomly switching light paths each frame.
        float nearOpacity = volumeCloudOpacity(nearDensity, cloudExtinction(push, layer), (b - a) * 0.5);
        float nearWeight = saturate(nearOpacity / max(opacity, 1.0e-6));
        float t = lerp(farT, nearT, nearWeight);
        float3 p = origin + dir * t;
        float localHeight = lerp(farHeight, nearHeight, nearWeight);
        float3 depth;
        if (layer == 2) {
            // Approximate the short light path through a translucent
            // cirrus tuft without paying for another shadow march.
            float iceDepth = density * cloudExtinction(push, layer) * cloudHeight(push, layer)
                           * (1.0 - localHeight) / max(0.18, lightDir.y);
            depth = float3(iceDepth, iceDepth * 0.4, 0.0);
        } else {
            depth = cloudLightDepth(push, p, layer, probes, lightDir);
        }
        float localSun = exp(-depth.y * 2.1);
        float h = saturate(localHeight);
        float lit = exp(-depth.x);
        // Suppress the extra side-light gain near the forward peak.
        // Distant strata cover many lobes. Narrow peaks amplify phase jitter
        // on a grazing path, so retain the broad source further out.
        float resolved = 1.0 - 0.68 * smoothstep(550.0, 2500.0, t);
        float side = phaseGain * resolved * (layer == 0 ? 1.0 : 0.48);
        float beam = phase * lit * (0.70 + 0.72 * localSun)
                   * (1.0 + side * lit + 0.43 * silver * localSun * resolved);
        float broad = (0.68 + 0.32 * phase) * 0.20 * exp(-depth.x * 0.25);
        bool phi = useCloudPhi(push, layer);
        // Map the water-cloud diffusion field (block^-2) to our irradiance
        // scale. Limit dense cores smoothly without applying Beer twice.
        float diffuse = phi ? 1.20 * (1.0 - exp(-26000.0 * depth.z))
                            : depth.z / (0.32 + depth.z) * rcp(1.0 + 0.32 * depth.x + 0.48 * depth.y);
        diffuse *= (0.52 + 0.48 * smoothstep(0.01, 0.48, h)) * smoothstep(0.0, 0.19, density);
        diffuse *= push.cloudLighting.x * (layer == 0 ? 0.058 : 0.027) * (1.0 - 0.38 * lowSun);
        float flank = bankLight * lit * (0.32 + 0.68 * localSun) * (0.50 + 0.50 * resolved);
        // Self-shadowing is already in the probes. Only higher decks
        // attenuate this source, with less contrast in diffuse interiors.
        float upper = upperLayerTransmission(push, p, layer, lightDir);
        float indirectT = lerp(upper, 1.0, 0.55 * (1.0 - lit));
        float sameLayer = layer == 0 ? lowCloudFarTransmission(push, p, probes) : 1.0;
        if (phi && (uint(push.cloudShadow.x) & (1u << 19u)) != 0u) {
            float2 slope = lowCloudTopSlope(push, p, lerp(farTower, nearTower, nearWeight));
            diffuse *= cloudBoundaryWeight(slope, lightDir, h, depth.x, sameLayer);
        }
        float3 direct = irradiance * ((0.032 * beam + flank) * upper * sameLayer
                                    + (0.032 * broad + (phi ? 0.0 : diffuse)) * indirectT);
        // Avoid switching the ambient occluder abruptly at moon takeover.
        float skyVisibility = lerp(0.80, 0.62 + 0.48 * localSun, lightActive);
        float3 ambient = skyFill * (0.20 + 0.52 * h) * skyVisibility
                       + bounce * upper * (1.0 - h) * (0.25 + 0.75 * lit);
        // Whiten a sun-facing lobe without lifting the cloud underside.
        float sunFace = daySun * light.w * push.daylight.z
                      * saturate(upper * sameLayer) * sqrt(lit * localSun);
        float3 neutral = float3(dot(direct, float3(0.2126,0.7152,0.0722)));
        direct = lerp(direct, neutral, saturate(0.64 * sunFace));
        direct += sunFace * (0.64 * neutral + 0.28 * irradiance * 0.032);
        // The isotropic source has no view phase or sun-facing boost.
        // The view segment contributes its opacity once, below.
        if (phi) direct += irradiance * (diffuse * indirectT);
        if (flash > 0.0) {
            float2 axis = float2(cos(push.daylight.w), sin(push.daylight.w));
            float2 ray = dir.xz * rsqrt(max(1e-5,dot(dir.xz,dir.xz)));
            float glow = 0.22 + 0.78 * smoothstep(0.48,1.0,dot(axis,ray));
            ambient += float3(1.8,2.12,2.65) * (flash * glow * (0.52+0.48*h));
        }
        // Contrast follows the local light path, never the screen color.
        float bias = cloudSoftnessBias(uint(push.cloudShadow.x));
        float relief = 1.0 - bias * (0.42 * lit - 0.20) * resolved;
        result.radiance += result.transmittance * opacity * (ambient + direct) * relief;
        result.moments += result.transmittance * opacity
                        * float2(t, cloudWindCoordinate(layer));
        result.transmittance *= 1.0 - opacity;
    }
}

VolumeCloudResult integrateCloudSteps(WorldPush push, float3 origin, float3 dir,
                                      float limit, float weatherSky, int quality, int budget, float rayPhase, int grid = 0) {
    VolumeCloudResult result = {};
    result.transmittance = 1.0;
    result.radiance = float3(0.0);
    if ((push.flags & (1u << 9u)) == 0u || push.cloudAnchor.z <= 0.0) return result;
    int layers = clamp(int(push.cloudTuning.x), 1, 3);
    int probes = quality == 0 ? 2 : (quality == 1 ? 3 : 5);
    float rain = saturate(push.weather.x + 0.45 * push.weather.y + 0.48 * max(0.0, push.cloudClimate.x));
    float dusk = twilightWeights(push.sunDir.xyz, push.weather.x, push.fogFeatures.y).y;
    // Apply the evening exposure once for every path, including terrain hits.
    float exposure = eveningSkyTransmission(push.sunDir.xyz, push.weather.x) *
                     exp2(-4.68 * saturate(dusk));
    float daySun = smoothstep(0.16, 0.57, push.sunDir.y) * (1.0 - rain);
    float flash = push.cloudClimate.w;
    float3 skyFill = max(push.weatherColor.xyz, float3(0.0)) * weatherSky
                    * (1.0 - 0.35 * push.weather.x - 0.30 * push.weather.y);
    for (int order = 0; order < layers; ++order) {
        int layer = dir.y < 0.0 ? layers - 1 - order : order;
        if (grid == 1 && layer == 0) {
            integrateCloudLayer(push, origin, dir, limit, quality, budget, rayPhase, layers, probes,
                                rain, daySun, flash, skyFill, 0, false, result);
        } else {
            integrateCloudLayer(push, origin, dir, limit, quality, budget, rayPhase, layers, probes,
                                rain, daySun, flash, skyFill, layer, grid == 2, result);
        }
        if (result.transmittance <= 0.005) break;
    }
    result.radiance *= exposure;
    return result;
}

// The two compute grids have different instruction-cache and divergence
// costs. Callers pass constants so no runtime mode switch is needed.
public VolumeCloudResult integrateCloudGrid(WorldPush push, float3 origin, float3 dir, float limit,
                                             float weatherSky, float rayPhase, bool camera) {
    int quality = min(int((push.flags >> 10u) & 3u), 2);
    return integrateCloudSteps(push, origin, dir, limit, weatherSky, quality,
                               volumeCloudBudget(quality, push.cloudTuning.y), rayPhase, camera ? 1 : 2);
}

public VolumeCloudResult integrateVolumetricCloud(WorldPush push, float3 origin,
                                                   float3 dir, float limit, float weatherSky, float rayPhase) {
    int quality = min(int((push.flags >> 10u) & 3u), 2);
    return integrateCloudSteps(push, origin, dir, limit, weatherSky, quality,
                               volumeCloudBudget(quality, push.cloudTuning.y), rayPhase);
}

float cloudDirectionPhase(WorldPush push, float3 direction) {
    uint2 cell = uint2(volumeCloudUv(direction) * float2(4096.0, 2048.0));
    return volumeCloudRayPhase(cell, push.frameIndex, 0x923cf4b5u);
}

// Retain the public interface for callers without a launch-pixel context. Main
// camera and environment passes supply an explicit pixel phase through the overload.
public VolumeCloudResult integrateVolumetricCloud(WorldPush push, float3 origin,
                                                   float3 dir, float limit, float weatherSky) {
    return integrateVolumetricCloud(push, origin, dir, limit, weatherSky, cloudDirectionPhase(push, dir));
}

// Conservative altitude check: finite segments staying strictly below the lowest cloud deck
// never intersect clouds, avoiding per-bounce cloud phase/march work indoors.
public bool segmentMayCrossClouds(WorldPush push, float3 origin, float3 dir, float limit) {
    if (((push.flags >> 24u) & 255u) == 0u || limit <= 0.0) return false;
    float minBase = cloudBase(push, 0);
    return max(origin.y, origin.y + dir.y * min(limit, cloudRange(push))) >= minBase;
}

// A strict eight-step fallback for finite secondary segments or a secondary
// origin on the opposite side of a cloud deck from the camera sky probe.
public VolumeCloudResult integrateCloudCoarse(WorldPush push, float3 origin, float3 dir, float limit) {
    float direct = clamp(1.0 - push.weather.x * 0.72 - push.weather.y * 0.18, 0.10, 1.0);
    float lightning = push.weather.y * smoothstep(0.78, 1.0, push.weather.z);
    float weatherSky = clamp(direct + lightning * (1.0 - direct) * 0.80, 0.10, 1.0);
    return integrateCloudSteps(push, origin, dir, limit, weatherSky, 0, 8, cloudDirectionPhase(push, dir));
}

// Directional lighting approximation, like a small sky probe. Ordinary reflection/
// GI misses have no density/light marcher; parallax uses the nearest deck midpoint.
public VolumeCloudResult sampleCloudEnvironment(WorldPush push, float3 origin, float3 dir) {
    VolumeCloudResult result = {};
    result.radiance = float3(0.0);
    result.transmittance = 1.0;
    float3 lookup = dir;
    float nearest = CLOUD_FAR + 1.0;
    float midpoint = 0.0;
    for (int layer = 0; layer < clamp(int(push.cloudTuning.x), 1, 3); ++layer) {
        if (cloudExtinction(push, layer) <= 0.0) continue;
        float nearT, farT;
        if (volumeCloudInterval(origin.y, dir.y, cloudBase(push, layer), cloudHeight(push, layer),
                                cloudRange(push), nearT, farT) && nearT < nearest) {
            float base = cloudBase(push, layer);
            float top = base + cloudHeight(push, layer);
            // The envelope includes empty air between different cloud bases.
            // Only classify against local column bounds when inside that envelope,
            // avoiding expensive in-cloud fallbacks throughout the widened box.
            float2 originBounds = float2(base, top - base);
            float2 cameraBounds = originBounds;
            if (origin.y >= base && origin.y <= top) originBounds = cloudColumnBounds(push, origin, layer);
            if (push.camOffset.y >= base && push.camOffset.y <= top) cameraBounds = cloudColumnBounds(push, push.camOffset, layer);
            int originSide = origin.y < originBounds.x ? -1
                    : (origin.y > originBounds.x + originBounds.y ? 1 : 0);
            int cameraSide = push.camOffset.y < cameraBounds.x ? -1
                    : (push.camOffset.y > cameraBounds.x + cameraBounds.y ? 1 : 0);
            if (originSide != cameraSide || originSide == 0)
                return integrateCloudCoarse(push, origin, dir, CLOUD_FAR);
            nearest = nearT;
            midpoint = (nearT + farT) * 0.5;
        }
    }
    if (nearest > CLOUD_FAR) return result;
    float3 delta = origin + dir * midpoint - push.camOffset;
    if (dot(delta, delta) > 1.0) lookup = normalize(delta);
    float4 cached = volumeCloudEnvironment.SampleLevel(volumeCloudUv(lookup), 0.0);
    result.radiance = max(cached.rgb, float3(0.0));
    result.transmittance = saturate(cached.a);
    return result;
}
