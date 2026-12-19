package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import dev.comfyfluffy.caustica.compat.dh.DhLodMeshes;
import dev.comfyfluffy.caustica.compat.dh.DhLodOpaqueBounds;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceShade;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer",remap=false)
public abstract class DhLodMeshCaptureMixin {
    @WrapMethod(method="tryMakeAndUploadBuffersAsync",remap=false)
    private static CompletableFuture<LodBufferContainer> caustica$ownBeforeUpload(long pos,IClientLevelWrapper wrapper,ArrayList<ByteBuffer> opaque,ArrayList<ByteBuffer> transparent,Operation<CompletableFuture<LodBufferContainer>> original){
        var copy=DhLodMeshes.copyBeforeUpload(pos,wrapper,opaque,transparent);
        var opaqueBounds=DhLodOpaqueBounds.analyzeBeforeUpload(opaque);
        var shade=DhSurfaceShade.finish(pos,wrapper);
        try{var future=DhSurfaceShade.beforePublish(shade,original.call(pos,wrapper,opaque,transparent));DhLodOpaqueBounds.attach(opaqueBounds,future);DhLodMeshes.completed(copy,future);return future;}
        catch(RuntimeException|Error error){DhLodMeshes.cancelled(copy);throw error;}
    }
    @Inject(method="close",at=@At("HEAD"),remap=false,require=1)
    private void caustica$retire(CallbackInfo ci){DhSurfaceShade.closed(this);DhLodOpaqueBounds.closed((LodBufferContainer)(Object)this);DhLodMeshes.closed((LodBufferContainer)(Object)this);}
}
