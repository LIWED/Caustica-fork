// Shared definitions for all ray-tracing stages. The generateShaderRecords task generates typed Java
// records and serializers from Slang reflection.
module world_common;

// Read-only device pointer with explicit std430 layout. The layout parameter is LOAD-BEARING: a bare
// Ptr<T> gets Slang's "natural" layout (no vec4 16-byte alignment → e.g. WorldPush.sunDir lands at 200
// instead of the Java writer's 208, silently reading garbage) and additionally requires the
// scalarBlockLayout device feature. Keep std430 unless RtDeviceBringup explicitly enables that feature;
// this alias is the single layout switch and generated Java serialization stays in lock-step.
public typealias ConstPtr<T> = Ptr<T, Access.Read, AddressSpace.Device, Std430DataLayout>;
public typealias DevicePtr<T> = Ptr<T, Access.ReadWrite, AddressSpace.Device, Std430DataLayout>;

// Push constant block. The hot inline lanes avoid dereferencing WorldPush for values that are read in
// hit shaders or used for raygen control flow — every 64-bit device address lives here for exactly that
// reason, rather than behind the worldPushAddr indirection. tableAddr/entityTableAddr/materialTableAddr
// are read in world.rahit/world.rchit, which never load WorldPush at all; the light-buffer addresses are
// only read in world.rgen, which loads WorldPush anyway, but keeping the hot addresses together means there
// is exactly one struct to check when adding a new device buffer, instead of two.
public struct WorldPushConstants {
    public uint64_t worldPushAddr;
    public uint64_t tableAddr;
    public uint64_t entityTableAddr;
    public uint64_t materialTableAddr;
    public uint64_t lightBufAddr;        // RIS emitter-NEE global light buffer (0 = none published)
    public uint64_t lightAliasAddr;      // power-weighted O(1) alias table (0 = uniform fallback)
    public uint64_t lightLocalAliasAddr; // power aliases relative to each section's range
    public uint64_t lightGridCellAddr;   // dense light grid cell headers (0 = global proposals only)
    public uint64_t lightGridSpanAddr;   // packed weighted section spans referenced by cell headers
    public uint64_t pathQueueAddr;       // packed primary -> indirect continuation records
    public uint frameIndex;
    public uint debugView;
};

// Block-breaking overlay entry: xyz = breaking block position (rebased, same space as gl_WorldRay*),
// w = bindless entityAlbedoTex slot of the destroy-stage texture.
public struct BreakEntry {
    public int4 posSlot;
};

// Analytical dynamic sphere light (e.g. dropped emissive items):
// posRange = xyz rebased world center, w max range (0 = unused);
// colorRadius = xyz linear radiant intensity RGB, w soft-shadow sphere radius.
public struct DynamicLight {
    public float4 posRange;
    public float4 colorRadius;
};

