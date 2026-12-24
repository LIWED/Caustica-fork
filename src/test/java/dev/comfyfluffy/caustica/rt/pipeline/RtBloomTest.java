package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RtBloomTest {
    @Test
    void upsampleWeightsConserveTotalEnergyAcrossAllQualityTiers() {
        for (int quality = 0; quality <= 2; quality++) {
            int levels = RtBloom.levelCountForQuality(quality);
            // Simulate progressive bottom-up merge of unit energy across all mip levels.
            double[] levelContribution = new double[levels];
            levelContribution[levels - 1] = 1.0;
            for (int k = levels - 2; k >= 0; k--) {
                float[] w = RtBloom.upsampleWeights(k, levels, RtBloom.LEVEL_DECAY);
                assertEquals(1.0, (double) w[0] + (double) w[1], 1e-6,
                        "fine + coarse weights must sum to 1 at level " + k);
                for (int j = k + 1; j < levels; j++) {
                    levelContribution[j] *= w[1];
                }
                levelContribution[k] = w[0];
            }
            double total = 0.0;
            for (int k = 0; k < levels; k++) {
                total += levelContribution[k];
                if (k > 0) {
                    double ratio = levelContribution[k] / levelContribution[k - 1];
                    assertEquals(RtBloom.LEVEL_DECAY, ratio, 1e-5,
                            "geometric decay mismatch between level " + (k - 1) + " and " + k);
                }
            }
            assertEquals(1.0, total, 1e-5, "energy conservation violated for quality " + quality);
        }
    }

    @Test
    void bloomMixAndMipDimensionsStayBounded() {
        assertEquals(0.0f, RtBloom.bloomMixForStrength(0.0f));
        assertEquals(0.0f, RtBloom.bloomMixForStrength(-0.5f));
        assertEquals(0.11f, RtBloom.bloomMixForStrength(1.0f), 1e-6f);
        assertTrue(RtBloom.bloomMixForStrength(2.0f) <= 0.36f);
        assertEquals(4, RtBloom.levelCountForQuality(0));
        assertEquals(6, RtBloom.levelCountForQuality(1));
        assertEquals(7, RtBloom.levelCountForQuality(2));

        int[] half = RtBloom.mipDimensions(2560, 1440, 0);
        assertEquals(1280, half[0]);
        assertEquals(720, half[1]);

        int[] tiny = RtBloom.mipDimensions(32, 18, RtBloom.MAX_LEVELS - 1);
        assertEquals(1, tiny[0]);
        assertEquals(1, tiny[1]);
    }
}
