package e8probe.mixin;
import e8probe.Replay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(GameRenderer.class)
public abstract class CameraHook {
    @Inject(method="extract",at=@At("HEAD"))
    private void begin(DeltaTracker dt,boolean renderLevel,CallbackInfo ci) { if(renderLevel) Replay.beforeExtract(); }
    @Inject(method="render",at=@At("TAIL"))
    private void end(CallbackInfo ci) { Replay.afterRender(); }
}
