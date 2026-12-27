package dev.comfyfluffy.caustica.rt;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import java.lang.reflect.Method;
import sun.misc.Unsafe;

/** Executes the pinned vanilla bob method without creating a Minecraft client or GPU device. */
public final class VanillaBobbing {
    private VanillaBobbing() {}
    public static Matrix4f apply(Matrix4f projection,float walk,float amplitude) throws Exception {
        var field=Unsafe.class.getDeclaredField("theUnsafe");field.setAccessible(true);
        var unsafe=(Unsafe)field.get(null);
        GameRenderer renderer=(GameRenderer)unsafe.allocateInstance(GameRenderer.class);
        var camera=new CameraRenderState();camera.entityRenderState=new CameraEntityRenderState();
        camera.entityRenderState.isPlayer=true;camera.entityRenderState.backwardsInterpolatedWalkDistance=walk;camera.entityRenderState.bob=amplitude;
        PoseStack pose=new PoseStack();pose.last().pose().set(projection);
        Method method=GameRenderer.class.getDeclaredMethod("bobView",CameraRenderState.class,PoseStack.class);
        method.setAccessible(true);method.invoke(renderer,camera,pose);
        return new Matrix4f(pose.last().pose());
    }
}