// Per-frame world data, read through a 64-bit device address. WorldPushData.java is generated from this
// reflected type, including its serializer, byte size, vector/matrix types, and fixed-array capacities.
public struct WorldPush {
    public float4x4 invViewProj;
    public float3   camOffset;
    public uint     frameIndex;
    public float4x4 prevViewProj;
    public float3   camDelta;
    public uint     spp;
    public float2   jitter;
    public uint     flags;            // bit0 submerged, bit4 waves, bit5 water fog, bit6 air fog, bit7 shafts;
                                     // bit8 POM, bit9 clouds, bits10..11 cloud detail quality, bit12 volume mode;
                                     // bit13 DH, bit14 native lighting, bit15 experimental mirror PSR;
                                     // bits16..23 POM depth, bits24..31 cloud density percent
    public uint     maxBounces;
    public float4   sunDir;           // xyz true sun direction, w dayFactor 0..1
    public float4   lightDir;         // xyz active NEE light dir, w square half-angle (rad)
    public float4   lightRadiance;    // xyz HDR light radiance, w star brightness
    public float4   moonDir;          // xyz moon direction, w moonPhase (0 full .. 4 new)
    public float4   celestial;        // xyz celestial rotation axis, w star angle (rad)
    public float4   sunUv;            // vanilla sun sprite atlas rect (u0,v0,u1,v1)
    public float4   moonUv;           // vanilla current-moon-phase sprite atlas rect
    public float4   weather;          // rain, thunder, hideLightningFlash-aware flash 0..1, cloud time
    public float4   weatherColor;     // linear weather fog RGB, cloud layer height
    // Full terrain-rebase X/Z in xy. Adding rebased ray coordinates restores a continuous world cloud
    // domain; float precision becomes coarse only beyond the usual ~16-million-block exact-int range.
    public float4   cloudAnchor;      // xy world X/Z rebase, z cloud coverage 0..2, w cloud speed 0..2
    public float4   cloudTuning;      // x active layers 1..3, y sampling budget 8..64, z full air-fog scale, w real frame seconds for cloud-cache history
    public float4   airVolume;        // base density, height falloff, rebased base height, max distance
    public float4   waterParams;      // xyz camera-biome water tint, w wave time (s)
    public float4   waterAnchor;      // xy wave anchor, z previous wave time, w water-fog strength (0..2)
    public float4   waterTuning;      // x wave strength 0..2, y transparency 0..2, z ground wetness 0..1, w volumetric absorption 0..2
    public float4x4 curViewProj;      // forward camera-relative view-projection
    public uint     breakCount;
    public uint     waterCaustics;    // 0 off, 1 HPWater photons, 2 analytic
    public uint     waterRipples;     // sample the HPWater simulation in the optical paths
    public uint     waterIndirect;    // 0 full, 1 balanced, 2 performance (surface water splits only)
    public BreakEntry breaking[8];    // Java capacity and breakCount serialization are generated from this
    public float4   lightRebase;      // xyz hierarchy-to-current rebase, w inverse total light power
    public float4   lightGridOrigin;     // xyz minimum cell origin in rebased blocks, w cell size
    public int4     lightGridDims;       // xyz dense grid dimensions, w reserved
    public uint     lightCount;       // packed Light records in pc.lightBufAddr
    public uint     risCandidates;    // RIS candidate count M per diffuse vertex (0 = emitter NEE off)
    public uint     rainBiomeMask;    // RtRainExposure flags enabled this frame (bit 1 rain, bit 4 dry)
    public uint     waterSystem;      // 0 mesh spectrum, 1 HPWater, 2 v0.5 analytical normals
    public float4   airLayer;         // static low-layer peak, inverse thickness, rebased centre Y, independent drifting-fog peak
    public float4   fogWave0;         // noise coordinate row, rebased offset (512-cell period)
    public float4   fogWave1;
    public float4   fogWave2;
    public float4   fogFeatures;      // patch amplitude, sunset red-halo strength, two-point diffuse fog, reserved
    public uint64_t fogExposureAddr;  // optional cold local-exposure field; 0 keeps the analytic outdoor path
    public float4   fogExposureOrigin;// rebased field origin, reserved
    public int4     fogExposureDims;  // voxel dimensions, reserved
    public float4   firstPersonBounds;// conservative viewmodel UV rectangle; x>z disables camera-only traversal
    public uint64_t lodTableAddr;     // optional RT LOD geometry table, separate from entity ownership
    public uint64_t lodCoverageAddr;  // exact published-near/empty section coverage for all-ray handoff
    public float4 lodCoverageOrigin;  // section-grid minimum in current terrain-rebased blocks
    public int4 lodCoverageDims;      // section counts xyz, bitset word count w
    public uint64_t nativeSurfaceAddr;// same-frame unlit native camera surface; independent of LOD BLAS
    public uint64_t lodShadowAddr;    // current DH column opacity atlas, zero when unavailable
    public float4 lodShadowOrigin;   // atlas corner in terrain-rebased coordinates
    public uint64_t lightGlobalPoolAddr; // per-frame L2-cached presampled global light pool (0 = direct alias)
    public uint64_t primaryHitAddr;      // per-pixel Pass A -> Pass B non-dielectric hit cache (0 = retrace)
    public uint64_t lightCellPoolAddr;   // per-frame L2-resident presampled uint32 cell local light indices (0 = alias walk)
    public uint64_t sharcConfigAddr;     // world-space SHaRC irradiance hash cache header BDA (0 = off)
    public float4   handLightPos;        // xyz rebased dynamic handheld light position, w max range (0 = off)
    public float4   handLightColor;      // xyz linear radiant intensity RGB, w soft-shadow sphere radius
    public float4 shaftTuning; // intensity, daylight warmth, forward anisotropy, reach
    public float4 airTuning;   // quality, cloud contrast, ambient light, sunset width
    public float4 waterScatter; // water fog quality, shaft strength, turquoise fraction, reserved
    public float4 skyTuning; // near terrain radius, water glitter, moon halo, stellar scintillation
    public uint     dynamicLightCount;   // active dynamic sphere lights in dynamicLights[0..15]
    public uint     waterWaveShape;      // bit31 valid | bits0..14 density*1e4 [0..2] | bits15..30 heave*1e4 [0..2.5]
    public uint64_t hpWaterConfigAddr;   // optional HPWater fluid/caustic BDA header (0 = classic spectrum)
    public DynamicLight dynamicLights[16];
    public float4 cloudShape; // view distance in blocks, low-cloud family, tower strength, fractus
    public float4 cloudStyle; // wind shear, regional base relief, middle density, cirrus density
    public float4 cloudLighting; // diffuse, silver, warmth, sky blue
    public float4 cloudLowLight; // linear irradiance, w = 1 sun / 0 moon
    public float4 cloudMidLight;
    public float4 cloudHighLight;
    public float4 cloudShadow; // flags (1 shared shadow, 2 low light volume, 4 far visibility, 8 sculpted edges, 16 multiple towers, 32 distance skip, 6..8 model, 9 regional weather, 10..17 softness, 18 low-cloud phi_fwd, 19 boundary lighting, 20 cloud profiles, 21 stratocumulus, 22 upper decks, 23 layered weather), receiver strength, interlayer strength, gap rays
    public float4 cloudTower; // rebased tower center XZ, enabled, larger banks enabled
    public float4 cloudClimate; // cloud rain and thunder offsets, signed post-rain gain (+legacy, -parallel), sheet flash
    public float4 daylight; // direct contrast, solar glare, cloud sun response, flash azimuth
    public float4 lightingScale; // diffuse sky, surface sun/moon, bounced light, local emission
};

