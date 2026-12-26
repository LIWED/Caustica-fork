package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtCloudNoiseTest {
    @Test
    void bakedDetailIsPeriodicIndependentAndReproducible() throws java.io.IOException {
        byte[] raw = RtCloudNoise.generateDetail();
        assertEquals(64 * 64 * 64 * 4, raw.length);
        try (var stream = RtCloudNoise.class.getResourceAsStream("/caustica/rt/cloud_detail.rgba")) {
            assertNotNull(stream);
            assertArrayEquals(raw, stream.readAllBytes());
        }
        for (int c = 0; c < 4; ++c) {
            long sum = 0, square = 0;
            for (int j = c; j < raw.length; j += 4) {
                int v = raw[j] & 255;
                sum += v;
                square += v*v;
            }
            double mean = sum * 4.0 / raw.length;
            assertTrue(mean > 100 && mean < 155);
            assertTrue(square * 4.0 / raw.length - mean*mean > 900);
            for (int other = 0; other < c; ++other) {
                double cross = 0;
                for (int j = 0; j < raw.length; j += 4)
                    cross += ((raw[j + c] & 255) - mean) * (raw[j + other] & 255);
                assertTrue(Math.abs(cross * 4 / raw.length) < 150);
            }
            for (int i = 0; i < 100; ++i) {
                float x = (i * 13 % 97) / 64f, y = (i * 23 % 87) / 64f;
                assertEquals(RtCloudNoise.detail(x, y, -x, c), RtCloudNoise.detail(x+1, y-2, 1-x, c), 2e-5f);
                float d = 1e-5f;
                assertEquals(RtCloudNoise.detail(d,x,y,c), RtCloudNoise.detail(1-d,x,y,c), .004f);
                assertEquals(RtCloudNoise.detail(x,d,y,c), RtCloudNoise.detail(x,1-d,y,c), .004f);
                assertEquals(RtCloudNoise.detail(x,y,d,c), RtCloudNoise.detail(x,y,1-d,c), .004f);
            }
        }
    }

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
