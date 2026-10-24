package dev.comfyfluffy.caustica.rt.entity;

import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Immutable render-thread handoff for vanilla's mutable per-frame weather column state. */
public record RtWeatherSnapshot(List<Column> rainColumns, List<Column> snowColumns,
                                float intensity, int radius, long frameId, float timeSeconds, int rainRadius, float thunder) {
    public enum Kind { RAIN, SNOW }
    public record Column(int x, int z, int bottomY, int topY, float uOffset, float vOffset, int lightCoords) {}
    public record Vertex(float x, float y, float z, float u, float v, float alpha, int lightCoords,
                         float halfWidth, float motionX, float motionY, float motionZ) {}
    public record Quad(Kind kind, List<Vertex> vertices) {
        public Quad { vertices = List.copyOf(vertices); }
    }
    public record Motion(float x, float y, float z) {}
    public record View(double x, double y, double z, float pixelAngle) {
        public View(double x, double y, double z) { this(x,y,z,0f); }
    }
    @FunctionalInterface public interface RainVisibility {
        boolean visible(double minX,double minY,double minZ,double maxX,double maxY,double maxZ);
    }
    public record Mesh(List<Quad> quads, int instanceBit, int visibilityMask, Motion motion) {
        public Mesh { quads = List.copyOf(quads); }
    }

    public RtWeatherSnapshot {
        rainColumns = List.copyOf(rainColumns == null ? List.of() : rainColumns);
        snowColumns = List.copyOf(snowColumns == null ? List.of() : snowColumns);
        intensity = Math.max(0f, Math.min(1f, intensity));
        radius = Math.max(0, radius);
        rainRadius = Math.max(radius,rainRadius);
        thunder = Float.isFinite(thunder) ? Math.clamp(thunder, 0.0f, 1.0f) : 0.0f;
    }

    public RtWeatherSnapshot(List<Column> rainColumns,List<Column> snowColumns,
                             float intensity,int radius,long frameId,float timeSeconds,int rainRadius) {
        this(rainColumns,snowColumns,intensity,radius,frameId,timeSeconds,rainRadius,0.0f);
    }

    public RtWeatherSnapshot(List<Column> rainColumns,List<Column> snowColumns,
                             float intensity,int radius,long frameId,float timeSeconds) {
        this(rainColumns,snowColumns,intensity,radius,frameId,timeSeconds,radius);
    }

    public RtWeatherSnapshot withRainField(List<Column> columns,int range) {
        return new RtWeatherSnapshot(columns,snowColumns,intensity,radius,frameId,timeSeconds,range,thunder);
    }

    public RtWeatherSnapshot withThunder(float amount) {
        return new RtWeatherSnapshot(rainColumns,snowColumns,intensity,radius,frameId,timeSeconds,rainRadius,amount);
    }

    public RtWeatherSnapshot(List<Column> rainColumns, List<Column> snowColumns,
                             float intensity, int radius, long frameId) {
        this(rainColumns, snowColumns, intensity, radius, frameId, 0f);
    }

    public static RtWeatherSnapshot capture(WeatherRenderState state, long frameId) {
        return capture(state, frameId, 0f);
    }

    public static RtWeatherSnapshot capture(WeatherRenderState state, long frameId, float timeSeconds) {
        if (state == null) return empty(frameId);
        return new RtWeatherSnapshot(copyColumns(state.rainColumns), copyColumns(state.snowColumns),
                state.intensity, state.radius, frameId, timeSeconds);
    }

    public static RtWeatherSnapshot empty(long frameId) {
        return new RtWeatherSnapshot(List.of(), List.of(), 0f, 0, frameId);
    }

    private static List<Column> copyColumns(List<ColumnInstance> source) {
        if (source == null || source.isEmpty()) return List.of();
        List<Column> copy = new ArrayList<>(source.size());
        for (ColumnInstance c : source) if (c != null) {
            copy.add(new Column(c.x(), c.z(), c.bottomY(), c.topY(), c.uOffset(), c.vOffset(), c.lightCoords()));
        }
        return copy;
    }

    public boolean isEmpty() {
        return intensity <= 0f || (rainColumns.isEmpty() && snowColumns.isEmpty());
    }

    public Mesh mesh(int rbx, int rby, int rbz, double cameraX, double cameraZ) {
        return mesh(rbx, rby, rbz, cameraX, cameraZ, timeSeconds);
    }

    /** Compatibility helper; the live renderer supplies the actual current and previous 3D views. */
    public Mesh mesh(int rbx, int rby, int rbz, double cameraX, double cameraZ, float previousTimeSeconds) {
        View view = new View(cameraX, inferredCameraY(), cameraZ);
        return mesh(rbx, rby, rbz, view, view, previousTimeSeconds);
    }

    private double inferredCameraY() {
        List<Column> columns = rainColumns.isEmpty() ? snowColumns : rainColumns;
        return columns.isEmpty() ? 0 : (columns.getFirst().bottomY() + columns.getFirst().topY()) * 0.5;
    }

    public Mesh mesh(int rbx, int rby, int rbz, View view, View previousView, float previousTimeSeconds) {
        return mesh(rbx,rby,rbz,view,previousView,previousTimeSeconds,(x,y,z,a,b,c) -> true);
    }

    public Mesh mesh(int rbx,int rby,int rbz,View view,View previousView,float previousTimeSeconds,RainVisibility visibility) {
        List<Quad> quads = new ArrayList<>(rainColumns.size() * 8 + snowColumns.size() * 6);
        if (!isEmpty()) {
            Map<Long, Column> footprint = new HashMap<>();
            for (Column c : rainColumns) footprint.put(columnKey(c.x(), c.z()), c);
            for (Column c : rainColumns) appendRain(quads, c, footprint, rbx, rby, rbz, view,
                    previousView == null ? view : previousView, previousTimeSeconds,visibility);
            for (Column c : snowColumns) appendSnow(quads, c, rbx, rby, rbz, view.x(), view.z(), previousTimeSeconds);
        }
        return new Mesh(quads, RtEntities.PARTICLE_BIT, RtEntities.PARTICLE_MASK, new Motion(0f, 0f, 0f));
    }

    private static long columnKey(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
    private static int mix(int h) {
        h ^= h >>> 16; h *= 0x7feb352d; h ^= h >>> 15; h *= 0x846ca68b;
        return h ^ (h >>> 16);
    }
    private static int rainHash(Column c) {
        return mix(c.x() * 0x1f123bb5) ^ mix(c.z() * 0x5f356495 + 0x68bc21eb);
    }
    // Ten percent faster visual fall speed; geometry and history share this world-stable clock.
    private static float rainSpeed(Column c) { return 8.8f + ((rainHash(c) >>> 16) & 65535) * (2.2f / 65535f); }
    private record Wind(float x, float z) {}
    private static Wind wind(Column c, float time) {
        int h = rainHash(c);
        float a = (h & 65535) * (float) (Math.PI * 2 / 65536);
        float b = ((h >>> 16) & 65535) * (float) (Math.PI * 2 / 65536);
        return new Wind(-0.12f + 0.032f * (float) Math.sin(a) + 0.016f * (float) Math.sin(time * 0.23f + b),
                -0.06f + 0.028f * (float) Math.cos(b) + 0.014f * (float) Math.cos(time * 0.19f + a));
    }

    // One third more independent drops; keep the silhouette width and opacity unchanged.
    private static final double DROP_SPACING = 1.875;
    private static float smooth(float edge0,float edge1,float x) {
        float t=Math.max(0f,Math.min(1f,(x-edge0)/(edge1-edge0)));
        return t*t*(3f-2f*t);
    }
    private float emitterWeight(Column c,View eye) {
        if(rainRadius<=radius) return 1f;
        float distance=(float)Math.hypot(c.x()+.5-eye.x(),c.z()+.5-eye.z());
        float p=1f-.75f*smooth(10f,16f,distance);
        p-=.1875f*smooth(28f,36f,distance);
        // Use an independent random lane: selection must not bias fall speed or wind phase.
        float sample=(mix(rainHash(c)^0x517cc1b7)>>>8)*(1f/16777216f);
        return smooth(sample-.01f,sample+.01f,p);
    }
    private static float ribbonWidth(float physical,double x,double y,double z,View eye) {
        double dx=x-eye.x(),dy=y-eye.y(),dz=z-eye.z();
        double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
        return (float)Math.min(.06,Math.max(physical,distance*Math.max(eye.pixelAngle(),0f)*.5));
    }
    private record Ribbon(double x, double y, double z, double wx, double wy, double wz,
                          double hx, double hy, double hz) {
        double px(int i) { return x + (i >= 2 ? wx : -wx) + (i == 1 || i == 2 ? hx : -hx); }
        double py(int i) { return y + (i >= 2 ? wy : -wy) + (i == 1 || i == 2 ? hy : -hy); }
        double pz(int i) { return z + (i >= 2 ? wz : -wz) + (i == 1 || i == 2 ? hz : -hz); }
    }

    /** Project a short falling ribbon toward the camera; head-on rain becomes a finite small drop. */
    private static Ribbon ribbon(double x, double y, double z, View eye, Wind wind, float speed, float width) {
        double nx = eye.x() - x, ny = eye.y() - y, nz = eye.z() - z;
        double nl = Math.sqrt(nx*nx + ny*ny + nz*nz);
        if (nl < 1e-6) { nx = 0; ny = 0; nz = 1; } else { nx /= nl; ny /= nl; nz /= nl; }
        double ux = ny * wind.z() - nz, uy = nz * wind.x() - nx * wind.z(), uz = nx - ny * wind.x();
        double ul = Math.sqrt(ux*ux + uy*uy + uz*uz);
        double projection = ul / Math.sqrt(1 + wind.x()*wind.x() + wind.z()*wind.z());
        if (ul < 1e-6) {
            if (Math.abs(ny) < 0.9) { ux = -nz; uy = 0; uz = nx; }
            else { ux = 0; uy = nz; uz = -ny; }
            ul = Math.sqrt(ux*ux + uy*uy + uz*uz);
        }
        ux /= ul; uy /= ul; uz /= ul;
        double vx = uy*nz - uz*ny, vy = uz*nx - ux*nz, vz = ux*ny - uy*nx;
        double halfLength = width + speed * 0.0175 * projection;
        return new Ribbon(x, y, z, ux*width, uy*width, uz*width,
                vx*halfLength, vy*halfLength, vz*halfLength);
    }

    private void appendRain(List<Quad> out, Column c, Map<Long, Column> footprint,
                            int rbx, int rby, int rbz, View eye, View previousEye, float previousTime,RainVisibility visibility) {
        appendRainPopulation(out, c, footprint, rbx, rby, rbz, eye, previousEye, previousTime, visibility, 0, 1.0f);
        if (thunder > 0.0f) {
            appendRainPopulation(out, c, footprint, rbx, rby, rbz, eye, previousEye, previousTime, visibility, 1, thunder);
        }
    }

    private void appendRainPopulation(List<Quad> out, Column c, Map<Long, Column> footprint,
                            int rbx, int rby, int rbz, View eye, View previousEye, float previousTime,
                            RainVisibility visibility, int population, float populationWeight) {
        float lod=emitterWeight(c,eye);
        if(lod<=0f) return;
        float speed = rainSpeed(c);
        double travel = (double) timeSeconds * speed;
        // Two fixed world populations avoid moving existing drops when the storm ramps up/down.
        double spacing = DROP_SPACING;
        long first = (long) Math.floor((c.bottomY() + travel) / spacing) - 1;
        long last = (long) Math.ceil((c.topY() + travel) / spacing);
        float elapsed = timeSeconds - previousTime;
        boolean history = elapsed > 0f && elapsed <= 0.1f;
        Wind currentWind = wind(c, timeSeconds), previousWind = history ? wind(c, previousTime) : currentWind;
        for (long id = first; id <= last; id++) {
            int h = mix(rainHash(c) ^ (int) id * 0x9e3779b9 ^ (population == 0 ? 0 : 0x3c6ef372));
            double baseY = id * spacing + (h & 65535) / 65536.0 * spacing;
            double y = baseY - travel;
            if (y < c.bottomY() || y > c.topY()) continue;
            double baseX = c.x() + 0.08 + ((h >>> 16) & 255) / 255.0 * 0.84;
            double baseZ = c.z() + 0.08 + ((h >>> 24) & 255) / 255.0 * 0.84;
            double x = baseX + currentWind.x() * (y - eye.y());
            double z = baseZ + currentWind.z() * (y - eye.y());
            Column target = footprint.get(columnKey((int) Math.floor(x), (int) Math.floor(z)));
            if (target == null || y < target.bottomY() || y > target.topY()) continue;
            // Preserve the accepted near opacity; distance support, not brightness, keeps far rain visible.
            float alpha=distanceAlpha(0.92f,0.58f,x,z,eye.x(),eye.z(),radius)*lod*populationWeight;
            if(rainRadius>radius) alpha*=1f-smooth(rainRadius*.8f,rainRadius,(float)Math.hypot(x-eye.x(),z-eye.z()));
            // Cull negligible faded support on the CPU to bound the far/transition mesh cost.
            if(alpha<.1f) continue;
            float physicalWidth = 0.0045f + ((h >>> 5) & 255) * (0.001f / 255f);
            float width=ribbonWidth(physicalWidth,x,y,z,eye);
            Ribbon current = ribbon(x, y, z, eye, currentWind, speed, width);
            boolean allowed = true;
            double minX = x, maxX = x, minY = y, maxY = y, minZ = z, maxZ = z;
            for (int i = 0; i < 4; i++) {
                minX = Math.min(minX,current.px(i)); maxX = Math.max(maxX,current.px(i));
                minY = Math.min(minY,current.py(i)); maxY = Math.max(maxY,current.py(i));
                minZ = Math.min(minZ,current.pz(i)); maxZ = Math.max(maxZ,current.pz(i));
            }
            if(!visibility.visible(minX,minY,minZ,maxX,maxY,maxZ)) continue;
            // Conservatively reject the whole short ribbon if its footprint touches a covered/dry cell.
            // Checking just its centre or corners can miss a roof corner crossed by the narrow polygon.
            for (int tz = (int) Math.floor(minZ); tz <= Math.floor(maxZ); tz++) {
                for (int tx = (int) Math.floor(minX); tx <= Math.floor(maxX); tx++) {
                    Column cell = footprint.get(columnKey(tx,tz));
                    if (cell == null || minY < cell.bottomY() || maxY > cell.topY()) { allowed = false; break; }
                }
                if (!allowed) break;
            }
            if (!allowed) continue;
            double oldY = baseY - (double) previousTime * speed;
            double oldX=baseX+previousWind.x()*(oldY-previousEye.y()), oldZ=baseZ+previousWind.z()*(oldY-previousEye.y());
            Ribbon old = history ? ribbon(oldX,oldY,oldZ,previousEye,previousWind,speed,
                    ribbonWidth(physicalWidth,oldX,oldY,oldZ,previousEye)) : current;
            float u = (h & 4095) * 2f, v = ((h >>> 12) & 4095) * 2f;
            List<Vertex> vertices = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) vertices.add(new Vertex((float) (current.px(i)-rbx),
                    (float) (current.py(i)-rby), (float) (current.pz(i)-rbz), u + (i >= 2 ? 1f : 0f),
                    v + (i == 1 || i == 2 ? 1f : 0f), alpha, target.lightCoords(), width,
                    (float) (current.px(i)-old.px(i)), (float) (current.py(i)-old.py(i)), (float) (current.pz(i)-old.pz(i))));
            out.add(new Quad(Kind.RAIN, vertices));
        }
    }

    private float distanceAlpha(float near, float far, double x, double z, double cameraX, double cameraZ) {
        return distanceAlpha(near,far,x,z,cameraX,cameraZ,radius);
    }
    private float distanceAlpha(float near,float far,double x,double z,double cameraX,double cameraZ,int falloffRadius) {
        double dx = x-cameraX, dz = z-cameraZ;
        float distance = falloffRadius <= 0 ? 1f : (float) Math.min((dx*dx + dz*dz) / ((double) falloffRadius*falloffRadius), 1);
        return (near + distance * (far-near)) * intensity;
    }

    /** Keep the established snow mesh, UV direction, distance fade and lateral drift. */
    private void appendSnow(List<Quad> out, Column c, int rbx, int rby, int rbz,
                            double cameraX, double cameraZ, float previousTime) {
        float cx = c.x()+0.5f-rbx, cz = c.z()+0.5f-rbz, w = 0.4f;
        float alpha = distanceAlpha(0.62f, 0.38f, c.x()+0.5, c.z()+0.5, cameraX, cameraZ);
        int height = Math.max(0, c.topY()-c.bottomY()), sections = Math.min(3, Math.max(1, (height+2)/3));
        Drift low = snowDrift(c, c.bottomY(), timeSeconds, previousTime);
        for (int section = 0; section < sections; section++) {
            float lowY = c.bottomY()+height*(section/(float)sections), highY = c.bottomY()+height*((section+1)/(float)sections);
            Drift high = snowDrift(c, highY, timeSeconds, previousTime);
            float v0 = (c.bottomY()+c.topY()-lowY)*0.30f+c.vOffset(), v1 = (c.bottomY()+c.topY()-highY)*0.30f+c.vOffset();
            out.add(new Quad(Kind.SNOW, List.of(
                    snowVertex(cx-w+low.x, lowY-rby, cz+low.z, c.uOffset(), v0, alpha, c.lightCoords(), low),
                    snowVertex(cx-w+high.x, highY-rby, cz+high.z, c.uOffset(), v1, alpha, c.lightCoords(), high),
                    snowVertex(cx+w+high.x, highY-rby, cz+high.z, c.uOffset()+1, v1, alpha, c.lightCoords(), high),
                    snowVertex(cx+w+low.x, lowY-rby, cz+low.z, c.uOffset()+1, v0, alpha, c.lightCoords(), low))));
            out.add(new Quad(Kind.SNOW, List.of(
                    snowVertex(cx+low.x, lowY-rby, cz-w+low.z, c.uOffset(), v0, alpha, c.lightCoords(), low),
                    snowVertex(cx+high.x, highY-rby, cz-w+high.z, c.uOffset(), v1, alpha, c.lightCoords(), high),
                    snowVertex(cx+high.x, highY-rby, cz+w+high.z, c.uOffset()+1, v1, alpha, c.lightCoords(), high),
                    snowVertex(cx+low.x, lowY-rby, cz+w+low.z, c.uOffset()+1, v0, alpha, c.lightCoords(), low))));
            low = high;
        }
    }

    private record Drift(float x, float z, float motionX, float motionZ) {}
    private static Drift snowDrift(Column c, float y, float now, float before) {
        int h = c.x()*0x1f123bb5 ^ c.z()*0x5f356495; h ^= h >>> 16;
        float a = (h & 65535)*(float)(Math.PI*2/65536), b = ((h >>> 16)&65535)*(float)(Math.PI*2/65536);
        float height = y-c.bottomY(), x = snowDriftX(height,y,a,b,now), z = snowDriftZ(height,y,a,b,now);
        return new Drift(x,z,x-snowDriftX(height,y,a,b,before),z-snowDriftZ(height,y,a,b,before));
    }
    private static float snowDriftX(float height,float y,float a,float b,float time) {
        return 0.025f*height+0.19f*(float)Math.sin(time*0.75f+y*0.90f+a)+0.07f*(float)Math.sin(time*1.33f+y*0.47f+b);
    }
    private static float snowDriftZ(float height,float y,float a,float b,float time) {
        return 0.013f*height+0.17f*(float)Math.cos(time*0.63f+y*1.03f+b)+0.08f*(float)Math.sin(time*1.17f+y*0.55f+a);
    }
    private static Vertex snowVertex(float x,float y,float z,float u,float v,float alpha,int light,Drift d) {
        return new Vertex(x,y,z,u,v,alpha,light,0.4f,d.motionX,0f,d.motionZ);
    }
}