// 32-byte hot area-light record. Radiance uses packed R11G11B10 and the grid-relative owner section
// uses three unsigned 10-bit coordinates; the geometric normal is reconstructed from the half axes.
//
// 32 divides the 64-byte cache line, so a record never straddles one. At the previous 48 bytes about
// half of them did, costing two transactions apiece — and RIS fetches these at random indices, M per
// shading vertex, so that is the layout's whole purpose. float3 forces 16-byte struct alignment and 32
// is a multiple of it, so this lands with no tail padding.
//
// The rectangle area is derived rather than stored: the rect spans 2U x 2V, so area = 4*|U x V|, which
// is exactly what the collector used to write (halfU = 0.5*(aHi-aLo)*e01 and rectArea =
// |e01 x e03|*(aHi-aLo)*(bHi-bLo)). lightGeometricNormal already needs that cross product, so the
// freed lane costs one length() the compiler shares with the normalize.
public struct Light {
    public float3 pos;      // rebased world centre, f32 (the RIS target divides by distance to it)
    public uint   le;       // bitcast R11G11B10 radiance
    public uint   halfUxy;  // half2(U.x, U.y)
    public uint   halfUzVx; // half2(U.z, V.x)
    public uint   halfVyz;  // half2(V.y, V.z)
    public uint   section;  // 10:10:10 grid-relative section coord + bit 30 normal-flip
};

// Eight-byte Vose alias-table column. PDFs are reconstructed from the selected Light.
public struct LightAlias {
    public uint  aliasIndex;
    public float accept;
};

// Dense light grid cell entry (8 B, naturally 8 B aligned). Empty coordinates have spanCount=0
// (packedSpan bits 24..30). When bit 31 is 1: bit 30 = 0 indexes the presampled uint32 cell pool
// via bits 0..29; bit 30 = 1 stores a direct single-light index in bits 0..29. Unpooled cells
// have bit 31 = 0 and encode spanOffset in 0..23 and spanCount in 24..30.
public struct LightGridCell {
    public uint packedSpan;
    public float invWeightSum;
};

// One 16-byte Vose alias column for a cell's section distribution. The two light counts are uint16s.
public struct LightGridSpan {
    public uint firstLight;
    public uint aliasFirstLight;
    public uint packedLightCounts; // low16 self, high16 alias
    public float accept;
};

// 64-byte single-cache-line presampled global light generated once per frame before Pass B.
// Stores pre-rebased pos, pre-unpacked HDR radiance, pre-normalized normal, area, and global PDF.
public struct PresampledLight {
    public float3 pos;      // current terrain-rebased emitter center
    public float  area;     // 4 * |halfU x halfV|
    public float3 normal;   // pre-normalized geometric normal (flipped)
    public float  globalPdf;// precomputed global proposal PDF
    public float3 le;       // pre-unpacked R11G11B10 HDR radiance
    public float  power;    // max(0, area * luminance(le))
    public uint   halfUxy;
    public uint   halfUzVx;
    public uint   halfVyz;
    public uint   section;
};

