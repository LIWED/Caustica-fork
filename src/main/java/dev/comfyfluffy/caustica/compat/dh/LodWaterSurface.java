package dev.comfyfluffy.caustica.compat.dh;

/** Shared flat-water placement for the pinned vanilla and DH vertex contracts. */
final class LodWaterSurface {
    // Source fluid amount8 /9, followed by FluidRenderer's top-face epsilon.
    static final float TOP_HEIGHT=8f/9f-.001f;
    static final float LOWERING=1f-TOP_HEIGHT;
    private LodWaterSurface() {}
    static float alignedY(float localY,int material){return material==12?localY-LOWERING:localY;}
}
