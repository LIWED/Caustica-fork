package dev.comfyfluffy.caustica.compat.dh.mixin;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import dev.comfyfluffy.caustica.compat.dh.DhSurfaceShade;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Pseudo @Mixin(targets="com.seibel.distanthorizons.common.render.blaze.wrappers.uniform.BlazeLodUniformBufferWrapper",remap=false)
public abstract class DhSurfaceUniformMixin {
    @Inject(method="tryUpload",at=@At("HEAD"),require=1)
    private void caustica$owner(LodBufferContainer c,CallbackInfo ci){DhSurfaceShade.uniform(this,c);}
}
