package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;

/** Spectral light at representative heights, evaluated per frame, never per cloud sample. */
final class RtCloudLighting {
    private RtCloudLighting() {}

    static Float4 layer(Float4 sun, Float4 moon, float referenceY, int layer, float warmth) {
        // Map compressed game decks into the sky model, whose observer is at 2 km.
        double altitude = Math.max(2100, 2000 + 8 * (referenceY - 192) +
                switch (layer) { case 0 -> 700; case 1 -> 2900; default -> 5300; });
        float[] t = new float[3];
        // Geometric horizon with a small penumbra. The highest layer fades
        // before the switch to moonlight, so the probe direction can flip safely.
        float dip = (float) Math.sqrt(2 * altitude / 6371000);
        float edge = -Math.min(0.049f, dip);
        if (sun.y() > edge) {
            transmittance(sun.x(), sun.y(), sun.z(), altitude, t);
            float power = 21f * smooth(edge, edge + 0.016f, sun.y());
            float gold = warmth * (1f - smooth(0.07f, 0.34f, sun.y()));
            float amber = gold * smooth(0.02f, 0.115f, sun.y());
            return new Float4(power * t[0] * (1 + 0.48f * gold + 0.22f * amber),
                    power * t[1] * (1 + 0.07f * gold + 0.23f * amber),
                    power * t[2] / (1 + 0.95f * gold + 1.30f * amber), 1f);
        }
        // Match moonDisc: phase zero is full, phase four is new.
        float lit = (float) (0.5 + 0.5 * Math.cos(moon.w() * Math.PI / 4));
        float power = 0.13f * (0.15f + 0.85f * lit) * smooth(-edge, 0.22f, -sun.y())
                * smooth(edge, edge + 0.016f, moon.y());
        if (power <= 0f) return new Float4(0f, 0f, 0f, 0f);
        transmittance(moon.x(), moon.y(), moon.z(), altitude, t);
        return new Float4(0.30f * power * t[0], 0.36f * power * t[1], 0.55f * power * t[2], 0f);
    }

    private static float smooth(float a, float b, float x) {
        float v = Math.clamp((x - a) / (b - a), 0f, 1f);
        return v * v * (3f - 2f * v);
    }

    // Match sky_atmosphere.slang's eight-step extinction to space.
    static void transmittance(float dx, float dy, float dz, double altitude, float[] out) {
        final double planetR = 6371000.0, atmosR = 6471000.0;
        final double[] rayBeta = {5.5e-6, 13.0e-6, 22.4e-6};
        final double mieBeta = 21.0e-6 * 1.1;
        final double[] ozoneBeta = {0.650e-6, 1.881e-6, 0.085e-6};
        final double oy = planetR + altitude;
        // Larger root of ray vs atmosphere sphere, origin (0, oy, 0).
        double b = oy * dy;
        double tEnd = -b + Math.sqrt(Math.max(b * b - (oy * oy - atmosR * atmosR), 0.0));
        double seg = tEnd / 8.0;
        double odR = 0.0, odM = 0.0, odO = 0.0;
        for (int i = 0; i < 8; i++) {
            double t = seg * (i + 0.5);
            double px = dx * t, py = oy + dy * t, pz = dz * t;
            double h = Math.sqrt(px * px + py * py + pz * pz) - planetR;
            odR += Math.exp(-h / 8000.0) * seg;
            odM += Math.exp(-h / 1200.0) * seg;
            odO += Math.max(0.0, 1.0 - Math.abs(h - 25000.0) / 15000.0) * seg;
        }
        for (int i = 0; i < 3; i++) {
            out[i] = (float) Math.exp(-(rayBeta[i] * odR + mieBeta * odM + ozoneBeta[i] * odO));
        }
    }
}