// 48-byte (3x uint4) per-pixel primary non-dielectric hit written by Pass A and consumed at
// bounce == 0 in Pass B so Pass B does not re-trace primary opaque/particle camera rays.
public struct PackedPrimaryHit {
    public uint4 meta;   // x = asuint(hitT), y = flags, z = roughMetal, w = emissionSss
    public uint4 surf0;  // x = albedo.xy, y = (albedo.z, normal.x), z = normal.yz, w = f0.xy
    public uint4 surf1;  // x = (f0.z, motionPrev.x), y = motionPrev.yz, z/w = reserved
};

// 96-byte world-space SHaRC irradiance + pure-indirect + shadow visibility hash cache header.
// All eight 64-bit BDA pointers sit first (64 bytes = 16-byte aligned) so std430 has zero padding.
public struct SharcConfig {
    public uint64_t hashKeysAddr;    // offset  0: uint[capacity]: non-zero 32-bit key tag, 0 = empty
    public uint64_t accumAddr;       // offset  8: uint4[capacity]: atomic fixed-point RGB total irrad sum + count
    public uint64_t resolvedAddr;    // offset 16: uint4[capacity]: asuint(float3 totalIrrad), w = count16 | (frame16 << 16)
    public uint64_t diagStatsAddr;   // offset 24: optional uint[64] P0-1 per-bounce telemetry buffer (0 = off)
    public uint64_t visAccumAddr;    // offset 32: uint4[capacity]: atomic (sunUnocc, sunCast, risUnocc, risCast)
    public uint64_t visResolvedAddr; // offset 40: uint[capacity]: packed sunVis8|sunConf8|risVis8|risConf8
    public uint64_t indAccumAddr;    // offset 48: uint4[capacity]: atomic fixed-point RGB pure-indirect irrad sum + count
    public uint64_t indResolvedAddr; // offset 56: uint4[capacity]: asuint(float3 pureIndirectIrrad), w = count16 | (frame16 << 16)
    public int4     worldOrigin;     // offset 64: xyz = terrain.blockX/Y/Z, w = (frameIndex & 0xffff) | flags
    public uint4    params;          // offset 80: x = capacityMask, y = maxAccum, z = minQuerySamples, w = staleFrames
};

// TerrainPrim.flags bit 0: this emissive quad is in the light buffer (RtLightCollector membership).
public static const uint TERRAIN_PRIM_IN_LIGHT_BUFFER = 1u;
// Exposure is baked independently of the live dry-biome preference.
public static const uint TERRAIN_PRIM_RAIN_BIOME = 2u;
public static const uint TERRAIN_PRIM_DRY_BIOME = 16u;
// Translucent dielectric faces (glass/ice/etc.): outward neighbor medium when RtFluidMesher culled
// the adjacent water face (aux0 low 24 bits = biome water RGB, bits 24..31 = neighbor water height).
public static const uint TERRAIN_PRIM_OUTSIDE_WATER = 4u;
public static const uint TERRAIN_PRIM_OUTSIDE_AIR = 8u;

// Largest finite half. The payload's half3 lanes carry HDR values (sky radiance most of all), so
// producers clamp to this instead of letting the conversion round up to +inf.
public static const float HALF_MAX = 65504.0;

// Radiance-ray payload (location 0). Member order and types are a cross-stage ABI.
//
// The three-component lanes are half3: they cost 6 bytes instead of 12, and payload storage is reserved
// per trace call site, so every byte here is paid twice per radiance trace (once for TraceRay, once for
// Invoke) and is preserved across the SER reorder. hitT stays f32 — it reaches 10000 blocks and the hit
// position is reconstructed from it, where half's ~4-block spacing at that magnitude would be visible.
public struct Payload {
    // Sky radiance on a miss, so this carries HDR values well above 1; half tops out at 65504.
    public half3  albedo;      // hit: block albedo. miss: sky radiance.
    public half3  normal;      // hit: geometric normal, viewer-oriented.
    public float  hitT;        // >= 0 on hit, < 0 on miss.
    public half3  motionPrev;  // per-vertex world displacement since last frame.
    public half3  f0;          // specular F0.
    public uint   flags;       // bits 0..7 metadata; 8..15 POM visibility; 16..23 local ripple rain exposure.
    public uint   roughMetal;  // packHalf2x16(roughness, metalness)
    public uint   emissionSss; // packHalf2x16(emission, sss); NativeSurface variant uses the second lane for native light byte
    public uint   iorTransmission; // packHalf2x16(IOR, transmission factor)
    public uint   rayCone;     // packHalf2x16(width, spread)
};

