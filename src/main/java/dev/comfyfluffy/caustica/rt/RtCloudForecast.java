package dev.comfyfluffy.caustica.rt;

/** Cloud evolution in game time. Never feed this moisture back to rain,
 * snow, runoff, water ripples, server weather or lightning entities. */
final class RtCloudForecast {
    record State(float coverage, float rainOffset, float thunderOffset,
                 float opening, float flash, float azimuth) {}

    private Object world;
    private long lastTick;
    private final Trail rain = new Trail();
    private final Trail thunder = new Trail();

    private static final class Trail {
        private float peak;
        private long end;
        float update(long tick, float input, int ticks, boolean reset) {
            float age = (float)(tick - end) / Math.max(1,ticks);
            float retained = peak * (1 - smooth(age));
            if (reset || ticks == 0 || input >= retained) {
                peak = input;
                end = tick;
                return input;
            }
            return retained;
        }
    }

    private static float smooth(float t) {
        t = Math.clamp(t,0,1);
        return t*t*(3-2*t);
    }

    void clear() { world = null; }

    State update(Object level, long tick, float partial, float amount, float precipitation, float storm,
                 boolean variable, int clearSeconds, float nativeFlash, boolean hideFlashes) {
        boolean reset = level != world || world == null;
        world = level;
        lastTick = reset ? tick : Math.max(tick,lastTick);
        float wet = rain.update(lastTick,precipitation,20*clearSeconds,reset);
        float charged = thunder.update(lastTick,storm,10*clearSeconds,reset);

        // Two incommensurate weather bands. Keep the user control as a scale,
        // including a true zero. Clear and rainy periods have distinct ranges.
        double seconds = (lastTick + (double)partial)/20;
        float signal = (float)(.5 + .32*Math.sin(seconds*.031) + .18*Math.sin(seconds*.017+1.3));
        float strength = variable ? smooth(signal) : 1;
        float dryScale = variable ? .60f + .58f*strength : 1;
        float rainScale = variable ? .36f + .74f*strength : 1;
        float coverage = Math.clamp(amount * (dryScale + (rainScale-dryScale)*wet),0,2);
        float moisture = wet * (.40f + .60f*strength);
        // Require real antecedent rain and a substantial remaining cloud bank.
        float clearing = wet > precipitation ? smooth((rain.peak-.40f)/.40f) : 0;
        float opening = clearing * smooth((wet-.10f)/.35f) * smooth((.995f-wet)/.20f)
                      * (1-smooth(precipitation/.20f)) * smooth((coverage-.30f)/.42f)
                      * smooth((moisture-.15f)/.40f);
        // Distant sheet lightning only. Native strikes still control the bolt.
        long cycle = Math.floorDiv(lastTick,320L);
        long hash = cycle*0x9e3779b97f4a7c15L;
        hash ^= hash >>> 31;
        double age = (Math.floorMod(lastTick,320L) + (double)partial - 60 - (hash & 127))/20;
        float pulse = age < 0 || age >= .65 ? 0 : smooth((float)age/.08f) * (float)Math.exp(-5*age);
        float flash = hideFlashes ? 0 : Math.max(nativeFlash * storm, pulse * smooth((storm-.40f)/.46f));
        return new State(coverage,moisture-precipitation,charged-storm,opening,flash,
                (float)((hash >>> 40) * (Math.PI*2 / 16777216)));
    }
}
