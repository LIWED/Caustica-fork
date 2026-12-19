// Minimal shadow / sky-visibility miss (SBT miss index 2). Only flips the miss marker so
// visibility() recovers transmittance accumulated by world_shadow.rahit on a minimal ShadowPayload.
import world_common;

[shader("miss")]
void main(inout ShadowPayload payload) {
    payload.missed = 1.0h;
}
