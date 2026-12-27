# DH Column Reflection Implementation Plan

Use `executing-plans` in the isolated build snapshot. Work on the local DH integration branch.

**Goal** Recover actual DH surfaces when the first reflection from distant water misses.

**Architecture** Keep the current opaque column grid. Attach packed colour and light data from the same DH column spans and publish it in available grid space. Use the column ray only after the ordinary reflection misses.

## Material data

- [x] Add tests in `RtLodShadowGridTest.java` for two coloured spans, the absent-colour sentinel and the existing grid size limit. For the limit case, supply exactly `4 * (4 + 1 + 4 + volume.words())` bytes to a single tile and assert that word 3 is zero and its shadow page still exists.
- [x] Add `LodShadowVolume.sample(int, Column, ReflectionMaterial)`. The callback returns a packed surface word for the original interval. Store bottom validity in bit 28 and uniform sides in bit 29. Encode RGB565 in bits 0–15, material in 16–19, sky and block light in 20–27. Preserve zero as no eligible surface.
- [x] Fill the callback in `DhLodMeshes.shadowColumns` from `RenderDataPointUtil` for detail-zero spans. Interior trimmed planes have no bottom material. Sides require complete coverage by a consistent colour, material and light word. Emitting or transparent data yields no fallback material.
- [x] In `RtLodShadowGrid`, let header word 3 point to a parallel tile-offset table when colours fit. Use the old geometry budget first. Within spare space publish closer exact pages with accepted-footprint retention. Use `RtLodCut.Plan.selectionX/Z` for the sort and keep the existing memory ceiling.

## Ray path

- [x] Add a Slang CPU test that checks first entry distance and the outward normal. Use a unit column at x/z 4, an occupied range [10,12), and an upward ray starting at y=5. Expect a downward normal, distance 5.02, and the supplied surface word. Cover the nearest of both spans, missing material, trimmed bottoms and near ownership.
- [x] Share the existing DDA in `lod_shadow_math.slang`, keeping shadow traversal behavior. In reflection mode select the nearest interval entry and require its recorded material. Share the GPU reader from `native_surface.slang`.
- [x] After the existing reflection misses, verify its native DH water origin in `native_surface.slang`. Set its material, normal and distance for guide and radiance paths. Record the column source in the optical probe.
- [x] Run the Java and Slang controls and replay the captured rays with the new geometric path.
- [ ] Verify the native materials on runtime readback when the client is available.

## Delivery

- [x] Build the full JAR with the existing offline Gradle script. Validate the archive, all shader binaries and the native libraries.
- [ ] Update the project, changelog and bug records. Commit scoped changes to `codex/dh-integration` and verify the build against the commit.
- [x] Deploy to the existing test profile after process exit. Confirm the installed SHA and retain the prior diagnostic package.
