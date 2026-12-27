package dev.comfyfluffy.caustica.rt.pipeline;

import java.util.Arrays;
import java.util.Random;

/** Offline stylized incompressible plumes. Coordinates are X,Z,altitude.
 * Velocity and tracer evolve on a coarse grid; only the final shape is shipped.
 * This is a shape generator, not a thermodynamic weather forecast. */
final class RtCloudFluid {
    private static final int N = 56, H = 32, PLANE = N*N, COUNT = PLANE*H;
    private static final float DT = .63f;
    // Seed, injection count, horizontal extent, rise, inversion height, wind shear, duration.
    private record Recipe(int seed, int cells, float spread, float lift, float cap, float shear, int steps) {}
    private static final Recipe[] RECIPES = {
            new Recipe(1807, 35, 19, .145f, 14, .62f, 35),
            new Recipe(3109, 18, 12, .34f, 29, .32f, 46),
            new Recipe(5407, 14, 9, .47f, 29, 1.25f, 54)
    };

    private final float[] source = new float[PLANE], flank = new float[PLANE];
    private final float[] divergence = new float[COUNT];
    private float[] pressure = new float[COUNT], scratch = new float[COUNT];
    private float[][] current = new float[4][COUNT], next = new float[4][COUNT];
    private final Recipe recipe;
    private final int kind;

    static byte[] bake(int kind) {
        return new RtCloudFluid(kind).simulate();
    }

    private RtCloudFluid(int kind) {
        this.kind = kind;
        recipe = RECIPES[kind-1];
        var rng = new Random(recipe.seed);
        // Short-lived satellite updrafts break up a storm's lower flanks.
        int satellites = kind == 3 ? 17 : 0;
        for (int plume = 0; plume < recipe.cells + satellites; plume++) {
            boolean satellite = plume >= recipe.cells;
            float a = rng.nextFloat()*6.2831853f;
            float r = plume == 0 ? 0 : (float)StrictMath.sqrt(rng.nextFloat())*recipe.spread;
            if (satellite) r = 9 + 10*rng.nextFloat();
            float x = 27 - (kind == 3 ? 4 : 1) + r*(float)StrictMath.cos(a);
            float z = 28 + r*(float)StrictMath.sin(a)*.83f;
            float radius = (kind == 1 ? 2.5f : 3.1f) + 3.4f*rng.nextFloat();
            float weight = plume == 0 ? 1 : .48f + .5f*rng.nextFloat();
            if (satellite) weight *= .44f;
            for (int j = 1; j < N-1; j++) for (int i = 1; i < N-1; i++) {
                float u = (i-x)/radius, v = (j-z)/radius;
                float kernel = Math.max(0,1-u*u-v*v);
                float[] emit = satellite ? flank : source;
                emit[j*N+i] = Math.max(emit[j*N+i],kernel*weight);
            }
        }
    }

    private static float mix(float a, float b, float t) { return a + (b-a)*t; }

