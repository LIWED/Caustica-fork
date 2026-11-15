package dev.comfyfluffy.caustica.compat.dh.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seibel.distanthorizons.core.render.RenderParams;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.util.objects.SortedArraySet;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IProfilerWrapper;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceCapture;
import org.spongepowered.asm.mixin.*;
@Pseudo @Mixin(targets="com.seibel.distanthorizons.common.render.blaze.BlazeDhTerrainRenderer",remap=false)
public abstract class DhSurfaceTerrainMixin {
    @WrapMethod(method="render",remap=false)
    private void caustica$terrain(RenderParams p,boolean opaque,SortedArraySet<LodBufferContainer> buffers,IProfilerWrapper profiler,Operation<Void> original){
        DhSurfaceCapture.terrainBegin(opaque);
        try{original.call(p,opaque,buffers,profiler);DhSurfaceCapture.terrainEnd();}
        catch(RuntimeException|Error error){DhSurfaceCapture.abort();throw error;}
    }
}
