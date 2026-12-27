package dev.comfyfluffy.caustica.compat.dh;

/** Interpretation and placement of DH water-tagged surfaces. */
final class LodWaterSurface {
    static final int WATER = 12;
    // Source fluid amount8 /9, followed by FluidRenderer's top-face epsilon.
    static final float TOP_HEIGHT=8f/9f-.001f;
    static final float LOWERING=1f-TOP_HEIGHT;
    private LodWaterSurface() {}
    // DH's water tag also labels fully opaque meshes of water-bearing blocks such as kelp.
    static int surfaceMaterial(int material, int alpha) {
        return material == WATER && alpha == 255 ? 0 : material;
    }

    static float alignedY(float localY, int material) { return material == WATER ? localY - LOWERING : localY; }
}
