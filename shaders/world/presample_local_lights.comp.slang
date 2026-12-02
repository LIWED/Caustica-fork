// Builds a compact L2-resident presampled uint32 light index pool per populated LightGridCell
// once per frame before Pass B so pixels replace LightGridSpan -> LightLocalAlias pointer chases
// with a single uint32 load.
import world_common;
import light_common;

struct LocalPresamplePush {
    uint64_t worldPushAddr;
    uint64_t lightLocalAliasAddr;
    uint64_t lightGridSpanAddr;
    uint64_t cellPoolSpanAddr;
    uint64_t cellPoolAddr;
    uint     pooledCellCount;
    uint     reserved;
};

[[vk::push_constant]] LocalPresamplePush pc;

[shader("compute")]
[numthreads(CELL_LIGHT_POOL_SIZE, 1, 1)]
void main(uint3 groupId : SV_GroupID, uint3 localId : SV_GroupThreadID) {
    uint poolSlot = groupId.x;
    uint slot = localId.x;
    if (poolSlot >= pc.pooledCellCount || pc.worldPushAddr == 0 || pc.lightLocalAliasAddr == 0
            || pc.lightGridSpanAddr == 0 || pc.cellPoolSpanAddr == 0 || pc.cellPoolAddr == 0) {
        return;
    }

    uint packedSpan = ConstPtr<uint>(pc.cellPoolSpanAddr)[poolSlot];
    uint spanCount = packedSpan >> 24u;
    if (spanCount == 0u) {
        return;
    }

    uint frameIndex = ConstPtr<WorldPush>(pc.worldPushAddr)[0].frameIndex;
    uint seed = presampleHash(((poolSlot << CELL_LIGHT_POOL_SHIFT) ^ slot)
            ^ presampleHash(frameIndex) ^ 0x85ebca6bu);

    // Match selectLightGridSpanLight -> selectSectionLight identically so pool slots remain an
    // exact Monte Carlo draw from the cell's normalized local proposal distribution.
    uint lightCount;
    uint firstLight = selectGridSpanSection(pc.lightGridSpanAddr, packedSpan,
            presampleFloat01(seed), lightCount);
    uint lightIndex = firstLight;
    if (lightCount > 1u) {
        lightIndex = selectSectionLightIndex(pc.lightLocalAliasAddr, firstLight, lightCount,
                presampleFloat01(seed));
    }
    DevicePtr<uint>(pc.cellPoolAddr)[(poolSlot << CELL_LIGHT_POOL_SHIFT) + slot] = lightIndex;
}
