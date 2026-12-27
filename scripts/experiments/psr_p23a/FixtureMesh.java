package e8probe.mixin;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassBlock;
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
    @Unique private static final boolean wedge$mixed = Boolean.getBoolean("wedge.mixed");
    @Unique private static final boolean wedge$mapped = Boolean.getBoolean("wedge.mapped");
    @Unique private static final boolean wedge$accept = Boolean.getBoolean("wedge.accept");
    @Unique private static final boolean wedge$twoPane = Boolean.getBoolean("wedge.twoPane");
    @Shadow private BlockPos pos;
    @Shadow private BlockState state;
    @Unique private final float[] wedge$original = new float[12];
    @Unique private boolean wedge$changed;

    @Inject(method = "putFabric", at = @At("HEAD"))
    private void wedge$shape(MutableQuadView quad, CallbackInfo callback) {
        int xBlock = pos.getX();
        int yBlock = pos.getY();
        boolean prism = !wedge$twoPane && (!wedge$mapped || wedge$accept) && xBlock == -27744 && yBlock == 280;
        boolean steep = wedge$mixed && xBlock == -27746 && yBlock == 282;
        boolean thin = wedge$mixed && xBlock == -27742 && yBlock == 282;
        boolean glass = state.is(Blocks.GLASS) || wedge$accept && state.getBlock() instanceof StainedGlassBlock;
        boolean nearBlocker = wedge$twoPane && xBlock == -27743 && yBlock == 282
                && pos.getZ() == 36572 && state.is(Blocks.CONCRETE.gray());
        wedge$changed = nearBlocker || ((prism || steep || thin) && pos.getZ() == 36570 && glass);
        if (!wedge$changed) return;
        for (int i = 0; i < 4; i++) {
            float qx = quad.x(i);
            float qy = quad.y(i);
            float qz = quad.z(i);
            wedge$original[3*i] = qx;
            wedge$original[3*i+1] = qy;
            wedge$original[3*i+2] = qz;
            if (nearBlocker) {
                // Place the north face just beyond the first glass exit without
                // letting vanilla remove the adjacent glass face during meshing.
                quad.pos(i, qx, qy, qz - 0.9995f);
                continue;
            }
            float x = 0.0625f + 0.875f * qx;
            float slope = steep ? -0.57735027f : 0.41421356f;
            float exitZ = thin ? 0.1884f : 0.6875f + slope * (x - 0.5f);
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
