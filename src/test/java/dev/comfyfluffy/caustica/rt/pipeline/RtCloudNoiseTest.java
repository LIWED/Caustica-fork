package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtCloudNoiseTest {
    @Test
    void horizontalCurlHasNoSourcesOrSinksAcrossWraps() {
        float d = 1f / RtCloudNoise.SIZE;
        double energy = 0;
        for (int i = 0; i < 512; i++) {
            float x = (i * 43 % 67) * d, y = (i * 17 % 61) * d, z = (i * 13 % 71) * d;
            float dx = RtCloudNoise.sample(x + d, y, z, 2) - RtCloudNoise.sample(x - d, y, z, 2);
            float dz = RtCloudNoise.sample(x, y, z + d, 3) - RtCloudNoise.sample(x, y, z - d, 3);
            assertEquals(0f, dx + dz, 2e-6f);
            energy += dx * dx + dz * dz;
        }
        assertTrue(energy > 0.1);
    }

    @Test
    void fieldRepeatsAcrossPositiveAndNegativeTextureWraps() {
        for (int c = 0; c < 4; c++) {
            for (int i = 0; i < 80; i++) {
                float x = (i * 13 % 97) / 64.0f - 0.5f;
                float y = (i * 17 % 71) / 64.0f;
                float z = (i * 23 % 113) / 64.0f;
                float expected = RtCloudNoise.sample(x, y, z, c);
                assertTrue(Float.isFinite(expected) && expected >= 0 && expected <= 1);
                assertEquals(expected, RtCloudNoise.sample(x + 2, y - 3, z + 1, c), 0.00001f,
                        "The generated volume must tile in every dimension, including negative coordinates");
            }
        }
    }

    @Test
    void fieldIsContinuousAcrossTheTextureSeam() {
        for (int c = 0; c < 4; c++) {
            for (int i = 0; i < 20; i++) {
                float y = i * 0.047f, z = i * 0.031f;
                assertEquals(RtCloudNoise.sample(-0.00001f, y, z, c),
                        RtCloudNoise.sample(0.00001f, y, z, c), 0.003f);
                assertEquals(RtCloudNoise.sample(y, -0.00001f, z, c),
                        RtCloudNoise.sample(y, 0.00001f, z, c), 0.003f);
                assertEquals(RtCloudNoise.sample(y, z, -0.00001f, c),
                        RtCloudNoise.sample(y, z, 0.00001f, c), 0.003f);
            }
        }
    }

    @Test
    void rgbaVolumeIsDeterministicAndContainsUsableVariation() {
        byte[] first = RtCloudNoise.generate();
        assertEquals(64 * 64 * 64 * 4, first.length);
        assertArrayEquals(first, RtCloudNoise.generate());
        for (int channel = 0; channel < 4; channel++) {
            int min = 255, max = 0;
            long sum = 0;
            for (int i = channel; i < first.length; i += 4) {
                int sample = Byte.toUnsignedInt(first[i]);
                min = Math.min(min, sample);
                max = Math.max(max, sample);
                sum += sample;
            }
            double mean = sum / (double) (first.length / 4);
            assertTrue(max - min > 80, "Channel " + channel + " cannot be constant or nearly constant");
            assertTrue(mean > 50 && mean < 205, "Channel " + channel + " must retain empty and filled regions");
        }
    }
}