// Dedicated shadow/visibility ray payload (location 0). Kept compact (12B: f16x3 transmittance +
// f16 miss marker + f32 water crossing) so shadow TraceRay sites never pay the 48B Payload cost.
public struct ShadowPayload {
    public half3 transmittance; // accumulated linear transmittance [0, 1]
    public half  missed;        // 0.0h while occluded/in-flight; set to 1.0h by shadow.rmiss
    public float waterHitT;     // nearest water crossing (< 0.0 until a water any-hit records RayTCurrent)
#ifdef CAUSTICA_LIGHTING_PROBE
    public uint  blockerId;
    public float blockerDistance;
#endif
};

public static const uint PAYLOAD_SHOW_CELESTIAL = 4u;
// Auxiliary camera-rain query only. Its local Payload reuses three uint lanes for f32 weighted
// colour and hitT for optical depth; ordinary hit/guide payloads never carry this bit.
public static const uint PAYLOAD_RAIN_QUERY = 1u << 24u;
// Set by world.rchit on a terrain hit whose prim carries TERRAIN_PRIM_IN_LIGHT_BUFFER: this emitter is
// RIS-sampled, so raygen gates its direct-hit emission on diffuse continuation rays (no double count).
public static const uint PAYLOAD_EMITTER_IN_LIST = 128u;
public static const uint PAYLOAD_FIRST_PERSON = 1u << 25u;
// Volume variant only: direct camera sky gets the full cloud march, secondary
// misses use the directional cache. Not a material flag, only read by miss.
#ifdef CAUSTICA_VOLUME_CLOUDS
public static const uint PAYLOAD_CAMERA_CLOUD = 1u << 26u;
// Input-only bit paired with PAYLOAD_CAMERA_CLOUD: tells world.rmiss to read cloudCamera at the
// screen pixel packed into payload.emissionSss (y<<16 | x) instead of DispatchRaysIndex().xy,
// allowing 1D compacted indirect dispatches to match 2D cloud reconstruction pixel-for-pixel.
public static const uint PAYLOAD_CAMERA_CLOUD_PIX = 1u << 8u;
#endif
// Surface source survives hit shading until the primary guide captures ownership.
public static const uint PAYLOAD_LOD = 1u << 27u;
public static const uint PAYLOAD_NATIVE_SURFACE = 1u << 28u;
// On a mapped terrain dielectric hit, the input cone lane returns the geometric normal.
public static const uint PAYLOAD_MAPPED_GLASS = 1u << 29u;
// Input-only hint from raygen to world.rchit: skip LabPBR parallax occlusion mapping on diffuse/rough
// secondary bounces where sub-centimeter relief displacement is invisible. Cleared when rchit writes
// output flags via payloadSetPacked.
public static const uint PAYLOAD_SKIP_PARALLAX = 1u << 31u;
// Set by world.rchit on non-lightning entity hits carrying emission (e.g., player-held emissive
// blocks, dropped items, emissive mob parts). These tiny un-MIS'd emitters keep full emission on
// camera rays and crisp mirror/water reflections, but are suppressed on diffuse/rough bounces to
// prevent severe solid-angle fireflies.
public static const uint PAYLOAD_ENTITY_EMITTER = 1u << 30u;
public static const float WATER_INTERFACE_SHADOW_TINT = 0.5;
public static const uint ENTITY_PRIM_FIRST_PERSON = 1u << 31u;
public static const uint PAYLOAD_PARALLAX_SHADOW_SHIFT = 8u;
public static const uint PAYLOAD_RAIN_EXPOSURE_SHIFT = 16u;
// Meaningful only when payloadMaterial() == MATERIAL_DIELECTRIC (aliases unused rain-exposure bits):
// carries the outward neighbor medium of a terrain translucent face so exiting glass into culled
// water enters water directly (payload.f0 carries biome water tint) and exiting into air clears water.
public static const uint PAYLOAD_DIELECTRIC_OUTSIDE_WATER = 1u << 16u;
public static const uint PAYLOAD_DIELECTRIC_OUTSIDE_AIR = 1u << 17u;
public float payloadRainExposure(uint flags) {
    return float((flags >> PAYLOAD_RAIN_EXPOSURE_SHIFT) & 255u) * (1.0 / 255.0);
}
// Set by world.rchit on any dielectric hit (water or glass/ice): true when the incoming ray travels
// against the prim's outward face normal (entering the volume), false when it exits. Derived from face
// orientation rather than toggled, so a stray or missing face cannot corrupt the medium for the rest of
// the path — each crossing re-derives which side it is on. Bit 2 (PAYLOAD_SHOW_CELESTIAL) is only
// meaningful on a miss and this bit only on a hit, so they never need to be read together, but they get
// distinct bits anyway to keep the two concerns unambiguous.
public static const uint PAYLOAD_DIELECTRIC_ENTERING = 8u;
public static const uint PAYLOAD_EMISSION_SOURCE_SHIFT = 4u;
public static const uint PAYLOAD_EMISSION_SOURCE_MASK = 7u;
public static const uint EMISSION_SOURCE_NONE = 0u;
public static const uint EMISSION_SOURCE_UNIFORM = 1u;
public static const uint EMISSION_SOURCE_HEURISTIC = 2u;
public static const uint EMISSION_SOURCE_LAB_PBR = 3u;

