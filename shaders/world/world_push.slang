// Shared Vulkan Uniform Buffer binding for per-frame WorldPush data across RT stages.
// Kept separate from world_core.slang so hit/miss shaders can read UBO fields via GPU constant
// cache without pulling raygen-only acceleration-structure or guide storage-image bindings.
module world_push;

import world_common;

[[vk::binding(12, 0)]] public ConstantBuffer<WorldPush> worldPush;
