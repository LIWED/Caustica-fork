// Builds an L2-resident presampled global light pool once per frame before Pass B so pixels avoid
// scattered alias-table + Light buffer pointer chases for global RIS candidates.
import world_common;
import light_common;

struct PresamplePush {
    uint64_t worldPushAddr;
    uint64_t lightBufAddr;
    uint64_t lightAliasAddr;
    uint64_t poolAddr;
};

[[vk::push_constant]] PresamplePush pc;

uint presampleHash(uint x) {
    uint state = x * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

[shader("compute")]
[numthreads(64, 1, 1)]
void main(uint3 dispatchThreadId : SV_DispatchThreadID) {
    uint idx = dispatchThreadId.x;
    if (idx >= GLOBAL_LIGHT_POOL_SIZE || pc.worldPushAddr == 0 || pc.lightBufAddr == 0 || pc.poolAddr == 0) {
        return;
    }
    WorldPush wp = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
    if (wp.lightCount == 0u) {
        return;
    }

    uint h = presampleHash(idx ^ presampleHash(wp.frameIndex) ^ 0x9e3779b9u);
    float u01 = float(h >> 8u) * (1.0 / 16777216.0);
    uint li = selectGlobalLightIndex(pc.lightAliasAddr, wp.lightCount, u01);
    Light lg = ConstPtr<Light>(pc.lightBufAddr)[li];

    float3 halfU = lightHalfU(lg);
    float3 halfV = lightHalfV(lg);
    float3 crossUV = lightSignedCrossUV(halfU, halfV, lg.section);
    float lenUV = length(crossUV);
    float area = 4.0 * lenUV;
    float3 le = lightRadiance(lg);
    float power = lightPower(le, area);

    PresampledLight entry;
    entry.pos = lg.pos + wp.lightRebase.xyz;
    entry.area = area;
    entry.normal = lenUV > 0.0 ? crossUV / lenUV : float3(0.0, 1.0, 0.0);
    entry.globalPdf = pc.lightAliasAddr != 0
            ? power * wp.lightRebase.w
            : 1.0 / float(wp.lightCount);
    entry.le = le;
    entry.power = power;
    entry.halfUxy = lg.halfUxy;
    entry.halfUzVx = lg.halfUzVx;
    entry.halfVyz = lg.halfVyz;
    entry.section = lg.section;
    DevicePtr<PresampledLight>(pc.poolAddr)[idx] = entry;
}