public static const uint PAYLOAD_MATERIAL_MASK = 3u;
public static const uint MATERIAL_OPAQUE = 0u;
// Both dielectrics are volumes: they refract and push a participating medium. They stay distinct ids
// because water owns behaviour nothing else has — an animated wave surface, the caustic term, biome-tint
// absorption calibrated per block of depth, and a chit path fed by the fluid mesher rather than the
// (inset) translucent terrain layer. MATERIAL_DIELECTRIC is everything else transparent: glass, ice, and
// any solid transparent block a pack defines.
public static const uint MATERIAL_WATER = 1u;
public static const uint MATERIAL_PARTICLE = 2u;
public static const uint MATERIAL_DIELECTRIC = 3u;

// Entity per-triangle record (48 B). The final lane mirrors TerrainPrim's integer material metadata.
public struct Prim {
    public float4 normal; // xyz = geometric normal, w = per-primitive emission strength
    public float4 tint;
    public uint materialId;
    public uint flags;
    public uint aux0;
    public uint aux1;
};

// Terrain per-triangle record (48 B). The final 16-byte lane contains integer geometry-local metadata;
// shared surface parameters live once in MaterialHeader instead of being copied into every triangle.
public struct TerrainPrim {
    public float4 normal;
    public float4 tint;
    public uint materialId;
    public uint flags;
    public uint aux0;
    public uint aux1;
};

// Compiled material record (80 B). Source-format data has already been decoded into canonical pages;
// texturePage indexes the dedicated canonical page arrays. materialUv maps sprite-local UV into the packed
// page, while albedoUv maps the vanilla atlas rectangle back to sprite-local UV.
public struct MaterialHeader {
    public uint model;
    public uint features;        // low feature bits; bits 24..31 = maximum valid material-page LOD
    public uint texturePage;
    public uint extensionOffset; // zero when no optional extension record is present
    public float4 materialUv; // packed-page uvMin.xy + uvExtent.xy
    public float4 albedoUv;   // vanilla atlas uvMin.xy + inverse uvExtent.xy
    public float4 params;  // roughness, metalness, IOR, transmission
    public float4 average; // whole-sprite linear-input average RGBA for translucent shadow filtering
};

public static const uint MATERIAL_FEATURE_SPEC = 1u;
public static const uint MATERIAL_FEATURE_NORMAL = 2u;
public static const uint MATERIAL_FEATURE_HEURISTIC_EMISSION = 4u;
public static const uint MATERIAL_FEATURE_SSS_THIN = 8u;
public static const uint MATERIAL_FEATURE_STOCHASTIC_ALPHA = 16u;
public static const uint MATERIAL_FEATURE_SSS_AUTHORED = 32u;
// Final HDR emission strength (EMISSIVE_STRENGTH baseline * any JSON override multiplier), baked in Java
// at material-compile time (RtMaterialRegistry) and packed here as a 16-bit fraction of the max — every
// emissive material carries a value (0 for non-emissive), not just resource-pack-overridden ones, so the
// full features word's spare 16 bits (8..23) go to it instead of the 8 bits the old override-only field used.
public static const uint MATERIAL_EMISSION_STRENGTH_SHIFT = 8u;
public static const uint MATERIAL_EMISSION_STRENGTH_MASK = 65535u;
public static const float MATERIAL_MAX_EMISSION_STRENGTH = 32.0;
public static const uint MATERIAL_MAX_LOD_SHIFT = 24u;
public static const uint MATERIAL_MAX_LOD_MASK = 255u;

