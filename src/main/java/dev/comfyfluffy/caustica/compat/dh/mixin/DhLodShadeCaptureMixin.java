package dev.comfyfluffy.caustica.compat.dh.mixin;

import com.seibel.distanthorizons.core.enums.EDhDirection;
import dev.comfyfluffy.caustica.compat.dh.DhLodMeshes;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceShade;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets={"com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper","com.seibel.distanthorizons.common.wrappers.level.ServerKeyedClientLevelWrapper"},remap=false)
public abstract class DhLodShadeCaptureMixin {
    @Inject(method="getShade",at=@At("RETURN"),remap=false,require=0)
    private void caustica$shade(EDhDirection direction,CallbackInfoReturnable<Float> ci){DhSurfaceShade.shade(direction.faceIndex,ci.getReturnValueF());DhLodMeshes.shade(direction.faceIndex,ci.getReturnValueF());}
}
