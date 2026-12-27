# Controlled DH pack fixtures

These binary buffers contain our chosen numeric inputs serialized by the unmodified official
`DistantHorizons-3.3.0-26.2-fabric-neoforge.jar` (SHA-256
`8cd6c5926766962cf817609b91e01a616ce5b639ef95cc5856c1dfcbdd9f3f9d`). They contain no game-world
capture, texture assets or copied implementation. The original reflection harness is
`build/dh-rt/material-proof/DhPackedMaterialProof.java`; production decoder proof is
`build/dh-rt/decoder-checks/LodMeshDecoderCheck.java` in the containing checkout.

- `six-quads.bin`: six directions, local origin (10,20,30), width4/height6, colorARGB `ff806040`,
  material2, sky3/block11, tile1234; opaque. SHA-256 `2187b8b65856a6cf49a465f862fa10a582455880bd9233937e24981d9d3c2516`.
- `grass-gradient.bin`: NORTH quad, `FADE_TO_DIRT`; upper shaded grass ARGB `ff50a040`, lower dirt
  from `ff806040` with shade0.8, material13; opaque. SHA-256
  `29392f35eecc67f9f0a5cd0767ebd611f94730cb61a6a0dbae4dcc31055f7c54`.
- `water-quad.bin`: UP quad, local (65520,65534,32768), width4/height6, ARGB `60804020`, material12,
  sky3/block11, tileabcd; transparent. This tests unsigned coordinates and real X/Z micro bits.
  SHA-256 `45ce5f6932f6a41930ceb8d84580d06e8116f02eda01c30962cc91c1352a4bd2`.