// Per-section geometry record: packed buffer addresses + per-bucket triangle offsets
// (gl_PrimitiveID restarts at 0 per geometry, so hit shaders re-add triBase[geometryIndex]).
public struct Section {
    public uint64_t primAddr;
    public uint64_t uvAddr;
    public uint triBase[4]; // fixed bucket order: solid/cutout/translucent/water
};

// Entity geometry record: packed buffer addresses, motion, and per-geometry triangle bases. Entity BLAS
// geometry order is opaque/any-hit; PrimitiveIndex restarts at zero for each geometry.
public struct EntityGeom {
    public uint64_t primAddr;
    public uint64_t idxAddr;
    public uint64_t uvAddr;
    public uint64_t dispAddr;
    public float4 rigidDisp;
    public uint triBase[2];
    public uint2 reserved;
};

// TLAS instance-custom-index encoding + terrain geometry buckets (shared by rahit/rchit).
public static const uint ENTITY_BIT = 0x800000u;
public static const uint PARTICLE_BIT = 0x400000u; // particles share the entity cutout path
public static const uint WEATHER_RAIN_FLAG = 1u << 29u; // particle prim: use neutral rain color
public static const uint RAIN_SPLASH_FLAG = 1u << 28u; // rain-time water droplet: neutral spray
public static const uint WEATHER_SNOW_FLAG = 1u << 27u; // snowflakes: softly lit blue-grey
public static const uint ENTITY_LIGHTNING_FLAG = 1u << 26u; // untextured vertex-colour emission
public static const uint IDX_MASK = 0x3FFFFFu;     // low 22 bits = geom-table index
public static const uint BUCKET_CUTOUT = 1u;
public static const uint BUCKET_TRANSLUCENT = 2u;
public static const uint BUCKET_WATER = 3u;

public uint packHalf2(float2 v) {
    return packHalf2x16(v);
}

public float2 unpackHalf2(uint p) {
    return unpackHalf2x16ToFloat(p);
}

public float2 octEncode(float3 direction) {
    float3 n = direction / max(abs(direction.x) + abs(direction.y) + abs(direction.z), 1.0e-20);
    float2 signNotZero = float2(n.x >= 0.0 ? 1.0 : -1.0, n.y >= 0.0 ? 1.0 : -1.0);
    float2 oct = n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * signNotZero;
    return oct * 0.5 + 0.5;
}

public float3 octDecode(float2 encoded) {
    float2 oct = encoded * 2.0 - 1.0;
    float3 n = float3(oct, 1.0 - abs(oct.x) - abs(oct.y));
    if (n.z < 0.0) {
        float2 signNotZero = float2(n.x >= 0.0 ? 1.0 : -1.0, n.y >= 0.0 ? 1.0 : -1.0);
        n.xy = (1.0 - abs(n.yx)) * signNotZero;
    }
    return normalize(n);
}

public uint packUnorm16x2(float2 v) {
    uint2 q = uint2(round(clamp(v, 0.0, 1.0) * 65535.0));
    return q.x | (q.y << 16u);
}

public float2 unpackUnorm16x2(uint p) {
    return float2(p & 0xffffu, p >> 16u) / 65535.0;
}

// Use an even scale so the octahedral midpoint represents zero exactly.
// This keeps axis-aligned block faces exact when testing grazing rays.
public uint packMappedGlassFace(float3 face) {
    uint2 q = uint2(round(octEncode(face) * 65534.0));
    return q.x | (q.y << 16u);
}

public float3 unpackMappedGlassFace(uint packed) {
    return octDecode(float2(packed & 0xffffu, packed >> 16u) / 65534.0);
}

// Zero-bloat opaque geometric normal packed into payload.iorTransmission / PackedPrimaryHit.surf1.w.
// Even scale 16382.0 represents all 6 axis-aligned block normals bit-identically; low 3 bits == 7u
// keeps it mathematically disjoint from 0u and fgMirrorPlaneKey (whose face bits are always 1..6).
public uint packOpaqueGeoNormal(float3 geoN) {
    uint2 q = uint2(round(octEncode(geoN) * 16382.0));
    return (q.x << 18u) | (q.y << 4u) | 7u;
}

public float3 unpackOpaqueGeoNormal(uint packed, float3 fallback) {
    if ((packed & 7u) != 7u) return fallback;
    float2 oct = float2((packed >> 18u) & 0x3FFFu, (packed >> 4u) & 0x3FFFu) * (1.0 / 16382.0);
    return octDecode(oct);
}

