# DH Geometry Handoff Implementation Plan

**Goal** Keep reflections and shadows covered while a DH mesh is replaced by a mesh with the same world footprint.

**Architecture** Preserve the current planner's desired list. During a native-surface frame an accepted and still usable BLAS can cover its exact footprint while its positive-size successor is pending. Mark that instance for secondary rays and give the current successor priority when it becomes ready.

## Planner

- [x] Extend the planner entry point with a set of eligible predecessor tokens. The existing entry points supply an empty set.
- [x] Add regression cases in `RtLodCutTest` for the pending replacement, a superseded plan, atomic swap, world reset, genuine empty replacement, coarse parents and resource pressure.
- [x] Build a footprint map from the last accepted publication and eligible predecessor tokens. After adding every ready target, apply an exact-footprint predecessor to waiting positive-size targets within the existing node and triangle limits. Follow with ordinary ready fallback.
- [x] Check the cache identity includes the supplied predecessor set and that committed preferences belong to current targets.

## Real scene and rays

- [x] In `RtLodScene.prepare`, keep predecessor eligibility to the current source epoch and last accepted publication on frames with complete native camera data. Run the existing near-filter proof validation before calculating usable predecessors. Schedule and retry current leaves as before. Under allocation pressure release optional predecessors from publication and retire them after their last graphics use.
- [x] Keep the existing LOD instance mask for current geometry. Give a retained BLAS bit 0x10. Include this bit for secondary, shadow and camera continuation rays, including the transmission guides. Keep camera primary, standalone first-person and rain query behavior.
- [x] Expose the actual secondary-only flag in the existing shadow and reflection packet.

## Verification

- [x] Verify the new handoff regression fails on the previous planner. Run the full suite, verify the effective ray masks and replay temporary not-ready successors from the two recorded catalogs.
- [x] Build and validate all shader binaries and activate the test package after checking the client has exited.
- [x] Prepare the project, bug and changelog records in the scoped local integration commit.
- [ ] Compare the first secondary-only frame and its replacement in the test world. Acceptance remains the visible continuity of the same shoreline while moving.
