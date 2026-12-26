package dev.comfyfluffy.caustica.rt.pipeline;

/**
 * Original low-cloud cross sections. The height/radius axes and channel
 * convention follow HanPi Volume Cloud by AshenOneArt.
 * https://github.com/AshenOneArt/HPVolumeCloud
 */
final class RtCloudProfiles {
    static final int SIZE = 128;

    private RtCloudProfiles() {}

    static byte[] generate() {
        byte[] table = new byte[SIZE * SIZE * 4];
        for (int x = 0; x < SIZE; x++) {
            double h = (double) x / (SIZE - 1);
            // Build a soft skirt, a dome, a more upright column, and a
            // storm crown spreading laterally above a pinched waist.
            double foot = smooth(0, .105, h);
            double dome = .87 - .49 * smooth(.21, .96, h);
            double column = .78 - .15 * smooth(.18, .53, h) - .21 * smooth(.68, 1, h);
            double anvil = .78 - .22 * smooth(.20, .52, h) + .39 * smooth(.56, .82, h);
            for (int y = 0; y < SIZE; y++) {
                double r = (double) y / (SIZE - 1);
                int offset = (y * SIZE + x) * 4;
                table[offset] = channel(foot, h, r, dome, .55, .91);
                table[offset + 1] = channel(foot, h, r, column, .80, 1);
                table[offset + 2] = channel(foot, h, r, anvil, .88, 1);
                double edge = smooth(.03, .40, h) * (.48 + .52 * smooth(.20, .82, r));
                table[offset + 3] = (byte) Math.round(255 * edge);
            }
        }
        return table;
    }

    private static byte channel(double foot, double h, double r, double width, double shoulder, double top) {
        double side = 1 - smooth(width - .23, Math.min(1, width + .11), r);
        return (byte) Math.round(255 * foot * side * (1 - smooth(shoulder, top, h)));
    }

    private static double smooth(double lo, double hi, double value) {
        double t = Math.clamp((value - lo) / (hi - lo), 0., 1.);
        return t * t * (3 - 2 * t);
    }
}
