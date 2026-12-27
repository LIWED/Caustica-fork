// Minimal miss record for reflection/refraction guide probes and camera rain queries.
// Guide rays consume only hit-vs-miss state; fixed sky guide values are supplied by raygen.
// Note shadow visibility uses dedicated shadow.rmiss (MISS_SHADOW) with ShadowPayload instead.
import world_common;

[shader("miss")]
void main(inout Payload payload) {
    // Preserve hitT: guide payloads seed the -1 miss sentinel, and camera rain queries accumulate
    // optical depth across hits in hitT.
    payload.normal = half3(0.0h, 0.0h, 0.0h);
    payload.flags = 0u;
}