// Match Pass B's stored half normal even when the guide's payload arithmetic
// retains the unrounded value. Round the magnitude, then restore its sign.
public float roundOpticalNormalComponent(float value) {
    uint bits = asuint(value);
    uint magnitude = bits & 0x7fffffffu;
    uint signBit = bits & 0x80000000u;
    if (magnitude >= 0x38800000u) {
        uint rounded = (magnitude + 0xfffu + ((magnitude >> 13u) & 1u)) & 0x7fffe000u;
        return asfloat(signBit | rounded);
    }
    float scaled = abs(value) * 16777216.0;
    uint lower = uint(scaled);
    float fraction = scaled - float(lower);
    if (fraction > 0.5 || (fraction == 0.5 && (lower & 1u) != 0u)) lower++;
    return asfloat(signBit | asuint(float(lower) / 16777216.0));
}

// Keep the same low western sun attenuation in the direct compute and
// indirect ray generation programs. This does not change the visible disc.
public float3 surfaceSunlight(WorldPush world) {
    float y = world.sunDir.y;
    float west = smoothstep(0.0, 0.8, -world.sunDir.x);
    float setting = 1.0 - smoothstep(0.0, 0.49, y);
    float warmPath = west * (1.0 - saturate(world.weather.x));
    float transmission = 1.0 - 0.985 * setting * warmPath;
    // Only a fraction of the solar disc reaches horizontal terrain at dusk.
    // Never release the sunset attenuation back to full strength below zero.
    float solar = smoothstep(-0.014, 0.058, y);
    float noon = smoothstep(0.20, 0.63, y) * (1.0 - saturate(world.weather.x + world.weather.y));
    return world.lightRadiance.xyz * world.lightingScale.y * (y > -0.05 ? solar * transmission * (1.0 + 0.54 * noon * world.daylight.x) : 1.0);
}

public static const uint WATER_SYSTEM_V05 = 2u;
public static const uint WATER_CAUSTICS_PHOTONS = 1u;
public static const uint WATER_CAUSTICS_ANALYTIC = 2u;

// Decode live water wave-density (0..2, default 1.0) and vertical heave amplitude (0..2.5,
// default 1.0) from WorldPush.waterWaveShape. Bit 31 marks an explicit value so (0.0, 0.0)
// remains distinct from an uninitialized 0u struct.
public float worldWaterWaveDensity(uint packed) {
    if ((packed & 0x80000000u) == 0u) return 1.0;
    return clamp(float(packed & 0x7FFFu) * 1.0e-4, 0.0, 2.0);
}

public float worldWaterWaveHeave(uint packed) {
    if ((packed & 0x80000000u) == 0u) return 1.0;
    return clamp(float((packed >> 15u) & 0xFFFFu) * 1.0e-4, 0.0, 2.5);
}

// Encode per-hit SSS strength [0..1], thin-vs-volumetric flag, and chromatic tint mode (0..3) into
// payload.emissionSss.y (half) with zero payload/PackedPrimaryHit size increase. Zero stays exact 0.0.
public float encodePayloadSss(float sss, bool isThin, uint tintMode) {
    if (sss <= 0.001) return 0.0;
    uint bucket = (isThin ? 4u : 0u) | (tintMode & 3u);
    return float(bucket) * 2.0 + clamp(sss * 0.995, 0.008, 0.995);
}

public float decodeSssStrength(float encoded) {
    if (encoded <= 0.0) return 0.0;
    uint bucket = min(uint(floor(encoded * 0.5)), 7u);
    return saturate((encoded - float(bucket) * 2.0) * (1.0 / 0.995));
}

public bool decodeSssThin(float encoded) {
    if (encoded <= 0.0) return false;
    return (min(uint(floor(encoded * 0.5)), 7u) & 4u) != 0u;
}

public uint decodeSssTintMode(float encoded) {
    if (encoded <= 0.0) return 0u;
    return min(uint(floor(encoded * 0.5)), 7u) & 3u;
}

// Live SSS settings carried in reserved fogExposureOrigin.w (strength 0..2) and fogExposureDims.w
// (bit 31 explicit flag | bit 0 enabled | bits 1..2 quality 0..2). Legacy zero structs default cleanly.
public float worldSssStrength(WorldPush world) {
    uint bits = uint(world.fogExposureDims.w);
    if ((bits & 0x80000000u) == 0u) return 0.5;
    if ((bits & 1u) == 0u) return 0.0;
    return clamp(world.fogExposureOrigin.w, 0.0, 2.0);
}

public uint worldSssQuality(WorldPush world) {
    uint bits = uint(world.fogExposureDims.w);
    if ((bits & 0x80000000u) == 0u) return 0u;
    return (bits >> 1u) & 3u;
}
