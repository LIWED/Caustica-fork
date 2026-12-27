package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.core.dataObjects.render.ColumnRenderSource;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodQuadBuilder;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import dev.comfyfluffy.caustica.compat.dh.DhLodMeshes;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceShade;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection",remap=false)
public abstract class DhLodBuildScopeMixin {
    @Shadow @Final public long pos;
    @Shadow @Final private IClientLevelWrapper clientLevelWrapper;
    @Inject(method="getAndBuildRenderData",at=@At("HEAD"),remap=false,require=1)
    private void caustica$buildScope(CallbackInfoReturnable<?> ci){DhSurfaceShade.begin(pos,clientLevelWrapper);DhLodMeshes.beginBuild(pos,clientLevelWrapper);}

    @WrapOperation(method = "getAndBuildRenderData", at = @At(value = "INVOKE", target =
            "Lcom/seibel/distanthorizons/core/dataObjects/render/bufferBuilding/ColumnRenderBufferBuilder;makeLodRenderData(Lcom/seibel/distanthorizons/core/dataObjects/render/bufferBuilding/LodQuadBuilder;Lcom/seibel/distanthorizons/core/dataObjects/render/ColumnRenderSource;Lcom/seibel/distanthorizons/core/wrapperInterfaces/world/IClientLevelWrapper;[Lcom/seibel/distanthorizons/core/dataObjects/render/ColumnRenderSource;[Z)V", remap = false), remap = false, require = 1)
    private void caustica$captureOpaqueColumns(LodQuadBuilder builder, ColumnRenderSource columns,
            IClientLevelWrapper level, ColumnRenderSource[] neighbors, boolean[] mergeDirections, Operation<Void> original) {
        original.call(builder, columns, level, neighbors, mergeDirections);
        DhLodMeshes.shadowColumns(columns, level);
    }
}