    private static float smooth(float x) {
        x = Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private static float sample(float[] f, float x, float z, float y) {
        x = Math.clamp(x, 0, N-1.001f);
        z = Math.clamp(z, 0, N-1.001f);
        y = Math.clamp(y, 0, H-1.001f);
        int n = (int)y*PLANE + (int)z*N + (int)x;
        float fx = x-(int)x, fz = z-(int)z, fy = y-(int)y;
        float lo = mix(mix(f[n], f[n+1],fx),mix(f[n+N],f[n+N+1],fx),fz);
        n += PLANE;
        return mix(lo,mix(mix(f[n],f[n+1],fx),mix(f[n+N],f[n+N+1],fx),fz),fy);
    }

    private void step(int tick) {
        for (int k=1; k<H-1; k++) {
            float inversion = smooth((k-recipe.cap+4)/4f);
            float shear = recipe.shear * smooth((k-4)/22f);
            float pulse = .82f + .18f*(float)StrictMath.sin(.39*tick);
            for (int j=1; j<N-1; j++) for (int i=1; i<N-1; i++) {
                int n = k*PLANE+j*N+i;
                float x = i-DT*(current[0][n]+shear);
                float z = j-DT*current[1][n];
                float y = k-DT*current[2][n];
                float q = sample(current[3],x,z,y) * (.982f-.13f*inversion);
                if (k <= 5) {
                    float feed = source[j*N+i];
                    if (tick >= recipe.steps-10) feed = Math.max(feed, flank[j*N+i]);
                    q = Math.max(q, feed*pulse);
                }
                next[3][n] = q;
                // Rising tracer spreads beneath the inversion, strongest in the storm.
                float outflow = inversion*q*(kind == 3 ? .145f : .018f);
                next[0][n] = .972f*sample(current[0],x,z,y)+outflow*(i-26);
                next[1][n] = .972f*sample(current[1],x,z,y)+outflow*(j-28);
                next[2][n] = (.967f*sample(current[2],x,z,y)+DT*recipe.lift*q)*(1-.84f*inversion);
            }
        }
        float[][] swap = current;
        current = next;
        next = swap;
        project();
    }

    private void project() {
        float[] u = current[0], v = current[1], w = current[2];
        Arrays.fill(pressure,0);
        for (int k=1; k<H-1; k++) for (int j=1; j<N-1; j++) for (int i=1; i<N-1; i++) {
            int n = k*PLANE+j*N+i;
            divergence[n] = .5f*(u[n+1]-u[n-1]+v[n+N]-v[n-N]+w[n+PLANE]-w[n-PLANE]);
        }
        for (int pass=0; pass<12; pass++) {
            float[] p = pressure;
            for (int k=1; k<H-1; k++) for (int j=1; j<N-1; j++) for (int i=1; i<N-1; i++) {
                int n = k*PLANE+j*N+i;
                scratch[n] = (p[n-1]+p[n+1]+p[n-N]+p[n+N]+p[n-PLANE]+p[n+PLANE]-divergence[n])/6;
            }
            pressure = scratch;
            scratch = p;
        }
        float[] p = pressure;
        for (int k=1; k<H-1; k++) for (int j=1; j<N-1; j++) for (int i=1; i<N-1; i++) {
            int n = k*PLANE+j*N+i;
            u[n] -= .5f*(p[n+1]-p[n-1]);
            v[n] -= .5f*(p[n+N]-p[n-N]);
            w[n] -= .5f*(p[n+PLANE]-p[n-PLANE]);
        }
    }

    private static byte unit(float f) { return (byte)Math.round(Math.clamp(f,0,1)*255); }

    private byte[] simulate() {
        for (int tick=0; tick<recipe.steps; tick++) step(tick);
        int size = RtCloudTower.WIDTH, height = RtCloudTower.HEIGHT;
        byte[] result = new byte[size*size*height*4];
        for (int k=1; k<height-1; k++) for (int j=1; j<size-1; j++) for (int i=1; i<size-1; i++) {
            float x=(i+.5f)*10-640, z=(j+.5f)*10-640, h=(k+.5f)/height, y=h*408;
            float radius = (float)StrictMath.sqrt(x*x+z*z);
            if (radius >= 612) continue;
            float bend = RtCloudNoise.sample(x/860,y/630,z/860,0)-.5f;
            float grain = RtCloudNoise.sample(x/590,y/480,z/590,1)-.54f;
            // Widen the optical silhouette across the storm inversion layer.
            float canopy = kind == 3 ? smooth((h-.57f)/.25f) : 0;
            float pitch = kind == 2 ? 27 : 23;
            // Two independent displacements avoid bias toward a diagonal.
            float fold = RtCloudNoise.sample(z/470,x/640,y/520,0) - .5f;
            float eddy = RtCloudNoise.sample(z/380,y/350,x/390,1) - .54f;
            float fx = (x+108*bend+53*eddy)/(pitch+8*canopy)+27.5f;
            float fz = (z+91*fold+47*grain)/(pitch+19*canopy)+27.5f;
            float fy = h*H-.5f + 2.25f*bend + 1.9f*grain + 1.4f*eddy;
            float q = sample(current[3],fx,fz,fy);
            float rise = sample(current[2],fx,fz,fy);
            float threshold = kind == 1 ? .095f : .048f;
            float depth = smooth((q*(1+.75f*grain+.46f*bend)-threshold)/.28f);
            float base = 27 + 46*fold - 30*bend + 22*grain;
            depth *= smooth((y-base)/47)*smooth((397-y)/36)*smooth((585-radius)/95);
            // Blend the tenuous outer plumes into surrounding air.
            depth *= 1 - smooth((.40f-q)/.35f)*smooth((.09f-eddy-.46f*fold)/.42f)*.74f;
            if (kind == 2) {
                float a = (z+38*bend)/86, b = (y-174+24*bend)/53;
                depth *= smooth((a*a+b*b-1+grain*.36f)/.85f);
            }
            int n = 4*((k*size+j)*size+i);
            result[n] = unit(depth);
            result[n+1] = unit(.21f + .49f*h + .28f*rise + .35f*bend);
            result[n+2] = unit((kind == 1 ? .51f : kind == 2 ? .79f : .94f)+.27f*bend+.17f*grain);
            result[n+3] = unit(smooth((600-radius+20*bend)/130)*smooth((Math.min(y,408-y)-7)/18));
        }
        return result;
    }
}
