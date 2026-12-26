package dev.comfyfluffy.caustica.rt.entity;

import dev.comfyfluffy.caustica.rt.terrain.RtRainExposure;
import dev.comfyfluffy.caustica.CausticaConfig;
import net.minecraft.world.level.Level;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Independent RT rain footprint; never changes vanilla's mutable weather state or snow range. */
public final class RtRainField {
    public static final int RANGE = 48;
    @FunctionalInterface interface ColumnSource {
        RtWeatherSnapshot.Column sample(int x, int z, int cameraY, int verticalRadius);
    }
    static RtWeatherSnapshot extend(RtWeatherSnapshot vanilla, RtWeatherSnapshot.View camera, ColumnSource source) {
        if (vanilla.intensity() <= 0f) return vanilla;
        int cx=(int)Math.floor(camera.x()), cy=(int)Math.floor(camera.y()), cz=(int)Math.floor(camera.z());
        int verticalRadius=Math.max(10,vanilla.radius());
        var columns=new ArrayList<RtWeatherSnapshot.Column>();
        // Preserve a full loaded-cell footprint even where the far emitter LOD skips columns.
        // Roof and biome clipping cannot be inferred from a coarse sampled emitter grid.
        for(int z=cz-RANGE; z<=cz+RANGE; z++) for(int x=cx-RANGE; x<=cx+RANGE; x++) {
            RtWeatherSnapshot.Column c=source.sample(x,z,cy,verticalRadius);
            if(c!=null && c.topY()>c.bottomY()) columns.add(c);
        }
        return vanilla.withRainField(columns,RANGE);
    }

    static boolean showRain(Biome.Precipitation kind, boolean allowDry) {
        return kind == Biome.Precipitation.RAIN || (allowDry && kind == Biome.Precipitation.NONE);
    }

    public static RtWeatherSnapshot capture(RtWeatherSnapshot vanilla, ClientLevel level, RtWeatherSnapshot.View camera) {
        if(level==null || vanilla.intensity()<=0f) return vanilla;
        boolean allowDry = CausticaConfig.Rt.Composite.DRY_BIOME_RAIN.value()
                && Level.OVERWORLD.equals(level.dimension()) && level.canHaveWeather();
        Map<Long,LevelChunk> chunks=new HashMap<>();
        BlockPos.MutableBlockPos sample=new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos rainScratch=new BlockPos.MutableBlockPos();
        return extend(vanilla,camera,(x,z,cy,verticalRadius) -> {
            long key=((long)(x>>4)<<32)|((z>>4)&0xffffffffL);
            if(!chunks.containsKey(key)) chunks.put(key,level.getChunkSource().getChunk(x>>4,z>>4,ChunkStatus.FULL,false));
            LevelChunk chunk=chunks.get(key);
            if(chunk==null || !showRain(level.getPrecipitationAt(sample.set(x,cy,z)), allowDry)) return null;
            int height=RtRainExposure.columnRainHeight(chunk,level,x,z,rainScratch);
            int bottom=Math.max(cy-verticalRadius,height), top=Math.max(cy+verticalRadius,height);
            if(bottom>=top) return null;
            int light=LightCoordsUtil.getLightCoords(level,sample.set(x,Math.max(cy,height),z));
            return new RtWeatherSnapshot.Column(x,z,bottom,top,0f,0f,light);
        });
    }
    private RtRainField() {}
}
