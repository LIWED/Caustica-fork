package dev.comfyfluffy.caustica.rt.terrain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class RtGlassWaterBoundaryTest {
    private static final Path SHADERS = Path.of("shaders", "world");

    @Test
    void fluidCutoutInsetIsPositiveAndMatchesTranslucentInsetScale() {
        assertTrue(RtFluidMesher.FLUID_CUTOUT_INSET > 0.0f && RtFluidMesher.FLUID_CUTOUT_INSET <= 1.0e-3f,
                "Fluid cutout inset must separate coplanar faces without visible gaps");
    }

    @Test
    void dielectricOutsideWaterContractIsWiredAcrossHitGuidesAndRaygen() throws IOException {
        String core = Files.readString(SHADERS.resolve("world_core.slang"));
        String common = Files.readString(SHADERS.resolve("world_common.slang"));
        String medium = Files.readString(SHADERS.resolve("medium.slang"));
        String rchit = Files.readString(SHADERS.resolve("world.rchit.slang"));
        String primary = Files.readString(SHADERS.resolve("world_primary.rgen.slang"));
        String guides = Files.readString(SHADERS.resolve("guides.slang"));
        String rgen = Files.readString(SHADERS.resolve("world.rgen.slang"));
        String psrGlass = Files.readString(SHADERS.resolve("psr_glass.slang"));

        assertTrue(core.contains("public static const float WATER_IOR = 1.333"));
        assertTrue(common.contains("TERRAIN_PRIM_OUTSIDE_WATER = 4u"));
        assertTrue(common.contains("TERRAIN_PRIM_OUTSIDE_AIR = 8u"));
        assertTrue(common.contains("PAYLOAD_DIELECTRIC_OUTSIDE_WATER = 1u << 16u"));
        assertTrue(common.contains("PAYLOAD_DIELECTRIC_OUTSIDE_AIR = 1u << 17u"));

        assertTrue(medium.contains("dielectricOutsideMedium("));
        assertTrue(medium.contains("mediumExit("));

        assertTrue(rchit.contains("TERRAIN_PRIM_OUTSIDE_WATER"));
        assertTrue(rchit.contains("PAYLOAD_DIELECTRIC_OUTSIDE_WATER"));
        assertTrue(rchit.contains("PAYLOAD_DIELECTRIC_OUTSIDE_AIR"));

        assertTrue(primary.contains("dielectricOutsideMedium("));
        assertTrue(primary.contains("mediumExit("));
        assertFalse(primary.contains("mediumPop("),
                "Pass A must route dielectric exits through mediumExit()");

        assertTrue(guides.contains("dielectricOutsideMedium("));
        assertTrue(guides.contains("mediumExit("));
        assertFalse(guides.contains("mediumPop("),
                "Transmission guide traversal must route dielectric exits through mediumExit()");

        assertTrue(rgen.contains("PAYLOAD_DIELECTRIC_OUTSIDE_WATER"));
        assertTrue(rgen.contains("PAYLOAD_DIELECTRIC_OUTSIDE_AIR"));
        assertTrue(rgen.contains("WATER_IOR"));

        assertTrue(psrGlass.contains("PAYLOAD_DIELECTRIC_OUTSIDE_WATER"),
                "Mirror-reflected glass PSR must reject water-backed exits instead of assuming etaT=1");
    }
}
