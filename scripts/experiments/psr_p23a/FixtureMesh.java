package e8probe.mixin;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Change one disposable fixture block before the normal and BLAS are built. */
@Mixin(targets = "dev.comfyfluffy.caustica.rt.terrain.RtTerrainMesher$QuadCapture", remap = false)
public abstract class FixtureMesh {
    @Shadow private BlockPos pos;
    @Shadow private BlockState state;
    @Unique private final float[] wedge$original = new float[12];
    @Unique private boolean wedge$changed;

    @Inject(method = "putFabric", at = @At("HEAD"))
    private void wedge$shape(MutableQuadView quad, CallbackInfo callback) {
        wedge$changed = pos.getX() == -27744 && pos.getY() == 280 && pos.getZ() == 36570
                && state.is(Blocks.GLASS);
        if (!wedge$changed) return;
        for (int i = 0; i < 4; i++) {
            float qx = quad.x(i);
            float qy = quad.y(i);
            float qz = quad.z(i);
            wedge$original[3*i] = qx;
            wedge$original[3*i+1] = qy;
            wedge$original[3*i+2] = qz;
            float x = 0.0625f + 0.875f * qx;
            float exitZ = 0.6875f + 0.41421356f * (x - 0.5f);
            quad.pos(i, x, 0.0625f + 0.875f * qy, 0.1875f + (exitZ - 0.1875f) * qz);
        }
    }

    @Inject(method = "putFabric", at = @At("TAIL"))
    private void wedge$restore(MutableQuadView quad, CallbackInfo callback) {
        if (!wedge$changed) return;
        for (int i = 0; i < 4; i++) {
            quad.pos(i, wedge$original[3*i], wedge$original[3*i+1], wedge$original[3*i+2]);
        }
        wedge$changed = false;
    }
}
